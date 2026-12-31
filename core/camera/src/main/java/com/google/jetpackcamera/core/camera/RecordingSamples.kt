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
package com.google.jetpackcamera.core.camera

import android.os.SystemClock
import android.view.Surface
import androidx.camera.video.VideoRecordEvent

/**
 * FilmMaster: readings taken while a video records, each placed at its own moment in the video.
 * The recorder reports its clock through [onRecordEvent]. Safe to use from any thread.
 */
internal class RecordingSamples<T> {
    private var recording = false

    /** Wall-clock time (elapsedRealtimeNanos) paired with the video's recorded time. */
    private val clock = ArrayList<Pair<Long, Long>>()
    private val samples = ArrayList<Pair<Long, T>>()

    /** How far the video is turned from the phone's upright, in degrees. */
    @Volatile
    var rotationDegrees = 0
        private set

    /** A recording starts; [targetRotation] is the video's Surface rotation. */
    @Synchronized
    fun begin(targetRotation: Int) {
        recording = true
        rotationDegrees = when (targetRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        clock.clear()
        samples.clear()
    }

    /** Keeps [sample], taken now; ignored unless a video is recording. */
    @Synchronized
    fun add(sample: T) {
        if (recording) samples.add(SystemClock.elapsedRealtimeNanos() to sample)
    }

    @Synchronized
    fun onRecordEvent(event: VideoRecordEvent) {
        if (!recording || event is VideoRecordEvent.Pause) return
        clock.add(
            SystemClock.elapsedRealtimeNanos() to event.recordingStats.recordedDurationNanos
        )
    }

    /** Ends the recording: (video time in microseconds, sample), or empty without any. */
    @Synchronized
    fun finish(): List<Pair<Long, T>> {
        recording = false
        if (clock.isEmpty()) return emptyList()
        return samples.mapNotNull { (wall, sample) ->
            // The latest clock reading before the sample maps wall time to video time.
            val (clockWall, clockVideo) = clock.lastOrNull { it.first <= wall } ?: clock.first()
            val videoNanos = clockVideo + (wall - clockWall)
            if (videoNanos < 0) null else videoNanos / NANOS_PER_MICRO to sample
        }
    }

    private companion object {
        const val NANOS_PER_MICRO = 1_000L
    }
}
