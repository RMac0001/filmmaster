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
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

// FilmMaster: Pro mode's RAW. One shutter press saves a DNG next to the JPEG, both in the gallery.
internal object FilmMasterRaw {
    private const val DNG_MIME = "image/x-adobe-dng"
    private const val TAG = "FilmMasterRaw"
    private val executor = Executors.newSingleThreadExecutor()
    private val mergeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
        onCaptureStarted: () -> Unit,
        // FilmMaster: multi-frame RAW; the app's cache, for the frames before they're merged.
        frames: Int = 1,
        cacheDir: File? = null
    ): ImageCapture.OutputFileResults {
        val name = fileName.substringBeforeLast('.')
        if (frames > 1 && cacheDir != null) {
            return takeStack(
                imageCapture, contentResolver, relativePath, name, jpegOptions,
                onCaptureStarted, frames, cacheDir
            )
        }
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
        return capture(imageCapture, rawOptions, jpegOptions, onCaptureStarted)
    }

    /**
     * Takes [frames] RAW + JPEG pictures in a row. The first JPEG is the photo; the DNGs go to
     * the cache and are merged by [RawStack] in the background, then saved as one DNG.
     */
    private suspend fun takeStack(
        imageCapture: ImageCapture,
        contentResolver: ContentResolver,
        relativePath: String,
        name: String,
        jpegOptions: ImageCapture.OutputFileOptions,
        onCaptureStarted: () -> Unit,
        frames: Int,
        cacheDir: File
    ): ImageCapture.OutputFileResults {
        val dngs = List(frames) { File(cacheDir, "rawstack-$name-$it.dng") }
        val extraJpegs = List(frames - 1) { File(cacheDir, "rawstack-$name-$it.jpg") }
        var photo: ImageCapture.OutputFileResults? = null
        var complete = 0
        try {
            for (i in 0 until frames) {
                val raw = ImageCapture.OutputFileOptions.Builder(dngs[i]).build()
                val jpeg = if (i == 0) {
                    jpegOptions
                } else {
                    ImageCapture.OutputFileOptions.Builder(extraJpegs[i - 1]).build()
                }
                val result = capture(imageCapture, raw, jpeg, if (i == 0) onCaptureStarted else ({}))
                if (i == 0) photo = result
                complete++
            }
        } catch (e: ImageCaptureException) {
            // Merge whatever frames came in; the photo itself must exist.
            if (photo == null) {
                dngs.forEach { it.delete() }
                throw e
            }
            Log.w(TAG, "RAW frame failed; merging what was taken", e)
        } catch (e: CancellationException) {
            dngs.forEach { it.delete() }
            throw e
        } finally {
            extraJpegs.forEach { it.delete() }
        }
        mergeScope.launch {
            try {
                val taken = dngs.take(complete).filter { it.length() > 0 }
                val merged = RawStack.merge(taken) ?: taken.first().readBytes()
                saveDng(contentResolver, relativePath, "$name.dng", merged)
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't merge RAW frames", e)
            } finally {
                dngs.forEach { it.delete() }
            }
        }
        return photo!!
    }

    private fun saveDng(resolver: ContentResolver, relativePath: String, fileName: String, bytes: ByteArray) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, DNG_MIME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.writeNew(uri) { it.write(bytes) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )
        }
    }

    private suspend fun capture(
        imageCapture: ImageCapture,
        rawOptions: ImageCapture.OutputFileOptions,
        jpegOptions: ImageCapture.OutputFileOptions,
        onCaptureStarted: () -> Unit
    ): ImageCapture.OutputFileResults {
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
