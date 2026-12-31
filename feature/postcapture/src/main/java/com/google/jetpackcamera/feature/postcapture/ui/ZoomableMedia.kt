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
package com.google.jetpackcamera.feature.postcapture.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntSize

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val ZOOMED_THRESHOLD = 1.01f

/**
 * FilmMaster: zoom and pan state for a saved photo or video in the viewer.
 *
 * Pinch to zoom up to 5x, drag with one finger to move around while zoomed, double-tap to
 * zoom in on a spot or back out. While zoomed in, swiping to the next item is turned off
 * (the drag pans instead), the same as Google Photos.
 */
@Stable
class MediaZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    val isZoomed: Boolean get() = scale > ZOOMED_THRESHOLD

    /** Zooms by [zoom] around [centroid] (keeping that spot under the fingers), then pans. */
    fun transform(zoom: Float, pan: Offset, centroid: Offset, size: IntSize) {
        val newScale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
        val factor = newScale / scale
        val center = Offset(size.width / 2f, size.height / 2f)
        val fromCenter = centroid - center
        val newOffset = fromCenter * (1f - factor) + offset * factor + pan
        scale = newScale
        offset = if (newScale <= ZOOMED_THRESHOLD) Offset.Zero else clamp(newOffset, newScale, size)
    }

    /** Double-tap: zoom in on [tap], or back out if already zoomed. */
    fun toggleAt(tap: Offset, size: IntSize) {
        if (isZoomed) {
            reset()
        } else {
            reset()
            transform(DOUBLE_TAP_ZOOM, Offset.Zero, tap, size)
        }
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    private fun clamp(value: Offset, s: Float, size: IntSize): Offset {
        val maxX = (s - 1f) * size.width / 2f
        val maxY = (s - 1f) * size.height / 2f
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }
}

/** The zoom for [media]. Starts over when the phone turns, since the old position no longer fits. */
@Composable
internal fun rememberMediaZoom(media: Any?): MediaZoomState {
    val orientation = LocalConfiguration.current.orientation
    return remember(media, orientation) { MediaZoomState() }
}

/**
 * Handles pinch and pan for [state]. Put it on the un-zoomed container, and [zoomedBy] on the
 * content inside it.
 *
 * Gestures are only taken (consumed) when two fingers are down or the media is already
 * zoomed. A one-finger swipe at normal size passes through, so swiping between items keeps
 * working; while zoomed, the consumed drag cancels that swipe.
 */
fun Modifier.pinchToZoom(state: MediaZoomState): Modifier = pointerInput(state) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            val fingers = event.changes.count { it.pressed }
            // Something on top (like the video seek bar) already used this touch.
            val takenByChild = event.changes.any { it.isConsumed }
            if (!takenByChild && (fingers >= 2 || state.isZoomed)) {
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = true)
                if (centroid.isSpecified && (zoom != 1f || pan != Offset.Zero)) {
                    state.transform(zoom, pan, centroid, size)
                }
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** Draws the content at [state]'s zoom and position. */
fun Modifier.zoomedBy(state: MediaZoomState): Modifier = graphicsLayer {
    scaleX = state.scale
    scaleY = state.scale
    translationX = state.offset.x
    translationY = state.offset.y
}
