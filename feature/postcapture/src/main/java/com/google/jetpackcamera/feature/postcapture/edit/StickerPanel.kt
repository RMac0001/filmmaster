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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.edit.EditGeometry
import com.google.jetpackcamera.core.camera.edit.PlacedSticker
import com.google.jetpackcamera.core.camera.edit.toOutput
import com.google.jetpackcamera.core.camera.looks.FaceSticker
import com.google.jetpackcamera.core.camera.looks.LiveSticker
import com.google.jetpackcamera.core.camera.looks.MySticker
import com.google.jetpackcamera.core.camera.looks.MyStickers
import com.google.jetpackcamera.ui.components.capture.PanelChip
import com.google.jetpackcamera.ui.components.capture.isPhoneLocked
import kotlin.math.hypot
import kotlin.math.max
import kotlinx.coroutines.launch

private const val MIN_SIZE = 0.03f
private const val MAX_SIZE = 2f

/** A new sticker in the middle of what is shown, the right way up. */
internal fun newSticker(
    art: LiveSticker,
    geometry: EditGeometry,
    width: Int,
    height: Int
): PlacedSticker {
    val m = geometry.toSource(width, height)
    val turned = geometry.turns * 90f + geometry.straighten
    return PlacedSticker(
        art = art,
        x = m[0] / 2 + m[1] / 2 + m[2],
        y = m[3] / 2 + m[4] / 2 + m[5],
        size = 0.35f * max(geometry.crop.width, geometry.crop.height),
        angle = if (geometry.flipped) turned else -turned,
        mirrored = geometry.flipped
    )
}

/**
 * FilmMaster: moves the stickers on the picture, which fills [picture] on the screen and was made from
 * a [width] x [height] photo. One finger drags, two size and turn.
 */
@Composable
internal fun StickerOverlay(
    stickers: List<PlacedSticker>,
    chosen: Int,
    geometry: EditGeometry,
    width: Int,
    height: Int,
    picture: Rect,
    onChoose: (Int) -> Unit,
    onChange: (Int, PlacedSticker) -> Unit,
    onFinished: () -> Unit
) {
    val toScreen = remember(geometry, picture, width, height) {
        geometry.toOutput(width, height, picture.width, picture.height)
            .apply { postTranslate(picture.left, picture.top) }
    }
    val toPhoto = remember(toScreen) { Matrix().also(toScreen::invert) }
    val now by rememberUpdatedState(stickers)
    val selected by rememberUpdatedState(chosen)
    val choose by rememberUpdatedState(onChoose)
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    fun middle(s: PlacedSticker) = floatArrayOf(s.x * width, s.y * height)
        .also(toScreen::mapPoints).let { Offset(it[0], it[1]) }
    fun radius(s: PlacedSticker) = toScreen.mapRadius(s.size * max(width, height) / 2)
    Canvas(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "Move stickers" }
            .pointerInput(toScreen) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val touched = now.indices.reversed().firstOrNull {
                        (down.position - middle(now[it])).getDistance() <
                            max(radius(now[it]), 28.dp.toPx())
                    }
                    if (touched != null) choose(touched)
                    // Two fingers around a small sticker needn't start on it.
                    val moving = touched ?: selected
                    var moved = false
                    do {
                        val event = awaitPointerEvent()
                        val sticker = now.getOrNull(moving)
                        val two = event.changes.count { it.pressed } > 1
                        if (sticker != null && (touched != null || two)) {
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            val turn = event.calculateRotation()
                            if (pan != Offset.Zero || zoom != 1f || turn != 0f) {
                                val by = floatArrayOf(pan.x, pan.y).also(toPhoto::mapVectors)
                                moved = true
                                change(
                                    moving,
                                    sticker.copy(
                                        x = (sticker.x + by[0] / width).coerceIn(0f, 1f),
                                        y = (sticker.y + by[1] / height).coerceIn(0f, 1f),
                                        size = (sticker.size * zoom).coerceIn(MIN_SIZE, MAX_SIZE),
                                        angle = sticker.angle +
                                            if (geometry.flipped) -turn else turn
                                    )
                                )
                            }
                        }
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    if (moved) finished()
                }
            }
    ) {
        stickers.getOrNull(chosen)?.let {
            drawCircle(
                Color.White.copy(alpha = 0.7f),
                radius(it) * hypot(1f, 0.4f),
                middle(it),
                style = Stroke(1.5.dp.toPx())
            )
        }
    }
}

@Composable
internal fun StickerPanel(
    chosen: PlacedSticker?,
    onAdd: (LiveSticker) -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    val all by MyStickers.all.collectAsState()
    // They are cut out of older photos, so they stay hidden while the phone is locked.
    val mine = if (context.isPhoneLocked) emptyList() else all
    LaunchedEffect(Unit) { MyStickers.load(context) }
    ChipRow {
        mine.forEach { PanelChip(it.label, false) { onAdd(it) } }
        FaceSticker.entries.forEach { PanelChip(it.label, false) { onAdd(it) } }
    }
    val scope = rememberCoroutineScope()
    if (chosen != null) {
        ChipRow {
            PanelChip("Remove Sticker", false, onRemove)
            val own = chosen.art as? MySticker
            if (own != null && own in mine) {
                PanelChip("Delete ${own.label}", false) {
                    scope.launch { MyStickers.delete(own) }
                }
            }
        }
        Text("Drag to move, pinch and twist to size", color = EditorTokens.Hint)
    } else {
        Text("Tap a sticker to put it on the photo", color = EditorTokens.Hint)
    }
}
