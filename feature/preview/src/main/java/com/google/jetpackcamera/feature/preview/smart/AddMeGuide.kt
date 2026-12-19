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

import android.graphics.Bitmap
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

private object AddMeGuideTokens {
    val Width = 120.dp
    val Top = 88.dp
    val Start = 16.dp
    val Shape = RoundedCornerShape(10.dp)
    val Caption = Color(0xCC000000)
}

/**
 * FilmMaster: while Add Me waits for its second photo, the first one shown small at the top
 * left with what to do next; ✕ starts over.
 */
@Composable
internal fun AddMeGuide(ghost: Bitmap?, onRestart: () -> Unit, modifier: Modifier = Modifier) {
    if (ghost == null) return
    Box(modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = AddMeGuideTokens.Start, top = AddMeGuideTokens.Top)
                .width(AddMeGuideTokens.Width)
        ) {
            Image(
                bitmap = ghost.asImageBitmap(),
                contentDescription = "First Add Me photo",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .clip(AddMeGuideTokens.Shape)
                    .border(2.dp, Color.White, AddMeGuideTokens.Shape)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(AddMeGuideTokens.Shape)
                    .background(AddMeGuideTokens.Caption)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    "Swap places, line up, shoot",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    "✕",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable(onClick = onRestart)
                )
            }
        }
    }
}
