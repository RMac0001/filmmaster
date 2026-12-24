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
package com.google.jetpackcamera.core.camera.portrait

import com.google.jetpackcamera.core.camera.looks.StampLayer
import com.google.jetpackcamera.core.camera.looks.Upright
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "PortraitEffect"

/**
 * FilmMaster: blurs the background behind people as the camera streams, for Portrait's
 * viewfinder and (Phase 5 step 3) Cinematic Blur video. Each frame: a quarter-size copy of the
 * picture is blurred like a lens (PortraitShaders.BOKEH), then every output gets the sharp
 * picture over the blur, cut by ML Kit's selfie mask. The mask is worked out from a small upright
 * copy every other frame and eased between updates so its edge doesn't flicker.
 */
internal class PortraitEffect private constructor(
    targets: Int,
    private val processor: PortraitProcessor
) : CameraEffect(
    targets,
    processor.executor,
    processor,
    { error -> Log.w(TAG, "Portrait effect error", error) }
) {
    companion object {
        private var current: PortraitEffect? = null

        /**
         * A new effect for [targets]; the previous one is released once its session is gone.
         * [looks] applies Portrait's light looks; without it the blur alone.
         */
        @Synchronized
        fun create(targets: Int, looks: Boolean): PortraitEffect {
            current?.processor?.releaseLater()
            return PortraitEffect(targets, PortraitProcessor(looks)).also { current = it }
        }
    }
}

private class PortraitProcessor(private val looks: Boolean) : SurfaceProcessor {
    private val thread = HandlerThread("FilmMasterPortrait").apply { start() }
    private val handler = Handler(thread.looper)
    val executor = Executor { handler.post(it) }

    private var egl: EglCore? = null
    private var released = false

    // Programs.
    private var copyProgram = 0
    private var uprightProgram = 0
    private var bokehProgram = 0
    private var compositeProgram = 0

    // The camera's input.
    private var cameraTexture = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var inputSize = Size(0, 0)
    private var rotation = 0
    private val stMatrix = FloatArray(16)

    // b (texture coordinate before the SurfaceTexture matrix) to the upright mask, and back.
    private val bToQ = FloatArray(16)
    private val qToB = FloatArray(16)

    /** The picture's size laid out in b, which the SurfaceTexture matrix may have turned. */
    private var bSize = Size(0, 0)

    // Working textures.
    private var smallTexture = 0
    private var smallFramebuffer = 0
    private var blurTexture = 0
    private var blurFramebuffer = 0
    private var smallSize = Size(0, 0)
    private var analysisTexture = 0
    private var analysisFramebuffer = 0
    private var analysisSize = Size(0, 0)
    private var analysisPixels: ByteBuffer? = null
    private var maskTexture = 0
    private var maskSize = Size(1, 1)
    private var smoothedMask: ByteArray? = null

    private val outputs = mutableMapOf<SurfaceOutput, Target>()
    private val outputMatrix = FloatArray(16)
    private val inverseSt = FloatArray(16)
    private val toB = FloatArray(16)

