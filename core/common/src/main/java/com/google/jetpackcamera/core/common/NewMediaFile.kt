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
package com.google.jetpackcamera.core.common

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

/**
 * Saves a new photo, video or document named [name] in [folder], filled by [write]. The gallery
 * shows it only once it's complete; if anything fails it is removed again and the error thrown.
 * Not for the main thread.
 */
fun ContentResolver.saveNewFile(
    name: String,
    mimeType: String,
    folder: String = DefaultFilePathGenerator.DEFAULT_RELATIVE_OUTPUT_PATH,
    write: (OutputStream) -> Unit
): Uri {
    val uri = addPendingFile(name, mimeType, folder)
    try {
        (openOutputStream(uri) ?: error("Could not open $uri")).use(write)
        finishPendingFile(uri)
        return uri
    } catch (e: Exception) {
        runCatching { delete(uri, null, null) }
        throw e
    }
}

/** Saves a copy of [source]; see the other [saveNewFile]. */
fun ContentResolver.saveNewFile(
    name: String,
    mimeType: String,
    source: File,
    folder: String = DefaultFilePathGenerator.DEFAULT_RELATIVE_OUTPUT_PATH
): Uri = saveNewFile(name, mimeType, folder) { out ->
    source.inputStream().use { it.copyTo(out) }
}

/**
 * Adds an empty file the gallery doesn't show yet, for writers that need a file descriptor, such
 * as a recorder. Call [finishPendingFile] when it's written, or delete it.
 */
fun ContentResolver.addPendingFile(
    name: String,
    mimeType: String,
    folder: String = DefaultFilePathGenerator.DEFAULT_RELATIVE_OUTPUT_PATH
): Uri {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
    val collection = when {
        mimeType.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        mimeType.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else -> MediaStore.Files.getContentUri("external")
    }
    return insert(collection, values) ?: error("MediaStore refused $name")
}

/** Shows a file from [addPendingFile] in the gallery. */
fun ContentResolver.finishPendingFile(uri: Uri) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
    update(uri, values, null, null)
}
