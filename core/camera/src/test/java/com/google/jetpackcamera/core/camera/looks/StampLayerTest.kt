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

class StampLayerTest {
    /** Turns a buffer point clockwise by [degrees], then mirrors it, as CameraX does. */
    private fun toVideo(p: Pair<Int, Int>, degrees: Int, mirrored: Boolean): Pair<Int, Int> {
        var (x, y) = p
        repeat(degrees / 90) {
            val old = x
            x = -y
            y = old
        }
        return (if (mirrored) -x else x) to y
    }

    @Test
    fun toBufferUndoesTheVideosTurnAndMirror() {
        for (degrees in listOf(0, 90, 180, 270)) for (mirrored in listOf(false, true)) {
            val buffer = StampLayer.toBuffer(30, 70, degrees, mirrored)
            assertThat(toVideo(buffer, degrees, mirrored)).isEqualTo(30 to 70)
        }
    }
}
