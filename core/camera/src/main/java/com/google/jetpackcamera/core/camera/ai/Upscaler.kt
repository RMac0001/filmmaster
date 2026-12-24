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
import android.graphics.Bitmap
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel

private const val TAG = "Upscaler"

/**
 * FilmMaster: makes a picture four times as wide and tall with Real-ESRGAN (general x4v3,
 * BSD-3-Clause), on the phone's GPU, or its CPU if the GPU refuses. Use and [close] it on one
 * thread.
 */
internal class Upscaler(context: Context) : AutoCloseable {
    val onGpu: Boolean
    private val model: CompiledModel

    init {
        val gpu = runCatching {
            CompiledModel.create(context.assets, MODEL, CompiledModel.Options(Accelerator.GPU))
        }.onFailure { Log.w(TAG, "No GPU; using the CPU", it) }.getOrNull()
        onGpu = gpu != null
        model = gpu ?: CompiledModel.create(context.assets, MODEL, CompiledModel.Options(Accelerator.CPU))
    }

    private val inputs = model.createInputBuffers()
    private val outputs = model.createOutputBuffers()

    fun upscale(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val result = Bitmap.createBitmap(w * SCALE, h * SCALE, Bitmap.Config.ARGB_8888)
        val tile = FloatArray(TILE * TILE * 3)
        val core = IntArray(STEP * SCALE * STEP * SCALE)
        for (top in 0 until h step STEP) for (left in 0 until w step STEP) {
            // Each tile sees a margin around the part it's kept for, so the joins don't show.
            var i = 0
            for (y in top - MARGIN until top - MARGIN + TILE) {
                val row = y.coerceIn(0, h - 1) * w
                for (x in left - MARGIN until left - MARGIN + TILE) {
                    val p = pixels[row + x.coerceIn(0, w - 1)]
                    tile[i++] = (p shr 16 and 255) / 255f
                    tile[i++] = (p shr 8 and 255) / 255f
                    tile[i++] = (p and 255) / 255f
                }
            }
            inputs[0].writeFloat(tile)
            model.run(inputs, outputs)
            val out = outputs[0].readFloat()
            val cw = minOf(STEP, w - left) * SCALE
            val ch = minOf(STEP, h - top) * SCALE
            for (y in 0 until ch) {
                var o = ((y + MARGIN * SCALE) * TILE * SCALE + MARGIN * SCALE) * 3
                for (x in 0 until cw) {
                    core[y * cw + x] = (255 shl 24) or (byte(out[o]) shl 16) or
                        (byte(out[o + 1]) shl 8) or byte(out[o + 2])
                    o += 3
                }
            }
            result.setPixels(core, 0, cw, left * SCALE, top * SCALE, cw, ch)
        }
        return result
    }

    private fun byte(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)

    override fun close() {
        inputs.forEach { it.close() }
        outputs.forEach { it.close() }
        model.close()
    }

    companion object {
        const val SCALE = 4
        private const val MODEL = "models/real_esrgan_general_x4v3.tflite"
        private const val TILE = 128
        private const val MARGIN = 12
        private const val STEP = TILE - 2 * MARGIN
    }
}
