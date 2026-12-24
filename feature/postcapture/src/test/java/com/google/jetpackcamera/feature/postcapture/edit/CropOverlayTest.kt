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
package com.google.jetpackcamera.feature.postcapture.edit

import com.google.common.truth.Truth.assertThat
import com.google.jetpackcamera.core.camera.edit.CropRect
import org.junit.Test

class CropOverlayTest {
    private val crop = CropRect(0.2f, 0.2f, 0.8f, 0.8f)

    @Test
    fun movingStopsAtTheEdgeAndKeepsTheSize() {
        val moved = dragCrop(crop, CropGrip(), 0.5f, -0.5f, null)
        assertThat(moved.right).isWithin(1e-5f).of(1f)
        assertThat(moved.top).isWithin(1e-5f).of(0f)
        assertThat(moved.width).isWithin(1e-5f).of(0.6f)
        assertThat(moved.height).isWithin(1e-5f).of(0.6f)
    }

    @Test
    fun sidesCannotCross() {
        val small = dragCrop(crop, CropGrip(left = true), 2f, 0f, null)
        assertThat(small.width).isWithin(1e-5f).of(0.05f)
    }

    @Test
    fun shapeIsKeptAndStaysInside() {
        for (grip in listOf(
            CropGrip(left = true, top = true),
            CropGrip(right = true, bottom = true),
            CropGrip(bottom = true),
            CropGrip(left = true)
        )) {
            for (step in listOf(-0.7f, -0.1f, 0.1f, 0.7f)) {
                val r = dragCrop(crop, grip, step, step, 1.5f)
                assertThat(r.width / r.height).isWithin(1e-3f).of(1.5f)
                assertThat(minOf(r.left, r.top)).isAtLeast(-1e-5f)
                assertThat(maxOf(r.right, r.bottom)).isAtMost(1.00001f)
            }
        }
    }

    @Test
    fun centeredShapes() {
        val square = centeredCrop(1f, 4000, 3000)
        assertThat(square.width * 4000).isWithin(0.5f).of(3000f)
        assertThat(square.height).isEqualTo(1f)
    }
}
