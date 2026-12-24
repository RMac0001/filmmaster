/*
 * Copyright (C) 2026 Roger MacRae
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.google.jetpackcamera.core.camera.ardoodle

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix as BitmapMatrix
import android.media.MediaRecorder
import android.net.Uri
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.Surface
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.jetpackcamera.core.camera.group.saveGroupPhoto
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "ArDoodle"

/**
 * FilmMaster: AR Doodle. Draws in the room with a finger: ARCore (free, on the phone) tracks the
 * camera, so each stroke stays where it was drawn while the phone moves, and real things in front
 * hide it. Runs its own camera session; everything but the public calls is on one GL thread.
 */
class ArDoodleEngine(private val context: Context) {
    data class State(
        /** What to tell the person, or null while all is well. */
        val hint: String? = "Starting…",
        val ready: Boolean = false,
        val strokes: Int = 0,
        val recordingSinceMillis: Long? = null,
        val saved: Int = 0
    )

    private class Stroke(val anchor: Anchor, val color: Int, val radius: Float) {
        /** In the anchor's space. */
        val points = ArrayList<FloatArray>()
        var vertexBuffer = 0
        var indexBuffer = 0
        var indexCount = 0
        var dirty = true
    }

    private class Finger(val x: Float, val y: Float, val color: Int, val radius: Float, val onSurface: Boolean)

    private class PhotoRequest(val degrees: Int)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val thread = HandlerThread("FilmMasterAr").apply { start() }
    private val handler = Handler(thread.looper)

    /** Where the finger is on the viewfinder (0 to 1), or null when it's up. */
    @Volatile
    private var finger: Finger? = null

    @Volatile
    private var running = false

    // GL thread only from here.
    private var core: EglCore? = null
    private var session: Session? = null
    private var resumed = false
    private var installAsked = false
    private var window: EGLSurface? = null
    private var windowSize = Size(1, 1)
    private var cameraTexture = 0
    private var depthTexture = 0
    private var depthOn = false
    private var depthReady = false
    private var backgroundProgram = 0
    private var strokeProgram = 0
    private val strokes = ArrayList<Stroke>()
    private var current: Stroke? = null
    private var photo: PhotoRequest? = null

    private var recorder: MediaRecorder? = null
    private var recorderSurface: Surface? = null
    private var recorderWindow: EGLSurface? = null
    private var output: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null

