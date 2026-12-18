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

import com.google.jetpackcamera.core.camera.motion.MotionStyle
import com.google.jetpackcamera.core.camera.motion.Motion
import com.google.jetpackcamera.model.TimeLapseStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.timelapse.TIME_LAPSE_AUTO
import com.google.jetpackcamera.core.camera.timelapse.TimeLapse

private object TimeLapseBadgeTokens {
    val Background = Color.Black.copy(alpha = 0.55f)
    val Shape = RoundedCornerShape(50)
    const val SECONDS_PER_MINUTE = 60
    const val MILLIS_PER_SECOND = 1000
}

/**
 * FilmMaster: Time Lapse's speed, and while recording, how long you've recorded and how long the
 * clip will play ("10x · 2:30 → 0:15"). Shows only in Time Lapse.
 */
@Composable
fun TimeLapseBadge(modifier: Modifier = Modifier) {
    val status by TimeLapse.status.collectAsState()
    val current = status ?: return
    val name = when (current.style) {
        TimeLapseStyle.STANDARD -> "Time Lapse"
        TimeLapseStyle.HYPERLAPSE -> "Hyperlapse"
        TimeLapseStyle.NIGHT -> "Night Time Lapse"
        TimeLapseStyle.STAR_TRAILS -> "Star Trails"
    }
    val night = current.style == TimeLapseStyle.NIGHT ||
        current.style == TimeLapseStyle.STAR_TRAILS
    val text = when {
        current.recording && night ->
            "${shutter(current.currentShutterMillis)} · ISO ${current.currentIso} · " +
                "${clock(current.recordedMillis)} → ${clock(current.clipMillis)} clip"
        current.recording ->
            "${current.currentSpeed}x · ${clock(current.recordedMillis)} → " +
                "${clock(current.clipMillis)} clip"
        night && current.shutterMillis == TIME_LAPSE_AUTO -> "$name · Auto shutter · Use a tripod"
        night -> "$name · ${shutter(current.shutterMillis)} · Use a tripod"
        current.speed == TIME_LAPSE_AUTO -> "$name · Auto speed"
        else -> "$name · ${current.speed}x"
    }
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .clip(TimeLapseBadgeTokens.Shape)
            .background(TimeLapseBadgeTokens.Background)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/** FilmMaster: a short note about the current mode at the top of the viewfinder, or null. */
val LocalModeNote = androidx.compose.runtime.compositionLocalOf<String?> { null }

/** FilmMaster: shows [LocalModeNote] in the same style as the Time Lapse badge. */
@Composable
fun ModeNoteBadge(modifier: Modifier = Modifier) {
    val note = LocalModeNote.current ?: return
    Text(
        text = note,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .clip(TimeLapseBadgeTokens.Shape)
            .background(TimeLapseBadgeTokens.Background)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/**
 * FilmMaster: Motion mode's badge: what to do ("Long Exposure · Hold still for 3 s"), a
 * countdown while the frames come in, then "Processing…".
 */
@Composable
fun MotionBadge(modifier: Modifier = Modifier) {
    val status by Motion.status.collectAsState()
    val style by Motion.style.collectAsState()
    val current = status ?: return
    val name = if (style == MotionStyle.ACTION_PAN) "Action Pan" else "Long Exposure"
    val text = when {
        current.processing -> "$name · Processing…"
        current.capturing && style == MotionStyle.ACTION_PAN -> "Follow the subject"
        current.capturing -> "Hold still · ${current.secondsLeft}"
        style == MotionStyle.ACTION_PAN -> "$name · Follow a moving subject"
        else -> "$name · Hold still for 3 s"
    }
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .clip(TimeLapseBadgeTokens.Shape)
            .background(TimeLapseBadgeTokens.Background)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

private fun shutter(millis: Int): String =
    if (millis % TimeLapseBadgeTokens.MILLIS_PER_SECOND == 0) {
        "${millis / TimeLapseBadgeTokens.MILLIS_PER_SECOND} s"
    } else {
        "%.1f s".format(millis / TimeLapseBadgeTokens.MILLIS_PER_SECOND.toFloat())
    }

private fun clock(millis: Long): String {
    val seconds = millis / TimeLapseBadgeTokens.MILLIS_PER_SECOND
    val minutes = seconds / TimeLapseBadgeTokens.SECONDS_PER_MINUTE
    return "%d:%02d".format(minutes, seconds % TimeLapseBadgeTokens.SECONDS_PER_MINUTE)
}
