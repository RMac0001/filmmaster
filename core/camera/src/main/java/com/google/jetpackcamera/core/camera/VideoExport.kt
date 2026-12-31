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

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val PROGRESS_EVERY_MILLIS = 200L

/** FilmMaster: writes [item], a video with its effects, into [output]. */
@OptIn(UnstableApi::class)
internal suspend fun exportVideo(context: Context, item: EditedMediaItem, output: File) =
    exportVideo(
        context,
        Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(),
        output
    )

/** FilmMaster: writes [composition] into [output], at [bitrate] or Media3's own choice. */
@OptIn(UnstableApi::class)
internal suspend fun exportVideo(
    context: Context,
    composition: Composition,
    output: File,
    bitrate: Int? = null,
    onProgress: (Float) -> Unit = {}
) = withContext(Dispatchers.Main) {
    val handler = Handler(Looper.getMainLooper())
    try {
        suspendCancellableCoroutine { continuation ->
            val encoders = DefaultEncoderFactory.Builder(context).apply {
                // As many bits as the original, so the copy doesn't lose detail to them.
                if (bitrate != null) {
                    setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder().setBitrate(bitrate).build()
                    )
                }
            }.build()
            val transformer = Transformer.Builder(context)
                .setEncoderFactory(encoders)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) =
                        continuation.resume(Unit)

                    override fun onError(
                        composition: Composition,
                        result: ExportResult,
                        exception: ExportException
                    ) = continuation.resumeWithException(exception)
                })
                .build()
            transformer.start(composition, output.absolutePath)
            val holder = ProgressHolder()
            handler.post(object : Runnable {
                override fun run() {
                    if (transformer.getProgress(holder) ==
                        Transformer.PROGRESS_STATE_AVAILABLE
                    ) {
                        onProgress(holder.progress / 100f)
                    }
                    handler.postDelayed(this, PROGRESS_EVERY_MILLIS)
                }
            })
            continuation.invokeOnCancellation { handler.post { transformer.cancel() } }
        }
    } finally {
        handler.removeCallbacksAndMessages(null)
    }
}

/** How long the video at [source] is, in microseconds; 0 when it doesn't say. */
internal fun videoMicros(context: Context, source: Uri): Long =
    MediaMetadataRetriever().run {
        try {
            setDataSource(context, source)
            (extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L) * 1_000L
        } finally {
            release()
        }
    }
