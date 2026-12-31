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
package com.google.jetpackcamera.core.camera.group

import com.google.jetpackcamera.core.camera.writeNew
import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.google.jetpackcamera.core.common.mediaFilename
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** FilmMaster: Photo mode's group photo helpers (Camera Tools > Group). */
enum class GroupShot(val label: String) {
    OFF("Off"),
    BEST_TAKE("Best Take"),
    ADD_ME("Add Me")
}

/** FilmMaster: the chosen [GroupShot], shared by Camera Tools and the photo path. */
object Group {
    private val _shot = MutableStateFlow(GroupShot.OFF)
    val shot: StateFlow<GroupShot> = _shot.asStateFlow()

    fun set(shot: GroupShot) {
        _shot.value = shot
        AddMe.reset()
    }
}

/** Decodes a JPEG at most [maxSide] across (0 = full size), turned upright by [degrees]. */
internal fun decodeUpright(jpeg: ByteArray, degrees: Int, maxSide: Int = 0): Bitmap? {
    val options = BitmapFactory.Options().apply { inMutable = true }
    if (maxSide > 0) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        options.inSampleSize = sample
    }
    val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: return null
    if (degrees % 360 == 0) return decoded
    val turned = Bitmap.createBitmap(
        decoded, 0, 0, decoded.width, decoded.height,
        Matrix().apply { postRotate(degrees.toFloat()) }, true
    )
    decoded.recycle()
    return if (turned.isMutable) turned else turned.copy(Bitmap.Config.ARGB_8888, true)
}

/** The EXIF rotation of a JPEG, in degrees. */
internal fun exifDegrees(jpeg: ByteArray): Int = try {
    ExifInterface(jpeg.inputStream()).rotationDegrees
} catch (e: Exception) {
    0
}

/** Reads a saved photo's bytes. */
internal fun readPhoto(resolver: ContentResolver, uri: Uri): ByteArray? =
    resolver.openInputStream(uri)?.use { it.readBytes() }

/** Saves [bitmap] as a new JPEG photo in the camera folder, labeled [prefix]. */
internal fun saveGroupPhoto(resolver: ContentResolver, bitmap: Bitmap, prefix: String): Uri? {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, mediaFilename(prefix, ".jpg"))
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    resolver.writeNew(uri) { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    return uri
}
