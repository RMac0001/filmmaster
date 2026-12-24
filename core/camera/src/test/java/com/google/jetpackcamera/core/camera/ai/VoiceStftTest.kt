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
package com.google.jetpackcamera.core.camera.ai

import com.google.common.truth.Truth.assertThat
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Test

class VoiceStftTest {
    private val stft = VoiceStft()

    @Test
    fun thereAndBackIsTheSameSound() {
        val random = Random(1)
        val sound = FloatArray(VoiceStft.HOP * 10) { random.nextFloat() - 0.5f }
        val back = FloatArray(sound.size)
        val spectrum = FloatArray(VoiceStft.BINS * 2)
        for (at in 0..sound.size - VoiceStft.WINDOW step VoiceStft.HOP) {
            stft.forward(sound, at, spectrum)
            stft.inverseAdd(spectrum, back, at)
        }
        // The first and last half windows overlap nothing.
        for (i in VoiceStft.HOP until sound.size - VoiceStft.HOP) {
            assertThat(back[i]).isWithin(1e-4f).of(sound[i])
        }
    }

    @Test
    fun aToneLandsInItsBin() {
        val spectrum = FloatArray(VoiceStft.BINS * 2)
        // 1,000 Hz is bin 20: bins are 50 Hz apart.
        val sound = FloatArray(VoiceStft.WINDOW) { sin(2 * PI * 1000 * it / 48_000).toFloat() }
        stft.forward(sound, 0, spectrum)
        val loudest = (0 until VoiceStft.BINS).maxBy { hypot(spectrum[2 * it], spectrum[2 * it + 1]) }
        assertThat(loudest).isEqualTo(20)
    }
}
