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

import androidx.compose.runtime.Composable
import com.google.jetpackcamera.core.camera.edit.EditLook
import com.google.jetpackcamera.core.camera.looks.Texture
import com.google.jetpackcamera.ui.components.capture.PanelChip
import kotlin.math.roundToInt

/** FilmMaster: Phase 8, film grain and textures, for photos and videos. */
@Composable
internal fun TexturePanel(
    look: EditLook,
    onChange: (finished: Boolean, EditLook) -> Unit,
    onFinished: () -> Unit
) {
    EditorSlider(
        label = "Grain",
        shown = "${(look.grain * 100).roundToInt()}%",
        value = look.grain,
        range = 0f..1f,
        onChange = { onChange(false, look.copy(grain = it)) },
        onFinished = onFinished
    )
    ChipRow {
        Texture.entries.forEach { texture ->
            PanelChip(texture.label, look.texture == texture) {
                onChange(true, look.copy(texture = texture))
            }
        }
    }
    if (look.texture != Texture.NONE) {
        EditorSlider(
            label = "Strength",
            shown = "${(look.textureStrength * 100).roundToInt()}%",
            value = look.textureStrength,
            range = 0f..1f,
            onChange = { onChange(false, look.copy(textureStrength = it)) },
            onFinished = onFinished
        )
    }
}
