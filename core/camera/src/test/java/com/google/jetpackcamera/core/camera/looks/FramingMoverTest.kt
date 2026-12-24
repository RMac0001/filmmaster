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

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FramingMoverTest {
    private fun head(x: Float, y: Float, height: Float) =
        HeadBox(x - height / 2, y - height / 2, x + height / 2, y + height / 2)

    private fun FramingMover.run(heads: List<HeadBox>, seconds: Float, from: Float = 0f): Framing {
        var now = this.now
        val frames = (seconds * 30).toInt()
        for (i in 1..frames) {
            now = step(heads, false, ((10f + from + i / 30f) * 1e9f).toLong())
            assertThat(now.x - now.size / 2).isAtLeast(-0.001f)
            assertThat(now.x + now.size / 2).isAtMost(1.001f)
            assertThat(now.y - now.size / 2).isAtLeast(-0.001f)
            assertThat(now.y + now.size / 2).isAtMost(1.001f)
        }
        return now
    }

    @Test
    fun smallFace_isFollowedCloser() {
        val now = FramingMover().run(listOf(head(0.65f, 0.4f, 0.15f)), 4f)
        assertThat(now.size).isWithin(0.02f).of(0.5f)
        assertThat(now.x).isWithin(0.02f).of(0.65f)
    }

    @Test
    fun group_opensUp() {
        val mover = FramingMover()
        val one = mover.run(listOf(head(0.4f, 0.4f, 0.15f)), 4f)
        val two = mover.run(listOf(head(0.2f, 0.4f, 0.15f), head(0.8f, 0.4f, 0.15f)), 4f, 4f)
        assertThat(two.size).isGreaterThan(one.size + 0.3f)
    }

    @Test
    fun nobody_returnsToTheWholePicture() {
        val mover = FramingMover()
        mover.run(listOf(head(0.65f, 0.4f, 0.15f)), 4f)
        assertThat(mover.run(emptyList(), 1f, 4f).size).isLessThan(0.55f)
        assertThat(mover.run(emptyList(), 5f, 5f).size).isGreaterThan(0.98f)
    }
}
