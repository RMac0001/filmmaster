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

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.mic.MicKind
import com.google.jetpackcamera.core.camera.mic.MicRouter

private val ExternalMicColor = Color(0xFF34C759)
private val FallbackMicColor = Color(0xFFFFB300)
private val PhoneMicColor = Color(0xFFBDBDBD)

/**
 * FilmMaster: shows which microphone video will record from, and lets the user pick one.
 * Green: a plugged-in mic. Amber: recording fell back to the phone's mic.
 * Gray: the phone's mic.
 */
/** Whether the mic badge is shown; false in modes that record no sound. */
val LocalShowMicBadge = androidx.compose.runtime.compositionLocalOf { true }

@Composable
fun MicStatusBadge(modifier: Modifier = Modifier) {
    // FilmMaster: no badge in modes that record no sound (Slow Motion).
    if (!LocalShowMicBadge.current) return
    val context = LocalContext.current
    LaunchedEffect(context) { MicRouter.init(context) }
    val status by MicRouter.status.collectAsState()
    val options by MicRouter.options.collectAsState()
    val manualKey by MicRouter.manualKey.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }

    val dotColor = when {
        status.isFallback -> FallbackMicColor
        status.kind != MicKind.PHONE -> ExternalMicColor
        else -> PhoneMicColor
    }
    val text = buildString {
        append(if (status.isFallback) "Phone mic (fallback)" else status.label)
        if (status.isManual) append(" · Manual")
    }

    Box(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable { menuOpen = true }
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape)
            )
            Spacer(Modifier.width(6.dp))
            Text(text = text, color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(checkLabel("Automatic", manualKey == null))
                        Text(
                            "Plugged-in mic, then phone mic",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                onClick = {
                    MicRouter.setManual(null)
                    menuOpen = false
                }
            )
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(checkLabel(option.label, manualKey == option.key)) },
                    onClick = {
                        MicRouter.setManual(option.key)
                        menuOpen = false
                    }
                )
            }
        }
    }
}

private fun checkLabel(label: String, checked: Boolean) = if (checked) "✓  $label" else "    $label"
