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

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import java.io.InputStream
import java.io.OutputStream

private const val TAG = "GalleryFiles"

/** FilmMaster: fills the new gallery entry at [uri]; if that fails the entry is removed again. */
internal fun ContentResolver.writeNew(uri: Uri, write: (OutputStream) -> Unit) {
    try {
        (openOutputStream(uri) ?: error("Could not open $uri")).use(write)
    } catch (e: Exception) {
        runCatching { delete(uri, null, null) }
        throw e
    }
}

/**
 * FilmMaster: writes over the gallery file at [uri]. If that fails partway, such as when the phone
 * is full, what [original] reads is put back, so a photo or video is never left cut short.
 */
internal fun ContentResolver.rewrite(
    uri: Uri,
    original: () -> InputStream,
    write: (OutputStream) -> Unit
) {
    try {
        (openOutputStream(uri, "wt") ?: error("Could not open $uri")).use(write)
    } catch (e: Exception) {
        try {
            openOutputStream(uri, "wt")!!.use { out -> original().use { it.copyTo(out) } }
        } catch (again: Exception) {
            Log.e(TAG, "Couldn't put the original back", again)
        }
        throw e
    }
}
