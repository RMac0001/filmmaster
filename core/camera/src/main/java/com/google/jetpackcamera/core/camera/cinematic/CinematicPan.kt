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
package com.google.jetpackcamera.core.camera.cinematic

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.google.jetpackcamera.core.common.FilePathGenerator
import java.nio.ByteBuffer

private const val TAG = "CinematicPan"

/** Cinematic Pan records at this rate and plays back at half of it. */
const val CINEMATIC_PAN_FPS = 60

/**
 * Cinematic Pan's last step: copies the video track of the 60 fps recording at [source] into a
 * new video whose timestamps are doubled, so it plays at 30 fps, half speed, without
 * re-encoding. The sound is left out, as slowed sound isn't worth keeping. The new video replaces
 * the original in MediaStore. Returns the new video, or [source] if anything fails. Blocking:
 * call off the main thread.
 */
internal fun slowToHalfSpeed(
    context: Context,
    filePathGenerator: FilePathGenerator,
    source: Uri
): Uri {
    if (source.authority != MediaStore.AUTHORITY) return source
    val resolver = context.contentResolver
    val extractor = MediaExtractor()
    var target: Uri? = null
    var muxer: MediaMuxer? = null
    try {
        extractor.setDataSource(context, source, null)
        val track = (0 until extractor.trackCount).firstOrNull { index ->
            extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                ?.startsWith("video/") == true
        } ?: error("No video track in $source")
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
            format.getInteger(MediaFormat.KEY_ROTATION)
        } else {
            0
        }
        if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            format.setInteger(MediaFormat.KEY_FRAME_RATE, CINEMATIC_PAN_FPS / 2)
        }

        val values = ContentValues().apply {
            put(
                MediaStore.Video.Media.DISPLAY_NAME,
                filePathGenerator.generateVideoFilename(suffixText = "CinematicPan")
            )
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, filePathGenerator.relativeVideoOutputPath)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val newUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the Cinematic Pan video")
        target = newUri
        resolver.openFileDescriptor(newUri, "rw")?.use { pfd ->
            val m = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            m.setOrientationHint(rotation)
            val outTrack = m.addTrack(format)
            m.start()
            val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                DEFAULT_BUFFER_SIZE
            }
            val buffer = ByteBuffer.allocateDirect(size)
            val info = MediaCodec.BufferInfo()
            var samples = 0
            while (true) {
                val read = extractor.readSampleData(buffer, 0)
                if (read < 0) break
                info.set(
                    0,
                    read,
                    extractor.sampleTime * 2,
                    if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                )
                m.writeSampleData(outTrack, buffer, info)
                samples++
                extractor.advance()
            }
            m.stop()
            m.release()
            muxer = null
            Log.d(TAG, "Slowed $samples frames to half speed")
        } ?: error("Could not open $newUri")

        resolver.update(
            newUri,
            ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
            null,
            null
        )
        resolver.delete(source, null, null)
        return newUri
    } catch (e: Exception) {
        Log.e(TAG, "Failed to slow the Cinematic Pan video; keeping the original", e)
        runCatching { muxer?.release() }
        target?.let { runCatching { resolver.delete(it, null, null) } }
        return source
    } finally {
        extractor.release()
    }
}

private const val DEFAULT_BUFFER_SIZE = 8 * 1024 * 1024
