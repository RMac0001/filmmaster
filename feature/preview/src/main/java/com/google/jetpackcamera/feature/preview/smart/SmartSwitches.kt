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

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.model.CaptureReadout
import com.google.jetpackcamera.model.ManualWhiteBalance
import com.google.jetpackcamera.ui.components.capture.copyFrame
import com.google.jetpackcamera.ui.components.capture.findViewfinder
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// FilmMaster: Phase 5 step 1. Night auto-switch (a Night chip in a dark scene), Macro (the
// ultrawide lens takes over when the subject is closer than the main lens can focus) and
// Underwater (live color correction through the white balance gains).

internal object SmartTokens {
    /** ISO x shutter seconds at or above which the scene counts as dark (about 3 lux). */
    const val DARK_LIGHT_VALUE = 120f

    /** ...and below which it counts as lit again. */
    const val LIT_LIGHT_VALUE = 50f

    const val NIGHT_STEADY_MS = 1_500L

    /** The main lens counts as stuck at its closest focus above this share of its minimum. */
    const val MACRO_ENTER_SHARE = 0.97f

    /** Back to the main lens when the ultrawide focuses farther than this (4 D = 25 cm). */
    const val MACRO_EXIT_DIOPTERS = 4f

    /** After the Macro chip is tapped, Macro waits until the main lens focuses this far out. */
    const val MACRO_RESET_SHARE = 0.75f
    const val MACRO_ENTER_MS = 1_000L
    const val MACRO_EXIT_MS = 1_500L

    /** Macro works from 0.95x to this zoom, where the phone still uses the main lens. */
    const val MACRO_MAX_ZOOM = 2f

    const val UNDERWATER_INTERVAL_MS = 500L
    const val UNDERWATER_FRAME_SIDE = 160

    /** How far each update moves the gains toward neutral (1 = all the way). */
    const val UNDERWATER_STEP = 0.5
    const val UNDERWATER_RED_MAX = 8f
    const val UNDERWATER_BLUE_MIN = 0.6f
    const val UNDERWATER_BLUE_MAX = 4f
    const val UNDERWATER_START_RED = 2.5f
    const val UNDERWATER_START_BLUE = 1.2f

    val ChipShape = RoundedCornerShape(50)
    val ChipOn = Color(0xFFFFD600)
}

/** ISO x shutter seconds: higher means a darker scene. Null if the camera hasn't said yet. */
internal fun CaptureReadout.lightValue(): Float? {
    val iso = iso ?: return null
    val nanos = exposureTimeNanos ?: return null
    return iso * (nanos / 1e9f)
}

/**
 * A white suggestion chip centered low on the viewfinder: [label] runs [onAccept], the ✕
 * dismisses it. Pixel-style, like Scan document.
 */
@Composable
internal fun SuggestionChip(
    visible: Boolean,
    label: String,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center).padding(top = 160.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .clip(SmartTokens.ChipShape)
                    .background(Color.White)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(
                    label,
                    color = Color.Black,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable(onClick = onAccept)
                )
                Text(
                    "✕",
                    color = Color.DarkGray,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable(onClick = onDismiss)
                )
            }
        }
    }
}

/** The yellow Macro chip at the top while the ultrawide is doing close-up focus; tap to stop. */
@Composable
internal fun MacroChip(active: Boolean, onTurnOff: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = active,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp)
        ) {
            Text(
                "✿ Macro",
                color = Color.Black,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .clip(SmartTokens.ChipShape)
                    .background(SmartTokens.ChipOn)
                    .clickable(onClick = onTurnOff)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
    }
}

/**
 * Underwater color: a few times a second, measures the viewfinder's average color and moves
 * the camera's red and blue gains toward neutral (gray world), so the blue-green cast of water
 * is taken out of the viewfinder, photos and videos alike. Starts from the camera's own auto
 * white balance gains in [startReadout].
 */
@Composable
internal fun UnderwaterColor(
    enabled: Boolean,
    startReadout: CaptureReadout?,
    onGains: (ManualWhiteBalance.Gains) -> Unit
) {
    if (!enabled) return
    val view = LocalView.current
    val currentOnGains by rememberUpdatedState(onGains)
    val start = remember {
        ManualWhiteBalance.Gains(
            (startReadout?.redGain ?: SmartTokens.UNDERWATER_START_RED)
                .coerceIn(1f, SmartTokens.UNDERWATER_RED_MAX),
            (startReadout?.blueGain ?: SmartTokens.UNDERWATER_START_BLUE)
                .coerceIn(SmartTokens.UNDERWATER_BLUE_MIN, SmartTokens.UNDERWATER_BLUE_MAX)
        )
    }
    var gains by remember { mutableStateOf(start) }
    LaunchedEffect(Unit) {
        currentOnGains(gains)
        while (true) {
            delay(SmartTokens.UNDERWATER_INTERVAL_MS)
            val frame = findViewfinder(view)
                ?.let { copyFrame(it, SmartTokens.UNDERWATER_FRAME_SIDE) } ?: continue
            val next = withContext(Dispatchers.Default) {
                val means = averageColor(frame)
                frame.recycle()
                means?.let { nextGains(gains, it) }
            } ?: continue
            if (next != gains) {
                gains = next
                currentOnGains(next)
            }
        }
    }
}

/** Average red, green and blue of [frame], leaving out near-black and clipped pixels. */
private fun averageColor(frame: Bitmap): Triple<Double, Double, Double>? {
    val pixels = IntArray(frame.width * frame.height)
    frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
    var r = 0.0
    var g = 0.0
    var b = 0.0
    var n = 0
    for (p in pixels) {
        val pr = AndroidColor.red(p)
        val pg = AndroidColor.green(p)
        val pb = AndroidColor.blue(p)
        val max = maxOf(pr, pg, pb)
        if (max < MIN_LEVEL || max > MAX_LEVEL) continue
        r += pr
        g += pg
        b += pb
        n++
    }
    if (n < pixels.size / MIN_SHARE_DIVISOR) return null
    return Triple(r / n, g / n, b / n)
}

/**
 * The viewfinder is roughly gamma-2.2 encoded, so the linear correction is the encoded ratio
 * raised to 2.2; each update moves only part of the way, to stay smooth.
 */
private fun nextGains(
    current: ManualWhiteBalance.Gains,
    means: Triple<Double, Double, Double>
): ManualWhiteBalance.Gains {
    val (r, g, b) = means
    if (r <= 0 || b <= 0) return current
    val redFix = (g / r).pow(GAMMA * SmartTokens.UNDERWATER_STEP)
    val blueFix = (g / b).pow(GAMMA * SmartTokens.UNDERWATER_STEP)
    val red = (current.red * redFix).toFloat().coerceIn(1f, SmartTokens.UNDERWATER_RED_MAX)
    val blue = (current.blue * blueFix).toFloat()
        .coerceIn(SmartTokens.UNDERWATER_BLUE_MIN, SmartTokens.UNDERWATER_BLUE_MAX)
    // Small changes aren't worth a new camera request.
    return if (kotlin.math.abs(red - current.red) < MIN_CHANGE &&
        kotlin.math.abs(blue - current.blue) < MIN_CHANGE
    ) {
        current
    } else {
        ManualWhiteBalance.Gains(red, blue)
    }
}

private const val GAMMA = 2.2
private const val MIN_LEVEL = 12
private const val MAX_LEVEL = 250
private const val MIN_SHARE_DIVISOR = 4
private const val MIN_CHANGE = 0.02f
