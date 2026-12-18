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
package com.google.jetpackcamera.core.camera.motion

import android.graphics.Bitmap
import android.opengl.GLES30
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Long Exposure: averages the frames of a few seconds, each moved to line up with the first. The
 * phone's small movements are taken out, so still things stay sharp while anything moving
 * (water, traffic, people) blurs along its path.
 *
 * The averaging runs on the GPU: each frame is uploaded as textures and blended into a
 * half-float running average, sampled at the frame's shift (a fraction of a pixel is fine). The
 * shift is found on the CPU from a 1/8-size copy of the brightness, coarse to fine against the
 * first frame. Every call must be on the thread that made [gl].
 */
internal class LongExposure(private val gl: Gl) {
    var frames = 0
        private set
    var rotationDegrees = 0
        private set

    private var width = 0
    private var height = 0

    private var yTexture = 0
    private var uvTexture = 0
    private var sumTexture = 0
    private var sumFramebuffer = 0
    private var smallTexture = 0
    private var smallFramebuffer = 0
    private var chroma: ByteBuffer? = null
    private var smallPixels: ByteBuffer? = null

    // 1/8 and 1/16 size brightness of the first frame and of the current one.
    private var w8 = 0
    private var h8 = 0
    private var w16 = 0
    private var h16 = 0
    private var ref8 = IntArray(0)
    private var ref16 = IntArray(0)
    private var cur8 = IntArray(0)
    private var cur16 = IntArray(0)

    // The last frame's shift in full-size pixels, where the next search starts.
    private var lastDx = 0f
    private var lastDy = 0f

    fun add(image: ImageProxy) {
        val w = image.width and 1.inv()
        val h = image.height and 1.inv()
        if (frames == 0) {
            setUp(w, h)
            rotationDegrees = image.imageInfo.rotationDegrees
        } else if (w != width || h != height) {
            return
        }
        upload(image)
        shrink()
        if (frames == 0) {
            cur8.copyInto(ref8)
            cur16.copyInto(ref16)
        } else {
            findShift()
        }
        blend()
        frames++
    }

