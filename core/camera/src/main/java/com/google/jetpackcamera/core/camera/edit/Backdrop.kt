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
import kotlin.math.max
import kotlin.math.roundToInt

/** What is behind the subject. */
sealed interface Backdrop {
    /** As it was taken. */
    data object Original : Backdrop

    /** Nothing: the picture is saved as a see-through PNG. */
    data object Clear : Backdrop
    data class Blur(val amount: Float) : Backdrop
    data class Solid(val color: Int) : Backdrop

    /** Another photo, by its number in the session. */
    data class Photo(val number: Int) : Backdrop
}

/** The [subjects] together, opaque where they are, on a [width] x [height] picture. */
internal fun subjectsTogether(subjects: List<PhotoSubject>, width: Int, height: Int): Bitmap {
    val together = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(together)
    for (s in subjects) canvas.drawBitmap(s.shape, s.left.toFloat(), s.top.toFloat(), null)
    return together
}

/**
 * [photo] blurred by [amount] (0 to 1), without the subject in [mask] bleeding into what is behind
 * it. Small: a blurred picture needs no detail.
 */
internal fun blurredBackdrop(photo: Bitmap, mask: Bitmap, amount: Float): Bitmap {
    val scale = BLUR_SIDE / max(photo.width, photo.height)
    val w = (photo.width * scale).roundToInt().coerceAtLeast(1)
    val h = (photo.height * scale).roundToInt().coerceAtLeast(1)
    val colors = IntArray(w * h)
    Bitmap.createScaledBitmap(photo, w, h, true).getPixels(colors, 0, w, 0, 0, w, h)
    val covered = IntArray(w * h)
    Bitmap.createScaledBitmap(mask, w, h, true).getPixels(covered, 0, w, 0, 0, w, h)
    val planes = Array(4) { FloatArray(w * h) }
    for (i in colors.indices) {
        // A little weight everywhere, so the middle of a big subject has some color too.
        val weight = max(1f - (covered[i] ushr 24) / 80f, 1e-4f)
        planes[0][i] = weight
        for (c in 1..3) planes[c][i] = weight * (colors[i] shr (24 - 8 * c) and 255)
    }
    val radius = (amount * MAX_BLUR * BLUR_SIDE).roundToInt().coerceAtLeast(1)
    for (c in 0..3) repeat(3) { planes[c] = boxBlur(planes[c], w, h, radius) }
    for (i in colors.indices) {
        var color = 255 shl 24
        for (c in 1..3) {
            val value = (planes[c][i] / planes[0][i]).roundToInt().coerceIn(0, 255)
            color = color or (value shl (24 - 8 * c))
        }
        colors[i] = color
    }
    return Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
}

/** The mean of the box [radius] each way around each value, edges repeated. */
internal fun boxBlur(source: FloatArray, width: Int, height: Int, radius: Int): FloatArray {
    fun pass(from: FloatArray, lines: Int, length: Int, line: Int, step: Int): FloatArray {
        val to = FloatArray(from.size)
        for (l in 0 until lines) {
            val start = l * line
            fun at(i: Int) = from[start + i.coerceIn(0, length - 1) * step].toDouble()
            var sum = 0.0
            for (i in -radius..radius) sum += at(i)
            for (i in 0 until length) {
                to[start + i * step] = (sum / (2 * radius + 1)).toFloat()
                sum += at(i + radius + 1) - at(i - radius)
            }
        }
        return to
    }
    return pass(pass(source, height, width, width, 1), width, height, 1, width)
}

/** The part of [picture] that isn't see-through, or null if all of it is. */
internal fun trimmed(picture: Bitmap): Bitmap? {
    val w = picture.width
    val row = IntArray(w)
    var left = w
    var right = -1
    var top = -1
    var bottom = -1
    for (y in 0 until picture.height) {
        picture.getPixels(row, 0, w, 0, y, w, 1)
        val first = row.indexOfFirst { it ushr 24 > SEEN }
        if (first < 0) continue
        if (top < 0) top = y
        bottom = y
        left = minOf(left, first)
        right = max(right, row.indexOfLast { it ushr 24 > SEEN })
    }
    if (top < 0) return null
    return Bitmap.createBitmap(picture, left, top, right - left + 1, bottom - top + 1)
}

private const val BLUR_SIDE = 640f
private const val MAX_BLUR = 0.045f
private const val SEEN = 12