    private val segmenter: Segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .build()
    )
    private var segmenting = false
    private var frameCount = 0L

    private class Target(val surface: EGLSurface, val size: Size, val video: Boolean)

    /** The date/time stamp, on Cinematic Blur's video. */
    private val stamp = StampLayer()

    private fun gl(): EglCore = egl ?: EglCore().also { core ->
        egl = core
        copyProgram = core.program(PortraitShaders.OES_COPY)
        uprightProgram = core.program(PortraitShaders.OES_UPRIGHT)
        bokehProgram = core.program(PortraitShaders.BOKEH)
        compositeProgram = core.program(PortraitShaders.LIVE_COMPOSITE)
        maskTexture = texture2d(GLES30.GL_R8, 1, 1, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE)
        // Until the first mask arrives everything counts as subject: no blur.
        uploadMask(byteArrayOf(-1), Size(1, 1))
    }

    override fun onInputSurface(request: SurfaceRequest) {
        if (released) {
            request.willNotProvideSurface()
            return
        }
        val core = gl()
        core.makeCurrentOffscreen()
        releaseInput()
        val size = request.resolution
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        cameraTexture = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        textureParameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val st = SurfaceTexture(cameraTexture).apply {
            setDefaultBufferSize(size.width, size.height)
            setOnFrameAvailableListener({ drawFrame() }, handler)
        }
        val surface = Surface(st)
        surfaceTexture = st
        inputSurface = surface
        inputSize = size
        request.setTransformationInfoListener(executor) { info -> rotation = info.rotationDegrees }
        request.provideSurface(surface, executor) {
            st.release()
            surface.release()
            if (surfaceTexture === st) {
                surfaceTexture = null
                inputSurface = null
            }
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
        frameCount++
        updateMapping()

        // A quarter-size copy, then the lens blur of it.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, smallFramebuffer)
        GLES30.glViewport(0, 0, smallSize.width, smallSize.height)
        GLES30.glUseProgram(copyProgram)
        bindSampler(copyProgram, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glUniformMatrix4fv(
            GLES30.glGetUniformLocation(copyProgram, "st"), 1, false, stMatrix, 0
        )
        core.draw(copyProgram)

        if (!segmenting && frameCount % ANALYSIS_EVERY == 0L) analyze(core)

        val settings = Portrait.settings.value
        val longSide = max(bSize.width, bSize.height).toFloat()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, blurFramebuffer)
        GLES30.glViewport(0, 0, smallSize.width, smallSize.height)
        GLES30.glUseProgram(bokehProgram)
        bindSampler(bokehProgram, "src", 0, GLES30.GL_TEXTURE_2D, smallTexture)
        bindSampler(bokehProgram, "mask", 1, GLES30.GL_TEXTURE_2D, maskTexture)
        GLES30.glUniform2f(
            GLES30.glGetUniformLocation(bokehProgram, "radius"),
            settings.blurRadius * longSide / bSize.width,
            settings.blurRadius * longSide / bSize.height
        )
        GLES30.glUniformMatrix4fv(
            GLES30.glGetUniformLocation(bokehProgram, "bToQ"), 1, false, bToQ, 0
        )
        GLES30.glUniform1i(
            GLES30.glGetUniformLocation(bokehProgram, "style"), settings.style.ordinal
        )
        GLES30.glUniform1i(GLES30.glGetUniformLocation(bokehProgram, "taps"), PortraitShaders.LIVE_TAPS)
        // Whether up, as the phone is held, runs along b's x.
        val turned = kotlin.math.abs(bToQ[0]) < kotlin.math.abs(bToQ[4])
        val held = (Upright.shotRotation() - Upright.viewRotation) % 180 != 0
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(bokehProgram, "sideways"), if (turned != held) 1f else 0f
        )
        core.draw(bokehProgram)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        Matrix.invertM(inverseSt, 0, stMatrix, 0)
        for ((output, target) in outputs) {
            output.updateTransformMatrix(outputMatrix, stMatrix)
            Matrix.multiplyMM(toB, 0, inverseSt, 0, outputMatrix, 0)
            if (!core.makeCurrent(target.surface)) continue
            GLES30.glViewport(0, 0, target.size.width, target.size.height)
            GLES30.glUseProgram(compositeProgram)
            bindSampler(
                compositeProgram, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture
            )
            bindSampler(compositeProgram, "blurred", 1, GLES30.GL_TEXTURE_2D, blurTexture)
            bindSampler(compositeProgram, "mask", 2, GLES30.GL_TEXTURE_2D, maskTexture)
            GLES30.glUniformMatrix4fv(
                GLES30.glGetUniformLocation(compositeProgram, "st"), 1, false, stMatrix, 0
            )
            GLES30.glUniformMatrix4fv(
                GLES30.glGetUniformLocation(compositeProgram, "toB"), 1, false, toB, 0
            )
            GLES30.glUniformMatrix4fv(
                GLES30.glGetUniformLocation(compositeProgram, "bToQ"), 1, false, bToQ, 0
            )
            GLES30.glUniform1i(
                GLES30.glGetUniformLocation(compositeProgram, "light"),
                if (looks) settings.light.ordinal else PortraitLight.NATURAL.ordinal
            )
            // The blur goes into the video after it is saved, so that it can be changed later.
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(compositeProgram, "allSharp"),
                if (target.video && CinematicBlur.recordsClean) 1f else 0f
            )
            core.draw(compositeProgram)
            if (target.video) stamp.draw(core, target.size, outputMatrix)
            core.swap(target.surface, st.timestamp)
        }
        core.makeCurrentOffscreen()
    }

    /** Draws a small upright copy, reads it back and hands it to the segmenter. */
    private fun analyze(core: EglCore) {
        val sideways = rotation % 180 != 0
        val uprightW = if (sideways) inputSize.height else inputSize.width
        val uprightH = if (sideways) inputSize.width else inputSize.height
        val scale = ANALYSIS_LONG_SIDE.toFloat() / max(uprightW, uprightH)
        val size = Size(
            (uprightW * scale).roundToInt().coerceAtLeast(1),
            (uprightH * scale).roundToInt().coerceAtLeast(1)
        )
        if (size != analysisSize) {
            if (analysisTexture != 0) {
                GLES30.glDeleteFramebuffers(1, intArrayOf(analysisFramebuffer), 0)
                GLES30.glDeleteTextures(1, intArrayOf(analysisTexture), 0)
            }
            analysisTexture = texture2d(
                GLES30.GL_RGBA8, size.width, size.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
            )
            analysisFramebuffer = framebuffer(analysisTexture)
            analysisSize = size
            analysisPixels = ByteBuffer.allocateDirect(size.width * size.height * 4)
                .order(ByteOrder.nativeOrder())
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, analysisFramebuffer)
        GLES30.glViewport(0, 0, size.width, size.height)
        GLES30.glUseProgram(uprightProgram)
        bindSampler(uprightProgram, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glUniformMatrix4fv(
            GLES30.glGetUniformLocation(uprightProgram, "st"), 1, false, stMatrix, 0
        )
        GLES30.glUniformMatrix4fv(
            GLES30.glGetUniformLocation(uprightProgram, "qToB"), 1, false, qToB, 0
        )
        core.draw(uprightProgram)
        val pixels = analysisPixels!!
        pixels.rewind()
        GLES30.glReadPixels(
            0, 0, size.width, size.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels
        )
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)

        segmenting = true
        segmenter.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener(executor) { mask ->
                if (released) return@addOnSuccessListener
                val buffer = mask.buffer
                buffer.rewind()
                val count = mask.width * mask.height
                val size2 = Size(mask.width, mask.height)
                val previous = smoothedMask?.takeIf { it.size == count && size2 == maskSize }
                val raw = FloatArray(count) { buffer.float }
                // With nobody in view the whole picture would blur: keep it sharp instead.
                val nobody = raw.count { it > HALF } < count * MIN_PERSON_SHARE
                val bytes = ByteArray(count)
                for (i in 0 until count) {
                    val now = if (nobody) 255f else raw[i] * 255f
                    val eased = if (previous != null) {
                        (previous[i].toInt() and 0xFF) * (1f - EASE) + now * EASE
                    } else {
                        now
                    }
                    bytes[i] = eased.roundToInt().coerceIn(0, 255).toByte()
                }
                smoothedMask = bytes
                egl?.makeCurrentOffscreen()
                uploadMask(bytes, size2)
            }
            .addOnCompleteListener(executor) {
                segmenting = false
                bitmap.recycle()
            }
    }

    private fun uploadMask(bytes: ByteArray, size: Size) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTexture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val data = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        data.rewind()
        if (size != maskSize) {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, size.width, size.height, 0,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, data
            )
            maskSize = size
        } else {
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0, size.width, size.height,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, data
            )
        }
    }

    /**
     * Works out bToQ and qToB: b goes through the SurfaceTexture matrix to the buffer (y down,
     * row 0 first), and the buffer turns by [rotation] to upright. Also sizes the small copies
     * to the picture as laid out in b.
     */
    private fun updateMapping() {
        val turn = FloatArray(16)
        Matrix.setIdentityM(turn, 0)
        // Column-major: (x, y) -> (m0 x + m4 y + m12, m1 x + m5 y + m13).
        when (rotation) {
            90 -> { turn[0] = 0f; turn[1] = 1f; turn[4] = -1f; turn[5] = 0f; turn[12] = 1f }
            180 -> { turn[0] = -1f; turn[5] = -1f; turn[12] = 1f; turn[13] = 1f }
            270 -> { turn[0] = 0f; turn[1] = -1f; turn[4] = 1f; turn[5] = 0f; turn[13] = 1f }
        }
        Matrix.multiplyMM(bToQ, 0, turn, 0, stMatrix, 0)
        Matrix.invertM(qToB, 0, bToQ, 0)
        // The matrix swaps the axes when its x part comes from b's y.
        val swapped = kotlin.math.abs(stMatrix[0]) < kotlin.math.abs(stMatrix[4])
        val laidOut = if (swapped) Size(inputSize.height, inputSize.width) else inputSize
        if (laidOut != bSize) {
            bSize = laidOut
            allocateSmall(laidOut)
        }
    }

    private fun allocateSmall(input: Size) {
        val size = Size(
            (input.width / SMALL_DIVISOR).coerceAtLeast(1),
            (input.height / SMALL_DIVISOR).coerceAtLeast(1)
        )
        if (size == smallSize) return
        releaseSmall()
        smallTexture = texture2d(
            GLES30.GL_RGBA8, size.width, size.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
        )
        smallFramebuffer = framebuffer(smallTexture)
        blurTexture = texture2d(
            GLES30.GL_RGBA8, size.width, size.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
        )
        blurFramebuffer = framebuffer(blurTexture)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        smallSize = size
    }

    private fun releaseSmall() {
        if (smallTexture == 0) return
        GLES30.glDeleteFramebuffers(2, intArrayOf(smallFramebuffer, blurFramebuffer), 0)
        GLES30.glDeleteTextures(2, intArrayOf(smallTexture, blurTexture), 0)
        smallTexture = 0
        smallSize = Size(0, 0)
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
        segmenter.close()
        egl?.let { core ->
            core.makeCurrentOffscreen()
            outputs.forEach { (output, target) ->
                core.destroy(target.surface)
                output.close()
            }
            outputs.clear()
            releaseInput()
            releaseSmall()
            if (analysisTexture != 0) {
                GLES30.glDeleteFramebuffers(1, intArrayOf(analysisFramebuffer), 0)
                GLES30.glDeleteTextures(1, intArrayOf(analysisTexture), 0)
            }
            GLES30.glDeleteTextures(1, intArrayOf(maskTexture), 0)
            listOf(copyProgram, uprightProgram, bokehProgram, compositeProgram)
                .forEach { GLES30.glDeleteProgram(it) }
            core.release()
        }
        egl = null
        thread.quitSafely()
    }

    private companion object {
        const val SMALL_DIVISOR = 4
        const val ANALYSIS_LONG_SIDE = 256
        const val ANALYSIS_EVERY = 2L

        /** How much of each new mask goes into the shown one. */
        const val EASE = 0.6f
        const val RELEASE_DELAY_MS = 3_000L
        const val HALF = 0.5f

        /** Less of the picture than this counts as nobody there. */
        const val MIN_PERSON_SHARE = 0.01f
    }
}
