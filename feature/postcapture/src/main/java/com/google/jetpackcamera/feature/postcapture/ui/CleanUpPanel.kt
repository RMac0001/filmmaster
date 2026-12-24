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
package com.google.jetpackcamera.feature.postcapture.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.cleanup.CleanUpChoices
import com.google.jetpackcamera.feature.postcapture.CleanUpState
import kotlin.math.roundToInt

private object CleanUpTokens {
    val Panel = Color.Black.copy(alpha = 0.85f)
    val Shape = RoundedCornerShape(20.dp)
    val Hint = Color.White.copy(alpha = 0.7f)
    val LabelWidth = 150.dp

    /** The voice can also be made louder than recorded. */
    const val MAX_VOICE = 2f
}

/** FilmMaster: opens the Clean Up panel. */
@Composable
internal fun CleanUpButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) { Text("Clean Up", color = Color.White) }
}

/** FilmMaster: opens the editor. */
@Composable
internal fun EditButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) { Text("Edit", color = Color.White) }
}

/** FilmMaster: Clean Up for a video: picture switches, sound levels, and Save Copy. */
@Composable
internal fun CleanUpPanel(
    state: CleanUpState,
    onChoose: (CleanUpChoices) -> Unit,
    onListen: (Boolean) -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)
    val choices = state.choices
    val ready = state.sound is CleanUpState.Sound.Ready
    val saving = state.saving
    Box(modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(12.dp)
                .fillMaxWidth()
                .clip(CleanUpTokens.Shape)
                .background(CleanUpTokens.Panel)
                // Taps on the panel don't reach the video.
                .clickable(enabled = false) {}
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Clean Up",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) {
                    Text(if (saving != null) "Cancel" else "Close", color = Color.White)
                }
            }
            if (saving != null) {
                Text("Saving a copy…", color = Color.White)
                LinearProgressIndicator(progress = { saving }, modifier = Modifier.fillMaxWidth())
                return@Column
            }
            SwitchRow("Reduce Noise", choices.reduceNoise) {
                onChoose(choices.copy(reduceNoise = it))
            }
            SwitchRow("Brighten Shadows", choices.brightenShadows) {
                onChoose(choices.copy(brightenShadows = it))
            }
            when (val sound = state.sound) {
                is CleanUpState.Sound.Splitting -> {
                    Text("Finding the voice…", color = CleanUpTokens.Hint)
                    LinearProgressIndicator(
                        progress = { sound.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                CleanUpState.Sound.None ->
                    Text("This video has no sound to change", color = CleanUpTokens.Hint)
                CleanUpState.Sound.Ready -> {
                    LevelRow("Voice", choices.levels.voice, CleanUpTokens.MAX_VOICE) {
                        onChoose(choices.copy(levels = choices.levels.copy(voice = it)))
                    }
                    LevelRow("Background", choices.levels.background, 1f) {
                        onChoose(choices.copy(levels = choices.levels.copy(background = it)))
                    }
                }
            }
            if (state.failed) Text("Couldn't save the copy", color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ready) {
                    TextButton(onClick = { onListen(!state.listening) }) {
                        Text(if (state.listening) "Stop" else "Listen", color = Color.White)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = onSave,
                    // Not before the voice is found: the levels would be left out.
                    enabled = state.sound !is CleanUpState.Sound.Splitting &&
                        (choices.changesPicture || (ready && choices.changesSound))
                ) { Text("Save Copy") }
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, modifier = Modifier.weight(1f))
        Switch(
            checked = on,
            onCheckedChange = onChange,
            modifier = Modifier.semantics { contentDescription = label }
        )
    }
}

@Composable
private fun LevelRow(label: String, level: Float, max: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$label ${(level * 100).roundToInt()}%",
            color = Color.White,
            modifier = Modifier.width(CleanUpTokens.LabelWidth)
        )
        Slider(
            value = level,
            onValueChange = onChange,
            valueRange = 0f..max,
            modifier = Modifier.weight(1f).semantics { contentDescription = "$label level" }
        )
    }
}
