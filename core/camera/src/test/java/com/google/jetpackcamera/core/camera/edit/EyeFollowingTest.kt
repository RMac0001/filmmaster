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
import kotlin.math.sin
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class EyeFollowingTest {
    /** A pattern without repeats, moved [right] and [down] pixels. */
    private fun picture(right: Float, down: Float) = FloatArray(WIDTH * HEIGHT * 3) {
        val x = it / 3 % WIDTH - right
        val y = it / 3 / WIDTH - down
        0.5f + 0.25f * sin(x * 0.45f + y * 0.1f) + 0.25f * sin(y * 0.5f - x * 0.07f)
    }

    @Test
    fun shiftBetween_findsWhereTheHeadWent() {
        for ((right, down) in listOf(0f to 0f, 3f to -2f, -5f to 4f, 1.5f to 0.5f)) {
            val found = shiftBetween(picture(0f, 0f), picture(right, down), WIDTH, HEIGHT, REACH)
            assertThat(found.first).isWithin(0.3f).of(right)
            assertThat(found.second).isWithin(0.3f).of(down)
        }
    }

    @Test
    fun shiftBetween_plainPictures_staysPut() {
        val plain = FloatArray(WIDTH * HEIGHT * 3) { 0.5f }
        assertThat(shiftBetween(plain, plain, WIDTH, HEIGHT, REACH)).isEqualTo(0f to 0f)
    }

    @Test
    fun follows_onlyThePlayingVideo() {
        assertThat(follows(null, 0)).isFalse()
        assertThat(follows(1_000_000, 1_033_000)).isTrue()
        // The same frame again, a paused frame nudged by a millisecond, and jumps.
        assertThat(follows(1_000_000, 1_000_000)).isFalse()
        assertThat(follows(1_000_000, 1_001_000)).isFalse()
        assertThat(follows(1_000_000, 900_000)).isFalse()
        assertThat(follows(1_000_000, 3_000_000)).isFalse()
    }

    private companion object {
        const val WIDTH = 32
        const val HEIGHT = 24
        const val REACH = 6
    }
}
