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
package com.google.jetpackcamera.feature.postcapture.edit

import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.edit.EraseMarks
import kotlin.math.roundToInt

private const val MARKS_ALPHA = 130

/**
 * FilmMaster: the eraser's marks over the picture, which fills [picture] on the screen and comes from
 * the photo by [toSource]. A drag brushes, a circle marks its inside too, a tap selects a subject.
 * [change] moves on with each change of [marks].
 */
@Composable
internal fun EraseOverlay(
    marks: EraseMarks,
    change: Int,
    toSource: FloatArray,
    picture: Rect,
    brush: Dp,
    onMark: ((EraseMarks) -> Unit) -> Unit,
    onTap: (x: Float, y: Float, radius: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    // From the screen to the marks' own pixels.
    val toMarks = remember(marks, picture, toSource.toList()) {
        Matrix().apply {
            setTranslate(-picture.left, -picture.top)
            postScale(1f / picture.width, 1f / picture.height)
            postConcat(Matrix().apply { setValues(toSource + floatArrayOf(0f, 0f, 1f)) })
            postScale(marks.width.toFloat(), marks.height.toFloat())
        }
    }
    val toScreen = remember(toMarks) { Matrix().also(toMarks::invert) }
    val size by rememberUpdatedState(brush)
    val mark by rememberUpdatedState(onMark)
    val tap by rememberUpdatedState(onTap)
    var finger by remember { mutableStateOf<Offset?>(null) }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = MARKS_ALPHA } }
    Canvas(
        modifier
            .fillMaxSize()
            .semantics { contentDescription = "Mark what to erase" }
            .pointerInput(toMarks) {
                awaitEachGesture {
                    fun at(p: Offset) = floatArrayOf(p.x, p.y).also(toMarks::mapPoints)
                    val radius = toMarks.mapRadius(size.toPx())
                    val down = awaitFirstDown()
                    if (!picture.inflate(size.toPx()).contains(down.position)) return@awaitEachGesture
                    down.consume()
                    val points = at(down.position).toMutableList()
                    var brushing = false
                    while (true) {
                        val event = awaitPointerEvent().changes.first()
                        val now = event.position
                        if (!brushing &&
                            (now - down.position).getDistance() > viewConfiguration.touchSlop
                        ) {
                            brushing = true
                        }
                        if (brushing && event.pressed) {
                            finger = now
                            val (x, y) = at(now)
                            val fromX = points[points.size - 2]
                            val fromY = points.last()
                            mark { it.brush(fromX, fromY, x, y, radius) }
                            points += listOf(x, y)
                        }
                        event.consume()
                        if (!event.pressed) break
                    }
                    finger = null
                    if (brushing) {
                        mark { it.closeCircle(points, radius) }
                    } else {
                        tap(points[0], points[1], radius)
                    }
                }
            }
    ) {
        // Read so that the marks are drawn again when they change.
        change.let { }
        clipRect(picture.left, picture.top, picture.right, picture.bottom) {
            drawIntoCanvas { it.nativeCanvas.drawBitmap(marks.bitmap, toScreen, paint) }
        }
        finger?.let { drawCircle(Color.White, brush.toPx(), it, style = Stroke(1.5.dp.toPx())) }
    }
}

@Composable
internal fun ErasePanel(
    brush: Float,
    ready: Boolean,
    onBrush: (Float) -> Unit,
    onClear: () -> Unit,
    onErase: () -> Unit
) {
    if (ready) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = onErase) { Text("Erase") }
            TextButton(onClick = onClear) { Text("Clear Marks", color = Color.White) }
        }
    } else {
        Text("Brush over, circle or tap what to take out", color = EditorTokens.Hint)
    }
    EditorSlider(
        label = "Brush",
        shown = "${brush.roundToInt()}",
        value = brush,
        range = 4f..40f,
        onChange = onBrush,
        onFinished = {}
    )
}
