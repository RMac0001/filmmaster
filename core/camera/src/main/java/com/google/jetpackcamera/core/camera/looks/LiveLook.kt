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
package com.google.jetpackcamera.core.camera.looks

import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import java.util.concurrent.Executor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine

private const val TAG = "LiveLook"

/** FilmMaster: whether Photo or Video needs [LiveLookEffect] drawing its picture. */
object LiveLook {
    val wanted: Flow<Boolean> = combine(
        Filters.selected,
        Stickers.sticker,
        Stickers.strokes,
        Stickers.drawing
    ) { filter, sticker, strokes, drawing ->
        filter != null || sticker != null || strokes.isNotEmpty() || drawing
    }.distinctUntilChanged()

    /** The stickers and doodles for a photo taken now, or null. */
    internal fun photoStickers(): PhotoStickers? {
        val sticker = Stickers.sticker.value
        val strokes = Stickers.strokes.value
        if (sticker == null && strokes.isEmpty()) return null
        return PhotoStickers(sticker, strokes, Upright.shotRotation() - Upright.viewRotation)
    }

    /** The filter for a photo taken now, or null. */
    internal fun photoFilter(): ActiveFilter? =
        Filters.selected.value?.let { ActiveFilter(it.params, Filters.strength.value) }
}

/**
 * FilmMaster: draws the chosen filter, stickers and doodles into the viewfinder and the video.
 * They can change while it runs, even while recording; only going from none of them to one needs a
 * new camera session.
 */
internal class LiveLookEffect private constructor(
    targets: Int,
    private val processor: LiveLookProcessor
) : CameraEffect(
    targets,
    processor.executor,
    processor,
    { error -> Log.w(TAG, "Filter effect error", error) }
) {
    companion object {
        private var current: LiveLookEffect? = null

        /**
         * A new effect, which only adds the date/time stamp when not [filtered]. The previous one
         * is released once its session is gone.
         */
        @Synchronized
        fun create(targets: Int, filtered: Boolean = true): LiveLookEffect {
            current?.processor?.releaseLater()
            return LiveLookEffect(targets, LiveLookProcessor(filtered)).also { current = it }
        }
    }
}

private class LiveLookProcessor(private val filtered: Boolean) : SurfaceProcessor {
    private val thread = HandlerThread("FilmMasterLook").apply { start() }
    private val handler = Handler(thread.looper)
    val executor = Executor { handler.post(it) }

    private var egl: EglCore? = null
    private var released = false
    private var program = 0
    private var lut = 0
    private var lutParams: FilterParams? = null
    private var cameraTexture = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val stMatrix = FloatArray(16)
    private val outputMatrix = FloatArray(16)
    private val stamp = StampLayer()
    private val stickers = if (filtered) StickerLayer(executor) else null
    private var inputSize = Size(1, 1)
    private val outputs = mutableMapOf<SurfaceOutput, Target>()

    private class Target(val surface: EGLSurface, val size: Size, val video: Boolean)

    private fun gl(): EglCore = egl ?: EglCore().also { core ->
        egl = core
        program = core.program(LookShaders.LIVE)
        lut = lutTexture()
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
        stickers?.track(core, cameraTexture, inputSize)
        val filter = if (filtered) Filters.selected.value else null
        if (filter != null && filter.params != lutParams || lutParams == null) {
            lutParams = filter?.params ?: FilterParams()
            uploadLut(lut, lutParams!!)
        }
        val strength = if (filter == null) 0f else Filters.strength.value
        for ((output, target) in outputs) {
            output.updateTransformMatrix(outputMatrix, stMatrix)
            if (!core.makeCurrent(target.surface)) continue
            GLES30.glViewport(0, 0, target.size.width, target.size.height)
            GLES30.glUseProgram(program)
            bindSampler(program, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
            bindSampler(program, "lut", 1, GLES30.GL_TEXTURE_3D, lut)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "strength"), strength)
            GLES30.glUniformMatrix4fv(
                GLES30.glGetUniformLocation(program, "st"), 1, false, outputMatrix, 0
            )
            core.draw(program)
            stickers?.draw(core, target.size, outputMatrix, inputSize)
            if (target.video) stamp.draw(core, target.size, outputMatrix)
            core.swap(target.surface, st.timestamp)
        }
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
        stickers?.close()
        egl?.let { core ->
            core.makeCurrentOffscreen()
            outputs.forEach { (output, target) ->
                core.destroy(target.surface)
                output.close()
            }
            outputs.clear()
            releaseInput()
            // Deleting the context frees the textures and programs made in it.
            core.release()
        }
        egl = null
        thread.quitSafely()
    }

    private companion object {
        const val RELEASE_DELAY_MS = 3_000L
    }
}
