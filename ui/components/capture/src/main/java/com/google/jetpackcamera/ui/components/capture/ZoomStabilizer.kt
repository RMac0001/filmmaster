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

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.tan

/** FilmMaster: Zoom Stabilization's switch (Settings > Camera Extras). */
val LocalZoomStabilization = compositionLocalOf { true }

private object ZoomStabilizerTokens {
    /** From this zoom on, the viewfinder is steadied. */
    const val START_ZOOM = 5f

    /** How much larger the steadied viewfinder is drawn, to leave room to move. */
    const val SCALE = 1.15f

    /** The viewfinder's width in degrees at 1x, in portrait. */
    const val VIEW_DEGREES = 56.0

    /** Slow movement (a pan) is let through over this many seconds; shake isn't. */
    const val SETTLE_SECONDS = 0.6f
    const val NANOS_PER_SECOND = 1e9f
}

/** The steadying offset, in radians of turn, from the gyroscope with slow turns let through. */
private class ShakeState {
    var pitch by mutableFloatStateOf(0f)
    var yaw by mutableFloatStateOf(0f)
    private var lastNanos = 0L

    fun onGyro(x: Float, y: Float, nanos: Long) {
        if (lastNanos != 0L) {
            val dt = (nanos - lastNanos) / ZoomStabilizerTokens.NANOS_PER_SECOND
            val keep = exp(-dt / ZoomStabilizerTokens.SETTLE_SECONDS)
            pitch = (pitch + x * dt) * keep
            yaw = (yaw + y * dt) * keep
        }
        lastNanos = nanos
    }

    fun reset() {
        pitch = 0f
        yaw = 0f
        lastNanos = 0L
    }
}

/**
 * FilmMaster: Zoom Stabilization. Past [ZoomStabilizerTokens.START_ZOOM], the viewfinder is laid
 * out slightly larger and moved against small hand shakes, read from the gyroscope, so a far
 * subject stays put while you frame. It works on layout (size and position), which both the
 * SurfaceView and TextureView viewfinders follow. Photos and videos aren't changed.
 */
@Composable
fun Modifier.zoomStabilized(enabled: Boolean, zoomRatio: () -> Float): Modifier {
    val context = LocalContext.current
    val shake = remember { ShakeState() }
    val active by remember(enabled) {
        derivedStateOf { enabled && zoomRatio() >= ZoomStabilizerTokens.START_ZOOM }
    }
    val scale: State<Float> = animateFloatAsState(
        if (active) ZoomStabilizerTokens.SCALE else 1f,
        label = "zoomStabilizerScale"
    )
    DisposableEffect(active) {
        if (!active) {
            shake.reset()
            return@DisposableEffect onDispose { }
        }
        val sensors = context.getSystemService(SensorManager::class.java)
        val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                shake.onGyro(event.values[0], event.values[1], event.timestamp)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (gyro != null) sensors.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
        onDispose {
            sensors?.unregisterListener(listener)
            shake.reset()
        }
    }
    val focalPerZoom = remember {
        (1f / tan(Math.toRadians(ZoomStabilizerTokens.VIEW_DEGREES / 2)).toFloat()) / 2f
    }
    return this.layout { measurable, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val s = scale.value
        val placeable = measurable.measure(Constraints.fixed((w * s).roundToInt(), (h * s).roundToInt()))
        layout(w, h) {
            val marginX = (placeable.width - w) / 2f
            val marginY = (placeable.height - h) / 2f
            // Focal length in pixels at this zoom: a turn of θ moves the scene by f * θ.
            val f = w * focalPerZoom * zoomRatio() * s
            // Turning left (yaw > 0) moves the scene right, so move the picture left; tilting up
            // (pitch > 0) moves it down, so move the picture up.
            val dx = (-f * shake.yaw).coerceIn(-marginX, marginX)
            val dy = (-f * shake.pitch).coerceIn(-marginY, marginY)
            placeable.place((-marginX + dx).roundToInt(), (-marginY + dy).roundToInt())
        }
    }
}
