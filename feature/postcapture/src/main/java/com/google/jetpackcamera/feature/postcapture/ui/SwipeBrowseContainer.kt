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
package com.google.jetpackcamera.feature.postcapture.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

private val SWIPE_THRESHOLD = 64.dp

/**
 * FilmMaster: lets the viewer swipe between captured items. Swiping left shows the next older
 * item, swiping right the next newer one. Shows "3 of 12" style position when there is more
 * than one item.
 */
@Composable
fun SwipeBrowseContainer(
    position: Pair<Int, Int>?,
    onShowNext: () -> Unit,
    onShowPrevious: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit
) {
    val currentOnShowNext by rememberUpdatedState(onShowNext)
    val currentOnShowPrevious by rememberUpdatedState(onShowPrevious)

    Box(
        modifier = modifier.pointerInput(Unit) {
            var total = 0f
            detectHorizontalDragGestures(
                onDragStart = { total = 0f },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    total += dragAmount
                },
                onDragEnd = {
                    val threshold = SWIPE_THRESHOLD.toPx()
                    if (total <= -threshold) {
                        currentOnShowNext()
                    } else if (total >= threshold) {
                        currentOnShowPrevious()
                    }
                }
            )
        }
    ) {
        content(Modifier.fillMaxSize().align(Alignment.Center))
        if (position != null) {
            Text(
                text = "${position.first + 1} of ${position.second}",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 20.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}
