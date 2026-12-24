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

class FilterParamsTest {
    private fun pixels(color: (Int) -> Triple<Int, Int, Int>) = IntArray(256 * 256) {
        val (r, g, b) = color(it % 256)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    @Test
    fun encodeRoundTrips() {
        Filters.BUILT_IN.forEach {
            assertThat(FilterParams.decode(it.params.encode())).isEqualTo(it.params)
        }
        assertThat(FilterParams.decode("1,2,junk")).isNull()
    }

    @Test
    fun grayPhotoGivesABlackAndWhiteFilter() {
        assertThat(FilterParams.fromPixels(pixels { Triple(it, it, it) }).saturation).isEqualTo(0f)
    }

    @Test
    fun warmPhotoGivesAWarmFilter() {
        val params = FilterParams.fromPixels(pixels { Triple(it, it * 8 / 10, it * 5 / 10) })
        assertThat(params.highlights[0]).isGreaterThan(0.02f)
        assertThat(params.highlights[2]).isLessThan(-0.02f)
    }

    @Test
    fun curveAlwaysRises() {
        listOf(0, 40, 128, 220, 255).forEach { flat ->
            val curve = FilterParams.fromPixels(pixels { Triple(flat, flat, flat) }).curve
            assertThat(curve).isInStrictOrder()
            assertThat(curve.last()).isAtMost(1f)
            assertThat(curve.first()).isAtLeast(0f)
        }
    }
}
