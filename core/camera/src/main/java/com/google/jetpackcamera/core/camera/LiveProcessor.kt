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
package com.google.jetpackcamera.core.camera

import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import java.util.concurrent.Executor

/**
 * FilmMaster: the OpenGL side of a live camera effect. It takes the camera's frames as an external
 * texture and gives each output (viewfinder, video, photo) a surface to draw on; the subclass only
 * draws. Everything runs on its own thread, [executor], where the OpenGL context lives.
 */
internal abstract class LiveProcessor(threadName: String) : SurfaceProcessor {
    private val thread = HandlerThread(threadName).apply { start() }
    private val handler = Handler(thread.looper)
    val executor = Executor { handler.post(it) }

    private var egl: EglCore? = null
    private var surfaceTexture: SurfaceTexture? = null
    protected val outputs = mutableMapOf<SurfaceOutput, Target>()

    protected var released = false
        private set

    /** The camera's frame, an external texture, and its size. */
    protected var cameraTexture = 0
        private set
    protected var inputSize = Size(1, 1)
        private set

    /** The camera frame's own texture matrix. */
    protected val stMatrix = FloatArray(16)

    protected class Target(val surface: EGLSurface, val size: Size, val video: Boolean)

    /** Makes the programs and textures; called once, with the context current. */
    protected abstract fun setUp(core: EglCore)

    /** Draws the frame in [cameraTexture], taken at [nanos], into every one of [outputs]. */
    protected abstract fun draw(core: EglCore, nanos: Long)

    /** A new camera input is about to be connected. */
    protected open fun onNewInput(request: SurfaceRequest) = Unit

    /** Closes what isn't OpenGL; deleting the context frees the textures and programs. */
    protected open fun onRelease() = Unit

    private fun gl(): EglCore = egl ?: EglCore().also { core ->
        egl = core
        setUp(core)
    }

    /** Makes the context current between frames, unless it is already gone. */
    protected fun makeCurrentOffscreen() {
        egl?.makeCurrentOffscreen()
    }

    override fun onInputSurface(request: SurfaceRequest) {
        if (released) {
            request.willNotProvideSurface()
            return
        }
        gl().makeCurrentOffscreen()
        releaseInput()
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        cameraTexture = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        textureParameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val st = SurfaceTexture(cameraTexture).apply {
            setDefaultBufferSize(request.resolution.width, request.resolution.height)
            setOnFrameAvailableListener({ drawFrame() }, handler)
        }
        val surface = Surface(st)
        surfaceTexture = st
        inputSize = request.resolution
        onNewInput(request)
        request.provideSurface(surface, executor) {
            st.release()
            surface.release()
            if (surfaceTexture === st) surfaceTexture = null
        }
    }

    override fun onOutputSurface(output: SurfaceOutput) {
        if (released) {
            output.close()
            return
        }
        val core = gl()
        val surface = output.getSurface(executor) {
            outputs.remove(output)?.let { core.destroy(it.surface) }
            output.close()
        }
        outputs[output] = Target(
            core.windowSurface(surface),
            output.size,
            video = output.targets and CameraEffect.VIDEO_CAPTURE != 0
        )
    }

    private fun drawFrame() {
        val core = egl ?: return
        val st = surfaceTexture ?: return
        if (released) return
        core.makeCurrentOffscreen()
        try {
            st.updateTexImage()
        } catch (e: RuntimeException) {
            return
        }
        st.getTransformMatrix(stMatrix)
        draw(core, st.timestamp)
        core.makeCurrentOffscreen()
    }

    private fun releaseInput() {
        surfaceTexture?.setOnFrameAvailableListener(null)
        if (cameraTexture != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(cameraTexture), 0)
            cameraTexture = 0
        }
    }

    /** Releases everything a little later, once CameraX has moved to the next effect. */
    fun releaseLater() {
        handler.postDelayed({ release() }, RELEASE_DELAY_MS)
    }

    private fun release() {
        if (released) return
        released = true
        onRelease()
        egl?.let { core ->
            core.makeCurrentOffscreen()
            outputs.forEach { (output, target) ->
                core.destroy(target.surface)
                output.close()
            }
            outputs.clear()
            releaseInput()
            core.release()
        }
        egl = null
        thread.quitSafely()
    }

    private companion object {
        const val RELEASE_DELAY_MS = 3_000L
    }
}
