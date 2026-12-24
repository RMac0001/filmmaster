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
import org.junit.Test

class EditGeometryTest {
    private fun EditGeometry.source(x: Float, y: Float): Pair<Float, Float> {
        val m = toSource(400, 300)
        return m[0] * x + m[1] * y + m[2] to m[3] * x + m[4] * y + m[5]
    }

    private fun assertAt(actual: Pair<Float, Float>, x: Float, y: Float) {
        assertThat(actual.first).isWithin(1e-4f).of(x)
        assertThat(actual.second).isWithin(1e-4f).of(y)
    }

    @Test
    fun unchangedMapsToItself() {
        assertAt(EditGeometry().source(0.2f, 0.7f), 0.2f, 0.7f)
        assertThat(EditGeometry().outputSize(400, 300)).isEqualTo(400 to 300)
    }

    @Test
    fun rightTurnPutsTheBottomLeftCornerOnTop() {
        val turned = EditGeometry().turnedRight()
        assertThat(turned.outputSize(400, 300)).isEqualTo(300 to 400)
        assertAt(turned.source(0f, 0f), 0f, 1f)
        assertAt(turned.source(1f, 0f), 0f, 0f)
    }

    @Test
    fun mirrorSwapsSidesAlsoAfterATurn() {
        assertAt(EditGeometry().mirrored().source(0f, 0f), 1f, 0f)
        // Mirroring what is on screen, whatever was done before.
        val turned = EditGeometry(crop = CropRect(0.1f, 0.2f, 0.6f, 0.9f)).turnedRight()
        val (x, y) = turned.source(0.3f, 0.4f)
        assertAt(turned.mirrored().source(0.7f, 0.4f), x, y)
    }

    @Test
    fun turningKeepsWhatIsOnScreen() {
        val start = EditGeometry(crop = CropRect(0.1f, 0.2f, 0.6f, 0.9f), straighten = 7f).mirrored()
        val (x, y) = start.source(0.25f, 0.4f)
        assertAt(start.turnedRight().source(0.6f, 0.25f), x, y)
        var round = start
        repeat(4) { round = round.turnedRight() }
        assertAt(round.source(0.25f, 0.4f), x, y)
    }

    @Test
    fun levelingLeavesNoEmptyCorners() {
        for (angle in listOf(-45f, -10f, 3f, 45f)) {
            for (geometry in listOf(
                EditGeometry(straighten = angle),
                EditGeometry(turns = 1, straighten = angle)
            )) {
                for (x in listOf(0f, 1f)) for (y in listOf(0f, 1f)) {
                    val (u, v) = geometry.source(x, y)
                    assertThat(u).isIn(com.google.common.collect.Range.closed(-1e-4f, 1.0001f))
                    assertThat(v).isIn(com.google.common.collect.Range.closed(-1e-4f, 1.0001f))
                }
            }
        }
    }

    @Test
    fun slidersAtZeroAreLeftOut() {
        val look = EditLook().with(Adjustment.WARMTH, 0.5f)
        assertThat(look[Adjustment.WARMTH]).isEqualTo(0.5f)
        assertThat(look.with(Adjustment.WARMTH, 0f)).isEqualTo(EditLook())
        assertThat(look.with(Adjustment.VIGNETTE, -1f)[Adjustment.VIGNETTE]).isEqualTo(0f)
    }
}
