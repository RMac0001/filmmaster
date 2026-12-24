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
package com.google.jetpackcamera.core.camera.edit

import com.google.jetpackcamera.core.camera.looks.PhotoFilter
import com.google.jetpackcamera.core.camera.looks.Texture
import com.google.jetpackcamera.core.camera.portrait.PortraitSettings
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

// FilmMaster: Phase 7, the photo and video editor. What the editor changes, as plain numbers; the
// photo and video sides draw the same numbers with the same shader (EditShaders).

/** The part of the picture that is kept, as fractions of it from the top left. */
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width get() = right - left
    val height get() = bottom - top
    val isFull get() = this == FULL

    companion object {
        val FULL = CropRect()
    }
}

/**
 * How the picture is turned and cut. It is turned [turns] quarter turns clockwise, then mirrored if
 * [flipped], then leveled by [straighten] degrees clockwise (zoomed in just enough to leave no
 * empty corners), and last cut to [crop].
 */
data class EditGeometry(
    val turns: Int = 0,
    val flipped: Boolean = false,
    val straighten: Float = 0f,
    val crop: CropRect = CropRect.FULL
) {
    /** The picture's size after the quarter turns, before the cut. */
    fun turnedSize(width: Int, height: Int): Pair<Int, Int> =
        if (turns % 2 == 0) width to height else height to width

    /** The finished picture's size. */
    fun outputSize(width: Int, height: Int): Pair<Int, Int> {
        val (w, h) = turnedSize(width, height)
        return (w * crop.width).roundToInt().coerceAtLeast(1) to
            (h * crop.height).roundToInt().coerceAtLeast(1)
    }

    /** One quarter turn clockwise; what is on screen turns as a whole, cut included. */
    fun turnedRight(): EditGeometry = copy(
        turns = (turns + if (flipped) 3 else 1) % 4,
        crop = CropRect(1f - crop.bottom, crop.left, 1f - crop.top, crop.right)
    )

    /** Mirrored left to right, cut included. */
    fun mirrored(): EditGeometry = copy(
        flipped = !flipped,
        straighten = -straighten,
        crop = CropRect(1f - crop.right, crop.top, 1f - crop.left, crop.bottom)
    )

    /**
     * Where a point of the finished picture comes from: with x and y as fractions from the top left,
     * the source is at (m0 x + m1 y + m2, m3 x + m4 y + m5), fractions of the [width] x [height]
     * original.
     */
    fun toSource(width: Int, height: Int): FloatArray {
        val (ox, oy) = sourceOf(0f, 0f, width, height)
        val (xx, xy) = sourceOf(1f, 0f, width, height)
        val (yx, yy) = sourceOf(0f, 1f, width, height)
        return floatArrayOf(xx - ox, yx - ox, ox, xy - oy, yy - oy, oy)
    }

    private fun sourceOf(x: Float, y: Float, width: Int, height: Int): Pair<Float, Float> {
        val (w, h) = turnedSize(width, height)
        // From the middle, in pixels.
        val px = (crop.left + x * crop.width - 0.5f) * w
        val py = (crop.top + y * crop.height - 0.5f) * h
        val angle = Math.toRadians(straighten.toDouble())
        val zoom = straightenZoom(w, h)
        val cos = cos(angle).toFloat() / zoom
        val sin = sin(angle).toFloat() / zoom
        var sx = px * cos + py * sin
        var sy = -px * sin + py * cos
        if (flipped) sx = -sx
        repeat(turns) {
            val old = sx
            sx = sy
            sy = -old
        }
        return sx / width + 0.5f to sy / height + 0.5f
    }

    /** How far a [w] x [h] picture is zoomed in so that leveling leaves no empty corners. */
    private fun straightenZoom(w: Int, h: Int): Float {
        val angle = Math.toRadians(abs(straighten).toDouble())
        val ratio = max(w.toFloat() / h, h.toFloat() / w)
        return (cos(angle) + ratio * sin(angle)).toFloat()
    }
}

/** One slider of the Adjust tab, from [min] to 1; 0 changes nothing. */
enum class Adjustment(val label: String, val min: Float = -1f) {
    EXPOSURE("Exposure"),
    CONTRAST("Contrast"),
    HIGHLIGHTS("Highlights"),
    SHADOWS("Shadows"),
    WARMTH("Warmth"),
    TINT("Tint"),
    SATURATION("Saturation"),
    SHARPNESS("Sharpness", 0f),
    VIGNETTE("Vignette", 0f)
}

/** The colors: the sliders that aren't at 0, and a filter at a strength. */
data class EditLook(
    val adjustments: Map<Adjustment, Float> = emptyMap(),
    val filter: PhotoFilter? = null,
    val strength: Float = 1f,
    /** Film grain, 0 to 1. */
    val grain: Float = 0f,
    val texture: Texture = Texture.NONE,
    val textureStrength: Float = 0.6f
) {
    operator fun get(adjustment: Adjustment): Float = adjustments[adjustment] ?: 0f

    /** [filter] with the grain it comes with, unless the grain was already set by hand. */
    fun with(filter: PhotoFilter?): EditLook = copy(
        filter = filter,
        grain = if (grain == (this.filter?.grain ?: 0f)) filter?.grain ?: 0f else grain
    )

    fun with(adjustment: Adjustment, value: Float): EditLook = copy(
        adjustments = if (value == 0f) {
            adjustments - adjustment
        } else {
            adjustments + (adjustment to value.coerceIn(adjustment.min, 1f))
        }
    )
}

/** Everything done to a photo. */
data class PhotoEdit(
    val geometry: EditGeometry = EditGeometry(),
    val look: EditLook = EditLook(),
    /** Which of the session's pictures it starts from; 0 is the untouched photo. */
    val version: Int = 0,
    val backdrop: Backdrop = Backdrop.Original,
    /** The subjects, by number, that count as background. */
    val leftOut: Set<Int> = emptySet(),
    val stickers: List<PlacedSticker> = emptyList(),
    val blur: PhotoBlur? = null
)

/** The lens blur, and the subjects by number that stay sharp; null is all of them. */
data class PhotoBlur(val settings: PortraitSettings, val sharp: Set<Int>? = null)
