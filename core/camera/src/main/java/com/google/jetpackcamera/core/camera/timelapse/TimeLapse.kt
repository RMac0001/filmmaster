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

import com.google.jetpackcamera.model.TimeLapseStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Time Lapse's fixed speeds. [TIME_LAPSE_AUTO] speeds up the longer you record. */
const val TIME_LAPSE_AUTO = 0
val TIME_LAPSE_SPEEDS: List<Int> = listOf(TIME_LAPSE_AUTO, 5, 10, 30, 120)

/** Night and Star Trails shutter times in milliseconds; [TIME_LAPSE_AUTO] meters the scene. */
val NIGHT_SHUTTERS_MILLIS: List<Int> =
    listOf(TIME_LAPSE_AUTO, 1_000, 2_000, 4_000, 8_000, 16_000)

/** Night and Star Trails: long exposures, 4K, every frame kept. */
internal val TimeLapseStyle.isNight: Boolean
    get() = this == TimeLapseStyle.NIGHT || this == TimeLapseStyle.STAR_TRAILS

/** Frame rate of the finished clip. */
internal const val TIME_LAPSE_OUTPUT_FPS = 30

/**
 * What the Time Lapse badge shows. [speed] and [shutterMillis] are the chosen values
 * ([TIME_LAPSE_AUTO] for Auto). While [recording], [currentSpeed] (Standard) or
 * [currentShutterMillis] and [currentIso] (Night, Star Trails) are in use, and the times are in
 * milliseconds.
 */
data class TimeLapseStatus(
    val style: TimeLapseStyle,
    val speed: Int,
    val shutterMillis: Int,
    val recording: Boolean = false,
    val currentSpeed: Int = speed,
    val currentShutterMillis: Int = shutterMillis,
    val currentIso: Int = 0,
    val recordedMillis: Long = 0,
    val clipMillis: Long = 0
)

/** Shared Time Lapse state: the chosen speed and shutter, and the status while it's open. */
object TimeLapse {
    @Volatile
    var speed: Int = TIME_LAPSE_AUTO
        private set

    @Volatile
    var shutterMillis: Int = TIME_LAPSE_AUTO
        private set

    private val _status = MutableStateFlow<TimeLapseStatus?>(null)

    /** Null unless the Time Lapse camera session is running. */
    val status: StateFlow<TimeLapseStatus?> = _status.asStateFlow()

    fun selectSpeed(newSpeed: Int) {
        speed = newSpeed
        _status.update { s ->
            if (s == null || s.recording) s else s.copy(speed = newSpeed, currentSpeed = newSpeed)
        }
    }

    fun selectShutter(newShutterMillis: Int) {
        shutterMillis = newShutterMillis
        _status.update { s ->
            if (s == null || s.recording) {
                s
            } else {
                s.copy(shutterMillis = newShutterMillis, currentShutterMillis = newShutterMillis)
            }
        }
    }

    /** The status before recording in [style]. */
    internal fun idleStatus(style: TimeLapseStyle) =
        TimeLapseStatus(style = style, speed = speed, shutterMillis = shutterMillis)

    internal fun setStatus(status: TimeLapseStatus?) {
        _status.value = status
    }

    /**
     * The speed used after [elapsedMillis] of recording. Auto starts at 5x and steps up so a long
     * recording still makes a short clip: 10x after 1 minute, 30x after 5, 120x after 20.
     */
    internal fun speedAt(chosen: Int, elapsedMillis: Long): Int = if (chosen != TIME_LAPSE_AUTO) {
        chosen
    } else {
        when {
            elapsedMillis < AUTO_STEP_10X_MS -> 5
            elapsedMillis < AUTO_STEP_30X_MS -> 10
            elapsedMillis < AUTO_STEP_120X_MS -> 30
            else -> 120
        }
    }

    private const val AUTO_STEP_10X_MS = 60_000L
    private const val AUTO_STEP_30X_MS = 5 * 60_000L
    private const val AUTO_STEP_120X_MS = 20 * 60_000L
}
