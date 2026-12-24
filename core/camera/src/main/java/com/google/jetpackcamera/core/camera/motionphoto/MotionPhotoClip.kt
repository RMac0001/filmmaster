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
import android.net.Uri
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * FilmMaster: Phase 8, finds the short clip inside a Google motion photo, for the viewer. The
 * photo's XMP says how long the MP4 at the end of the file is.
 */
object MotionPhotoClip {
    private const val TAG = "MotionPhotoClip"

    /** The XMP sits near the start of the file, before the picture itself. */
    private const val HEADER_BYTES = 256 * 1024
    private const val MAX_CLIP_BYTES = 100L * 1024 * 1024

    private val motionFlag = Regex("""(?:GCamera|Camera):(?:MotionPhoto|MicroVideo)\s*=\s*"1"""")
    private val containerItem = Regex("""<Container:Item\b[^>]*>""")
    private val itemLength = Regex("""Item:Length\s*=\s*"(\d+)"""")
    private val oldOffset = Regex("""(?:GCamera|Camera):MicroVideoOffset\s*=\s*"(\d+)"""")

    /** Copies the clip in [photo] to [into]. Returns false when the photo has none. */
    suspend fun copyTo(resolver: ContentResolver, photo: Uri, into: File): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val length = resolver.openInputStream(photo)?.use { clipLength(it.readHeader()) }
                    ?: return@withContext false
                val size = resolver.openAssetFileDescriptor(photo, "r")?.use { it.length } ?: -1L
                if (length !in 1..MAX_CLIP_BYTES || size <= length) return@withContext false
                resolver.openInputStream(photo)!!.use { input ->
                    input.skipFully(size - length)
                    into.outputStream().use { input.copyTo(it) }
                }
                isMp4(into)
            } catch (e: Exception) {
                Log.w(TAG, "Can't read the clip of $photo", e)
                false
            }
        }

    /** The clip's length in bytes from the file's [header], or null for an ordinary photo. */
    internal fun clipLength(header: ByteArray): Long? {
        val text = String(header, Charsets.ISO_8859_1)
        if (!motionFlag.containsMatchIn(text)) return null
        val video = containerItem.findAll(text).map { it.value }
            .firstOrNull { "\"MotionPhoto\"" in it }
        return (video?.let { itemLength.find(it) } ?: oldOffset.find(text))
            ?.groupValues?.get(1)?.toLongOrNull()
    }

    private fun InputStream.readHeader(): ByteArray {
        val out = ByteArrayOutputStream(HEADER_BYTES)
        val buffer = ByteArray(16 * 1024)
        while (out.size() < HEADER_BYTES) {
            val n = read(buffer, 0, minOf(buffer.size, HEADER_BYTES - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun InputStream.skipFully(bytes: Long) {
        var left = bytes
        while (left > 0) {
            val skipped = skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                if (read() < 0) error("The file ended early")
                left--
            }
        }
    }

    private fun isMp4(file: File): Boolean = file.inputStream().use { input ->
        val start = ByteArray(8)
        input.read(start) == start.size && String(start, 4, 4, Charsets.ISO_8859_1) == "ftyp"
    }
}
