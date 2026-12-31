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

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.google.jetpackcamera.core.camera.portrait.BlurStyle
import com.google.jetpackcamera.core.camera.portrait.PORTRAIT_F_NUMBERS
import com.google.jetpackcamera.core.camera.portrait.PortraitLight
import com.google.jetpackcamera.core.camera.portrait.PortraitSettings
import com.google.jetpackcamera.ui.components.capture.PanelChip

/** FilmMaster: Phase 8, the lens blur, for photos and videos. [hint] says how to move the focus. */
@Composable
internal fun BlurPanel(
    blur: PortraitSettings?,
    hint: String,
    onChange: (PortraitSettings?) -> Unit
) {
    val now = blur ?: PortraitSettings(light = PortraitLight.NATURAL, retouch = false)
    ChipRow {
        PanelChip("Off", blur == null) { onChange(null) }
        PORTRAIT_F_NUMBERS.forEach { f ->
            val label = if (f % 1f == 0f) "f/${f.toInt()}" else "f/$f"
            PanelChip(label, blur?.fNumber == f) { onChange(now.copy(fNumber = f)) }
        }
    }
    if (blur == null) {
        Text("Blurs what is behind the subject, like a fast lens", color = EditorTokens.Hint)
        return
    }
    ChipRow {
        BlurStyle.entries.forEach { style ->
            PanelChip(style.label, blur.style == style) { onChange(blur.copy(style = style)) }
        }
    }
    ChipRow {
        PanelChip("Focus on Subject", !blur.onBackground) {
            onChange(blur.copy(onBackground = false))
        }
        PanelChip("Focus on Background", blur.onBackground) {
            // The light looks are made for the subject.
            onChange(blur.copy(onBackground = true, light = PortraitLight.NATURAL))
        }
    }
    Text(hint, color = EditorTokens.Hint)
}
