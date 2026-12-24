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
package com.google.jetpackcamera.core.camera.widescreen

import android.content.Context
import androidx.camera.core.CameraInfo
import androidx.camera.lifecycle.ProcessCameraProvider
import com.google.jetpackcamera.core.camera.R
import com.google.jetpackcamera.core.camera.submode.CameraSessionBinding
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeProvider
import com.google.jetpackcamera.model.AspectRatio
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeDescriptor
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.model.NONE_EFFECT_ID
import com.google.jetpackcamera.settings.model.CameraAppSettings
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy
import com.google.jetpackcamera.settings.model.CameraSystemConstraints
import com.google.jetpackcamera.settings.model.OptionVisibility
import com.google.jetpackcamera.settings.model.SettingConfig

/** Identifier for FilmMaster's Widescreen mode. */
val WIDESCREEN_SUB_MODE_ID: CaptureSubModeId = CaptureSubModeId("widescreen")

/** [CaptureSubModeFeatureKey] for Widescreen mode in Dagger multibindings. */
object WidescreenSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = WIDESCREEN_SUB_MODE_ID
}

/**
 * Widescreen mode: photos in the 65:24 shape of panoramic film, cut from the middle of the main
 * camera's full picture along the phone's long side.
 */
class WidescreenSubModeProvider : CaptureSubModeProvider {
    override val descriptor = CaptureSubModeDescriptor(
        id = WIDESCREEN_SUB_MODE_ID,
        parentCaptureMode = CaptureMode.IMAGE_ONLY,
        labelResId = R.string.capture_mode_widescreen,
        // Between Night and Portrait.
        sortOrder = 12,
        quickSettingsTitleResId = R.string.quick_settings_title_widescreen
    )

    override val featurePolicy = CameraFeaturePolicy(
        // The whole sensor, so the strip is as long as it can be.
        aspectRatio = hidden(AspectRatio.THREE_FOUR),
        dynamicRange = hidden(DynamicRange.SDR),
        cameraEffect = hidden(NONE_EFFECT_ID)
    )

    override suspend fun isSupported(
        context: Context,
        cameraProvider: ProcessCameraProvider,
        cameraInfo: CameraInfo
    ): Boolean = true

    override fun isCompatibleWith(
        settings: CameraAppSettings,
        systemConstraints: CameraSystemConstraints,
        externalCaptureMode: ExternalCaptureMode
    ): Boolean = super.isCompatibleWith(settings, systemConstraints, externalCaptureMode) &&
        externalCaptureMode == ExternalCaptureMode.Standard

    override val sessionBinding =
        CameraSessionBinding.SingleCamera { _, baseSelector -> baseSelector }
}

private fun <T : Any> hidden(value: T): SettingConfig<T> = SettingConfig(
    defaultValue = value,
    visibility = OptionVisibility.Hidden
)
