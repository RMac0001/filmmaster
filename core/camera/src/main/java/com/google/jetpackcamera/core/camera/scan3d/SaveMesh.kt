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

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.jetpackcamera.core.common.saveNewFile
import com.google.jetpackcamera.core.common.scanStamp

private const val TAG = "Scan3d"

/** Where scans are saved. */
internal const val SCAN_FOLDER = "Documents/FilmMaster"

/** Saves [mesh] in Documents/FilmMaster; null when that fails. Not for the main thread. */
fun saveMesh(context: Context, mesh: ScanMesh, format: MeshFormat): Uri? = try {
    context.contentResolver.saveNewFile(
        "Scan3D-${scanStamp()}.${format.extension}",
        // A type Android doesn't tie to other endings, so it leaves the name alone.
        "application/octet-stream",
        SCAN_FOLDER
    ) { out -> out.buffered().use { format.write(mesh, it) } }
} catch (e: Exception) {
    Log.e(TAG, "Couldn't save the model", e)
    null
}
