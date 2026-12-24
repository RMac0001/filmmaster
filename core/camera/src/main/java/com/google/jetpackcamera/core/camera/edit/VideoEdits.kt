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
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.google.jetpackcamera.core.camera.cleanup.VideoCleanUp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A video's upright size and its length. */
data class VideoFacts(val width: Int, val height: Int, val millis: Long)

/** FilmMaster: reads videos for the editor and saves edited copies. */
@OptIn(UnstableApi::class)
object VideoEdits {
    /** Throws if [video] can't be read. */
    suspend fun facts(context: Context, video: Uri): VideoFacts = withContext(Dispatchers.IO) {
        reading(context, video) { reader ->
            fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull() ?: 0L
            val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            check(width > 0 && height > 0) { "No picture in the video" }
            val sideways = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
            VideoFacts(
                if (sideways) height else width,
                if (sideways) width else height,
                number(MediaMetadataRetriever.METADATA_KEY_DURATION)
            )
        }
    }

    /** [count] small pictures spread over [video], for the trim strip; [onEach] gets each one. */
    suspend fun strip(
        context: Context,
        video: Uri,
        millis: Long,
        count: Int,
        onEach: (Bitmap) -> Unit
    ) = withContext(Dispatchers.IO) {
        reading(context, video) { reader ->
            for (i in 0 until count) {
                reader.getScaledFrameAtTime(
                    millis * 1000 * (2 * i + 1) / (2 * count),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    STRIP_SIDE,
                    STRIP_SIDE
                )?.let(onEach)
            }
        }
    }

    /** Saves a copy of [video] with [edit] and returns it. [onProgress] gets 0 to 1. */
    suspend fun save(
        context: Context,
        video: Uri,
        edit: VideoEdit,
        onProgress: (Float) -> Unit
    ): Uri {
        val scratch = File.createTempFile("edit", ".mp4", context.cacheDir)
        try {
            render(context, video, edit, scratch, onProgress)
            return withContext(Dispatchers.IO) {
                VideoCleanUp.publish(context, scratch, "Edit")
            }
        } finally {
            scratch.delete()
        }
    }

    /** Writes [video] with [edit] into [into]. */
    internal suspend fun render(
        context: Context,
        video: Uri,
        edit: VideoEdit,
        into: File,
        onProgress: (Float) -> Unit
    ) {
            val clip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(edit.startMillis)
                .apply { edit.endMillis?.let(::setEndPositionMs) }
                .build()
            val item = EditedMediaItem.Builder(
                MediaItem.Builder().setUri(video).setClippingConfiguration(clip).build()
            )
                .setRemoveAudio(edit.muted)
                .apply {
                    if (edit.changesPicture) {
                        setEffects(
                            Effects(emptyList(), listOf(VideoEditEffect({ edit }, fitInto = null)))
                        )
                    }
                }
                .build()
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build()
            VideoCleanUp.export(
                context, composition, into, VideoCleanUp.bitrateOf(context, video), onProgress
            )
    }

    private inline fun <T> reading(
        context: Context,
        video: Uri,
        use: (MediaMetadataRetriever) -> T
    ): T {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, video)
            return use(reader)
        } finally {
            reader.release()
        }
    }

    private const val STRIP_SIDE = 160
}
