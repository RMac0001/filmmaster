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
package com.google.jetpackcamera.data.camera

import com.google.jetpackcamera.core.camera.ai.AiZoom
import com.google.jetpackcamera.core.camera.FilmMasterPhoto
import com.google.jetpackcamera.core.camera.FilmMasterVideo
import android.util.Log
import androidx.camera.core.SurfaceRequest
import com.google.jetpackcamera.core.camera.CameraState
import com.google.jetpackcamera.core.camera.CameraSystem
import com.google.jetpackcamera.core.camera.CameraXCameraSystem
import com.google.jetpackcamera.core.camera.VideoRecordingState
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.settings.ConstraintsRepository
import com.google.jetpackcamera.settings.SettingsRepository
import com.google.jetpackcamera.settings.model.CameraAppSettings
import com.google.jetpackcamera.settings.model.CameraSystemConstraints
import com.google.jetpackcamera.settings.model.applyExternalCaptureMode
import com.google.jetpackcamera.settings.model.getSupportedMimeTypes
import com.google.jetpackcamera.settings.keep.ModeValues
import com.google.jetpackcamera.settings.keep.SettingsToKeepStore
import com.google.jetpackcamera.settings.keep.modeKey
import com.google.jetpackcamera.settings.keep.modeValues
import com.google.jetpackcamera.settings.keep.withModeValues
import javax.inject.Provider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private const val TAG = "CameraXCameraSystemRepo"

// FilmMaster: how long camera-screen changes settle before Settings to keep writes them.
private const val KEEP_SAVE_DELAY_MILLIS = 300L

/**
 * Implementation of [CameraSystemRepository] and [ConstraintsRepository] that manages
 * [CameraXCameraSystem] initialization and exposes camera streams.
 */
