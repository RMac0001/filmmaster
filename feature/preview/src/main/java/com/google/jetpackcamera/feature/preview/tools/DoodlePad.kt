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
package com.google.jetpackcamera.feature.preview.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.looks.DoodlePoint
import com.google.jetpackcamera.core.camera.looks.Stickers
import com.google.jetpackcamera.ui.components.capture.ViewfinderBounds

internal object DoodleTokens {
    val Colors = listOf(
        "White" to Color.White,
        "Yellow" to Color(0xFFFFD600),
        "Orange" to Color(0xFFFF7A00),
        "Red" to Color(0xFFFF1744),
        "Pink" to Color(0xFFFF6EC7),
        "Blue" to Color(0xFF2979FF),
        "Green" to Color(0xFF00E676),
        "Black" to Color.Black
    )

    /** Pen widths, as fractions of the viewfinder's width. */
    val Widths = listOf("Thin" to 0.008f, "Medium" to 0.016f, "Thick" to 0.032f)
    val TopPadding = 60.dp
    val BarShape = RoundedCornerShape(20.dp)
    val BarBackground = Color.Black.copy(alpha = 0.7f)
    val Dot = 30.dp
}

/**
 * FilmMaster: draw on the viewfinder with a finger. A stroke that starts on or near a face sticks
 * to it; any other stays where it was drawn in the picture. Covers the camera's controls, so
 * drawing never presses the shutter.
 */
@Composable
internal fun DoodlePad(onDone: () -> Unit, modifier: Modifier = Modifier) {
    var color by rememberSaveable { mutableIntStateOf(1) }
    var width by rememberSaveable { mutableIntStateOf(1) }
    val strokes by Stickers.strokes.collectAsState()
    val current = remember { mutableStateListOf<Offset>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BackHandler(onBack = onDone)
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    current.clear()
                    current += down.position
                    while (true) {
                        val change = awaitPointerEvent().changes
                            .firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        current += change.position
                    }
                    val bounds = ViewfinderBounds.inWindow
                    if (!bounds.isEmpty) {
                        Stickers.addStroke(
                            current.map {
                                DoodlePoint(
                                    (it.x + origin.x - bounds.left) / bounds.width,
                                    (it.y + origin.y - bounds.top) / bounds.height
                                )
                            },
                            DoodleTokens.Widths[width].second,
                            DoodleTokens.Colors[color].second.toArgb()
                        )
                    }
                    current.clear()
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (current.isEmpty()) return@Canvas
            val path = Path().apply {
                moveTo(current[0].x, current[0].y)
                current.forEach { lineTo(it.x, it.y) }
            }
            drawPath(
                path,
                DoodleTokens.Colors[color].second,
                style = Stroke(
                    DoodleTokens.Widths[width].second * ViewfinderBounds.inWindow.width,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
        PenBar(
            color = color,
            onColor = { color = it },
            width = width,
            onWidth = { width = it },
            hint = "Draw on a face to make it stick",
            canUndo = strokes.isNotEmpty(),
            onUndo = Stickers::undo,
            onClear = Stickers::clearDoodle,
            onDone = onDone,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = DoodleTokens.TopPadding)
        )
    }
}

/** Colors, pen widths, Undo, Clear and Done. */
@Composable
internal fun PenBar(
    color: Int,
    onColor: (Int) -> Unit,
    width: Int,
    onWidth: (Int) -> Unit,
    hint: String,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(DoodleTokens.BarShape)
            .background(DoodleTokens.BarBackground)
            // Touches between the buttons don't draw.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(hint, color = Color.White)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DoodleTokens.Colors.forEachIndexed { i, (name, value) ->
                Box(
                    Modifier
                        .size(DoodleTokens.Dot)
                        .clip(CircleShape)
                        .background(value)
                        .border(
                            if (i == color) 3.dp else 1.dp,
                            if (i == color) Color(0xFFB69DF8) else Color.White.copy(alpha = 0.4f),
                            CircleShape
                        )
                        .clickable { onColor(i) }
                        .semantics { contentDescription = name }
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DoodleTokens.Widths.forEachIndexed { i, (name, _) ->
                TextButton(onClick = { onWidth(i) }) {
                    Text(name, color = if (i == width) DoodleTokens.Colors[1].second else Color.White)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val dim = if (canUndo) Color.White else Color.White.copy(alpha = 0.3f)
            TextButton(onClick = onUndo, enabled = canUndo) { Text("Undo", color = dim) }
            TextButton(onClick = onClear, enabled = canUndo) { Text("Clear", color = dim) }
            TextButton(onClick = onDone) { Text("Done", color = Color.White) }
        }
    }
}
