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
package com.google.jetpackcamera.core.camera.group

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/**
 * FilmMaster: Add Me. The first photo is kept (and shown small on the camera screen to line up
 * the next one); the photographer then swaps places and takes the second. The second is lined up
 * on the first by the best shift of the whole picture, ML Kit selfie segmentation finds the
 * people in each, and anyone in the second who isn't in the first is laid into the first with a
 * soft edge. The joined photo is saved as an extra; both originals are kept.
 */
object AddMe {
    private const val TAG = "AddMe"
    private const val WORK_SIDE = 1024
    private const val GHOST_SIDE = 480
    private const val PERSON = 0.5f
    private const val MIN_NEW_SHARE = 0.005f
    private const val FEATHER = 6

    private class First(val jpeg: ByteArray, val degrees: Int)

    private var first: First? = null
    private val _ghost = MutableStateFlow<Bitmap?>(null)

    /** A small copy of the first photo while Add Me waits for the second, else null. */
    val ghost: StateFlow<Bitmap?> = _ghost.asStateFlow()

    /** Forgets the first photo, to start over. */
    fun reset() {
        first = null
        _ghost.value = null
    }

    /** Called with each Add Me photo once saved. */
    internal suspend fun onPhoto(resolver: ContentResolver, photo: Uri) {
        val jpeg = readPhoto(resolver, photo) ?: return
        val degrees = exifDegrees(jpeg)
        val kept = first
        if (kept == null) {
            first = First(jpeg, degrees)
            _ghost.value = decodeUpright(jpeg, degrees, GHOST_SIDE)
            return
        }
        reset()
        try {
            join(resolver, kept, First(jpeg, degrees))
        } catch (e: Exception) {
            Log.e(TAG, "Add Me failed; both photos are kept", e)
        }
    }

    private suspend fun join(resolver: ContentResolver, one: First, two: First) {
        val small1 = decodeUpright(one.jpeg, one.degrees, WORK_SIDE) ?: return
        val small2 = decodeUpright(two.jpeg, two.degrees, WORK_SIDE) ?: return
        if (small1.width != small2.width || small1.height != small2.height) return
        val w = small1.width
        val h = small1.height
        val (dx, dy) = bestShift(gray(small1), gray(small2), w, h)
        val mask1 = people(small1)
        val mask2 = people(small2)
        small1.recycle()
        small2.recycle()
        // New people: in the second (shifted onto the first) but not in the first.
        val fresh = FloatArray(w * h)
        var count = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val x2 = x + dx
                val y2 = y + dy
                if (x2 !in 0 until w || y2 !in 0 until h) continue
                val p2 = mask2[y2 * w + x2]
                val p1 = mask1[y * w + x]
                if (p2 > PERSON && p1 < PERSON) {
                    fresh[y * w + x] = 1f
                    count++
                }
            }
        }
        if (count < w * h * MIN_NEW_SHARE) {
            Log.d(TAG, "No new person found in the second photo")
            return
        }
        repeat(3) { boxBlur(fresh, w, h, FEATHER) }

        val base = decodeUpright(one.jpeg, one.degrees) ?: return
        val add = decodeUpright(two.jpeg, two.degrees) ?: return
        val scale = base.width.toFloat() / w
        val alpha = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        alpha.setPixels(
            IntArray(w * h) { (fresh[it].coerceIn(0f, 1f) * 255).toInt() shl 24 },
            0, w, 0, 0, w, h
        )
        val canvas = Canvas(base)
        val layer = canvas.saveLayer(null, null)
        val filter = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(add, -dx * scale, -dy * scale, filter)
        canvas.save()
        canvas.scale(base.width.toFloat() / w, base.height.toFloat() / h)
        canvas.drawBitmap(
            alpha, 0f, 0f,
            Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
        )
        canvas.restore()
        canvas.restoreToCount(layer)
        add.recycle()
        alpha.recycle()
        val saved = saveGroupPhoto(resolver, base, "addme")
        base.recycle()
        Log.d(TAG, "Saved Add Me (shift $dx,$dy at $w px): $saved")
    }

    private suspend fun people(bitmap: Bitmap): FloatArray {
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
        try {
            val mask = segmenter.process(InputImage.fromBitmap(bitmap, 0)).await()
            val buffer = mask.buffer.apply { rewind() }
            val out = FloatArray(bitmap.width * bitmap.height)
            // The mask matches the input size here; guard anyway.
            if (mask.width != bitmap.width || mask.height != bitmap.height) return out
            for (i in out.indices) out[i] = buffer.float
            return out
        } finally {
            segmenter.close()
        }
    }

    private fun gray(bitmap: Bitmap): IntArray {
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return IntArray(px.size) { (px[it] shr 8) and 0xFF }
    }

    /** The shift (in [w]-wide pixels) that lines the second picture up on the first. */
    private fun bestShift(a: IntArray, b: IntArray, w: Int, h: Int): Pair<Int, Int> {
        // Coarse search on a quarter-size copy, then refine at full working size.
        val f = 4
        val cw = w / f
        val ch = h / f
        val ca = IntArray(cw * ch) { a[(it / cw) * f * w + (it % cw) * f] }
        val cb = IntArray(cw * ch) { b[(it / cw) * f * w + (it % cw) * f] }
        var best = 0 to 0
        var bestCost = Long.MAX_VALUE
        val range = cw / 10
        for (sy in -range..range) for (sx in -range..range) {
            val cost = cost(ca, cb, cw, ch, sx, sy, 2)
            if (cost < bestCost) {
                bestCost = cost
                best = sx to sy
            }
        }
        var fine = best.first * f to best.second * f
        bestCost = Long.MAX_VALUE
        val center = fine
        for (sy in -f..f) for (sx in -f..f) {
            val c = cost(a, b, w, h, center.first + sx, center.second + sy, 2)
            if (c < bestCost) {
                bestCost = c
                fine = center.first + sx to center.second + sy
            }
        }
        return fine
    }

    /** Mean absolute difference over the overlap, sampling every [step] pixels. */
    private fun cost(a: IntArray, b: IntArray, w: Int, h: Int, sx: Int, sy: Int, step: Int): Long {
        var sum = 0L
        var n = 0L
        var y = maxOf(0, -sy)
        while (y < minOf(h, h - sy)) {
            var x = maxOf(0, -sx)
            while (x < minOf(w, w - sx)) {
                sum += abs(a[y * w + x] - b[(y + sy) * w + x + sx])
                n++
                x += step
            }
            y += step
        }
        return if (n == 0L) Long.MAX_VALUE else sum * 1024 / n
    }

    private fun boxBlur(v: FloatArray, w: Int, h: Int, r: Int) {
        val tmp = FloatArray(v.size)
        for (y in 0 until h) {
            var acc = 0f
            for (x in -r..r) acc += v[y * w + x.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[y * w + x] = acc / (2 * r + 1)
                acc += v[y * w + (x + r + 1).coerceIn(0, w - 1)] - v[y * w + (x - r).coerceIn(0, w - 1)]
            }
        }
        for (x in 0 until w) {
            var acc = 0f
            for (y in -r..r) acc += tmp[y.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                v[y * w + x] = acc / (2 * r + 1)
                acc += tmp[(y + r + 1).coerceIn(0, h - 1) * w + x] - tmp[(y - r).coerceIn(0, h - 1) * w + x]
            }
        }
    }
}
