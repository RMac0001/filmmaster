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
package com.google.jetpackcamera.core.camera.panorama

import com.google.jetpackcamera.core.camera.R
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.core.camera.submode.SingleCameraSubMode
import com.google.jetpackcamera.core.camera.submode.hidden
import com.google.jetpackcamera.model.AspectRatio
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeDescriptor
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.FlashMode
import com.google.jetpackcamera.model.NONE_EFFECT_ID
import com.google.jetpackcamera.model.StabilizationMode
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy

/** Identifier for FilmMaster's Panorama mode. */
val PANORAMA_SUB_MODE_ID: CaptureSubModeId = CaptureSubModeId("panorama")

/** [CaptureSubModeFeatureKey] for Panorama mode in Dagger multibindings. */
object PanoramaSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = PANORAMA_SUB_MODE_ID
}

/**
 * Panorama mode: a tap starts a sweep; frames picked by the gyroscope as the phone turns are
 * stitched into one wide photo ([Panorama]).
 */
class PanoramaSubModeProvider : SingleCameraSubMode() {
    override val descriptor = CaptureSubModeDescriptor(
        id = PANORAMA_SUB_MODE_ID,
        parentCaptureMode = CaptureMode.IMAGE_ONLY,
        labelResId = R.string.capture_mode_panorama,
        // At the end of the strip, after Dual.
        sortOrder = 950,
        quickSettingsTitleResId = R.string.quick_settings_title_panorama
    )

    override val featurePolicy = CameraFeaturePolicy(
        aspectRatio = hidden(AspectRatio.THREE_FOUR),
        dynamicRange = hidden(DynamicRange.SDR),
        flashMode = hidden(FlashMode.OFF),
        // The stitcher lines frames up itself; stabilization would bend each frame.
        stabilizationMode = hidden(StabilizationMode.OFF),
        cameraEffect = hidden(NONE_EFFECT_ID)
    )
}
