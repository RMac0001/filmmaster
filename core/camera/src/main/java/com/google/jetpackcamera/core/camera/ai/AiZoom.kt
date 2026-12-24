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
package com.google.jetpackcamera.core.camera.ai

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.google.jetpackcamera.core.camera.FilmMasterPhoto
import com.google.jetpackcamera.core.camera.group.decodeUpright
import com.google.jetpackcamera.core.camera.group.exifDegrees
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "AiZoom"

/**
 * FilmMaster: AI Zoom (Camera Extras). A photo zoomed far past what the lens sees was stretched
 * from a small part of the sensor. This shrinks it back to about that size, rebuilds the detail
 * with [Upscaler], and saves the result as a second photo beside the original.
 */
object AiZoom {
    /** From Camera Extras. */
    @Volatile
    var enabled: Boolean = false

    private val _working = MutableStateFlow(0)

    /** How many photos are being worked on. */
    val working: StateFlow<Int> = _working.asStateFlow()

    // One at a time: each needs a few hundred megabytes for its pictures.
    private val mutex = Mutex()

    /** How many times a photo at [zoom] is stretched, past what its lens gives by itself. */
    internal fun stretch(zoom: Float, front: Boolean): Float = when {
        front -> zoom
        zoom >= TELEPHOTO_ZOOM -> zoom / TELEPHOTO_ZOOM
        zoom >= MAIN_CROP_ZOOM -> zoom / MAIN_CROP_ZOOM
        else -> zoom
    }

    /** Whether a photo at this stretch gains from AI Zoom. */
    internal fun helps(stretch: Float): Boolean = enabled && stretch >= MIN_STRETCH

    /** Makes the AI copy of the [photo] bytes; null if anything fails (the original is kept). */
    internal suspend fun enhance(
        context: Context,
        resolver: ContentResolver,
        photo: ByteArray,
        stretch: Float
    ): Uri? {
        _working.update { it + 1 }
        return try {
            mutex.withLock {
                // No suspension inside: the model has to stay on one thread.
                withContext(Dispatchers.Default) { enhanceNow(context, resolver, photo, stretch) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't make the AI Zoom copy; the original is kept", e)
            null
        } finally {
            _working.update { it - 1 }
        }
    }

    private fun enhanceNow(
        context: Context,
        resolver: ContentResolver,
        photo: ByteArray,
        stretch: Float
    ): Uri? {
        val start = SystemClock.elapsedRealtime()
        val original = decodeUpright(photo, exifDegrees(photo)) ?: return null
        val width = original.width
        val height = original.height
        val small = shrink(original, sourceSide(maxOf(width, height), stretch))
        if (small !== original) original.recycle()
        val big = Upscaler(context).use { it.upscale(small) }
        small.recycle()
        val result = Bitmap.createScaledBitmap(big, width, height, true)
        if (result !== big) big.recycle()
        val jpeg = ByteArrayOutputStream()
            .also { result.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            .toByteArray()
        result.recycle()
        val withExif = FilmMasterPhoto.copyExif(
            ExifInterface(photo.inputStream()),
            jpeg,
            width,
            height
        )
        val values = ContentValues().apply {
            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                "JCA-aizoom-${System.currentTimeMillis()}.jpg"
            )
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        try {
            resolver.openOutputStream(uri)!!.use { it.write(withExif) }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        Log.i(TAG, "Stretch $stretch: done in ${SystemClock.elapsedRealtime() - start} ms")
        return uri
    }

    /** The long side to shrink to: about what the sensor really saw, within what's practical. */
    internal fun sourceSide(longSide: Int, stretch: Float): Int =
        (longSide / stretch).roundToInt().coerceIn(MIN_SOURCE, MAX_SOURCE).coerceAtMost(longSide)

    /** Shrinks in halves first, so no pixels are skipped. */
    private fun shrink(source: Bitmap, longSide: Int): Bitmap {
        val scale = longSide.toFloat() / maxOf(source.width, source.height)
        val width = (source.width * scale).roundToInt()
        val height = (source.height * scale).roundToInt()
        var current = source
        while (current.width >= width * 2) {
            val half = Bitmap.createScaledBitmap(
                current,
                current.width / 2,
                current.height / 2,
                true
            )
            if (current !== source) current.recycle()
            current = half
        }
        val result = Bitmap.createScaledBitmap(current, width, height, true)
        if (current !== source && current !== result) current.recycle()
        return result
    }

    /** Where the phone switches to its telephoto lens. */
    private const val TELEPHOTO_ZOOM = 5f

    /** From here the main sensor's middle is used at full detail. */
    private const val MAIN_CROP_ZOOM = 2f
    private const val MIN_STRETCH = 2.4f
    private const val MIN_SOURCE = 640

    /** Four times this is 6,500 pixels; more would take too long and too much memory. */
    private const val MAX_SOURCE = 1632
    private const val JPEG_QUALITY = 95
}
