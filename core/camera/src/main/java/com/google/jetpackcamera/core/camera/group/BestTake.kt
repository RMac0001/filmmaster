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
package com.google.jetpackcamera.core.camera.group

import com.google.jetpackcamera.core.camera.looks.PhotoLook
import com.google.jetpackcamera.core.camera.looks.ActiveFilter
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.math.hypot
import kotlinx.coroutines.tasks.await

/** A photo taken in memory: its JPEG bytes and how far it must turn to be upright. */
internal class FrameJpeg(val jpeg: ByteArray, val degrees: Int)

/**
 * FilmMaster: Best Take. The photo plus a few quick frames taken right after it are searched for
 * each person's best face (eyes open, then smiling). Where a face in the photo is worse than its
 * best version, that face is laid in from the better frame with a soft oval edge, lined up on
 * the face's center. The result is saved as an extra photo; the original is kept.
 */
internal object BestTake {
    private const val TAG = "BestTake"
    private const val ANALYSIS_SIDE = 1280
    private const val GROW = 1.45f
    private const val MIN_GAIN = 0.2f

    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.05f)
                .build()
        )
    }

    /** A face found in one frame, in that frame's full-size coordinates. */
    private class Found(val box: RectF, val score: Float)

    suspend fun merge(resolver: ContentResolver, photo: Uri, extras: List<FrameJpeg>, filter: ActiveFilter? = null) {
        val baseJpeg = readPhoto(resolver, photo) ?: return
        val frames = listOf(FrameJpeg(baseJpeg, exifDegrees(baseJpeg))) + extras
        val faces = frames.map { findFaces(it) }
        val baseFaces = faces[0]
        if (baseFaces.isEmpty()) {
            Log.d(TAG, "No faces; nothing to do")
            return
        }
        // For each face in the photo: the frame and face that look best.
        val swaps = mutableListOf<Pair<Int, Pair<Found, Found>>>()
        for (face in baseFaces) {
            var bestFrame = 0
            var best = face
            for (i in 1 until frames.size) {
                val match = faces[i].minByOrNull { distance(it.box, face.box) } ?: continue
                if (distance(match.box, face.box) > face.box.width() * 0.6f) continue
                if (match.score > best.score) {
                    best = match
                    bestFrame = i
                }
            }
            if (bestFrame != 0 && best.score - face.score >= MIN_GAIN) {
                swaps += bestFrame to (face to best)
            }
        }
        if (swaps.isEmpty()) {
            Log.d(TAG, "Every face is already at its best")
            return
        }
        val base = decodeUpright(baseJpeg, frames[0].degrees) ?: return
        val canvas = Canvas(base)
        for ((frameIndex, faces) in swaps.groupBy({ it.first }, { it.second })) {
            val source = decodeUpright(frames[frameIndex].jpeg, frames[frameIndex].degrees)
                // The photo already has its filter; the borrowed faces need the same one.
                ?.let { if (filter != null) PhotoLook.render(it, filter) else it } ?: continue
            val sx = base.width.toFloat() / source.width
            val sy = base.height.toFloat() / source.height
            for ((target, better) in faces) paste(canvas, source, sx, sy, target, better)
            source.recycle()
        }
        val saved = saveGroupPhoto(resolver, base, "besttake")
        base.recycle()
        Log.d(TAG, "Saved Best Take with ${swaps.size} faces swapped: $saved")
    }

    /** Lays [better]'s face from [source] over [target]'s place, with a soft oval edge. */
    private fun paste(canvas: Canvas, source: Bitmap, sx: Float, sy: Float, target: Found, better: Found) {
        val cx = target.box.centerX()
        val cy = target.box.centerY()
        val rx = target.box.width() * GROW / 2f
        val ry = target.box.height() * GROW / 2f
        val oval = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
        // Where the better face's center lands in the photo's coordinates.
        val dx = better.box.centerX() * sx - cx
        val dy = better.box.centerY() * sy - cy
        val layer = canvas.saveLayer(oval, null)
        canvas.save()
        canvas.translate(-dx, -dy)
        canvas.scale(sx, sy)
        canvas.drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = RadialGradient(
                cx, cy, maxOf(rx, ry),
                intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
                floatArrayOf(0f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            ).apply {
                setLocalMatrix(android.graphics.Matrix().apply {
                    setScale(rx / maxOf(rx, ry), ry / maxOf(rx, ry), cx, cy)
                })
            }
        }
        canvas.drawOval(oval, mask)
        canvas.restoreToCount(layer)
    }

    private suspend fun findFaces(frame: FrameJpeg): List<Found> {
        val small = decodeUpright(frame.jpeg, frame.degrees, ANALYSIS_SIDE) ?: return emptyList()
        val full = fullSize(frame)
        val scale = full.first.toFloat() / small.width
        val found = detector.process(InputImage.fromBitmap(small, 0)).await()
        small.recycle()
        return found.map { face ->
            val b = face.boundingBox
            Found(RectF(b.left * scale, b.top * scale, b.right * scale, b.bottom * scale), score(face))
        }
    }

    /** The frame's upright full size. */
    private fun fullSize(frame: FrameJpeg): Pair<Int, Int> {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size, bounds)
        return if (frame.degrees % 180 == 0) {
            bounds.outWidth to bounds.outHeight
        } else {
            bounds.outHeight to bounds.outWidth
        }
    }

    private fun score(face: Face): Float {
        val eyes = ((face.leftEyeOpenProbability ?: 1f) + (face.rightEyeOpenProbability ?: 1f)) / 2f
        return eyes + 0.5f * (face.smilingProbability ?: 0f)
    }

    private fun distance(a: RectF, b: RectF): Float =
        hypot(a.centerX() - b.centerX(), a.centerY() - b.centerY())
}
