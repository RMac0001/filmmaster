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
import kotlin.math.abs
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
        Filters.selected.value?.let {
            ActiveFilter(it.params, Filters.strength.value, Filters.grain.value, it.name)
        }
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
        fun create(
            targets: Int,
            filtered: Boolean = true,
            framing: Boolean = false
        ): LiveLookEffect {
            current?.processor?.releaseLater()
            SelfieFraming.current = null
            return LiveLookEffect(targets, LiveLookProcessor(filtered, framing)).also { current = it }
        }
    }
}

private class LiveLookProcessor(
    private val filtered: Boolean,
    private val framing: Boolean
) : SurfaceProcessor {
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
    private val wholeMatrix = FloatArray(16)
    private val mover = FramingMover()
    private val stamp = StampLayer()
    private val stickers = if (filtered) StickerLayer(executor) else null
    private var inputSize = Size(1, 1)
    private var frames = 0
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
        stickers?.track(core, cameraTexture, inputSize, framing)
        val filter = if (filtered) Filters.selected.value else null
        if (filter != null && filter.params != lutParams || lutParams == null) {
            lutParams = filter?.params ?: FilterParams()
            uploadLut(lut, lutParams!!)
        }
        val strength = if (filter == null) 0f else Filters.strength.value
        val grain = if (filter == null) 0f else Filters.grain.value
        frames = (frames + 1) % GRAIN_FRAMES
        if (framing) moveFraming(st.timestamp)
        for ((output, target) in outputs) {
            output.updateTransformMatrix(wholeMatrix, stMatrix)
            wholeMatrix.copyInto(outputMatrix)
            if (framing) crop(outputMatrix, target)
            if (!core.makeCurrent(target.surface)) continue
            GLES30.glViewport(0, 0, target.size.width, target.size.height)
            GLES30.glUseProgram(program)
            bindSampler(program, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
            bindSampler(program, "lut", 1, GLES30.GL_TEXTURE_3D, lut)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "strength"), strength)
            setGrain(program, target.size.width, target.size.height, grain, frames.toFloat())
            GLES30.glUniformMatrix4fv(
                GLES30.glGetUniformLocation(program, "st"), 1, false, outputMatrix, 0
            )
            core.draw(program)
            stickers?.draw(core, target.size, outputMatrix, inputSize, wholeMatrix)
            if (target.video) stamp.draw(core, target.size, wholeMatrix)
            core.swap(target.surface, st.timestamp)
        }
        core.makeCurrentOffscreen()
    }

    /** The part of the sensor's picture an output shows: its middle and its size, as fractions. */
    private class Shown(m: FloatArray) {
        val x = (m[0] + m[4]) / 2 + m[12]
        val y = (m[1] + m[5]) / 2 + m[13]
        val width = abs(m[0]) + abs(m[4])
        val height = abs(m[1]) + abs(m[5])
    }

    /** FilmMaster: Selfie Framing's next crop, from the faces the sticker layer follows. */
    private fun moveFraming(nanos: Long) {
        val output = outputs.entries.firstOrNull { !it.value.video } ?: outputs.entries.firstOrNull()
            ?: return
        output.key.updateTransformMatrix(wholeMatrix, stMatrix)
        val shown = Shown(wholeMatrix)
        val degrees = Upright.shotRotation()
        val sideways = degrees % 180 != 0
        val width = shown.width * inputSize.width
        val height = shown.height * inputSize.height
        val uprightWidth = if (sideways) height else width
        val uprightHeight = if (sideways) width else height
        val heads = stickers?.frames().orEmpty().map { face ->
            val p = Upright.toBuffer(
                (face.x / inputSize.width - shown.x) / shown.width,
                (face.y / inputSize.height - shown.y) / shown.height,
                -degrees
            )
            val across = face.unit / uprightWidth
            val down = face.unit / uprightHeight
            HeadBox(
                0.5f + p.x - HEAD_SIDE * across,
                0.5f + p.y - HEAD_UP * down,
                0.5f + p.x + HEAD_SIDE * across,
                0.5f + p.y + HEAD_DOWN * down
            )
        }
        // Drawing on the picture needs it to hold still.
        SelfieFraming.current = mover.step(heads, hold = Stickers.drawing.value, nanos)
    }

    /** Narrows [m], an output's matrix, to Selfie Framing's crop. */
    private fun crop(m: FloatArray, target: Target) {
        val now = mover.now
        val shown = Shown(m)
        val off = Upright.toBuffer(now.x - 0.5f, now.y - 0.5f, Upright.shotRotation())
        val dx = off.x * shown.width
        val dy = off.y * shown.height
        if (!target.video) {
            // The same crop in the viewfinder's own picture, for tap to focus.
            val a = (dx * m[0] + dy * m[1]) / (m[0] * m[0] + m[1] * m[1])
            val b = (dx * m[4] + dy * m[5]) / (m[4] * m[4] + m[5] * m[5])
            SelfieFraming.inView = Framing(0.5f + a, 0.5f - b, now.size)
            SelfieFraming.viewWidth = target.size.width.toFloat()
            SelfieFraming.viewHeight = target.size.height.toFloat()
        }
        for (i in intArrayOf(0, 1, 4, 5)) m[i] *= now.size
        m[12] = shown.x + dx - (m[0] + m[4]) / 2
        m[13] = shown.y + dy - (m[1] + m[5]) / 2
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

        /** Frames until the dancing grain repeats. */
        const val GRAIN_FRAMES = 61

        /** A head around the eyes, in units of the distance between them. */
        const val HEAD_SIDE = 1.2f
        const val HEAD_UP = 1.6f
        const val HEAD_DOWN = 2f
    }
}
