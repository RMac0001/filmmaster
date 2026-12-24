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
import com.google.jetpackcamera.core.camera.looks.Filters
import org.junit.Test

class SlowPartTest {
    @Test
    fun onlyTheChosenPartStaysSlow() {
        val slow = SlowPart(2_000, 4_000, times = 8)
        assertThat(slow.speedAt(1_999)).isEqualTo(8f)
        assertThat(slow.speedAt(2_000)).isEqualTo(1f)
        assertThat(slow.speedAt(4_000)).isEqualTo(8f)
    }

    @Test
    fun exportCountsFromTheTrimmedStart() {
        val speed = SlowPartSpeed(SlowPart(2_000, 4_000, times = 4), offsetMillis = 500)
        assertThat(speed.getSpeed(0)).isEqualTo(4f)
        assertThat(speed.getNextSpeedChangeTimeUs(0)).isEqualTo(1_500_000)
        assertThat(speed.getSpeed(1_500_000)).isEqualTo(1f)
        assertThat(speed.getNextSpeedChangeTimeUs(1_500_000)).isEqualTo(3_500_000)
        assertThat(speed.getSpeed(3_500_000)).isEqualTo(4f)
    }

    @Test
    fun grainFollowsTheFilterUntilSetByHand() {
        val grainy = Filters.BUILT_IN.first { it.name == "Grainy Mono" }
        val slide = Filters.BUILT_IN.first { it.name == "Slide" }
        val look = EditLook().with(grainy)
        assertThat(look.grain).isEqualTo(grainy.grain)
        assertThat(look.with(slide).grain).isEqualTo(slide.grain)
        assertThat(look.copy(grain = 0.9f).with(slide).grain).isEqualTo(0.9f)
    }
}
