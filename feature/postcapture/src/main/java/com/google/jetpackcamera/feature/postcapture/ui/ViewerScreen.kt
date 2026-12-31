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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.feature.postcapture.MediaDetails
import com.google.jetpackcamera.feature.postcapture.MediaDetailsReader
import com.google.jetpackcamera.feature.postcapture.R
import com.google.jetpackcamera.feature.postcapture.ShownMedia
import com.google.jetpackcamera.model.MediaDescriptor
import com.google.jetpackcamera.ui.uistate.postcapture.MediaViewerUiState
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private object ViewerTokens {
    /** How far a swipe down must go to close, and a swipe up to open the details. */
    val CloseDistance = 110.dp
    val DetailsDistance = 60.dp
    const val SHRINK = 0.35f
    const val PAGE_PICTURE_PX = 1080
    val Scrim = Color.Black.copy(alpha = 0.75f)
}

/** What the viewer's buttons do. */
internal class ViewerActions(
    val onClose: () -> Unit,
    val onShow: (MediaDescriptor.Content) -> Unit,
    val onLoadVideo: () -> Unit,
    val onShare: () -> Unit,
    val onEdit: () -> Unit,
    val onCleanUp: () -> Unit,
    val onSave: () -> Unit,
    val onDelete: () -> Unit,
    /** Asks for an unlock to show older shots; null when none are hidden. */
    val onUnlockOlder: (() -> Unit)? = null
)

