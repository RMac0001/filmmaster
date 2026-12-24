/*
 * Copyright (C) 2023 The Android Open Source Project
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
package com.google.jetpackcamera.feature.preview

import kotlinx.coroutines.flow.mapLatest
import com.google.jetpackcamera.core.camera.looks.SelfieFraming
import com.google.jetpackcamera.settings.keep.TeleprompterSettings
import com.google.jetpackcamera.core.camera.looks.PhotoFilter
import com.google.jetpackcamera.core.camera.looks.FilterParams
import com.google.jetpackcamera.core.camera.group.ExposureBlend
import com.google.jetpackcamera.core.camera.group.MultiExposure
import com.google.jetpackcamera.core.camera.group.Group
import com.google.jetpackcamera.core.camera.group.GroupShot
import kotlinx.coroutines.flow.onEach
import com.google.jetpackcamera.core.camera.motion.MotionStyle
import com.google.jetpackcamera.core.camera.motion.Motion
import com.google.jetpackcamera.core.camera.portrait.PORTRAIT_SUB_MODE_ID
import com.google.jetpackcamera.core.camera.widescreen.WIDESCREEN_SUB_MODE_ID
import com.google.jetpackcamera.feature.preview.tools.TimeLapseChoices
import com.google.jetpackcamera.model.TimeLapseStyle
import com.google.jetpackcamera.core.camera.timelapse.TIME_LAPSE_SUB_MODE_ID
import com.google.jetpackcamera.core.camera.slowmo.SLOW_MOTION_SUB_MODE_ID
import com.google.jetpackcamera.model.ManualWhiteBalance
import com.google.jetpackcamera.model.ManualFocus
import com.google.jetpackcamera.model.LensFacing
import com.google.jetpackcamera.feature.preview.smart.SmartTokens
import com.google.jetpackcamera.feature.preview.smart.lightValue
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.google.jetpackcamera.model.ProPreset
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.CaptureSubModeId
import kotlin.math.abs
import com.google.jetpackcamera.model.ZoomStrategy
import com.google.jetpackcamera.model.CameraZoomRatio
import com.google.jetpackcamera.model.ProCaptureOptions
import kotlinx.coroutines.flow.drop
import com.google.jetpackcamera.feature.preview.pro.ProUiState
import com.google.jetpackcamera.settings.keep.CameraExtras
import com.google.jetpackcamera.settings.ConstraintsRepository
import com.google.jetpackcamera.ui.components.capture.exposureSliderRange
import com.google.jetpackcamera.model.ManualExposure
import com.google.jetpackcamera.model.ManualControlRanges
import com.google.jetpackcamera.model.ManualControls
import com.google.jetpackcamera.ui.components.capture.ShutterFeedbackPrefs
import android.net.Uri
import android.util.Log
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.settings.keep.SettingsToKeepStore
import com.google.jetpackcamera.core.camera.CameraSystem.Companion.applyDiffs
import com.google.jetpackcamera.core.camera.CaptureSubModeState
import com.google.jetpackcamera.core.camera.VideoRecordingState
import com.google.jetpackcamera.core.camera.scan.SCAN_SUB_MODE_ID
import com.google.jetpackcamera.core.location.LocationProvider
import com.google.jetpackcamera.data.camera.CameraSystemRepository
import com.google.jetpackcamera.data.media.MediaRepository
import com.google.jetpackcamera.feature.preview.navigation.getCaptureUris
import com.google.jetpackcamera.feature.preview.navigation.getDebugSettings
import com.google.jetpackcamera.feature.preview.navigation.getExternalCaptureMode
import com.google.jetpackcamera.feature.preview.navigation.getRequestedSaveMode
import com.google.jetpackcamera.model.CaptureEvent
import com.google.jetpackcamera.model.DebugSettings
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.model.ImageCaptureEvent
import com.google.jetpackcamera.model.IntProgress
import com.google.jetpackcamera.model.LowLightBoostState
import com.google.jetpackcamera.model.MediaDescriptor
import com.google.jetpackcamera.model.SaveLocation
import com.google.jetpackcamera.model.SaveMode
import com.google.jetpackcamera.model.VideoCaptureEvent
import com.google.jetpackcamera.settings.SettingsRepository
import com.google.jetpackcamera.settings.model.CameraAppSettings
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy
import com.google.jetpackcamera.ui.components.capture.R
import com.google.jetpackcamera.ui.controller.CameraController
import com.google.jetpackcamera.ui.controller.CaptureController
import com.google.jetpackcamera.ui.controller.ScreenFlashController
import com.google.jetpackcamera.ui.controller.SnackBarController
import com.google.jetpackcamera.ui.controller.ZoomController
import com.google.jetpackcamera.ui.controller.impl.CameraControllerImpl
import com.google.jetpackcamera.ui.controller.impl.CaptureControllerImpl
import com.google.jetpackcamera.ui.controller.impl.QuickSettingsControllerImpl
import com.google.jetpackcamera.ui.controller.impl.ScreenFlashControllerImpl
import com.google.jetpackcamera.ui.controller.impl.SnackBarControllerImpl
import com.google.jetpackcamera.ui.controller.impl.ZoomControllerImpl
import com.google.jetpackcamera.ui.controller.quicksettings.QuickSettingsController
import com.google.jetpackcamera.ui.debug.DebugController
import com.google.jetpackcamera.ui.debug.DebugControllerImpl
import com.google.jetpackcamera.ui.debug.DebugUiState
import com.google.jetpackcamera.ui.debug.debugUiState
import com.google.jetpackcamera.ui.uistate.SnackBarUiState
import com.google.jetpackcamera.ui.uistate.SnackbarData
import com.google.jetpackcamera.ui.uistate.capture.TrackedCaptureUiState
import com.google.jetpackcamera.ui.uistate.capture.compound.CaptureUiState
import com.google.jetpackcamera.ui.uistateadapter.capture.R as StateAdapterR
import com.google.jetpackcamera.ui.uistateadapter.capture.compound.captureUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Optional
import javax.inject.Inject
import kotlin.jvm.optionals.getOrNull
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.google.jetpackcamera.feature.preview.recording.RecordingSessionBus

private const val TAG = "PreviewViewModel"

/**
 * [ViewModel] for [PreviewScreen].
 */
