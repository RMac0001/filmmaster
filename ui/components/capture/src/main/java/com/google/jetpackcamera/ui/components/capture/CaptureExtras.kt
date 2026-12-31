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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.jetpackcamera.ui.uistate.capture.CaptureButtonUiState
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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

    /** Palm timer: raising a hand presses the shutter, which then counts down [seconds]. */
    var palm by mutableStateOf(false)
        private set

    /** Seconds left while counting down; 0 when not counting. */
    var remaining by mutableIntStateOf(0)
        private set

    /** Phase 8, repeat timer: photos per press, with the countdown before each. 1 is off. */
    var repeat by mutableIntStateOf(1)
        private set

    /** The photo being counted down to, from 1; 0 when not repeating. */
    var shot by mutableIntStateOf(0)
        private set

    private var job: Job? = null

    /** Sets the photos per press; repeating needs a countdown, so it turns on the 3 s timer. */
    fun selectRepeat(photos: Int) {
        repeat = photos.coerceAtLeast(1)
        if (repeat > 1 && seconds == 0) seconds = CaptureExtrasTokens.TimerChoices[1]
    }

    /** Stops a countdown and the photos still to come. */
    fun cancel() {
        job?.cancel()
    }

    fun cycle() {
        val choices = CaptureExtrasTokens.TimerChoices
        seconds = choices[(choices.indexOf(seconds) + 1) % choices.size]
        palm = false
    }

    /** Sets the delay to one of 0, 3 or 10 seconds. */
    fun select(delaySeconds: Int) {
        if (delaySeconds in CaptureExtrasTokens.TimerChoices) {
            seconds = delaySeconds
            palm = false
            if (seconds == 0) repeat = 1
        }
    }

    /** Turns on the palm timer, with a 3 s countdown after the hand is seen. */
    fun selectPalm() {
        palm = true
        seconds = PALM_COUNTDOWN_SECONDS
    }

    /**
     * Runs [action] after the countdown, or at once when the timer is off. Calling it during a
     * countdown cancels the countdown instead. With [repeats], runs the countdown and [action]
     * [repeat] times. After a countdown, [awaitReady] holds [action] until it can run.
     */
    fun start(
        scope: CoroutineScope,
        onTick: () -> Unit,
        repeats: Boolean = false,
        awaitReady: suspend () -> Unit = {},
        action: () -> Unit
    ) {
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
            val shots = if (repeats) repeat else 1
            try {
                for (n in 1..shots) {
                    if (shots > 1) shot = n
                    for (left in seconds downTo 1) {
                        remaining = left
                        onTick()
                        delay(CaptureExtrasTokens.TICK_MILLIS)
                    }
                    remaining = 0
                    awaitReady()
                    action()
                }
            } finally {
                remaining = 0
                shot = 0
            }
        }
    }
}

val LocalCaptureTimer = staticCompositionLocalOf { CaptureTimerState() }

private const val PALM_COUNTDOWN_SECONDS = 3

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

/** A round top-bar button, filled in while [on]. */
@Composable
private fun ToggleIcon(
    on: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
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
            .semantics { contentDescription = description },
        content = icon
    )
}

