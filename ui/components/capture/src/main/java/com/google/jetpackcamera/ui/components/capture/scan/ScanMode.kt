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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.ui.components.capture.copyFrameAsShown
import com.google.jetpackcamera.ui.components.capture.findViewfinder
import com.google.jetpackcamera.ui.uistate.capture.ShutterOverride

internal object ScanTokens {
    val PillBackground = Color.Black.copy(alpha = 0.55f)
    val PillShape = RoundedCornerShape(50)
    val ToolRowTop = 112.dp
    val ScreenBackground = Color(0xFF101010)
    val Highlight = Color(0xFF8AB4F8)

    /** Long side of the frozen picture handed to text recognition and labeling. */
    const val FREEZE_MAX_SIDE = 2048
}

/** The Scan tools, picked with the chips at the top of the viewfinder. */
internal enum class ScanTool(val label: String, val hint: String) {
    DOCUMENT("Document", "Tap the shutter to scan pages"),
    TEXT("Text", "Point at text, then tap the shutter"),
    IDENTIFY("Identify", "Point at something, then tap the shutter"),
    ASK("Ask", "Point at something, then tap the shutter and ask")
}

/**
 * FilmMaster: Scan mode's screen. The camera runs as in Photo; the shutter is taken over
 * ([ShutterOverride]) to scan a document with ML Kit's scanner, or to freeze the viewfinder and
 * read its text (copy, share, translate) or name what's in it. Everything runs on the phone.
 */
@Composable
fun ScanMode(active: Boolean, modifier: Modifier = Modifier) {
    // These stay while inactive: the document scanner takes the camera, and that error hides this
    // screen until the scan comes back. Without them there is nothing left to save the scan.
    var tool by rememberSaveable { mutableStateOf(ScanTool.TEXT) }
    val status = rememberScanStatus()
    val scanDocument = rememberDocumentScanner(status)
    if (!active) return
    val view = LocalView.current
    var frozen by remember { mutableStateOf<Bitmap?>(null) }

    val onShutter by rememberUpdatedState {
        when {
            frozen != null -> Unit
            tool == ScanTool.DOCUMENT -> scanDocument()
            else -> {
                val frame = findViewfinder(view)?.let { copyFrameAsShown(it, ScanTokens.FREEZE_MAX_SIDE) }
                if (frame == null) status.show("The camera isn't ready yet") else frozen = frame
            }
        }
    }
    DisposableEffect(Unit) {
        val handler = { view.post { onShutter() }; Unit }
        ShutterOverride.handler = handler
        onDispose {
            if (ShutterOverride.handler === handler) ShutterOverride.handler = null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        val picture = frozen
        if (picture == null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = ScanTokens.ToolRowTop)
            ) {
                ToolChips(selected = tool, onSelect = { tool = it })
                Pill(tool.hint)
            }
        } else {
            BackHandler { frozen = null }
            when (tool) {
                ScanTool.TEXT -> TextResult(picture, onClose = { frozen = null }, status = status)
                ScanTool.ASK -> AskResult(picture, onClose = { frozen = null })
                else -> IdentifyResult(picture, onClose = { frozen = null })
            }
        }
        ScanStatusPill(status, Modifier.align(Alignment.Center))
    }
}

@Composable
private fun ToolChips(selected: ScanTool, onSelect: (ScanTool) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(ScanTokens.PillShape)
            .background(ScanTokens.PillBackground)
            .padding(4.dp)
    ) {
        ScanTool.entries.forEach { option ->
            val isSelected = option == selected
            Text(
                text = option.label,
                color = if (isSelected) Color.Black else Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .clip(ScanTokens.PillShape)
                    .background(if (isSelected) Color.White else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(option) }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
    }
}

/** A short white note on a dark pill, like the other mode badges. */
@Composable
internal fun Pill(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .clip(ScanTokens.PillShape)
            .background(ScanTokens.PillBackground)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}
