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

import android.graphics.Bitmap
import android.graphics.RectF
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import androidx.core.graphics.scale
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "PortraitPhoto"

/**
 * FilmMaster: the full-size Portrait photo. The subject is found on a 1024-pixel copy (ML Kit
 * subject segmentation, which also finds pets and things; the selfie segmenter if that can't
 * run), its edge is fitted to the full photo on the GPU, the background gets the lens blur, and
 * the light look and skin smoothing are applied. Blocking: call off the main thread.
 */
object PortraitPhoto {
    /** Returns the finished picture; [upright] is recycled. If anything fails, [upright]. */
    fun render(upright: Bitmap, settings: PortraitSettings): Bitmap {
        val finished = try {
            blurred(upright, settings)
        } catch (e: Exception) {
            Log.w(TAG, "Portrait failed; keeping the photo as taken", e)
            null
        }
        if (finished == null) return upright
        upright.recycle()
        return finished
    }

    /**
     * [upright] with the blur, or null when it has no subject. [sharp] says what stays sharp, for
     * the picture shrunk to a given size, instead of the subject found here.
     */
    internal fun blurred(
        upright: Bitmap,
        settings: PortraitSettings,
        sharp: ((width: Int, height: Int) -> ByteArray)? = null
    ): Bitmap? {
        val scale = SMALL_LONG_SIDE.toFloat() / max(upright.width, upright.height)
        val small = upright.scale(
            (upright.width * scale).roundToInt().coerceAtLeast(1),
            (upright.height * scale).roundToInt().coerceAtLeast(1)
        )
        try {
            val mask = sharp?.invoke(small.width, small.height)
                ?: subjectMask(small) ?: selfieMask(small) ?: run {
                    Log.w(TAG, "No subject mask; keeping the photo as taken")
                    return null
                }
            val faces = if (settings.retouch) faces(small) else emptyList()
            return renderOnGpu(upright, small, mask, faces, settings)
        } finally {
            small.recycle()
        }
    }

    private fun subjectMask(small: Bitmap): ByteArray? {
        val segmenter = SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
        )
        return try {
            val confidence = Tasks.await(segmenter.process(InputImage.fromBitmap(small, 0)))
                .foregroundConfidenceMask ?: return null
            confidence.rewind()
            val bytes = ByteArray(small.width * small.height) {
                (confidence.get() * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
            // An empty mask (nothing found) is no use.
            bytes.takeIf { mask -> mask.count { (it.toInt() and 0xFF) > 128 } > mask.size / 100 }
        } catch (e: Exception) {
            Log.w(TAG, "Subject segmentation failed", e)
            null
        } finally {
            segmenter.close()
        }
    }

    private fun selfieMask(small: Bitmap): ByteArray? {
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
        return try {
            val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(small, 0)))
            if (mask.width != small.width || mask.height != small.height) return null
            val buffer = mask.buffer
            buffer.rewind()
            ByteArray(mask.width * mask.height) {
                (buffer.float * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Selfie segmentation failed", e)
            null
        } finally {
            segmenter.close()
        }
    }

    /** Face ovals as (center x, center y, half width, half height), all 0..1 of the picture. */
    private fun faces(small: Bitmap): List<RectF> {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .build()
        )
        return try {
            Tasks.await(detector.process(InputImage.fromBitmap(small, 0)))
                .take(MAX_FACES)
                .map { face ->
                    val box = face.boundingBox
                    RectF(
                        box.exactCenterX() / small.width,
                        box.exactCenterY() / small.height,
                        box.width() * FACE_GROW / 2f / small.width,
                        box.height() * FACE_GROW / 2f / small.height
                    )
                }
        } catch (e: Exception) {
            Log.w(TAG, "Face detection failed", e)
            emptyList()
        } finally {
            detector.close()
        }
    }

    private fun renderOnGpu(
        upright: Bitmap,
        small: Bitmap,
        mask: ByteArray,
        faces: List<RectF>,
        settings: PortraitSettings
    ): Bitmap {
        val egl = EglCore()
        try {
            val w = upright.width
            val h = upright.height
            val sharp = uploadBitmap(upright)
            val smallTexture = uploadBitmap(small)
            val maskTexture = texture2d(
                GLES30.GL_R8, small.width, small.height, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE
            )
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0, small.width, small.height,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(mask)
            )

            // 1. The mask at full size, following the photo's edges.
            val refined = texture2d(GLES30.GL_R8, w, h, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE)
            val refineProgram = egl.program(PortraitShaders.REFINE_MASK)
            drawInto(egl, refined, w, h, refineProgram) {
                bindSampler(refineProgram, "full", 0, GLES30.GL_TEXTURE_2D, sharp)
                bindSampler(refineProgram, "small", 1, GLES30.GL_TEXTURE_2D, smallTexture)
                bindSampler(refineProgram, "mask", 2, GLES30.GL_TEXTURE_2D, maskTexture)
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(refineProgram, "maskTexel"),
                    1f / small.width,
                    1f / small.height
                )
            }

