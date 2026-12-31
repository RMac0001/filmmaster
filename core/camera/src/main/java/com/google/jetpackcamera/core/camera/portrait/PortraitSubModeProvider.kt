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
package com.google.jetpackcamera.core.camera.portrait

import com.google.jetpackcamera.core.camera.R
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.core.camera.submode.SingleCameraSubMode
import com.google.jetpackcamera.core.camera.submode.hidden
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeDescriptor
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.NONE_EFFECT_ID
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy

/** Identifier for FilmMaster's Portrait mode. */
val PORTRAIT_SUB_MODE_ID: CaptureSubModeId = CaptureSubModeId("portrait")

/** [CaptureSubModeFeatureKey] for Portrait mode in Dagger multibindings. */
object PortraitSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = PORTRAIT_SUB_MODE_ID
}

/**
 * Portrait mode: photos with the background blurred like a fast lens. The viewfinder shows the
 * blur live (PortraitEffect); each saved photo is finished at full size (PortraitPhoto).
 */
class PortraitSubModeProvider : SingleCameraSubMode() {
    override val descriptor = CaptureSubModeDescriptor(
        id = PORTRAIT_SUB_MODE_ID,
        parentCaptureMode = CaptureMode.IMAGE_ONLY,
        labelResId = R.string.capture_mode_portrait,
        // Between Night and Photo.
        sortOrder = 15,
        quickSettingsTitleResId = R.string.quick_settings_title_portrait
    )

    override val featurePolicy = CameraFeaturePolicy(
        // The effect draws standard (8-bit) frames.
        dynamicRange = hidden(DynamicRange.SDR),
        cameraEffect = hidden(NONE_EFFECT_ID)
    )
}
