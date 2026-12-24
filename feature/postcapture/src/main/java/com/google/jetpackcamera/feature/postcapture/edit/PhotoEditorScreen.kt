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

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.edit.Adjustment
import com.google.jetpackcamera.core.camera.edit.Backdrop
import com.google.jetpackcamera.core.camera.edit.EditGeometry
import com.google.jetpackcamera.core.camera.edit.EditLook
import com.google.jetpackcamera.core.camera.looks.Filters
import com.google.jetpackcamera.core.camera.looks.PhotoFilter
import kotlin.math.min
import kotlin.math.roundToInt

internal object EditorTokens {
    val Hint = Color.White.copy(alpha = 0.7f)
    val LabelWidth = 150.dp
    val PanelHeight = 132.dp
    const val MAX_STRAIGHTEN = 45f
    const val BRUSH = 16f
}

/** FilmMaster: the photo editor. */
@Composable
internal fun PhotoEditorScreen(
    state: PhotoEditorState,
    viewModel: PhotoEditorViewModel,
    onSaved: (Uri) -> Unit
) {
    var shape by remember { mutableStateOf(CropShape.FREE) }
    var sticker by remember { mutableIntStateOf(-1) }
    val context = LocalContext.current
    var brush by remember { mutableFloatStateOf(EditorTokens.BRUSH) }
    val edit = state.edit
    EditorFrame(
        changed = edit != state.opening,
        busy = state.busy,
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
                val shown = state.shown
                if (shown == null) {
                    if (state.message == null) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                    return@Box
                }
                Image(
                    bitmap = shown.asImageBitmap(),
                    contentDescription = "Edited photo",
                    modifier = Modifier
                        .fillMaxSize()
                        .checkered(
                            edit.backdrop == Backdrop.Clear,
                            fitted(shown.width, shown.height, box)
                        )
                        .holdToCompare(
                            state.tool !in listOf(EditTool.CROP, EditTool.ERASE, EditTool.STICKERS),
                            viewModel::compare
                        ) { at ->
                            if (state.tool != EditTool.BACKGROUND && state.tool != EditTool.BLUR) {
                                return@holdToCompare
                            }
                            val place = fitted(shown.width, shown.height, box)
                            val x = (at.x - place.left) / place.width
                            val y = (at.y - place.top) / place.height
                            val m = edit.geometry.toSource(state.width, state.height)
                            val sourceX = m[0] * x + m[1] * y + m[2]
                            val sourceY = m[3] * x + m[4] * y + m[5]
                            if (state.tool == EditTool.BLUR) {
                                viewModel.focusAt(sourceX, sourceY)
                            } else {
                                viewModel.switchSubject(sourceX, sourceY)
                            }
                        }
                )
                if (state.tool == EditTool.CROP) {
                    CropOverlay(
                        crop = edit.geometry.crop,
                        ratio = shape.ratio,
                        picture = fitted(shown.width, shown.height, box),
                        onChange = { crop ->
                            viewModel.edit(finished = false) {
                                it.copy(geometry = it.geometry.copy(crop = crop))
                            }
                        },
                        onFinished = viewModel::finishStep
                    )
                }
                if (state.tool == EditTool.STICKERS) {
                    StickerOverlay(
                        stickers = edit.stickers,
                        chosen = sticker,
                        geometry = edit.geometry,
                        width = state.width,
                        height = state.height,
                        picture = fitted(shown.width, shown.height, box),
                        onChoose = { sticker = it },
                        onChange = { i, moved ->
                            viewModel.edit(finished = false) {
                                it.copy(
                                    stickers = it.stickers.mapIndexed { n, s -> if (n == i) moved else s }
                                )
                            }
                        },
                        onFinished = viewModel::finishStep
                    )
                }
                val marks = state.marks
                if (state.tool == EditTool.ERASE && marks != null) {
                    EraseOverlay(
                        marks = marks,
                        change = state.marksChange,
                        toSource = edit.geometry.toSource(state.width, state.height),
                        picture = fitted(shown.width, shown.height, box),
                        brush = brush.dp,
                        onMark = viewModel::mark,
                        onTap = viewModel::markAt
                    )
                }
            }
        },
        panel = {
            when (state.tool) {
                EditTool.CROP -> CropPanel(
                    geometry = edit.geometry,
                    shape = shape,
                    onShape = { chosen ->
                        shape = chosen
                        val (w, h) = edit.geometry.turnedSize(state.width, state.height)
                        val crop = chosen.ratio?.let { centeredCrop(it, w, h) }
                        if (crop != null) {
                            viewModel.edit { it.copy(geometry = it.geometry.copy(crop = crop)) }
                        }
                    },
                    onChange = { finished, change ->
                        viewModel.edit(finished) { it.copy(geometry = change(it.geometry)) }
                    },
                    onFinished = viewModel::finishStep,
                    onTurned = { shape = CropShape.FREE }
                )
                EditTool.ADJUST -> AdjustPanel(
                    look = edit.look,
                    onChange = { look -> viewModel.edit(finished = false) { it.copy(look = look) } },
                    onFinished = viewModel::finishStep
                )
                EditTool.TEXTURE -> TexturePanel(
                    look = edit.look,
                    onChange = { finished, look ->
                        viewModel.edit(finished) { it.copy(look = look) }
                    },
                    onFinished = viewModel::finishStep
                )
                EditTool.BLUR -> BlurPanel(
                    blur = edit.blur?.settings,
                    hint = "Tap a person or thing to focus on it, or tap the background",
                    onChange = viewModel::setBlur
                )
                EditTool.BACKGROUND -> BackgroundPanel(
                    backdrop = edit.backdrop,
                    onChange = viewModel::setBackdrop,
                    onFinished = viewModel::finishStep,
                    onPhoto = viewModel::setBackdropPhoto,
                    onCutout = { use -> viewModel.useCutout(use) { context.sharePicture(it) } }
                )
                EditTool.STICKERS -> StickerPanel(
                    chosen = edit.stickers.getOrNull(sticker),
                    onAdd = { art ->
                        sticker = edit.stickers.size
                        viewModel.edit {
                            it.copy(
                                stickers = it.stickers +
                                    newSticker(art, it.geometry, state.width, state.height)
                            )
                        }
                    },
                    onRemove = {
                        viewModel.edit {
                            it.copy(stickers = it.stickers.filterIndexed { i, _ -> i != sticker })
                        }
                        sticker = -1
                    }
                )
                EditTool.ERASE -> ErasePanel(
                    brush = brush,
                    ready = state.marksChange >= 0 && state.marks?.isEmpty == false,
                    onBrush = { brush = it },
                    onClear = { viewModel.mark { it.clear() } },
                    onErase = viewModel::erase
                )
                EditTool.FILTERS -> {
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
            }
        },
        tabs = {
            EditTool.entries.forEach { tool ->
                EditorChip(tool.label, state.tool == tool) { viewModel.choose(tool) }
            }
        }
    )
}

