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

import com.google.common.truth.Truth.assertThat
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Test

class EraseAreaTest {
    private fun mask(vararg boxes: Box) = BooleanArray(100 * 80) { i ->
        boxes.any { i % 100 in it.left until it.right && i / 100 in it.top until it.bottom }
    }

    @Test
    fun farSpotsStayApartAndNearOnesJoin() {
        val a = Box(5, 5, 15, 15)
        val b = Box(18, 5, 25, 12)
        val far = Box(80, 60, 90, 70)
        val found = markedBoxes(mask(a, b, far), 100, 80, 4)
        assertThat(found).containsExactly(Box(5, 5, 25, 15), far)
    }

    @Test
    fun nothingMarkedGivesNothing() {
        assertThat(markedBoxes(BooleanArray(8000), 100, 80, 4)).isEmpty()
    }

    @Test
    fun maskGrowsEvenlyAlsoAtTheEdge() {
        val dot = FloatArray(400).also { it[1 * 20 + 1] = 1f }
        val grown = grownMask(dot, 20, 3)
        for (y in 0 until 20) for (x in 0 until 20) {
            assertThat(grown[y * 20 + x]).isEqualTo(if (x <= 4 && y <= 4) 1f else 0f)
        }
    }

    @Test
    fun fadeIsSolidOverTheMarksAndGoneAtTheEdgeOfTheFill() {
        val marked = FloatArray(1600) { if (it % 40 in 15..24 && it / 40 in 15..24) 1f else 0f }
        val alpha = softMask(grownMask(marked, 40, 4), 40, 3)
        val hole = grownMask(marked, 40, 7)
        for (i in marked.indices) {
            if (marked[i] == 1f) assertThat(alpha[i]).isWithin(1e-4f).of(1f)
            if (hole[i] == 0f) assertThat(alpha[i]).isWithin(1e-4f).of(0f)
        }
    }

    @Test
    fun aRingIsACircleAndAScribbleIsNot() {
        val ring = (0..30).flatMap {
            val angle = it / 30f * 6.1f
            listOf(100 + 50 * cos(angle), 100 + 40 * sin(angle))
        }
        assertThat(EraseMarks.isCircle(ring, 8f)).isTrue()
        val line = (0..30).flatMap { listOf(it * 5f, 40f) }
        assertThat(EraseMarks.isCircle(line, 8f)).isFalse()
        assertThat(EraseMarks.isCircle(line + line.chunked(2).reversed().flatten(), 8f)).isFalse()
    }
}
