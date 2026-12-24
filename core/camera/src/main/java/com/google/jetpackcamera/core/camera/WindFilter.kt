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
package com.google.jetpackcamera.core.camera

import android.annotation.SuppressLint
import android.media.AudioFormat
import androidx.camera.video.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * FilmMaster: the wind filter. A second-order high-pass filter at [CUTOFF_HZ] that cuts the low
 * rumble wind makes on a mic while keeping voices. Runs on the recording's 16-bit sound before it
 * is encoded; any other sound format passes through unchanged.
 */
@SuppressLint("RestrictedApi")
internal class WindFilter : AudioProcessor {
    private var channels = 1
    private var active = false
    private var output: ByteBuffer = AudioProcessor.EMPTY_BUFFER

    // Biquad coefficients and per-channel history.
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var x1 = DoubleArray(1)
    private var x2 = DoubleArray(1)
    private var y1 = DoubleArray(1)
    private var y2 = DoubleArray(1)

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        active = inputAudioFormat.encoding == AudioFormat.ENCODING_PCM_16BIT
        // Butterworth high-pass (bilinear transform).
        val k = tan(PI * CUTOFF_HZ / inputAudioFormat.sampleRate)
        val q = 1 / sqrt(2.0)
        val norm = 1 / (1 + k / q + k * k)
        b0 = norm
        b1 = -2 * norm
        b2 = norm
        a1 = 2 * (k * k - 1) * norm
        a2 = (1 - k / q + k * k) * norm
        clearHistory()
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) {
            output = AudioProcessor.EMPTY_BUFFER
            return
        }
        val out = ByteBuffer.allocateDirect(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        if (!active) {
            out.put(inputBuffer)
        } else {
            val input = inputBuffer.order(ByteOrder.nativeOrder())
            var channel = 0
            while (input.remaining() >= 2) {
                val x = input.short.toDouble()
                val y = b0 * x + b1 * x1[channel] + b2 * x2[channel] -
                    a1 * y1[channel] - a2 * y2[channel]
                x2[channel] = x1[channel]
                x1[channel] = x
                y2[channel] = y1[channel]
                y1[channel] = y
                out.putShort(y.coerceIn(Short.MIN_VALUE.toDouble(), Short.MAX_VALUE.toDouble()).toInt().toShort())
                channel = (channel + 1) % channels
            }
            if (input.hasRemaining()) out.put(input)
        }
        out.flip()
        output = out
    }

    override fun getOutput(): ByteBuffer = output.also { output = AudioProcessor.EMPTY_BUFFER }

    override fun flush() {
        output = AudioProcessor.EMPTY_BUFFER
        clearHistory()
    }

    override fun reset() = flush()

    private fun clearHistory() {
        x1 = DoubleArray(channels)
        x2 = DoubleArray(channels)
        y1 = DoubleArray(channels)
        y2 = DoubleArray(channels)
    }

    private companion object {
        /** Wind rumble sits mostly below this; voices start above it. */
        const val CUTOFF_HZ = 100.0
    }
}
