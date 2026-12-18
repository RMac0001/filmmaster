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
package com.google.jetpackcamera.core.camera.timelapse

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Blends frames with "lighten": each pixel keeps the brightest value it has seen, so stars that
 * move across the sky leave trails. Kept as planar YUV 4:2:0; a 2×2 block takes its color from
 * whichever frame made that block brighter. Not thread safe.
 */
internal class StarTrails {
    var width = 0
        private set
    var height = 0
        private set
    var rotationDegrees = 0
        private set
    var frames = 0
        private set

    private var y = ByteArray(0)
    private var u = ByteArray(0)
    private var v = ByteArray(0)
    private var row0 = ByteArray(0)
    private var row1 = ByteArray(0)

    fun add(image: ImageProxy) {
        if (frames == 0) {
            width = image.width and 1.inv()
            height = image.height and 1.inv()
            rotationDegrees = image.imageInfo.rotationDegrees
            y = ByteArray(width * height)
            u = ByteArray(width * height / 4)
            v = ByteArray(width * height / 4)
            row0 = ByteArray(width)
            row1 = ByteArray(width)
        }
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val chromaWidth = width / 2
        val first = frames == 0
        for (cy in 0 until height / 2) {
            readRow(yBuf, 2 * cy * yPlane.rowStride, row0)
            readRow(yBuf, (2 * cy + 1) * yPlane.rowStride, row1)
            val top = 2 * cy * width
            val bottom = top + width
            val chromaRow = cy * chromaWidth
            val uRow = cy * uPlane.rowStride
            val vRow = cy * vPlane.rowStride
            for (cx in 0 until chromaWidth) {
                val x = 2 * cx
                val n0 = row0[x].toInt() and BYTE
                val n1 = row0[x + 1].toInt() and BYTE
                val n2 = row1[x].toInt() and BYTE
                val n3 = row1[x + 1].toInt() and BYTE
                val o0 = y[top + x].toInt() and BYTE
                val o1 = y[top + x + 1].toInt() and BYTE
                val o2 = y[bottom + x].toInt() and BYTE
                val o3 = y[bottom + x + 1].toInt() and BYTE
                if (first || n0 + n1 + n2 + n3 > o0 + o1 + o2 + o3) {
                    u[chromaRow + cx] = uBuf.get(uRow + cx * uPlane.pixelStride)
                    v[chromaRow + cx] = vBuf.get(vRow + cx * vPlane.pixelStride)
                }
                if (first || n0 > o0) y[top + x] = row0[x]
                if (first || n1 > o1) y[top + x + 1] = row0[x + 1]
                if (first || n2 > o2) y[bottom + x] = row1[x]
                if (first || n3 > o3) y[bottom + x + 1] = row1[x + 1]
            }
        }
        frames++
    }

    /** Writes the blend into an encoder's input image. */
    fun writeTo(dst: Image) {
        val chromaWidth = width / 2
        val chromaHeight = height / 2
        val planes = dst.planes
        copyPlane(ByteBuffer.wrap(y), width, 1, planes[0].buffer, planes[0].rowStride,
            planes[0].pixelStride, width, height)
        copyPlane(ByteBuffer.wrap(u), chromaWidth, 1, planes[1].buffer, planes[1].rowStride,
            planes[1].pixelStride, chromaWidth, chromaHeight)
        copyPlane(ByteBuffer.wrap(v), chromaWidth, 1, planes[2].buffer, planes[2].rowStride,
            planes[2].pixelStride, chromaWidth, chromaHeight)
    }

    /** Writes the blend as an upright JPEG. */
    fun writeJpeg(out: OutputStream) {
        val nv21 = ByteArray(width * height * 3 / 2)
        System.arraycopy(y, 0, nv21, 0, y.size)
        var i = y.size
        for (k in u.indices) {
            nv21[i++] = v[k]
            nv21[i++] = u[k]
        }
        val raw = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, width, height, null)
            .compressToJpeg(Rect(0, 0, width, height), JPEG_QUALITY, raw)
        if (rotationDegrees == 0) {
            raw.writeTo(out)
            return
        }
        val bytes = raw.toByteArray()
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val upright = Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height,
            Matrix().apply { postRotate(rotationDegrees.toFloat()) },
            true
        )
        upright.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        decoded.recycle()
        upright.recycle()
    }

    private fun readRow(buffer: ByteBuffer, offset: Int, row: ByteArray) {
        buffer.position(offset)
        buffer.get(row, 0, minOf(row.size, buffer.remaining()))
    }

    private companion object {
        const val BYTE = 0xFF
        const val JPEG_QUALITY = 95
    }
}