/** Top-bar button that cycles the timer Off, 3 s, 10 s. */
@Composable
fun CaptureTimerButton(state: CaptureTimerState, modifier: Modifier = Modifier) {
    val on = state.seconds > 0
    ToggleIcon(
        on = on,
        description = if (on) "Timer ${state.seconds} seconds" else "Timer off",
        onClick = state::cycle,
        modifier = modifier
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
    val timer = LocalCaptureTimer.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedContent(
            targetState = timer.remaining,
            transitionSpec = { (fadeIn() + scaleIn(initialScale = 1.4f)) togetherWith fadeOut() },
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
        // FilmMaster: the repeat timer's place in the set.
        if (timer.shot > 0) {
            Text(
                text = "Photo ${timer.shot} of ${timer.repeat}",
                color = Color.White,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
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

/** Burst: when on, holding the shutter in Photo takes photos until release instead of video. */
@Stable
class BurstState {
    var enabled by mutableStateOf(false)
        private set

    /** Photos taken in the current or last burst. */
    var count by mutableIntStateOf(0)
        private set

    var running by mutableStateOf(false)
        private set

    private var job: Job? = null

    fun toggle() {
        enabled = !enabled
    }

    fun set(on: Boolean) {
        enabled = on
    }

    /**
     * Calls [shoot] until [stop]. The camera ignores a photo asked for while it is full, so each
     * one waits for [awaitReady] first, and only photos the camera can take are counted.
     */
    fun start(scope: CoroutineScope, awaitReady: suspend () -> Unit, shoot: () -> Unit) {
        if (job?.isActive == true) return
        count = 0
        running = true
        job = scope.launch {
            try {
                while (count < BURST_MAX_PHOTOS) {
                    awaitReady()
                    shoot()
                    count++
                    delay(BURST_INTERVAL_MILLIS)
                }
            } finally {
                running = false
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        running = false
    }

    private companion object {
        const val BURST_INTERVAL_MILLIS = 250L
        const val BURST_MAX_PHOTOS = 60
    }
}

val LocalBurst = staticCompositionLocalOf { BurstState() }

/** Waits until the shutter button can take a photo: the camera is running and has a free place. */
internal suspend fun State<CaptureButtonUiState>.awaitFreePlace() {
    snapshotFlow { value.let { it is CaptureButtonUiState.Enabled.Idle && it.isEnabled } }
        .first { it }
}

/**
 * Presses (true) and releases (false) from the floating shutter, handled by the shutter button
 * like a volume key. Null when the floating shutter is off.
 */
val LocalFloatingShutter = staticCompositionLocalOf<MutableSharedFlow<Boolean>?> { null }

/**
 * FilmMaster: presses (true) and releases (false) from hands-free shutters (the palm timer,
 * voice commands), handled by the shutter button like a volume key.
 */
val LocalRemoteShutter = staticCompositionLocalOf<MutableSharedFlow<Boolean>?> { null }

/** Top-bar button that turns burst on and off. */
@Composable
fun BurstButton(state: BurstState, modifier: Modifier = Modifier) {
    val on = state.enabled
    ToggleIcon(
        on = on,
        description = if (on) "Burst on" else "Burst off",
        onClick = state::toggle,
        modifier = modifier
    ) {
        val color = if (on) Color.White else CaptureExtrasTokens.IconOff
        Canvas(Modifier.size(CaptureExtrasTokens.IconSize)) {
            val stroke = 1.5.dp.toPx()
            val w = size.width * 0.62f
            val h = size.height * 0.62f
            // Three stacked frames.
            for (i in 0..2) {
                val d = i * size.width * 0.17f
                drawRect(
                    color,
                    topLeft = Offset(d, size.height - h - d),
                    size = androidx.compose.ui.geometry.Size(w, h),
                    style = Stroke(stroke)
                )
            }
        }
    }
}

/** Photo count while a burst runs. */
@Composable
internal fun BurstCounter(modifier: Modifier = Modifier) {
    val burst = LocalBurst.current
    if (!burst.running || burst.count == 0) return
    Text(
        text = "${burst.count}",
        color = Color.White,
        fontSize = 56.sp,
        fontWeight = FontWeight.Light,
        modifier = modifier
    )
}

/**
 * A second shutter button that can be dragged anywhere on the screen. A tap takes a photo (or
 * whatever a tap on the main shutter does), holding acts like holding the main shutter, and
 * dragging moves it.
 */
@Composable
fun FloatingShutter(modifier: Modifier = Modifier) {
    val events = LocalFloatingShutter.current ?: return
    val config = androidx.compose.ui.platform.LocalViewConfiguration.current
    var offset by remember { mutableStateOf(Offset.Unspecified) }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val sizePx = with(androidx.compose.ui.platform.LocalDensity.current) {
            FloatingShutterSize.toPx()
        }
        val maxX = constraints.maxWidth - sizePx
        val maxY = constraints.maxHeight - sizePx
        if (offset == Offset.Unspecified) offset = Offset(maxX - sizePx * 0.4f, maxY * 0.45f)
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                .size(FloatingShutterSize)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var moved = 0f
                        // Wait for a release, a drag, or a long hold.
                        val outcome = withTimeoutOrNull(config.longPressTimeoutMillis) {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.first { it.id == down.id }
                                if (!change.pressed) return@withTimeoutOrNull "tap"
                                moved += (change.position - change.previousPosition).getDistance()
                                if (moved > config.touchSlop) return@withTimeoutOrNull "drag"
                            }
                            @Suppress("UNREACHABLE_CODE")
                            "tap"
                        } ?: "hold"
                        when (outcome) {
                            "tap" -> {
                                events.tryEmit(true)
                                events.tryEmit(false)
                            }
                            "hold" -> {
                                events.tryEmit(true)
                                while (awaitPointerEvent().changes.any { it.pressed }) Unit
                                events.tryEmit(false)
                            }
                            else -> while (true) {
                                val change = awaitPointerEvent().changes
                                    .firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                                offset = Offset(
                                    (offset.x + change.position.x - change.previousPosition.x)
                                        .coerceIn(0f, maxX),
                                    (offset.y + change.position.y - change.previousPosition.y)
                                        .coerceIn(0f, maxY)
                                )
                            }
                        }
                    }
                }
        ) {
            Canvas(Modifier.size(FloatingShutterSize)) {
                drawCircle(Color.Black.copy(alpha = 0.25f))
                drawCircle(Color.White, radius = size.minDimension / 2 - 2.dp.toPx(),
                    style = Stroke(3.dp.toPx()))
                drawCircle(Color.White.copy(alpha = 0.85f), radius = size.minDimension / 2 - 8.dp.toPx())
            }
        }
    }
}

private val FloatingShutterSize: Dp = 64.dp

/**
 * Whether the shutter (or a volume key or the floating shutter) is held. The viewfinder lies
 * under the shutter, so it checks this to keep a held shutter from also locking AE/AF.
 */
internal object ShutterTouch {
    @Volatile
    var held: Boolean = false
}
