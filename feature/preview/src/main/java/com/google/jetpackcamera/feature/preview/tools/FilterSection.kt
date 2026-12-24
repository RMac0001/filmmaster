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

import com.google.jetpackcamera.core.camera.looks.Stickers
import com.google.jetpackcamera.core.camera.looks.FaceSticker
import com.google.jetpackcamera.core.camera.looks.MyStickers
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.google.jetpackcamera.core.camera.looks.FilterParams
import com.google.jetpackcamera.core.camera.looks.Filters
import com.google.jetpackcamera.core.camera.looks.PhotoFilter
import com.google.jetpackcamera.feature.preview.pro.LabeledChips
import com.google.jetpackcamera.feature.preview.pro.PanelChip
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "FilterRow"
private const val MAX_NAME_LENGTH = 24
private const val PICKED_PHOTO_SIDE = 512

/**
 * FilmMaster: Camera Tools' Filter row: the built-in filters, then My Filters. "+ From Photo"
 * copies the look of a picked photo, shows it at once and asks for a name.
 */
@Composable
internal fun FilterSection(
    myFilters: List<PhotoFilter>,
    onSave: (PhotoFilter) -> Unit,
    onDelete: (PhotoFilter) -> Unit
) {
    val selected by Filters.selected.collectAsState()
    val strength by Filters.strength.collectAsState()
    var deleting by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<FilterParams?>(null) }
    var failed by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val params = lookOf(context, uri)
                failed = params == null
                if (params != null) {
                    name = generateSequence(1) { it + 1 }.map { "My Filter $it" }
                        .firstNew(myFilters.map { it.name })
                    made = params
                    Filters.select(PhotoFilter(name, params, custom = true))
                }
            }
        }
    }

    LabeledChips("Filter") {
        if (deleting) {
            myFilters.forEach { filter ->
                PanelChip("✕ ${filter.name}", false) {
                    if (selected == filter) Filters.select(null)
                    onDelete(filter)
                    if (myFilters.size == 1) deleting = false
                }
            }
            PanelChip("Done", true) { deleting = false }
        } else {
            PanelChip("Off", selected?.film != false) { Filters.select(null) }
            (Filters.BUILT_IN.filterNot { it.film } + myFilters).forEach { filter ->
                PanelChip(filter.name, selected == filter) { Filters.select(filter) }
            }
            PanelChip("+ From Photo", false) {
                picker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
            if (myFilters.isNotEmpty()) PanelChip("Edit", false) { deleting = true }
        }
    }
    // FilmMaster: Phase 8, the film looks and their grain.
    val grain by Filters.grain.collectAsState()
    LabeledChips("Film Look") {
        PanelChip("Off", selected?.film != true) { Filters.select(null) }
        Filters.BUILT_IN.filter { it.film }.forEach { filter ->
            PanelChip(filter.name, selected == filter) { Filters.select(filter) }
        }
    }
    if (selected != null) {
        LabeledChips("Grain") {
            // A look's own amount lights up the nearest chip.
            val nearest = Filters.GRAINS.minBy { abs(it.second - grain) }
            Filters.GRAINS.forEach { choice ->
                PanelChip(choice.first, choice == nearest) { Filters.setGrain(choice.second) }
            }
        }
    }
    if (failed) Text("Couldn't read that photo.", color = Color.White)
    made?.let { params ->
        fun save() {
            val clean = name.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) return
            val filter = PhotoFilter(clean, params, custom = true)
            onSave(filter)
            Filters.select(filter)
            made = null
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_NAME_LENGTH) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Filter name") },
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
    if (selected != null) {
        LabeledChips("Strength") {
            Filters.STRENGTHS.forEach { value ->
                PanelChip("${(value * 100).roundToInt()}%", strength == value) {
                    Filters.setStrength(value)
                }
            }
        }
    }
}

/**
 * FilmMaster: Camera Tools' Stickers and Doodle rows. [onDraw] opens the drawing screen, and
 * [onOpenAr] AR Doodle. Without [onDraw] (group shots) only AR Doodle is offered.
 */
@Composable
internal fun StickerSection(onDraw: (() -> Unit)?, onOpenAr: () -> Unit) {
    val sticker by Stickers.sticker.collectAsState()
    val strokes by Stickers.strokes.collectAsState()
    // FilmMaster: the ones cut out in the photo editor (Phase 7).
    val mine by MyStickers.all.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { MyStickers.load(context) }
    if (onDraw != null) {
        LabeledChips("Stickers") {
            PanelChip("Off", sticker == null) { Stickers.select(null) }
            FaceSticker.entries.forEach { choice ->
                PanelChip(choice.label, sticker == choice) { Stickers.select(choice) }
            }
            mine.forEach { choice ->
                PanelChip(choice.label, sticker == choice) { Stickers.select(choice) }
            }
        }
    }
    LabeledChips("Doodle") {
        if (onDraw != null) {
            PanelChip("Draw", strokes.isNotEmpty(), onDraw)
            if (strokes.isNotEmpty()) PanelChip("Clear", false) { Stickers.clearDoodle() }
        }
        PanelChip("AR Doodle", false, onOpenAr)
    }
}

private fun Sequence<String>.firstNew(taken: List<String>): String = first { it !in taken }

/** The look of the photo at [uri], or null if it can't be read. */
private suspend fun lookOf(context: Context, uri: Uri): FilterParams? =
    withContext(Dispatchers.Default) {
        try {
            val bitmap = decodeSmall(context, uri)
            FilterParams.fromPhoto(bitmap).also { bitmap.recycle() }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't copy the photo's look", e)
            null
        }
    }

private fun decodeSmall(context: Context, uri: Uri): Bitmap {
    check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) { "Needs Android 9" }
    return ImageDecoder.decodeBitmap(
        ImageDecoder.createSource(context.contentResolver, uri)
    ) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = PICKED_PHOTO_SIDE.toFloat() / max(info.size.width, info.size.height)
        if (scale < 1f) {
            decoder.setTargetSize(
                (info.size.width * scale).roundToInt().coerceAtLeast(1),
                (info.size.height * scale).roundToInt().coerceAtLeast(1)
            )
        }
    }
}
