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
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.DualCameraPlacement
import kotlin.math.roundToInt

/**
 * FilmMaster: in Dual mode, outlines the second camera's inset on the viewfinder so it can be
 * dragged to a new spot before recording. The camera moves the inset when the drag ends.
 * Hidden while recording.
 */
@Composable
fun BoxScope.DualInsetPlacementOverlay() {
    val isEditable by DualCameraPlacement.isEditable.collectAsState()
    if (!isEditable) return
    val savedOffset by DualCameraPlacement.offset.collectAsState()
    val context = LocalContext.current
    val density = LocalDensity.current

    BoxWithConstraints(modifier = Modifier.matchParentSize()) {
        val frameWidth = constraints.maxWidth.toFloat()
        val frameHeight = constraints.maxHeight.toFloat()
        val insetWidth = frameWidth * DualCameraPlacement.INSET_SCALE
        val insetHeight = frameHeight * DualCameraPlacement.INSET_SCALE

        val savedCenter = Offset(
            (savedOffset.x + 1f) / 2f * frameWidth,
            (1f - savedOffset.y) / 2f * frameHeight
        )
        val currentSavedCenter by rememberUpdatedState(savedCenter)
        var dragCenter by remember { mutableStateOf<Offset?>(null) }
        val center = dragCenter ?: savedCenter

        fun clampCenter(c: Offset) = Offset(
            c.x.coerceIn(insetWidth / 2f, frameWidth - insetWidth / 2f),
            c.y.coerceIn(insetHeight / 2f, frameHeight - insetHeight / 2f)
        )

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (center.x - insetWidth / 2f).roundToInt(),
                        (center.y - insetHeight / 2f).roundToInt()
                    )
                }
                .size(
                    width = with(density) { insetWidth.toDp() },
                    height = with(density) { insetHeight.toDp() }
                )
                .border(
                    width = 2.dp,
                    color = Color.White.copy(alpha = if (dragCenter != null) 1f else 0.7f),
                    shape = RoundedCornerShape(8.dp)
                )
                .pointerInput(frameWidth, frameHeight) {
                    detectDragGestures(
                        onDragStart = { dragCenter = currentSavedCenter },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragCenter = clampCenter((dragCenter ?: currentSavedCenter) + dragAmount)
                        },
                        onDragEnd = {
                            dragCenter?.let { c ->
                                DualCameraPlacement.save(
                                    context,
                                    x = c.x / frameWidth * 2f - 1f,
                                    y = 1f - c.y / frameHeight * 2f
                                )
                            }
                            dragCenter = null
                        },
                        onDragCancel = { dragCenter = null }
                    )
                }
        ) {
            Text(
                text = "Drag to move",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}
