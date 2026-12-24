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
package com.google.jetpackcamera.core.camera.motionphoto

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.tasks.await

/**
 * FilmMaster: Top Shot. When someone's eyes are closed in the photo, looks through the motion
 * photo's frames for one where every face has open eyes (and smiles most), and saves it as an
 * extra photo next to the original. The extra photo is viewfinder sized (about 1.5 MP).
 */
internal object TopShot {
    private const val TAG = "TopShot"
    private const val ANALYSIS_SIDE = 960
    private const val CLOSED = 0.35f
    private const val OPEN = 0.7f
    private const val SMILE_WEIGHT = 0.3f

    /** Every few frames is enough: eyes stay shut for several frames in a blink. */
    private const val FRAME_STEP = 2

    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.08f)
                .build()
        )
    }

    suspend fun check(
        resolver: ContentResolver,
        photo: Uri,
        frames: List<ByteArray>,
        shutterIndex: Int,
        turn: MotionPhoto.Turn
    ) {
        val shot = resolver.openInputStream(photo)!!.use { it.readBytes() }
        val shotFaces = faces(decodeUpright(shot, ANALYSIS_SIDE) ?: return)
        if (shotFaces.isEmpty()) return
        val blinked = shotFaces.any { eyes(it) < CLOSED }
        if (!blinked) return

        var best: Int? = null
        var bestScore = Float.NEGATIVE_INFINITY
        val order = frames.indices.sortedBy { kotlin.math.abs(it - shutterIndex) }
            .filter { kotlin.math.abs(it - shutterIndex) % FRAME_STEP == 0 }
        for (i in order) {
            val bitmap = decodeFrame(frames[i], ANALYSIS_SIDE, turn) ?: continue
            val found = faces(bitmap)
            bitmap.recycle()
            if (found.size < shotFaces.size) continue
            if (found.any { eyes(it) < OPEN }) continue
            // Closer to the shutter press is better, so the moment stays the same.
            val score = found.sumOf { (eyes(it) + SMILE_WEIGHT * smile(it)).toDouble() }
                .toFloat() - 0.02f * kotlin.math.abs(i - shutterIndex)
            if (score > bestScore) {
                bestScore = score
                best = i
            }
        }
        val pick = best ?: run {
            Log.d(TAG, "Someone blinked, but no frame had everyone's eyes open")
            return
        }
        val upright = decodeFrame(frames[pick], Int.MAX_VALUE / 2, turn) ?: return
        val saved = MotionPhoto.saveExtraPhoto(resolver, upright)
        upright.recycle()
        Log.d(TAG, "Saved Top Shot from frame $pick of ${frames.size}: $saved")
    }

    private suspend fun faces(bitmap: Bitmap): List<Face> =
        detector.process(InputImage.fromBitmap(bitmap, 0)).await()

    private fun eyes(face: Face): Float {
        val left = face.leftEyeOpenProbability ?: return 1f
        val right = face.rightEyeOpenProbability ?: return 1f
        return (left + right) / 2f
    }

    private fun smile(face: Face): Float = face.smilingProbability ?: 0f

    /** Decodes a viewfinder frame and stands it upright, like the photo. */
    private fun decodeFrame(jpeg: ByteArray, maxSide: Int, turn: MotionPhoto.Turn): Bitmap? {
        val decoded = decodeUpright(jpeg, maxSide) ?: return null
        if (turn == MotionPhoto.Turn()) return decoded
        val matrix = Matrix().apply {
            if (turn.mirror) postScale(-1f, 1f)
            postRotate(turn.degrees.toFloat())
        }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            .also { decoded.recycle() }
    }

    /** Decodes a JPEG at most [maxSide] across, turned upright by its EXIF orientation. */
    private fun decodeUpright(jpeg: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val degrees = try {
            ExifInterface(jpeg.inputStream()).rotationDegrees
        } catch (e: Exception) {
            0
        }
        if (degrees == 0) return decoded
        val turned = Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height,
            Matrix().apply { postRotate(degrees.toFloat()) }, true
        )
        decoded.recycle()
        return turned
    }
}
