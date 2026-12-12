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

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.MediaActionSound
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// FilmMaster: Phase 1 camera-screen extras: self-timer, level, shutter sound and haptics.

private object CaptureExtrasTokens {
    val Yellow = Color(0xFFFFD600)
    val ButtonSize: Dp = 40.dp
    val IconSize: Dp = 22.dp
    val OnBackground = Color.White.copy(alpha = 0.25f)
    val IconOff = Color.White.copy(alpha = 0.6f)
    val CountdownSize = 120.sp
    val LevelHalfLength: Dp = 60.dp
    val LevelGap: Dp = 12.dp
    val LevelStroke: Dp = 2.dp
    const val LEVEL_TOLERANCE_DEGREES = 1f
    const val FLAT_GRAVITY_RATIO = 0.8f
    const val TICK_MILLIS = 1000L
    val TimerChoices = listOf(0, 3, 10)
}

/** Shutter sound and haptics switches from Settings > Camera Extras. */
data class ShutterFeedbackPrefs(val sound: Boolean = true, val haptics: Boolean = true)

val LocalShutterFeedbackPrefs = staticCompositionLocalOf { ShutterFeedbackPrefs() }

/** Self-timer: the chosen delay and the running countdown. Shared by the camera screen. */
@Stable
class CaptureTimerState {
    /** 0 (off), 3 or 10 seconds. */
    var seconds by mutableIntStateOf(0)
        private set

    /** Seconds left while counting down; 0 when not counting. */
    var remaining by mutableIntStateOf(0)
        private set

    private var job: Job? = null

    fun cycle() {
        val choices = CaptureExtrasTokens.TimerChoices
        seconds = choices[(choices.indexOf(seconds) + 1) % choices.size]
    }

    /**
     * Runs [action] after the countdown, or at once when the timer is off. Calling it during a
     * countdown cancels the countdown instead.
     */
    fun start(scope: CoroutineScope, onTick: () -> Unit, action: () -> Unit) {
        if (job?.isActive == true) {
            job?.cancel()
            remaining = 0
            return
        }
        if (seconds == 0) {
            action()
            return
        }
        job = scope.launch {
            try {
                for (left in seconds downTo 1) {
                    remaining = left
                    onTick()
                    delay(CaptureExtrasTokens.TICK_MILLIS)
                }
            } finally {
                remaining = 0
            }
            action()
        }
    }
}

val LocalCaptureTimer = staticCompositionLocalOf { CaptureTimerState() }

/** Plays the shutter click and vibrates, following [ShutterFeedbackPrefs]. */
internal class ShutterFeedback(private val view: View) {
    var prefs = ShutterFeedbackPrefs()
    private val sound = MediaActionSound().apply {
        load(MediaActionSound.SHUTTER_CLICK)
        load(MediaActionSound.START_VIDEO_RECORDING)
        load(MediaActionSound.STOP_VIDEO_RECORDING)
        load(MediaActionSound.FOCUS_COMPLETE)
    }

    fun photo() = play(MediaActionSound.SHUTTER_CLICK)
    fun videoStart() = play(MediaActionSound.START_VIDEO_RECORDING)
    fun videoStop() = play(MediaActionSound.STOP_VIDEO_RECORDING)
    fun tick() {
        if (prefs.sound) sound.play(MediaActionSound.FOCUS_COMPLETE)
    }

