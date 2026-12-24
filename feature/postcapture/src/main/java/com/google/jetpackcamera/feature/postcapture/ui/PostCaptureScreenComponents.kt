/*
 * Copyright (C) 2025 The Android Open Source Project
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

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.feature.postcapture.R
import com.google.jetpackcamera.ui.uistate.postcapture.MediaViewerUiState

@Composable
fun MediaViewer(
    uiState: MediaViewerUiState,
    onLoadVideo: () -> Unit,
    modifier: Modifier = Modifier,
    // FilmMaster: Phase 8, a motion photo plays by itself.
    photoUri: Uri? = null,
    // FilmMaster: whether the viewer's buttons show, and a tap that shows or hides them.
    controls: Boolean = true,
    onTap: () -> Unit = {},
    onZoomed: (Boolean) -> Unit = {}
) {
    when (uiState) {
        is MediaViewerUiState.Content.Image -> {
            ImageFromBitmap(modifier, uiState.imageBitmap, photoUri, controls, onTap, onZoomed)
        }

        is MediaViewerUiState.Content.Video.Loading -> {
            Text(modifier = modifier, text = stringResource(R.string.loading_video_text))
        }

        is MediaViewerUiState.Content.Video.Ready -> {
            VideoPlayerWithControls(
                modifier = modifier,
                player = uiState.player,
                controls = controls,
                onTap = onTap,
                onZoomed = onZoomed
            )
            LaunchedEffect(Unit) {
                onLoadVideo()
            }
        }

        MediaViewerUiState.Loading -> {
            Text(modifier = modifier, text = stringResource(R.string.no_media_available))
        }

        MediaViewerUiState.Error -> {
            Text(modifier = modifier, text = stringResource(R.string.error_loading_media))
        }
    }
}

/** FilmMaster: the photo viewer, with pinch-to-zoom, pan and double-tap zoom. */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageFromBitmap(
    modifier: Modifier,
    bitmap: Bitmap,
    photoUri: Uri? = null,
    controls: Boolean = true,
    onTap: () -> Unit = {},
    onZoomed: (Boolean) -> Unit = {}
) {
    val motion = rememberMotionPhotoState(photoUri)
    val zoomState = remember(bitmap) { MediaZoomState() }
    val currentOnTap by rememberUpdatedState(onTap)
    ReportZoom(zoomState, onZoomed)
    Box(
        modifier = modifier
            .clipToBounds()
            .pinchToZoom(zoomState)
            .pointerInput(zoomState) {
                detectTapGestures(
                    onTap = { currentOnTap() },
                    onDoubleTap = { zoomState.toggleAt(it, size) }
                )
            }
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.post_capture_image_description),
            modifier = Modifier
                .fillMaxSize()
                .zoomedBy(zoomState)
                .testTag(VIEWER_POST_CAPTURE_IMAGE)
        )
        MotionPhotoLayer(motion, Modifier.align(Alignment.Center).zoomedBy(zoomState))
        if (motion.clip != null && controls) {
            MotionPhotoButton(
                playing = motion.playing,
                onClick = motion::toggle,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(
                        WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
                    )
                    .padding(start = 12.dp, top = 68.dp)
            )
        }
    }
}

/** FilmMaster: plays a motion photo's clip again, or stops it. */
@Composable
private fun MotionPhotoButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape)
    ) {
        Icon(
            painter = painterResource(if (playing) R.drawable.ic_fm_pause else R.drawable.ic_fm_motion),
            contentDescription = if (playing) "Stop Motion Photo" else "Play Motion Photo",
            tint = Color.White
        )
    }
}

/** FilmMaster: tells the viewer when the picture is zoomed, so swiping sideways pans instead. */
@Composable
internal fun ReportZoom(state: MediaZoomState, onZoomed: (Boolean) -> Unit) {
    val current by rememberUpdatedState(onZoomed)
    LaunchedEffect(state) { snapshotFlow { state.isZoomed }.collect { current(it) } }
    DisposableEffect(state) { onDispose { current(false) } }
}
