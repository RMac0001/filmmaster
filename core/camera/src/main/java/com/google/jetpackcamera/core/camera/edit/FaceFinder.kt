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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import kotlin.math.max

/** A picture the models can look at pieces of. */
internal interface FaceView {
    val width: Int
    val height: Int

    /** What is under [box] as [columns] x [rows] RGB pixels, 0 to 1; black past the edges. */
    fun look(box: EyeBox, columns: Int, rows: Int): FloatArray
}

/** One model on the CPU, which is quicker than the GPU for these small ones. */
internal class SmallModel(context: Context, name: String) : AutoCloseable {
    private val model = CompiledModel.create(
        context.assets,
        "models/$name",
        CompiledModel.Options(Accelerator.CPU).apply {
            cpuOptions = CompiledModel.CpuOptions(THREADS, null, null)
        }
    )
    private val inputs = model.createInputBuffers()
    private val outputs = model.createOutputBuffers()

    fun run(vararg values: FloatArray): List<FloatArray> {
        values.forEachIndexed { i, value -> inputs[i].writeFloat(value) }
        model.run(inputs, outputs)
        return outputs.map { it.readFloat() }
    }

    override fun close() {
        inputs.forEach { it.close() }
        outputs.forEach { it.close() }
        model.close()
    }

    private companion object {
        const val THREADS = 3
    }
}

/**
 * FilmMaster: finds a face and its 478 points with MediaPipe's models (Apache-2.0), run directly
 * because MediaPipe's own library clashes with the LiteRT that FilmMaster uses. Follows one face
 * from frame to frame; [forget] it when the next frame has nothing to do with the last.
 */
internal class FaceFinder(context: Context) : AutoCloseable {
    private val detector = SmallModel(context, "face_detector.tflite")
    private val landmarks = SmallModel(context, "face_landmarks_detector.tflite")
    private val iris = SmallModel(context, "iris_landmark.tflite")
    private var square: FaceSquare? = null

    fun find(view: FaceView): FaceMesh? {
        square?.let { last -> mesh(view, last)?.let { return it } }
        square = null
        return detect(view)?.let { mesh(view, it) }
    }

    fun forget() {
        square = null
    }

    private fun detect(view: FaceView): FaceSquare? {
        val whole = FaceSquare(
            view.width / 2f, view.height / 2f, max(view.width, view.height).toFloat(), 0f
        )
        val pixels = view.look(whole.box, DETECTOR_SIZE, DETECTOR_SIZE)
        for (i in pixels.indices) pixels[i] = pixels[i] * 2 - 1
        val answers = detector.run(pixels)
        return bestFace(
            boxes = answers.maxBy { it.size },
            scores = answers.minBy { it.size },
            view = whole
        )
    }

    private fun mesh(view: FaceView, at: FaceSquare): FaceMesh? {
        val box = at.box
        val answers = landmarks.run(view.look(box, MESH_SIZE, MESH_SIZE))
        // The points, whether it is a face, and which hand (unused).
        val score = sigmoid(answers[1][0])
        if (score < MIN_FACE) return null
        val points = answers[0]
        for (i in 0 until FACE_POINTS) {
            val u = points[3 * i] / MESH_SIZE
            val v = points[3 * i + 1] / MESH_SIZE
            points[3 * i] = box.toPictureX(u, v)
            points[3 * i + 1] = box.toPictureY(u, v)
            points[3 * i + 2] *= at.side / MESH_SIZE
        }
        val found = FaceMesh(points, score)
        val next = found.square()
        if (next.side < MIN_SIDE || next.centerX !in 0f..view.width.toFloat() ||
            next.centerY !in 0f..view.height.toFloat()
        ) {
            return null
        }
        square = next
        for (side in 0..1) findIris(view, found, side)
        return found
    }

    /** The mesh's own iris hardly follows an eye that looks up or down; this model's does. */
    private fun findIris(view: FaceView, face: FaceMesh, side: Int) {
        val box = face.irisSquare(side).box
        val patch = view.look(box, IRIS_SIZE, IRIS_SIZE)
        // It knows the picture-right eye; the other is shown to it mirrored.
        val mirrored = side == 0
        val points = iris.run(if (mirrored) flipped(patch, IRIS_SIZE) else patch).minBy { it.size }
        val u = (points[0] / IRIS_SIZE).let { if (mirrored) 1 - it else it }
        val v = points[1] / IRIS_SIZE
        face.moveIris(side, box.toPictureX(u, v), box.toPictureY(u, v))
    }

    override fun close() {
        detector.close()
        landmarks.close()
        iris.close()
    }

    private companion object {
        const val MESH_SIZE = 256
        const val IRIS_SIZE = 64
        const val MIN_SIDE = 8f
    }
}

/** An RGB [picture] this many [columns] wide, mirrored left to right. */
internal fun flipped(picture: FloatArray, columns: Int) = FloatArray(picture.size) {
    val pixel = it / 3
    val column = pixel % columns
    picture[3 * (pixel + columns - 1 - 2 * column) + it % 3]
}

/** A still picture. */
internal class BitmapFaceView(private val picture: Bitmap) : FaceView {
    init {
        // Smooth when shrunk a lot.
        picture.setHasMipMap(true)
    }

    override val width get() = picture.width
    override val height get() = picture.height

    override fun look(box: EyeBox, columns: Int, rows: Int): FloatArray {
        val toBox = Matrix().apply {
            setValues(
                floatArrayOf(
                    box.acrossX / columns, box.downX / rows, box.x,
                    box.acrossY / columns, box.downY / rows, box.y,
                    0f, 0f, 1f
                )
            )
            check(invert(this)) { "An empty square" }
        }
        val piece = Bitmap.createBitmap(columns, rows, Bitmap.Config.ARGB_8888)
        Canvas(piece).apply {
            drawColor(Color.BLACK)
            drawBitmap(picture, toBox, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val pixels = IntArray(columns * rows)
        piece.getPixels(pixels, 0, columns, 0, 0, columns, rows)
        piece.recycle()
        return FloatArray(pixels.size * 3) { (pixels[it / 3] shr (16 - 8 * (it % 3)) and 255) / 255f }
    }
}