    /** The averaged picture, sideways as the sensor sees it ([rotationDegrees] turns it up). */
    fun finish(): Bitmap {
        val outTexture = glTexture(
            GLES30.GL_RGBA8, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
        )
        val outFramebuffer = glFramebuffer(outTexture)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(gl.copyProgram)
        glBindSampler(gl.copyProgram, "src", 0, sumTexture)
        gl.draw(gl.copyProgram)
        val pixels = ByteBuffer.allocateDirect(width * height * RGBA).order(ByteOrder.nativeOrder())
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glDeleteFramebuffers(1, intArrayOf(outFramebuffer), 0)
        GLES30.glDeleteTextures(1, intArrayOf(outTexture), 0)
        release()
        pixels.rewind()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            copyPixelsFromBuffer(pixels)
        }
    }

    /** Frees the GPU memory. */
    fun release() {
        if (yTexture == 0) return
        GLES30.glDeleteFramebuffers(2, intArrayOf(sumFramebuffer, smallFramebuffer), 0)
        GLES30.glDeleteTextures(
            4,
            intArrayOf(yTexture, uvTexture, sumTexture, smallTexture),
            0
        )
        yTexture = 0
        chroma = null
        smallPixels = null
    }

    private fun setUp(w: Int, h: Int) {
        width = w
        height = h
        yTexture = glTexture(GLES30.GL_R8, w, h, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE)
        uvTexture = glTexture(GLES30.GL_RG8, w / 2, h / 2, GLES30.GL_RG, GLES30.GL_UNSIGNED_BYTE)
        sumTexture = glTexture(GLES30.GL_RGBA16F, w, h, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT)
        sumFramebuffer = glFramebuffer(sumTexture)
        w8 = w / SMALL
        h8 = h / SMALL
        w16 = w8 / 2
        h16 = h8 / 2
        smallTexture = glTexture(GLES30.GL_RGBA8, w8, h8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
        smallFramebuffer = glFramebuffer(smallTexture)
        smallPixels = ByteBuffer.allocateDirect(w8 * h8 * RGBA).order(ByteOrder.nativeOrder())
        ref8 = IntArray(w8 * h8)
        cur8 = IntArray(w8 * h8)
        ref16 = IntArray(w16 * h16)
        cur16 = IntArray(w16 * h16)
    }

    private fun upload(image: ImageProxy) {
        val planes = image.planes
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)

        val yPlane = planes[0]
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, yPlane.rowStride)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, yTexture)
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, 0, width, height,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, yPlane.buffer.rewind()
        )

        // Chroma as interleaved U, V pairs. With a pixel stride of 2 the U plane already is that
        // (V sits one byte after each U); it's copied so the upload can't read past its end.
        val uPlane = planes[1]
        val vPlane = planes[2]
        val cw = width / 2
        val ch = height / 2
        val rowLength: Int
        val buffer: ByteBuffer
        if (uPlane.pixelStride == 2) {
            val size = uPlane.rowStride * ch
            buffer = chromaBuffer(size)
            val src = uPlane.buffer.rewind() as ByteBuffer
            src.limit(minOf(src.capacity(), size))
            buffer.put(src)
            rowLength = uPlane.rowStride / 2
        } else {
            buffer = chromaBuffer(cw * ch * 2)
            val u = uPlane.buffer
            val v = vPlane.buffer
            for (row in 0 until ch) {
                for (x in 0 until cw) {
                    buffer.put(u.get(row * uPlane.rowStride + x * uPlane.pixelStride))
                    buffer.put(v.get(row * vPlane.rowStride + x * vPlane.pixelStride))
                }
            }
            rowLength = cw
        }
        buffer.rewind()
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, rowLength)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, uvTexture)
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, 0, cw, ch,
            GLES30.GL_RG, GLES30.GL_UNSIGNED_BYTE, buffer
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
    }

    private fun chromaBuffer(size: Int): ByteBuffer {
        val current = chroma
        val buffer = if (current != null && current.capacity() >= size) {
            current
        } else {
            ByteBuffer.allocateDirect(size).also { chroma = it }
        }
        buffer.clear()
        return buffer
    }

    /** Draws the 1/8-size brightness and reads it into [cur8] and [cur16]. */
    private fun shrink() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, smallFramebuffer)
        GLES30.glViewport(0, 0, w8, h8)
        GLES30.glUseProgram(gl.shrinkProgram)
        glBindSampler(gl.shrinkProgram, "yTex", 0, yTexture)
        GLES30.glUniform2f(
            GLES30.glGetUniformLocation(gl.shrinkProgram, "texel"),
            1f / width,
            1f / height
        )
        gl.draw(gl.shrinkProgram)
        val pixels = smallPixels ?: return
        pixels.rewind()
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(0, 0, w8, h8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        for (i in cur8.indices) cur8[i] = pixels.get(i * RGBA).toInt() and BYTE
        for (y in 0 until h16) {
            for (x in 0 until w16) {
                val i = y * 2 * w8 + x * 2
                cur16[y * w16 + x] = cur8[i] + cur8[i + 1] + cur8[i + w8] + cur8[i + w8 + 1]
            }
        }
    }

    /** Finds where the current frame sits against the first, into [lastDx] and [lastDy]. */
    private fun findShift() {
        val coarse = search(
            ref16, cur16, w16, h16,
            (lastDx / (SMALL * 2)).roundToInt(), (lastDy / (SMALL * 2)).roundToInt(),
            COARSE_RADIUS
        )
        val fine = search(
            ref8, cur8, w8, h8,
            coarse.x * 2, coarse.y * 2,
            FINE_RADIUS
        )
        lastDx = (fine.x + fine.subX) * SMALL
        lastDy = (fine.y + fine.subY) * SMALL
    }

    private class Match(val x: Int, val y: Int, val subX: Float, val subY: Float)

    /**
     * The shift within [radius] of ([cx], [cy]) with the smallest sum of absolute differences,
     * with a sub-pixel correction from a parabola through its neighbors.
     */
    private fun search(
        ref: IntArray,
        cur: IntArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        radius: Int
    ): Match {
        val reach = w / MARGIN_DIVISOR + abs(cx) + abs(cy) + radius
        if (reach * 2 >= minOf(w, h)) return Match(cx, cy, 0f, 0f)
        val side = radius * 2 + 1
        val sads = LongArray(side * side)
        for (k in sads.indices) {
            val dy = cy - radius + k / side
            val dx = cx - radius + k % side
            var sad = 0L
            var y = reach
            while (y < h - reach) {
                val r = y * w
                val c = (y + dy) * w + dx
                var x = reach
                while (x < w - reach) {
                    sad += abs(ref[r + x] - cur[c + x])
                    x += SAMPLE
                }
                y += SAMPLE
            }
            sads[k] = sad
        }
        val best = sads.indices.minBy { sads[it] }
        val bx = best % side
        val by = best / side
        val subX = if (bx in 1 until side - 1) {
            parabola(sads[best - 1], sads[best], sads[best + 1])
        } else {
            0f
        }
        val subY = if (by in 1 until side - 1) {
            parabola(sads[best - side], sads[best], sads[best + side])
        } else {
            0f
        }
        return Match(cx - radius + bx, cy - radius + by, subX, subY)
    }

    /** Where, between -0.5 and 0.5, a parabola through three costs has its low point. */
    private fun parabola(before: Long, at: Long, after: Long): Float {
        val curve = (before - 2 * at + after).toFloat()
        if (curve <= 0f) return 0f
        return ((before - after) / (2f * curve)).coerceIn(-HALF, HALF)
    }

    /** Blends the current frame, moved by the shift, into the running average. */
    private fun blend() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sumFramebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(gl.frameProgram)
        glBindSampler(gl.frameProgram, "yTex", 0, yTexture)
        glBindSampler(gl.frameProgram, "uvTex", 1, uvTexture)
        GLES30.glUniform2f(
            GLES30.glGetUniformLocation(gl.frameProgram, "shift"),
            lastDx / width,
            lastDy / height
        )
        // average = frame / n + average * (1 - 1 / n)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendColor(0f, 0f, 0f, 1f / (frames + 1))
        GLES30.glBlendFunc(GLES30.GL_CONSTANT_ALPHA, GLES30.GL_ONE_MINUS_CONSTANT_ALPHA)
        gl.draw(gl.frameProgram)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private companion object {
        const val SMALL = 8
        const val RGBA = 4
        const val BYTE = 0xFF
        const val COARSE_RADIUS = 4
        const val FINE_RADIUS = 2
        const val MARGIN_DIVISOR = 10
        const val SAMPLE = 2
        const val HALF = 0.5f
    }
}
