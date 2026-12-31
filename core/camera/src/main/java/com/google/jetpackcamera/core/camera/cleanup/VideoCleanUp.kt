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
package com.google.jetpackcamera.core.camera.cleanup

import android.util.Log
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.transformer.DefaultEncoderFactory
import android.media.MediaMetadataRetriever
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.jetpackcamera.core.common.mediaFilename
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val TAG = "CleanUp"

/** What Clean Up does to a video. */
data class CleanUpChoices(
    val reduceNoise: Boolean = true,
    val brightenShadows: Boolean = false,
    val levels: SoundLevels = SoundLevels()
) {
    val changesPicture get() = reduceNoise || brightenShadows
    val changesSound get() = levels != SoundLevels()
}

/** FilmMaster: saves cleaned-up copies of videos (the viewer's Clean Up). */
@OptIn(UnstableApi::class)
object VideoCleanUp {
    /**
     * Saves a copy of [source] with [choices] and returns it; the original isn't touched.
     * [sound] is needed when the levels change. [onProgress] gets 0 to 1. Throws if it fails.
     */
    suspend fun save(
        context: Context,
        source: Uri,
        choices: CleanUpChoices,
        sound: SplitSound?,
        onProgress: (Float) -> Unit
    ): Uri {
        val scratch = File.createTempFile("cleanup", ".mp4", context.cacheDir)
        val wav = File.createTempFile("cleanup", ".wav", context.cacheDir)
        try {
            val mixed = sound != null && choices.changesSound
            if (mixed) withContext(Dispatchers.IO) { sound!!.writeWav(wav, choices.levels) }
            val video = EditedMediaItem.Builder(MediaItem.fromUri(source))
                .setRemoveAudio(mixed)
                .apply {
                    if (choices.changesPicture) {
                        setEffects(
                            Effects(
                                emptyList(),
                                listOf(CleanUpEffect(choices.reduceNoise, choices.brightenShadows))
                            )
                        )
                    }
                }
                .build()
            val pictures = EditedMediaItemSequence.Builder(video).build()
            val composition = if (mixed) {
                Composition.Builder(
                    pictures,
                    EditedMediaItemSequence.Builder(
                        EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build()
                    ).build()
                )
            } else {
                Composition.Builder(pictures)
            }
                // Sound only: the picture is copied as it is.
                .setTransmuxVideo(!choices.changesPicture)
                .apply {
                    if (choices.changesPicture) {
                        setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                    }
                }
                .build()
            export(context, composition, scratch, bitrateOf(context, source), onProgress)
            return withContext(Dispatchers.IO) { publish(context, scratch, "CleanUp") }
        } finally {
            scratch.delete()
            wav.delete()
        }
    }

    /** Runs [composition] into [output]; the video editor uses it too. */
    internal suspend fun export(
        context: Context,
        composition: Composition,
        output: File,
        bitrate: Int?,
        onProgress: (Float) -> Unit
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

    internal fun bitrateOf(context: Context, source: Uri): Int? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(context, source)
            // The file's own size and length; the stated bitrate is often missing.
            val millis = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val bytes = context.contentResolver.openAssetFileDescriptor(source, "r")
                ?.use { it.length } ?: 0L
            if (millis > 0 && bytes > 0) {
                (bytes * 8_000 / millis).coerceAtMost(MAX_BITRATE).toInt()
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the bitrate", e)
            null
        } finally {
            reader.release()
        }
    }

    /** Moves [file] to the camera folder; [kind] goes in its name. */
    internal fun publish(context: Context, file: File, kind: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(
                MediaStore.Video.Media.DISPLAY_NAME,
                mediaFilename(kind, ".mp4")
            )
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the video")
        try {
            resolver.openOutputStream(uri)!!.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                null,
                null
            )
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private const val PROGRESS_EVERY_MILLIS = 200L
    private const val MAX_BITRATE = 100_000_000L
}
