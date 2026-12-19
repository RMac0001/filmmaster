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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.scale

/**
 * FilmMaster: the scenes Scene Optimizer can recognize, each with a gentle color look applied
 * to the saved photo. Samsung tunes its processing per scene; the phone gives other apps no
 * saturation control, so FilmMaster does it after capture.
 *
 * @param saturation 1 = unchanged.
 * @param warmth added to red and taken from blue, as a fraction (0.05 = 5%).
 * @param contrast 1 = unchanged, around mid-gray.
 * @param brightness added to every channel, as a fraction of full scale.
 * @param greens extra boost for the green channel, as a fraction.
 * @param softEdges Food's look: the edges of the frame are softly blurred.
 */
enum class SceneLook(
    val label: String,
    val saturation: Float = 1f,
    val warmth: Float = 0f,
    val contrast: Float = 1f,
    val brightness: Float = 0f,
    val greens: Float = 0f,
    val softEdges: Boolean = false
) {
    FOOD("Food", saturation = 1.25f, warmth = 0.05f, contrast = 1.05f, softEdges = true),
    SUNSET("Sunset", saturation = 1.2f, warmth = 0.07f, contrast = 1.08f),
    SKY("Sky", saturation = 1.15f, warmth = -0.03f, contrast = 1.04f),
    GREENERY("Greenery", saturation = 1.15f, greens = 0.05f, contrast = 1.04f),
    FLOWERS("Flowers", saturation = 1.2f, contrast = 1.04f),
    SNOW("Snow", brightness = 0.04f, warmth = -0.02f, contrast = 1.03f),
    BEACH("Beach", saturation = 1.12f, brightness = 0.02f, contrast = 1.04f),
    PETS("Pets", saturation = 1.05f, contrast = 1.06f),
    PEOPLE("People", saturation = 0.97f, warmth = 0.03f),
    TEXT("Text", saturation = 0.9f, contrast = 1.12f, brightness = 0.02f);

    /** Returns [bitmap] (upright) with this look; [bitmap] is recycled. */
    internal fun applyTo(bitmap: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val colorPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(colorMatrix())
        }
        canvas.drawBitmap(bitmap, 0f, 0f, colorPaint)
        if (softEdges) {
            // A blurred copy shows through toward the edges, with the same color.
            val blurred = blurredCopy(bitmap)
            val layer = canvas.saveLayer(null, null)
            canvas.drawBitmap(blurred, null, Rect(0, 0, out.width, out.height), colorPaint)
            canvas.drawRect(
                0f,
                0f,
                out.width.toFloat(),
                out.height.toFloat(),
                Paint().apply {
                    shader = RadialGradient(
                        out.width / 2f,
                        out.height / 2f,
                        maxOf(out.width, out.height) * EDGE_RADIUS,
                        intArrayOf(0x00000000, 0x00000000, 0xFF000000.toInt()),
                        floatArrayOf(0f, SHARP_CENTER, 1f),
                        Shader.TileMode.CLAMP
                    )
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                }
            )
            canvas.restoreToCount(layer)
            blurred.recycle()
        }
        bitmap.recycle()
        return out
    }

    private fun colorMatrix(): ColorMatrix {
        val matrix = ColorMatrix().apply { setSaturation(saturation) }
        val offset = FULL_SCALE * (brightness + (1f - contrast) / 2f)
        matrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    contrast * (1f + warmth), 0f, 0f, 0f, offset,
                    0f, contrast * (1f + greens), 0f, 0f, offset,
                    0f, 0f, contrast * (1f - warmth), 0f, offset,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        return matrix
    }

    private companion object {
        const val FULL_SCALE = 255f

        /** Radius of the sharp-to-soft fade, as a fraction of the long side. */
        const val EDGE_RADIUS = 0.62f

        /** Up to this fraction of the radius the photo stays fully sharp. */
        const val SHARP_CENTER = 0.45f

        /** Halvings for the blur: down to 1/16 size, then back up to 1/4 so it stays smooth. */
        const val BLUR_DOWN_STEPS = 4
        const val BLUR_UP_STEPS = 2

        fun blurredCopy(bitmap: Bitmap): Bitmap {
            var current = bitmap
            fun step(width: Int, height: Int) {
                val next = current.scale(width.coerceAtLeast(1), height.coerceAtLeast(1))
                if (current !== bitmap) current.recycle()
                current = next
            }
            repeat(BLUR_DOWN_STEPS) { step(current.width / 2, current.height / 2) }
            repeat(BLUR_UP_STEPS) { step(current.width * 2, current.height * 2) }
            return current
        }
    }
}
