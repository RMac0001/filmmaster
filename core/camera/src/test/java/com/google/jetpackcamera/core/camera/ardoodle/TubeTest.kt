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
package com.google.jetpackcamera.core.camera.ardoodle

import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Test

class TubeTest {
    @Test
    fun ringsKeepTheirRadius() {
        val points = List(5) { floatArrayOf(it * 0.01f, 0f, 0f) }
        val v = Tube.vertices(points, 0.004f)
        val middle = v.size / 2 - (v.size / 2) % Tube.FLOATS_PER_VERTEX
        assertThat(abs(hypot(v[middle + 1], v[middle + 2]) - 0.004f)).isLessThan(1e-5f)
        assertThat(v.none { it.isNaN() }).isTrue()
    }

    @Test
    fun aSinglePointMakesABall() {
        val v = Tube.vertices(listOf(floatArrayOf(1f, 2f, 3f)), 0.01f)
        assertThat(v.none { it.isNaN() }).isTrue()
        val xs = v.toList().chunked(Tube.FLOATS_PER_VERTEX).map { it[0] }
        assertThat(xs.max() - xs.min()).isWithin(1e-4f).of(0.02f)
    }

    @Test
    fun indicesStayInRange() {
        val v = Tube.vertices(List(3) { floatArrayOf(0f, it * 0.1f, 0f) }, 0.01f)
        assertThat(Tube.indices(v.size).max()).isLessThan(v.size / Tube.FLOATS_PER_VERTEX)
    }
}
