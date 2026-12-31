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
package com.google.jetpackcamera.core.camera.scan

import com.google.jetpackcamera.core.camera.R
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.core.camera.submode.SingleCameraSubMode
import com.google.jetpackcamera.core.camera.submode.hidden
import com.google.jetpackcamera.model.AspectRatio
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeDescriptor
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.NONE_EFFECT_ID
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy

/** Identifier for FilmMaster's Scan mode. */
val SCAN_SUB_MODE_ID: CaptureSubModeId = CaptureSubModeId("scan")

/** [CaptureSubModeFeatureKey] for Scan mode in Dagger multibindings. */
object ScanSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = SCAN_SUB_MODE_ID
}

/**
 * Scan mode: documents, text (copy and translate) and identifying what's in view. The camera
 * runs as in Photo; the shutter is handed to the Scan screen, which reads the viewfinder.
 */
class ScanSubModeProvider : SingleCameraSubMode() {
    override val descriptor = CaptureSubModeDescriptor(
        id = SCAN_SUB_MODE_ID,
        parentCaptureMode = CaptureMode.IMAGE_ONLY,
        labelResId = R.string.capture_mode_scan,
        // The far left of the strip, left of Motion.
        sortOrder = 1,
        quickSettingsTitleResId = R.string.quick_settings_title_scan
    )

    override val featurePolicy = CameraFeaturePolicy(
        aspectRatio = hidden(AspectRatio.THREE_FOUR),
        // SDR keeps the readable (TextureView) viewfinder.
        dynamicRange = hidden(DynamicRange.SDR),
        cameraEffect = hidden(NONE_EFFECT_ID)
    )
}
