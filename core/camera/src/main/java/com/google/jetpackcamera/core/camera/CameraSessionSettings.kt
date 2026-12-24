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
package com.google.jetpackcamera.core.camera

import com.google.jetpackcamera.model.TimeLapseStyle
import com.google.jetpackcamera.model.ProCaptureOptions
import com.google.jetpackcamera.core.camera.effects.CameraEffectFeatureKey
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.model.AspectRatio
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.DeviceRotation
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.FlashMode
import com.google.jetpackcamera.model.ImageOutputFormat
import com.google.jetpackcamera.model.LensFacing
import com.google.jetpackcamera.model.LowLightBoostPriority
import com.google.jetpackcamera.model.MirrorMode
import com.google.jetpackcamera.model.StabilizationMode
import com.google.jetpackcamera.model.TestPattern
import com.google.jetpackcamera.model.ManualControls
import com.google.jetpackcamera.model.VideoQuality

/**
 * Camera settings that persist as long as a camera is running.
 *
 * Any change in these settings will require calling [ProcessCameraProvider.runWith] with
 * updates [CameraSelector] and/or [UseCaseGroup]
 */
@InternalCameraApi
sealed interface PerpetualSessionSettings {
    val aspectRatio: AspectRatio
    val captureMode: CaptureMode

    data class SingleCamera(
        override val aspectRatio: AspectRatio,
        override val captureMode: CaptureMode,
        val activeCameraEffect: CameraEffectFeatureKey?,
        val targetFrameRate: Int,
        val stabilizationMode: StabilizationMode,
        val dynamicRange: DynamicRange,
        val videoQuality: VideoQuality,
        val mirrorMode: MirrorMode,
        val imageFormat: ImageOutputFormat,
        val lowLightBoostPriority: LowLightBoostPriority,
        val activeCaptureSubMode: CaptureSubModeFeatureKey? = null,
        // FilmMaster: Pro mode's RAW and lens lock (default outside Pro).
        val proCapture: ProCaptureOptions = ProCaptureOptions(),
        // FilmMaster: Photo mode without its video stream, so the back flash fires.
        val photoOnlyForFlash: Boolean = false,
        // FilmMaster: Slow Motion's capture rate (120 or 240), or null for normal video.
        val highSpeedFps: Int? = null,
        // FilmMaster: Time Lapse's style, or null outside Time Lapse. Time Lapse swaps the video
        // stream for frame analysis and its own encoder.
        val timeLapseStyle: TimeLapseStyle? = null,
        // FilmMaster: Cinematic Pan: no sound, and the file is slowed to half speed when saved.
        val cinematicPan: Boolean = false,
        // FilmMaster: FanCam: a 1080p copy following the tracked subject is made when saved.
        val fanCam: Boolean = false,
        // FilmMaster: Motion mode adds a 12 MP frame stream for Long Exposure.
        val motion: Boolean = false,
        // FilmMaster: Panorama mode adds a frame stream for its sweep.
        val panorama: Boolean = false,
        // FilmMaster: Portrait mode's live background blur on the viewfinder.
        val portrait: Boolean = false,
        // FilmMaster: Video mode's Cinematic Blur, drawn into the viewfinder and the video.
        val cinematicBlur: Boolean = false,
        // FilmMaster: Video mode's Single Take.
        val singleTake: Boolean = false,
        // FilmMaster: a filter is drawn into the viewfinder and the video.
        val liveLook: Boolean = false,
        // FilmMaster: Selfie Framing crops the front camera's picture around the faces.
        val selfieFraming: Boolean = false
    ) : PerpetualSessionSettings

    /**
     * A session whose use cases are created by a capture sub-mode provider.
     */
    data class CustomSession(
        val subModeKey: CaptureSubModeFeatureKey,
        override val aspectRatio: AspectRatio,
        override val captureMode: CaptureMode,
        val mirrorMode: MirrorMode = MirrorMode.OFF
    ) : PerpetualSessionSettings
}

/**
 * Camera settings that can change while the camera is running.
 *
 * Any changes in these settings can be applied either directly to use cases via their
 * setter methods or to [androidx.camera.core.CameraControl].
 * The use cases typically will not need to be re-bound.
 */
@InternalCameraApi
data class TransientSessionSettings(
    val isAudioEnabled: Boolean,
    val deviceRotation: DeviceRotation,
    val flashMode: FlashMode,
    val primaryLensFacing: LensFacing,
    val zoomRatios: Map<LensFacing, Float>,
    val testPattern: TestPattern,
    // FilmMaster: manual controls.
    val manualControls: ManualControls = ManualControls()
)

data class InitialRecordingSettings(
    val isAudioEnabled: Boolean,
    val lensFacing: LensFacing,
    val zoomRatios: Map<LensFacing, Float>
)
