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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

// FilmMaster: exposure slider beside the focus point, AE/AF lock, and swipe to switch cameras.

private object ExposureAdjustTokens {
    val Yellow = Color(0xFFFFD600)
    val TrackHeight: Dp = 140.dp
    val TouchWidth: Dp = 48.dp
    val SideGap: Dp = 56.dp
    val SunSize: Dp = 22.dp
    val SwipeDistance: Dp = 90.dp
    const val HIDE_AFTER_MILLIS = 3000L
    const val MAX_EV = 2f
}

/** Exposure compensation and AE/AF lock, supplied by the camera screen. */
class ExposureAdjust(
    val steps: Int,
    /** Allowed steps, already limited to about ±2 EV. */
    val range: IntRange,
    val locked: Boolean,
    val onSteps: (Int) -> Unit,
    /** A plain tap: back to 0 EV and unlocked. */
    val onReset: () -> Unit,
    /** A long press: lock focus at this surface point and lock exposure. */
    val onLock: (x: Float, y: Float) -> Unit
)

val LocalExposureAdjust = compositionLocalOf<ExposureAdjust?> { null }

/** Limits a lens's compensation range to about ±[ExposureAdjustTokens.MAX_EV]. */
fun exposureSliderRange(range: IntRange, stepEv: Float): IntRange {
    if (stepEv <= 0f) return 0..0
    val limit = (ExposureAdjustTokens.MAX_EV / stepEv).roundToInt()
    return maxOf(range.first, -limit)..minOf(range.last, limit)
}

/** Remembers the last focus point on screen and when the slider was last used. */
internal class ExposureOverlayState {
    var point by androidx.compose.runtime.mutableStateOf<Offset?>(null)
    var lastUse by mutableLongStateOf(0L)
    fun touch(at: Offset? = null) {
        if (at != null) point = at
        lastUse = System.currentTimeMillis()
    }
}

/** Swipe up or down on the viewfinder with one finger to switch cameras. */
internal suspend fun PointerInputScope.detectCameraSwipe(onSwipe: () -> Unit) {
    val distance = ExposureAdjustTokens.SwipeDistance.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var dx = 0f
        var dy = 0f
        var multiTouch = false
        var consumedByOther = false
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.size > 1) multiTouch = true
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed) consumedByOther = true
            dx += change.position.x - change.previousPosition.x
            dy += change.position.y - change.previousPosition.y
            if (!change.pressed) break
        }
        if (!multiTouch && !consumedByOther && abs(dy) > distance && abs(dy) > 2 * abs(dx)) {
            onSwipe()
        }
    }
}

/**
 * The slider beside the focus point. Drag up to brighten, down to darken. Hides a few seconds
 * after the last touch unless exposure is locked.
 */
@Composable
internal fun ExposureOverlay(state: ExposureOverlayState, modifier: Modifier = Modifier) {
    val adjust = LocalExposureAdjust.current ?: return
    val point = state.point ?: return
    val lastUse = state.lastUse
    var visible by remember { androidx.compose.runtime.mutableStateOf(true) }
    LaunchedEffect(lastUse, adjust.locked) {
        visible = true
        if (!adjust.locked) {
            delay(ExposureAdjustTokens.HIDE_AFTER_MILLIS)
            visible = false
        }
    }
    Box(modifier) {
        if (adjust.locked) {
            Text(
                text = "AE/AF Lock",
                color = Color.Black,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 52.dp)
                    .background(ExposureAdjustTokens.Yellow, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
        if (!visible || adjust.range.isEmpty() || adjust.range.first == adjust.range.last) return@Box
        val density = LocalDensity.current
        val currentAdjust by rememberUpdatedState(adjust)
        var dragSteps by remember { mutableFloatStateOf(adjust.steps.toFloat()) }
        LaunchedEffect(adjust.steps) { dragSteps = adjust.steps.toFloat() }
        with(density) {
            val track = ExposureAdjustTokens.TrackHeight.toPx()
            val touch = ExposureAdjustTokens.TouchWidth.toPx()
            val gap = ExposureAdjustTokens.SideGap.toPx()
            val x = (point.x + gap - touch / 2).roundToInt()
            val y = (point.y - track / 2).roundToInt()
            Box(
                Modifier
                    .offset { IntOffset(x, y) }
                    .size(ExposureAdjustTokens.TouchWidth, ExposureAdjustTokens.TrackHeight)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = { state.touch() }
                        ) { change, amount ->
                            change.consume()
                            state.touch()
                            val a = currentAdjust
                            val span = (a.range.last - a.range.first).toFloat()
                            dragSteps = (dragSteps - amount / size.height * span)
                                .coerceIn(a.range.first.toFloat(), a.range.last.toFloat())
                            val steps = dragSteps.roundToInt()
                            if (steps != a.steps) a.onSteps(steps)
                        }
                    }
            ) {
                val color = if (adjust.locked) ExposureAdjustTokens.Yellow else Color.White
                val range = adjust.range
                val fraction = (adjust.steps - range.first).toFloat() / (range.last - range.first)
                Canvas(Modifier.size(ExposureAdjustTokens.TouchWidth, ExposureAdjustTokens.TrackHeight)) {
                    val cx = size.width / 2
                    val sunY = size.height * (1f - fraction)
                    val sun = ExposureAdjustTokens.SunSize.toPx() / 2
                    val stroke = 1.5.dp.toPx()
                    // Track, broken around the sun.
                    if (sunY - sun * 1.6f > 0f) {
                        drawLine(color, Offset(cx, 0f), Offset(cx, sunY - sun * 1.6f), stroke)
                    }
                    if (sunY + sun * 1.6f < size.height) {
                        drawLine(color, Offset(cx, sunY + sun * 1.6f), Offset(cx, size.height), stroke)
                    }
                    // Sun: a circle with rays.
                    drawCircle(color, sun * 0.5f, Offset(cx, sunY), style = Stroke(stroke))
                    for (i in 0 until 8) {
                        val a = i * PI / 4
                        val inner = sun * 0.75f
                        drawLine(
                            color,
                            Offset(cx + (cos(a) * inner).toFloat(), sunY + (sin(a) * inner).toFloat()),
                            Offset(cx + (cos(a) * sun).toFloat(), sunY + (sin(a) * sun).toFloat()),
                            stroke
                        )
                    }
                }
            }
        }
    }
}
