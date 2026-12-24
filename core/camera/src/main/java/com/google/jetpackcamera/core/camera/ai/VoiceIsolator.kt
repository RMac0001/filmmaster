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

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import org.tensorflow.lite.Interpreter

/**
 * FilmMaster: picks the voice out of 48 kHz mono sound with DPDFNet-2 (Ceva, Apache 2.0), on the
 * CPU. Feed it the whole recording in order, in pieces of any size: [push] hands back voice
 * samples as they are ready, lined up with the input, and [finish] the rest.
 */
internal class VoiceIsolator(
    context: Context,
    threads: Int = 1,
    // The model is many tiny steps; XNNPACK makes it slower.
    xnnpack: Boolean = false
) : AutoCloseable {
    // The model remembers what it has heard, so each recording needs a fresh one.
    private val interpreter = Interpreter(
        context.assets.openFd(MODEL).use { file ->
            file.createInputStream().channel.use {
                it.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength)
            }
        },
        Interpreter.Options().setNumThreads(threads).setUseXNNPACK(xnnpack)
    )
    private val stft = VoiceStft()
    private val spectrum = FloatArray(VoiceStft.BINS * 2)
    private val input = direct()
    private val output = direct()

    /** Sound not yet transformed: the last window's second half, then what's new. */
    private var pending = FloatArray(VoiceStft.HOP)

    /** The voice of windows still overlapping the next one. */
    private val tail = FloatArray(VoiceStft.WINDOW)
    private var skip = DELAY + VoiceStft.HOP
    private var heard = 0L
    private var given = 0L

    fun push(sound: FloatArray): FloatArray {
        heard += sound.size
        return process(sound)
    }

    /** The voice for the end of the recording. */
    fun finish(): FloatArray {
        val left = (heard - given).toInt()
        val rest = process(FloatArray(DELAY + 2 * VoiceStft.WINDOW))
        given = heard
        return rest.copyOf(left)
    }

    private fun process(sound: FloatArray): FloatArray {
        val all = pending + sound
        val windows = ((all.size - VoiceStft.WINDOW) / VoiceStft.HOP + 1).coerceAtLeast(0)
        val voice = FloatArray(windows * VoiceStft.HOP)
        for (i in 0 until windows) {
            stft.forward(all, i * VoiceStft.HOP, spectrum)
            input.rewind()
            input.asFloatBuffer().put(spectrum)
            output.rewind()
            interpreter.run(input, output)
            output.rewind()
            output.asFloatBuffer().get(spectrum)
            stft.inverseAdd(spectrum, tail, 0)
            tail.copyInto(voice, i * VoiceStft.HOP, 0, VoiceStft.HOP)
            tail.copyInto(tail, 0, VoiceStft.HOP, VoiceStft.WINDOW)
            tail.fill(0f, VoiceStft.HOP)
        }
        pending = all.copyOfRange(windows * VoiceStft.HOP, all.size)
        // The model answers late; drop its first output so the voice lines up with the input.
        val dropped = minOf(skip, voice.size)
        skip -= dropped
        given += voice.size - dropped
        return voice.copyOfRange(dropped, voice.size)
    }

    private fun direct() = ByteBuffer.allocateDirect(VoiceStft.BINS * 2 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())

    override fun close() = interpreter.close()

    companion object {
        const val SAMPLE_RATE = 48_000
        private const val MODEL = "models/dpdfnet2_48khz_hr.tflite"

        /** How far behind the model's output runs, in samples (two windows). */
        private const val DELAY = 2 * VoiceStft.WINDOW
    }
}
