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
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.model.MediaDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object InstantViewTokens {
    val Tile = 52.dp
    val Shape = RoundedCornerShape(10.dp)

    /** About five and a half tiles, so it shows that the strip scrolls. */
    val MaxHeight = 320.dp
    const val THUMBNAIL = 192
}

/**
 * FilmMaster: Instant View (Camera Extras), a strip of the latest photos and videos beside the
 * viewfinder; a tap opens one in the viewer.
 */
@Composable
internal fun InstantViewStrip(
    recent: List<MediaDescriptor.Content>,
    onOpen: (MediaDescriptor.Content) -> Unit,
    modifier: Modifier = Modifier
) {
    if (recent.isEmpty()) return
    val list = rememberLazyListState()
    LaunchedEffect(recent.first().uri) { list.animateScrollToItem(0) }
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = list,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 8.dp)
                .heightIn(max = InstantViewTokens.MaxHeight)
        ) {
            items(recent, key = { it.uri.toString() }) { item ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(InstantViewTokens.Tile)
                        .clip(InstantViewTokens.Shape)
                        .background(Color.DarkGray)
                        .border(1.dp, Color.White.copy(alpha = 0.6f), InstantViewTokens.Shape)
                        .clickable { onOpen(item) }
                ) {
                    thumbnail(item.uri)?.let {
                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = "Open recent shot",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (item is MediaDescriptor.Content.Video) Text("▶", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun thumbnail(uri: Uri): Bitmap? {
    val resolver = LocalContext.current.contentResolver
    val picture by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                resolver.loadThumbnail(
                    uri, Size(InstantViewTokens.THUMBNAIL, InstantViewTokens.THUMBNAIL), null
                )
            } catch (e: Exception) {
                Log.d("InstantView", "No thumbnail for $uri", e)
                null
            }
        }
    }
    return picture
}
