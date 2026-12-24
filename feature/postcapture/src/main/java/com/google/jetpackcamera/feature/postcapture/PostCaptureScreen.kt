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
package com.google.jetpackcamera.feature.postcapture

import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.media3.common.util.UnstableApi
import com.google.jetpackcamera.feature.postcapture.PostCaptureViewModel.PostCaptureEvent
import com.google.jetpackcamera.feature.postcapture.edit.PhotoEditorScreen
import com.google.jetpackcamera.feature.postcapture.edit.PhotoEditorViewModel
import com.google.jetpackcamera.feature.postcapture.edit.VideoEditorScreen
import com.google.jetpackcamera.feature.postcapture.edit.VideoEditorViewModel
import com.google.jetpackcamera.feature.postcapture.ui.CleanUpPanel
import com.google.jetpackcamera.feature.postcapture.ui.ViewerActions
import com.google.jetpackcamera.feature.postcapture.ui.ViewerScreen
import com.google.jetpackcamera.feature.postcapture.utils.MediaSharing
import com.google.jetpackcamera.model.MediaDescriptor
import com.google.jetpackcamera.ui.components.capture.PillSnackbarHost
import com.google.jetpackcamera.ui.components.capture.TestableSnackbar
import com.google.jetpackcamera.ui.controller.SnackBarController
import com.google.jetpackcamera.ui.uistate.SnackBarUiState

private const val TAG = "PostCaptureScreen"

@OptIn(UnstableApi::class)
@Composable
fun PostCaptureScreen(
    onNavigateBack: () -> Unit,
    viewModel: PostCaptureViewModel = hiltViewModel()
) {
    Log.d(TAG, "PostCaptureScreen")

    val context = LocalContext.current

    LaunchedEffect(Unit) {
        for (event in viewModel.uiEvents) {
            when (event) {
                is PostCaptureEvent.ShareMedia -> {
                    MediaSharing.shareMedia(context, event.media)
                }
            }
        }
    }

    val snackBarUiState: SnackBarUiState by viewModel.snackBarUiState.collectAsState()
    val items by viewModel.mediaList.collectAsState()
    val current by viewModel.currentMedia.collectAsState()
    val shown by viewModel.shownMedia.collectAsState()
    val cleanUpViewModel: CleanUpViewModel = hiltViewModel()
    val cleanUp by cleanUpViewModel.state.collectAsState()
    val photoEditor: PhotoEditorViewModel = hiltViewModel()
    val photoEdit by photoEditor.state.collectAsState()
    val videoEditor: VideoEditorViewModel = hiltViewModel()
    val videoEdit by videoEditor.state.collectAsState()

    // FilmMaster: Phase 8, the viewer laid out like Pixel Camera's.
    Box {
        ViewerScreen(
            items = items,
            current = current as? MediaDescriptor.Content,
            shown = shown,
            actions = ViewerActions(
                onClose = onNavigateBack,
                onShow = viewModel::showMedia,
                onLoadVideo = viewModel::loadCurrentVideo,
                onShare = viewModel::onShareCurrentMedia,
                onEdit = {
                    viewModel.currentPhoto?.let(photoEditor::open)
                    viewModel.currentVideo?.let {
                        viewModel.pauseVideo()
                        videoEditor.open(it)
                    }
                },
                onCleanUp = {
                    viewModel.currentVideo?.let {
                        viewModel.pauseVideo()
                        cleanUpViewModel.open(it)
                    }
                },
                onSave = viewModel::saveCurrentMedia,
                onDelete = { viewModel.deleteCurrentMedia(onNavigateBack) }
            )
        )
        ViewerSnackbar(snackBarUiState, viewModel.snackBarController)
    }
    videoEdit?.let { VideoEditorScreen(it, videoEditor, onSaved = viewModel::showNew) }
    // FilmMaster: the photo editor, over the viewer (Phase 7).
    photoEdit?.let { PhotoEditorScreen(it, photoEditor, onSaved = viewModel::showNew) }
    // FilmMaster: Clean Up, over the viewer.
    cleanUp?.let { state ->
        CleanUpPanel(
            state = state,
            onChoose = cleanUpViewModel::choose,
            onListen = {
                viewModel.pauseVideo()
                cleanUpViewModel.listen(it)
            },
            onSave = { cleanUpViewModel.save(viewModel::showNew) },
            onClose = cleanUpViewModel::close
        )
    }
}

/** Messages such as "Image saved successfully", above the buttons. */
@Composable
private fun BoxScope.ViewerSnackbar(state: SnackBarUiState, controller: SnackBarController) {
    val host = remember { SnackbarHostState() }
    PillSnackbarHost(
        snackbarHostState = host,
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 150.dp)
    )
    val message = (state as? SnackBarUiState.Enabled)?.snackBarQueue?.peek() ?: return
    TestableSnackbar(
        modifier = Modifier,
        snackbarToShow = message,
        snackbarHostState = host,
        snackBarController = controller
    )
}
