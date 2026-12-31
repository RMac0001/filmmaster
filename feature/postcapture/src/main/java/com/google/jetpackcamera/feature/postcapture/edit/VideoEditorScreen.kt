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
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import com.google.jetpackcamera.core.camera.edit.EyeAim
import com.google.jetpackcamera.core.camera.edit.EyeContact
import com.google.jetpackcamera.core.camera.edit.SlowPart
import com.google.jetpackcamera.core.camera.looks.Filters
import com.google.jetpackcamera.feature.postcapture.R
import com.google.jetpackcamera.ui.components.capture.PanelChip
import java.util.Locale
import kotlin.math.roundToInt

/** FilmMaster: the video editor. */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoEditorScreen(
    state: VideoEditorState,
    viewModel: VideoEditorViewModel,
    onSaved: (Uri) -> Unit
) {
    var shape by remember { mutableStateOf(CropShape.FREE) }
    val edit = state.edit
    val facts = state.facts
    EditorFrame(
        changed = edit != state.opening,
        busy = state.saving?.let { "Saving a copy… ${(it * 100).roundToInt()}%" }
            ?: state.finding?.let { "Finding where the eyes look…" },
        progress = state.saving ?: state.finding,
        onCancelBusy = viewModel::cancelBusy,
        message = state.message,
        canUndo = state.canUndo,
        canRedo = state.canRedo,
        onUndo = viewModel::undo,
        onRedo = viewModel::redo,
        onSave = { viewModel.save(onSaved) },
        onClose = viewModel::close,
        picture = {
            var box by remember { mutableStateOf(IntSize.Zero) }
            Box(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { box = it }
            ) {
                if (facts == null) {
                    if (state.message == null) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                    return@Box
                }
                LaunchedEffect(box, state.player) { viewModel.startPreview(box) }
                ContentFrame(player = state.player, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier
                        .fillMaxSize()
                        .holdToCompare(state.tool != VideoEditTool.CROP, viewModel::compare) {
                            viewModel.playOrPause()
                        }
                )
                if (state.tool == VideoEditTool.CROP && state.preview != null) {
                    val (w, h) = edit.geometry.turnedSize(facts.width, facts.height)
                    CropOverlay(
                        crop = edit.geometry.crop,
                        ratio = shape.ratio,
                        picture = fitted(w, h, state.preview, box),
                        onChange = { crop ->
                            viewModel.edit(finished = false) {
                                it.copy(geometry = it.geometry.copy(crop = crop))
                            }
                        },
                        onFinished = viewModel::finishStep
                    )
                }
            }
        },
        panel = {
            if (facts == null) return@EditorFrame
            if (state.tool != VideoEditTool.TRIM) PlayRow(state, viewModel)
            when (state.tool) {
                VideoEditTool.TRIM -> TrimPanel(state, viewModel)
                VideoEditTool.CROP -> CropPanel(
                    geometry = edit.geometry,
                    shape = shape,
                    onShape = { chosen ->
                        shape = chosen
                        val (w, h) = edit.geometry.turnedSize(facts.width, facts.height)
                        chosen.ratio?.let { ratio ->
                            val crop = centeredCrop(ratio, w, h)
                            viewModel.edit { it.copy(geometry = it.geometry.copy(crop = crop)) }
                        }
                    },
                    onChange = { finished, change ->
                        viewModel.edit(finished) { it.copy(geometry = change(it.geometry)) }
                    },
                    onFinished = viewModel::finishStep,
                    onTurned = { shape = CropShape.FREE }
                )
                VideoEditTool.ADJUST -> AdjustPanel(
                    look = edit.look,
                    onChange = { look -> viewModel.edit(finished = false) { it.copy(look = look) } },
                    onFinished = viewModel::finishStep
                )
                VideoEditTool.FILTERS -> {
                    val mine by viewModel.myFilters.collectAsState()
                    FilterPanel(
                        look = edit.look,
                        filters = Filters.BUILT_IN + mine,
                        onChange = { finished, look ->
                            viewModel.edit(finished) { it.copy(look = look) }
                        },
                        onFinished = viewModel::finishStep
                    )
                }
                VideoEditTool.TEXTURE -> TexturePanel(
                    look = edit.look,
                    onChange = { finished, look ->
                        viewModel.edit(finished) { it.copy(look = look) }
                    },
                    onFinished = viewModel::finishStep
                )
                VideoEditTool.SLOW -> SlowPanel(state, viewModel)
                VideoEditTool.BLUR -> BlurPanel(
                    blur = edit.blur,
                    hint = "Works on videos with people in them",
                    onChange = { blur -> viewModel.edit { it.copy(blur = blur) } }
                )
                VideoEditTool.EYES -> EyesPanel(edit.eyes, viewModel)
            }
        },
        tabs = {
            VideoEditTool.entries.forEach { tool ->
                if (tool != VideoEditTool.SLOW || (facts?.slowedBy ?: 1) > 1) {
                    PanelChip(tool.label, state.tool == tool) { viewModel.choose(tool) }
                }
            }
        }
    )
}

