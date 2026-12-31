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

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix as BitmapMatrix
import android.media.MediaRecorder
import android.net.Uri
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.Surface
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.jetpackcamera.core.camera.group.saveGroupPhoto
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import com.google.jetpackcamera.core.common.mediaFilename
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "ArDoodle"

/**
 * FilmMaster: AR Doodle. Draws in the room with a finger: ARCore (free, on the phone) tracks the
 * camera, so each stroke stays where it was drawn while the phone moves, and real things in front
 * hide it. Everything but the public calls is on [ArStage]'s GL thread.
 */
class ArDoodleEngine(context: Context) : ArStage(context) {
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

    /** Where the finger is on the viewfinder (0 to 1), or null when it's up. */
    @Volatile
    private var finger: Finger? = null

    // GL thread only from here.
    private var depthTexture = 0
    private var depthOn = false
    private var depthReady = false
    private var strokeProgram = 0
    private val strokes = ArrayList<Stroke>()
    private var current: Stroke? = null
    private var photo: PhotoRequest? = null

    private var recorder: MediaRecorder? = null
    private var recorderSurface: Surface? = null
    private var recorderWindow: EGLSurface? = null
    private var output: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null

    private val model = FloatArray(16)
    private val modelView = FloatArray(16)

    // ---- Called from the screen ----------------------------------------------------------------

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

    // ---- Each frame ----------------------------------------------------------------------------

    override fun onPausing() {
        finger = null
        stopRecordingNow()
        endStroke()
    }

    override fun configure(session: Session, config: Config) {
        depthOn = session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
        if (depthOn) config.depthMode = Config.DepthMode.AUTOMATIC
        config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
    }

    override fun onCore(core: EglCore) {
        strokeProgram = core.program(STROKE_VERTEX, STROKE_FRAGMENT)
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        depthTexture = ids[0]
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

    override fun onStatus(hint: String?, ready: Boolean) =
        _state.update { it.copy(hint = hint, ready = ready) }

    override fun onFrame(session: Session, frame: Frame, camera: Camera, tracking: Boolean) {
        if (tracking) {
            if (depthOn) loadDepth(frame)
            follow(session, frame, camera)
        }
        strokes.forEach { if (it.dirty) upload(it) }
        photo?.let {
            photo = null
            savePhoto(it, tracking)
        }
    }

    override fun onDrawn(tracking: Boolean) {
        val c = core ?: return
        recorderWindow?.let { surface ->
            if (c.makeCurrent(surface)) {
                draw(VIDEO_SIZE, tracking)
                c.swap(surface, System.nanoTime())
            }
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

    override fun draw(size: Size, tracking: Boolean) {
        drawPicture(size)
        if (!tracking || strokes.isEmpty()) return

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
            val name = mediaFilename("ArDoodle", ".mp4")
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

    companion object {
        /** The upright portrait picture that is recorded and saved. */
        private val VIDEO_SIZE = Size(1080, 1920)
        const val ASPECT = 1080f / 1920f

        private const val FPS = 30
        private const val BITRATE = 20_000_000

        // Meters.
        private const val AIR_DISTANCE = 0.5f
        private const val MAX_SURFACE = 5f
        private const val MIN_STEP = 0.003f
        private const val SMOOTH = 0.6f

        private const val VERTEX_BYTES = Tube.FLOATS_PER_VERTEX * Float.SIZE_BYTES
        private const val NORMAL_OFFSET = 3 * Float.SIZE_BYTES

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