/**
 * FilmMaster: Phase 8, the photo viewer, laid out the way Pixel Camera's is. Swipe sideways
 * between items, down to close and up for the details; tap to hide everything but the picture.
 *
 * @param items every saved item, newest first; empty while loading.
 * @param shown the item that is loaded at full quality.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ViewerScreen(
    items: List<MediaDescriptor.Content>,
    current: MediaDescriptor.Content?,
    shown: ShownMedia?,
    actions: ViewerActions,
    modifier: Modifier = Modifier
) {
    // An item that isn't in the list (a photo not saved yet) is a page of its own.
    val pages = remember(items, current?.uri) {
        if (current == null || items.any { it.uri == current.uri }) items else listOf(current)
    }
    val index = pages.indexOfFirst { it.uri == current?.uri }
    var chrome by remember { mutableStateOf(true) }
    var details by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val info by produceState<MediaDetails?>(null, current?.uri) {
        value = null
        value = current?.let {
            MediaDetailsReader.read(context, it.uri, it is MediaDescriptor.Content.Video)
        }
    }
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(actions)
    val safeArea = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val insets = safeArea.asPaddingValues()
    // Sideways, the camera hole and the navigation buttons are at the ends of the bars.
    val barEnds = Modifier.windowInsetsPadding(safeArea.only(WindowInsetsSides.Horizontal))

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                val close = ViewerTokens.CloseDistance.toPx()
                val open = ViewerTokens.DetailsDistance.toPx()
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        total += amount
                        // Only a pull down moves the picture.
                        scope.launch { drag.snapTo(total.coerceAtLeast(0f)) }
                    },
                    onDragEnd = {
                        if (total > close) {
                            latest.onClose()
                        } else {
                            if (total < -open) details = true
                            scope.launch { drag.animateTo(0f) }
                        }
                    },
                    onDragCancel = { scope.launch { drag.animateTo(0f) } }
                )
            }
    ) {
        if (pages.isEmpty()) {
            if (shown?.descriptor is MediaDescriptor.None) {
                Text("No Media Available", Modifier.align(Alignment.Center), color = Color.White)
            }
        } else {
            val pager = rememberPagerState(index.coerceAtLeast(0)) { pages.size }
            val latestPages by rememberUpdatedState(pages)
            LaunchedEffect(pager) {
                snapshotFlow { pager.settledPage }.drop(1).collect { page ->
                    latestPages.getOrNull(page)?.let { latest.onShow(it) }
                }
            }
            LaunchedEffect(index, pages) {
                if (index >= 0 && index != pager.currentPage && !pager.isScrollInProgress) {
                    pager.scrollToPage(index)
                }
            }
            HorizontalPager(
                state = pager,
                key = { pages.getOrNull(it)?.uri?.toString() ?: it },
                userScrollEnabled = !zoomed,
                pageSpacing = 16.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val pulled = (drag.value / size.height).coerceIn(0f, 1f)
                        translationY = drag.value
                        val scale = 1f - pulled * ViewerTokens.SHRINK
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - pulled
                    }
            ) { page ->
                val item = pages.getOrNull(page) ?: return@HorizontalPager
                val isShown = item.uri == shown?.uri
                Box(Modifier.fillMaxSize()) {
                    if (!isShown || shown?.viewer !is MediaViewerUiState.Content.Image) {
                        PagePicture(item)
                    }
                    if (isShown) {
                        MediaViewer(
                            uiState = shown.viewer,
                            onLoadVideo = actions.onLoadVideo,
                            modifier = Modifier.fillMaxSize(),
                            photoUri = item.uri.takeIf { item is MediaDescriptor.Content.Image },
                            controls = chrome,
                            onTap = { chrome = !chrome },
                            onZoomed = { zoomed = it }
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to ViewerTokens.Scrim,
                            0.7f to ViewerTokens.Scrim.copy(alpha = 0.45f),
                            1f to Color.Transparent
                        )
                    )
                    .then(barEnds)
                    .padding(top = insets.calculateTopPadding())
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                IconButton(
                    onClick = actions.onClose,
                    modifier = Modifier.testTag(BUTTON_POST_CAPTURE_EXIT)
                ) { ViewerIcon(R.drawable.ic_fm_back, "Back to Camera") }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(info?.day.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text(info?.time.orEmpty(), color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
                actions.onUnlockOlder?.let {
                    IconButton(onClick = it) {
                        ViewerIcon(R.drawable.ic_fm_lock, "Unlock to See Older Photos")
                    }
                }
                IconButton(onClick = { details = true }) {
                    ViewerIcon(R.drawable.ic_fm_info, "Details")
                }
            }
        }

        AnimatedVisibility(
            visible = chrome && current != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, ViewerTokens.Scrim)))
                    .then(barEnds)
                    .padding(bottom = insets.calculateBottomPadding())
            ) {
                if (items.size > 1 && index >= 0) {
                    Filmstrip(
                        items = pages,
                        current = index,
                        onPick = { pages.getOrNull(it)?.let(actions.onShow) },
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                ) {
                    ActionButton(R.drawable.ic_fm_share, "Share", BUTTON_POST_CAPTURE_SHARE, actions.onShare)
                    ActionButton(R.drawable.ic_fm_edit, "Edit", null, actions.onEdit)
                    if (current is MediaDescriptor.Content.Video) {
                        ActionButton(R.drawable.ic_fm_clean, "Clean Up", null, actions.onCleanUp)
                    }
                    ActionButton(
                        R.drawable.ic_fm_save,
                        if (current?.isCached == true) "Save" else "Copy",
                        BUTTON_POST_CAPTURE_SAVE,
                        actions.onSave
                    )
                    ActionButton(R.drawable.ic_fm_trash, "Delete", BUTTON_POST_CAPTURE_DELETE) {
                        confirmDelete = true
                    }
                }
            }
        }
    }

    if (details) info?.let { DetailsSheet(it, onDismiss = { details = false }) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = {
                Text(
                    if (current is MediaDescriptor.Content.Video) "Delete This Video?" else "Delete This Photo?"
                )
            },
            text = { Text("It will be deleted from your phone. This can't be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        actions.onDelete()
                    },
                    modifier = Modifier.testTag(BUTTON_POST_CAPTURE_CONFIRM_DELETE)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }
}

/** A quick picture of an item, until (or instead of) the full one. */
@Composable
private fun PagePicture(item: MediaDescriptor.Content) {
    val picture by rememberThumbnail(item.uri, ViewerTokens.PAGE_PICTURE_PX)
    picture?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun ViewerIcon(drawable: Int, description: String?) {
    Icon(
        painter = painterResource(drawable),
        contentDescription = description,
        tint = Color.White,
        modifier = Modifier.size(24.dp)
    )
}

@Composable
private fun ActionButton(drawable: Int, label: String, tag: String?, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .clickable(onClick = onClick, onClickLabel = label)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        ViewerIcon(drawable, null)
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsSheet(info: MediaDetails, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
        ) {
            Text("Details", style = MaterialTheme.typography.titleLarge)
            info.lines.forEach { (label, value) ->
                Column {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(value, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
