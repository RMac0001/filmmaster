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
package com.google.jetpackcamera.feature.preview.smart

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import com.google.jetpackcamera.feature.preview.pro.luminance
import com.google.jetpackcamera.ui.components.capture.copyFrame
import com.google.jetpackcamera.ui.components.capture.findViewfinder
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// FilmMaster: Phase 8, the dirty lens warning (Settings > Camera Extras). A smudge scatters
// light: edges go soft and blacks turn gray. A picture that stays that way is reported.

private object DirtyLensTokens {
    const val INTERVAL_MS = 700L
    const val MAX_SIDE = 480

    /** Readings in a row, about 6 s, so a passing blur or refocus isn't reported. */
    const val STEADY_READINGS = 9
    const val QUIET_AFTER_DISMISS_MS = 120_000L

    /** Shapes must be at least this strong for softness to mean anything (not a blank wall). */
    const val MIN_SHAPES = 28f

    /** Fine edges weaker than this share of the shapes: soft. */
    const val SOFT = 0.22f

    /** With gray blacks (haze), this share is already suspicious. */
    const val HAZY = 0.34f
    const val HAZE_BLACK = 48
    const val CELL = 8
}

/** [shapes]: contrast between 8-pixel cells; [edges]: contrast between neighbor pixels. */
internal data class LensReading(val shapes: Float, val edges: Float, val black: Int) {
    val looksDirty: Boolean
        get() = shapes >= DirtyLensTokens.MIN_SHAPES &&
            edges < shapes * (
                if (black >= DirtyLensTokens.HAZE_BLACK) DirtyLensTokens.HAZY else DirtyLensTokens.SOFT
                )
}

internal fun readLens(pixels: IntArray, width: Int): LensReading {
    val height = pixels.size / width
    val luma = IntArray(pixels.size) { luminance(pixels[it]) }
    val histogram = IntArray(256)
    luma.forEach { histogram[it]++ }
    var left = pixels.size / 100
    val black = histogram.indices.first { left -= histogram[it]; left < 0 }

    val cell = DirtyLensTokens.CELL
    val cols = width / cell
    val rows = height / cell
    val small = IntArray(cols * rows)
    for (y in 0 until rows * cell) {
        for (x in 0 until cols * cell) small[y / cell * cols + x / cell] += luma[y * width + x]
    }
    for (i in small.indices) small[i] /= cell * cell
    return LensReading(
        shapes = strongest(small, cols),
        edges = strongest(luma, width),
        black = black
    )
}

/** The average of the strongest 2% of steps between neighbors. */
private fun strongest(values: IntArray, width: Int): Float {
    val counts = IntArray(511)
    var total = 0
    for (i in width until values.size) {
        if (i % width == 0) continue
        counts[abs(values[i] - values[i - 1]) + abs(values[i] - values[i - width])]++
        total++
    }
    val wanted = (total / 50).coerceAtLeast(1)
    var taken = 0
    var sum = 0L
    for (step in counts.indices.reversed()) {
        val n = minOf(counts[step], wanted - taken)
        sum += n.toLong() * step
        taken += n
        if (taken == wanted) break
    }
    return sum.toFloat() / wanted
}

/** Shows "Wipe the Lens?" when the viewfinder stays hazy or soft. */
@Composable
internal fun DirtyLensWarning(enabled: Boolean, modifier: Modifier = Modifier) {
    val view = LocalView.current
    var dirty by remember { mutableStateOf(false) }
    var quietUntil by remember { mutableLongStateOf(0L) }
    LaunchedEffect(enabled) {
        dirty = false
        var streak = 0
        while (enabled) {
            delay(DirtyLensTokens.INTERVAL_MS)
            val frame = findViewfinder(view)?.let { copyFrame(it, DirtyLensTokens.MAX_SIDE) }
                ?: continue
            val reading = withContext(Dispatchers.Default) {
                val pixels = IntArray(frame.width * frame.height)
                frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                readLens(pixels, frame.width).also { frame.recycle() }
            }
            streak = if (reading.looksDirty) streak + 1 else 0
            dirty = streak >= DirtyLensTokens.STEADY_READINGS &&
                SystemClock.elapsedRealtime() > quietUntil
        }
    }
    val dismiss = {
        dirty = false
        quietUntil = SystemClock.elapsedRealtime() + DirtyLensTokens.QUIET_AFTER_DISMISS_MS
    }
    SuggestionChip(
        visible = enabled && dirty,
        label = "Wipe the Lens?",
        onAccept = dismiss,
        onDismiss = dismiss,
        modifier = modifier
    )
}
