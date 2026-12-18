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
    val text = if (current.recording) {
        "${current.currentSpeed}x · ${clock(current.recordedMillis)} → " +
            "${clock(current.clipMillis)} clip"
    } else if (current.speed == TIME_LAPSE_AUTO) {
        "Time Lapse · Auto speed"
    } else {
        "Time Lapse · ${current.speed}x"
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

private fun clock(millis: Long): String {
    val seconds = millis / TimeLapseBadgeTokens.MILLIS_PER_SECOND
    val minutes = seconds / TimeLapseBadgeTokens.SECONDS_PER_MINUTE
    return "%d:%02d".format(minutes, seconds % TimeLapseBadgeTokens.SECONDS_PER_MINUTE)
}
