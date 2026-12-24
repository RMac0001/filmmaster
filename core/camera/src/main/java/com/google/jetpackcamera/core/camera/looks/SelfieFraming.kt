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
package com.google.jetpackcamera.core.camera.looks

import android.graphics.Bitmap
import com.google.jetpackcamera.core.camera.group.Group
import com.google.jetpackcamera.core.camera.group.GroupShot
import com.google.jetpackcamera.core.camera.group.ExposureBlend
import com.google.jetpackcamera.core.camera.group.MultiExposure
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * A part of the picture with the picture's own shape: its middle and its size, as fractions of
 * the whole picture, y pointing down.
 */
data class Framing(val x: Float, val y: Float, val size: Float) {
    val isFull: Boolean get() = size > 0.999f

    /** Moved so that it stays inside the picture. */
    internal fun inside() = Framing(
        x.coerceIn(size / 2, 1f - size / 2),
        y.coerceIn(size / 2, 1f - size / 2),
        size
    )

    companion object {
        val FULL = Framing(0.5f, 0.5f, 1f)
    }
}

/** A head's box as fractions of the upright picture, y pointing down. */
internal data class HeadBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * FilmMaster: Phase 8, Selfie Framing. The front camera's picture is cropped around the faces and
 * the crop follows them, opening up when more people come in. [LiveLookEffect] draws it in the
 * viewfinder and the video; photos are cut the same way after they are taken.
 */
object SelfieFraming {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(on: Boolean) {
        _on.value = on
    }

    /** Group and Multiple Exposure line whole photos up with each other, so they go uncropped. */
    internal val wanted: Flow<Boolean> =
        combine(_on, Group.shot, MultiExposure.blend) { on, group, blend ->
            on && group == GroupShot.OFF && blend == ExposureBlend.OFF
        }.distinctUntilChanged()

    /** The crop now, in the picture turned upright (not mirrored), or null when not running. */
    @Volatile
    internal var current: Framing? = null

    /** The crop now, in the viewfinder's own picture. */
    @Volatile
    internal var inView: Framing = Framing.FULL

    /** The viewfinder picture's size in pixels. */
    @Volatile
    internal var viewWidth = 0f

    @Volatile
    internal var viewHeight = 0f

    /** Where a point of the cropped viewfinder is in the camera's whole picture, in pixels. */
    fun toWholePicture(x: Float, y: Float): Pair<Float, Float> {
        val crop = inView
        if (current == null || crop.isFull || viewWidth == 0f) return x to y
        return (viewWidth * crop.x + (x - viewWidth / 2) * crop.size) to
            (viewHeight * crop.y + (y - viewHeight / 2) * crop.size)
    }

    /** Cuts [framing] out of an upright photo, [flipped] when it was saved mirrored. */
    internal fun crop(photo: Bitmap, framing: Framing, flipped: Boolean): Bitmap {
        val x = if (flipped) 1f - framing.x else framing.x
        val w = (photo.width * framing.size).roundToInt().coerceIn(1, photo.width)
        val h = (photo.height * framing.size).roundToInt().coerceIn(1, photo.height)
        val left = (photo.width * x - w / 2f).roundToInt().coerceIn(0, photo.width - w)
        val top = (photo.height * framing.y - h / 2f).roundToInt().coerceIn(0, photo.height - h)
        val cut = Bitmap.createBitmap(photo, left, top, w, h)
        val out = if (cut.isMutable) cut else cut.copy(Bitmap.Config.ARGB_8888, true)
        if (out !== photo) photo.recycle()
        return out
    }
}

/** Decides where the crop goes and moves it there smoothly. */
internal class FramingMover {
    private var goal = Framing.FULL
    private var lastSeenNanos = 0L
    private var lastNanos = 0L
    var now = Framing.FULL
        private set

    /** Moves on to the frame at [nanos], with the [heads] in view. */
    fun step(heads: List<HeadBox>, hold: Boolean, nanos: Long): Framing {
        val seconds = ((nanos - lastNanos) / NANOS).coerceIn(0f, MAX_STEP_SECONDS)
        lastNanos = nanos
        if (hold) {
            goal = Framing.FULL
        } else if (heads.isNotEmpty()) {
            lastSeenNanos = nanos
            val best = around(heads)
            // Small sways don't move the picture.
            if (abs(best.x - goal.x) > SLACK * goal.size || abs(best.y - goal.y) > SLACK * goal.size ||
                abs(best.size - goal.size) > SIZE_SLACK
            ) {
                goal = best
            }
        } else if (nanos - lastSeenNanos > LOST_SECONDS * NANOS) {
            goal = Framing.FULL
        }
        val t = 1f - exp(-seconds / EASE_SECONDS)
        now = Framing(
            now.x + (goal.x - now.x) * t,
            now.y + (goal.y - now.y) * t,
            now.size + (goal.size - now.size) * t
        ).inside()
        return now
    }

    companion object {
        private const val NANOS = 1e9f
        private const val MAX_STEP_SECONDS = 0.1f
        private const val EASE_SECONDS = 0.45f
        private const val LOST_SECONDS = 2f
        private const val SLACK = 0.06f
        private const val SIZE_SLACK = 0.07f

        /** The share of the crop the heads fill, and how far down their middle sits. */
        private const val FILL_HEIGHT = 0.38f
        private const val FILL_WIDTH = 0.62f
        private const val HEADS_AT = 0.42f

        /** Closer than this the picture gets soft. */
        private const val MIN_SIZE = 0.5f

        /** The best crop for [heads]. */
        fun around(heads: List<HeadBox>): Framing {
            val left = heads.minOf { it.left }
            val right = heads.maxOf { it.right }
            val top = heads.minOf { it.top }
            val bottom = heads.maxOf { it.bottom }
            val size = max((bottom - top) / FILL_HEIGHT, (right - left) / FILL_WIDTH)
                .coerceIn(MIN_SIZE, 1f)
            return Framing(
                (left + right) / 2,
                (top + bottom) / 2 + (0.5f - HEADS_AT) * size,
                size
            ).inside()
        }
    }
}
