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

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.ui.components.capture.scan.Pill
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await

private object PalmTimerTokens {
    const val CHECK_INTERVAL_MS = 300L
    const val FRAME_MAX_SIDE = 480
    const val MIN_LIKELIHOOD = 0.6f

    /** Readings in a row with a raised hand before the shutter is pressed. */
    const val STEADY_READINGS = 2
    const val PRESS_MS = 60L
    val NoteTop = 112.dp
}

/**
 * FilmMaster: the palm timer. When chosen in Camera Tools (Timer: Palm), raising a hand above
 * your head presses the shutter, which then counts down 3 s, in Photo (a photo) or Video (starts
 * recording). Uses ML Kit's on-device pose detection on viewfinder frames, which spots a raised
 * hand from across a room; the hand must come down again before it can fire once more.
 */
@Composable
fun PalmTimer(enabled: Boolean, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val remote = LocalRemoteShutter.current
    val timer = LocalCaptureTimer.current
    var handSeen by remember { mutableStateOf(false) }
    val armed = enabled && timer.palm && remote != null
    // Made only while switched on, so the ML Kit model isn't loaded for nothing.
    val detector = remember(armed) {
        if (!armed) return@remember null
        PoseDetection.getClient(
            PoseDetectorOptions.Builder()
                .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
                .build()
        )
    }
    DisposableEffect(detector) { onDispose { detector?.close() } }

    LaunchedEffect(armed) {
        handSeen = false
        if (!armed || detector == null) return@LaunchedEffect
        var streak = 0
        var waitForHandDown = false
        while (true) {
            delay(PalmTimerTokens.CHECK_INTERVAL_MS)
            // Not while counting down: the countdown is already under way.
            if (timer.remaining > 0) continue
            val frame = findViewfinder(view)
                ?.let { copyFrameAsShown(it, PalmTimerTokens.FRAME_MAX_SIDE) }
                ?: continue
            val raised = try {
                handRaised(detector.process(InputImage.fromBitmap(frame, 0)).await())
            } catch (e: Exception) {
                Log.w(TAG, "Pose detection failed", e)
                false
            }
            handSeen = raised
            if (!raised) {
                streak = 0
                waitForHandDown = false
                continue
            }
            if (waitForHandDown) continue
            if (++streak >= PalmTimerTokens.STEADY_READINGS) {
                streak = 0
                waitForHandDown = true
                remote?.emit(true)
                delay(PalmTimerTokens.PRESS_MS)
                remote?.emit(false)
            }
        }
    }

    if (!armed || timer.remaining > 0) return
    Box(modifier.fillMaxSize()) {
        Pill(
            text = if (handSeen) "Hand seen" else "Palm timer · Raise a hand above your head",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = PalmTimerTokens.NoteTop)
        )
    }
}

/** True if either wrist is clearly above the nose. */
private fun handRaised(pose: Pose): Boolean {
    val nose = pose.getPoseLandmark(PoseLandmark.NOSE)
        ?.takeIf { it.inFrameLikelihood >= PalmTimerTokens.MIN_LIKELIHOOD } ?: return false
    return listOf(PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST).any { type ->
        val wrist = pose.getPoseLandmark(type)
            ?.takeIf { it.inFrameLikelihood >= PalmTimerTokens.MIN_LIKELIHOOD }
        wrist != null && wrist.position.y < nose.position.y
    }
}

private const val TAG = "PalmTimer"
