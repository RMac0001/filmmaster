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
package com.google.jetpackcamera.core.camera.singletake

import com.google.jetpackcamera.core.camera.writeNew
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.google.jetpackcamera.core.common.mediaFilename
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.math.abs
import kotlinx.coroutines.tasks.await

/** FilmMaster: how long a Single Take records. */
internal const val SINGLE_TAKE_MILLIS = 10_000L

/**
 * FilmMaster: Single Take. After a Single Take recording is saved, looks at a frame every quarter
 * second and saves the best few as photos: sharp, and with faces looking good (eyes open,
 * smiling) when there are faces. Picks are kept at least [MIN_GAP_US] apart, so they show
 * different moments.
 */
internal object SingleTake {
    private const val TAG = "SingleTake"
    private const val STEP_US = 250_000L
    private const val MIN_GAP_US = 1_500_000L
    private const val STILLS = 4
    private const val SCORE_SIDE = 480
    private const val JPEG_QUALITY = 95
    private const val FACE_WEIGHT = 0.6f

    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.1f)
                .build()
        )
    }

    private class Candidate(val timeUs: Long, val score: Float)

    suspend fun makeStills(context: Context, video: Uri) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, video)
            val durationUs = (retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: return) * 1_000L
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0
            val codedWide = (retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull() ?: 0) > (retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull() ?: 0)
            // The shape the video plays in, once turned by its rotation.
            val portrait = if (rotation % 180 != 0) codedWide else !codedWide

            val candidates = mutableListOf<Candidate>()
            var sharpest = 0f
            val sharpness = mutableListOf<Pair<Long, Float>>()
            val faceScores = mutableMapOf<Long, Float>()
            var t = STEP_US
            while (t < durationUs - STEP_US) {
                val small = retriever.getScaledFrameAtTime(
                    t, MediaMetadataRetriever.OPTION_CLOSEST, SCORE_SIDE, SCORE_SIDE
                )
                if (small != null) {
                    val upright = upright(small, rotation, portrait)
                    val sharp = sharpness(upright)
                    sharpest = maxOf(sharpest, sharp)
                    sharpness += t to sharp
                    faceScores[t] = faceScore(
                        detector.process(InputImage.fromBitmap(upright, 0)).await()
                    )
                    upright.recycle()
                }
                t += STEP_US
            }
            if (sharpest <= 0f) return
            for ((time, sharp) in sharpness) {
                val face = faceScores[time] ?: 0f
                candidates += Candidate(time, sharp / sharpest + FACE_WEIGHT * face)
            }

            val picks = mutableListOf<Candidate>()
            for (c in candidates.sortedByDescending { it.score }) {
                if (picks.size >= STILLS) break
                if (picks.all { abs(it.timeUs - c.timeUs) >= MIN_GAP_US }) picks += c
            }
            for (pick in picks.sortedBy { it.timeUs }) {
                val frame = retriever.getFrameAtTime(
                    pick.timeUs, MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: continue
                val still = upright(frame, rotation, portrait)
                save(context, still)
                still.recycle()
            }
            Log.d(TAG, "Saved ${picks.size} stills from ${candidates.size} frames")
        } catch (e: Exception) {
            Log.e(TAG, "Single Take stills failed; the video is kept", e)
        } finally {
            retriever.release()
        }
    }

    /**
     * Turns a frame upright. Some phones hand back frames already turned, so it is only turned
     * when its shape doesn't match the video's upright shape.
     */
    private fun upright(frame: Bitmap, rotation: Int, portrait: Boolean): Bitmap {
        if (rotation % 180 == 0) return frame
        if ((frame.height > frame.width) == portrait) return frame
        val turned = Bitmap.createBitmap(
            frame, 0, 0, frame.width, frame.height,
            Matrix().apply { postRotate(rotation.toFloat()) }, true
        )
        frame.recycle()
        return turned
    }

    /** Mean squared Laplacian of the green channel: higher is sharper. */
    private fun sharpness(bitmap: Bitmap): Float {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        var sum = 0.0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val c = (px[i] shr 8) and 0xFF
                val lap = 4 * c - ((px[i - 1] shr 8) and 0xFF) - ((px[i + 1] shr 8) and 0xFF) -
                    ((px[i - w] shr 8) and 0xFF) - ((px[i + w] shr 8) and 0xFF)
                sum += lap * lap
            }
        }
        return (sum / ((w - 2) * (h - 2))).toFloat()
    }

    /** 0..1: every face with open eyes and a smile scores 1; no faces score 0. */
    private fun faceScore(faces: List<Face>): Float {
        if (faces.isEmpty()) return 0f
        return faces.minOf { face ->
            val eyes = ((face.leftEyeOpenProbability ?: 1f) + (face.rightEyeOpenProbability ?: 1f)) / 2f
            0.7f * eyes + 0.3f * (face.smilingProbability ?: 0f)
        }
    }

    private fun save(context: Context, bitmap: Bitmap) {
        val values = ContentValues().apply {
            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                mediaFilename("singletake", ".jpg")
            )
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.writeNew(uri) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
        }
    }
}