    private val ndc = floats(6).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f)).rewind() }
    private val uvs = floats(6)
    private val view = FloatArray(16)
    private val projection = FloatArray(16)
    private val model = FloatArray(16)
    private val modelView = FloatArray(16)

    // ---- Called from the screen ----------------------------------------------------------------

    /**
     * Starts or resumes. [activity] is only for ARCore's own install prompt. The camera may still
     * be closing in the main camera screen, so opening it is retried.
     */
    fun resume(activity: Activity) {
        running = true
        handler.post { open(activity, OPEN_TRIES) }
    }

    fun pause() {
        running = false
        finger = null
        handler.post {
            stopRecordingNow()
            endStroke()
            if (resumed) runCatching { session?.pause() }
            resumed = false
        }
    }

    fun setWindow(surface: Surface, width: Int, height: Int) {
        handler.post {
            val c = ensureCore() ?: return@post
            dropWindow()
            windowSize = Size(width, height)
            window = c.windowSurface(surface)
            session?.setDisplayGeometry(Surface.ROTATION_0, width, height)
        }
    }

    /** Blocks until the GL thread has let go of the surface. */
    fun clearWindow() = blocking { dropWindow() }

    /** [x] and [y] are fractions of the viewfinder; [width] is the pen's thickness in meters. */
    fun touch(x: Float, y: Float, color: Int, width: Float, onSurface: Boolean) {
        finger = Finger(x, y, color, width / 2f, onSurface)
    }

    fun lift() {
        finger = null
    }

    fun undo() {
        handler.post {
            endStroke()
            strokes.removeLastOrNull()?.let { delete(it) }
            _state.update { it.copy(strokes = strokes.size) }
        }
    }

    fun clear() {
        handler.post {
            endStroke()
            strokes.forEach { delete(it) }
            strokes.clear()
            _state.update { it.copy(strokes = 0) }
        }
    }

    /** [deviceDegrees] is how far the phone is turned clockwise from upright. */
    fun takePhoto(deviceDegrees: Int) {
        handler.post { photo = PhotoRequest(deviceDegrees) }
    }

    fun startRecording(deviceDegrees: Int) {
        handler.post { startRecordingNow(deviceDegrees) }
    }

    fun stopRecording() {
        handler.post { stopRecordingNow() }
    }

    /** Closes the camera before returning, so the main camera screen can have it. */
    fun close() {
        running = false
        blocking {
            stopRecordingNow()
            if (resumed) runCatching { session?.pause() }
            resumed = false
            session?.close()
            session = null
            dropWindow()
            core?.release()
            core = null
        }
        thread.quitSafely()
    }

    private fun blocking(work: () -> Unit) {
        val done = java.util.concurrent.CountDownLatch(1)
        handler.post {
            try {
                work()
            } finally {
                done.countDown()
            }
        }
        done.await(CLOSE_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
    }

    // ---- Session -------------------------------------------------------------------------------

    private fun open(activity: Activity, triesLeft: Int) {
        if (!running || resumed) return
        try {
            val s = session ?: createSession(activity) ?: return
            ensureCore() ?: return
            s.setCameraTextureName(cameraTexture)
            s.setDisplayGeometry(Surface.ROTATION_0, windowSize.width, windowSize.height)
            s.resume()
            resumed = true
            handler.post(::frame)
        } catch (e: CameraNotAvailableException) {
            Log.d(TAG, "Camera still busy; tries left: $triesLeft")
            if (triesLeft > 0) {
                handler.postDelayed({ open(activity, triesLeft - 1) }, RETRY_MS)
            } else {
                fail("The camera is busy. Go back and try again.", e)
            }
        } catch (e: Exception) {
            fail("AR isn't available: ${e.javaClass.simpleName}", e)
        }
    }

    private fun createSession(activity: Activity): Session? {
        // Google Play Services for AR ships on the phone; if it's missing or old, Google's own
        // screen offers it, and this runs again when the person comes back.
        val status = ArCoreApk.getInstance().requestInstall(activity, !installAsked)
        if (status == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
            installAsked = true
            return null
        }
        val s = Session(context)
        s.cameraConfig = s.getSupportedCameraConfigs(
            CameraConfigFilter(s).setFacingDirection(CameraConfig.FacingDirection.BACK)
        ).maxBy { config ->
            // The sharpest picture up to 1080p, at 30 frames a second.
            val pixels = config.textureSize.width * config.textureSize.height
            (if (pixels <= MAX_PIXELS) pixels else 0) + if (config.fpsRange.upper <= 30) 1 else 0
        }
        depthOn = s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
        s.configure(
            Config(s).apply {
                focusMode = Config.FocusMode.AUTO
                updateMode = Config.UpdateMode.BLOCKING
                planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                lightEstimationMode = Config.LightEstimationMode.DISABLED
                if (depthOn) depthMode = Config.DepthMode.AUTOMATIC
            }
        )
        Log.d(TAG, "Camera ${s.cameraConfig.textureSize}, ${s.cameraConfig.fpsRange} fps, depth $depthOn")
        session = s
        return s
    }

    private fun ensureCore(): EglCore? {
        core?.let { return it }
        return try {
            EglCore().also { c ->
                core = c
                backgroundProgram = c.program(BACKGROUND)
                strokeProgram = c.program(STROKE_VERTEX, STROKE_FRAGMENT)
                val ids = IntArray(2)
                GLES30.glGenTextures(2, ids, 0)
                cameraTexture = ids[0]
                depthTexture = ids[1]
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
                textureParameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
                textureParameters(GLES30.GL_TEXTURE_2D)
                // Two bytes make one distance, so they can't be blended with their neighbors.
                GLES30.glTexParameteri(
                    GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST
                )
                GLES30.glTexParameteri(
                    GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST
                )
            }
        } catch (e: Exception) {
            fail("AR can't draw on this phone", e)
            null
        }
    }

    private fun fail(message: String, e: Exception) {
        Log.e(TAG, message, e)
        _state.update { it.copy(hint = message, ready = false) }
    }

    // ---- Each frame ----------------------------------------------------------------------------

    private fun frame() {
        val c = core ?: return
        val s = session ?: return
        if (!resumed) return
        try {
            c.makeCurrentOffscreen()
            val frame = s.update()
            val camera = frame.camera
            if (frame.timestamp != 0L) {
                val tracking = camera.trackingState == TrackingState.TRACKING
                report(camera, tracking)
                frame.transformCoordinates2d(
                    Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc.apply { rewind() },
                    Coordinates2d.TEXTURE_NORMALIZED, uvs.apply { rewind() }
                )
                if (tracking) {
                    camera.getViewMatrix(view, 0)
                    camera.getProjectionMatrix(projection, 0, NEAR, FAR)
                    if (depthOn) loadDepth(frame)
                    follow(s, frame, camera)
                }
                strokes.forEach { if (it.dirty) upload(it) }
                photo?.let {
                    photo = null
                    savePhoto(it, tracking)
                }
                window?.let { surface ->
                    if (c.makeCurrent(surface)) {
                        draw(windowSize, tracking)
                        c.swap(surface, System.nanoTime())
                    }
                }
                recorderWindow?.let { surface ->
                    if (c.makeCurrent(surface)) {
                        draw(VIDEO_SIZE, tracking)
                        c.swap(surface, System.nanoTime())
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame skipped", e)
        }
        // The session waits for the next camera frame, so this can go straight on.
        handler.post(::frame)
    }

    private fun report(camera: Camera, tracking: Boolean) {
        val hint = if (tracking) {
            null
        } else {
            when (camera.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark to track the room"
                TrackingFailureReason.EXCESSIVE_MOTION -> "Move the phone more slowly"
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Point at something with more detail"
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "The camera is busy"
                else -> "Move the phone slowly to look around"
            }
        }
        if (hint != _state.value.hint || tracking != _state.value.ready) {
            _state.update { it.copy(hint = hint, ready = tracking) }
        }
    }

    /** Adds to the stroke under the finger. Moving the phone with the finger still draws too. */
    private fun follow(s: Session, frame: Frame, camera: Camera) {
        val f = finger
        if (f == null) {
            endStroke()
            return
        }
        val point = (if (f.onSurface) surfacePoint(frame, f) else null) ?: airPoint(camera, f)
        val stroke = current ?: Stroke(
            s.createAnchor(Pose.makeTranslation(point[0], point[1], point[2])), f.color, f.radius
        ).also {
            current = it
            strokes += it
            _state.update { state -> state.copy(strokes = strokes.size) }
        }
        val local = stroke.anchor.pose.inverse().transformPoint(point)
        val last = stroke.points.lastOrNull()
        if (last == null || distance(last, local) > MIN_STEP) {
            // Ease toward the finger, which takes the shake out of the line.
            stroke.points += if (last == null) {
                local
            } else {
                FloatArray(3) { last[it] + (local[it] - last[it]) * SMOOTH }
            }
            stroke.dirty = true
        }
    }

    private fun endStroke() {
        current = null
    }

    /** The first real surface under the finger, a little in front so it isn't half hidden. */
    private fun surfacePoint(frame: Frame, f: Finger): FloatArray? {
        val hit = frame.hitTest(f.x * windowSize.width, f.y * windowSize.height).firstOrNull {
            val on = it.trackable
            it.distance < MAX_SURFACE && (on !is Plane || on.isPoseInPolygon(it.hitPose))
        } ?: return null
        val at = hit.hitPose.translation
        val eye = frame.camera.pose.translation
        val d = hit.distance.coerceAtLeast(NEAR)
        return FloatArray(3) { at[it] + (eye[it] - at[it]) / d * f.radius }
    }

    /** A point at arm's length under the finger. */
    private fun airPoint(camera: Camera, f: Finger): FloatArray {
        // The projection's scale turns a screen position into a direction from the camera.
        val x = (f.x * 2f - 1f + projection[8]) / projection[0]
        val y = (1f - f.y * 2f + projection[9]) / projection[5]
        return camera.displayOrientedPose.transformPoint(
            floatArrayOf(x * AIR_DISTANCE, y * AIR_DISTANCE, -AIR_DISTANCE)
        )
    }

    private fun loadDepth(frame: Frame) {
        try {
            frame.acquireDepthImage16Bits().use { image ->
                val plane = image.planes[0]
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
                GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, plane.rowStride / 2)
                GLES30.glTexImage2D(
                    GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG8, image.width, image.height, 0,
                    GLES30.GL_RG, GLES30.GL_UNSIGNED_BYTE, plane.buffer
                )
                GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
                depthReady = true
            }
        } catch (_: NotYetAvailableException) {
            // The first few frames have no depth yet.
        }
    }

    // ---- Drawing -------------------------------------------------------------------------------

    private fun draw(size: Size, withStrokes: Boolean) {
        val c = core ?: return
        GLES30.glViewport(0, 0, size.width, size.height)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(backgroundProgram)
        bindSampler(backgroundProgram, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        setUv(backgroundProgram)
        c.draw(backgroundProgram)
        if (!withStrokes || strokes.isEmpty()) return

        GLES30.glUseProgram(strokeProgram)
        bindSampler(strokeProgram, "depth", 1, GLES30.GL_TEXTURE_2D, depthTexture)
        setUv(strokeProgram)
        GLES30.glUniform2f(
            location(strokeProgram, "size"), size.width.toFloat(), size.height.toFloat()
        )
        GLES30.glUniform1f(location(strokeProgram, "useDepth"), if (depthReady) 1f else 0f)
        GLES30.glUniformMatrix4fv(location(strokeProgram, "projection"), 1, false, projection, 0)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        // No depth buffer: far strokes first, so nearer ones cover them.
        val order = strokes.filter { it.indexCount > 0 && it.anchor.trackingState != TrackingState.STOPPED }
            .sortedByDescending { distance(it.anchor.pose.translation, eye()) }
        for (stroke in order) {
            stroke.anchor.pose.toMatrix(model, 0)
            Matrix.multiplyMM(modelView, 0, view, 0, model, 0)
            GLES30.glUniformMatrix4fv(location(strokeProgram, "modelView"), 1, false, modelView, 0)
            val color = stroke.color
            GLES30.glUniform3f(
                location(strokeProgram, "tint"),
                (color shr 16 and 255) / 255f, (color shr 8 and 255) / 255f, (color and 255) / 255f
            )
            val pos = GLES30.glGetAttribLocation(strokeProgram, "pos")
            val normal = GLES30.glGetAttribLocation(strokeProgram, "normal")
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stroke.vertexBuffer)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, stroke.indexBuffer)
            GLES30.glEnableVertexAttribArray(pos)
            GLES30.glEnableVertexAttribArray(normal)
            GLES30.glVertexAttribPointer(pos, 3, GLES30.GL_FLOAT, false, VERTEX_BYTES, 0)
            GLES30.glVertexAttribPointer(normal, 3, GLES30.GL_FLOAT, false, VERTEX_BYTES, NORMAL_OFFSET)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, stroke.indexCount, GLES30.GL_UNSIGNED_INT, 0)
            GLES30.glDisableVertexAttribArray(pos)
            GLES30.glDisableVertexAttribArray(normal)
        }
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    private fun eye(): FloatArray {
        // The camera's place, from the view matrix: minus its turn undone on its shift.
        return FloatArray(3) { -(view[it * 4] * view[12] + view[it * 4 + 1] * view[13] + view[it * 4 + 2] * view[14]) }
    }

    /** Where the screen's bottom left corner, and its right and up edges, lie in the picture. */
    private fun setUv(program: Int) {
        val x = uvs.get(0)
        val y = uvs.get(1)
        GLES30.glUniform2f(location(program, "origin"), x, y)
        GLES30.glUniform4f(
            location(program, "axes"), uvs.get(2) - x, uvs.get(3) - y, uvs.get(4) - x, uvs.get(5) - y
        )
    }

    private fun location(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)

    private fun upload(stroke: Stroke) {
        val vertices = Tube.vertices(stroke.points, stroke.radius)
        val indices = Tube.indices(vertices.size)
        if (stroke.vertexBuffer == 0) {
            val ids = IntArray(2)
            GLES30.glGenBuffers(2, ids, 0)
            stroke.vertexBuffer = ids[0]
            stroke.indexBuffer = ids[1]
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stroke.vertexBuffer)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, vertices.size * Float.SIZE_BYTES,
            floats(vertices.size).apply { put(vertices).rewind() }, GLES30.GL_DYNAMIC_DRAW
        )
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, stroke.indexBuffer)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * Int.SIZE_BYTES,
            ByteBuffer.allocateDirect(indices.size * Int.SIZE_BYTES).order(ByteOrder.nativeOrder())
                .asIntBuffer().apply { put(indices).rewind() },
            GLES30.GL_DYNAMIC_DRAW
        )
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        stroke.indexCount = indices.size
        stroke.dirty = false
    }

    private fun delete(stroke: Stroke) {
        stroke.anchor.detach()
        if (stroke.vertexBuffer != 0) {
            GLES30.glDeleteBuffers(2, intArrayOf(stroke.vertexBuffer, stroke.indexBuffer), 0)
        }
    }

    private fun dropWindow() {
        val c = core ?: return
        c.makeCurrentOffscreen()
        window?.let { c.destroy(it) }
        window = null
    }

    // ---- Saving --------------------------------------------------------------------------------

    private fun savePhoto(request: PhotoRequest, withStrokes: Boolean) {
        val w = VIDEO_SIZE.width
        val h = VIDEO_SIZE.height
        val ids = IntArray(2)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glGenFramebuffers(1, ids, 1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, w, h)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ids[1])
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, ids[0], 0
        )
        draw(VIDEO_SIZE, withStrokes)
        val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteFramebuffers(1, ids, 1)
        GLES30.glDeleteTextures(1, ids, 0)
        Thread {
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(pixels.apply { rewind() })
            // GL rows start at the bottom; then turn the picture the way the phone was held.
            val turn = BitmapMatrix().apply {
                postScale(1f, -1f)
                postRotate(request.degrees.toFloat())
            }
            val upright = Bitmap.createBitmap(raw, 0, 0, w, h, turn, true)
            val uri = saveGroupPhoto(context.contentResolver, upright, "ardoodle")
            Log.d(TAG, "Saved photo $uri")
            if (uri != null) _state.update { it.copy(saved = it.saved + 1) }
        }.start()
    }

    private fun startRecordingNow(deviceDegrees: Int) {
        val c = core ?: return
        if (recorder != null || !resumed) return
        try {
            val name = "JCA-recording-ArDoodle-${System.currentTimeMillis()}.mp4"
            val uri = context.contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            ) ?: error("MediaStore refused the video")
            outputUri = uri
            val fd = context.contentResolver.openFileDescriptor(uri, "rw") ?: error("No file for $uri")
            output = fd
            val sound = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val r = MediaRecorder(context).also { recorder = it }
            if (sound) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setOutputFile(fd.fileDescriptor)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(VIDEO_SIZE.width, VIDEO_SIZE.height)
            r.setVideoFrameRate(FPS)
            r.setVideoEncodingBitRate(BITRATE)
            if (sound) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioSamplingRate(48_000)
                r.setAudioEncodingBitRate(192_000)
            }
            // The frames are upright in portrait; a turned phone needs the video turned back.
            r.setOrientationHint(deviceDegrees)
            r.prepare()
            recorderSurface = r.surface
            recorderWindow = c.windowSurface(r.surface)
            r.start()
            _state.update { it.copy(recordingSinceMillis = SystemClock.elapsedRealtime()) }
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't start recording", e)
            endRecording(keep = false)
        }
    }

    private fun stopRecordingNow() {
        val r = recorder ?: return
        // Stopping right after starting has no frames; nothing worth keeping.
        val kept = runCatching { r.stop() }.isSuccess
        endRecording(keep = kept)
    }

    private fun endRecording(keep: Boolean) {
        core?.let { c ->
            c.makeCurrentOffscreen()
            recorderWindow?.let { c.destroy(it) }
        }
        recorderWindow = null
        recorder?.release()
        recorder = null
        recorderSurface?.release()
        recorderSurface = null
        output?.close()
        output = null
        outputUri?.let { uri ->
            if (keep) {
                context.contentResolver.update(
                    uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null
                )
            } else {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        }
        outputUri = null
        _state.update {
            it.copy(recordingSinceMillis = null, saved = if (keep) it.saved + 1 else it.saved)
        }
    }

    private fun distance(a: FloatArray, b: FloatArray) =
        kotlin.math.sqrt((0..2).sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() }).toFloat()

    private fun floats(count: Int): FloatBuffer =
        ByteBuffer.allocateDirect(count * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

    companion object {
        /** The upright portrait picture that is recorded and saved. */
        private val VIDEO_SIZE = Size(1080, 1920)
        const val ASPECT = 1080f / 1920f

        private const val MAX_PIXELS = 1920 * 1080
        private const val FPS = 30
        private const val BITRATE = 20_000_000
        private const val OPEN_TRIES = 25
        private const val RETRY_MS = 200L
        private const val CLOSE_WAIT_SECONDS = 3L

        // Meters.
        private const val NEAR = 0.05f
        private const val FAR = 50f
        private const val AIR_DISTANCE = 0.5f
        private const val MAX_SURFACE = 5f
        private const val MIN_STEP = 0.003f
        private const val SMOOTH = 0.6f

        private const val VERTEX_BYTES = Tube.FLOATS_PER_VERTEX * Float.SIZE_BYTES
        private const val NORMAL_OFFSET = 3 * Float.SIZE_BYTES

        private const val BACKGROUND = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
uniform samplerExternalOES cam;
uniform vec2 origin;
uniform vec4 axes;
out vec4 color;
void main() {
    color = vec4(texture(cam, origin + uv.x * axes.xy + uv.y * axes.zw).rgb, 1.0);
}
"""
        private const val STROKE_VERTEX = """#version 300 es
in vec3 pos;
in vec3 normal;
uniform mat4 modelView;
uniform mat4 projection;
out vec3 n;
out float away;
void main() {
    vec4 p = modelView * vec4(pos, 1.0);
    n = mat3(modelView) * normal;
    away = -p.z;
    gl_Position = projection * p;
}
"""
        private const val STROKE_FRAGMENT = """#version 300 es
precision highp float;
in vec3 n;
in float away;
uniform vec3 tint;
uniform sampler2D depth;
uniform float useDepth;
uniform vec2 size;
uniform vec2 origin;
uniform vec4 axes;
out vec4 color;
void main() {
    if (useDepth > 0.5) {
        vec2 at = gl_FragCoord.xy / size;
        vec2 raw = texture(depth, origin + at.x * axes.xy + at.y * axes.zw).rg;
        float real = dot(raw, vec2(255.0, 65280.0)) / 1000.0;
        // Hidden when something real is clearly nearer. Zero means the distance isn't known.
        if (real > 0.0 && away > real * 1.06 + 0.03) discard;
    }
    vec3 u = normalize(n);
    float light = 0.62 + 0.38 * max(dot(u, normalize(vec3(-0.3, 0.8, 0.6))), 0.0);
    float shine = pow(max(dot(u, normalize(vec3(-0.2, 0.6, 0.9))), 0.0), 24.0);
    color = vec4(tint * light + 0.25 * shine, 1.0);
}
"""
    }
}
