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

class UprightTest {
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
            val buffer = Upright.toBuffer(30f, 70f, degrees, mirrored).let {
                it.x.toInt() to it.y.toInt()
            }
            assertThat(toVideo(buffer, degrees, mirrored)).isEqualTo(30 to 70)
        }
    }

    @Test
    fun faceUnitsRoundTrip() {
        val face = FaceFrame(400f, 300f, 60f, 25f, across = 0.7f, down = 1.2f, turn = 0.6f, lean = 0.4f)
        val p = face.toFace(470f, 250f)
        val back = face.fromFace(p.x, p.y)
        assertThat(back.x).isWithin(0.01f).of(470f)
        assertThat(back.y).isWithin(0.01f).of(250f)
        // The other eye is one unit along x.
        assertThat(FaceFrame(400f, 300f, 60f, 25f).fromFace(0.5f, 0f)).isEqualTo(DoodlePoint(430f, 312.5f))
    }
}
