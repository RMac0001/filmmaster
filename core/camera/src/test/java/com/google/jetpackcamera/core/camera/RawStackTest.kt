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

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** FilmMaster: [RawStack] reads DNG strips, lines frames up and averages away noise. */
@RunWith(RobolectricTestRunner::class)
class RawStackTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val w = 640
    private val h = 480

    /** A random, non-repeating texture, smoothed a little, larger than the frame. */
    private val pad = 24
    private val field: Array<DoubleArray> = run {
        val r = Random(3)
        val raw = Array(h + 2 * pad) { DoubleArray(w + 2 * pad) { r.nextDouble(0.0, 3000.0) } }
        Array(h + 2 * pad) { y ->
            DoubleArray(w + 2 * pad) { x ->
                var sum = 0.0
                var n = 0
                for (yy in maxOf(0, y - 2)..minOf(h + 2 * pad - 1, y + 2)) {
                    for (xx in maxOf(0, x - 2)..minOf(w + 2 * pad - 1, x + 2)) {
                        sum += raw[yy][xx]
                        n++
                    }
                }
                500 + sum / n
            }
        }
    }

    /** The scene, sampled at ([x] + [dx], [y] + [dy]). */
    private fun scene(x: Int, y: Int, dx: Int, dy: Int): Double = field[y + dy + pad][x + dx + pad]

    /**
     * A big-endian DNG-like TIFF: IFD0 is a thumbnail (subfile 1) whose SubIFD holds the raw
     * image in two strips, as DngCreator lays it out.
     */
    private fun dng(pixels: IntArray): ByteArray {
        val pixelBytes = pixels.size * 2
        val headerSize = 1024
        val buf = ByteBuffer.allocate(headerSize + pixelBytes).order(ByteOrder.BIG_ENDIAN)
        buf.put('M'.code.toByte()).put('M'.code.toByte()).putShort(42).putInt(8)
        fun entry(tag: Int, type: Int, count: Int, value: Int) {
            buf.putShort(tag.toShort()).putShort(type.toShort()).putInt(count)
            if (type == 3 && count == 1) buf.putShort(value.toShort()).putShort(0) else buf.putInt(value)
        }
        // IFD0 at 8: thumbnail, pointing at the raw IFD at 200.
        buf.position(8)
        buf.putShort(2)
        entry(254, 4, 1, 1)
        entry(330, 4, 1, 200)
        buf.putInt(0)
        // Strip offsets and counts at 600 and 620.
        val half = pixelBytes / 2
        buf.position(600)
        buf.putInt(headerSize).putInt(headerSize + half)
        buf.position(620)
        buf.putInt(half).putInt(pixelBytes - half)
        buf.position(200)
        buf.putShort(9)
        entry(254, 4, 1, 0)
        entry(256, 4, 1, w)
        entry(257, 4, 1, h)
        entry(258, 3, 1, 16)
        entry(259, 3, 1, 1)
        entry(273, 4, 2, 600)
        entry(279, 4, 2, 620)
        entry(50714, 4, 1, 64)
        entry(50717, 4, 1, 4095)
        buf.putInt(0)
        buf.position(headerSize)
        pixels.forEach { buf.putShort(it.toShort()) }
        return buf.array()
    }

    private fun readRaw(bytes: ByteArray): IntArray {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return IntArray(w * h) { buf.getShort(1024 + 2 * it).toInt() and 0xFFFF }
    }

    @Test
    fun mergesShiftedNoisyFramesOntoTheFirst() {
        val random = Random(7)
        val truth = IntArray(w * h) { scene(it % w, it / w, 0, 0).toInt() }
        // Frame k sees the scene moved by an even shift, plus noise.
        val shifts = listOf(0 to 0, 4 to 2, -6 to 4, 2 to -8)
        val files = shifts.mapIndexed { k, (dx, dy) ->
            val px = IntArray(w * h) {
                (scene(it % w, it / w, dx, dy) + random.nextDouble(-60.0, 60.0)).toInt()
            }
            File(folder.root, "f$k.dng").apply { writeBytes(dng(px)) }
        }
        val first = readRaw(files[0].readBytes())
        val merged = readRaw(RawStack.merge(files)!!)

        // Away from the edges (where shifted frames have no data), merged is closer to truth.
        fun error(px: IntArray): Double {
            var sum = 0.0
            var n = 0
            for (y in 20 until h - 20) for (x in 20 until w - 20) {
                sum += abs(px[y * w + x] - truth[y * w + x])
                n++
            }
            return sum / n
        }
        assertThat(error(merged)).isLessThan(error(first) * 0.65)
    }

    @Test
    fun keepsEverythingButThePixels() {
        val px = IntArray(w * h) { 1000 }
        val a = File(folder.root, "a.dng").apply { writeBytes(dng(px)) }
        val b = File(folder.root, "b.dng").apply { writeBytes(dng(px)) }
        val merged = RawStack.merge(listOf(a, b))!!
        assertThat(merged.copyOfRange(0, 1024)).isEqualTo(a.readBytes().copyOfRange(0, 1024))
    }
}
