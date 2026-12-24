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

import android.graphics.ColorMatrixColorFilter
import android.graphics.ColorMatrix
import android.graphics.Paint
import android.graphics.Bitmap
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// FilmMaster: the Pro focus peaking and live histogram. Both read the viewfinder picture
// (Pro uses the TextureView viewfinder for this) instead of adding a camera stream.

private object AnalysisTokens {
    const val PEAKING_INTERVAL_MS = 150L
    const val HISTOGRAM_INTERVAL_MS = 250L
    const val PEAKING_MAX_SIDE = 480
    const val HISTOGRAM_MAX_SIDE = 256
    const val HISTOGRAM_BINS = 64

    /** Edges stronger than this share of the frame's edges are marked. */
    const val PEAKING_PERCENTILE = 0.93
    const val PEAKING_MIN_STRENGTH = 90
    val PeakingColor = 0xFFFF2A2A.toInt()
    val HistogramWidth = 128.dp
    val HistogramHeight = 64.dp
    val HistogramBackground = Color.Black.copy(alpha = 0.45f)
    val HistogramBars = Color.White.copy(alpha = 0.85f)
}

/** Marks in-focus (sharp) edges of the viewfinder in red. */
@Composable
internal fun FocusPeakingOverlay(modifier: Modifier = Modifier) {
    val view = LocalView.current
    var mask by remember { mutableStateOf<ImageBitmap?>(null) }
    var target by remember { mutableStateOf<Pair<IntOffset, IntSize>?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(view) {
        val location = IntArray(2)
        while (isActive) {
            val finder = findViewfinder(view)
            val frame = finder?.let { copyFrame(it, AnalysisTokens.PEAKING_MAX_SIDE) }
            if (finder != null && frame != null) {
                val result = withContext(Dispatchers.Default) { peakingMask(frame) }
                frame.recycle()
                finder.getLocationInWindow(location)
                target = IntOffset(location[0], location[1]) to IntSize(finder.width, finder.height)
                mask = result.asImageBitmap()
            }
            delay(AnalysisTokens.PEAKING_INTERVAL_MS)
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
 * While Pro Video records the flat profile, shows the viewfinder with contrast put back, so the
 * picture looks normal while the video keeps its flat look. Only the screen changes.
 */
@Composable
internal fun FlatProfileViewfinder(enabled: Boolean) {
    val view = LocalView.current
    LaunchedEffect(view, enabled) {
        var target: TextureView? = null
        try {
            while (isActive) {
                val finder = findViewfinder(view)
                if (finder !== target) {
                    target?.setLayerPaint(null)
                    target = finder
                    finder?.setLayerPaint(if (enabled) normalViewPaint else null)
                }
                delay(AnalysisTokens.PEAKING_INTERVAL_MS * 4)
            }
        } finally {
            target?.setLayerPaint(null)
        }
    }
}

/** Undoes the flat curve's lifted blacks and lowered whites: 0.09 to 0, 0.9 to 1. */
private val normalViewPaint = Paint().apply {
    val scale = 1.23f
    val offset = -0.11f * 255
    colorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, offset,
                0f, scale, 0f, 0f, offset,
                0f, 0f, scale, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
}

/** A small brightness graph of the viewfinder: shadows on the left, highlights on the right. */
@Composable
internal fun LiveHistogram(modifier: Modifier = Modifier) {
    val view = LocalView.current
    var bins by remember { mutableStateOf(IntArray(0)) }
    LaunchedEffect(view) {
        while (isActive) {
            val frame = findViewfinder(view)
                ?.let { copyFrame(it, AnalysisTokens.HISTOGRAM_MAX_SIDE) }
            if (frame != null) {
                bins = withContext(Dispatchers.Default) { luminanceHistogram(frame) }
                frame.recycle()
            }
            delay(AnalysisTokens.HISTOGRAM_INTERVAL_MS)
        }
    }
    Canvas(
        modifier
            .size(AnalysisTokens.HistogramWidth, AnalysisTokens.HistogramHeight)
            .clip(RoundedCornerShape(8.dp))
            .background(AnalysisTokens.HistogramBackground)
    ) {
        val counts = bins
        if (counts.isEmpty()) return@Canvas
        val peak = counts.max().coerceAtLeast(1).toFloat()
        val barWidth = size.width / counts.size
        counts.forEachIndexed { i, count ->
            val h = size.height * (count / peak)
            drawRect(
                AnalysisTokens.HistogramBars,
                topLeft = Offset(i * barWidth, size.height - h),
                size = Size(barWidth, h)
            )
        }
    }
}

internal fun luminance(argb: Int): Int {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return (r * 77 + g * 150 + b * 29) shr 8
}

private fun luminanceHistogram(frame: Bitmap): IntArray {
    val pixels = IntArray(frame.width * frame.height)
    frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
    val bins = IntArray(AnalysisTokens.HISTOGRAM_BINS)
    val shift = 8 - Integer.numberOfTrailingZeros(AnalysisTokens.HISTOGRAM_BINS)
    for (p in pixels) bins[luminance(p) shr shift]++
    return bins
}

/** Sobel edge strength, keeping only the strongest edges, drawn in red on transparent. */
private fun peakingMask(frame: Bitmap): Bitmap {
    val w = frame.width
    val h = frame.height
    val pixels = IntArray(w * h)
    frame.getPixels(pixels, 0, w, 0, 0, w, h)
    val luma = IntArray(w * h) { luminance(pixels[it]) }
    val strength = IntArray(w * h)
    val counts = IntArray(MAX_STRENGTH + 1)
    for (y in 1 until h - 1) {
        val row = y * w
        for (x in 1 until w - 1) {
            val i = row + x
            val gx = -luma[i - w - 1] - 2 * luma[i - 1] - luma[i + w - 1] +
                luma[i - w + 1] + 2 * luma[i + 1] + luma[i + w + 1]
            val gy = -luma[i - w - 1] - 2 * luma[i - w] - luma[i - w + 1] +
                luma[i + w - 1] + 2 * luma[i + w] + luma[i + w + 1]
            val s = minOf(MAX_STRENGTH, (abs(gx) + abs(gy)) / 2)
            strength[i] = s
            counts[s]++
        }
    }
    // The cut-off: the strength above which the top few percent of edges lie.
    var remaining = ((w * h) * (1 - AnalysisTokens.PEAKING_PERCENTILE)).toInt()
    var threshold = MAX_STRENGTH
    while (threshold > 0 && remaining > 0) {
        remaining -= counts[threshold]
        threshold--
    }
    threshold = maxOf(threshold, AnalysisTokens.PEAKING_MIN_STRENGTH)
    for (i in pixels.indices) {
        pixels[i] = if (strength[i] > threshold) AnalysisTokens.PeakingColor else 0
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

private const val MAX_STRENGTH = 1020

/** The camera viewfinder's TextureView: the largest ready one in this window. */
internal fun findViewfinder(root: View): TextureView? {
    var best: TextureView? = null
    fun visit(v: View) {
        if (v is TextureView) {
            if (v.isShown && v.isAvailable && v.width > 0 && v.height > 0 &&
                v.width * v.height > (best?.let { it.width * it.height } ?: 0)
            ) {
                best = v
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) visit(v.getChildAt(i))
        }
    }
    visit(root.rootView)
    return best
}

internal fun copyFrame(textureView: TextureView, maxSide: Int): Bitmap? {
    val scale = minOf(1f, maxSide.toFloat() / maxOf(textureView.width, textureView.height))
    return try {
        textureView.getBitmap(
            (textureView.width * scale).toInt().coerceAtLeast(1),
            (textureView.height * scale).toInt().coerceAtLeast(1)
        )
    } catch (e: RuntimeException) {
        null
    }
}
