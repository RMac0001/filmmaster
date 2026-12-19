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

import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * FilmMaster: multi-frame RAW. Several DNGs taken in a quick row are lined up and averaged into
 * one, which lowers noise the way a longer exposure would without its motion blur.
 *
 * The merge works on the DNGs CameraX writes: it finds the raw image's strips in the first file,
 * averages the sensor values of every frame into them, and keeps everything else (color
 * matrices, lens data, orientation) exactly as the camera wrote it. Shifts move by whole 2x2
 * color cells, so the Bayer pattern stays in phase.
 */
object RawStack {
    private const val TAG = "RawStack"

    /** Frame counts offered in Camera Tools. */
    val choices = listOf(1, 4, 8)

    private val _frames = MutableStateFlow(1)

    /** How many RAW frames each press merges; 1 saves a single DNG as before. */
    val frames: StateFlow<Int> = _frames.asStateFlow()

    fun setFrames(count: Int) {
        _frames.value = count
    }

    private object Tokens {
        const val SMALL = 8
        const val COARSE = 12
        const val FLOOR_SHARE = 0.03f
        const val SIGNAL_SHARE = 0.15f
    }

    /** The raw image inside a DNG: where its bytes are and how to read them. */
    private class RawLayout(
        val width: Int,
        val height: Int,
        val strips: List<Pair<Int, Int>>,
        val order: ByteOrder,
        val black: Int,
        val white: Int
    )

    /**
     * Merges [files] (DNGs from one press, the first is the reference) and returns the merged
     * DNG's bytes, or null if the files can't be read the same way.
     */
    fun merge(files: List<File>): ByteArray? {
        val base = files.first().readBytes()
        val layout = readLayout(base) ?: return null.also { Log.w(TAG, "No raw image found") }
        val w = layout.width
        val h = layout.height
        val ref = readPixels(base, layout)
        val sum = IntArray(ref.size) { ref[it].toInt() and 0xFFFF }
        val floor = (layout.white - layout.black) * Tokens.FLOOR_SHARE
        var used = 1
        for (file in files.drop(1)) {
            val bytes = file.readBytes()
            val other = readLayout(bytes)
            if (other == null || other.width != w || other.height != h) continue
            val px = readPixels(bytes, other)
            val (dx, dy) = findShift(ref, px, w, h)
            Log.d(TAG, "Frame ${used + 1}: shift $dx, $dy")
            for (y in 0 until h) {
                val sy = y + dy
                val row = y * w
                for (x in 0 until w) {
                    val r = ref[row + x].toInt() and 0xFFFF
                    val sx = x + dx
                    // Outside the frame, or something moved: keep the reference's value there.
                    val v = if (sx in 0 until w && sy in 0 until h) {
                        val o = px[sy * w + sx].toInt() and 0xFFFF
                        val limit = floor + (r - layout.black).coerceAtLeast(0) * Tokens.SIGNAL_SHARE
                        if (abs(o - r) <= limit) o else r
                    } else {
                        r
                    }
                    sum[row + x] += v
                }
            }
            used++
        }
        Log.d(TAG, "Merged $used of ${files.size} RAW frames (${w}x$h)")
        val out = base.copyOf()
        writePixels(out, layout, IntArray(sum.size) { (sum[it] + used / 2) / used })
        return out
    }

    /** A small brightness copy: each output value sums a [factor] x [factor] block. */
    private class Small(val px: IntArray, val w: Int, val h: Int)

    private fun shrink(px: ShortArray, w: Int, h: Int, factor: Int): Small {
        val sw = w / factor
        val sh = h / factor
        val out = IntArray(sw * sh)
        for (y in 0 until sh * factor) {
            val row = y * w
            val orow = (y / factor) * sw
            for (x in 0 until sw * factor) {
                out[orow + x / factor] += px[row + x].toInt() and 0xFFFF
            }
        }
        return Small(out, sw, sh)
    }

    /**
     * The offset, in full-size pixels (always even), at which [b] matches [a]: b[x + o] ≈ a[x].
     * A wide search on 1/8-size copies, then a close one on 1/2-size copies (whole color cells).
     */
    private fun findShift(a: ShortArray, b: ShortArray, w: Int, h: Int): Pair<Int, Int> {
        val a8 = shrink(a, w, h, Tokens.SMALL)
        val b8 = shrink(b, w, h, Tokens.SMALL)
        val coarse = search(a8, b8, 0, 0, Tokens.COARSE, 1)
        val a2 = shrink(a, w, h, 2)
        val b2 = shrink(b, w, h, 2)
        val ratio = Tokens.SMALL / 2
        val fine = search(a2, b2, coarse.first * ratio, coarse.second * ratio, ratio + 1, 2)
        return fine.first * 2 to fine.second * 2
    }

    private fun search(
        a: Small,
        b: Small,
        cx: Int,
        cy: Int,
        reach: Int,
        sample: Int
    ): Pair<Int, Int> {
        val margin = maxOf(abs(cx), abs(cy)) + reach + 1
        // Start from the center, so a flat picture (every offset alike) stays put.
        var bestX = cx
        var bestY = cy
        var best = cost(a, b, cx, cy, margin, sample)
        for (dy in cy - reach..cy + reach) {
            for (dx in cx - reach..cx + reach) {
                val c = cost(a, b, dx, dy, margin, sample)
                if (c < best) {
                    best = c
                    bestX = dx
                    bestY = dy
                }
            }
        }
        return bestX to bestY
    }

