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
package com.google.jetpackcamera.feature.preview.pro

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.model.ProPreset

// FilmMaster: Pro presets and the dial editor (Phase 2 group 4).

/**
 * Saved presets: tap one to load it, Save to store the current settings under a name, Edit to
 * delete presets.
 */
@Composable
internal fun PresetsRow(
    presets: List<ProPreset>,
    onSave: (String) -> Unit,
    onLoad: (ProPreset) -> Unit,
    onDelete: (ProPreset) -> Unit
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    LabeledChips("Presets") {
        presets.forEach { preset ->
            if (deleting) {
                PanelChip("✕ ${preset.name}", false) { onDelete(preset) }
            } else {
                PanelChip(preset.name, false) { onLoad(preset) }
            }
        }
        if (deleting) {
            PanelChip("Done", true) { deleting = false }
        } else {
            PanelChip("+ Save", naming) { naming = !naming }
            if (presets.isNotEmpty()) PanelChip("Edit", false) { deleting = true }
        }
    }
    if (naming) {
        fun save() {
            if (name.isNotBlank()) {
                onSave(name)
                name = ""
                naming = false
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_NAME_LENGTH) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Preset name") },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { save() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            TextButton(onClick = { save() }) { Text("Save", color = Color.White) }
        }
    }
}

/** Choose which dials show in the Pro section, and their order. */
@Composable
internal fun DialEditor(
    shown: List<ProDial>,
    onChange: (List<ProDial>) -> Unit,
    onDone: () -> Unit
) {
    // Shown dials first, in their order, then the hidden ones.
    val all = shown + ProDial.entries.filterNot { it in shown }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(ProTokens.PanelShape)
            .background(ProTokens.PanelBackground)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        all.forEach { dial ->
            val visible = dial in shown
            val index = shown.indexOf(dial)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = visible,
                    onCheckedChange = { on ->
                        onChange(if (on) shown + dial else shown - dial)
                    },
                    colors = CheckboxDefaults.colors(
                        checkedColor = Color.White,
                        checkmarkColor = Color.Black,
                        uncheckedColor = Color.White
                    )
                )
                Text(dial.title, color = Color.White, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { onChange(shown.swap(index, index - 1)) },
                    enabled = visible && index > 0
                ) { Text("▲", color = if (visible && index > 0) Color.White else Dim) }
                TextButton(
                    onClick = { onChange(shown.swap(index, index + 1)) },
                    enabled = visible && index < shown.lastIndex
                ) { Text("▼", color = if (visible && index < shown.lastIndex) Color.White else Dim) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onChange(ProDial.entries) }) {
                Text("Reset", color = Color.White)
            }
            TextButton(onClick = onDone) { Text("Done", color = Color.White) }
        }
    }
}

private fun <T> List<T>.swap(i: Int, j: Int): List<T> = toMutableList().apply {
    val item = this[i]
    this[i] = this[j]
    this[j] = item
}

private val Dim = Color.White.copy(alpha = 0.3f)
private const val MAX_NAME_LENGTH = 24
