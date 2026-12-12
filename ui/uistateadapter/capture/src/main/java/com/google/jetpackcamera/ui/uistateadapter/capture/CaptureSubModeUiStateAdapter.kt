/*
 * Copyright (C) 2026 The Android Open Source Project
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
package com.google.jetpackcamera.ui.uistateadapter.capture

import com.google.jetpackcamera.ui.uistate.capture.FILMMASTER_VIDEO_SUBMODE_ID
import com.google.jetpackcamera.core.camera.VideoRecordingState
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeDescriptor
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.settings.model.CameraAppSettings
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy
import com.google.jetpackcamera.settings.model.CameraSystemConstraints
import com.google.jetpackcamera.settings.model.forCurrentLens
import com.google.jetpackcamera.ui.uistate.SingleSelectableUiState
import com.google.jetpackcamera.ui.uistate.capture.CaptureSubModeOption
import com.google.jetpackcamera.ui.uistate.capture.CaptureSubModeUiState
import com.google.jetpackcamera.ui.uistate.capture.FILMMASTER_PHOTO_SUBMODE_ID

/**
 * Derives [CaptureSubModeUiState] from the active parent [CaptureMode], lens constraints,
 * and feature policy.
 *
 * Behavior:
 * 1. If video recording is active or `externalCaptureMode != ExternalCaptureMode.Standard`,
 *    returns [CaptureSubModeUiState.Unavailable].
 * 2. Filters `CameraConstraints.supportedCaptureSubModes` (on the current lens) against
 *    `CameraSystemConstraints.captureSubModeDescriptors` whose `parentCaptureMode` matches
 *    `cameraAppSettings.captureMode`, and excludes any sub-mode whose `captureSubModePolicies`
 *    conflicts with `cameraFeaturePolicy` (`cameraFeaturePolicy.isCompatibleWith(subModePolicy)`).
 * 3. If no non-default sub-modes remain for the active parent `CaptureMode`, returns
 *    [CaptureSubModeUiState.Unavailable] (no single-pill carousel).
 * 4. Otherwise, synthesizes the `CaptureSubModeId.DEFAULT` descriptor (`sortOrder = 0`,
 *    with default label for `STANDARD` / `IMAGE_ONLY` / `VIDEO_ONLY`), sorts all descriptors
 *    by `(sortOrder, id.value)` so providers can place items either to the left (`sortOrder < 0`)
 *    or right (`sortOrder > 0`) of the default option, and returns [CaptureSubModeUiState.Available].
 */
internal fun CaptureSubModeUiState.Companion.from(
    systemConstraints: CameraSystemConstraints,
    cameraAppSettings: CameraAppSettings,
    videoRecordingState: VideoRecordingState,
    externalCaptureMode: ExternalCaptureMode = ExternalCaptureMode.Standard,
    cameraFeaturePolicy: CameraFeaturePolicy? = null
): CaptureSubModeUiState {
    if (videoRecordingState !is VideoRecordingState.Inactive ||
        externalCaptureMode != ExternalCaptureMode.Standard
    ) {
        return CaptureSubModeUiState.Unavailable
    }

    val currentLensConstraints = systemConstraints.forCurrentLens(cameraAppSettings)
        ?: return CaptureSubModeUiState.Unavailable

    // FilmMaster: one Pixel-style mode strip covering every capture mode, instead of only the
    // sub-modes of the current mode. Night sits left of Photo, Dual right of Video.
    val defaultOverrideIds = currentLensConstraints.defaultCaptureSubModes.values.toSet()
    val extraDescriptors = currentLensConstraints.supportedCaptureSubModes
        .asSequence()
        .filter { it != CaptureSubModeId.DEFAULT && it !in defaultOverrideIds }
        .mapNotNull { id -> systemConstraints.captureSubModeDescriptors[id] }
        .filter { descriptor ->
            val subModePolicy = systemConstraints.captureSubModePolicies[descriptor.id]
            if (cameraFeaturePolicy != null && subModePolicy != null) {
                cameraFeaturePolicy.isCompatibleWith(subModePolicy)
            } else {
                true
            }
        }
        .toList()

    val order = compareBy<CaptureSubModeDescriptor> { it.sortOrder }.thenBy { it.id.value }
    // FilmMaster: modes with a sort order of 900 or more go at the right end.
    val photoSide = extraDescriptors
        .filter { it.parentCaptureMode != CaptureMode.VIDEO_ONLY && it.sortOrder < END_OF_STRIP }
        .sortedWith(order)
    val endSide = extraDescriptors
        .filter { it.sortOrder >= END_OF_STRIP }
        .sortedWith(order)
    val videoSide = extraDescriptors
        .filter { it.parentCaptureMode == CaptureMode.VIDEO_ONLY && it.sortOrder < END_OF_STRIP }
        .sortedWith(order)

    fun optionFor(descriptor: CaptureSubModeDescriptor) = SingleSelectableUiState.SelectableUi(
        CaptureSubModeOption(
            id = descriptor.id,
            labelResId = descriptor.labelResId,
            parentCaptureMode = descriptor.parentCaptureMode,
            targetSubModeId = descriptor.id
        )
    )

    val options = photoSide.map(::optionFor) +
        SingleSelectableUiState.SelectableUi(
            CaptureSubModeOption(
                id = FILMMASTER_PHOTO_ID,
                labelResId = R.string.capture_mode_photo_default,
                parentCaptureMode = CaptureMode.STANDARD,
                targetSubModeId = CaptureSubModeId.DEFAULT
            )
        ) +
        SingleSelectableUiState.SelectableUi(
            CaptureSubModeOption(
                id = FILMMASTER_VIDEO_ID,
                labelResId = R.string.capture_mode_video_default,
                parentCaptureMode = CaptureMode.VIDEO_ONLY,
                targetSubModeId = CaptureSubModeId.DEFAULT
            )
        ) +
        videoSide.map(::optionFor) +
        endSide.map(::optionFor)

    val currentSubMode = cameraAppSettings.captureSubModeId
    val selectedId = when {
        currentSubMode != CaptureSubModeId.DEFAULT &&
            extraDescriptors.any { it.id == currentSubMode } -> currentSubMode
        cameraAppSettings.captureMode == CaptureMode.VIDEO_ONLY -> FILMMASTER_VIDEO_ID
        else -> FILMMASTER_PHOTO_ID
    }

    return CaptureSubModeUiState.Available(
        selectedSubMode = selectedId,
        availableSubModes = options
    )
}

/** Carousel-only ids for the plain Photo and Video entries. */
private val FILMMASTER_PHOTO_ID = FILMMASTER_PHOTO_SUBMODE_ID
private val FILMMASTER_VIDEO_ID = FILMMASTER_VIDEO_SUBMODE_ID

/** Sub-modes with this sort order or higher go at the right end of the strip. */
private const val END_OF_STRIP = 900