class CameraXCameraSystemRepository(
    private val cameraXCameraSystemProvider: Provider<out CameraSystem>,
    private val settingsRepository: SettingsRepository,
    private val launchConfigProvider: CameraLaunchConfigProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    // FilmMaster: remembers modes and camera-screen settings; null turns that off.
    private val settingsToKeep: SettingsToKeepStore? = null
) : CameraSystemRepository, ConstraintsRepository {

    constructor(
        cameraXCameraSystemProvider: Provider<out CameraSystem>,
        settingsRepository: SettingsRepository,
        launchConfig: CameraLaunchConfig = CameraLaunchConfig(),
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    ) : this(
        cameraXCameraSystemProvider = cameraXCameraSystemProvider,
        settingsRepository = settingsRepository,
        launchConfigProvider = CameraLaunchConfigProvider().apply { setConfig(launchConfig) },
        scope = scope
    )

    private val cameraSystem: CameraSystem by lazy {
        cameraXCameraSystemProvider.get()
    }

    private val _cameraPropertiesJSON = MutableStateFlow<String?>(null)
    override val cameraPropertiesJSON: StateFlow<String?> = _cameraPropertiesJSON.asStateFlow()

    private val initializationDeferred: Deferred<CameraAppSettings> =
        scope.async(start = CoroutineStart.LAZY) {
            val launchConfig = launchConfigProvider.config.value
            val defaultSettings = settingsRepository.getCurrentDefaultCameraAppSettings()
            // FilmMaster: Settings to keep applies only to a normal launch, not to another app's
            // capture request.
            val keepStore = settingsToKeep.takeIf {
                launchConfig.externalCaptureMode == ExternalCaptureMode.Standard
            }
            val initialSettings = (
                keepStore?.let { defaultSettings.applyKept(it, launchConfig.openMode) }
                    ?: defaultSettings.openedIn(launchConfig.openMode)
                )
                .applyExternalCaptureMode(launchConfig.externalCaptureMode)
                .copy(debugSettings = launchConfig.debugSettings)
            // FilmMaster: video codec and bitrate from Camera Extras, kept current.
            settingsToKeep?.let { store ->
                store.extras.first().let {
                    FilmMasterVideo.hevc = it.hevc
                    FilmMasterVideo.highBitrate = it.highBitrate
                    FilmMasterVideo.timestamp = it.timestamp
                    FilmMasterPhoto.timestamp = it.timestamp
                    FilmMasterPhoto.heif = it.heif
                    FilmMasterVideo.voiceCleanup = it.voiceCleanup
                    FilmMasterVideo.windFilter = it.windFilter
                    AiZoom.enabled = it.aiZoom
                }
                scope.launch {
                    store.extras.collect {
                        FilmMasterVideo.hevc = it.hevc
                        FilmMasterVideo.highBitrate = it.highBitrate
                        FilmMasterVideo.timestamp = it.timestamp
                        FilmMasterPhoto.timestamp = it.timestamp
                        FilmMasterPhoto.heif = it.heif
                        FilmMasterVideo.voiceCleanup = it.voiceCleanup
                        FilmMasterVideo.windFilter = it.windFilter
                        AiZoom.enabled = it.aiZoom
                    }
                }
            }
            cameraSystem.initialize(
                initialSettings,
                launchConfig.externalCaptureMode
            ) { properties ->
                _cameraPropertiesJSON.value = properties
            }
            keepStore?.let { store -> scope.launch { rememberSettings(store) } }
            scope.launch { launchConfigProvider.openModeRequests.collect(::switchTo) }
            defaultSettings
        }.also { deferred ->
            // Log failures that nothing observes through await()
            deferred.invokeOnCompletion { cause ->
                if (cause != null && cause !is CancellationException) {
                    Log.e(TAG, "Failed to initialize camera system", cause)
                }
            }
        }

    override val surfaceRequest: StateFlow<SurfaceRequest?> by lazy {
        cameraSystem.getSurfaceRequest()
    }

    override val systemConstraints: StateFlow<CameraSystemConstraints?> by lazy {
        initializationDeferred.start()
        cameraSystem.getSystemConstraints()
    }

    override val currentSettings: StateFlow<CameraAppSettings?> by lazy {
        cameraSystem.getCurrentSettings()
    }

    override val activeCaptureSubModeId: Flow<CaptureSubModeId> by lazy {
        currentSettings
            .map { it.activeCaptureSubModeIdOrDefault() }
            .distinctUntilChanged()
    }

    override val currentCameraState: StateFlow<CameraState> by lazy {
        cameraSystem.getCurrentCameraState()
    }

    override suspend fun getCameraSystem(): CameraSystem {
        initializationDeferred.await()
        return cameraSystem
    }

    override suspend fun getInitialDefaultCameraAppSettings(): CameraAppSettings =
        initializationDeferred.await()

    override suspend fun getSupportedMimeTypes(): List<String> {
        initializationDeferred.await()
        val constraints = systemConstraints.filterNotNull().first()
        return constraints.getSupportedMimeTypes().values.flatten().distinct()
    }
    // FilmMaster: Settings to keep.

    /**
     * Applies the kept mode, lens, zoom and that mode's own values to the launch settings. A camera
     * shortcut's [openMode] wins over the kept mode.
     */
    private suspend fun CameraAppSettings.applyKept(
        store: SettingsToKeepStore,
        openMode: CaptureMode?
    ): CameraAppSettings {
        val choices = store.choices.first()
        val kept = store.readState()
        var settings = openedIn(openMode)
        val keptMode = kept.captureMode
        val keptSubMode = kept.captureSubModeId
        if (openMode == null && choices.cameraMode && keptMode != null && keptSubMode != null) {
            settings = settings.copy(captureMode = keptMode, captureSubModeId = keptSubMode)
        }
        if (choices.lens) {
            kept.lensFacing?.let { settings = settings.copy(cameraLensFacing = it) }
        }
        if (choices.zoom) {
            settings = settings.copy(defaultZoomRatios = kept.zoomRatios)
        }
        if (choices.perModeSettings) {
            kept.modeValues[settings.modeKey()]?.let { settings = settings.withModeValues(it) }
        }
        return settings
    }

    /** Switches the open camera to a shortcut's mode, unless it is busy recording. */
    private suspend fun switchTo(mode: CaptureMode) {
        if (currentCameraState.value.videoRecordingState !is VideoRecordingState.Inactive) return
        cameraSystem.setCaptureMode(mode)
        cameraSystem.setCaptureSubMode(CaptureSubModeId.DEFAULT)
    }

    /**
     * Follows the camera's settings: saves the current mode, lens, zoom and the current mode's
     * values, and when the mode changes, brings back the new mode's own values.
     */
    @OptIn(FlowPreview::class)
    private suspend fun rememberSettings(store: SettingsToKeepStore) = coroutineScope {
        var state = store.readState()
        val toSave = MutableStateFlow(state)
        launch {
            toSave.drop(1).debounce(KEEP_SAVE_DELAY_MILLIS).collect { store.writeState(it) }
        }
        var lastModeKey: String? = null
        cameraSystem.getCurrentSettings().filterNotNull().collect { settings ->
            val modeKey = settings.modeKey()
            val modeChanged = lastModeKey != null && modeKey != lastModeKey
            lastModeKey = modeKey
            state = state.copy(
                captureMode = settings.captureMode,
                captureSubModeId = settings.captureSubModeId,
                lensFacing = settings.cameraLensFacing,
                zoomRatios = settings.defaultZoomRatios
            )
            if (modeChanged) {
                // These are still the previous mode's values, so they are not saved here.
                val saved = state.modeValues[modeKey]
                if (saved != null && store.choices.first().perModeSettings) {
                    restoreModeValues(settings, saved)
                }
            } else {
                state = state.copy(modeValues = state.modeValues + (modeKey to settings.modeValues()))
            }
            toSave.value = state
        }
    }

    private suspend fun restoreModeValues(current: CameraAppSettings, saved: ModeValues) {
        // Dynamic range first, since it limits which frame rates and stabilization apply.
        if (current.dynamicRange != saved.dynamicRange) {
            cameraSystem.setDynamicRange(saved.dynamicRange)
        }
        if (current.aspectRatio != saved.aspectRatio) cameraSystem.setAspectRatio(saved.aspectRatio)
        if (current.targetFrameRate != saved.targetFrameRate) {
            cameraSystem.setTargetFrameRate(saved.targetFrameRate)
        }
        if (current.stabilizationMode != saved.stabilizationMode) {
            cameraSystem.setStabilizationMode(saved.stabilizationMode)
        }
        if (current.flashMode != saved.flashMode) cameraSystem.setFlashMode(saved.flashMode)
    }
}

/** FilmMaster: these settings in plain Photo or Video mode; unchanged when [mode] is null. */
private fun CameraAppSettings.openedIn(mode: CaptureMode?): CameraAppSettings =
    if (mode == null) this else copy(captureMode = mode, captureSubModeId = CaptureSubModeId.DEFAULT)

private fun CameraAppSettings?.activeCaptureSubModeIdOrDefault(): CaptureSubModeId =
    this?.activeCaptureSubModeId ?: CaptureSubModeId.DEFAULT
