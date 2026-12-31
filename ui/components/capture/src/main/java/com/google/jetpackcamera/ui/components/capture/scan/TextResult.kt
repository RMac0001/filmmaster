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
package com.google.jetpackcamera.ui.components.capture.scan

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import kotlinx.coroutines.tasks.await

private const val TAG = "ScanText"

/** One line of recognized text, with its block so lines can be joined into paragraphs. */
private data class ScanLine(val text: String, val box: Rect, val block: Int)

/** Where a frozen picture sits inside its box when fitted: scale and top-left offset. */
internal data class FitTransform(val scale: Float, val left: Float, val top: Float)

internal fun fitTransform(imageW: Int, imageH: Int, boxW: Float, boxH: Float): FitTransform {
    val scale = minOf(boxW / imageW, boxH / imageH)
    return FitTransform(scale, (boxW - imageW * scale) / 2f, (boxH - imageH * scale) / 2f)
}

/**
 * FilmMaster: the Text tool's result. Shows the frozen picture with every line of text it found
 * outlined; tap lines to choose them (all are chosen at first), then copy, share or translate.
 * Text recognition (Latin script) and translation run on the phone; each translation language
 * is a one-time free download.
 */
@Composable
internal fun TextResult(picture: Bitmap, onClose: () -> Unit, status: ScanStatus) {
    val context = LocalContext.current
    var lines by remember(picture) { mutableStateOf<List<ScanLine>?>(null) }
    var chosen by remember(picture) { mutableStateOf(emptySet<Int>()) }
    var translating by remember(picture) { mutableStateOf(false) }
    var planning by remember(picture) { mutableStateOf(false) }

    LaunchedEffect(picture) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val found = try {
            val text = recognizer.process(InputImage.fromBitmap(picture, 0)).await()
            text.textBlocks.flatMapIndexed { blockIndex, block ->
                block.lines.mapNotNull { line ->
                    line.boundingBox?.let { ScanLine(line.text, it, blockIndex) }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Text recognition failed", e)
            emptyList()
        } finally {
            recognizer.close()
        }
        lines = found
        chosen = found.indices.toSet()
    }

    val chosenText = lines?.let { all -> joinLines(all.filterIndexed { i, _ -> i in chosen }) }
        .orEmpty()

    ResultScreen(
        title = "Text",
        onClose = onClose,
        actions = {
            val found = lines
            if (found != null && found.isNotEmpty()) {
                ActionButton(if (chosen.size == found.size) "Clear" else "Select All") {
                    chosen = if (chosen.size == found.size) emptySet() else found.indices.toSet()
                }
                ActionButton("Copy", enabled = chosenText.isNotEmpty()) {
                    copyText(context, chosenText)
                    status.show("Copied")
                }
                ActionButton("Share", enabled = chosenText.isNotEmpty()) {
                    shareText(context, chosenText)
                }
                ActionButton("Translate", enabled = chosenText.isNotEmpty()) {
                    translating = true
                    planning = false
                }
                // FilmMaster: Phase 8, flyer to calendar.
                ActionButton("Calendar", enabled = chosenText.isNotEmpty()) {
                    planning = true
                    translating = false
                }
            }
        }
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val fit = with(density) {
                fitTransform(picture.width, picture.height, maxWidth.toPx(), maxHeight.toPx())
            }
            FrozenPicture(
                picture = picture,
                modifier = Modifier.fillMaxSize()
            )
            val found = lines
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(found, fit) {
                        detectTapGestures { tap ->
                            val x = (tap.x - fit.left) / fit.scale
                            val y = (tap.y - fit.top) / fit.scale
                            val hit = found?.indexOfFirst { line ->
                                line.box.contains(x.toInt(), y.toInt())
                            } ?: -1
                            if (hit >= 0) {
                                chosen = if (hit in chosen) chosen - hit else chosen + hit
                            }
                        }
                    }
            ) {
                found?.forEachIndexed { index, line ->
                    val topLeft = Offset(
                        fit.left + line.box.left * fit.scale,
                        fit.top + line.box.top * fit.scale
                    )
                    val size = Size(line.box.width() * fit.scale, line.box.height() * fit.scale)
                    val radius = CornerRadius(4.dp.toPx())
                    if (index in chosen) {
                        drawRoundRect(
                            ScanTokens.Highlight.copy(alpha = 0.35f),
                            topLeft,
                            size,
                            radius
                        )
                    }
                    drawRoundRect(
                        ScanTokens.Highlight,
                        topLeft,
                        size,
                        radius,
                        style = Stroke(1.5.dp.toPx())
                    )
                }
            }
            when {
                found == null -> Pill("Reading text…", Modifier.align(Alignment.Center))
                found.isEmpty() -> Pill("No text found", Modifier.align(Alignment.Center))
            }
            if (planning) {
                CalendarPanel(
                    text = chosenText,
                    lines = found.orEmpty().filterIndexed { i, _ -> i in chosen }
                        .map { it.text to minOf(it.box.height(), it.box.width()) },
                    onClose = { planning = false },
                    status = status,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
            if (translating) {
                TranslatePanel(
                    text = chosenText,
                    onClose = { translating = false },
                    status = status,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }
    }
}

/** Lines of one block go on one line; blocks are separated by a blank line. */
private fun joinLines(lines: List<ScanLine>): String = lines
    .groupBy { it.block }
    .values
    .joinToString("\n\n") { block -> block.joinToString(" ") { it.text } }

/**
 * Translation of [text] on the phone with ML Kit. The source language is detected (it can be
 * changed); the target starts as the phone's language.
 */
@Composable
private fun TranslatePanel(
    text: String,
    onClose: () -> Unit,
    status: ScanStatus,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var source by remember(text) { mutableStateOf<String?>(null) }
    var target by rememberSaveable {
        mutableStateOf(
            TranslateLanguage.fromLanguageTag(Locale.getDefault().language)
                ?: TranslateLanguage.ENGLISH
        )
    }
    var result by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    // Detect the language once per text.
    LaunchedEffect(text) {
        val identifier = LanguageIdentification.getClient()
        source = try {
            val tag = identifier.identifyLanguage(text).await()
            TranslateLanguage.fromLanguageTag(tag)
        } catch (e: Exception) {
            Log.w(TAG, "Language detection failed", e)
            null
        } finally {
            identifier.close()
        }
        if (source == null) note = "Couldn't tell the language; choose it above"
    }

    LaunchedEffect(source, target, text) {
        val from = source ?: return@LaunchedEffect
        result = null
        if (from == target) {
            note = "Already in ${languageName(target)}"
            return@LaunchedEffect
        }
        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(target).build()
        )
        try {
            note = "Getting ${languageName(from)} → ${languageName(target)} " +
                "(a one-time download of about 30 MB per language)…"
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            note = "Translating…"
            result = translator.translate(text).await()
            note = null
        } catch (e: Exception) {
            Log.e(TAG, "Translation failed", e)
            note = "Translation failed. Check the connection for the first download."
        } finally {
            translator.close()
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp)
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Color(0xF0202124))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LanguagePicker(source, label = "From") { source = it }
            Text("→", color = Color.White, modifier = Modifier.padding(horizontal = 4.dp))
            LanguagePicker(target, label = "To") { target = it }
            Box(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = ScanTokens.Highlight) }
        }
        note?.let { Text(it, color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
        result?.let { translated ->
            Text(
                text = translated,
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Copy Translation") {
                    copyText(context, translated)
                    status.show("Copied")
                }
                ActionButton("Share") { shareText(context, translated) }
            }
        }
    }
}