/** Where a [width] x [height] picture sits when fitted into [box]. */
internal fun fitted(width: Int, height: Int, box: IntSize): Rect {
    val scale = min(box.width.toFloat() / width, box.height.toFloat() / height)
    val size = Size(width * scale, height * scale)
    return Rect(Offset((box.width - size.width) / 2, (box.height - size.height) / 2), size)
}

private fun Context.sharePicture(picture: Uri) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, picture)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser shows a preview from the clip data.
    send.clipData = ClipData.newRawUri(null, picture)
    startActivity(Intent.createChooser(send, null))
}

/** Shows the original while the picture is held; a quick tap goes to [onTap]. */
@Composable
internal fun Modifier.holdToCompare(
    on: Boolean,
    onCompare: (Boolean) -> Unit,
    onTap: (Offset) -> Unit
): Modifier {
    val tap by rememberUpdatedState(onTap)
    return if (!on) {
        this
    } else {
        pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    // A pair, to tell a finger that slid off (null) from one that is still down.
                    waitForUpOrCancellation() to Unit
                }
                if (up != null) {
                    up.first?.let { tap(it.position) }
                    return@awaitEachGesture
                }
                onCompare(true)
                try {
                    waitForUpOrCancellation()
                } finally {
                    onCompare(false)
                }
            }
        }
    }
}

