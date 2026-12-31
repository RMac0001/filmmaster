/*
 * Copyright (C) 2024 The Android Open Source Project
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
@file:kotlin.OptIn(InternalCameraApi::class)

package com.google.jetpackcamera.core.camera.concurrent

import kotlinx.coroutines.withTimeoutOrNull
import com.google.jetpackcamera.core.camera.VideoCaptureControlEvent
import android.annotation.SuppressLint
import android.os.Build
import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState as CXCameraState
import androidx.camera.core.CompositionSettings
import androidx.camera.core.TorchState
import androidx.camera.core.UseCaseGroup
import androidx.lifecycle.asFlow
import com.google.jetpackcamera.core.camera.CameraSessionContext
import com.google.jetpackcamera.core.camera.CaptureSubModeState
import com.google.jetpackcamera.core.camera.InternalCameraApi
import com.google.jetpackcamera.core.camera.PerpetualSessionSettings
import com.google.jetpackcamera.core.camera.appLensFacing
import com.google.jetpackcamera.core.camera.applyDeviceRotation
import com.google.jetpackcamera.core.camera.attachPreviewSurfaceProvider
import com.google.jetpackcamera.core.camera.concurrentCompositionScaleX
import com.google.jetpackcamera.core.camera.createUseCaseGroup
import com.google.jetpackcamera.core.camera.createVideoUseCase
import com.google.jetpackcamera.core.camera.getVideoCapture
import com.google.jetpackcamera.core.camera.mapCameraStateError
import com.google.jetpackcamera.core.camera.processFocusMeteringEvents
import com.google.jetpackcamera.core.camera.processTransientSettingEvents
import com.google.jetpackcamera.core.camera.processVideoControlEvents
import com.google.jetpackcamera.core.camera.runWithConcurrent
import com.google.jetpackcamera.core.camera.toCXConcurrentPreviewMirrorMode
import com.google.jetpackcamera.core.camera.updatePreviewOrientation
import com.google.jetpackcamera.model.CameraError
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.ImageOutputFormat
import com.google.jetpackcamera.model.MirrorMode
import com.google.jetpackcamera.model.StabilizationMode
import com.google.jetpackcamera.model.TARGET_FPS_AUTO
import com.google.jetpackcamera.model.VideoQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.jetpackcamera.core.camera.DualCameraPlacement
import com.google.jetpackcamera.core.camera.VideoRecordingState
import kotlinx.coroutines.flow.map

private const val TAG = "ConcurrentCameraSession"

// FilmMaster: how long to wait for a recording to pause before swapping cameras.
private const val PAUSE_TIMEOUT_MS = 1_000L

// Picture-in-picture placement of the secondary camera, in normalized composition coordinates.
private const val SECONDARY_CAMERA_SCALE = 1 / 3f
private const val SECONDARY_CAMERA_OFFSET_X = 2 / 3f - 0.1f
private const val SECONDARY_CAMERA_OFFSET_Y = -2 / 3f + 0.1f

@SuppressLint("RestrictedApi")
internal suspend fun CameraSessionContext.runConcurrentCameraSession(
    sessionSettings: PerpetualSessionSettings.CustomSession,
    availableConcurrentCameraInfos: List<List<CameraInfo>> =
        cameraProvider.availableConcurrentCameraInfos,
    bindConcurrentCameras: suspend (
        List<Pair<CameraSelector, CompositionSettings>>,
        UseCaseGroup,
        suspend CoroutineScope.(List<Camera>) -> Unit
    ) -> Unit = { cameraConfigs, useCaseGroup, block ->
        cameraProvider.runWithConcurrent(cameraConfigs, useCaseGroup) { concurrentCamera ->
            block(concurrentCamera.cameras)
        }
    }
) = coroutineScope {
    // Rebind when the primary lens changes, e.g. when the user flips the camera, or when the
    // user moves the picture-in-picture inset (FilmMaster).
    DualCameraPlacement.load(context)

    // FilmMaster: one video stream for the whole Dual session, so a recording keeps going when
    // the cameras are swapped (persistent recording), as in single-camera modes.
    val videoCapture = if (sessionSettings.captureMode != CaptureMode.IMAGE_ONLY) {
        val initialFacing = transientSettings.filterNotNull().first().primaryLensFacing
        val initialInfo = availableConcurrentCameraInfos.flatten()
            .firstOrNull { it.appLensFacing == initialFacing }
        initialInfo?.let { info ->
            withContext(backgroundContext) {
                createVideoUseCase(
                    info,
                    sessionSettings.aspectRatio,
                    TARGET_FPS_AUTO,
                    StabilizationMode.OFF,
                    DynamicRange.SDR,
                    VideoQuality.UNSPECIFIED,
                    // Use case mirror modes apply to the whole composited frame, so each
                    // camera is mirrored through its CompositionSettings below instead.
                    MirrorMode.OFF
                )
            }
        }
    } else {
        null
    }
    launch { processVideoControlEvents(videoCapture, captureTypeSuffix = "DualCam") }
    // Set when a recording was paused for a camera swap and should resume after it.
    var resumeAfterSwap = false

    combine(
        transientSettings
            .filterNotNull()
            .distinctUntilChanged { old, new -> old.primaryLensFacing == new.primaryLensFacing },
        DualCameraPlacement.offset
    ) { settings, insetOffset -> settings to insetOffset }
        .collectLatest { (initialTransientSettings, insetOffset) ->
            // FilmMaster: a recording can't take a new video surface while it is active (CameraX
            // hands it the old, closed one), so pause it across the camera swap and resume once
            // the cameras are back.
            if (currentCameraState.value.videoRecordingState is
                    VideoRecordingState.Active.Recording
            ) {
                videoCaptureControlEvents.send(VideoCaptureControlEvent.PauseRecordingEvent)
                withTimeoutOrNull(PAUSE_TIMEOUT_MS) {
                    currentCameraState.first {
                        it.videoRecordingState !is VideoRecordingState.Active.Recording
                    }
                }
                resumeAfterSwap = true
            }
            cameraProvider.unbindAll()
            val primaryFacing = initialTransientSettings.primaryLensFacing
            val secondaryFacing = primaryFacing.flip()
            val cameraPair =
                availableConcurrentCameraInfos.firstNotNullOfOrNull { group ->
                    val primary = group.firstOrNull { it.appLensFacing == primaryFacing }
                    val secondary = group.firstOrNull { it.appLensFacing == secondaryFacing }
                    if (primary != null && secondary != null) primary to secondary else null
                }
            if (cameraPair == null) {
                reportSubModeFailure(
                    sessionSettings,
                    IllegalStateException("No concurrent camera pair for $primaryFacing")
                )
                return@collectLatest
            }
            val (primaryCameraInfo, secondaryCameraInfo) = cameraPair

            val primaryLensFacing = primaryCameraInfo.appLensFacing
            val secondaryLensFacing = secondaryCameraInfo.appLensFacing
            Log.d(
                TAG,
                "Starting new concurrent camera session " +
                    "[primary: $primaryLensFacing, secondary: $secondaryLensFacing]"
            )

            try {
                // Keep blocking camera lookups and use case setup off the calling thread.
                val useCaseGroup = withContext(backgroundContext) {
                    createUseCaseGroup(
                        cameraInfo = primaryCameraInfo,
                        initialTransientSettings = initialTransientSettings,
                        stabilizationMode = StabilizationMode.OFF,
                        aspectRatio = sessionSettings.aspectRatio,
                        imageFormat = ImageOutputFormat.JPEG,
                        captureMode = sessionSettings.captureMode,
                        videoCaptureUseCase = videoCapture,
                        previewMirrorMode = sessionSettings.mirrorMode
                            .toCXConcurrentPreviewMirrorMode(),
                        composedFrames = true
                    )
                }.apply { attachPreviewSurfaceProvider(useCaseGroup = this) }

                val cameraConfigs = listOf(
                    Pair(
                        primaryCameraInfo.cameraSelector,
                        CompositionSettings.Builder()
                            .setAlpha(1.0f)
                            .setOffset(0.0f, 0.0f)
                            .setScale(
                                sessionSettings.mirrorMode.concurrentCompositionScaleX(
                                    scale = 1.0f,
                                    lensFacing = primaryLensFacing
                                ),
                                1.0f
                            )
                            .build()
                    ),
                    Pair(
                        secondaryCameraInfo.cameraSelector,
                        CompositionSettings.Builder()
                            .setAlpha(1.0f)
                            .setOffset(insetOffset.x, insetOffset.y)
                            .setScale(
                                sessionSettings.mirrorMode.concurrentCompositionScaleX(
                                    scale = SECONDARY_CAMERA_SCALE,
                                    lensFacing = secondaryLensFacing
                                ),
                                SECONDARY_CAMERA_SCALE
                            )
                            .build()
                    )
                )

                bindConcurrentCameras(cameraConfigs, useCaseGroup) { cameras ->
                    Log.d(TAG, "Concurrent camera session started")

                    // FilmMaster: allow moving the inset only while not recording.
                    launch {
                        try {
                            currentCameraState
                                .map { it.videoRecordingState is VideoRecordingState.Inactive }
                                .distinctUntilChanged()
                                .collect { DualCameraPlacement.setEditable(it) }
                        } finally {
                            DualCameraPlacement.setEditable(false)
                        }
                    }
                    // todo: concurrent camera only ever lists one camera
                    val primaryCamera = cameras.first {
                        it.cameraInfo.appLensFacing == primaryCameraInfo.appLensFacing
                    }
                    updatePreviewOrientation(primaryCamera.cameraInfo, useCaseGroup)

                    launch {
                        processFocusMeteringEvents(
                            primaryCamera.cameraInfo,
                            primaryCamera.cameraControl
                        )
                    }

                    launch {
                        primaryCameraInfo.torchState.asFlow().collectLatest { torchState ->
                            currentCameraState.update { old ->
                                old.copy(isTorchEnabled = torchState == TorchState.ON)
                            }
                        }
                    }

                    // Update CameraState to reflect when camera is running and any camera errors
                    launch {
                        fun mappedErrorOf(states: Pair<CXCameraState, CXCameraState>) =
                            (states.first.error ?: states.second.error)
                                ?.let { mapCameraStateError(it) }

                        combine(
                            primaryCameraInfo.cameraState.asFlow().filterNotNull(),
                            secondaryCameraInfo.cameraState.asFlow().filterNotNull()
                        ) { primaryState, secondaryState ->
                            primaryState to secondaryState
                        }
                            .distinctUntilChanged()
                            // Report a stream configuration failure once. The cameras keep
                            // emitting the error while they close.
                            .transformWhile { states ->
                                emit(states)
                                mappedErrorOf(states) != CameraError.StreamConfigError
                            }
                            .onCompletion {
                                currentCameraState.update { old ->
                                    old.copy(
                                        isCameraRunning = false
                                    )
                                }
                            }
                            .collectLatest { states ->
                                val (primaryState, secondaryState) = states
                                val mappedError = mappedErrorOf(states)
                                if (mappedError == CameraError.StreamConfigError) {
                                    reportSubModeFailure(
                                        sessionSettings,
                                        IllegalStateException(
                                            "Concurrent stream configuration failed"
                                        )
                                    )
                                    return@collectLatest
                                }
                                val bothOpen = primaryState.type == CXCameraState.Type.OPEN &&
                                    secondaryState.type == CXCameraState.Type.OPEN
                                if (bothOpen && resumeAfterSwap) {
                                    resumeAfterSwap = false
                                    videoCaptureControlEvents.send(
                                        VideoCaptureControlEvent.ResumeRecordingEvent
                                    )
                                }
                                currentCameraState.update { old ->
                                    old.copy(
                                        isCameraRunning =
                                        primaryState.type == CXCameraState.Type.OPEN,
                                        cameraError = when {
                                            mappedError != null -> mappedError
                                            bothOpen -> null
                                            else -> old.cameraError
                                        },
                                        captureSubModeState = if (bothOpen) {
                                            CaptureSubModeState.Idle
                                        } else {
                                            old.captureSubModeState
                                        }
                                    )
                                }
                            }
                    }

                    // update cameraState to mirror the current zoomState
                    launch {
                        primaryCamera.cameraInfo.zoomState.asFlow()
                            .filterNotNull()
                            .distinctUntilChanged()
                            .collectLatest { zoomState ->
                                val settings = transientSettings.value
                                // TODO: remove checks after buggy zoomState is fixed on API < 30
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                                    if (zoomState.zoomRatio != 1.0f ||
                                        settings == null ||
                                        zoomState.zoomRatio ==
                                        settings.zoomRatios[primaryCamera.cameraInfo.appLensFacing]
                                    ) {
                                        currentCameraState.update { old ->
                                            old.copy(
                                                zoomRatios = old.zoomRatios.toMutableMap().apply {
                                                    put(
                                                        primaryCamera.cameraInfo.appLensFacing,
                                                        zoomState.zoomRatio
                                                    )
                                                }.toMap(),
                                                linearZoomScales =
                                                old.linearZoomScales.toMutableMap().apply {
                                                    put(
                                                        primaryCamera.cameraInfo.appLensFacing,
                                                        zoomState.linearZoom
                                                    )
                                                }.toMap()
                                            )
                                        }
                                    }
                                }
                            }
                    }

                    applyDeviceRotation(initialTransientSettings.deviceRotation, useCaseGroup)
                    processTransientSettingEvents(
                        primaryCamera,
                        perLensConstraints[primaryLensFacing],
                        useCaseGroup,
                        initialTransientSettings,
                        transientSettings,
                        null
                    )
                }
            } catch (e: IllegalArgumentException) {
                Log.e(TAG, "Failed to bind concurrent use cases to lifecycle", e)
                if (cameraProvider.availableCameraInfos.isEmpty()) {
                    currentCameraState.update { old ->
                        old.copy(isCameraRunning = false, cameraError = CameraError.CameraRemoved)
                    }
                } else {
                    reportSubModeFailure(sessionSettings, e)
                }
                kotlinx.coroutines.awaitCancellation()
            }
        }
}

/**
 * Reports that the concurrent session failed, so the camera system switches back to the default
 * sub-mode and rebinds a single camera.
 */
private fun CameraSessionContext.reportSubModeFailure(
    sessionSettings: PerpetualSessionSettings.CustomSession,
    error: Throwable
) {
    currentCameraState.update { old ->
        old.copy(
            isCameraRunning = false,
            captureSubModeState = CaptureSubModeState.Error(
                subModeId = sessionSettings.subModeKey.id,
                error = error
            )
        )
    }
}
