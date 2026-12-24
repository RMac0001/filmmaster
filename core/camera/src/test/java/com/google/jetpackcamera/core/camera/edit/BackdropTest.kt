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

class BackdropTest {
    @Test
    fun blurKeepsAPlainPicturePlain() {
        val plain = FloatArray(30 * 20) { 7f }
        boxBlur(plain, 30, 20, 4).forEach { assertThat(it).isWithin(1e-3f).of(7f) }
    }

    @Test
    fun blurSpreadsADotEvenly() {
        val dot = FloatArray(21 * 21).also { it[10 * 21 + 10] = 25f }
        val blurred = boxBlur(dot, 21, 21, 2)
        for (y in 0 until 21) for (x in 0 until 21) {
            val inside = x in 8..12 && y in 8..12
            assertThat(blurred[y * 21 + x]).isWithin(1e-3f).of(if (inside) 1f else 0f)
        }
    }
}
