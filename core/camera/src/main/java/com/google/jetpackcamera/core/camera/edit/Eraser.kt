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
package com.google.jetpackcamera.core.camera.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.jetpackcamera.core.camera.ai.Upscaler
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

private const val TAG = "Eraser"

/** A changed piece of a photo and where it goes. */
internal class Patch(val left: Int, val top: Int, val pixels: Bitmap)

/**
 * FilmMaster: fills in marked parts of a photo with big-LaMa (Apache-2.0) on the phone's GPU, or its
 * CPU if the GPU refuses. Use and [close] it on one thread.
 */
internal class Eraser(private val context: Context) : AutoCloseable {
    private val model: CompiledModel = runCatching {
        CompiledModel.create(
            context.assets,
            MODEL,
            CompiledModel.Options(Accelerator.GPU).apply {
                // Without this, LiteRT 2.5.0 takes over 20 s to load the model instead of 2 to 3.
                gpuOptions = CompiledModel.GpuOptions(constantTensorSharing = true)
            }
        )
    }.getOrElse {
        Log.w(TAG, "No GPU; using the CPU", it)
        CompiledModel.create(context.assets, MODEL, CompiledModel.Options(Accelerator.CPU))
    }
    private val inputs = model.createInputBuffers()
    private val outputs = model.createOutputBuffers()

    /**
     * What to lay over [photo] so that what [mask] marks (opaque where marked, any size, same
     * shape) is gone.
     */
    fun erase(photo: Bitmap, mask: Bitmap): List<Patch> {
        val marks = IntArray(mask.width * mask.height)
        mask.getPixels(marks, 0, mask.width, 0, 0, mask.width, mask.height)
        val scale = photo.width.toFloat() / mask.width
        val boxes = markedBoxes(
            BooleanArray(marks.size) { marks[it] ushr 24 > MARKED },
            mask.width,
            mask.height,
            max(mask.width, mask.height) / GAP_SHARE
        )
        // Later spots see the earlier ones already gone.
        val canvasPhoto = photo.copy(Bitmap.Config.ARGB_8888, true)
        return try {
            boxes.map { box ->
                fill(canvasPhoto, mask, scale, box).also {
                    Canvas(canvasPhoto)
                        .drawBitmap(it.pixels, it.left.toFloat(), it.top.toFloat(), null)
                }
            }
        } finally {
            canvasPhoto.recycle()
        }
    }

    private fun fill(photo: Bitmap, mask: Bitmap, scale: Float, box: Box): Patch {
        // A square around the spot, with as much again of its surroundings to go by. Where it
        // doesn't fit in the photo, the photo and the marks are mirrored past the edge.
        val side = max(max(box.width, box.height) * scale * AROUND, SIZE.toFloat())
        val left = inside((box.left + box.width / 2f) * scale - side / 2, side, photo.width)
        val top = inside((box.top + box.height / 2f) * scale - side / 2, side, photo.height)
        val toSmall = Matrix().apply {
            setTranslate(-left, -top)
            postScale(SIZE / side, SIZE / side)
        }
        val small = square(photo, toSmall)
        val marks = square(mask, Matrix(toSmall).apply { preScale(scale, scale) })
        val pixels = IntArray(SIZE * SIZE)
        marks.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        val marked = FloatArray(pixels.size) { if (pixels[it] ushr 24 > MARKED) 1f else 0f }
        val hole = grownMask(marked, SIZE, GROW)
        small.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        val planes = FloatArray(3 * pixels.size)
        for (i in pixels.indices) {
            for (c in 0..2) {
                planes[c * pixels.size + i] = (pixels[i] shr (16 - 8 * c) and 255) / 255f
            }
        }
        inputs[0].writeFloat(planes)
        inputs[1].writeFloat(hole)
        model.run(inputs, outputs)
        val out = outputs[0].readFloat()
        for (i in pixels.indices) {
            fun byte(c: Int) = (out[c * pixels.size + i] + 0.5f).toInt().coerceIn(0, 255)
            pixels[i] = (255 shl 24) or (byte(0) shl 16) or (byte(1) shl 8) or byte(2)
        }
        small.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        val filled = if (side > SIZE * SHARPEN_FROM) {
            // A fill this much smaller than its place would look soft.
            Upscaler(context).use { it.upscale(small) }.also { small.recycle() }
        } else {
            small
        }

        // Solid over the marks, fading out within what was filled.
        val alpha = softMask(grownMask(marked, SIZE, GROW - FADE), SIZE, FADE)
        for (i in pixels.indices) pixels[i] = (alpha[i] * 255f).toInt().coerceIn(0, 255) shl 24
        marks.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)

        val reach = GROW * side / SIZE + 1
        val area = Rect(
            floor(box.left * scale - reach).toInt().coerceAtLeast(0),
            floor(box.top * scale - reach).toInt().coerceAtLeast(0),
            ceil(box.right * scale + reach).toInt().coerceAtMost(photo.width),
            ceil(box.bottom * scale + reach).toInt().coerceAtMost(photo.height)
        )
        val place = RectF(left - area.left, top - area.top, left - area.left + side, top - area.top + side)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val layer = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888)
        Canvas(layer).apply {
            drawBitmap(filled, null, place, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            drawBitmap(marks, null, place, paint)
        }
        filled.recycle()
        marks.recycle()
        val patch = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888)
        Canvas(patch).apply {
            drawBitmap(photo, -area.left.toFloat(), -area.top.toFloat(), null)
            drawBitmap(layer, 0f, 0f, null)
        }
        layer.recycle()
        return Patch(area.left, area.top, patch)
    }

    /** Moves a square that starts at [start] into a photo [length] long, if it fits. */
    private fun inside(start: Float, side: Float, length: Int): Float =
        if (side >= length) start else start.coerceIn(0f, length - side)

    /** What [matrix] puts in the model's square, without skipping pixels when it shrinks a lot. */
    private fun square(source: Bitmap, matrix: Matrix): Bitmap {
        val values = FloatArray(9).also(matrix::getValues)
        var from = source
        var shrunk = 1f
        while (values[Matrix.MSCALE_X] * shrunk < 0.5f && from.width > 1 && from.height > 1) {
            val half = Bitmap.createScaledBitmap(from, from.width / 2, from.height / 2, true)
            if (from !== source) from.recycle()
            from = half
            shrunk *= 2
        }
        val local = Matrix(matrix).apply {
            preScale(source.width.toFloat() / from.width, source.height.toFloat() / from.height)
        }
        val result = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(from, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
                .apply { setLocalMatrix(local) }
        }
        Canvas(result).drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), paint)
        if (from !== source) from.recycle()
        return result
    }

    override fun close() {
        inputs.forEach { it.close() }
        outputs.forEach { it.close() }
        model.close()
    }

    private companion object {
        const val MODEL = "models/big_lama_512.tflite"
        const val SIZE = 512
        const val MARKED = 30
        const val AROUND = 2.2f
        const val GAP_SHARE = 24

        // With less than 7 the model draws the thing's edge back in.
        const val GROW = 7
        const val FADE = 3
        const val SHARPEN_FROM = 1.4f
    }
}
