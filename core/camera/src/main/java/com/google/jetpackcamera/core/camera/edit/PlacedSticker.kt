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
package com.google.jetpackcamera.core.camera.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import com.google.jetpackcamera.core.camera.looks.LiveSticker
import com.google.jetpackcamera.core.camera.looks.StickerArt

/**
 * A sticker on a photo. [x] and [y] are its middle as fractions of the untouched photo, [size] its
 * width as a fraction of the photo's longer side and [angle] its turn clockwise in degrees, so it
 * stays on its spot when the photo is cropped or turned.
 */
data class PlacedSticker(
    val art: LiveSticker,
    val x: Float,
    val y: Float,
    val size: Float = 0.3f,
    val angle: Float = 0f,
    val mirrored: Boolean = false
)

/** The matrix from the untouched photo's pixels to those of the finished [outWidth] x [outHeight]. */
fun EditGeometry.toOutput(width: Int, height: Int, outWidth: Float, outHeight: Float): Matrix {
    val toSource = Matrix().apply {
        setValues(toSource(width, height) + floatArrayOf(0f, 0f, 1f))
    }
    return Matrix().apply {
        setScale(1f / width, 1f / height)
        postConcat(Matrix().also(toSource::invert))
        postScale(outWidth, outHeight)
    }
}

/** Draws [stickers] on the finished [photo], made from a [width] x [height] one. */
internal fun drawStickers(
    photo: Bitmap,
    stickers: List<PlacedSticker>,
    geometry: EditGeometry,
    width: Int,
    height: Int
) {
    val canvas = Canvas(photo)
    canvas.concat(
        geometry.toOutput(width, height, photo.width.toFloat(), photo.height.toFloat())
    )
    for (sticker in stickers) {
        canvas.save()
        canvas.translate(sticker.x * width, sticker.y * height)
        canvas.rotate(sticker.angle)
        val scale = sticker.size * maxOf(width, height)
        canvas.scale(if (sticker.mirrored) -scale else scale, scale)
        StickerArt.drawOnce(canvas, sticker.art)
        canvas.restore()
    }
}
