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

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the AI models on the phone; the log (tag AiModels) has how long they take. */
@RunWith(AndroidJUnit4::class)
class AiModelsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun upscalerKeepsThePicture() {
        val source = Bitmap.createBitmap(300, 220, Bitmap.Config.ARGB_8888)
        for (y in 0 until 220) for (x in 0 until 300) {
            source.setPixel(x, y, Color.rgb(x * 255 / 300, y * 255 / 220, if ((x / 20 + y / 20) % 2 == 0) 200 else 60))
        }
        val t0 = SystemClock.elapsedRealtime()
        Upscaler(context).use { upscaler ->
            val t1 = SystemClock.elapsedRealtime()
            val big = upscaler.upscale(source)
            val t2 = SystemClock.elapsedRealtime()
            Log.i("AiModels", "Upscaler gpu=${upscaler.onGpu}: load ${t1 - t0} ms, 9 tiles ${t2 - t1} ms")
            assertThat(upscaler.onGpu).isTrue()
            assertThat(big.width).isEqualTo(1200)
            for ((x, y) in listOf(50 to 50, 110 to 110, 250 to 190)) {
                val a = source.getPixel(x, y)
                val b = big.getPixel(x * 4 + 2, y * 4 + 2)
                assertThat(abs(Color.red(a) - Color.red(b))).isLessThan(25)
                assertThat(abs(Color.green(a) - Color.green(b))).isLessThan(25)
            }
        }
    }

    @Test
    fun voiceIsolatorDropsNoiseAndKeepsLength() {
        val random = java.util.Random(1)
        val noise = FloatArray(48_000 * 4) { (random.nextGaussian() * 0.05).toFloat() }
        val t0 = SystemClock.elapsedRealtime()
        VoiceIsolator(context).use { isolator ->
            val t1 = SystemClock.elapsedRealtime()
            val voice = isolator.push(noise) + isolator.finish()
            val t2 = SystemClock.elapsedRealtime()
            val before = noise.sumOf { (it * it).toDouble() }
            val after = voice.drop(48_000).sumOf { (it * it).toDouble() }
            Log.i("AiModels", "Voice: load ${t1 - t0} ms, 4 s of sound ${t2 - t1} ms, left ${after / before}")
            assertThat(voice.size).isEqualTo(noise.size)
            assertThat(after / before).isLessThan(0.1)
        }
    }

    /** Needs 48 kHz mono 16-bit speech pushed to /data/local/tmp/speech.raw; skipped without it. */
    @Test
    fun speechStaysLinedUp() {
        val file = java.io.File("/data/local/tmp/speech.raw")
        org.junit.Assume.assumeTrue(file.canRead())
        val shorts = java.nio.ByteBuffer.wrap(file.readBytes())
            .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val speech = FloatArray(shorts.remaining()) { shorts.get(it) / 32768f }
        val random = java.util.Random(2)
        val noisy = FloatArray(speech.size) { speech[it] + (random.nextGaussian() * 0.01).toFloat() }
        for ((threads, xnn) in listOf(1 to true, 2 to true, 4 to true, 1 to false, 4 to false)) {
            VoiceIsolator(context, threads, xnn).use {
                val t = SystemClock.elapsedRealtime()
                it.push(noisy.copyOf(96_000))
                Log.i("AiModels", "threads $threads xnnpack $xnn: 2 s took ${SystemClock.elapsedRealtime() - t} ms")
            }
        }
        val stft = VoiceStft()
        val spectrum = FloatArray(VoiceStft.BINS * 2)
        val t = SystemClock.elapsedRealtime()
        repeat(400) { stft.forward(noisy, it * 480, spectrum) }
        Log.i("AiModels", "400 transforms took ${SystemClock.elapsedRealtime() - t} ms")
        val voice = VoiceIsolator(context).use { it.push(noisy) + it.finish() }
        fun match(shift: Int): Double {
            var ab = 0.0
            var aa = 0.0
            var bb = 0.0
            for (i in 48_000 until speech.size - 5_000 step 3) {
                val a = speech[i].toDouble()
                val b = voice[i + shift].toDouble()
                ab += a * b
                aa += a * a
                bb += b * b
            }
            return ab / kotlin.math.sqrt(aa * bb)
        }
        val best = (-2400..2400 step 4).maxBy { match(it) }
        Log.i("AiModels", "Voice shift $best samples, match ${match(best)}, at zero ${match(0)}")
        assertThat(abs(best)).isLessThan(48)
    }
}
