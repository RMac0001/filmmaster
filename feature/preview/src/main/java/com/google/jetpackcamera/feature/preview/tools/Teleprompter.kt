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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.jetpackcamera.feature.preview.pro.LabeledChips
import com.google.jetpackcamera.settings.keep.TeleprompterSettings
import com.google.jetpackcamera.ui.components.capture.PanelChip
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private object PrompterTokens {
    val Sizes = listOf("Small" to 20, "Medium" to 28, "Large" to 36, "Extra Large" to 46)
    val Background = Color.Black.copy(alpha = 0.55f)
    val Button = Color.White.copy(alpha = 0.18f)
    val Shape = RoundedCornerShape(18.dp)
    val Height = 210.dp

    /** Empty space above the first line, so it starts in the middle of the box. */
    val Lead = 70.dp
    const val LINE_HEIGHT = 1.3f
    const val MIN_WPM = 60f
    const val MAX_WPM = 240f
}

/** Camera Tools' Teleprompter rows, in Video. */
@Composable
internal fun TeleprompterSection(
    on: Boolean,
    onChange: (Boolean) -> Unit,
    settings: TeleprompterSettings,
    onSettings: (TeleprompterSettings) -> Unit,
    onEdit: () -> Unit
) {
    LabeledChips("Teleprompter") {
        PanelChip("Off", !on) { onChange(false) }
        PanelChip("On", on) { if (settings.script.isBlank()) onEdit() else onChange(true) }
        PanelChip("Script", false, onEdit)
    }
    if (!on) return
    LabeledChips("Text Size") {
        PrompterTokens.Sizes.forEach { (name, size) ->
            PanelChip(name, settings.textSize == size) { onSettings(settings.copy(textSize = size)) }
        }
    }
    var speed by remember(settings.wordsPerMinute) {
        mutableFloatStateOf(settings.wordsPerMinute.toFloat())
    }
    Text("Speed: ${speed.roundToInt()} words a minute", color = Color.White)
    Slider(
        value = speed,
        onValueChange = { speed = it },
        onValueChangeFinished = { onSettings(settings.copy(wordsPerMinute = speed.roundToInt())) },
        valueRange = PrompterTokens.MIN_WPM..PrompterTokens.MAX_WPM,
        modifier = Modifier.semantics { contentDescription = "Teleprompter speed" }
    )
}

/**
 * FilmMaster: the script, scrolling just under the front lens so the eyes stay near it. It is only
 * drawn on the screen, never in the video. Starts with the recording; it can also be played,
 * paused and dragged by hand.
 */
@Composable
internal fun Teleprompter(
    settings: TeleprompterSettings,
    recording: Boolean,
    modifier: Modifier = Modifier
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(false) }
    val speed by rememberUpdatedState(settings.wordsPerMinute)
    val words = remember(settings.script) {
        settings.script.split(Regex("\\s+")).count { it.isNotEmpty() }.coerceAtLeast(1)
    }
    LaunchedEffect(recording) {
        if (recording) scroll.scrollTo(0)
        playing = recording
    }
    LaunchedEffect(playing, words) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        // Scrolling moves whole pixels, so what's left over is carried to the next frame.
        var owed = 0f
        while (true) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1e9f
            last = now
            // The whole script passes in the time it takes to say it.
            owed += scroll.maxValue * speed / 60f / words * seconds
            val whole = owed.toInt()
            // A finger dragging the text goes first.
            if (whole > 0) {
                owed -= whole
                if (!scroll.isScrollInProgress) scroll.dispatchRawDelta(whole.toFloat())
            }
            if (scroll.maxValue > 0 && scroll.value >= scroll.maxValue) {
                playing = false
                break
            }
        }
    }
    Box(modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 56.dp)
                .fillMaxWidth()
                .clip(PrompterTokens.Shape)
                .background(PrompterTokens.Background)
        ) {
            Column(
                Modifier
                    .height(PrompterTokens.Height)
                    // Scrolling text may otherwise be drawn a little above the box.
                    .clip(RectangleShape)
                    .verticalScroll(scroll)
                    .padding(horizontal = 16.dp)
            ) {
                Spacer(Modifier.height(PrompterTokens.Lead))
                Text(
                    settings.script,
                    color = Color.White,
                    fontSize = settings.textSize.sp,
                    lineHeight = (settings.textSize * PrompterTokens.LINE_HEIGHT).sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(PrompterTokens.Height - PrompterTokens.Lead))
            }
            Row(
                Modifier.fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                PrompterButton("Restart") { scope.launch { scroll.scrollTo(0) } }
                PrompterButton(if (playing) "Pause" else "Play") { playing = !playing }
            }
        }
    }
}

@Composable
private fun PrompterButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        modifier = Modifier
            .clip(CircleShape)
            .background(PrompterTokens.Button)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp)
    )
}

/** The script, full screen, to type or paste. */
@Composable
internal fun ScriptEditor(script: String, onDone: (String) -> Unit, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf(script) }
    BackHandler { onDone(text) }
    Column(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(enabled = false) {}
            .statusBarsPadding()
            .imePadding()
            .padding(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Script", color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = { text = "" }) { Text("Clear", color = Color.White) }
            TextButton(onClick = { onDone(text) }) { Text("Save", color = Color.White) }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text("Type or paste what you want to say") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            ),
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
    }
}
