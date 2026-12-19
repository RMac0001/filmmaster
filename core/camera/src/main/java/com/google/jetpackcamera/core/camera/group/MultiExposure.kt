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

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How Multiple Exposure layers its photos (Samsung Expert RAW's blend choices). */
enum class ExposureBlend(val label: String) {
    OFF("Off"),

    /** Every photo counts the same, like a film camera's multiple exposure. */
    AVERAGE("Average"),

    /** The brightest of each pixel wins: light trails, a moon added to a skyline. */
    BRIGHT("Bright"),

    /** The darkest of each pixel wins: silhouettes layered over a bright sky. */
    DARK("Dark")
}

/** What Multiple Exposure has so far, for the camera screen. */
data class ExposureStack(val shots: Int, val preview: Bitmap)

/**
 * FilmMaster: Multiple Exposure (Photo > Camera Tools). Each photo is layered onto the ones before
 * it; Done saves the layered photo as an extra (every single photo is kept too). Photos taken
 * turned another way are fitted to the first one's frame.
 */
object MultiExposure {
    private const val TAG = "MultiExposure"
    private const val PREVIEW_SIDE = 480

    private val _blend = MutableStateFlow(ExposureBlend.OFF)
    val blend: StateFlow<ExposureBlend> = _blend.asStateFlow()

    private val _stack = MutableStateFlow<ExposureStack?>(null)

    /** The layered photo so far, small, once there is at least one; else null. */
    val stack: StateFlow<ExposureStack?> = _stack.asStateFlow()

    private val lock = Mutex()
    private var layered: Bitmap? = null
    private var shots = 0

    fun setBlend(blend: ExposureBlend) {
        _blend.value = blend
        if (blend == ExposureBlend.OFF) reset()
    }

    /** Forgets the photos so far, to start over. */
    fun reset() {
        // Not recycled here: a photo may still be drawing onto it. The garbage collector frees it.
        layered = null
        shots = 0
        _stack.value = null
    }

    /** Called with each photo once saved, while a blend is chosen. */
    internal suspend fun onPhoto(resolver: ContentResolver, photo: Uri) = lock.withLock {
        val blend = _blend.value
        if (blend == ExposureBlend.OFF) return@withLock
        val jpeg = readPhoto(resolver, photo) ?: return@withLock
        val next = decodeUpright(jpeg, exifDegrees(jpeg)) ?: return@withLock
        val base = layered
        if (base == null) {
            layered = next
        } else {
            shots.let { n ->
                val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    when (blend) {
                        // A running average: the new photo weighs 1 / (photos so far + 1).
                        ExposureBlend.AVERAGE -> alpha = 255 / (n + 1)
                        ExposureBlend.BRIGHT -> xfermode = PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
                        ExposureBlend.DARK -> xfermode = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
                        ExposureBlend.OFF -> {}
                    }
                }
                Canvas(base).drawBitmap(next, null, fit(next, base), paint)
            }
            next.recycle()
        }
        shots++
        val current = layered ?: return@withLock
        _stack.value = ExposureStack(shots, small(current))
        Log.d(TAG, "Layered photo $shots (${blend.label})")
    }

    /** Saves the layered photo (two photos or more) and starts over. Blocking: off the main thread. */
    suspend fun finish(resolver: ContentResolver): Uri? = lock.withLock {
        val current = layered
        val saved = if (current != null && shots >= 2) {
            saveGroupPhoto(resolver, current, "multiexposure")
        } else {
            null
        }
        Log.d(TAG, "Saved Multiple Exposure of $shots photos: $saved")
        reset()
        saved
    }

    /** Where [next] goes on [base]: centered, filling it, cropped to keep its shape. */
    private fun fit(next: Bitmap, base: Bitmap): Rect {
        val scale = maxOf(base.width.toFloat() / next.width, base.height.toFloat() / next.height)
        val w = (next.width * scale).toInt()
        val h = (next.height * scale).toInt()
        val left = (base.width - w) / 2
        val top = (base.height - h) / 2
        return Rect(left, top, left + w, top + h)
    }

    private fun small(bitmap: Bitmap): Bitmap {
        val scale = PREVIEW_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height)
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }
}
