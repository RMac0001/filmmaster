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
package com.google.jetpackcamera.feature.preview.pro

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.ui.components.capture.copyFrame
import com.google.jetpackcamera.ui.components.capture.findViewfinder
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// FilmMaster: Phase 8 exposure aids: zebra stripes and the waveform and RGB parade scopes. Like
// focus peaking, they read the viewfinder picture instead of adding a camera stream.

/** Zebra stripes cover everything at least this bright, in percent of white. */
internal enum class Zebra(val label: String, val percent: Int) {
    OFF("Off", 0),
    SKIN("70%", 70),
    CLIPPED("95%", 95)
}

internal enum class Scope(val label: String) {
    OFF("Off"),
    WAVEFORM("Waveform"),
    RGB_PARADE("RGB Parade")
}

private object ScopeTokens {
    const val ZEBRA_INTERVAL_MS = 100L
    const val ZEBRA_MAX_SIDE = 480

    /** Stripe width in mask pixels. */
    const val STRIPE = 4
    const val SCOPE_INTERVAL_MS = 120L
    const val SCOPE_MAX_SIDE = 320
    const val LEVELS = 128
    val ScopeHeight = 110.dp
    val Background = Color.Black.copy(alpha = 0.8f)
    val GridLine = Color.White.copy(alpha = 0.2f)
    const val STRIPE_LIGHT = 0xD9FFFFFF.toInt()
    const val STRIPE_DARK = 0xD9000000.toInt()
}

/** Moving diagonal stripes over the parts of the viewfinder at [zebra]'s brightness or above. */
@Composable
internal fun ZebraOverlay(zebra: Zebra, modifier: Modifier = Modifier) {
    val view = LocalView.current
    var mask by remember { mutableStateOf<ImageBitmap?>(null) }
    var target by remember { mutableStateOf<Pair<IntOffset, IntSize>?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(view, zebra) {
        val location = IntArray(2)
        var phase = 0
        while (isActive) {
            val finder = findViewfinder(view)
            val frame = finder?.let { copyFrame(it, ScopeTokens.ZEBRA_MAX_SIDE) }
            if (finder != null && frame != null) {
                val step = phase++
                val stripes = withContext(Dispatchers.Default) {
                    val pixels = frame.pixels()
                    zebraMask(pixels, frame.width, zebra.percent, step)
                    Bitmap.createBitmap(
                        pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888
                    )
                }
                frame.recycle()
                finder.getLocationInWindow(location)
                target = IntOffset(location[0], location[1]) to IntSize(finder.width, finder.height)
                mask = stripes.asImageBitmap()
            }
            delay(ScopeTokens.ZEBRA_INTERVAL_MS)
        }
    }
    Canvas(modifier.onGloballyPositioned { origin = it.positionInWindow() }) {
        val image = mask ?: return@Canvas
        val (offset, size) = target ?: return@Canvas
        drawImage(
            image,
            dstOffset = IntOffset(offset.x - origin.x.toInt(), offset.y - origin.y.toInt()),
            dstSize = size
        )
    }
}

/**
 * The waveform (brightness) or RGB parade (red, green and blue side by side): left to right
 * follows the picture, and height is brightness, with lines at 0, 25, 50, 75 and 100%.
 */
@Composable
internal fun ScopeView(scope: Scope, modifier: Modifier = Modifier) {
    val view = LocalView.current
    var trace by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(view, scope) {
        while (isActive) {
            val frame = findViewfinder(view)?.let { copyFrame(it, ScopeTokens.SCOPE_MAX_SIDE) }
            if (frame != null) {
                trace = withContext(Dispatchers.Default) {
                    val parade = scope == Scope.RGB_PARADE
                    val pixels = scopeTrace(frame.pixels(), frame.width, parade)
                    val width = if (parade) frame.width * 3 else frame.width
                    Bitmap.createBitmap(
                        pixels, width, ScopeTokens.LEVELS, Bitmap.Config.ARGB_8888
                    ).asImageBitmap()
                }
                frame.recycle()
            }
            delay(ScopeTokens.SCOPE_INTERVAL_MS)
        }
    }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(ScopeTokens.ScopeHeight)
            .clip(RoundedCornerShape(8.dp))
            .background(ScopeTokens.Background)
            .semantics { contentDescription = scope.label }
    ) {
        for (i in 0..4) {
            val y = (size.height - 1) * i / 4f
            drawLine(ScopeTokens.GridLine, Offset(0f, y), Offset(size.width, y))
        }
        trace?.let {
            drawImage(
                it,
                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                filterQuality = FilterQuality.Low
            )
        }
    }
}

private fun Bitmap.pixels() = IntArray(width * height).also {
    getPixels(it, 0, width, 0, 0, width, height)
}

/** Turns [pixels] into stripes where they are at least [percent] bright, clear elsewhere. */
internal fun zebraMask(pixels: IntArray, width: Int, percent: Int, phase: Int) {
    val threshold = percent * 255 / 100
    val period = ScopeTokens.STRIPE * 2
    for (i in pixels.indices) {
        pixels[i] = if (luminance(pixels[i]) < threshold) {
            0
        } else if ((i % width + i / width + phase) % period < ScopeTokens.STRIPE) {
            ScopeTokens.STRIPE_LIGHT
        } else {
            ScopeTokens.STRIPE_DARK
        }
    }
}

/**
 * The scope's picture, [ScopeTokens.LEVELS] high: each column counts how many of that picture
 * column's pixels have each brightness. The parade is three of them, red, green and blue.
 */
internal fun scopeTrace(pixels: IntArray, width: Int, parade: Boolean): IntArray {
    val levels = ScopeTokens.LEVELS
    val height = pixels.size / width
    val shifts = if (parade) listOf(16, 8, 0) else listOf(-1)
    val outWidth = width * shifts.size
    val counts = IntArray(outWidth * levels)
    shifts.forEachIndexed { part, shift ->
        for (i in pixels.indices) {
            val value = if (shift < 0) luminance(pixels[i]) else (pixels[i] shr shift) and 0xFF
            val row = levels - 1 - value * levels / 256
            counts[row * outWidth + part * width + i % width]++
        }
    }
    // A square root keeps thin traces visible beside large even areas.
    val full = height * 0.12f
    for (i in counts.indices) {
        if (counts[i] == 0) continue
        val alpha = (60 + 195 * sqrt((counts[i] / full).coerceAtMost(1f))).toInt()
        val color = when {
            !parade -> 0xFFFFFF
            i % outWidth < width -> 0xFF5A5A
            i % outWidth < width * 2 -> 0x5AFF6E
            else -> 0x6E9BFF
        }
        counts[i] = (alpha shl 24) or color
    }
    return counts
}
