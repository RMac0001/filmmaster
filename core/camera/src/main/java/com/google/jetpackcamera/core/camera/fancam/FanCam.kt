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
package com.google.jetpackcamera.core.camera.fancam

import android.graphics.RectF
import android.os.SystemClock
import android.view.Surface
import androidx.camera.video.VideoRecordEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * FilmMaster: FanCam. While a FanCam video records, the viewfinder's subject tracker reports the
 * subject's box here ([track]) and the recorder reports its clock ([onRecordEvent]); when the
 * recording ends, [finish] turns them into a [FanCamPath] in the video's own time and
 * orientation, which [makeFanCam] follows to make the cropped copy.
 */
object FanCam {
    private val lock = Any()
    private var recording = false
    private var rotationDegrees = 0

    /** Wall-clock time (elapsedRealtimeNanos) paired with the video's recorded time. */
    private val clock = ArrayList<Pair<Long, Long>>()
    private val samples = ArrayList<Pair<Long, RectF>>()

    private val _working = MutableStateFlow(false)

    /** True while a FanCam copy is being made. */
    val working: StateFlow<Boolean> = _working.asStateFlow()

    /**
     * The tracked subject's box, as fractions (0..1) of the viewfinder in the screen's portrait
     * orientation. Ignored unless a FanCam video is recording.
     */
    fun track(box: RectF) {
        val now = SystemClock.elapsedRealtimeNanos()
        synchronized(lock) {
            if (recording) samples.add(now to RectF(box))
        }
    }

    /** A FanCam recording starts; [targetRotation] is the video's Surface rotation. */
    internal fun begin(targetRotation: Int) {
        synchronized(lock) {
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
    }

    internal fun onRecordEvent(event: VideoRecordEvent) {
        val now = SystemClock.elapsedRealtimeNanos()
        synchronized(lock) {
            if (!recording) return
            if (event is VideoRecordEvent.Pause) return
            clock.add(now to event.recordingStats.recordedDurationNanos)
        }
    }

    internal fun setWorking(on: Boolean) {
        _working.value = on
    }

    /**
     * Ends the recording's tracking. Returns the subject's path in video time and display
     * orientation, or null if the subject was never tracked while recording.
     */
    internal fun finish(): FanCamPath? {
        val (pairs, boxes, rotation) = synchronized(lock) {
            recording = false
            Triple(clock.toList(), samples.toList(), rotationDegrees)
        }
        if (pairs.isEmpty() || boxes.isEmpty()) return null
        val points = boxes.mapNotNull { (wall, box) ->
            // The latest clock reading before the sample maps wall time to video time.
            val (clockWall, clockVideo) = pairs.lastOrNull { it.first <= wall } ?: pairs.first()
            val videoNanos = clockVideo + (wall - clockWall)
            if (videoNanos < 0) return@mapNotNull null
            FanCamPath.Point(videoNanos / NANOS_PER_MICRO, box.toVideo(rotation))
        }
        return if (points.isEmpty()) null else FanCamPath(points)
    }
}

/**
 * Turns a box in the portrait viewfinder into the video's display orientation. The viewfinder
 * always shows the scene upright to the person holding the phone; a video recorded with the
 * phone turned is upright in its own (landscape) frame.
 */
private fun RectF.toVideo(rotationDegrees: Int): RectF = when (rotationDegrees) {
    // Top of the phone to the left: the video's x runs down the screen, its y right to left.
    90 -> RectF(top, 1f - right, bottom, 1f - left)
    180 -> RectF(1f - right, 1f - bottom, 1f - left, 1f - top)
    // Top of the phone to the right: the video's x runs up the screen, its y left to right.
    270 -> RectF(1f - bottom, left, 1f - top, right)
    else -> RectF(this)
}

/** The subject's boxes over time, as fractions of the upright video frame. */
internal class FanCamPath(val points: List<Point>) {
    class Point(val timeUs: Long, val box: RectF)
}

private const val NANOS_PER_MICRO = 1_000L
