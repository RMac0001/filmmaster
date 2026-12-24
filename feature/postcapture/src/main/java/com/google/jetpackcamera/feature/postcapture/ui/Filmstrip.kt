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

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.feature.postcapture.R
import com.google.jetpackcamera.model.MediaDescriptor
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private object FilmstripTokens {
    val Height = 52.dp
    val Width = 38.dp
    val Gap = 3.dp
    val Shape = RoundedCornerShape(6.dp)
    const val THUMBNAIL_PX = 200
    const val SETTLE_MS = 80L
}

/** Small and page-size pictures of saved items, kept while the app runs. */
internal object ViewerThumbnails {
    private const val CACHE_BYTES = 48 * 1024 * 1024
    private val cache = object : LruCache<Pair<Uri, Int>, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: Pair<Uri, Int>, value: Bitmap) = value.allocationByteCount
    }

    /** A fast scrub through the filmstrip asks for many at once. */
    private val slots = Semaphore(4)

    fun cached(uri: Uri, side: Int): Bitmap? = cache.get(uri to side)

    suspend fun load(context: Context, uri: Uri, side: Int): Bitmap? =
        cached(uri, side) ?: slots.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.loadThumbnail(uri, Size(side, side), null)
                        .also { cache.put(uri to side, it) }
                } catch (e: Exception) {
                    null
                }
            }
        }
}

@Composable
internal fun rememberThumbnail(uri: Uri, side: Int): State<Bitmap?> {
    val context = LocalContext.current
    return produceState(ViewerThumbnails.cached(uri, side), uri, side) {
        value = ViewerThumbnails.load(context, uri, side)
    }
}

/**
 * FilmMaster: Phase 8, the strip of small pictures under the viewer. The item in the middle is
 * the one shown: drag the strip to run through the items, or tap one to jump to it.
 */
@Composable
internal fun Filmstrip(
    items: List<MediaDescriptor.Content>,
    current: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
    val dragged by list.interactionSource.collectIsDraggedAsState()
    // True from the first drag until the strip stops, so the shown item follows the strip then
    // and the strip follows the shown item the rest of the time.
    var scrubbing by remember { mutableStateOf(false) }
    val currentOnPick by rememberUpdatedState(onPick)
    LaunchedEffect(dragged) { if (dragged) scrubbing = true }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collectLatest {
            if (!it) {
                // The scroll also stops for an instant between a drag and its fling.
                delay(FilmstripTokens.SETTLE_MS)
                scrubbing = false
            }
        }
    }
    LaunchedEffect(list) {
        snapshotFlow {
            val layout = list.layoutInfo
            val middle = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - middle) }?.index
        }.collect { index -> if (scrubbing && index != null) currentOnPick(index) }
    }
    LaunchedEffect(current, items.size) {
        if (!scrubbing && current in items.indices) list.animateScrollToItem(current)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val side = (maxWidth - FilmstripTokens.Width) / 2
        LazyRow(
            state = list,
            flingBehavior = rememberSnapFlingBehavior(list),
            contentPadding = PaddingValues(horizontal = side),
            horizontalArrangement = Arrangement.spacedBy(FilmstripTokens.Gap),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(FilmstripTokens.Height + 4.dp).testTag("viewer_filmstrip")
        ) {
            itemsIndexed(items, key = { _, item -> item.uri.toString() }) { index, item ->
                val picture by rememberThumbnail(item.uri, FilmstripTokens.THUMBNAIL_PX)
                val shown = index == current
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(FilmstripTokens.Width)
                        .height(if (shown) FilmstripTokens.Height + 4.dp else FilmstripTokens.Height - 6.dp)
                        .clip(FilmstripTokens.Shape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(
                            onClickLabel = "Show item ${index + 1} of ${items.size}"
                        ) { onPick(index) }
                ) {
                    picture?.let {
                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alpha = if (shown) 1f else 0.6f,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (item is MediaDescriptor.Content.Video) {
                        Icon(
                            painter = painterResource(R.drawable.ic_fm_play),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