@Composable
private fun PlayButton(state: VideoEditorState, viewModel: VideoEditorViewModel) {
    IconButton(onClick = viewModel::playOrPause) {
        Icon(
            painter = painterResource(
                if (state.playing) R.drawable.ic_fm_pause else R.drawable.ic_fm_play
            ),
            contentDescription = if (state.playing) "Pause" else "Play",
            tint = Color.White
        )
    }
}

/** Playing and seeking within the trimmed part. */
@Composable
private fun PlayRow(state: VideoEditorState, viewModel: VideoEditorViewModel) {
    val start = state.edit.startMillis
    val end = state.edit.endMillis ?: state.facts?.millis ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        PlayButton(state, viewModel)
        Slider(
            value = state.position.coerceIn(start, end).toFloat(),
            onValueChange = { viewModel.seek(it.toLong()) },
            valueRange = start.toFloat()..end.toFloat(),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "Position" }
        )
    }
}

private enum class EyeSlider(val label: String) {
    STRENGTH("Strength"),
    UP("Up / Down"),
    RIGHT("Left / Right")
}

@Composable
private fun EyesPanel(eyes: EyeContact?, viewModel: VideoEditorViewModel) {
    var slider by remember { mutableStateOf(EyeSlider.STRENGTH) }
    ChipRow {
        PanelChip("Off", eyes == null) { viewModel.aimEyes(null) }
        PanelChip("Auto", eyes?.aim == EyeAim.USUAL) { viewModel.aimEyes(EyeAim.USUAL) }
        PanelChip("Looking at Lens Here", eyes?.aim == EyeAim.LENS) {
            viewModel.aimEyes(EyeAim.LENS)
        }
    }
    if (eyes == null) {
        Text(
            "Turns the eyes toward the lens. Auto suits someone reading the screen.",
            color = EditorTokens.Hint,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        return
    }
    ChipRow {
        EyeSlider.entries.forEach { PanelChip(it.label, slider == it) { slider = it } }
    }
    fun change(eyes: EyeContact) = viewModel.edit(finished = false) { it.copy(eyes = eyes) }
    val trim = eyes.trim
    when (slider) {
        EyeSlider.STRENGTH -> EditorSlider(
            label = "Strength",
            shown = "${(eyes.strength * 100).roundToInt()}%",
            value = eyes.strength,
            range = 0f..1f,
            onChange = { change(eyes.copy(strength = it)) },
            onFinished = viewModel::finishStep
        )
        EyeSlider.UP -> EditorSlider(
            label = "Up",
            shown = "${trim.up.roundToInt()}°",
            value = trim.up,
            range = -EyeContact.MAX_TRIM_UP..EyeContact.MAX_TRIM_UP,
            onChange = { change(eyes.copy(trim = trim.copy(up = it))) },
            onFinished = viewModel::finishStep
        )
        EyeSlider.RIGHT -> EditorSlider(
            label = "Right",
            shown = "${trim.right.roundToInt()}°",
            value = trim.right,
            range = -EyeContact.MAX_TRIM_RIGHT..EyeContact.MAX_TRIM_RIGHT,
            onChange = { change(eyes.copy(trim = trim.copy(right = it))) },
            onFinished = viewModel::finishStep
        )
    }
}

/** Where a [width] x [height] picture sits when fitted into [preview], and that into [box]. */
internal fun fitted(width: Int, height: Int, preview: IntSize, box: IntSize): Rect {
    val outer = fitted(preview.width, preview.height, box)
    val inner = fitted(width, height, preview)
    val scale = outer.width / preview.width
    return Rect(
        outer.left + inner.left * scale,
        outer.top + inner.top * scale,
        outer.left + inner.right * scale,
        outer.top + inner.bottom * scale
    )
}

/** FilmMaster: Phase 8, which part of a slow-motion video stays slow. */
@Composable
private fun SlowPanel(state: VideoEditorState, viewModel: VideoEditorViewModel) {
    val facts = state.facts ?: return
    val start = state.edit.startMillis
    val end = state.edit.endMillis ?: facts.millis
    val slow = state.edit.slow
    ChipRow {
        PanelChip("All Slow", slow == null) { viewModel.edit { it.copy(slow = null) } }
        PanelChip("Part Slow", slow != null) {
            // The middle half, to be moved.
            val quarter = (end - start) / 4
            viewModel.edit {
                it.copy(slow = SlowPart(start + quarter, end - quarter, facts.slowedBy))
            }
        }
    }
    if (slow == null) {
        Text("Part Slow plays the rest at normal speed", color = EditorTokens.Hint)
        return
    }
    val from = slow.startMillis.coerceIn(start, end)
    val to = slow.endMillis.coerceIn(from, end)
    RangeSlider(
        value = from.toFloat()..to.toFloat(),
        onValueChange = { range ->
            val (newFrom, newTo) = trimmed(
                range.start.toLong(), range.endInclusive.toLong(), from, to, end
            )
            viewModel.edit(finished = false) {
                it.copy(slow = slow.copy(startMillis = newFrom, endMillis = newTo))
            }
            viewModel.seek(if (newFrom != from) newFrom else newTo)
        },
        onValueChangeFinished = viewModel::finishStep,
        valueRange = start.toFloat()..end.toFloat(),
        modifier = Modifier.semantics { contentDescription = "Slow part" }
    )
    val length = (to - from) + (end - start - (to - from)) / slow.times
    Text(
        "Slow from ${seconds(from)} to ${seconds(to)}. The video becomes ${seconds(length)} long.",
        color = EditorTokens.Hint
    )
}

/** The strip of pictures with a handle at each end. */
@Composable
private fun TrimPanel(state: VideoEditorState, viewModel: VideoEditorViewModel) {
    val length = state.facts?.millis ?: return
    val start = state.edit.startMillis
    val end = state.edit.endMillis ?: length
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .drawWithContent {
                drawContent()
                val left = size.width * start / length
                val right = size.width * end / length
                val shade = Color.Black.copy(alpha = 0.65f)
                drawRect(shade, size = Size(left, size.height))
                drawRect(shade, Offset(right, 0f), Size(size.width - right, size.height))
                val at = size.width * state.position / length
                drawLine(Color.White, Offset(at, 0f), Offset(at, size.height), 2.dp.toPx())
            }
    ) {
        state.strip.forEach {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
            )
        }
        repeat(8 - state.strip.size) { Spacer(Modifier.weight(1f)) }
    }
    RangeSlider(
        value = start.toFloat()..end.toFloat(),
        onValueChange = { range ->
            // Shows the frame at the handle being moved.
            val (newStart, newEnd) = trimmed(
                range.start.toLong(), range.endInclusive.toLong(), start, end, length
            )
            viewModel.edit(finished = false) {
                it.copy(startMillis = newStart, endMillis = newEnd.takeIf { end -> end < length })
            }
            viewModel.seek(if (newStart != start) newStart else (newEnd - 40).coerceAtLeast(0))
        },
        onValueChangeFinished = viewModel::finishStep,
        valueRange = 0f..length.toFloat(),
        modifier = Modifier.semantics { contentDescription = "Trim" }
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlayButton(state, viewModel)
        PanelChip("Mute", state.edit.muted) { viewModel.edit { it.copy(muted = !it.muted) } }
        Text(
            "${seconds(start)} – ${seconds(end)}  (${seconds(end - start)})",
            color = EditorTokens.Hint
        )
    }
}

/** The new start and end, at least [SHORTEST_MILLIS] apart; the handle that moved gives way. */
internal fun trimmed(
    start: Long,
    end: Long,
    oldStart: Long,
    oldEnd: Long,
    length: Long
): Pair<Long, Long> {
    val least = minOf(SHORTEST_MILLIS, length)
    return when {
        end - start >= least -> start to end
        start != oldStart -> (oldEnd - least).coerceAtLeast(0) to oldEnd
        else -> oldStart to (oldStart + least).coerceAtMost(length)
    }
}

private fun seconds(millis: Long): String =
    String.format(Locale.US, "%d:%04.1f", millis / 60_000, millis % 60_000 / 1000f)