/** The editor's frame, for photos and videos: the bar on top, the picture, a panel and the tabs. */
@Composable
internal fun EditorFrame(
    changed: Boolean,
    busy: String?,
    message: String?,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    picture: @Composable () -> Unit,
    panel: @Composable () -> Unit,
    tabs: @Composable () -> Unit,
    progress: Float? = null,
    /** Offered while busy, if given. */
    onCancelBusy: (() -> Unit)? = null
) {
    var leaving by remember { mutableStateOf(false) }
    fun leave() {
        if (changed) leaving = true else onClose()
    }
    BackHandler {
        if (busy == null) leave() else onCancelBusy?.invoke()
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Discard Changes?") },
            text = { Text("Your original is safe either way.") },
            confirmButton = {
                TextButton(onClick = {
                    leaving = false
                    onClose()
                }) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = { leaving = false }) { Text("Keep Editing") }
            }
        )
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Touches don't reach the viewer underneath.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
            ) {
                TextButton(onClick = { leave() }) { Text("Cancel", color = Color.White) }
                Spacer(Modifier.weight(1f))
                BarButton("Undo", canUndo && busy == null, onUndo)
                BarButton("Redo", canRedo && busy == null, onRedo)
                Spacer(Modifier.weight(1f))
                Button(onClick = onSave, enabled = changed && busy == null) { Text("Save Copy") }
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(8.dp)
            ) { picture() }
            if (message != null) {
                Text(
                    message,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(8.dp)
                )
            }
            Column(
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = EditorTokens.PanelHeight)
                    .padding(horizontal = 16.dp)
            ) { panel() }
            ChipRow(Modifier.padding(vertical = 8.dp)) { tabs() }
        }
        if (busy != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(enabled = false) {}
                    .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (progress == null) {
                        CircularProgressIndicator()
                    } else {
                        CircularProgressIndicator(progress = { progress })
                    }
                    Text(busy, color = Color.White, modifier = Modifier.padding(12.dp))
                    if (onCancelBusy != null) {
                        TextButton(onClick = onCancelBusy) { Text("Stop", color = Color.White) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(label, color = Color.White.copy(alpha = if (enabled) 1f else 0.35f))
    }
}

/** A row of chips that scrolls sideways when it doesn't fit. */
@Composable
internal fun ChipRow(modifier: Modifier = Modifier, chips: @Composable () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp)
    ) { chips() }
}

@Composable
internal fun EditorChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            labelColor = Color.White,
            selectedLabelColor = Color.Black,
            selectedContainerColor = Color.White
        )
    )
}

/** A named slider with its value. */
@Composable
internal fun EditorSlider(
    label: String,
    shown: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$label $shown",
            color = Color.White,
            modifier = Modifier.width(EditorTokens.LabelWidth)
        )
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = label }
        )
    }
}

@Composable
internal fun CropPanel(
    geometry: EditGeometry,
    shape: CropShape,
    onShape: (CropShape) -> Unit,
    onChange: (finished: Boolean, (EditGeometry) -> EditGeometry) -> Unit,
    onFinished: () -> Unit,
    onTurned: () -> Unit
) {
    ChipRow {
        EditorChip("Rotate", false) {
            onTurned()
            onChange(true) { it.turnedRight() }
        }
        EditorChip("Flip", geometry.flipped) { onChange(true) { it.mirrored() } }
        CropShape.entries.forEach { EditorChip(it.label, shape == it) { onShape(it) } }
        EditorChip("Reset", false) {
            onShape(CropShape.FREE)
            onChange(true) { EditGeometry() }
        }
    }
    EditorSlider(
        label = "Straighten",
        shown = "${geometry.straighten.roundToInt()}°",
        value = geometry.straighten,
        range = -EditorTokens.MAX_STRAIGHTEN..EditorTokens.MAX_STRAIGHTEN,
        onChange = { angle -> onChange(false) { it.copy(straighten = angle) } },
        onFinished = onFinished
    )
}

@Composable
internal fun AdjustPanel(look: EditLook, onChange: (EditLook) -> Unit, onFinished: () -> Unit) {
    var chosen by remember { mutableStateOf(Adjustment.EXPOSURE) }
    ChipRow {
        Adjustment.entries.forEach {
            // A dot marks the ones in use.
            val mark = if (look[it] != 0f) " •" else ""
            EditorChip(it.label + mark, chosen == it) { chosen = it }
        }
    }
    EditorSlider(
        label = chosen.label,
        shown = "${(look[chosen] * 100).roundToInt()}",
        value = look[chosen],
        range = chosen.min..1f,
        onChange = { value ->
            // Easy to put back to nothing.
            val snapped = if (kotlin.math.abs(value) < 0.02f) 0f else value
            onChange(look.with(chosen, snapped))
        },
        onFinished = onFinished
    )
}

@Composable
internal fun FilterPanel(
    look: EditLook,
    filters: List<PhotoFilter>,
    onChange: (finished: Boolean, EditLook) -> Unit,
    onFinished: () -> Unit
) {
    ChipRow {
        EditorChip("Off", look.filter == null) { onChange(true, look.with(null as PhotoFilter?)) }
        filters.forEach { filter ->
            EditorChip(filter.name, look.filter == filter) {
                onChange(true, look.with(filter))
            }
        }
    }
    if (look.filter != null) {
        EditorSlider(
            label = "Strength",
            shown = "${(look.strength * 100).roundToInt()}%",
            value = look.strength,
            range = 0f..1f,
            onChange = { onChange(false, look.copy(strength = it)) },
            onFinished = onFinished
        )
    } else {
        Text("Hold the picture to see the original", color = EditorTokens.Hint)
    }
}

