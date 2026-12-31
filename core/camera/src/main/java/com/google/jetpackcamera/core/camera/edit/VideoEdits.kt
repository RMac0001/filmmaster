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
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.google.jetpackcamera.core.camera.cleanup.VideoCleanUp
import com.google.jetpackcamera.core.camera.exportVideo
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A video's upright size and its length. */
data class VideoFacts(
    val width: Int,
    val height: Int,
    val millis: Long,
    /** How many times slower than life it was recorded, or 1. */
    val slowedBy: Int = 1
)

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
                number(MediaMetadataRetriever.METADATA_KEY_DURATION),
                slowedBy(context, video, reader)
            )
        }
    }

    private fun slowedBy(context: Context, video: Uri, reader: MediaMetadataRetriever): Int {
        val name = context.contentResolver.query(
            video, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (name == null || SLOW_MOTION !in name) return 1
        val rate = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
            ?.toFloatOrNull() ?: 0f
        return if (rate in 90f..180f) 4 else 8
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
                    val effects = buildList {
                        // Sped-up parts would have hundreds of frames a second.
                        if (edit.slow != null) {
                            add(FrameDropEffect.createDefaultFrameDropEffect(SPED_UP_FPS))
                        }
                        if (edit.changesPicture) add(VideoEditEffect({ edit }, fitInto = null))
                    }
                    if (effects.isNotEmpty()) setEffects(Effects(emptyList(), effects))
                    edit.slow?.let { setSpeed(SlowPartSpeed(it, edit.startMillis)) }
                }
                .build()
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build()
            exportVideo(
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
    private const val SPED_UP_FPS = 30f

    /** In the names of Slow Motion's videos. */
    private const val SLOW_MOTION = "SlowMotion"
}

/** [slow] for the exporter, whose clock starts at the trimmed start, [offsetMillis]. */
@OptIn(UnstableApi::class)
internal class SlowPartSpeed(private val slow: SlowPart, offsetMillis: Long) : SpeedProvider {
    private val startUs = (slow.startMillis - offsetMillis) * 1000
    private val endUs = (slow.endMillis - offsetMillis) * 1000

    override fun getSpeed(timeUs: Long): Float =
        if (timeUs in startUs until endUs) 1f else slow.times.toFloat()

    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = when {
        timeUs < startUs -> startUs
        timeUs < endUs -> endUs
        else -> C.TIME_UNSET
    }
}
