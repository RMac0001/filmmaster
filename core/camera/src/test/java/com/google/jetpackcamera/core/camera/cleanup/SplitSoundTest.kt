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
package com.google.jetpackcamera.core.camera.cleanup

import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Test

class SplitSoundTest {
    @Test
    fun fullLevelsGiveTheOriginalBack() {
        assertThat(mixSample(1234, 800f, SoundLevels(1f, 1f))).isEqualTo(1234)
    }

    @Test
    fun levelsMoveVoiceAndBackgroundApart() {
        assertThat(mixSample(1000, 800f, SoundLevels(1f, 0f))).isEqualTo(800)
        assertThat(mixSample(1000, 800f, SoundLevels(0f, 1f))).isEqualTo(200)
        assertThat(mixSample(30000, 30000f, SoundLevels(2f, 1f))).isEqualTo(Short.MAX_VALUE)
    }

    @Test
    fun resamplingKeepsTheToneAndTheLength() {
        val from = 44_100
        val sound = ShortArray(from * 2) { i ->
            // Two channels, the second upside down.
            val v = sin(2 * PI * 440 * (i / 2) / from) * 10_000
            (if (i % 2 == 0) v else -v).toInt().toShort()
        }
        val resampler = Resampler(2, from, 48_000)
        val out = sound.toList().chunked(2_048).flatMap { resampler.next(it.toShortArray()).toList() }
        assertThat(abs(out.size / 2 - 48_000)).isLessThan(3)
        for (i in 100 until 47_000) {
            val expected = sin(2 * PI * 440 * i / 48_000) * 10_000
            assertThat(abs(out[2 * i] - expected)).isLessThan(60.0)
            assertThat(abs(out[2 * i + 1] + expected)).isLessThan(60.0)
        }
    }

    @Test
    fun wavHeaderStatesItsSize() {
        val header = ByteBuffer.wrap(wavHeader(1000, 2, 48_000)).order(ByteOrder.LITTLE_ENDIAN)
        assertThat(header.capacity()).isEqualTo(44)
        assertThat(header.getInt(4)).isEqualTo(1036)
        assertThat(header.getInt(28)).isEqualTo(192_000)
        assertThat(header.getInt(40)).isEqualTo(1000)
    }
}
