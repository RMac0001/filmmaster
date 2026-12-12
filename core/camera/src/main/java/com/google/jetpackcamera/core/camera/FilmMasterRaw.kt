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
import android.content.ContentValues
import android.graphics.ImageFormat
import android.os.Build
import android.provider.MediaStore
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

// FilmMaster: Pro mode's RAW. One shutter press saves a DNG next to the JPEG, both in the gallery.
internal object FilmMasterRaw {
    private const val DNG_MIME = "image/x-adobe-dng"
    private val executor = Executors.newSingleThreadExecutor()

    /**
     * Takes a RAW + JPEG picture. Returns the JPEG's result; the DNG is saved beside it under
     * [fileName] with a .dng extension.
     */
    suspend fun takePicture(
        imageCapture: ImageCapture,
        contentResolver: ContentResolver,
        relativePath: String,
        fileName: String,
        jpegOptions: ImageCapture.OutputFileOptions,
        onCaptureStarted: () -> Unit
    ): ImageCapture.OutputFileResults {
        val name = fileName.substringBeforeLast('.')
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.dng")
            put(MediaStore.MediaColumns.MIME_TYPE, DNG_MIME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            }
        }
        val rawOptions = ImageCapture.OutputFileOptions.Builder(
            contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ).build()
        return suspendCancellableCoroutine { cont ->
            var jpeg: ImageCapture.OutputFileResults? = null
            var rawSaved = false
            imageCapture.takePicture(
                rawOptions,
                jpegOptions,
                executor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onCaptureStarted() = onCaptureStarted()

                    override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                        if (results.imageFormat == ImageFormat.RAW_SENSOR) {
                            rawSaved = true
                        } else {
                            jpeg = results
                        }
                        val done = jpeg
                        if (rawSaved && done != null && cont.isActive) cont.resume(done)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (cont.isActive) cont.resumeWithException(exception)
                    }
                }
            )
        }
    }
}