    private fun cost(a: Small, b: Small, dx: Int, dy: Int, margin: Int, sample: Int): Long {
        var sum = 0L
        var n = 0
        var y = margin
        while (y < a.h - margin) {
            val sy = y + dy
            var x = margin
            while (x < a.w - margin) {
                sum += abs(a.px[y * a.w + x] - b.px[sy * b.w + x + dx])
                n++
                x += sample
            }
            y += sample
        }
        return if (n == 0) Long.MAX_VALUE else sum / n
    }

    // --- DNG (TIFF) reading and writing ---

    private fun readPixels(bytes: ByteArray, layout: RawLayout): ShortArray {
        val out = ShortArray(layout.width * layout.height)
        var i = 0
        for ((offset, count) in layout.strips) {
            val buf = ByteBuffer.wrap(bytes, offset, count).order(layout.order)
            while (buf.remaining() >= 2 && i < out.size) out[i++] = buf.short
        }
        return out
    }

    private fun writePixels(bytes: ByteArray, layout: RawLayout, px: IntArray) {
        var i = 0
        for ((offset, count) in layout.strips) {
            val buf = ByteBuffer.wrap(bytes, offset, count).order(layout.order)
            while (buf.remaining() >= 2 && i < px.size) {
                buf.putShort(px[i++].coerceIn(0, 0xFFFF).toShort())
            }
        }
    }

    private fun readLayout(bytes: ByteArray): RawLayout? {
        if (bytes.size < 8) return null
        val order = when {
            bytes[0] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            bytes[0] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            else -> return null
        }
        val buf = ByteBuffer.wrap(bytes).order(order)
        val ifds = ArrayDeque<Int>()
        ifds.add(buf.getInt(4))
        val seen = HashSet<Int>()
        while (ifds.isNotEmpty()) {
            val at = ifds.removeFirst()
            if (at <= 0 || at + 2 > bytes.size || !seen.add(at)) continue
            val tags = readIfd(buf, at)
            tags[SUB_IFDS]?.let { ifds.addAll(it) }
            val next = buf.getInt(at + 2 + 12 * (buf.getShort(at).toInt() and 0xFFFF))
            if (next > 0) ifds.add(next)
            val subfile = tags[NEW_SUBFILE_TYPE]?.firstOrNull() ?: 0
            val bits = tags[BITS_PER_SAMPLE]?.firstOrNull() ?: 0
            val compression = tags[COMPRESSION]?.firstOrNull() ?: 1
            val offsets = tags[STRIP_OFFSETS] ?: continue
            val counts = tags[STRIP_BYTE_COUNTS] ?: continue
            if (subfile != 0 || bits != 16 || compression != 1 || offsets.size != counts.size) continue
            val width = tags[IMAGE_WIDTH]?.firstOrNull() ?: continue
            val height = tags[IMAGE_LENGTH]?.firstOrNull() ?: continue
            if (counts.sum().toLong() < width.toLong() * height * 2) continue
            return RawLayout(
                width,
                height,
                offsets.zip(counts),
                order,
                black = tags[BLACK_LEVEL]?.firstOrNull() ?: 0,
                white = tags[WHITE_LEVEL]?.firstOrNull() ?: 0xFFFF
            )
        }
        return null
    }

    /** The integer values of each tag in the IFD at [at] (rational and float tags read as 0). */
    private fun readIfd(buf: ByteBuffer, at: Int): Map<Int, List<Int>> {
        val n = buf.getShort(at).toInt() and 0xFFFF
        val out = HashMap<Int, List<Int>>()
        for (i in 0 until n) {
            val e = at + 2 + 12 * i
            if (e + 12 > buf.limit()) break
            val tag = buf.getShort(e).toInt() and 0xFFFF
            val type = buf.getShort(e + 2).toInt() and 0xFFFF
            val count = buf.getInt(e + 4)
            val size = when (type) {
                SHORT -> 2
                LONG, IFD -> 4
                BYTE -> 1
                RATIONAL -> 8
                else -> continue
            }
            if (count <= 0 || count > MAX_VALUES) continue
            val base = if (size * count <= 4) e + 8 else buf.getInt(e + 8)
            if (base < 0 || base + size * count > buf.limit()) continue
            out[tag] = List(count) { k ->
                when (size) {
                    2 -> buf.getShort(base + 2 * k).toInt() and 0xFFFF
                    1 -> buf.get(base + k).toInt() and 0xFF
                    8 -> {
                        val den = buf.getInt(base + 8 * k + 4)
                        if (den == 0) 0 else buf.getInt(base + 8 * k) / den
                    }
                    else -> buf.getInt(base + 4 * k)
                }
            }
        }
        return out
    }

    private const val NEW_SUBFILE_TYPE = 254
    private const val IMAGE_WIDTH = 256
    private const val IMAGE_LENGTH = 257
    private const val BITS_PER_SAMPLE = 258
    private const val COMPRESSION = 259
    private const val STRIP_OFFSETS = 273
    private const val STRIP_BYTE_COUNTS = 279
    private const val SUB_IFDS = 330
    private const val BLACK_LEVEL = 50714
    private const val WHITE_LEVEL = 50717
    private const val BYTE = 1
    private const val SHORT = 3
    private const val LONG = 4
    private const val RATIONAL = 5
    private const val IFD = 13
    private const val MAX_VALUES = 100_000
}
