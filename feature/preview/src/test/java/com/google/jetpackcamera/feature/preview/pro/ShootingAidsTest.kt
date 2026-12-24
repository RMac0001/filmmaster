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
package com.google.jetpackcamera.feature.preview.pro

import com.google.common.truth.Truth.assertThat
import com.google.jetpackcamera.feature.preview.smart.readLens
import kotlin.random.Random
import org.junit.Test

class ShootingAidsTest {
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun zebra_coversOnlyBrightPixels() {
        val pixels = IntArray(64) { gray(if (it < 32) 250 else 200) }
        zebraMask(pixels, 8, 95, 0)
        assertThat(pixels.take(32).none { it == 0 }).isTrue()
        assertThat(pixels.take(32).toSet()).hasSize(2)
        assertThat(pixels.drop(32).all { it == 0 }).isTrue()
    }

    @Test
    fun waveform_putsWhiteAtTheTopAndBlackAtTheBottom() {
        // Left column black, right column white, 10 rows.
        val pixels = IntArray(20) { gray(if (it % 2 == 0) 0 else 255) }
        val trace = scopeTrace(pixels, 2, parade = false)
        val rows = trace.size / 2
        assertThat(trace[(rows - 1) * 2]).isNotEqualTo(0)
        assertThat(trace[1]).isNotEqualTo(0)
        assertThat(trace.count { it != 0 }).isEqualTo(2)
    }

    @Test
    fun parade_showsEachColorInItsOwnPart() {
        val red = IntArray(10) { 0xFFFF0000.toInt() }
        val trace = scopeTrace(red, 1, parade = true)
        assertThat(trace[0]).isNotEqualTo(0)
        assertThat(trace[1]).isEqualTo(0)
        assertThat(trace[2]).isEqualTo(0)
    }

    @Test
    fun lens_softOrHazyPictureLooksDirty_sharpOrBlankDoesNot() {
        val w = 240
        val h = 320
        // Random blocks, like a room full of things.
        val random = Random(7)
        val blocks = IntArray(20 * 20) { random.nextInt(10, 245) }
        val sharp = IntArray(w * h) { blocks[it / w / 16 * 20 + it % w / 16] }
        fun reading(luma: IntArray) = readLens(IntArray(luma.size) { gray(luma[it]) }, w)
        assertThat(reading(sharp).looksDirty).isFalse()
        assertThat(reading(blur(sharp, w, 4)).looksDirty).isTrue()
        val hazy = blur(sharp, w, 2).map { 70 + it * 185 / 255 }.toIntArray()
        assertThat(reading(hazy).looksDirty).isTrue()
        assertThat(reading(IntArray(w * h) { 180 + it % 3 }).looksDirty).isFalse()
    }

    private fun blur(luma: IntArray, w: Int, r: Int): IntArray {
        var from = luma
        repeat(2) {
            for (step in listOf(1, w)) {
                val source = from
                from = IntArray(source.size) { i ->
                    var sum = 0
                    for (d in -r..r) sum += source[(i + d * step).coerceIn(source.indices)]
                    sum / (2 * r + 1)
                }
            }
        }
        return from
    }
}
