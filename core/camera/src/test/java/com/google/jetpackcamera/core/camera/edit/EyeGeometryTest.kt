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

class EyeGeometryTest {
    private val eye = Eye(100f, 50f, 155f, 50f, 127.5f, 50f, 24f, open = 0.3f)

    @Test
    fun centeredIrisLooksAhead() {
        assertThat(eye.gaze!!.size).isWithin(1e-3f).of(0f)
        val upRight = eye.copy(irisX = 130f, irisY = 46f).gaze!!
        assertThat(upRight.up).isWithin(0.1f).of(17.8f)
        assertThat(upRight.right).isWithin(0.1f).of(7.0f)
    }

    @Test
    fun boxIsCenteredOnTheEye() {
        val box = EyeBox.around(eye)!!
        assertThat(box.acrossX).isWithin(1e-3f).of(100f)
        assertThat(box.toPictureX(0.5f, 0.5f)).isWithin(1e-3f).of(127.5f)
        assertThat(box.toPictureY(0.5f, 0.5f)).isWithin(1e-3f).of(50f)
        assertThat(EyeBox.around(eye.copy(rightX = 105f))).isNull()
    }

    @Test
    fun flippingTwiceChangesNothing() {
        val picture = FloatArray(4 * 2 * 3) { it.toFloat() }
        assertThat(flipped(picture, 4).take(3)).containsExactly(9f, 10f, 11f).inOrder()
        assertThat(flipped(flipped(picture, 4), 4)).isEqualTo(picture)
    }

    @Test
    fun headAnglesReadBack() {
        assertThat(head(0f, 0f).size).isWithin(1e-2f).of(0f)
        assertThat(head(0f, 25f).right).isWithin(0.1f).of(25f)
        assertThat(head(-15f, 0f).up).isWithin(0.1f).of(-15f)
    }

    @Test
    fun strengthHoldsBack() {
        val ahead = Gaze(0f, 0f)
        assertThat(eyeStrength(Gaze(8f, 0f), ahead, 0.3f, 1f)).isEqualTo(1f)
        assertThat(eyeStrength(Gaze(31f, 0f), ahead, 0.3f, 1f)).isEqualTo(0f)
        assertThat(eyeStrength(Gaze(0f, 12f), ahead, 0.3f, 1f)).isEqualTo(0f)
        assertThat(eyeStrength(Gaze(8f, 0f), Gaze(0f, 40f), 0.3f, 1f)).isEqualTo(0f)
        assertThat(eyeStrength(Gaze(8f, 0f), ahead, 0.09f, 1f)).isEqualTo(0f)
    }

    @Test
    fun lightIsFoundOnTheIrisOnly() {
        val side = 48
        val picture = FloatArray(side * side * 3) { 0.2f }
        fun light(x: Int, y: Int) {
            for (dy in 0..2) for (dx in 0..2) for (c in 0..2) {
                picture[3 * ((y + dy) * side + x + dx) + c] = 0.9f
            }
        }
        assertThat(lightOnIris(picture, side, 24f, 24f, 24f)).isNull()
        light(25, 20)
        light(2, 2)
        val found = lightOnIris(picture, side, 24f, 24f, 24f)!!
        assertThat(found.x).isWithin(0.1f).of(26.5f)
        assertThat(found.y).isWithin(0.1f).of(21.5f)
        assertThat(found.layer[3 * (21 * side + 26)]).isWithin(0.01f).of(0.7f)
        assertThat(found.layer[3 * (3 * side + 3)]).isEqualTo(0f)
    }

    /** The head of a flat face turned by these degrees. */
    private fun head(up: Float, right: Float): Gaze {
        val points = FloatArray(FACE_POINTS * 3)
        fun put(i: Int, x: Float, y: Float) {
            val pitch = Math.toRadians(up.toDouble())
            val yaw = Math.toRadians(right.toDouble())
            // Up tips the forehead back; right brings the picture-left cheek forward.
            val y1 = y * cos(pitch)
            val z1 = -y * sin(pitch)
            points[3 * i] = (x * cos(yaw) - z1 * sin(yaw)).toFloat()
            points[3 * i + 1] = y1.toFloat()
            points[3 * i + 2] = (x * sin(yaw) + z1 * cos(yaw)).toFloat()
        }
        put(234, -50f, 0f)
        put(454, 50f, 0f)
        put(10, 0f, -60f)
        put(152, 0f, 60f)
        return FaceMesh(points, 1f).head
    }
}