    private fun play(id: Int) {
        if (prefs.sound) sound.play(id)
        if (prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    fun release() = sound.release()
}

@Composable
internal fun rememberShutterFeedback(): ShutterFeedback {
    val view = LocalView.current
    val feedback = remember(view) { ShutterFeedback(view) }
    feedback.prefs = LocalShutterFeedbackPrefs.current
    DisposableEffect(feedback) { onDispose { feedback.release() } }
    return feedback
}

/** Top-bar button that cycles the timer Off, 3 s, 10 s. */
@Composable
fun CaptureTimerButton(state: CaptureTimerState, modifier: Modifier = Modifier) {
    val on = state.seconds > 0
    IconButton(
        onClick = state::cycle,
        modifier = modifier
            .size(CaptureExtrasTokens.ButtonSize)
            .clip(CircleShape)
            .then(
                if (on) {
                    Modifier.background(CaptureExtrasTokens.OnBackground, CircleShape)
                } else {
                    Modifier
                }
            )
            .semantics {
                contentDescription = if (on) "Timer ${state.seconds} seconds" else "Timer off"
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            val color = if (on) Color.White else CaptureExtrasTokens.IconOff
            Canvas(Modifier.size(CaptureExtrasTokens.IconSize)) {
                val stroke = 1.5.dp.toPx()
                val r = size.minDimension / 2 - stroke
                drawCircle(color, r, center, style = Stroke(stroke))
                if (!on) {
                    drawLine(color, center, Offset(center.x, center.y - r * 0.6f), stroke)
                    drawLine(color, center, Offset(center.x + r * 0.45f, center.y), stroke)
                }
            }
            if (on) {
                Text(
                    text = "${state.seconds}",
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/** Big countdown number over the viewfinder while the timer runs. */
@Composable
internal fun CaptureCountdown(modifier: Modifier = Modifier) {
    val remaining = LocalCaptureTimer.current.remaining
    AnimatedContent(
        targetState = remaining,
        transitionSpec = { (fadeIn() + scaleIn(initialScale = 1.4f)) togetherWith fadeOut() },
        modifier = modifier,
        label = "countdown"
    ) { left ->
        if (left > 0) {
            Text(
                text = "$left",
                color = Color.White,
                fontSize = CaptureExtrasTokens.CountdownSize,
                fontWeight = FontWeight.Light
            )
        }
    }
}

/**
 * Level: a line through the middle of the viewfinder that stays parallel to the horizon, between
 * two fixed marks. It turns yellow and joins the marks when the phone is level. Hidden when the
 * phone lies flat.
 */
@Composable
internal fun LevelIndicator(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var tilt by remember { mutableFloatStateOf(0f) }
    var flat by remember { mutableStateOf(true) }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val (x, y, z) = Triple(event.values[0], event.values[1], event.values[2])
                val total = sqrt(x * x + y * y + z * z)
                flat = total == 0f ||
                    abs(z) / total > CaptureExtrasTokens.FLAT_GRAVITY_RATIO
                // Angle of gravity in the screen plane; 0 when upright in portrait.
                val angle = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
                // Distance from the nearest upright or sideways position.
                tilt = angle - (angle / 90f).roundToInt() * 90f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { manager.unregisterListener(listener) }
    }
    if (flat) return
    val level = abs(tilt) < CaptureExtrasTokens.LEVEL_TOLERANCE_DEGREES
    val color = if (level) CaptureExtrasTokens.Yellow else Color.White
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(CaptureExtrasTokens.LevelHalfLength * 2 + 48.dp, 48.dp)) {
            val half = CaptureExtrasTokens.LevelHalfLength.toPx()
            val gap = CaptureExtrasTokens.LevelGap.toPx()
            val stroke = CaptureExtrasTokens.LevelStroke.toPx()
            // Fixed marks on both sides.
            drawLine(color, Offset(center.x - half - gap - 24.dp.toPx(), center.y),
                Offset(center.x - half - gap, center.y), stroke)
            drawLine(color, Offset(center.x + half + gap, center.y),
                Offset(center.x + half + gap + 24.dp.toPx(), center.y), stroke)
        }
        Canvas(
            Modifier
                .size(CaptureExtrasTokens.LevelHalfLength * 2, 48.dp)
                .rotate(if (level) 0f else tilt)
        ) {
            drawLine(
                color,
                Offset(0f, center.y),
                Offset(size.width, center.y),
                CaptureExtrasTokens.LevelStroke.toPx()
            )
        }
    }
}
