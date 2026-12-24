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

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val TAG = "ScanAsk"
private const val PICTURE_SIDE = 1024
private const val MEGABYTE = 1_000_000

private val QUICK_QUESTIONS = listOf(
    "What Is This?" to "What is this? Answer in two or three sentences.",
    "Describe It" to "Describe this picture in detail.",
    "Sum It Up" to "Read the text in this picture and sum it up in a few short points.",
    "How Do I Use It?" to "How do I use what is in this picture? Give short steps."
)

/**
 * FilmMaster: Phase 8, the Ask tool. Answers questions about the frozen picture with Gemini Nano,
 * the model built into the phone (ML Kit's Prompt API): free, and nothing leaves the phone.
 */
@Composable
internal fun AskResult(picture: Bitmap, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val model = remember { Generation.getClient() }
    var ready by remember { mutableStateOf<Int?>(null) }
    var question by remember(picture) { mutableStateOf("") }
    var answer by remember(picture) { mutableStateOf("") }
    var note by remember(picture) { mutableStateOf<String?>(null) }
    var asking by remember(picture) { mutableStateOf<Job?>(null) }
    val small = remember(picture) { picture.fittedTo(PICTURE_SIDE) }

    DisposableEffect(model) { onDispose { model.close() } }
    LaunchedEffect(model) {
        ready = try {
            model.checkStatus()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't check Gemini Nano", e)
            FeatureStatus.UNAVAILABLE
        }
    }

    fun ask(text: String) {
        // The keyboard's Send key also works while an answer is still coming.
        if (text.isBlank() || ready != FeatureStatus.AVAILABLE || asking != null) return
        focus.clearFocus()
        answer = ""
        note = "Thinking…"
        asking = scope.launch {
            try {
                model.generateContentStream(
                    generateContentRequest(ImagePart(small), TextPart(text)) {}
                ).collect { part ->
                    note = null
                    answer += part.candidates.firstOrNull()?.text.orEmpty()
                }
                if (answer.isBlank()) note = "No answer. Try asking another way."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Asking failed", e)
                note = reason(e)
            } finally {
                asking = null
            }
        }
    }

    fun download() {
        ready = FeatureStatus.DOWNLOADING
        scope.launch {
            note = try {
                fetch(model) { note = it }
                ready = model.checkStatus()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Download failed", e)
                ready = FeatureStatus.DOWNLOADABLE
                "The download failed. Check the connection and the free space."
            }
        }
    }

    ResultScreen(title = "Ask", onClose = onClose, actions = {}) {
        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            Image(
                bitmap = remember(picture) { picture.asImageBitmap() },
                contentDescription = "Frozen picture",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                if (answer.isNotEmpty()) {
                    Text(
                        text = remember(answer) { plainMarks(answer) },
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
                note?.let { Text(it, color = Color.LightGray) }
                when (ready) {
                    null -> Text("Starting Gemini Nano…", color = Color.LightGray)
                    FeatureStatus.AVAILABLE -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            QUICK_QUESTIONS.forEach { (label, prompt) ->
                                ActionButton(label, enabled = asking == null) { ask(prompt) }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = question,
                                onValueChange = { question = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Ask about the picture") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                    imeAction = ImeAction.Send
                                ),
                                keyboardActions = KeyboardActions(onSend = { ask(question) }),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                            if (asking == null) {
                                ActionButton("Ask", enabled = question.isNotBlank()) {
                                    ask(question)
                                }
                            } else {
                                ActionButton("Stop") {
                                    asking?.cancel()
                                    note = null
                                }
                            }
                        }
                        Text(
                            "Gemini Nano runs on the phone and can be wrong.",
                            color = Color.Gray,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    FeatureStatus.DOWNLOADABLE -> {
                        Text(
                            "Ask needs Gemini Nano's one-time free download. Wi-Fi is best.",
                            color = Color.White
                        )
                        ActionButton("Download") { download() }
                    }
                    FeatureStatus.DOWNLOADING ->
                        if (note == null) Text("Gemini Nano is downloading…", color = Color.White)
                    else -> Text(
                        "Gemini Nano isn't available on this phone right now.",
                        color = Color.White
                    )
                }
            }
        }
    }
}

private suspend fun fetch(model: GenerativeModel, onNote: (String) -> Unit) {
    var total = 0L
    model.download().collect { status ->
        when (status) {
            is DownloadStatus.DownloadStarted -> {
                total = status.bytesToDownload
                onNote("Downloading ${total / MEGABYTE} MB…")
            }
            is DownloadStatus.DownloadProgress -> if (total > 0) {
                onNote("Downloading… ${status.totalBytesDownloaded * 100 / total}%")
            }
            is DownloadStatus.DownloadFailed -> throw status.e
            else -> Unit
        }
    }
}

/** The model's Markdown: bold as bold, list stars as bullets, heading marks left out. */
internal fun plainMarks(text: String): AnnotatedString = buildAnnotatedString {
    val lines = text.trim().lines().map { line ->
        line.replace(Regex("""^(\s*)[*-]\s+"""), "$1• ").replace(Regex("""^#+\s*"""), "")
    }
    lines.joinToString("\n").split("**").forEachIndexed { i, part ->
        if (i % 2 == 1) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) }
        } else {
            append(part)
        }
    }
}

private fun reason(e: Exception): String = when ((e as? GenAiException)?.errorCode) {
    GenAiException.ErrorCode.BUSY -> "Gemini Nano is busy. Try again in a moment."
    GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED ->
        "Gemini Nano has done its share for now, to save the battery. Try again later."
    GenAiException.ErrorCode.REQUEST_PROCESSING_ERROR,
    GenAiException.ErrorCode.RESPONSE_PROCESSING_ERROR,
    GenAiException.ErrorCode.RESPONSE_GENERATION_ERROR ->
        "Gemini Nano wouldn't answer that. Try asking another way."
    else -> "Couldn't get an answer. Try again."
}

private fun Bitmap.fittedTo(side: Int): Bitmap {
    val scale = side.toFloat() / max(width, height)
    if (scale >= 1f) return this
    return Bitmap.createScaledBitmap(
        this, (width * scale).roundToInt(), (height * scale).roundToInt(), true
    )
}
