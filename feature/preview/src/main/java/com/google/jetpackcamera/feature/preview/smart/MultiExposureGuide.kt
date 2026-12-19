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
package com.google.jetpackcamera.feature.preview.smart

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.group.ExposureStack
import com.google.jetpackcamera.core.camera.group.MultiExposure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object MultiExposureGuideTokens {
    val Width = 120.dp
    val Top = 88.dp
    val Start = 16.dp
    val Shape = RoundedCornerShape(10.dp)
    val Caption = Color(0xCC000000)
}

/**
 * FilmMaster: Multiple Exposure's layered photo so far, small at the top left, with Done (saves
 * it, from two photos on) and ✕ (starts over).
 */
@Composable
internal fun MultiExposureGuide(stack: ExposureStack?, modifier: Modifier = Modifier) {
    if (stack == null) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = MultiExposureGuideTokens.Start, top = MultiExposureGuideTokens.Top)
                .width(MultiExposureGuideTokens.Width)
        ) {
            Image(
                bitmap = stack.preview.asImageBitmap(),
                contentDescription = "Multiple Exposure so far",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .clip(MultiExposureGuideTokens.Shape)
                    .border(2.dp, Color.White, MultiExposureGuideTokens.Shape)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(MultiExposureGuideTokens.Shape)
                    .background(MultiExposureGuideTokens.Caption)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    if (stack.shots == 1) "1 photo" else "${stack.shots} photos",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (stack.shots >= 2) {
                    Text(
                        "Done",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    MultiExposure.finish(context.contentResolver)
                                }
                                Toast.makeText(
                                    context,
                                    if (saved != null) "Multiple Exposure saved" else "Couldn't save",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                }
                Text(
                    "✕",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable(onClick = MultiExposure::reset)
                )
            }
        }
    }
}
