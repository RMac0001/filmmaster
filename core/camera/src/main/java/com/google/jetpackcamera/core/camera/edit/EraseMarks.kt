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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlin.math.hypot

/**
 * FilmMaster: what is marked for the eraser, in the photo's own layout at a smaller size. Main thread
 * only.
 */
class EraseMarks(val width: Int, val height: Int) {
    /** Opaque where marked. */
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    var isEmpty = true
        private set
    private val canvas = Canvas(bitmap)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** A brush [radius] wide each way, from one point to the next. */
    fun brush(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * 2
        canvas.drawLine(x0, y0, x1, y1, paint)
        isEmpty = false
    }

    /** Fills the inside if the brush went around something: [points] are x, y, x, y… */
    fun closeCircle(points: List<Float>, radius: Float) {
        if (!isCircle(points, radius)) return
        val path = Path().apply {
            moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
            close()
        }
        paint.style = Paint.Style.FILL
        canvas.drawPath(path, paint)
    }

    fun add(subject: PhotoSubject) {
        canvas.drawBitmap(subject.shape, subject.left.toFloat(), subject.top.toFloat(), null)
        isEmpty = false
    }

    fun clear() {
        bitmap.eraseColor(Color.TRANSPARENT)
        isEmpty = true
    }

    internal companion object {
        /** Whether a stroke ends near its start after going around something. */
        fun isCircle(points: List<Float>, radius: Float): Boolean {
            if (points.size < 12) return false
            var length = 0f
            var twiceArea = 0f
            for (i in points.indices step 2) {
                val j = (i + 2) % points.size
                if (j != 0) length += hypot(points[j] - points[i], points[j + 1] - points[i + 1])
                twiceArea += points[i] * points[j + 1] - points[j] * points[i + 1]
            }
            val gap = hypot(points[points.size - 2] - points[0], points.last() - points[1])
            // A scribble comes back to its start too, but has little inside for its length.
            val roundness = 2 * Math.PI * kotlin.math.abs(twiceArea) / (length * length)
            return gap < length * 0.2f && length > radius * 8 && roundness > 0.3
        }
    }
}

/**
 * A person, animal or thing found in the photo, in the layout of [EraseMarks]; [shape] is as opaque
 * as ML Kit is sure.
 */
class PhotoSubject internal constructor(val left: Int, val top: Int, internal val shape: Bitmap) {
    fun covers(x: Float, y: Float): Boolean {
        val sx = x.toInt() - left
        val sy = y.toInt() - top
        return sx in 0 until shape.width && sy in 0 until shape.height &&
            shape.getPixel(sx, sy) ushr 24 > SURE
    }

    private companion object {
        const val SURE = 100
    }
}

/** What ML Kit finds in [photo], largest last. Blocking. Empty if it finds nothing or can't run. */
internal fun findSubjects(photo: Bitmap): List<PhotoSubject> {
    val segmenter = SubjectSegmentation.getClient(
        SubjectSegmenterOptions.Builder().enableMultipleSubjects(
            SubjectSegmenterOptions.SubjectResultOptions.Builder().enableConfidenceMask().build()
        ).build()
    )
    return try {
        Tasks.await(segmenter.process(InputImage.fromBitmap(photo, 0))).subjects.mapNotNull { found ->
            val confidence = found.confidenceMask ?: return@mapNotNull null
            confidence.rewind()
            val pixels = IntArray(found.width * found.height) {
                val sure = (confidence.get().coerceIn(0f, 1f) * 255).toInt()
                Color.argb(sure, 255, 0, 0)
            }
            val shape = Bitmap.createBitmap(
                pixels, found.width, found.height, Bitmap.Config.ARGB_8888
            )
            PhotoSubject(found.startX, found.startY, shape)
        }.sortedBy { it.shape.width * it.shape.height }
    } catch (e: Exception) {
        Log.w("PhotoEditor", "No subjects", e)
        emptyList()
    } finally {
        segmenter.close()
    }
}
