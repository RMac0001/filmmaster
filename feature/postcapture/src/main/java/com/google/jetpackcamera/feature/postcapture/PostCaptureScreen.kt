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

import com.google.jetpackcamera.feature.postcapture.ui.CleanUpPanel
import com.google.jetpackcamera.feature.postcapture.ui.CleanUpButton
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.media3.common.util.UnstableApi
import com.google.jetpackcamera.feature.postcapture.PostCaptureViewModel.PostCaptureEvent
import com.google.jetpackcamera.feature.postcapture.edit.PhotoEditorScreen
import com.google.jetpackcamera.feature.postcapture.edit.PhotoEditorViewModel
import com.google.jetpackcamera.feature.postcapture.edit.VideoEditorScreen
import com.google.jetpackcamera.feature.postcapture.edit.VideoEditorViewModel
import com.google.jetpackcamera.feature.postcapture.ui.DeleteCurrentMediaButton
import com.google.jetpackcamera.feature.postcapture.ui.EditButton
import com.google.jetpackcamera.feature.postcapture.ui.ExitPostCaptureButton
import com.google.jetpackcamera.feature.postcapture.ui.MediaViewer
import com.google.jetpackcamera.feature.postcapture.ui.PostCaptureLayout
import com.google.jetpackcamera.feature.postcapture.ui.SaveCurrentMediaButton
import com.google.jetpackcamera.feature.postcapture.ui.ShareCurrentMediaButton
import com.google.jetpackcamera.feature.postcapture.ui.SwipeBrowseContainer
import com.google.jetpackcamera.feature.postcapture.utils.MediaSharing
import com.google.jetpackcamera.ui.components.capture.TestableSnackbar
import com.google.jetpackcamera.ui.controller.SnackBarController
import com.google.jetpackcamera.ui.uistate.SnackBarUiState
import com.google.jetpackcamera.ui.uistate.postcapture.DeleteButtonUiState
import com.google.jetpackcamera.ui.uistate.postcapture.MediaViewerUiState
import com.google.jetpackcamera.ui.uistate.postcapture.PostCaptureUiState
import com.google.jetpackcamera.ui.uistate.postcapture.ShareButtonUiState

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

    val uiState: PostCaptureUiState by viewModel.postCaptureUiState.collectAsState()
    val snackBarUiState: SnackBarUiState by viewModel.snackBarUiState.collectAsState()
    val browsePosition by viewModel.browsePosition.collectAsState()
    val cleanUpViewModel: CleanUpViewModel = hiltViewModel()
    val cleanUp by cleanUpViewModel.state.collectAsState()
    val photoEditor: PhotoEditorViewModel = hiltViewModel()
    val photoEdit by photoEditor.state.collectAsState()
    val videoEditor: VideoEditorViewModel = hiltViewModel()
    val videoEdit by videoEditor.state.collectAsState()

    PostCaptureComponent(
        uiState = uiState,
        browsePosition = browsePosition,
        photoUri = viewModel.currentPhoto,
        onShowNext = viewModel::showNextMedia,
        onShowPrevious = viewModel::showPreviousMedia,
        onNavigateBack = onNavigateBack,
        onDeleteMedia = viewModel::deleteCurrentMedia,
        onSaveMedia = viewModel::saveCurrentMedia,
        onShareCurrentMedia = viewModel::onShareCurrentMedia,
        onLoadVideo = viewModel::loadCurrentVideo,
        snackBarUiState = snackBarUiState,
        snackBarController = viewModel.snackBarController,
        onCleanUp = {
            viewModel.currentVideo?.let {
                viewModel.pauseVideo()
                cleanUpViewModel.open(it)
            }
        },
        onEdit = {
            viewModel.currentPhoto?.let(photoEditor::open)
            viewModel.currentVideo?.let {
                viewModel.pauseVideo()
                videoEditor.open(it)
            }
        }
    )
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

@OptIn(UnstableApi::class)
@Composable
fun PostCaptureComponent(
    uiState: PostCaptureUiState,
    onNavigateBack: () -> Unit,
    onSaveMedia: () -> Unit,
    onShareCurrentMedia: () -> Unit,
    onDeleteMedia: (onSuccessCallback: () -> Unit) -> Unit,
    onLoadVideo: () -> Unit,
    snackBarUiState: SnackBarUiState = SnackBarUiState.Disabled,
    snackBarController: SnackBarController? = null,
    browsePosition: Pair<Int, Int>? = null,
    onShowNext: () -> Unit = {},
    onShowPrevious: () -> Unit = {},
    // FilmMaster: opens Clean Up, for videos.
    onCleanUp: (() -> Unit)? = null,
    // FilmMaster: opens the editor.
    onEdit: (() -> Unit)? = null,
    // FilmMaster: the shown photo, for its Motion Photo clip.
    photoUri: Uri? = null
) {
    when (uiState) {
        PostCaptureUiState.Loading -> {
            MediaViewer(
                modifier = Modifier,
                onLoadVideo = {},
                uiState = MediaViewerUiState.Loading
            )
        }

        is PostCaptureUiState.Ready -> {
            PostCaptureLayout(
                mediaSurface = {
                    SwipeBrowseContainer(
                        modifier = it,
                        position = browsePosition,
                        onShowNext = onShowNext,
                        onShowPrevious = onShowPrevious
                    ) { viewerModifier ->
                        MediaViewer(
                            modifier = viewerModifier,
                            onLoadVideo = onLoadVideo,
                            uiState = uiState.viewerUiState,
                            photoUri = photoUri
                        )
                    }
                },
                exitButton = {
                    ExitPostCaptureButton(
                        modifier = it,
                        onExitPostCapture = onNavigateBack
                    )
                },
                saveButton = {
                    SaveCurrentMediaButton(modifier = it, onClick = onSaveMedia)
                },
                shareButton = {
                    if (onEdit != null && uiState.viewerUiState is MediaViewerUiState.Content) {
                        EditButton(onClick = onEdit)
                    }
                    if (onCleanUp != null && uiState.viewerUiState is MediaViewerUiState.Content.Video) {
                        CleanUpButton(onClick = onCleanUp)
                    }
                    if (uiState.shareButtonUiState is ShareButtonUiState.Ready) {
                        ShareCurrentMediaButton(
                            modifier = it,
                            onClick = onShareCurrentMedia
                        )
                    }
                },
                deleteButton = {
                    if (uiState.deleteButtonUiState is DeleteButtonUiState.Ready) {
                        DeleteCurrentMediaButton(
                            modifier = it,
                            onClick = {
                                onDeleteMedia(onNavigateBack)
                            }
                        )
                    }
                },
                snackBar = { modifier, snackbarHostState ->
                    if (snackBarUiState is SnackBarUiState.Enabled) {
                        val snackBarData = snackBarUiState.snackBarQueue.peek()
                        if (snackBarData != null) {
                            snackBarController?.let {
                                TestableSnackbar(
                                    modifier = modifier,
                                    snackbarToShow = snackBarData,
                                    snackbarHostState = snackbarHostState,
                                    snackBarController = snackBarController
                                )
                            }
                        }
                    }
                }
            )
        }
    }
}
