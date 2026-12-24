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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.edit.CropRect
import kotlin.math.abs
import kotlin.math.min

/** FilmMaster: the crop shapes; [ratio] is width over height, null for any shape. */
internal enum class CropShape(val label: String, val ratio: Float?) {
    FREE("Free", null),
    SQUARE("1:1", 1f),
    FOUR_THREE("4:3", 4f / 3f),
    THREE_FOUR("3:4", 3f / 4f),
    SIXTEEN_NINE("16:9", 16f / 9f),
    NINE_SIXTEEN("9:16", 9f / 16f)
}

/** The largest centered cut of a [width] x [height] picture with [ratio]. */
internal fun centeredCrop(ratio: Float, width: Int, height: Int): CropRect {
    val across = min(1f, ratio * height / width)
    val down = min(1f, width / ratio / height)
    return CropRect((1f - across) / 2, (1f - down) / 2, (1f + across) / 2, (1f + down) / 2)
}

/** Which sides of the cut a drag moves; none means the whole cut. */
internal data class CropGrip(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false
) {
    val isMove get() = !left && !top && !right && !bottom
}

/**
 * [crop] after [grip] was dragged by ([dx], [dy]), fractions of the picture. [ratio] is the shape to
 * keep, as a ratio of those fractions, or null.
 */
internal fun dragCrop(
    crop: CropRect,
    grip: CropGrip,
    dx: Float,
    dy: Float,
    ratio: Float?
): CropRect {
    if (grip.isMove) {
        val x = dx.coerceIn(-crop.left, 1f - crop.right)
        val y = dy.coerceIn(-crop.top, 1f - crop.bottom)
        return CropRect(crop.left + x, crop.top + y, crop.right + x, crop.bottom + y)
    }
    var left = if (grip.left) (crop.left + dx).coerceIn(0f, crop.right - MIN_CROP) else crop.left
    var top = if (grip.top) (crop.top + dy).coerceIn(0f, crop.bottom - MIN_CROP) else crop.top
    var right = if (grip.right) (crop.right + dx).coerceIn(crop.left + MIN_CROP, 1f) else crop.right
    var bottom =
        if (grip.bottom) (crop.bottom + dy).coerceIn(crop.top + MIN_CROP, 1f) else crop.bottom
    if (ratio == null) return CropRect(left, top, right, bottom)

    // The side that was dragged decides; the other follows, away from the fixed corner.
    val fromLeft = grip.right || !grip.left
    val fromTop = grip.bottom || !grip.top
    var width = if (grip.left || grip.right) right - left else (bottom - top) * ratio
    val roomAcross = if (fromLeft) 1f - left else right
    val roomDown = if (fromTop) 1f - top else bottom
    width = min(width, min(roomAcross, roomDown * ratio))
    val height = width / ratio
    if (fromLeft) right = left + width else left = right - width
    if (fromTop) bottom = top + height else top = bottom - height
    return CropRect(left, top, right, bottom)
}

private const val MIN_CROP = 0.05f

private object CropTokens {
    val Reach = 32.dp
    val Line = 1.5.dp
    val Corner = 4.dp
    val CornerLength = 22.dp
    val Shade = Color.Black.copy(alpha = 0.55f)
    val Grid = Color.White.copy(alpha = 0.4f)
}

/**
 * FilmMaster: the cut over the whole picture, which fills [picture] on the screen. Corners and sides
 * drag to size it, the middle drags to move it.
 */
@Composable
internal fun CropOverlay(
    crop: CropRect,
    ratio: Float?,
    picture: Rect,
    onChange: (CropRect) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val now by rememberUpdatedState(crop)
    val shape by rememberUpdatedState(ratio)
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    var grip by remember { mutableStateOf(CropGrip()) }
    Canvas(
        modifier
            .fillMaxSize()
            .semantics { contentDescription = "Crop frame" }
            .pointerInput(picture) {
                detectDragGestures(
                    onDragStart = { grip = gripAt(it, now.on(picture), CropTokens.Reach.toPx()) },
                    onDragEnd = { finished() },
                    onDragCancel = { finished() }
                ) { event, drag ->
                    event.consume()
                    change(
                        dragCrop(
                            now,
                            grip,
                            drag.x / picture.width,
                            drag.y / picture.height,
                            shape?.let { it * picture.height / picture.width }
                        )
                    )
                }
            }
    ) {
        val r = crop.on(picture)
        fun shade(rect: Rect) = drawRect(CropTokens.Shade, rect.topLeft, rect.size)
        shade(Rect(picture.left, picture.top, picture.right, r.top))
        shade(Rect(picture.left, r.bottom, picture.right, picture.bottom))
        shade(Rect(picture.left, r.top, r.left, r.bottom))
        shade(Rect(r.right, r.top, picture.right, r.bottom))
        for (i in 1..2) {
            val x = r.left + r.width * i / 3
            val y = r.top + r.height * i / 3
            drawLine(CropTokens.Grid, Offset(x, r.top), Offset(x, r.bottom))
            drawLine(CropTokens.Grid, Offset(r.left, y), Offset(r.right, y))
        }
        drawRect(
            Color.White,
            r.topLeft,
            Size(r.width, r.height),
            style = Stroke(CropTokens.Line.toPx())
        )
        val length = min(CropTokens.CornerLength.toPx(), min(r.width, r.height) / 2)
        for (corner in listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight)) {
            val inX = if (corner.x == r.left) length else -length
            val inY = if (corner.y == r.top) length else -length
            val width = CropTokens.Corner.toPx()
            drawLine(Color.White, corner, corner + Offset(inX, 0f), width)
            drawLine(Color.White, corner, corner + Offset(0f, inY), width)
        }
    }
}

private fun CropRect.on(picture: Rect) = Rect(
    picture.left + left * picture.width,
    picture.top + top * picture.height,
    picture.left + right * picture.width,
    picture.top + bottom * picture.height
)

private fun gripAt(at: Offset, r: Rect, reach: Float): CropGrip {
    val across = at.x in r.left - reach..r.right + reach
    val down = at.y in r.top - reach..r.bottom + reach
    val left = down && abs(at.x - r.left) < reach
    val right = down && abs(at.x - r.right) < reach
    val top = across && abs(at.y - r.top) < reach
    val bottom = across && abs(at.y - r.bottom) < reach
    // On a tiny cut both sides are in reach: take the nearer one.
    val nearLeft = abs(at.x - r.left) <= abs(at.x - r.right)
    val nearTop = abs(at.y - r.top) <= abs(at.y - r.bottom)
    return CropGrip(
        left = left && nearLeft,
        top = top && nearTop,
        right = right && !(left && nearLeft),
        bottom = bottom && !(top && nearTop)
    )
}