@Composable
private fun LanguagePicker(language: String?, label: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            text = "$label: ${language?.let(::languageName) ?: "Choose"}",
            color = ScanTokens.Highlight,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
                .clip(ScanTokens.PillShape)
                .clickable { open = true }
                .padding(horizontal = 8.dp, vertical = 8.dp)
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            TranslateLanguage.getAllLanguages()
                .sortedBy(::languageName)
                .forEach { code ->
                    DropdownMenuItem(
                        text = { Text(languageName(code)) },
                        onClick = {
                            open = false
                            onPick(code)
                        }
                    )
                }
        }
    }
}

private fun languageName(code: String): String =
    Locale.forLanguageTag(code).getDisplayLanguage(Locale.US).ifEmpty { code }

internal fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("Scanned text", text))
}

internal fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(
        Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

/** The viewfinder picture the results are about, all of it. */
@Composable
internal fun FrozenPicture(picture: Bitmap, modifier: Modifier) {
    Image(
        bitmap = remember(picture) { picture.asImageBitmap() },
        contentDescription = "Frozen picture",
        contentScale = ContentScale.Fit,
        modifier = modifier
    )
}

/**
 * Full-screen result layout shared by Text and Identify: a top bar with Close, the content, and
 * a row of actions at the bottom. Swallows touches so nothing behind it reacts.
 */
@Composable
internal fun ResultScreen(
    title: String,
    onClose: () -> Unit,
    actions: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(ScanTokens.ScreenBackground)
            .pointerInput(Unit) { detectTapGestures { } }
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            TextButton(onClick = onClose) { Text("Close", color = Color.White) }
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { content() }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) { actions() }
    }
}

@Composable
internal fun ActionButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (enabled) Color.Black else Color.DarkGray,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(ScanTokens.PillShape)
            .background(if (enabled) Color.White else Color.Gray)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    )
}