            // 2. The lens blur, worked at half size.
            val hw = (w / 2).coerceAtLeast(1)
            val hh = (h / 2).coerceAtLeast(1)
            val half = texture2d(GLES30.GL_RGBA8, hw, hh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
            val copyProgram = egl.program(PortraitShaders.COPY)
            drawInto(egl, half, hw, hh, copyProgram) {
                bindSampler(copyProgram, "src", 0, GLES30.GL_TEXTURE_2D, sharp)
            }
            val blurred = texture2d(
                GLES30.GL_RGBA8, hw, hh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
            )
            val bokehProgram = egl.program(PortraitShaders.BOKEH)
            val longSide = max(w, h).toFloat()
            drawInto(egl, blurred, hw, hh, bokehProgram) {
                bindSampler(bokehProgram, "src", 0, GLES30.GL_TEXTURE_2D, half)
                bindSampler(bokehProgram, "mask", 1, GLES30.GL_TEXTURE_2D, refined)
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(bokehProgram, "radius"),
                    settings.blurRadius * longSide / w,
                    settings.blurRadius * longSide / h
                )
                GLES30.glUniform1i(
                    GLES30.glGetUniformLocation(bokehProgram, "style"), settings.style.ordinal
                )
                GLES30.glUniform1f(GLES30.glGetUniformLocation(bokehProgram, "sideways"), 0f)
                GLES30.glUniform1i(
                    GLES30.glGetUniformLocation(bokehProgram, "taps"), PortraitShaders.SAVED_TAPS
                )
                // The photo is already upright: the mask lines up with the picture.
                val identity = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
                GLES30.glUniformMatrix4fv(
                    GLES30.glGetUniformLocation(bokehProgram, "bToQ"), 1, false, identity, 0
                )
            }

            // 3. The finished picture.
            val out = texture2d(GLES30.GL_RGBA8, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
            val compositeProgram = egl.program(PortraitShaders.PHOTO_COMPOSITE)
            val outFramebuffer = drawInto(egl, out, w, h, compositeProgram, keep = true) {
                bindSampler(compositeProgram, "sharpTex", 0, GLES30.GL_TEXTURE_2D, sharp)
                bindSampler(compositeProgram, "blurred", 1, GLES30.GL_TEXTURE_2D, blurred)
                bindSampler(compositeProgram, "mask", 2, GLES30.GL_TEXTURE_2D, refined)
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(compositeProgram, "texel"),
                    1f / w,
                    1f / h
                )
                GLES30.glUniform1i(
                    GLES30.glGetUniformLocation(compositeProgram, "light"),
                    settings.light.ordinal
                )
                GLES30.glUniform1i(
                    GLES30.glGetUniformLocation(compositeProgram, "faceCount"),
                    faces.size
                )
                val packed = FloatArray(MAX_FACES * 4)
                faces.forEachIndexed { i, f ->
                    packed[i * 4] = f.left
                    packed[i * 4 + 1] = f.top
                    packed[i * 4 + 2] = f.right
                    packed[i * 4 + 3] = f.bottom
                }
                GLES30.glUniform4fv(
                    GLES30.glGetUniformLocation(compositeProgram, "faces"),
                    MAX_FACES,
                    packed,
                    0
                )
            }

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, outFramebuffer)
            val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            pixels.rewind()
            val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            result.copyPixelsFromBuffer(pixels)
            return result
        } finally {
            // Deleting the context frees every texture, framebuffer and program made in it.
            egl.release()
        }
    }

    private fun uploadBitmap(bitmap: Bitmap): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        textureParameters(GLES30.GL_TEXTURE_2D)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        return ids[0]
    }

    /** Draws [program] into [texture]; returns the framebuffer when [keep], else 0. */
    private inline fun drawInto(
        egl: EglCore,
        texture: Int,
        width: Int,
        height: Int,
        program: Int,
        keep: Boolean = false,
        setUp: () -> Unit
    ): Int {
        val fb = framebuffer(texture)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(program)
        setUp()
        egl.draw(program)
        GLES30.glFinish()
        if (keep) return fb
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteFramebuffers(1, intArrayOf(fb), 0)
        return 0
    }

    private const val SMALL_LONG_SIDE = 1024
    private const val MAX_FACES = 4
    private const val FACE_GROW = 1.1f
}
