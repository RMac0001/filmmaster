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

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.edit.Backdrop
import com.google.jetpackcamera.ui.components.capture.PanelChip
import kotlin.math.roundToInt

/** FilmMaster: the plain backgrounds offered. */
private enum class BackdropColor(val label: String, val color: Int) {
    WHITE("White", 0xFFFFFFFF.toInt()),
    BLACK("Black", 0xFF000000.toInt()),
    GRAY("Gray", 0xFF9AA0A6.toInt()),
    RED("Red", 0xFFD93025.toInt()),
    ORANGE("Orange", 0xFFF29900.toInt()),
    YELLOW("Yellow", 0xFFFDD663.toInt()),
    GREEN("Green", 0xFF1E8E3E.toInt()),
    BLUE("Blue", 0xFF1A73E8.toInt()),
    PURPLE("Purple", 0xFF8430CE.toInt()),
    PINK("Pink", 0xFFFF8BCB.toInt())
}

/** What can be done with the subject by itself. */
internal enum class CutoutUse(val label: String) {
    SAVE("Save Cutout"),
    SHARE("Share Cutout"),
    STICKER("Add to My Stickers")
}

private const val FIRST_BLUR = 0.4f

@Composable
internal fun BackgroundPanel(
    backdrop: Backdrop,
    onChange: (finished: Boolean, Backdrop) -> Unit,
    onFinished: () -> Unit,
    onPhoto: (Uri) -> Unit,
    onCutout: (CutoutUse) -> Unit
) {
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(onPhoto) }
    ChipRow {
        PanelChip("Original", backdrop == Backdrop.Original) { onChange(true, Backdrop.Original) }
        PanelChip("Transparent", backdrop == Backdrop.Clear) { onChange(true, Backdrop.Clear) }
        PanelChip("Blur", backdrop is Backdrop.Blur) { onChange(true, Backdrop.Blur(FIRST_BLUR)) }
        PanelChip("Color", backdrop is Backdrop.Solid) {
            onChange(true, Backdrop.Solid(BackdropColor.WHITE.color))
        }
        PanelChip("Photo", backdrop is Backdrop.Photo) {
            picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        }
    }
    when (backdrop) {
        is Backdrop.Blur -> EditorSlider(
            label = "Blur",
            shown = "${(backdrop.amount * 100).roundToInt()}",
            value = backdrop.amount,
            range = 0.05f..1f,
            onChange = { onChange(false, Backdrop.Blur(it)) },
            onFinished = onFinished
        )
        is Backdrop.Solid -> ChipRow {
            BackdropColor.entries.forEach {
                PanelChip(it.label, backdrop.color == it.color) {
                    onChange(true, Backdrop.Solid(it.color))
                }
            }
        }
        Backdrop.Original -> Text(
            "Put something else behind the subject, or cut it out",
            color = EditorTokens.Hint
        )
        else -> Text("Tap a subject to leave it out or put it back", color = EditorTokens.Hint)
    }
    ChipRow { CutoutUse.entries.forEach { PanelChip(it.label, false) { onCutout(it) } } }
}

/** Gray squares where a see-through [picture] is on the screen. */
internal fun Modifier.checkered(on: Boolean, picture: Rect): Modifier = if (!on) {
    this
} else {
    drawBehind {
        val side = 12.dp.toPx()
        drawRect(Color(0xFF6B6B6B), picture.topLeft, picture.size)
        clipRect(picture.left, picture.top, picture.right, picture.bottom) {
            for (row in 0..(picture.height / side).toInt()) {
                for (column in row % 2..(picture.width / side).toInt() step 2) {
                    drawRect(
                        Color(0xFF9A9A9A),
                        picture.topLeft + Offset(column * side, row * side),
                        Size(side, side)
                    )
                }
            }
        }
    }
}
