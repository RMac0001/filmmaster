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

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.ui.components.capture.copyFrameAsShown
import com.google.jetpackcamera.ui.components.capture.findViewfinder
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await

private const val TAG = "DocumentChip"
private const val CHECK_INTERVAL_MS = 2_000L
private const val FRAME_MAX_SIDE = 720
private const val MIN_LINES = 8
private const val MIN_TEXT_AREA = 0.2f
private const val KEEP_MS = 4_000L

/**
 * FilmMaster: in Photo mode, offers "Scan document" when a page of text fills much of the frame,
 * as the Pixel camera does. Looks about every 2 s with on-device text recognition; tapping the
 * chip opens the document scanner. Closing it hides it until the page leaves the frame.
 */
@Composable
fun DocumentChip(enabled: Boolean, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val status = rememberScanStatus()
    val scanDocument = rememberDocumentScanner(status)
    var showing by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    // Made only while switched on, so the ML Kit model isn't loaded for nothing.
    val recognizer = remember(enabled) {
        if (enabled) TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) else null
    }
    DisposableEffect(recognizer) { onDispose { recognizer?.close() } }

    LaunchedEffect(recognizer) {
        showing = false
        dismissed = false
        if (recognizer == null) return@LaunchedEffect
        var lastSeen = 0L
        while (true) {
            delay(CHECK_INTERVAL_MS)
            val frame = findViewfinder(view)?.let { copyFrameAsShown(it, FRAME_MAX_SIDE) } ?: continue
            val looksLikePage = try {
                val text = recognizer.process(InputImage.fromBitmap(frame, 0)).await()
                val lines = text.textBlocks.sumOf { it.lines.size }
                val area = text.textBlocks.mapNotNull { it.boundingBox }.let(::coveredArea)
                lines >= MIN_LINES && area >= MIN_TEXT_AREA * frame.width * frame.height
            } catch (e: Exception) {
                Log.w(TAG, "Text check failed", e)
                false
            }
            val now = SystemClock.elapsedRealtime()
            if (looksLikePage) {
                lastSeen = now
                showing = !dismissed
            } else if (now - lastSeen > KEEP_MS) {
                showing = false
                dismissed = false
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = showing,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center).padding(top = 160.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .clip(ScanTokens.PillShape)
                    .background(Color.White)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "Scan document",
                    color = Color.Black,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable {
                        showing = false
                        dismissed = true
                        scanDocument()
                    }
                )
                Text(
                    text = "✕",
                    color = Color.DarkGray,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable {
                        showing = false
                        dismissed = true
                    }
                )
            }
        }
        ScanStatusPill(status, Modifier.align(Alignment.Center))
    }
}

/** The area of the bounding box around all [boxes]: a rough measure of how much page shows. */
private fun coveredArea(boxes: List<Rect>): Float {
    if (boxes.isEmpty()) return 0f
    val all = Rect(boxes.first())
    boxes.forEach { all.union(it) }
    return all.width().toFloat() * all.height()
}
