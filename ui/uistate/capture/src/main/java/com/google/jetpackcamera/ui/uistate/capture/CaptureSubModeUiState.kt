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
package com.google.jetpackcamera.ui.uistate.capture

import androidx.annotation.StringRes
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.ui.uistate.SingleSelectableUiState

/** FilmMaster: id of the plain Photo item in the mode strip (no Night, Dual, etc.). */
val FILMMASTER_PHOTO_SUBMODE_ID = CaptureSubModeId("filmmaster_photo")

/** FilmMaster: the strip id of plain Video mode. */
val FILMMASTER_VIDEO_SUBMODE_ID = CaptureSubModeId("filmmaster_video")

/**
 * UI model for a single item in the capture sub-mode selector carousel.
 */
data class CaptureSubModeOption(
    val id: CaptureSubModeId,
    @param:StringRes val labelResId: Int,
    /** FilmMaster: capture mode to switch to when this item is picked, if any. */
    val parentCaptureMode: CaptureMode? = null,
    /** FilmMaster: sub-mode to activate in [parentCaptureMode], if different from [id]. */
    val targetSubModeId: CaptureSubModeId? = null
)

/**
 * UI state for the horizontal capture sub-mode selector carousel.
 *
 * Reports [Unavailable] when only the default mode (`CaptureSubModeId.DEFAULT`) is supported
 * for the active parent `CaptureMode` on the current lens, so no single-pill carousel is rendered.
 */
sealed interface CaptureSubModeUiState {
    data object Unavailable : CaptureSubModeUiState

    data class Available(
        val selectedSubMode: CaptureSubModeId,
        val availableSubModes: List<SingleSelectableUiState<CaptureSubModeOption>>
    ) : CaptureSubModeUiState

    companion object
}
