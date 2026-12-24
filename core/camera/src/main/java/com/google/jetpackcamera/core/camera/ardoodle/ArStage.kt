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
import android.content.Context
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val TAG = "ArStage"

/**
 * FilmMaster: an ARCore session (free, on the phone) with its camera picture on screen, for AR
 * Doodle, 3D Scan and Measure. Runs its own camera session; everything but the public calls is on
 * one GL thread.
 */
abstract class ArStage internal constructor(protected val context: Context) {
    private val thread = HandlerThread("FilmMasterAr").apply { start() }
    protected val handler = Handler(thread.looper)

    @Volatile
    private var running = false

    // GL thread only from here.
    internal var core: EglCore? = null
        private set
    private var session: Session? = null
    protected var resumed = false
        private set
    private var installAsked = false
    private var window: EGLSurface? = null
    protected var windowSize = Size(1, 1)
        private set
    private var cameraTexture = 0
    private var backgroundProgram = 0
    private var lastStatus: Pair<String?, Boolean>? = null

    private val ndc = floats(6).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f)).rewind() }
    private val uvs = floats(6)
    protected val view = FloatArray(16)
    protected val projection = FloatArray(16)

    // ---- What each screen adds -----------------------------------------------------------------

    /** Whether the pictures the app can read should be as big as they come. */
    protected open val sharpPhotos = false

    /** Sets what this screen needs beyond autofocus. */
    protected abstract fun configure(session: Session, config: Config)

    /** The GL context is new: make programs and textures. */
    internal abstract fun onCore(core: EglCore)

    /** [hint] is what to tell the person, or null while all is well. */
    protected abstract fun onStatus(hint: String?, ready: Boolean)

    /** A new camera frame, with the GL context current but no window. */
    protected abstract fun onFrame(
        session: Session,
        frame: Frame,
        camera: Camera,
        tracking: Boolean
    )

    /** Draws the camera picture and whatever goes over it into the bound target. */
    protected abstract fun draw(size: Size, tracking: Boolean)

    /** The window has been drawn. */
    protected open fun onDrawn(tracking: Boolean) = Unit

    /** The session is about to pause. */
    protected open fun onPausing() = Unit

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
        handler.post(::pauseNow)
    }

    private fun pauseNow() {
        onPausing()
        if (resumed) runCatching { session?.pause() }
        resumed = false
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

    /** Closes the camera before returning, so the main camera screen can have it. */
    fun close() {
        running = false
        blocking {
            pauseNow()
            session?.close()
            session = null
            dropWindow()
            core?.release()
            core = null
        }
        thread.quitSafely()
    }

    private fun blocking(work: () -> Unit) {
        val done = CountDownLatch(1)
        handler.post {
            try {
                work()
            } finally {
                done.countDown()
            }
        }
        done.await(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)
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
            nextFrame()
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
        ).maxWith(
            compareBy<CameraConfig> { config ->
                if (sharpPhotos) config.imageSize.width * config.imageSize.height else 0
            }.thenBy { config ->
                // The sharpest picture up to 1080p, at 30 frames a second.
                val pixels = config.textureSize.width * config.textureSize.height
                (if (pixels <= MAX_PIXELS) pixels else 0) + if (config.fpsRange.upper <= 30) 1 else 0
            }
        )
        s.configure(
            Config(s).apply {
                focusMode = Config.FocusMode.AUTO
                updateMode = Config.UpdateMode.BLOCKING
                lightEstimationMode = Config.LightEstimationMode.DISABLED
                configure(s, this)
            }
        )
        Log.d(TAG, "Camera ${s.cameraConfig.textureSize}, picture ${s.cameraConfig.imageSize}")
        session = s
        return s
    }

    private fun ensureCore(): EglCore? {
        core?.let { return it }
        return try {
            EglCore().also { c ->
                core = c
                backgroundProgram = c.program(BACKGROUND)
                val ids = IntArray(1)
                GLES30.glGenTextures(1, ids, 0)
                cameraTexture = ids[0]
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
                textureParameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
                onCore(c)
            }
        } catch (e: Exception) {
            fail("AR can't draw on this phone", e)
            null
        }
    }

    private fun fail(message: String, e: Exception) {
        Log.e(TAG, message, e)
        onStatus(message, false)
    }

    private fun dropWindow() {
        val c = core ?: return
        c.makeCurrentOffscreen()
        window?.let { c.destroy(it) }
        window = null
    }

    // ---- Each frame ----------------------------------------------------------------------------

    private val frames = Runnable(::frame)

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
                }
                onFrame(s, frame, camera, tracking)
                window?.let { surface ->
                    if (c.makeCurrent(surface)) {
                        draw(windowSize, tracking)
                        c.swap(surface, System.nanoTime())
                    }
                }
                onDrawn(tracking)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame skipped", e)
            nextFrame(AFTER_FAILURE_MS)
            return
        }
        // The session waits for the next camera frame, so this can go straight on.
        nextFrame()
    }

    /** Only ever one frame is waiting, also after a quick pause and resume. */
    private fun nextFrame(delayMs: Long = 0) {
        handler.removeCallbacks(frames)
        handler.postDelayed(frames, delayMs)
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
        val status = hint to tracking
        if (status != lastStatus) {
            lastStatus = status
            onStatus(hint, tracking)
        }
    }

    // ---- Drawing -------------------------------------------------------------------------------

    /** Fills the bound target with the camera picture. */
    protected fun drawPicture(size: Size) {
        GLES30.glViewport(0, 0, size.width, size.height)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(backgroundProgram)
        bindSampler(backgroundProgram, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        setUv(backgroundProgram)
        core?.draw(backgroundProgram)
    }

    protected fun eye(): FloatArray {
        // The camera's place, from the view matrix: minus its turn undone on its shift.
        return FloatArray(3) { -(view[it * 4] * view[12] + view[it * 4 + 1] * view[13] + view[it * 4 + 2] * view[14]) }
    }

    /** Where the screen's bottom left corner, and its right and up edges, lie in the picture. */
    protected fun setUv(program: Int) {
        val x = uvs.get(0)
        val y = uvs.get(1)
        GLES30.glUniform2f(location(program, "origin"), x, y)
        GLES30.glUniform4f(
            location(program, "axes"), uvs.get(2) - x, uvs.get(3) - y, uvs.get(4) - x, uvs.get(5) - y
        )
    }

    protected fun location(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)

    protected fun floats(count: Int): FloatBuffer =
        ByteBuffer.allocateDirect(count * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

    protected companion object {
        // Meters.
        internal const val NEAR = 0.05f
        private const val FAR = 50f

        private const val MAX_PIXELS = 1920 * 1080
        private const val OPEN_TRIES = 25
        private const val RETRY_MS = 200L
        private const val AFTER_FAILURE_MS = 100L
        private const val CLOSE_WAIT_SECONDS = 3L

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
    }
}
