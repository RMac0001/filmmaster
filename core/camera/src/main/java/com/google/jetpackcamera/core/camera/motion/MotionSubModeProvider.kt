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
package com.google.jetpackcamera.core.camera.motion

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

/** Identifier for FilmMaster's Motion mode. */
val MOTION_SUB_MODE_ID: CaptureSubModeId = CaptureSubModeId("motion")

/** [CaptureSubModeFeatureKey] for Motion mode in Dagger multibindings. */
object MotionSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = MOTION_SUB_MODE_ID
}

/**
 * Motion mode: a tap takes a few seconds of frames from an ImageAnalysis stream, lines them up
 * and blends them into one photo ([LongExposure]): still things stay sharp, moving things blur.
 */
class MotionSubModeProvider : SingleCameraSubMode() {
    override val descriptor = CaptureSubModeDescriptor(
        id = MOTION_SUB_MODE_ID,
        parentCaptureMode = CaptureMode.IMAGE_ONLY,
        labelResId = R.string.capture_mode_motion,
        // Left of Night, which is left of Photo.
        sortOrder = 5,
        quickSettingsTitleResId = R.string.quick_settings_title_motion
    )

    override val featurePolicy = CameraFeaturePolicy(
        aspectRatio = hidden(AspectRatio.THREE_FOUR),
        dynamicRange = hidden(DynamicRange.SDR),
        flashMode = hidden(FlashMode.OFF),
        // Preview stabilization can't run with a 12 MP frame stream; Long Exposure lines the
        // frames up itself.
        stabilizationMode = hidden(StabilizationMode.OFF),
        cameraEffect = hidden(NONE_EFFECT_ID)
    )
}
