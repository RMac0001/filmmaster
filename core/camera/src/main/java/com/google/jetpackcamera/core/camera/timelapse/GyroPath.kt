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
package com.google.jetpackcamera.core.camera.timelapse

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.sqrt

private const val TAG = "TimeLapse"

/**
 * Tracks how the phone is turned, from the game rotation vector (gyro and accelerometer, no
 * compass), next to a smoothed version of the same path. Hyperlapse picks, for each output frame,
 * the camera frame that sat closest to the smoothed path: the steadiest one, between footsteps.
 * Sensor timestamps share the camera's clock (elapsed realtime) on the Pixel.
 */
internal class GyroPath(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private var thread: HandlerThread? = null

    // Ring buffer of samples, guarded by [lock].
    private val lock = Any()
    private val times = LongArray(Tokens.CAPACITY)
    private val shake = FloatArray(Tokens.CAPACITY)
    private var count = 0
    private var head = 0

    // Used only on the sensor thread.
    private val raw = FloatArray(QUAT)
    private val smooth = FloatArray(QUAT)
    private var lastTime = 0L

    val available: Boolean get() = sensor != null

    fun start() {
        val s = sensor ?: run {
            Log.w(TAG, "No rotation sensor; Hyperlapse uses stabilization only")
            return
        }
        synchronized(lock) {
            count = 0
            head = 0
        }
        lastTime = 0L
        val t = HandlerThread("HyperlapseGyro").also { it.start() }
        thread = t
        sensorManager?.registerListener(this, s, Tokens.SAMPLING_US, Handler(t.looper))
    }

    fun stop() {
        sensorManager?.unregisterListener(this)
        thread?.quitSafely()
        thread = null
    }

    /**
     * How far, in radians, the phone was from its smoothed path at [timestampNs], or null if no
     * sample is close enough in time.
     */
    fun shakeAt(timestampNs: Long): Float? = synchronized(lock) {
        var best: Float? = null
        var bestGap = Tokens.MAX_GAP_NS
        for (i in 0 until count) {
            val index = (head - 1 - i + Tokens.CAPACITY) % Tokens.CAPACITY
            val gap = abs(times[index] - timestampNs)
            if (gap < bestGap) {
                bestGap = gap
                best = shake[index]
            } else if (times[index] < timestampNs - Tokens.MAX_GAP_NS) {
                break
            }
        }
        best
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getQuaternionFromVector(raw, event.values)
        if (lastTime == 0L) {
            raw.copyInto(smooth)
        } else {
            val dtSeconds = (event.timestamp - lastTime) / NANOS_PER_SECOND.toFloat()
            val alpha = 1f - exp(-dtSeconds / Tokens.SMOOTHING_SECONDS)
            nlerp(smooth, raw, alpha)
        }
        lastTime = event.timestamp
        val angle = angleBetween(raw, smooth)
        synchronized(lock) {
            times[head] = event.timestamp
            shake[head] = angle
            head = (head + 1) % Tokens.CAPACITY
            if (count < Tokens.CAPACITY) count++
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private object Tokens {
        // About 4 s of samples at 200 Hz.
        const val CAPACITY = 800
        const val SAMPLING_US = 5_000
        const val MAX_GAP_NS = 30_000_000L
        const val SMOOTHING_SECONDS = 0.6f
    }
}

private const val QUAT = 4

/** Moves quaternion [a] toward [b] by [t] (normalized lerp, along the shorter way), in place. */
private fun nlerp(a: FloatArray, b: FloatArray, t: Float) {
    val sign = if (dot(a, b) < 0f) -1f else 1f
    var norm = 0f
    for (i in 0 until QUAT) {
        a[i] = a[i] + (sign * b[i] - a[i]) * t
        norm += a[i] * a[i]
    }
    val inv = 1f / sqrt(norm)
    for (i in 0 until QUAT) a[i] *= inv
}

private fun dot(a: FloatArray, b: FloatArray): Float =
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]

private fun angleBetween(a: FloatArray, b: FloatArray): Float =
    2f * acos(abs(dot(a, b)).coerceAtMost(1f))
