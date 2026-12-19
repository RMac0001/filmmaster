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
package com.google.jetpackcamera.core.camera.fancam

import android.content.ContentValues
import android.content.Context
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.jetpackcamera.core.common.FilePathGenerator
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val TAG = "FanCam"

private object FanCamTokens {
    /** The crop is this many times the subject's height (or width), so they have room. */
    const val HEIGHT_ROOM = 1.7f
    const val WIDTH_ROOM = 2.6f

    /** The tightest crop: half the frame, which is 1080p from 4K. */
    const val MIN_CROP = 0.5f
    const val OUTPUT_SHORT_SIDE = 1080

    /** The camera follows the subject smoothly over about this long (Gaussian sigma). */
    const val SMOOTHING_SIGMA_US = 350_000.0
    const val GRID_STEP_US = 33_333L
}

/**
 * FilmMaster: makes the FanCam copy of the recording at [source]: a 1080p video that follows the
 * subject along [path], with a steady zoom chosen from the subject's size and a smoothed pan. The
 * original is kept. Returns the new video, or null if anything fails.
 */
@OptIn(UnstableApi::class)
internal suspend fun makeFanCam(
    context: Context,
    filePathGenerator: FilePathGenerator,
    source: Uri,
    path: FanCamPath
): Uri? {
    val scratch = File(context.cacheDir, "fancam.mp4")
    var target: Uri? = null
    val resolver = context.contentResolver
    return try {
        val durationUs = MediaMetadataRetriever().run {
            try {
                setDataSource(context, source)
                (extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L) *
                    1_000L
            } finally {
                release()
            }
        }
        val follow = FollowPlan(path, durationUs)
        Log.d(TAG, "Crop ${follow.crop} over ${path.points.size} points, ${durationUs / 1000} ms")

        val cropMatrix = object : MatrixTransformation {
            private val matrix = Matrix()

            // The crop's own size, like Media3's Crop, so no full 4K frame is drawn.
            override fun configure(inputWidth: Int, inputHeight: Int): Size =
                Size(
                    (inputWidth * follow.crop).roundToInt(),
                    (inputHeight * follow.crop).roundToInt()
                )
            override fun getMatrix(presentationTimeUs: Long): Matrix {
                val (cx, cy) = follow.centerAt(presentationTimeUs)
                val s = follow.crop
                // Normalized device coordinates: x right, y up, -1..1.
                matrix.setTranslate(-(2f * cx - 1f), -(1f - 2f * cy))
                matrix.postScale(1f / s, 1f / s)
                return matrix
            }
        }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(source))
            .setEffects(
                Effects(
                    emptyList(),
                    listOf(
                        cropMatrix,
                        Presentation.createForShortSide(FanCamTokens.OUTPUT_SHORT_SIDE)
                    )
                )
            )
            .build()
        scratch.delete()
        export(context, item, scratch)

        val values = ContentValues().apply {
            put(
                MediaStore.Video.Media.DISPLAY_NAME,
                filePathGenerator.generateVideoFilename(suffixText = "FanCam")
            )
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, filePathGenerator.relativeVideoOutputPath)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val newUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the FanCam video")
        target = newUri
        resolver.openOutputStream(newUri)?.use { out ->
            scratch.inputStream().use { it.copyTo(out) }
        } ?: error("Could not open $newUri")
        resolver.update(
            newUri,
            ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
            null,
            null
        )
        newUri
    } catch (e: Exception) {
        Log.e(TAG, "Failed to make the FanCam video; the original is kept", e)
        target?.let { runCatching { resolver.delete(it, null, null) } }
        null
    } finally {
        scratch.delete()
    }
}

/** Runs one Transformer export to [output]. Transformer works on a thread with a Looper. */
@OptIn(UnstableApi::class)
private suspend fun export(context: Context, item: EditedMediaItem, output: File) =
    withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            val transformer = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        continuation.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        result: ExportResult,
                        exception: ExportException
                    ) {
                        continuation.resumeWithException(exception)
                    }
                })
                .build()
            transformer.start(item, output.absolutePath)
            continuation.invokeOnCancellation { transformer.cancel() }
        }
    }

/**
 * Where the FanCam crop sits at each moment: one zoom for the whole video (so it doesn't
 * breathe), and a center that follows the subject, smoothed and kept inside the frame.
 */
private class FollowPlan(path: FanCamPath, durationUs: Long) {
    /** The crop's size as a fraction of the frame (both sides). */
    val crop: Float
    private val centers: Array<Pair<Float, Float>>

    init {
        val heights = path.points.map { it.box.height() }.sorted()
        val widths = path.points.map { it.box.width() }.sorted()
        crop = maxOf(
            heights[heights.size / 2] * FanCamTokens.HEIGHT_ROOM,
            widths[widths.size / 2] * FanCamTokens.WIDTH_ROOM,
            FanCamTokens.MIN_CROP
        ).coerceAtMost(1f)
        val half = crop / 2f
        val end = maxOf(durationUs, path.points.last().timeUs)
        val steps = (end / FanCamTokens.GRID_STEP_US).toInt() + 1
        val sigma2 = 2.0 * FanCamTokens.SMOOTHING_SIGMA_US * FanCamTokens.SMOOTHING_SIGMA_US
        centers = Array(steps) { i ->
            val t = i * FanCamTokens.GRID_STEP_US
            var sumW = 0.0
            var sumX = 0.0
            var sumY = 0.0
            for (p in path.points) {
                val d = (p.timeUs - t).toDouble()
                if (abs(d) > 3 * FanCamTokens.SMOOTHING_SIGMA_US) continue
                val w = exp(-d * d / sigma2)
                sumW += w
                sumX += w * p.box.centerX()
                sumY += w * p.box.centerY()
            }
            if (sumW > 0) {
                sumX / sumW to sumY / sumW
            } else {
                // No subject near this moment: hold the nearest place it was seen.
                val nearest = path.points.minBy { abs(it.timeUs - t) }.box
                nearest.centerX().toDouble() to nearest.centerY().toDouble()
            }.let { (x, y) ->
                x.toFloat().coerceIn(half, 1f - half) to y.toFloat().coerceIn(half, 1f - half)
            }
        }
    }

    fun centerAt(timeUs: Long): Pair<Float, Float> =
        centers[(timeUs / FanCamTokens.GRID_STEP_US).toInt().coerceIn(0, centers.size - 1)]
}
