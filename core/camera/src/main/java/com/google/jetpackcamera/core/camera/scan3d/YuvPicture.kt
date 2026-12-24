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
package com.google.jetpackcamera.core.camera.scan3d

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import com.google.ar.core.CameraIntrinsics
import java.io.OutputStream
import kotlin.math.roundToInt

/** FilmMaster: a copy of a camera picture, so its [Image] can go straight back to ARCore. */
internal class YuvPicture(image: Image) {
    val width = image.width
    val height = image.height
    private val light = rows(image)
    private val row = image.planes[1].rowStride
    private val pixel = image.planes[1].pixelStride
    private val blue = image.planes[1].buffer.let { b -> ByteArray(b.remaining()).also(b::get) }
    private val red = image.planes[2].buffer.let { b -> ByteArray(b.remaining()).also(b::get) }

    fun light(x: Int, y: Int): Int = light[y * width + x].toInt() and 255

    /** The color at a pixel, as 0xRRGGBB. */
    fun rgb(x: Int, y: Int): Int = rgb(light(x, y), x, y)

    /** The color at a pixel with its brightness replaced by [y0]. */
    fun rgb(y0: Int, x: Int, y: Int): Int {
        val at = y / 2 * row + x / 2 * pixel
        val u = (blue[at].toInt() and 255) - 128
        val v = (red[at].toInt() and 255) - 128
        fun byte(value: Float) = value.roundToInt().coerceIn(0, 255)
        return byte(y0 + 1.402f * v) shl 16 or
            (byte(y0 - 0.344f * u - 0.714f * v) shl 8) or byte(y0 + 1.772f * u)
    }

    fun writeJpeg(out: OutputStream, quality: Int) {
        val nv21 = light.copyOf(width * height * 3 / 2)
        var to = width * height
        for (y in 0 until height / 2) {
            for (x in 0 until width / 2) {
                nv21[to++] = red[y * row + x * pixel]
                nv21[to++] = blue[y * row + x * pixel]
            }
        }
        YuvImage(nv21, ImageFormat.NV21, width, height, null)
            .compressToJpeg(Rect(0, 0, width, height), quality, out)
    }
}

/** The first plane without its row padding. */
internal fun rows(image: Image): ByteArray {
    val plane = image.planes[0]
    val bytes = ByteArray(image.width * image.height)
    for (y in 0 until image.height) {
        plane.buffer.position(y * plane.rowStride)
        plane.buffer.get(bytes, y * image.width, image.width)
    }
    return bytes
}

internal fun CameraIntrinsics.lens(): Lens = Lens(
    focalLength[0], focalLength[1], principalPoint[0], principalPoint[1],
    imageDimensions[0], imageDimensions[1]
)