@HiltViewModel
class PreviewViewModel @Inject constructor(
    private val cameraSystemRepository: CameraSystemRepository,
    private val savedStateHandle: SavedStateHandle,
    private val defaultSaveMode: SaveMode,
    private val cameraFeaturePolicy: CameraFeaturePolicy = CameraFeaturePolicy(),
    private val settingsRepository: SettingsRepository,
    private val mediaRepository: MediaRepository,
    private val locationProvider: Optional<LocationProvider>,
    // FilmMaster: remembers whether the rule-of-thirds grid is on.
    private val settingsToKeep: SettingsToKeepStore? = null,
    // FilmMaster: lens limits for the exposure slider.
    private val constraintsRepository: ConstraintsRepository? = null
) : ViewModel() {
    // FilmMaster: exposure slider and AE/AF lock (tap, drag the sun, long press to lock).
    private val manualControls: StateFlow<ManualControls> = cameraSystemRepository.currentSettings
        .map { it?.manualControls ?: ManualControls() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ManualControls())

    private val manualRanges: StateFlow<ManualControlRanges?> =
        (constraintsRepository?.systemConstraints ?: kotlinx.coroutines.flow.flowOf(null))
            .combine(cameraSystemRepository.currentSettings) { constraints, settings ->
                settings?.let { constraints?.perLensConstraints?.get(it.cameraLensFacing) }
                    ?.manualControlRanges
            }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Steps, slider range and lock; null while exposure is manual (set in the Lab). */
    val exposureAdjust: StateFlow<Triple<Int, IntRange, Boolean>?> =
        manualControls.combine(manualRanges) { controls, ranges ->
            val auto = controls.exposure as? ManualExposure.Auto ?: return@combine null
            val range = ranges?.let {
                exposureSliderRange(it.compensationRange, it.compensationStep)
            } ?: 0..0
            Triple(auto.compensationSteps, range, auto.locked)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun setExposure(exposure: ManualExposure.Auto) {
        val current = manualControls.value
        if (current.exposure !is ManualExposure.Auto || current.exposure == exposure) return
        viewModelScope.launch {
            cameraSystemRepository.getCameraSystem()
                .setManualControls(current.copy(exposure = exposure))
        }
    }

    fun setExposureSteps(steps: Int) {
        val locked = (manualControls.value.exposure as? ManualExposure.Auto)?.locked ?: false
        setExposure(ManualExposure.Auto(steps, locked))
    }

    fun resetExposure() = setExposure(ManualExposure.Auto())

    // FilmMaster: Pro controls (Phase 2) live in plain Photo and Video. Manual settings go back
    // to Auto when the mode changes, so a dark manual setting never carries over by accident.
    /** The active mode, when it is plain Photo or Video; null in Night, Dual and other modes. */
    private val proBaseMode: StateFlow<CaptureMode?> = cameraSystemRepository.currentSettings
        .map { settings ->
            settings?.takeIf { it.captureSubModeId == CaptureSubModeId.DEFAULT }?.captureMode
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Pro controls are offered (Photo or Video). */
    val proMode: StateFlow<Boolean> = proBaseMode
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** FilmMaster: Slow Motion's capture rate while Slow Motion is the mode, else null. */
    val slowMotionFps: StateFlow<Int?> = cameraSystemRepository.currentSettings
        .map { settings ->
            settings?.takeIf { it.captureSubModeId == SLOW_MOTION_SUB_MODE_ID }?.slowMotionFps
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setSlowMotionFps(fps: Int) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setSlowMotionFps(fps) }
    }

    /** FilmMaster: Time Lapse's style, speed and shutter while Time Lapse is the mode. */
    val timeLapseChoices: StateFlow<TimeLapseChoices?> = cameraSystemRepository.currentSettings
        .map { settings ->
            settings?.takeIf { it.captureSubModeId == TIME_LAPSE_SUB_MODE_ID }?.let {
                TimeLapseChoices(it.timeLapseStyle, it.timeLapseSpeed, it.nightShutterMillis)
            }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setTimeLapseSpeed(speed: Int) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setTimeLapseSpeed(speed) }
    }

    fun setTimeLapseStyle(style: TimeLapseStyle) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setTimeLapseStyle(style) }
    }

    fun setNightShutter(millis: Int) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setNightShutter(millis) }
    }

    /** Video mode: the Flat profile instead of RAW. */
    val proVideoMode: StateFlow<Boolean> = proBaseMode
        .map { it == CaptureMode.VIDEO_ONLY }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** FilmMaster: Motion mode's style, or null outside Motion mode. */
    val motionStyle: StateFlow<MotionStyle?> =
        combine(Motion.status, Motion.style) { status, style -> style.takeIf { status != null } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setMotionStyle(style: MotionStyle) = Motion.selectStyle(style)

    /** FilmMaster: Portrait mode is the active mode. */
    val portraitMode: StateFlow<Boolean> = cameraSystemRepository.currentSettings
        .map { it?.captureSubModeId == PORTRAIT_SUB_MODE_ID }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** FilmMaster: the zoom now, for Underwater Lock's zoom steps. */
    val currentZoom: Float
        get() = cameraSystemRepository.currentCameraState.value.zoomRatios.let { zooms ->
            zooms[cameraSystemRepository.currentSettings.value?.cameraLensFacing]
        } ?: 1f

    /** FilmMaster: Widescreen mode (65:24 photos). */
    val widescreenMode: StateFlow<Boolean> = cameraSystemRepository.currentSettings
        .map { it?.captureSubModeId == WIDESCREEN_SUB_MODE_ID }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** FilmMaster: Night mode, for the repeat timer. */
    val nightMode: StateFlow<Boolean> = cameraSystemRepository.currentSettings
        .map { it?.captureSubModeId?.value == NIGHT_SUB_MODE }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** FilmMaster: Cinematic Pan on or off in plain Video mode, else null. */
    val cinematicPan: StateFlow<Boolean?> = cameraSystemRepository.currentSettings
        .map { settings ->
            settings?.takeIf {
                it.captureSubModeId == CaptureSubModeId.DEFAULT &&
                    it.captureMode == CaptureMode.VIDEO_ONLY
            }?.cinematicPan
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** FilmMaster: FanCam on or off in plain Video mode, else null. */
    val fanCam: StateFlow<Boolean?> = cameraSystemRepository.currentSettings
        .map { settings ->
            settings?.takeIf {
                it.captureSubModeId == CaptureSubModeId.DEFAULT &&
                    it.captureMode == CaptureMode.VIDEO_ONLY
            }?.fanCam
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** FilmMaster: Cinematic Blur on or off in plain Video mode, else null. */
    val cinematicBlur: StateFlow<Boolean?> = cameraSystemRepository.currentSettings
        .map { settings ->
            settings?.takeIf {
                it.captureSubModeId == CaptureSubModeId.DEFAULT &&
                    it.captureMode == CaptureMode.VIDEO_ONLY
            }?.cinematicBlur
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** FilmMaster: plain Photo mode, where Camera Tools offers Best Take and Add Me. */
    val photoMode: StateFlow<Boolean> = cameraSystemRepository.currentSettings
        .map {
            it?.captureMode == CaptureMode.STANDARD &&
                it.captureSubModeId == CaptureSubModeId.DEFAULT
        }
        .distinctUntilChanged()
        .onEach { inPhoto ->
            if (!inPhoto) {
                Group.set(GroupShot.OFF)
                MultiExposure.setBlend(ExposureBlend.OFF)
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** FilmMaster: Scan mode. */
    val scanMode: StateFlow<Boolean> = cameraSystemRepository.currentSettings
        .map { it?.captureSubModeId == SCAN_SUB_MODE_ID }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** FilmMaster: Single Take on or off in plain Video mode, else null. */
    val singleTake: StateFlow<Boolean?> = cameraSystemRepository.currentSettings
        .map { settings ->
            settings?.takeIf {
                it.captureSubModeId == CaptureSubModeId.DEFAULT &&
                    it.captureMode == CaptureMode.VIDEO_ONLY
            }?.singleTake
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setSingleTake(on: Boolean) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setSingleTake(on) }
    }

    fun setCinematicBlur(on: Boolean) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setCinematicBlur(on) }
    }

    fun setFanCam(on: Boolean) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setFanCam(on) }
    }

    fun setCinematicPan(on: Boolean) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setCinematicPan(on) }
    }

    /** The flat profile needs standard (not HDR) video. */
    val hdrVideo: StateFlow<Boolean> = cameraSystemRepository.currentSettings
        .map { it?.dynamicRange != null && it.dynamicRange != DynamicRange.SDR }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    internal val proUiState: StateFlow<ProUiState> = combine(
        manualControls,
        manualRanges,
        cameraSystemRepository.currentCameraState.map { it.captureReadout },
        cameraSystemRepository.currentSettings.map { it?.proCapture ?: ProCaptureOptions() }
    ) { controls, ranges, readout, capture -> ProUiState(controls, ranges, readout, capture) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ProUiState(ManualControls(), null, null))

    fun setProCapture(options: ProCaptureOptions) {
        viewModelScope.launch {
            val cameraSystem = cameraSystemRepository.getCameraSystem()
            val lensChanged = options.physicalCameraId != proUiState.value.capture.physicalCameraId
            cameraSystem.setProCapture(options)
            // A locked lens shows its own view only at its own zoom: at 1x the camera crops the
            // ultra wide back to the main lens's view.
            if (lensChanged) {
                val lenses = proUiState.value.ranges?.physicalLenses.orEmpty()
                val lens = lenses.firstOrNull { it.cameraId == options.physicalCameraId }
                val main = lenses.minByOrNull { abs(it.equivalentFocalLengthMm - MAIN_LENS_MM) }
                val ratio = if (lens != null && main != null &&
                    lens.equivalentFocalLengthMm < main.equivalentFocalLengthMm
                ) {
                    lens.equivalentFocalLengthMm.toFloat() / main.equivalentFocalLengthMm
                } else {
                    1f
                }
                cameraSystem.changeZoomRatio(CameraZoomRatio(ZoomStrategy.Absolute(ratio)))
            }
        }
    }

    fun setManualControls(controls: ManualControls) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setManualControls(controls) }
    }

    init {
        // FilmMaster: Selfie Framing is remembered between launches.
        viewModelScope.launch {
            // From the store itself: cameraExtras is made after this runs.
            settingsToKeep?.extras?.map { it.selfieFraming }?.distinctUntilChanged()
                ?.collect { SelfieFraming.set(it) }
        }
        viewModelScope.launch {
            proBaseMode.drop(1).collect {
                // FilmMaster: Underwater and Macro end with the mode, like the Pro settings.
                _underwater.value = false
                _macroActive.value = false
                if (!manualControls.value.isAllAuto) setManualControls(ManualControls())
                if (proUiState.value.capture != ProCaptureOptions()) {
                    cameraSystemRepository.getCameraSystem().setProCapture(ProCaptureOptions())
                }
            }
        }
        viewModelScope.launch { runMacroSwitch() }
        viewModelScope.launch { runNightSuggestion() }
    }

    // ---- FilmMaster: Phase 5 step 1 ----------------------------------------------------------

    private val _underwater = MutableStateFlow(false)

    /** Underwater color correction is on (Camera Tools, Photo and Video). */
    val underwater: StateFlow<Boolean> = _underwater.asStateFlow()

    fun setUnderwater(on: Boolean) {
        if (_underwater.value == on) return
        _underwater.value = on
        if (!on && manualControls.value.whiteBalance is ManualWhiteBalance.Gains) {
            setManualControls(manualControls.value.copy(whiteBalance = ManualWhiteBalance.Auto()))
        }
    }

    /** Underwater's latest gains; ignored once Underwater is off. */
    fun setUnderwaterGains(gains: ManualWhiteBalance.Gains) {
        if (!_underwater.value) return
        setManualControls(manualControls.value.copy(whiteBalance = gains))
    }

    private val _nightSuggested = MutableStateFlow(false)

    /** The scene is dark enough in plain Photo mode that Night mode would do better. */
    val nightSuggested: StateFlow<Boolean> = _nightSuggested.asStateFlow()

    fun switchToNight() {
        _nightSuggested.value = false
        quickSettingsController.setCaptureModeAndSubMode(
            CaptureMode.IMAGE_ONLY,
            CaptureSubModeId(NIGHT_SUB_MODE)
        )
    }

    /**
     * The Night chip and Macro switch check the scene four times a second. The wait runs on a
     * background dispatcher so it counts real time even in tests, where a never-ending loop on
     * the test dispatcher would keep advanceUntilIdle() from ever returning.
     */
    private suspend fun smartTick() = withContext(Dispatchers.Default) { delay(SMART_TICK_MS) }

    private suspend fun runNightSuggestion() {
        var darkSince = 0L
        var litSince = 0L
        while (true) {
            smartTick()
            val recording = cameraSystemRepository.currentCameraState.value.videoRecordingState
            val photo = proBaseMode.value == CaptureMode.STANDARD &&
                recording is VideoRecordingState.Inactive
            val light = cameraSystemRepository.currentCameraState.value.captureReadout
                ?.lightValue()
            val now = SystemClock.elapsedRealtime()
            if (!photo || light == null) {
                _nightSuggested.value = false
                darkSince = 0L
                litSince = 0L
                continue
            }
            if (light >= SmartTokens.DARK_LIGHT_VALUE) {
                litSince = 0L
                if (darkSince == 0L) darkSince = now
                if (now - darkSince >= SmartTokens.NIGHT_STEADY_MS) _nightSuggested.value = true
            } else if (light < SmartTokens.LIT_LIGHT_VALUE) {
                darkSince = 0L
                if (litSince == 0L) litSince = now
                if (now - litSince >= SmartTokens.NIGHT_STEADY_MS) _nightSuggested.value = false
            }
        }
    }

    private val _macroActive = MutableStateFlow(false)

    /** The ultrawide lens is doing close-up focus in place of the main lens. */
    val macroActive: StateFlow<Boolean> = _macroActive.asStateFlow()

    /** The Macro chip was tapped: Macro stays off until the subject moves away. */
    private var macroHeldOff = false

    fun turnOffMacro() {
        macroHeldOff = true
        endMacro()
    }

    private fun endMacro() {
        if (!_macroActive.value) return
        _macroActive.value = false
        val options = proUiState.value.capture.copy(physicalCameraId = null)
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().setProCapture(options) }
    }

    /**
     * Macro: when the main lens has been at its closest focus for a second (the subject is
     * nearer than it can focus), lock the ultrawide lens, which focuses down to 2 cm. Zoom stays
     * as it was, so the camera crops the ultrawide to the same view. Back to the main lens when
     * the ultrawide focuses past 25 cm.
     */
    private suspend fun runMacroSwitch() {
        var since = 0L
        while (true) {
            smartTick()
            val state = cameraSystemRepository.currentCameraState.value
            val settings = cameraSystemRepository.currentSettings.value
            val pro = proUiState.value
            val focus = state.captureReadout?.focusDistanceDiopters
            val now = SystemClock.elapsedRealtime()
            val lenses = pro.ranges?.physicalLenses.orEmpty()
            val main = lenses.minByOrNull { abs(it.equivalentFocalLengthMm - MAIN_LENS_MM) }
            val wide = lenses.firstOrNull()?.takeIf {
                main != null && it.equivalentFocalLengthMm < main.equivalentFocalLengthMm
            }
            val zoom = settings?.let { state.zoomRatios[it.cameraLensFacing] } ?: 1f
            val usable = proBaseMode.value != null && wide != null && focus != null &&
                settings?.cameraLensFacing == LensFacing.BACK &&
                state.videoRecordingState is VideoRecordingState.Inactive &&
                pro.controls.focus == ManualFocus.Auto &&
                zoom in MACRO_MIN_ZOOM..SmartTokens.MACRO_MAX_ZOOM
            if (!usable) {
                since = 0L
                if (_macroActive.value && proBaseMode.value == null) _macroActive.value = false
                // The front camera and longer zooms don't use the ultrawide lens.
                if (state.videoRecordingState is VideoRecordingState.Inactive &&
                    (settings?.cameraLensFacing == LensFacing.FRONT || zoom > SmartTokens.MACRO_MAX_ZOOM)
                ) {
                    endMacro()
                }
                continue
            }
            val minFocus = pro.ranges?.minFocusDistanceDiopters ?: 0f
            if (_macroActive.value) {
                if (focus!! < SmartTokens.MACRO_EXIT_DIOPTERS) {
                    if (since == 0L) since = now
                    if (now - since >= SmartTokens.MACRO_EXIT_MS) {
                        since = 0L
                        endMacro()
                    }
                } else {
                    since = 0L
                }
                continue
            }
            // Only when the phone is choosing the lens itself.
            if (pro.capture.physicalCameraId != null || minFocus <= 0f) {
                since = 0L
                continue
            }
            if (macroHeldOff) {
                if (focus!! < minFocus * SmartTokens.MACRO_RESET_SHARE) macroHeldOff = false
                continue
            }
            if (focus!! >= minFocus * SmartTokens.MACRO_ENTER_SHARE) {
                if (since == 0L) since = now
                if (now - since >= SmartTokens.MACRO_ENTER_MS) {
                    since = 0L
                    _macroActive.value = true
                    val options = pro.capture.copy(physicalCameraId = wide!!.cameraId)
                    cameraSystemRepository.getCameraSystem().setProCapture(options)
                }
            } else {
                since = 0L
            }
        }
    }

    fun lockFocusAndExposure(x: Float, y: Float) {
        val steps = (manualControls.value.exposure as? ManualExposure.Auto)?.compensationSteps ?: 0
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().lockFocus(x, y) }
        setExposure(ManualExposure.Auto(steps, locked = true))
    }

    // FilmMaster: tracking autofocus moves the focus area with the subject.
    fun trackFocus(x: Float, y: Float) {
        viewModelScope.launch { cameraSystemRepository.getCameraSystem().trackFocus(x, y) }
    }

    // FilmMaster: rule-of-thirds grid, switched from the top bar.
    val showThirdsGrid: StateFlow<Boolean> =
        (settingsToKeep?.showGrid ?: kotlinx.coroutines.flow.flowOf(false))
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // FilmMaster: shutter sound and haptics from Settings > Camera Extras.
    val cameraExtras: StateFlow<CameraExtras> =
        (settingsToKeep?.extras ?: kotlinx.coroutines.flow.flowOf(CameraExtras()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, CameraExtras())

    /** FilmMaster: Selfie Framing works in Photo and Video on the front camera. */
    val canFrameSelfies: StateFlow<Boolean> = cameraSystemRepository.currentSettings
        .map {
            it != null && it.cameraLensFacing == LensFacing.FRONT &&
                it.captureSubModeId == CaptureSubModeId.DEFAULT &&
                it.captureMode != CaptureMode.IMAGE_ONLY
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setSelfieFraming(on: Boolean) {
        val store = settingsToKeep ?: return
        viewModelScope.launch { store.setExtras(cameraExtras.value.copy(selfieFraming = on)) }
    }

    // FilmMaster: Pro presets and the choice of dials (Phase 2 group 4).
    val proPresets: StateFlow<List<ProPreset>> =
        (settingsToKeep?.presets ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The dials shown in the Pro section, in order, as dial keys; null for the default. */
    val proDials: StateFlow<List<String>?> =
        (settingsToKeep?.proDials ?: kotlinx.coroutines.flow.flowOf(null))
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Saves the current Pro settings under [name], replacing a preset with the same name. */
    fun savePreset(name: String) {
        val store = settingsToKeep ?: return
        val clean = name.replace(Regex("[\\t\\n\\r]"), " ").trim()
        if (clean.isEmpty()) return
        val controls = manualControls.value.let { c ->
            c.copy(
                exposure = (c.exposure as? ManualExposure.Auto)?.copy(locked = false) ?: c.exposure,
                whiteBalance = (c.whiteBalance as? ManualWhiteBalance.Auto)
                    ?.copy(locked = false) ?: c.whiteBalance
            )
        }
        val list = proPresets.value.filterNot { it.name == clean } + ProPreset(clean, controls)
        viewModelScope.launch { store.setPresets(list) }
    }

    /** Loads [preset]. The Flat profile applies only to standard video. */
    fun loadPreset(preset: ProPreset) {
        val flatAllowed = proVideoMode.value && !hdrVideo.value
        setManualControls(
            preset.controls.copy(flatProfile = preset.controls.flatProfile && flatAllowed)
        )
    }

    fun deletePreset(preset: ProPreset) {
        val store = settingsToKeep ?: return
        viewModelScope.launch { store.setPresets(proPresets.value.filterNot { it == preset }) }
    }

    // ---- FilmMaster: Phase 6, Teleprompter and Instant View ----

    val teleprompter: StateFlow<TeleprompterSettings> =
        (settingsToKeep?.teleprompter ?: kotlinx.coroutines.flow.flowOf(TeleprompterSettings()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, TeleprompterSettings())

    fun setTeleprompter(settings: TeleprompterSettings) {
        viewModelScope.launch { settingsToKeep?.setTeleprompter(settings) }
    }

    /** The latest shots, newest first; empty while Instant View is off. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val recentShots: StateFlow<List<MediaDescriptor.Content>> =
        (settingsToKeep?.extras?.map { it.instantView } ?: kotlinx.coroutines.flow.flowOf(false))
            .distinctUntilChanged()
            .combine(mediaRepository.lastCapturedMedia) { on, _ -> on }
            .mapLatest { on ->
                if (on) mediaRepository.getCapturedMediaList().take(RECENT_SHOTS) else emptyList()
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Makes [shot] the one the viewer opens with; null for the newest. */
    fun chooseShot(shot: MediaDescriptor.Content?) =
        mediaRepository.setCurrentMedia(shot ?: mediaRepository.lastCapturedMedia.value)

    /** FilmMaster: My Filters, copied from photos. */
    val myFilters: StateFlow<List<PhotoFilter>> =
        (settingsToKeep?.myFilters ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .map { saved ->
                saved.mapNotNull { (name, numbers) ->
                    FilterParams.decode(numbers)?.let { PhotoFilter(name, it, custom = true) }
                }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Saves [filter], replacing one with the same name. */
    fun saveFilter(filter: PhotoFilter) =
        storeFilters(myFilters.value.filterNot { it.name == filter.name } + filter)

    fun deleteFilter(filter: PhotoFilter) =
        storeFilters(myFilters.value.filterNot { it.name == filter.name })

    private fun storeFilters(filters: List<PhotoFilter>) {
        val store = settingsToKeep ?: return
        viewModelScope.launch {
            store.setMyFilters(filters.map { it.name to it.params.encode() })
        }
    }

    fun setProDials(keys: List<String>) {
        val store = settingsToKeep ?: return
        viewModelScope.launch { store.setProDials(keys) }
    }

    fun toggleThirdsGrid() {
        val store = settingsToKeep ?: return
        val show = !showThirdsGrid.value
        viewModelScope.launch { store.setShowGrid(show) }
    }

    private val saveMode: SaveMode = savedStateHandle.getRequestedSaveMode() ?: defaultSaveMode
    private val trackedCaptureUiState: MutableStateFlow<TrackedCaptureUiState> =
        MutableStateFlow(TrackedCaptureUiState())
    private val _snackBarUiState: MutableStateFlow<SnackBarUiState.Enabled> =
        MutableStateFlow(SnackBarUiState.Enabled())
    val snackBarUiState: StateFlow<SnackBarUiState.Enabled> =
        _snackBarUiState.asStateFlow()

    val surfaceRequest: StateFlow<SurfaceRequest?> =
        cameraSystemRepository.surfaceRequest

    private val outgoingCaptureEvents = Channel<CaptureEvent>(capacity = Channel.UNLIMITED)
    val captureEvents: ReceiveChannel<CaptureEvent> = outgoingCaptureEvents
    private val incomingCaptureEvents = Channel<CaptureEvent>(capacity = Channel.UNLIMITED)

    private val externalCaptureMode: ExternalCaptureMode = savedStateHandle.getExternalCaptureMode()
    private val externalUris: List<Uri> = savedStateHandle.getCaptureUris()
    private lateinit var externalUriProgress: IntProgress

    private val debugSettings: DebugSettings = savedStateHandle.getDebugSettings()

    val screenFlashController: ScreenFlashController = ScreenFlashControllerImpl(
        cameraSystemProvider = cameraSystemRepository::getCameraSystem,
        trackedCaptureUiState = trackedCaptureUiState,
        coroutineContext = viewModelScope.coroutineContext
    )

    val captureUiState: StateFlow<CaptureUiState> = captureUiState(
        currentSettings = cameraSystemRepository.currentSettings,
        cameraFeaturePolicy = cameraFeaturePolicy,
        systemConstraints = cameraSystemRepository.systemConstraints,
        currentCameraState = cameraSystemRepository.currentCameraState,
        trackedCaptureUiState = trackedCaptureUiState,
        externalCaptureMode = externalCaptureMode
    )
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = CaptureUiState.NotReady
        )
    val debugUiState: StateFlow<DebugUiState> = debugUiState(
        currentSettings = cameraSystemRepository.currentSettings,
        systemConstraints = cameraSystemRepository.systemConstraints,
        currentCameraState = cameraSystemRepository.currentCameraState,
        debugSettings = debugSettings,
        cameraPropertiesJSON = cameraSystemRepository.cameraPropertiesJSON,
        trackedCaptureUiState = trackedCaptureUiState
    )
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DebugUiState.Disabled
        )

    /**
     * Controller for managing the quick settings UI panel and state.
     */
    val quickSettingsController: QuickSettingsController = QuickSettingsControllerImpl(
        cameraSystemProvider = cameraSystemRepository::getCameraSystem,
        coroutineContext = viewModelScope.coroutineContext
    )

    /**
     * Controller for toggling and configuring debug features.
     */
    val debugController: DebugController = DebugControllerImpl(
        cameraSystemProvider = cameraSystemRepository::getCameraSystem,
        trackedCaptureUiState = trackedCaptureUiState,
        coroutineContext = viewModelScope.coroutineContext
    )

    /**
     * Controller for posting messages to the transient snackbar.
     */
    val snackBarController: SnackBarController = SnackBarControllerImpl(
        snackBarUiState = _snackBarUiState,
        coroutineContext = viewModelScope.coroutineContext
    )

    /**
     * Controller for managing zoom operations and animations.
     */
    val zoomController: ZoomController = ZoomControllerImpl(
        cameraSystemProvider = cameraSystemRepository::getCameraSystem,
        trackedCaptureUiState = trackedCaptureUiState,
        coroutineContext = viewModelScope.coroutineContext
    )

    val cameraController: CameraController = CameraControllerImpl(
        cameraSystemProvider = cameraSystemRepository::getCameraSystem,
        captureUiState = captureUiState,
        coroutineContext = viewModelScope.coroutineContext
    )

    // Written only by the settings collector in init; read at capture time and by the location
    // updates collector.
    private val isLocationEnabled = MutableStateFlow(false)

    val captureController: CaptureController = CaptureControllerImpl(
        trackedCaptureUiState = trackedCaptureUiState,
        cameraSystemProvider = cameraSystemRepository::getCameraSystem,
        saveMode = saveMode,
        externalCaptureMode = externalCaptureMode,
        externalCapturesCallback = {
            if (externalUris.isNotEmpty()) {
                if (!this::externalUriProgress.isInitialized) {
                    externalUriProgress = IntProgress(1, 1..externalUris.size)
                }
                val progress = externalUriProgress
                if (progress.currentValue < progress.range.endInclusive) externalUriProgress++
                Pair(
                    SaveLocation.Explicit(externalUris[progress.currentValue - 1]),
                    progress
                )
            } else {
                Pair(SaveLocation.Default, null)
            }
        },
        captureEvents = incomingCaptureEvents,
        locationProvider = locationProvider.getOrNull()?.let { provider ->
            object : LocationProvider {
                override fun getCurrentLocation() =
                    if (isLocationEnabled.value) provider.getCurrentLocation() else null

                override suspend fun runLocationUpdates() {
                    provider.runLocationUpdates()
                }
            }
        },
        onImageCached = { uri ->
            mediaRepository.setCurrentMedia(
                MediaDescriptor.Content.Image(uri, null, true)
            )
        },
        onVideoCached = { uri ->
            mediaRepository.setCurrentMedia(
                MediaDescriptor.Content.Video(uri, null, true)
            )
        },
        coroutineContext = viewModelScope.coroutineContext
    )

    private val isPreviewActive = MutableStateFlow(false)

    private val isRecordingFlow: StateFlow<Boolean> = cameraSystemRepository.currentCameraState
        .map {
            it.videoRecordingState is VideoRecordingState.Active ||
                it.videoRecordingState is VideoRecordingState.Starting
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Whether a video recording is in progress right now. */
    val isRecordingNow: Boolean
        get() = isRecordingFlow.value

    init {
        // FilmMaster background recording: share the recording state with the foreground service.
        viewModelScope.launch {
            try {
                isRecordingFlow.collect { RecordingSessionBus.setRecording(it) }
            } finally {
                RecordingSessionBus.setRecording(false)
            }
        }
        // Stop button in the recording notification.
        viewModelScope.launch {
            RecordingSessionBus.stopRequests.collect {
                if (isRecordingFlow.value) {
                    try {
                        cameraSystemRepository.getCameraSystem().stopVideoRecording()
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to stop background recording", e)
                    }
                }
            }
        }
        // If a recording ends while the app is in the background, release the camera. Only the
        // moment a recording stops counts, so a camera that starts before the viewfinder is
        // marked visible isn't stopped.
        viewModelScope.launch {
            var wasRecording = false
            isRecordingFlow.collect { recording ->
                val ended = wasRecording && !recording
                wasRecording = recording
                if (ended && !isPreviewActive.value && cameraController.isCameraRunning) {
                    Log.d(TAG, "Recording ended in background, stopping camera")
                    cameraController.stopCamera()
                }
            }
        }
    }

    /**
     * Starts location updates so a recent fix is available at capture time.
     *
     * Called when the preview screen becomes visible. Safe no-op if no [LocationProvider] is bound,
     * if location tagging is disabled in settings, or if video recording is active. Calling this
     * while updates are already running has no effect; the current session continues.
     */
    fun startLocationUpdates() {
        isPreviewActive.value = true
    }

    /**
     * Stops active location updates and releases location hardware.
     *
     * Called when preview is paused or disposed to conserve battery. Safe no-op if no [LocationProvider] is bound.
     */
    fun stopLocationUpdates() {
        isPreviewActive.value = false
    }

    /**
     * Runs [provider] location updates while the preview is active, location tagging is enabled,
     * and no video recording is active. A change to any of these cancels or restarts the session.
     */
    private suspend fun runLocationUpdatesWhileActive(provider: LocationProvider) {
        val isRecording = cameraSystemRepository.currentCameraState.map {
            it.videoRecordingState is VideoRecordingState.Active ||
                it.videoRecordingState is VideoRecordingState.Starting
        }
        combine(isPreviewActive, isLocationEnabled, isRecording) { active, enabled, recording ->
            active && enabled && !recording
        }
            .distinctUntilChanged()
            .collectLatest { shouldRun ->
                if (!shouldRun) return@collectLatest
                try {
                    provider.runLocationUpdates()
                } catch (e: Exception) {
                    // Location is optional metadata, so a provider failure is logged and must not
                    // crash the camera. Rethrows if this session was cancelled. The session
                    // restarts on the next change that re-enables it.
                    currentCoroutineContext().ensureActive()
                    Log.e(TAG, "Location updates failed", e)
                }
            }
    }

    init {
        viewModelScope.launch {
            launch {
                var oldCameraAppSettings: CameraAppSettings =
                    cameraSystemRepository.getInitialDefaultCameraAppSettings()
                isLocationEnabled.value = oldCameraAppSettings.locationEnabled
                settingsRepository.defaultCameraAppSettings
                    .collect { new ->
                        isLocationEnabled.value = new.locationEnabled
                        oldCameraAppSettings.applyDiffs(
                            new,
                            cameraSystemRepository.getCameraSystem()
                        )
                        oldCameraAppSettings = new
                    }
            }

            launch {
                mediaRepository.lastCapturedMedia
                    .collect { media ->
                        trackedCaptureUiState.update { old ->
                            old.copy(recentCapturedMedia = media)
                        }
                    }
            }

            launch {
                cameraSystemRepository.currentCameraState
                    .map { it.lowLightBoostState }
                    .distinctUntilChanged()
                    .collect { state ->
                        if (state is LowLightBoostState.Error) {
                            val cookieInt = snackBarController.incrementAndGetSnackBarCount()
                            Log.d(TAG, "LowLightBoostState changed to Error #$cookieInt")
                            snackBarController.addSnackBarData(
                                SnackbarData(
                                    cookie = "LowLightBoost-$cookieInt",
                                    stringResource = R.string.low_light_boost_error_toast_message,
                                    withDismissAction = true,
                                    isError = true
                                )
                            )
                        }
                    }
            }

            launch {
                cameraSystemRepository.currentCameraState
                    .map { it.captureSubModeState }
                    .distinctUntilChanged()
                    .collect { state ->
                        if (state is CaptureSubModeState.Error) {
                            val cookieInt = snackBarController.incrementAndGetSnackBarCount()
                            Log.d(TAG, "CaptureSubModeState changed to Error #$cookieInt")
                            snackBarController.addSnackBarData(
                                SnackbarData(
                                    cookie = "CaptureSubMode-$cookieInt",
                                    stringResource = R.string.capture_sub_mode_error_toast_message,
                                    withDismissAction = true,
                                    isError = true
                                )
                            )
                        }
                    }
            }

            launch {
                for (event in captureController.captureEvents) {
                    showSnackbarForCaptureEvent(event)
                    outgoingCaptureEvents.send(event)
                }
            }

            locationProvider.getOrNull()?.let { provider ->
                launch { runLocationUpdatesWhileActive(provider) }
            }
        }
    }

    private fun showSnackbarForCaptureEvent(event: CaptureEvent) {
        val snackbarInfo = when (event) {
            is ImageCaptureEvent.ImageCaptureExternalUnsupported ->
                StateAdapterR.string.toast_image_capture_external_unsupported to true

            is VideoCaptureEvent.VideoCaptureExternalUnsupported ->
                StateAdapterR.string.toast_video_capture_external_unsupported to true

            is ImageCaptureEvent.SingleImageSaved,
            is ImageCaptureEvent.SequentialImageSaved ->
                StateAdapterR.string.toast_image_capture_success to false

            is ImageCaptureEvent.SingleImageCaptureError,
            is ImageCaptureEvent.SequentialImageCaptureError ->
                StateAdapterR.string.toast_capture_failure to true

            is VideoCaptureEvent.VideoSaved ->
                StateAdapterR.string.toast_video_capture_success to false

            is VideoCaptureEvent.VideoCaptureError ->
                StateAdapterR.string.toast_video_capture_failure to true

            else -> null
        }

        snackbarInfo?.let { (res, isError) ->
            val cookieInt = snackBarController.incrementAndGetSnackBarCount()
            val prefix = when (event) {
                is ImageCaptureEvent -> "Image"
                is VideoCaptureEvent -> "Video"
            }
            snackBarController.addSnackBarData(
                SnackbarData(
                    cookie = "$prefix-$cookieInt",
                    stringResource = res,
                    withDismissAction = true,
                    isError = isError
                )
            )
        }
    }
}

// FilmMaster: the main lens's 35 mm-equivalent focal length, for the lens picker.
private const val MAIN_LENS_MM = 24

// FilmMaster: Phase 5 step 1.
private const val SMART_TICK_MS = 250L
private const val MACRO_MIN_ZOOM = 0.95f

/** Night mode's sub-mode id (core/camera/night's NIGHT_SUB_MODE_ID). */
private const val NIGHT_SUB_MODE = "night"

/** FilmMaster: how many shots Instant View shows. */
private const val RECENT_SHOTS = 12
