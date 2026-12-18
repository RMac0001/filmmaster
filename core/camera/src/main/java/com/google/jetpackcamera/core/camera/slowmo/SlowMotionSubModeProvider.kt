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
package com.google.jetpackcamera.core.camera.slowmo

import android.content.Context
import android.util.Log
import android.util.Range
import androidx.camera.core.CameraInfo
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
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

private const val TAG = "SlowMotion"

/** Identifier for FilmMaster's Slow Motion mode. */
val SLOW_MOTION_SUB_MODE_ID: CaptureSubModeId = CaptureSubModeId("slow_motion")

/** Slow Motion's capture rates: 4x (120 fps) and 8x (240 fps) when played at 30 fps. */
const val SLOW_MOTION_FPS_4X = 120
const val SLOW_MOTION_FPS_8X = 240

/** [CaptureSubModeFeatureKey] for Slow Motion in Dagger multibindings. */
object SlowMotionSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = SLOW_MOTION_SUB_MODE_ID
}

/**
 * Slow Motion: 1080p video captured at 120 or 240 fps with CameraX's high-speed session and
 * written to play back at 30 fps, so it plays 4x or 8x slower. No sound, as on the Pixel. Shown
 * only for cameras with high-speed video (the back camera on the Pixel 10 Pro XL).
 */
class SlowMotionSubModeProvider : CaptureSubModeProvider {
    override val descriptor = CaptureSubModeDescriptor(
        id = SLOW_MOTION_SUB_MODE_ID,
        parentCaptureMode = CaptureMode.VIDEO_ONLY,
        labelResId = R.string.capture_mode_slow_motion,
        // Right of Video, left of Dual.
        sortOrder = 5,
        quickSettingsTitleResId = R.string.quick_settings_title_slow_motion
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
    ): Boolean = try {
        Recorder.getHighSpeedVideoCapabilities(cameraInfo)
            ?.getSupportedQualities(androidx.camera.core.DynamicRange.SDR)
            ?.isNotEmpty() == true
    } catch (e: Exception) {
        Log.w(TAG, "Failed to query high-speed video support", e)
        false
    }

    override fun isCompatibleWith(
        settings: CameraAppSettings,
        systemConstraints: CameraSystemConstraints,
        externalCaptureMode: ExternalCaptureMode
    ): Boolean = super.isCompatibleWith(settings, systemConstraints, externalCaptureMode) &&
        externalCaptureMode == ExternalCaptureMode.Standard

    // The normal single-camera session; [highSpeedSessionConfig] changes how it is bound.
    override val sessionBinding =
        CameraSessionBinding.SingleCamera { _, baseSelector -> baseSelector }
}

private fun <T : Any> hidden(value: T): SettingConfig<T> = SettingConfig(
    defaultValue = value,
    visibility = OptionVisibility.Hidden
)

/**
 * The high-speed session for the preview and video in [useCaseGroup], at [fps] if the camera
 * offers it, else at the nearest rate it does offer.
 */
internal fun highSpeedSessionConfig(
    cameraInfo: CameraInfo,
    useCaseGroup: UseCaseGroup,
    fps: Int
): HighSpeedVideoSessionConfig {
    val preview = useCaseGroup.useCases.filterIsInstance<Preview>().first()

    @Suppress("UNCHECKED_CAST")
    val videoCapture = useCaseGroup.useCases.filterIsInstance<VideoCapture<*>>().first()
        as VideoCapture<Recorder>
    val probe = HighSpeedVideoSessionConfig(videoCapture, preview)
    val fixedRates = cameraInfo.getSupportedFrameRateRanges(probe)
        .filter { it.lower == it.upper }
    val range = fixedRates.minByOrNull { kotlin.math.abs(it.upper - fps) }
        ?: Range(fps, fps)
    Log.d(TAG, "High-speed rates $fixedRates; recording at $range")
    return HighSpeedVideoSessionConfig(
        videoCapture = videoCapture,
        preview = preview,
        frameRateRange = range,
        isSlowMotionEnabled = true
    )
}
