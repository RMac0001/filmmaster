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

import android.graphics.Bitmap
import androidx.core.graphics.scale
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// FilmMaster: Phase 6, Filters and My Filters. A filter is a handful of numbers (tone curve,
// saturation, tints) turned into a 3D color table, so the viewfinder, the video and the saved
// photo all go through exactly the same colors.

/**
 * @param curve the brightness that inputs 0, 0.25, 0.5, 0.75 and 1 become.
 * @param saturation 1 = unchanged, 0 = black and white.
 * @param shadows red, green and blue added to dark areas (fractions of full scale).
 * @param mids the same for mid-tones, and [highlights] for bright areas.
 */
data class FilterParams(
    val curve: List<Float> = listOf(0f, 0.25f, 0.5f, 0.75f, 1f),
    val saturation: Float = 1f,
    val shadows: List<Float> = NO_TINT,
    val mids: List<Float> = NO_TINT,
    val highlights: List<Float> = NO_TINT
) {
    /** Writes the filtered color of ([r], [g], [b]) into [out]. */
    internal fun apply(r: Float, g: Float, b: Float, out: FloatArray) {
        val cr = curveAt(r)
        val cg = curveAt(g)
        val cb = curveAt(b)
        val l = luma(cr, cg, cb)
        val dark = (1f - l) * (1f - l)
        val bright = l * l
        val mid = 1f - dark - bright
        out[0] = channel(cr, l, dark, mid, bright, 0)
        out[1] = channel(cg, l, dark, mid, bright, 1)
        out[2] = channel(cb, l, dark, mid, bright, 2)
    }

    private fun channel(c: Float, l: Float, dark: Float, mid: Float, bright: Float, i: Int) =
        (l + (c - l) * saturation + dark * shadows[i] + mid * mids[i] + bright * highlights[i])
            .coerceIn(0f, 1f)

    /** A smooth curve through the five points (cubic Hermite). */
    private fun curveAt(x: Float): Float {
        val p = x.coerceIn(0f, 1f) * (curve.size - 1)
        val i = p.toInt().coerceAtMost(curve.size - 2)
        val t = p - i
        val y0 = curve[i]
        val y1 = curve[i + 1]
        val m0 = if (i == 0) y1 - y0 else (y1 - curve[i - 1]) / 2f
        val m1 = if (i == curve.size - 2) y1 - y0 else (curve[i + 2] - y0) / 2f
        val t2 = t * t
        val t3 = t2 * t
        return ((2 * t3 - 3 * t2 + 1) * y0 + (t3 - 2 * t2 + t) * m0 +
            (-2 * t3 + 3 * t2) * y1 + (t3 - t2) * m1).coerceIn(0f, 1f)
    }

    /** The numbers as text, for the settings store. */
    fun encode(): String =
        (curve + saturation + shadows + mids + highlights).joinToString(",")

    companion object {
        val NO_TINT = listOf(0f, 0f, 0f)
        private const val COUNT = 15

        fun decode(text: String): FilterParams? {
            val n = text.split(',').mapNotNull { it.toFloatOrNull() }
            if (n.size != COUNT || n.any { !it.isFinite() }) return null
            return FilterParams(
                n.subList(0, 5), n[5], n.subList(6, 9), n.subList(9, 12), n.subList(12, 15)
            )
        }

        /**
         * Copies the look of [photo]: its contrast, how colorful it is, and the tint of its
         * shadows, mid-tones and highlights, each measured against an average photo.
         */
        fun fromPhoto(photo: Bitmap): FilterParams {
            val scale = ANALYSIS_SIDE.toFloat() / max(photo.width, photo.height)
            val small = photo.scale(
                (photo.width * scale).roundToInt().coerceAtLeast(1),
                (photo.height * scale).roundToInt().coerceAtLeast(1)
            )
            val pixels = IntArray(small.width * small.height)
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
            if (small !== photo) small.recycle()
            return fromPixels(pixels)
        }

        internal fun fromPixels(pixels: IntArray): FilterParams {
            val histogram = IntArray(256)
            var colorfulness = 0f
            val tints = Array(3) { FloatArray(3) }
            val weights = FloatArray(3)
            for (p in pixels) {
                val r = (p shr 16 and 0xFF) / 255f
                val g = (p shr 8 and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                val l = luma(r, g, b)
                histogram[(l * 255f).roundToInt().coerceIn(0, 255)]++
                colorfulness += maxOf(r, g, b) - minOf(r, g, b)
                val w = floatArrayOf((1f - l) * (1f - l), 0f, l * l)
                w[1] = 1f - w[0] - w[2]
                for (band in 0..2) {
                    weights[band] += w[band]
                    tints[band][0] += w[band] * (r - l)
                    tints[band][1] += w[band] * (g - l)
                    tints[band][2] += w[band] * (b - l)
                }
            }
            colorfulness /= pixels.size

            // The photo's brightness at the same shares of its area as an average photo's.
            val found = PERCENTILES.map { share ->
                var left = (pixels.size * share).toInt()
                (histogram.indices.firstOrNull { left -= histogram[it]; left < 0 } ?: 255) / 255f
            }
            val xs = listOf(0f) + AVERAGE_BRIGHTNESS + 1f
            val ys = listOf(found.first() * 0.5f) + found + ((1f + found.last()) / 2f)
            val curve = List(5) { i ->
                val x = i / 4f
                val k = (1 until xs.size).first { x <= xs[it] }
                val t = (x - xs[k - 1]) / (xs[k] - xs[k - 1])
                val y = ys[k - 1] + (ys[k] - ys[k - 1]) * t
                x + (y - x) * CURVE_STRENGTH
            }
            // Keep the steps between points gentle so no tone is crushed or stretched apart.
            val steady = curve.toMutableList()
            for (i in 1 until steady.size) {
                steady[i] = steady[i].coerceIn(steady[i - 1] + MIN_STEP, steady[i - 1] + MAX_STEP)
                    .coerceAtMost(1f)
            }

            fun tint(band: Int) = List(3) { c ->
                (tints[band][c] / weights[band].coerceAtLeast(1e-3f) * TINT_STRENGTH)
                    .coerceIn(-MAX_TINT, MAX_TINT)
            }
            val saturation = if (colorfulness < GRAY_PHOTO) {
                0f
            } else {
                (1f + (colorfulness / AVERAGE_COLORFULNESS - 1f) * SATURATION_STRENGTH)
                    .coerceIn(0.3f, 1.6f)
            }
            return FilterParams(steady, saturation, tint(0), tint(1), tint(2))
        }

        private const val ANALYSIS_SIDE = 256
        private val PERCENTILES = listOf(0.05f, 0.25f, 0.5f, 0.75f, 0.95f)
        private val AVERAGE_BRIGHTNESS = listOf(0.08f, 0.28f, 0.46f, 0.66f, 0.92f)
        private const val AVERAGE_COLORFULNESS = 0.2f
        private const val GRAY_PHOTO = 0.02f
        private const val CURVE_STRENGTH = 0.5f
        private const val SATURATION_STRENGTH = 0.6f
        private const val TINT_STRENGTH = 0.7f
        private const val MAX_TINT = 0.12f
        private const val MIN_STEP = 0.12f
        private const val MAX_STEP = 0.42f
    }
}

private fun luma(r: Float, g: Float, b: Float) = 0.299f * r + 0.587f * g + 0.114f * b

/** A filter with the name Camera Tools shows. [custom] ones are My Filters, made from photos. */
data class PhotoFilter(
    val name: String,
    val params: FilterParams,
    val custom: Boolean = false,
    /** Phase 8: a film look, and how much grain it starts with. */
    val film: Boolean = false,
    val grain: Float = 0f
)

/** The built-in filters and the one in use, shared by Camera Tools, the live picture and photos. */
object Filters {
    val BUILT_IN = listOf(
        PhotoFilter(
            "Vivid",
            FilterParams(listOf(0f, 0.21f, 0.51f, 0.8f, 1f), saturation = 1.35f)
        ),
        PhotoFilter(
            "Warm",
            FilterParams(
                saturation = 1.08f,
                mids = listOf(0.05f, 0.01f, -0.05f),
                highlights = listOf(0.03f, 0.01f, -0.04f)
            )
        ),
        PhotoFilter(
            "Cool",
            FilterParams(
                saturation = 1.02f,
                mids = listOf(-0.04f, 0f, 0.05f),
                highlights = listOf(-0.03f, 0f, 0.03f)
            )
        ),
        PhotoFilter(
            "Golden",
            FilterParams(
                listOf(0.02f, 0.27f, 0.54f, 0.79f, 1f),
                saturation = 1.12f,
                shadows = listOf(0.03f, 0f, -0.02f),
                mids = listOf(0.08f, 0.03f, -0.07f),
                highlights = listOf(0.04f, 0.02f, -0.07f)
            )
        ),
        PhotoFilter(
            "Film",
            FilterParams(
                listOf(0.05f, 0.25f, 0.52f, 0.77f, 0.96f),
                saturation = 0.9f,
                shadows = listOf(-0.01f, 0.02f, 0.03f),
                highlights = listOf(0.03f, 0.01f, -0.04f)
            ),
            film = true
        ),
        PhotoFilter(
            "Cinema",
            FilterParams(
                listOf(0f, 0.2f, 0.48f, 0.77f, 0.98f),
                saturation = 1.05f,
                shadows = listOf(-0.05f, 0.02f, 0.06f),
                mids = listOf(0.02f, 0f, -0.01f),
                highlights = listOf(0.06f, 0.01f, -0.06f)
            ),
            film = true
        ),
        PhotoFilter(
            "Faded",
            FilterParams(
                listOf(0.12f, 0.32f, 0.54f, 0.74f, 0.92f),
                saturation = 0.75f,
                shadows = listOf(0.01f, 0.01f, 0.03f)
            ),
            film = true
        ),
        PhotoFilter(
            "Soft Print",
            FilterParams(
                listOf(0.04f, 0.29f, 0.56f, 0.78f, 0.95f),
                saturation = 0.94f,
                shadows = listOf(0.01f, 0.015f, 0.01f),
                mids = listOf(0.03f, 0.005f, -0.015f),
                highlights = listOf(0.02f, 0.01f, -0.02f)
            ),
            film = true,
            grain = 0.25f
        ),
        PhotoFilter(
            "Slide",
            FilterParams(
                listOf(0f, 0.17f, 0.47f, 0.81f, 1f),
                saturation = 1.28f,
                shadows = listOf(-0.01f, 0f, 0.03f),
                highlights = listOf(0.02f, 0.01f, -0.01f)
            ),
            film = true,
            grain = 0.15f
        ),
        PhotoFilter(
            "Night Film",
            FilterParams(
                listOf(0.02f, 0.24f, 0.52f, 0.79f, 0.98f),
                saturation = 0.95f,
                shadows = listOf(-0.03f, 0.01f, 0.07f),
                mids = listOf(-0.03f, 0.01f, 0.03f),
                highlights = listOf(0.07f, 0.02f, -0.03f)
            ),
            film = true,
            grain = 0.45f
        ),
        PhotoFilter(
            "Cross",
            FilterParams(
                listOf(0f, 0.18f, 0.52f, 0.86f, 1f),
                saturation = 1.15f,
                shadows = listOf(-0.04f, 0.01f, 0.08f),
                mids = listOf(0f, 0.05f, -0.03f),
                highlights = listOf(0.05f, 0.05f, -0.1f)
            ),
            film = true,
            grain = 0.3f
        ),
        PhotoFilter(
            "Instant",
            FilterParams(
                listOf(0.09f, 0.3f, 0.58f, 0.8f, 0.93f),
                saturation = 0.85f,
                shadows = listOf(0.02f, 0.03f, 0.05f),
                mids = listOf(0.04f, 0.02f, -0.03f),
                highlights = listOf(0.03f, 0.02f, -0.05f)
            ),
            film = true,
            grain = 0.2f
        ),
        PhotoFilter(
            "Grainy Mono",
            FilterParams(listOf(0.02f, 0.19f, 0.5f, 0.82f, 0.98f), saturation = 0f),
            film = true,
            grain = 0.7f
        ),
        PhotoFilter("Mono", FilterParams(saturation = 0f)),
        PhotoFilter(
            "Noir",
            FilterParams(listOf(0f, 0.13f, 0.47f, 0.84f, 1f), saturation = 0f)
        ),
        PhotoFilter(
            "Sepia",
            FilterParams(
                listOf(0.03f, 0.27f, 0.52f, 0.76f, 0.97f),
                saturation = 0f,
                shadows = listOf(0.04f, 0.01f, -0.03f),
                mids = listOf(0.1f, 0.03f, -0.09f),
                highlights = listOf(0.05f, 0.01f, -0.08f)
            )
        )
    )

    val STRENGTHS = listOf(0.25f, 0.5f, 0.75f, 1f)

    private val _selected = MutableStateFlow<PhotoFilter?>(null)

    /** The filter in use, or null for none. Starts at none every time the app opens. */
    val selected: StateFlow<PhotoFilter?> = _selected.asStateFlow()

    private val _strength = MutableStateFlow(1f)
    val strength: StateFlow<Float> = _strength.asStateFlow()

    private val _grain = MutableStateFlow(0f)

    /** Film grain over the filter, 0 to 1. */
    val grain: StateFlow<Float> = _grain.asStateFlow()

    /** Film Look's grain chips. */
    val GRAINS = listOf("Off" to 0f, "Fine" to 0.25f, "Medium" to 0.5f, "Strong" to 1f)

    fun select(filter: PhotoFilter?) {
        _grain.value = filter?.grain ?: 0f
        _selected.value = filter
    }

    fun setGrain(value: Float) {
        _grain.value = value.coerceIn(0f, 1f)
    }

    fun setStrength(value: Float) {
        _strength.value = value.coerceIn(0f, 1f)
    }
}

/** A filter at a strength, as one photo or frame uses it. */
internal data class ActiveFilter(
    val params: FilterParams,
    val strength: Float,
    val grain: Float = 0f,
    val name: String = ""
)

/** The color table's points per side. */
internal const val LUT_SIZE = 33

/** [params] as an RGBA table for a 3D texture: red moves fastest, then green, then blue. */
internal fun buildLut(params: FilterParams): ByteBuffer {
    val buffer = ByteBuffer.allocateDirect(LUT_SIZE * LUT_SIZE * LUT_SIZE * 4)
        .order(ByteOrder.nativeOrder())
    val out = FloatArray(3)
    val top = (LUT_SIZE - 1).toFloat()
    for (b in 0 until LUT_SIZE) for (g in 0 until LUT_SIZE) for (r in 0 until LUT_SIZE) {
        params.apply(r / top, g / top, b / top, out)
        for (c in out) buffer.put((c * 255f).roundToInt().toByte())
        buffer.put(-1)
    }
    buffer.rewind()
    return buffer
}

/** My Filters from their [saved] names and numbers, leaving out any that can't be read. */
fun savedFilters(saved: List<Pair<String, String>>): List<PhotoFilter> =
    saved.mapNotNull { (name, numbers) ->
        FilterParams.decode(numbers)?.let { PhotoFilter(name, it, custom = true) }
    }
