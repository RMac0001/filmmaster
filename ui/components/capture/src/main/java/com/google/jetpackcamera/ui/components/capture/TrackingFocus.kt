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
package com.google.jetpackcamera.ui.components.capture

import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.google.jetpackcamera.core.camera.fancam.FanCam
import com.google.jetpackcamera.ui.components.capture.scan.Pill
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await

/**
 * FilmMaster: tracking autofocus's link to the camera: moves the focus area to a viewfinder
 * point in surface coordinates. Null when Tracking Autofocus is off (Settings > Camera Extras).
 */
val LocalTrackFocus = compositionLocalOf<((Float, Float) -> Unit)?> { null }

private object TrackingFocusTokens {
    const val FRAME_INTERVAL_MS = 90L
    const val FRAME_MAX_SIDE = 480

    /** How often the focus area is moved while following. */
    const val FOCUS_INTERVAL_MS = 250L

    /** Time without the subject before tracking stops. */
    const val LOST_AFTER_MS = 1_500L
    const val LOST_NOTE_MS = 1_500L

    /** A box overlapping the last one at least this much is the same subject. */
    const val MIN_OVERLAP = 0.3f

    /** A tap this close to a box (as a fraction of the frame) still picks it. */
    const val TAP_SLACK = 0.04f
    val Corner = 18.dp
    val Stroke = 2.5.dp
    val Color = androidx.compose.ui.graphics.Color(0xFFFDD663)
}

/** What tracking autofocus follows; positions are fractions of the viewfinder (0..1). */
@Stable
internal class TrackingFocusState {
    /** A tap waiting to pick a subject. */
    var request by mutableStateOf<Offset?>(null)
        private set

    /** The subject's box while following it. */
    var box by mutableStateOf<RectF?>(null)
        internal set

    var lostNote by mutableStateOf(false)
        internal set

    /** A tap: stops tracking if it's on the tracked subject, otherwise looks for a subject there. */
    fun tap(x: Float, y: Float) {
        val current = box
        if (current != null && current.contains(x, y)) {
            stop()
        } else {
            request = Offset(x, y)
        }
    }

    fun stop() {
        request = null
        box = null
    }

    internal fun takeRequest(): Offset? = request.also { request = null }
}

/**
 * FilmMaster: tracking autofocus. After a tap, ML Kit's on-device object tracker (stream mode,
 * about 10 frames a second from the viewfinder) follows the subject under the tap; its box is
 * drawn, and every 250 ms the focus and exposure area moves to its center ([onFocus], view
 * pixels) while continuous autofocus keeps running. Works while recording. Stops when the
 * subject is gone for 1.5 s, or when it's tapped again.
 */
@Composable
internal fun TrackingFocus(
    state: TrackingFocusState,
    onFocus: (Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val currentOnFocus by rememberUpdatedState(onFocus)
    var viewSize by remember { mutableStateOf(Size.Zero) }
    val detector = remember {
        ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
                .enableMultipleObjects()
                .build()
        )
    }
    DisposableEffect(detector) {
        onDispose {
            detector.close()
            state.stop()
        }
    }

    LaunchedEffect(state) {
        var trackingId: Int? = null
        var lastSeen = 0L
        var lastFocus = 0L
        while (true) {
            delay(TrackingFocusTokens.FRAME_INTERVAL_MS)
            val following = state.box != null
            if (!following && state.request == null) continue
            val frame = findViewfinder(view)
                ?.let { copyFrameAsShown(it, TrackingFocusTokens.FRAME_MAX_SIDE) }
                ?: continue
            val found = try {
                detector.process(InputImage.fromBitmap(frame, 0)).await()
                    .map { it to normalized(it, frame.width, frame.height) }
            } catch (e: Exception) {
                Log.w(TAG, "Object tracking failed", e)
                continue
            }
            val now = SystemClock.elapsedRealtime()

            // A new tap picks the subject under it (or the nearest within a little slack).
            state.takeRequest()?.let { tap ->
                val picked = found
                    .filter { (_, box) -> box.near(tap, TrackingFocusTokens.TAP_SLACK) }
                    .minByOrNull { (_, box) -> box.width() * box.height() }
                trackingId = picked?.first?.trackingId
                state.box = picked?.second
                lastSeen = now
                lastFocus = 0L
            }
            val last = state.box ?: continue

            val match = found.firstOrNull { (obj, _) ->
                trackingId != null && obj.trackingId == trackingId
            } ?: found
                .map { it to overlap(it.second, last) }
                .filter { it.second >= TrackingFocusTokens.MIN_OVERLAP }
                .maxByOrNull { it.second }
                ?.first
            if (match == null) {
                if (now - lastSeen > TrackingFocusTokens.LOST_AFTER_MS) {
                    state.stop()
                    state.lostNote = true
                }
                continue
            }
            lastSeen = now
            trackingId = match.first.trackingId ?: trackingId
            state.box = match.second
            // FilmMaster: FanCam keeps the subject's path while it records.
            FanCam.track(match.second)
            if (now - lastFocus >= TrackingFocusTokens.FOCUS_INTERVAL_MS && viewSize != Size.Zero) {
                lastFocus = now
                currentOnFocus(
                    Offset(
                        match.second.centerX() * viewSize.width,
                        match.second.centerY() * viewSize.height
                    )
                )
            }
        }
    }

    LaunchedEffect(state.lostNote) {
        if (state.lostNote) {
            delay(TrackingFocusTokens.LOST_NOTE_MS)
            state.lostNote = false
        }
    }

    Box(modifier.onSizeChanged { viewSize = it.toSize() }) {
        Canvas(Modifier.matchParentSize()) {
            val box = state.box ?: return@Canvas
            val left = box.left * size.width
            val top = box.top * size.height
            val right = box.right * size.width
            val bottom = box.bottom * size.height
            val corner = minOf(
                TrackingFocusTokens.Corner.toPx(),
                (right - left) / 2f,
                (bottom - top) / 2f
            )
            val stroke = Stroke(TrackingFocusTokens.Stroke.toPx())
            val color = TrackingFocusTokens.Color
            // Four corner brackets.
            listOf(
                Offset(left, top) to Offset(1f, 1f),
                Offset(right, top) to Offset(-1f, 1f),
                Offset(left, bottom) to Offset(1f, -1f),
                Offset(right, bottom) to Offset(-1f, -1f)
            ).forEach { (point, dir) ->
                drawLine(color, point, point + Offset(corner * dir.x, 0f), stroke.width)
                drawLine(color, point, point + Offset(0f, corner * dir.y), stroke.width)
            }
        }
        if (state.lostNote) {
            Pill("Subject lost", Modifier.align(Alignment.Center).padding(top = 120.dp))
        }
    }
}

private fun normalized(obj: DetectedObject, width: Int, height: Int): RectF {
    val r = obj.boundingBox
    return RectF(
        r.left.toFloat() / width,
        r.top.toFloat() / height,
        r.right.toFloat() / width,
        r.bottom.toFloat() / height
    )
}

private fun RectF.near(point: Offset, slack: Float): Boolean =
    point.x in (left - slack)..(right + slack) && point.y in (top - slack)..(bottom + slack)

/** Intersection over union of two boxes. */
private fun overlap(a: RectF, b: RectF): Float {
    val inter = RectF()
    if (!inter.setIntersect(a, b)) return 0f
    val i = inter.width() * inter.height()
    val union = a.width() * a.height() + b.width() * b.height() - i
    return if (union <= 0f) 0f else i / union
}

private const val TAG = "TrackingFocus"
