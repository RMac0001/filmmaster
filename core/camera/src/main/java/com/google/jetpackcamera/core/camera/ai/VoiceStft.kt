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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * FilmMaster: short-time Fourier transform of 48 kHz sound the way DPDFNet was trained on it:
 * 20 ms Vorbis windows, 10 ms apart. 960 isn't a power of two, so this is a mixed-radix FFT
 * (960 = 2^6 x 3 x 5).
 */
internal class VoiceStft {
    private val window = FloatArray(WINDOW) {
        val s = sin(0.5 * PI * (it + 0.5) / HOP)
        sin(0.5 * PI * s * s).toFloat()
    }
    private val cosines = FloatArray(WINDOW) { cos(2 * PI * it / WINDOW).toFloat() }
    private val sines = FloatArray(WINDOW) { sin(2 * PI * it / WINDOW).toFloat() }
    private val inRe = FloatArray(WINDOW)
    private val inIm = FloatArray(WINDOW)
    private val outRe = FloatArray(WINDOW)
    private val outIm = FloatArray(WINDOW)

    /** The spectrum of the [WINDOW] samples of [sound] from [at], as real, imaginary pairs. */
    fun forward(sound: FloatArray, at: Int, spectrum: FloatArray) {
        for (i in 0 until WINDOW) {
            inRe[i] = sound[at + i] * window[i]
            inIm[i] = 0f
        }
        fft(WINDOW, 0, 1, 0)
        for (k in 0 until BINS) {
            spectrum[2 * k] = outRe[k] * NORM
            spectrum[2 * k + 1] = outIm[k] * NORM
        }
    }

    /** Adds the sound of [spectrum] into [sound] from [at]; overlapping windows add up to it. */
    fun inverseAdd(spectrum: FloatArray, sound: FloatArray, at: Int) {
        // The inverse is the forward transform of the conjugate, scaled.
        for (k in 0 until WINDOW) {
            val mirror = k >= BINS
            val s = if (mirror) WINDOW - k else k
            inRe[k] = spectrum[2 * s]
            inIm[k] = if (mirror) spectrum[2 * s + 1] else -spectrum[2 * s + 1]
        }
        fft(WINDOW, 0, 1, 0)
        for (i in 0 until WINDOW) {
            if (at + i in sound.indices) sound[at + i] += outRe[i] / (WINDOW * NORM) * window[i]
        }
    }

    /** Transforms [n] inputs from [from], [stride] apart, into the outputs from [to]. */
    private fun fft(n: Int, from: Int, stride: Int, to: Int) {
        if (n == 1) {
            outRe[to] = inRe[from]
            outIm[to] = inIm[from]
            return
        }
        val radix = if (n % 2 == 0) 2 else if (n % 3 == 0) 3 else 5
        val m = n / radix
        for (r in 0 until radix) fft(m, from + r * stride, stride * radix, to + r * m)
        val step = WINDOW / n
        val re = FloatArray(radix)
        val im = FloatArray(radix)
        for (k in 0 until m) {
            for (r in 0 until radix) {
                re[r] = outRe[to + r * m + k]
                im[r] = outIm[to + r * m + k]
            }
            for (q in 0 until radix) {
                var sumRe = 0f
                var sumIm = 0f
                for (r in 0 until radix) {
                    val t = r * (k + q * m) % n * step
                    sumRe += re[r] * cosines[t] + im[r] * sines[t]
                    sumIm += im[r] * cosines[t] - re[r] * sines[t]
                }
                outRe[to + q * m + k] = sumRe
                outIm[to + q * m + k] = sumIm
            }
        }
    }

    companion object {
        const val WINDOW = 960
        const val HOP = WINDOW / 2
        const val BINS = WINDOW / 2 + 1

        /** The scale the model expects: 1 / (window^2 / (2 x hop)). */
        const val NORM = 1f / WINDOW
    }
}
