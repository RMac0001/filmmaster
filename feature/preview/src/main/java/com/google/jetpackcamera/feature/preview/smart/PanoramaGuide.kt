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
package com.google.jetpackcamera.feature.preview.smart

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.panorama.PanoramaStatus
import kotlin.math.roundToInt

private object PanoramaGuideTokens {
    val Top = 96.dp
    val BarHeight = 10.dp
    val BarWidth = 280.dp
    val Dot = 18.dp
    val Shape = RoundedCornerShape(12.dp)
    val Back = Color(0xAA000000)
    val Fill = Color(0xFFFFD54F)
    const val MAX_DEGREES = 200f
    const val TILT_RANGE = 10f
    const val TILT_PX_PER_DEGREE = 6f
}

/**
 * FilmMaster: Panorama's guide. Before a sweep, what to do; during it, how far the phone has
 * turned, a dot that should stay on the line (tilt), a slow-down warning and Done.
 */
@Composable
internal fun PanoramaGuide(status: PanoramaStatus?, onDone: () -> Unit, modifier: Modifier = Modifier) {
    if (status == null) return
    Box(modifier.fillMaxSize()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = PanoramaGuideTokens.Top)
                .clip(PanoramaGuideTokens.Shape)
                .background(PanoramaGuideTokens.Back)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            when {
                status.processing -> Label("Stitching ${status.frames} frames…")
                !status.capturing -> Label("Tap the shutter, then turn slowly to the right or left")
                else -> {
                    Label(
                        if (status.tooFast) {
                            "Slow down"
                        } else {
                            "${status.degrees.roundToInt()}° · keep the dot on the line"
                        }
                    )
                    Box(
                        Modifier
                            .width(PanoramaGuideTokens.BarWidth)
                            .height(PanoramaGuideTokens.Dot)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .align(Alignment.Center)
                                .background(Color.White)
                        )
                        val tilt = status.tiltDegrees.coerceIn(
                            -PanoramaGuideTokens.TILT_RANGE,
                            PanoramaGuideTokens.TILT_RANGE
                        )
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .offset(y = (-tilt * PanoramaGuideTokens.TILT_PX_PER_DEGREE).dp / 3)
                                .size(PanoramaGuideTokens.Dot)
                                .clip(CircleShape)
                                .background(PanoramaGuideTokens.Fill)
                        )
                    }
                    Box(
                        Modifier
                            .width(PanoramaGuideTokens.BarWidth)
                            .height(PanoramaGuideTokens.BarHeight)
                            .clip(CircleShape)
                            .background(Color.DarkGray)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(
                                    (status.degrees / PanoramaGuideTokens.MAX_DEGREES).coerceIn(0f, 1f)
                                )
                                .height(PanoramaGuideTokens.BarHeight)
                                .background(PanoramaGuideTokens.Fill)
                        )
                    }
                    Row {
                        Text(
                            "Done",
                            color = Color.Black,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White)
                                .clickable(onClick = onDone)
                                .padding(horizontal = 20.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge)
}
