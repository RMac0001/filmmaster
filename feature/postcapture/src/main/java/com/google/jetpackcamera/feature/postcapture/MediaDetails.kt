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
package com.google.jetpackcamera.feature.postcapture

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.text.format.DateFormat
import android.text.format.Formatter
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One line of the details sheet. */
data class DetailLine(val label: String, val value: String)

/** FilmMaster: Phase 8, what the viewer knows about a photo or video. */
data class MediaDetails(
    /** For the top of the viewer, such as "Dec 24" and "2:25 PM". */
    val day: String,
    val time: String,
    val lines: List<DetailLine>
)

internal object MediaDetailsReader {
    private const val TAG = "MediaDetails"

    suspend fun read(context: Context, uri: Uri, isVideo: Boolean): MediaDetails? =
        withContext(Dispatchers.IO) {
            try {
                readNow(context, uri, isVideo)
            } catch (e: Exception) {
                Log.w(TAG, "Can't read the details of $uri", e)
                null
            }
        }

    private fun readNow(context: Context, uri: Uri, isVideo: Boolean): MediaDetails {
        var name = uri.lastPathSegment.orEmpty()
        var size = 0L
        var folder = ""
        var addedMs = 0L
        var takenMs = 0L
        if (uri.scheme == "content") {
            context.contentResolver.query(
                uri,
                arrayOf(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.DATE_TAKEN
                ),
                null, null, null
            )?.use { row ->
                if (row.moveToFirst()) {
                    name = row.getString(0).orEmpty()
                    size = row.getLong(1)
                    folder = row.getString(2).orEmpty().trimEnd('/')
                    addedMs = row.getLong(3) * 1000L
                    takenMs = row.getLong(4)
                }
            }
        }
        val lines = mutableListOf<DetailLine>()
        val media = if (isVideo) videoLines(context, uri) else photoLines(context, uri)
        val whenMs = takenMs.takeIf { it > 0 } ?: addedMs
        val date = Date(whenMs)
        val time = DateFormat.getTimeFormat(context).format(date)
        if (whenMs > 0) {
            val full = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(date)
            lines += DetailLine("Taken", "$full\n$time")
        }
        lines += media
        lines += DetailLine("File", name)
        if (size > 0) lines += DetailLine("Size", Formatter.formatShortFileSize(context, size))
        if (folder.isNotEmpty()) lines += DetailLine("Folder", folder)
        return MediaDetails(
            day = if (whenMs > 0) SimpleDateFormat("MMM d", Locale.US).format(date) else "",
            time = if (whenMs > 0) time else "",
            lines = lines
        )
    }

    private fun photoLines(context: Context, uri: Uri): List<DetailLine> = buildList {
        val exif = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            ?: return@buildList
        val turned = exif.rotationDegrees % 180 != 0
        val w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
        val h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
        if (w > 0 && h > 0) {
            val megapixels = String.format(Locale.US, "%.1f MP", w.toLong() * h / 1e6)
            add(
                DetailLine("Picture", "$megapixels · " + if (turned) "$h × $w" else "$w × $h")
            )
        }
        val camera = listOfNotNull(
            exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }
                ?.let { String.format(Locale.US, "f/%.1f", it) },
            exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }
                ?.let(::shutterText),
            exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }
                ?.let { "ISO $it" },
            exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }
                ?.let { String.format(Locale.US, "%.1f mm", it) }
        )
        if (camera.isNotEmpty()) add(DetailLine("Camera", camera.joinToString(" · ")))
        exif.getAttribute(ExifInterface.TAG_MODEL)?.let { add(DetailLine("Phone", it)) }
        exif.latLong?.let { (lat, lon) -> add(DetailLine("Location", placeText(lat, lon))) }
    }

    private fun videoLines(context: Context, uri: Uri): List<DetailLine> = buildList {
        MediaMetadataRetriever().use { data ->
            data.setDataSource(context, uri)
            fun number(key: Int) = data.extractMetadata(key)?.toLongOrNull() ?: 0L
            val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
            val ms = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val frames = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
            if (ms > 0) add(DetailLine("Length", lengthText(ms)))
            val fps = if (ms > 0 && frames > 0) " · ${(frames * 1000.0 / ms).roundToInt()} fps" else ""
            if (w > 0 && h > 0) {
                add(DetailLine("Picture", (if (turned) "$h × $w" else "$w × $h") + fps))
            }
            val hdr = when (number(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER).toInt()) {
                MediaFormat.COLOR_TRANSFER_HLG, MediaFormat.COLOR_TRANSFER_ST2084 -> " · HDR"
                else -> ""
            }
            codecs(context, uri)?.let { add(DetailLine("Format", it + hdr)) }
            data.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
                ?.let { Regex("""([+-][\d.]+)([+-][\d.]+)""").find(it) }
                ?.let {
                    val (latitude, longitude) = it.destructured
                    add(DetailLine("Location", placeText(latitude.toDouble(), longitude.toDouble())))
                }
        }
    }

    private fun codecs(context: Context, uri: Uri): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount)
                .mapNotNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
                .mapNotNull {
                    when (it) {
                        MediaFormat.MIMETYPE_VIDEO_AVC -> "H.264"
                        MediaFormat.MIMETYPE_VIDEO_HEVC -> "HEVC"
                        MediaFormat.MIMETYPE_AUDIO_AAC -> "AAC sound"
                        else -> null
                    }
                }
                .distinct().joinToString(" · ").ifEmpty { null }
        } finally {
            extractor.release()
        }
    }

    internal fun shutterText(seconds: Double): String = if (seconds >= 0.3) {
        String.format(Locale.US, "%.1f s", seconds).replace(".0 s", " s")
    } else {
        "1/${(1 / seconds).roundToInt()} s"
    }

    internal fun lengthText(ms: Long): String {
        val s = (ms + 500) / 1000
        return if (s >= 3600) {
            String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        } else {
            String.format(Locale.US, "%d:%02d", s / 60, s % 60)
        }
    }

    private fun placeText(lat: Double, lon: Double) =
        String.format(Locale.US, "%.5f, %.5f", lat, lon)
}
