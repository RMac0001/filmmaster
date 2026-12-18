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
package com.google.jetpackcamera.core.camera.timelapse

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
import com.google.jetpackcamera.model.FlashMode
import com.google.jetpackcamera.model.NONE_EFFECT_ID
import com.google.jetpackcamera.model.StabilizationMode
import com.google.jetpackcamera.model.TARGET_FPS_AUTO
import com.google.jetpackcamera.model.VideoQuality
import com.google.jetpackcamera.settings.model.CameraAppSettings
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy
import com.google.jetpackcamera.settings.model.CameraSystemConstraints
import com.google.jetpackcamera.settings.model.OptionVisibility
import com.google.jetpackcamera.settings.model.SettingConfig

/** Identifier for FilmMaster's Time Lapse mode. */
val TIME_LAPSE_SUB_MODE_ID: CaptureSubModeId = CaptureSubModeId("time_lapse")

/** [CaptureSubModeFeatureKey] for Time Lapse in Dagger multibindings. */
object TimeLapseSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = TIME_LAPSE_SUB_MODE_ID
}

/**
 * Time Lapse: the camera keeps one frame every so often and writes them as 30 fps video, so time
 * runs 5x to 120x faster. No sound. Frames come from an ImageAnalysis stream and go through
 * FilmMaster's own encoder ([TimeLapseEncoder]) rather than CameraX's Recorder.
 */
class TimeLapseSubModeProvider : CaptureSubModeProvider {
    override val descriptor = CaptureSubModeDescriptor(
        id = TIME_LAPSE_SUB_MODE_ID,
        parentCaptureMode = CaptureMode.VIDEO_ONLY,
        labelResId = R.string.capture_mode_time_lapse,
        // Right of Slow Motion, left of Dual.
        sortOrder = 6,
        quickSettingsTitleResId = R.string.quick_settings_title_time_lapse
    )

    override val featurePolicy = CameraFeaturePolicy(
        aspectRatio = hidden(AspectRatio.NINE_SIXTEEN),
        dynamicRange = hidden(DynamicRange.SDR),
        flashMode = hidden(FlashMode.OFF),
        stabilizationMode = hidden(StabilizationMode.OFF),
        targetFrameRate = hidden(TARGET_FPS_AUTO),
        cameraEffect = hidden(NONE_EFFECT_ID),
        videoQuality = hidden(VideoQuality.FHD)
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

    // The normal single-camera session; the session swaps its video stream for frame analysis.
    override val sessionBinding =
        CameraSessionBinding.SingleCamera { _, baseSelector -> baseSelector }
}

private fun <T : Any> hidden(value: T): SettingConfig<T> = SettingConfig(
    defaultValue = value,
    visibility = OptionVisibility.Hidden
)
