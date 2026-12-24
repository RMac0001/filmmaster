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
package com.google.jetpackcamera.core.camera.widescreen

import android.graphics.Bitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How much of the picture's length the 65:24 strip uses. */
enum class WidescreenFraming(val label: String, val share: Float) {
    WIDE("Wide", 1f),
    TIGHT("Tight", 1f / 1.5f)
}

/** A finished photo, small, for the developing animation; [turn] lines it up with the viewfinder. */
class DevelopingShot(val picture: Bitmap, val turn: Int)

/** FilmMaster: Phase 8, Widescreen mode's choices and its latest photo. */
object Widescreen {
    /** Long side over short side. */
    const val RATIO = 65f / 24f
    private const val PREVIEW_SIDE = 1200

    private val _framing = MutableStateFlow(WidescreenFraming.WIDE)
    val framing: StateFlow<WidescreenFraming> = _framing.asStateFlow()

    private val _developing = MutableStateFlow<DevelopingShot?>(null)
    val developing: StateFlow<DevelopingShot?> = _developing.asStateFlow()

    fun setFraming(framing: WidescreenFraming) {
        _framing.value = framing
    }

    fun developed() {
        _developing.value = null
    }

    /** The strip's width and height, centered in a [width] x [height] picture. */
    fun stripSize(width: Int, height: Int, framing: WidescreenFraming): Pair<Int, Int> {
        val long = maxOf(width, height) * framing.share
        val longPx = long.roundToInt().coerceAtLeast(1)
        val shortPx = (long / RATIO).roundToInt().coerceIn(1, minOf(width, height))
        return if (width >= height) longPx to shortPx else shortPx to longPx
    }

    /** Cuts the strip out of an upright photo. */
    internal fun crop(photo: Bitmap, framing: WidescreenFraming): Bitmap {
        val (w, h) = stripSize(photo.width, photo.height, framing)
        val strip = Bitmap.createBitmap(photo, (photo.width - w) / 2, (photo.height - h) / 2, w, h)
        val out = if (strip.isMutable) strip else strip.copy(Bitmap.Config.ARGB_8888, true)
        if (out !== photo) photo.recycle()
        return out
    }

    /** Shows [photo] developing on the viewfinder. [rotation] and [flipped] are its EXIF turn. */
    internal fun develop(photo: Bitmap, rotation: Int, flipped: Boolean) {
        val scale = PREVIEW_SIDE.toFloat() / maxOf(photo.width, photo.height)
        val small = Bitmap.createScaledBitmap(
            photo,
            (photo.width * scale).roundToInt(),
            (photo.height * scale).roundToInt(),
            true
        )
        _developing.value = DevelopingShot(small, displayTurn(rotation, flipped))
    }

    /**
     * The turn, in degrees clockwise, that puts an upright photo back the way the phone, whose
     * screen stays in portrait, was held. A portrait photo needs none.
     */
    internal fun displayTurn(rotation: Int, flipped: Boolean): Int {
        val portrait = if (flipped) 270 else 90
        val turn = if (flipped) rotation - portrait else portrait - rotation
        return ((turn % 360) + 360) % 360
    }
}
