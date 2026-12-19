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
package com.google.jetpackcamera.core.camera.panorama

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * FilmMaster: Panorama's stitcher, all on the CPU (it runs once per panorama).
 *
 * Each kept frame is turned upright and wrapped onto a cylinder whose radius is the lens's focal
 * length in pixels ([toStrip]), so neighbors differ by a plain shift. [stitch] finds each shift
 * from the gyroscope's angle, refined by matching the overlap on small gray copies, evens out
 * exposure from the overlap's brightness, and blends each seam over [Tokens.BLEND] pixels.
 */
internal object PanoramaStitcher {
    private const val TAG = "PanoramaStitcher"

    private object Tokens {
        const val BLEND = 240
        const val SMALL = 4
        const val SEARCH_X = 24
        const val SEARCH_Y = 16
        const val REFINE = 4
        const val MIN_GAIN = 0.7f
        const val MAX_GAIN = 1.4f
        const val MAX_WIDTH = 16_000
    }

    /** Focal length in pixels for an upright frame [width] wide. */
    private fun focal(width: Int): Float =
        (width / 2f) / tan(Math.toRadians(PanoramaTokens.VIEW_DEGREES / 2.0).toFloat())

    /** Turns one camera frame upright, wraps it onto the cylinder and keeps it as a JPEG. */
    fun toStrip(image: ImageProxy, theta: Float): Strip {
        val upright = uprightArgb(image)
        val w = upright.width
        val h = upright.height
        val f = focal(w)
        // The strip is as wide as the frame's edges reach on the cylinder; corners that fall
        // outside the frame are cropped later by [verticalMargin].
        val sw = (2 * f * atan(w / (2 * f))).toInt() and 1.inv()
        val out = IntArray(sw * h)
        val cx = w / 2f
        val cy = h / 2f
        for (s in 0 until sw) {
            val phi = (s - sw / 2f) / f
            val x = f * tan(phi) + cx
            val scaleY = 1f / cos(phi)
            for (v in 0 until h) {
                val y = (v - cy) * scaleY + cy
                out[v * sw + s] = sample(upright.pixels, w, h, x, y)
            }
        }
        val bitmap = Bitmap.createBitmap(out, sw, h, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream(sw * h / 4)
        bitmap.compress(Bitmap.CompressFormat.JPEG, PanoramaTokens.JPEG_QUALITY, bytes)
        bitmap.recycle()
        return Strip(bytes.toByteArray(), sw, h, theta)
    }

    /** Rows lost at top and bottom to the cylinder's curve. */
    private fun verticalMargin(width: Int, height: Int): Int {
        val f = focal(width)
        val phiMax = atan(width / (2 * f))
        return ((height / 2f) * (1f - cos(phiMax))).toInt() + 2
    }

    fun stitch(input: List<Strip>): Bitmap {
        var strips = input.sortedBy { it.theta }
        val w = strips[0].width
        val h = strips[0].height
        val f = focal(w)
        val smalls = strips.map { gray(it) }
        // Which way the phone turned: the first pair matches better one way round.
        val expected0 = ((strips[1].theta - strips[0].theta) * f).roundToInt()
        val forward = align(smalls[0], smalls[1], expected0)
        val backward = align(smalls[1], smalls[0], expected0)
        val order = if (backward.third < forward.third) strips.indices.reversed() else strips.indices
        strips = order.map { strips[it] }
        val grays = order.map { smalls[it] }

        // Each strip's place in the panorama, and its exposure gain.
        val xs = IntArray(strips.size)
        val ys = IntArray(strips.size)
        val gains = FloatArray(strips.size) { 1f }
        for (i in 1 until strips.size) {
            val expected = (abs(strips[i].theta - strips[i - 1].theta) * f).roundToInt()
            val (dx, dy, _) = align(grays[i - 1], grays[i], expected)
            xs[i] = xs[i - 1] + dx
            ys[i] = ys[i - 1] + dy
            gains[i] = (gains[i - 1] * brightnessRatio(grays[i - 1], grays[i], dx, dy))
                .coerceIn(Tokens.MIN_GAIN, Tokens.MAX_GAIN)
        }
        val margin = verticalMargin(w, h)
        val top = ys.max() + margin
        val bottom = ys.min() + h - margin
        val outH = bottom - top
        val outW = xs.last() + w
        require(outH > h / 3 && outW in 1..Tokens.MAX_WIDTH) { "Panorama didn't line up" }
        Log.d(TAG, "Stitching ${strips.size} strips into ${outW}x$outH; x=${xs.toList()} y=${ys.toList()}")

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        for (i in strips.indices) {
            // Seams sit halfway through each overlap.
            val left = if (i == 0) 0 else (xs[i] + xs[i - 1] + w) / 2 - Tokens.BLEND / 2
            val right = if (i == strips.lastIndex) outW else (xs[i] + xs[i + 1] + w) / 2 + Tokens.BLEND / 2
            val c0 = left.coerceIn(xs[i], xs[i] + w)
            val c1 = right.coerceIn(xs[i], xs[i] + w).coerceAtMost(outW)
            if (c1 <= c0) continue
            val regionW = c1 - c0
            val region = IntArray(regionW * outH)
            if (i > 0) out.getPixels(region, 0, regionW, c0, 0, regionW, outH)
            val strip = BitmapFactory.decodeByteArray(strips[i].jpeg, 0, strips[i].jpeg.size)
            val px = IntArray(w * h)
            strip.getPixels(px, 0, w, 0, 0, w, h)
            strip.recycle()
            val gain = gains[i]
            for (c in c0 until c1) {
                val s = c - xs[i]
                val a = if (i == 0) 1f else ((c - left).toFloat() / Tokens.BLEND).coerceIn(0f, 1f)
                for (r in 0 until outH) {
                    val v = r + top - ys[i]
                    if (v !in 0 until h) continue
                    val p = scale(px[v * w + s], gain)
                    val idx = r * regionW + (c - c0)
                    region[idx] = if (a >= 1f) p else mix(region[idx], p, a)
                }
            }
            out.setPixels(region, 0, regionW, c0, 0, regionW, outH)
        }
        return out
    }

    private class Gray(val px: IntArray, val w: Int, val h: Int)

    private fun gray(strip: Strip): Gray {
        val opts = BitmapFactory.Options().apply { inSampleSize = Tokens.SMALL }
        val b = BitmapFactory.decodeByteArray(strip.jpeg, 0, strip.jpeg.size, opts)
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val g = Gray(IntArray(px.size) { luma(px[it]) }, b.width, b.height)
        b.recycle()
        return g
    }

    /**
     * The shift of [b] against [a], in full-size pixels: the scene at (x, y) in [a] is at
     * (x - dx, y - dy) in [b]. Searches around [expected] on the small copies. Also returns the
     * match cost.
     */
    private fun align(a: Gray, b: Gray, expected: Int): Triple<Int, Int, Long> {
        val e = expected / Tokens.SMALL
        var best = Triple(e, 0, Long.MAX_VALUE)
        for (dy in -Tokens.SEARCH_Y..Tokens.SEARCH_Y) {
            for (dx in e - Tokens.SEARCH_X..e + Tokens.SEARCH_X) {
                if (dx <= 0 || dx >= a.w - a.w / 8) continue
                val c = cost(a, b, dx, dy)
                if (c < best.third) best = Triple(dx, dy, c)
            }
        }
        return Triple(best.first * Tokens.SMALL, best.second * Tokens.SMALL, best.third)
    }

    private fun cost(a: Gray, b: Gray, dx: Int, dy: Int): Long {
        var sum = 0L
        var n = 0L
        val y0 = maxOf(0, dy)
        val y1 = minOf(a.h, b.h + dy)
        var y = y0
        while (y < y1) {
            var x = dx
            while (x < a.w) {
                sum += abs(a.px[y * a.w + x] - b.px[(y - dy) * b.w + (x - dx)])
                n++
                x += 2
            }
            y += 2
        }
        return if (n < 200) Long.MAX_VALUE else sum * 1024 / n
    }

    /** How much brighter [a] is than [b] where they overlap. */
    private fun brightnessRatio(a: Gray, b: Gray, dx: Int, dy: Int): Float {
        val sdx = dx / Tokens.SMALL
        val sdy = dy / Tokens.SMALL
        var sa = 0L
        var sb = 0L
        for (y in maxOf(0, sdy) until minOf(a.h, b.h + sdy)) {
            for (x in sdx until a.w) {
                sa += a.px[y * a.w + x]
                sb += b.px[(y - sdy) * b.w + (x - sdx)]
            }
        }
        return if (sb == 0L) 1f else sa.toFloat() / sb
    }

    private fun luma(c: Int): Int =
        (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8

    private fun scale(c: Int, g: Float): Int {
        if (g == 1f) return c
        val r = (((c shr 16) and 0xFF) * g).toInt().coerceAtMost(255)
        val gr = (((c shr 8) and 0xFF) * g).toInt().coerceAtMost(255)
        val b = ((c and 0xFF) * g).toInt().coerceAtMost(255)
        return (0xFF shl 24) or (r shl 16) or (gr shl 8) or b
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val u = 1f - t
        val r = (((a shr 16) and 0xFF) * u + ((b shr 16) and 0xFF) * t).toInt()
        val g = (((a shr 8) and 0xFF) * u + ((b shr 8) and 0xFF) * t).toInt()
        val bl = ((a and 0xFF) * u + (b and 0xFF) * t).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    private fun sample(px: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        val xi = x.toInt().coerceIn(0, w - 2)
        val yi = y.toInt().coerceIn(0, h - 2)
        val fx = (x - xi).coerceIn(0f, 1f)
        val fy = (y - yi).coerceIn(0f, 1f)
        val top = mix(px[yi * w + xi], px[yi * w + xi + 1], fx)
        val bottom = mix(px[(yi + 1) * w + xi], px[(yi + 1) * w + xi + 1], fx)
        return mix(top, bottom, fy)
    }

    private class Argb(val pixels: IntArray, val width: Int, val height: Int)

    /** YUV_420_888 to upright ARGB (BT.601 full range, as camera frames are). */
    private fun uprightArgb(image: ImageProxy): Argb {
        val sw = image.width
        val sh = image.height
        val rot = image.imageInfo.rotationDegrees
        val yP = image.planes[0]
        val uP = image.planes[1]
        val vP = image.planes[2]
        val yB = yP.buffer
        val uB = uP.buffer
        val vB = vP.buffer
        val yRow = yP.rowStride
        val yPix = yP.pixelStride
        val uRow = uP.rowStride
        val uPix = uP.pixelStride
        val vRow = vP.rowStride
        val vPix = vP.pixelStride
        val sideways = rot % 180 != 0
        val ow = if (sideways) sh else sw
        val oh = if (sideways) sw else sh
        val out = IntArray(ow * oh)
        for (sy in 0 until sh) {
            for (sx in 0 until sw) {
                val yy = (yB.get(sy * yRow + sx * yPix).toInt() and 0xFF)
                val u = (uB.get((sy / 2) * uRow + (sx / 2) * uPix).toInt() and 0xFF) - 128
                val v = (vB.get((sy / 2) * vRow + (sx / 2) * vPix).toInt() and 0xFF) - 128
                val r = (yy + 1.402f * v).toInt().coerceIn(0, 255)
                val g = (yy - 0.344f * u - 0.714f * v).toInt().coerceIn(0, 255)
                val b = (yy + 1.772f * u).toInt().coerceIn(0, 255)
                val index = when (rot) {
                    90 -> sx * ow + (sh - 1 - sy)
                    180 -> (sh - 1 - sy) * ow + (sw - 1 - sx)
                    270 -> (sw - 1 - sx) * ow + sy
                    else -> sy * ow + sx
                }
                out[index] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Argb(out, ow, oh)
    }
}
