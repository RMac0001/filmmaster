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

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.widescreen.Widescreen
import kotlinx.coroutines.delay

/** Whether Widescreen mode is on. Provided by the camera screen. */
val LocalWidescreen = staticCompositionLocalOf { false }

private object WidescreenTokens {
    val Mask = Color.Black.copy(alpha = 0.72f)
    val Line = Color.White.copy(alpha = 0.7f)
    const val HOLD_NEGATIVE_MS = 350L
    const val DEVELOP_MS = 1_900
    const val HOLD_PHOTO_MS = 700L
    const val FADE_MS = 250
}

/**
 * FilmMaster: Phase 8, Widescreen. Dims what falls outside the 65:24 strip; after a shot, the
 * photo appears in the strip as a film negative and develops into the finished picture.
 */
@Composable
internal fun WidescreenOverlay(modifier: Modifier = Modifier) {
    val framing by Widescreen.framing.collectAsState()
    val shot by Widescreen.developing.collectAsState()
    val developed = remember { Animatable(0f) }
    val shown = remember { Animatable(0f) }
    LaunchedEffect(shot) {
        if (shot == null) return@LaunchedEffect
        developed.snapTo(0f)
        shown.snapTo(1f)
        delay(WidescreenTokens.HOLD_NEGATIVE_MS)
        developed.animateTo(1f, tween(WidescreenTokens.DEVELOP_MS, easing = LinearEasing))
        delay(WidescreenTokens.HOLD_PHOTO_MS)
        shown.animateTo(0f, tween(WidescreenTokens.FADE_MS))
        Widescreen.developed()
    }
    val picture = remember(shot) { shot?.picture?.asImageBitmap() }
    Canvas(modifier) {
        val (w, h) = Widescreen.stripSize(size.width.toInt(), size.height.toInt(), framing)
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        drawRect(WidescreenTokens.Mask, size = Size(left, size.height))
        drawRect(WidescreenTokens.Mask, Offset(left + w, 0f), Size(left, size.height))
        drawRect(WidescreenTokens.Mask, Offset(left, 0f), Size(w.toFloat(), top))
        drawRect(WidescreenTokens.Mask, Offset(left, top + h), Size(w.toFloat(), top))
        drawRect(
            WidescreenTokens.Line,
            Offset(left, top),
            Size(w.toFloat(), h.toFloat()),
            style = Stroke(1.dp.toPx())
        )
        val turn = shot?.turn ?: return@Canvas
        val image = picture ?: return@Canvas
        val sideways = turn % 180 != 0
        val drawn = if (sideways) IntSize(h, w) else IntSize(w, h)
        rotate(turn.toFloat()) {
            drawImage(
                image,
                dstOffset = IntOffset(
                    ((size.width - drawn.width) / 2).toInt(),
                    ((size.height - drawn.height) / 2).toInt()
                ),
                dstSize = drawn,
                alpha = shown.value,
                colorFilter = ColorFilter.colorMatrix(developing(developed.value))
            )
        }
    }
}

/** From an orange-based color negative (0) to the finished picture (1). */
internal fun developing(progress: Float): ColorMatrix {
    // The picture turns from negative to positive, then the orange base clears.
    val p = progress * progress * (3 - 2 * progress)
    val gain = -0.75f + 1.75f * p
    fun offset(base: Float) = (1 - p) * base * 255f
    return ColorMatrix(
        floatArrayOf(
            gain, 0f, 0f, 0f, offset(1f),
            0f, gain, 0f, 0f, offset(0.72f),
            0f, 0f, gain, 0f, offset(0.5f),
            0f, 0f, 0f, 1f, 0f
        )
    )
}
