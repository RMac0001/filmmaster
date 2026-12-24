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
package com.google.jetpackcamera.core.camera.scan3d

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "Scan3d"

/** Saves [mesh] in Documents/FilmMaster; null when that fails. Not for the main thread. */
fun saveMesh(context: Context, mesh: ScanMesh, format: MeshFormat): Uri? {
    val resolver = context.contentResolver
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val uri = resolver.insert(
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Scan3D-$stamp.${format.extension}")
            // A type Android doesn't tie to other endings, so it leaves the name alone.
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Documents/FilmMaster")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    ) ?: return null
    return try {
        resolver.openOutputStream(uri)!!.buffered().use { format.write(mesh, it) }
        resolver.update(
            uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null
        )
        uri
    } catch (e: Exception) {
        Log.e(TAG, "Couldn't save the model", e)
        runCatching { resolver.delete(uri, null, null) }
        null
    }
}
