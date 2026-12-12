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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// FilmMaster: rule-of-thirds grid over the viewfinder, switched from a top-bar button.

/** Whether the viewfinder draws the rule-of-thirds grid. Provided by the camera screen. */
val LocalShowThirdsGrid = compositionLocalOf { false }

private object ThirdsGridTokens {
    val LineColor = Color(0xFFFFD600).copy(alpha = 0.8f)
    val LineWidth: Dp = 1.5.dp
    val ButtonSize: Dp = 40.dp
    val IconSize: Dp = 22.dp
    val IconLineWidth: Dp = 1.5.dp
    val OnBackground = Color.White.copy(alpha = 0.25f)
    val IconOn = Color.White
    val IconOff = Color.White.copy(alpha = 0.6f)
}

/** Two vertical and two horizontal lines that split the viewfinder into thirds. */
@Composable
internal fun ThirdsGrid(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawThirds(ThirdsGridTokens.LineColor, ThirdsGridTokens.LineWidth.toPx())
    }
}

/** Top-bar button that turns the grid on and off. */
@Composable
fun ThirdsGridButton(isOn: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onToggle,
        modifier = modifier
            .size(ThirdsGridTokens.ButtonSize)
            .clip(CircleShape)
            .background(if (isOn) ThirdsGridTokens.OnBackground else Color.Transparent)
            .semantics {
                role = Role.Switch
                contentDescription = "Grid"
                stateDescription = if (isOn) "On" else "Off"
            }
    ) {
        Canvas(Modifier.size(ThirdsGridTokens.IconSize)) {
            val color = if (isOn) ThirdsGridTokens.IconOn else ThirdsGridTokens.IconOff
            val stroke = ThirdsGridTokens.IconLineWidth.toPx()
            drawThirds(color, stroke)
            // Outline, so the icon reads as a framed grid.
            drawRect(
                color = color,
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke)
            )
        }
    }
}

private fun DrawScope.drawThirds(color: Color, strokeWidth: Float) {
    for (i in 1..2) {
        val x = size.width * i / 3f
        val y = size.height * i / 3f
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth)
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth)
    }
}
