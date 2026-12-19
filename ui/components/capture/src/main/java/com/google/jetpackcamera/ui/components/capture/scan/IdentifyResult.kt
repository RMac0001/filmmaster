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

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.tasks.await

private const val TAG = "ScanIdentify"
private const val MIN_CONFIDENCE = 0.5f
private const val MAX_LABELS = 6
private const val PERCENT = 100

private data class Guess(val name: String, val confidence: Float)

/**
 * FilmMaster: the Identify tool's result. ML Kit's on-device labeler names what's in the frozen
 * picture from about 400 everyday kinds of things ("Dog", "Flower", "Pizza"), not exact breeds,
 * species or products. Each guess can be searched on the web.
 */
@Composable
internal fun IdentifyResult(picture: Bitmap, onClose: () -> Unit) {
    val context = LocalContext.current
    var guesses by remember(picture) { mutableStateOf<List<Guess>?>(null) }

    LaunchedEffect(picture) {
        val labeler = ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(MIN_CONFIDENCE).build()
        )
        guesses = try {
            labeler.process(InputImage.fromBitmap(picture, 0)).await()
                .sortedByDescending { it.confidence }
                .take(MAX_LABELS)
                .map { Guess(it.text, it.confidence) }
        } catch (e: Exception) {
            Log.e(TAG, "Labeling failed", e)
            emptyList()
        } finally {
            labeler.close()
        }
    }

    ResultScreen(title = "Identify", onClose = onClose, actions = {}) {
        Column(Modifier.fillMaxSize()) {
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
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                val found = guesses
                when {
                    found == null -> Pill("Looking…")
                    found.isEmpty() -> Text(
                        "Nothing recognized. Try moving closer or filling the frame.",
                        color = Color.White
                    )
                    else -> found.forEach { guess -> GuessRow(guess) { search(context, it) } }
                }
                Text(
                    text = "Names about 400 everyday kinds of things on the phone; " +
                        "not exact breeds, species or products.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun GuessRow(guess: Guess, onSearch: (String) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF202124))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(
            text = guess.name,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "${(guess.confidence * PERCENT).toInt()}%",
            color = Color.LightGray,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(end = 12.dp)
        )
        ActionButton("Search") { onSearch(guess.name) }
    }
}

private fun search(context: Context, query: String) {
    val webSearch = Intent(Intent.ACTION_WEB_SEARCH)
        .putExtra(SearchManager.QUERY, query)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(webSearch)
    } catch (e: ActivityNotFoundException) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
