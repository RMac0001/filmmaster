/*
 * Copyright (C) 2025 The Android Open Source Project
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

import com.google.jetpackcamera.core.camera.VideoRecordingState
import com.google.jetpackcamera.feature.preview.pro.Scope
import com.google.jetpackcamera.feature.preview.pro.Zebra
import com.google.jetpackcamera.feature.preview.smart.DirtyLensWarning
import com.google.jetpackcamera.feature.preview.smart.EarbudShutter
import com.google.jetpackcamera.feature.preview.smart.InstantViewStrip
import com.google.jetpackcamera.feature.preview.tools.ScriptEditor
import com.google.jetpackcamera.feature.preview.tools.TeleprompterSection
import com.google.jetpackcamera.feature.preview.tools.Teleprompter
import com.google.jetpackcamera.feature.preview.tools.DoodlePad
import com.google.jetpackcamera.feature.preview.tools.StickerSection
import com.google.jetpackcamera.core.camera.looks.Stickers
import com.google.jetpackcamera.feature.preview.tools.FilterSection
import com.google.jetpackcamera.core.camera.looks.Filters
import com.google.jetpackcamera.core.camera.horizon.HorizonLock
import com.google.jetpackcamera.core.camera.portrait.CinematicBlur
import com.google.jetpackcamera.core.camera.widescreen.Widescreen
import com.google.jetpackcamera.ui.components.capture.LocalWidescreen
import com.google.jetpackcamera.ui.components.capture.UnderwaterLock
import com.google.jetpackcamera.ui.components.capture.UnderwaterLockOverlay
import com.google.jetpackcamera.ui.components.capture.nextLockZoom
import com.google.jetpackcamera.ui.components.capture.LocalZoomStabilization
import com.google.jetpackcamera.feature.preview.smart.SkyGuide
import com.google.jetpackcamera.feature.preview.smart.SkyGuideOverlay
import com.google.jetpackcamera.core.camera.motion.MotionStyle
import com.google.jetpackcamera.core.camera.panorama.Panorama
import com.google.jetpackcamera.feature.preview.smart.PanoramaGuide
import com.google.jetpackcamera.core.camera.group.AddMe
import com.google.jetpackcamera.core.camera.group.ExposureBlend
import com.google.jetpackcamera.core.camera.group.MultiExposure
import com.google.jetpackcamera.feature.preview.smart.MultiExposureGuide
import com.google.jetpackcamera.core.camera.group.Group
import com.google.jetpackcamera.core.camera.group.GroupShot
import com.google.jetpackcamera.feature.preview.smart.AddMeGuide
import com.google.jetpackcamera.core.camera.fancam.FanCam
import com.google.jetpackcamera.core.camera.motion.Motion
import com.google.jetpackcamera.ui.components.capture.LocalModeNote
import com.google.jetpackcamera.feature.preview.pro.FlatProfileViewfinder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.google.jetpackcamera.feature.preview.pro.ProDialsSection
import com.google.jetpackcamera.feature.preview.pro.ProOverlays
import com.google.jetpackcamera.feature.preview.tools.CameraToolsPanel
import com.google.jetpackcamera.feature.preview.smart.MacroChip
import com.google.jetpackcamera.core.camera.portrait.Portrait
import com.google.jetpackcamera.feature.preview.smart.SuggestionChip
import com.google.jetpackcamera.feature.preview.smart.UnderwaterColor
import com.google.jetpackcamera.feature.preview.tools.CameraToolsButton
import androidx.compose.foundation.layout.fillMaxSize
import kotlinx.coroutines.flow.MutableSharedFlow
import com.google.jetpackcamera.ui.components.capture.ShutterFeedbackPrefs
import com.google.jetpackcamera.ui.components.capture.FloatingShutter
import com.google.jetpackcamera.ui.components.capture.LocalFloatingShutter
import com.google.jetpackcamera.ui.components.capture.LocalBurst
import com.google.jetpackcamera.ui.components.capture.BurstState
import com.google.jetpackcamera.ui.components.capture.LocalExposureAdjust
import com.google.jetpackcamera.ui.components.capture.ExposureAdjust
import androidx.compose.foundation.layout.Arrangement
import com.google.jetpackcamera.ui.components.capture.LocalShutterFeedbackPrefs
import com.google.jetpackcamera.ui.components.capture.LocalCaptureTimer
import com.google.jetpackcamera.ui.components.capture.CaptureTimerState
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.ui.components.capture.LocalSceneOptimizer
import com.google.jetpackcamera.ui.components.capture.LocalRemoteShutter
import com.google.jetpackcamera.ui.components.capture.LocalShotSuggestions
import com.google.jetpackcamera.ui.components.capture.LocalGuidedFrame
import com.google.jetpackcamera.ui.components.capture.LocalMotionPhotos
import com.google.jetpackcamera.ui.components.capture.LocalShowThirdsGrid
import com.google.jetpackcamera.ui.components.capture.LocalTrackFocus
import com.google.jetpackcamera.ui.components.capture.LocalVoiceCommands
import com.google.jetpackcamera.feature.preview.lab.ManualControlsLab
import com.google.jetpackcamera.feature.preview.recording.BackgroundRecordingEffect

import android.util.Log
import androidx.camera.core.SurfaceRequest
import androidx.compose.foundation.layout.Box
import com.google.jetpackcamera.ui.components.capture.LocalShowMicBadge
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import com.google.jetpackcamera.ui.components.capture.quicksettings.ui.FlashModeIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tracing.Trace
import com.google.jetpackcamera.model.CaptureEvent
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.model.ImageCaptureEvent
import com.google.jetpackcamera.model.LensToZoom
import com.google.jetpackcamera.model.VideoCaptureEvent
import com.google.jetpackcamera.ui.components.capture.AmplitudeToggleButton
import com.google.jetpackcamera.ui.components.capture.CameraSessionEffect
import com.google.jetpackcamera.ui.components.capture.CaptureScaffold
import com.google.jetpackcamera.ui.components.capture.CaptureScaffoldDefaults
import com.google.jetpackcamera.ui.components.capture.CaptureScaffoldLayout
import com.google.jetpackcamera.ui.components.capture.LOADING_CAPTURE_UI_STATE_SKELETON
import com.google.jetpackcamera.ui.components.capture.PauseResumeToggleButton
import com.google.jetpackcamera.ui.components.capture.isPhoneLocked
import com.google.jetpackcamera.ui.components.capture.rememberCaptureScaffoldState
import com.google.jetpackcamera.ui.debug.DebugOverlay
import com.google.jetpackcamera.ui.debug.DebugUiState
import com.google.jetpackcamera.ui.uistate.SnackBarUiState
import com.google.jetpackcamera.ui.uistate.capture.AudioUiState
import com.google.jetpackcamera.ui.uistate.capture.compound.CaptureUiState
import kotlinx.coroutines.flow.transformWhile

private const val TAG = "PreviewScreen"

/**
 * Screen used for the Preview feature.
 *
 * @param onRequiresImmersiveChange invoked when the capture layout starts or stops requiring the
 * navigation bar to be hidden. See [CaptureScaffoldLayout].
 */

// FilmMaster: room for a few floating-shutter presses and releases.
private const val FLOATING_SHUTTER_BUFFER = 8

@Composable
fun PreviewScreen(
    onNavigateToSettings: () -> Unit,
    // FilmMaster: opens Director's View (Video > Camera Tools).
    onNavigateToDirectorsView: () -> Unit = {},
    onNavigateToArDoodle: () -> Unit = {},
    // FilmMaster: opens 3D Scan and Measure (Photo and Scan > Camera Tools).
    onNavigateToScan3d: () -> Unit = {},
    // FilmMaster: goes up each time a camera shortcut comes back to this screen.
    shortcutCount: Int = 0,
    onNavigateToPostCapture: () -> Unit,
    onCaptureEvent: (CaptureEvent) -> Unit,
    modifier: Modifier = Modifier,
    onRequestWindowColorMode: (Int) -> Unit = {},
    onFirstFrameCaptureCompleted: () -> Unit = {},
    onCloseCamera: () -> Unit = {},
    onRequiresImmersiveChange: (Boolean) -> Unit = {},
    viewModel: PreviewViewModel = hiltViewModel()
) {
    Log.d(TAG, "PreviewScreen")

    val rawUiState = viewModel.captureUiState.collectAsState()
    val debugUiState: DebugUiState by viewModel.debugUiState.collectAsState()
    val snackBarUiState: SnackBarUiState by viewModel.snackBarUiState.collectAsState()

    val surfaceRequest: SurfaceRequest?
        by viewModel.surfaceRequest.collectAsState()

    CameraSessionEffect(
        cameraController = viewModel.cameraController,
        enabled = true,
        onSessionStarted = viewModel::startLocationUpdates,
        onSessionStopped = viewModel::stopLocationUpdates,
        keepRunningWhenStopped = { viewModel.isRecordingNow }
    )

    BackgroundRecordingEffect()

    val currentOnCaptureEvent by rememberUpdatedState(onCaptureEvent)
    LaunchedEffect(Unit) {
        for (event in viewModel.captureEvents) {
            currentOnCaptureEvent(event)
            if (event is ImageCaptureEvent.SingleImageCached ||
                event is VideoCaptureEvent.VideoCached
            ) {
                onNavigateToPostCapture()
            }
        }
    }

    if (Trace.isEnabled()) {
        LaunchedEffect(onFirstFrameCaptureCompleted) {
            snapshotFlow { rawUiState.value }
                .transformWhile {
                    var continueCollecting = true
                    (it as? CaptureUiState.Ready)?.let { ready ->
                        if (ready.sessionFirstFrameTimestamp > 0) {
                            emit(Unit)
                            continueCollecting = false
                        }
                    }
                    continueCollecting
                }.collect {
                    onFirstFrameCaptureCompleted()
                }
        }
    }

    val readyStateProvider: () -> CaptureUiState.Ready = remember {
        {
            (rawUiState.value as? CaptureUiState.Ready) ?: LOADING_CAPTURE_UI_STATE_SKELETON
        }
    }

    val debugController = viewModel.debugController
    val currentDebugUiState = debugUiState
    val isDebugHidingComponents =
        (currentDebugUiState as? DebugUiState.Enabled)?.debugHidingComponents == true

    val externalCaptureModeState = remember {
        derivedStateOf { readyStateProvider().externalCaptureMode }
    }
    val imageWellState = remember {
        derivedStateOf { readyStateProvider().imageWellUiState }
    }
    val audioState = remember {
        derivedStateOf { readyStateProvider().audioUiState }
    }
    val videoRecordingState = remember {
        derivedStateOf { readyStateProvider().videoRecordingState }
    }

    // FilmMaster: rule-of-thirds grid on the viewfinder, toggled from the top bar.
    val showThirdsGrid by viewModel.showThirdsGrid.collectAsState()

    val captureTimer = remember { CaptureTimerState() }
    val burst = remember { BurstState() }
    val extras by viewModel.cameraExtras.collectAsState()
    val slowMotionFps by viewModel.slowMotionFps.collectAsState()
    val timeLapseChoices by viewModel.timeLapseChoices.collectAsState()
    val cinematicPan by viewModel.cinematicPan.collectAsState()
    val fanCam by viewModel.fanCam.collectAsState()
    val cinematicBlur by viewModel.cinematicBlur.collectAsState()
    val singleTake by viewModel.singleTake.collectAsState()
    val panoramaStatus by Panorama.status.collectAsState()
    val skyGuideOn by SkyGuide.on.collectAsState()
    val horizonLockOn by HorizonLock.on.collectAsState()
    val photoMode by viewModel.photoMode.collectAsState()
    val scanMode by viewModel.scanMode.collectAsState()
    val groupShot by Group.shot.collectAsState()
    val addMeGhost by AddMe.ghost.collectAsState()
    val exposureStack by MultiExposure.stack.collectAsState()
    val exposureBlend by MultiExposure.blend.collectAsState()
    val blurWorking by CinematicBlur.working.collectAsState()
    val fanCamWorking by FanCam.working.collectAsState()
    val motionStatus by Motion.status.collectAsState()
    val motionStyle by viewModel.motionStyle.collectAsState()
    val proMode by viewModel.proMode.collectAsState()
    val proVideoMode by viewModel.proVideoMode.collectAsState()
    val hdrVideo by viewModel.hdrVideo.collectAsState()
    val proPresets by viewModel.proPresets.collectAsState()
    val proDials by viewModel.proDials.collectAsState()
    var toolsOpen by rememberSaveable { mutableStateOf(false) }
    var labOpen by rememberSaveable { mutableStateOf(false) }
    var proPeaking by rememberSaveable { mutableStateOf(true) }
    var proHistogram by rememberSaveable { mutableStateOf(false) }
    var zebra by rememberSaveable { mutableStateOf(Zebra.OFF) }
    var scope by rememberSaveable { mutableStateOf(Scope.OFF) }
    val proUiState by viewModel.proUiState.collectAsState()
    // FilmMaster: Phase 5 step 1.
    val myFilters by viewModel.myFilters.collectAsState()
    val filter by Filters.selected.collectAsState()
    val sticker by Stickers.sticker.collectAsState()
    val strokes by Stickers.strokes.collectAsState()
    val doodling by Stickers.drawing.collectAsState()
    // FilmMaster: Video's Teleprompter.
    val teleprompter by viewModel.teleprompter.collectAsState()
    var prompterOn by rememberSaveable { mutableStateOf(false) }
    var scriptOpen by rememberSaveable { mutableStateOf(false) }
    // FilmMaster: a camera shortcut closes whatever covers the viewfinder. The count is saved, so it
    // also works when the shortcut came while another screen, such as Settings, was open.
    val scaffoldState = rememberCaptureScaffoldState()
    var shortcutsSeen by rememberSaveable { mutableIntStateOf(shortcutCount) }
    LaunchedEffect(shortcutCount) {
        if (shortcutCount != shortcutsSeen) {
            shortcutsSeen = shortcutCount
            scaffoldState.dismissQuickSettings()
            toolsOpen = false
            Stickers.setDrawing(false)
        }
    }
    LaunchedEffect(proMode) { if (!proMode) Stickers.setDrawing(false) }
    val underwater by viewModel.underwater.collectAsState()
    val nightSuggested by viewModel.nightSuggested.collectAsState()
    val macroActive by viewModel.macroActive.collectAsState()
    val portraitMode by viewModel.portraitMode.collectAsState()
    val nightMode by viewModel.nightMode.collectAsState()
    val widescreenMode by viewModel.widescreenMode.collectAsState()
    val canFrameSelfies by viewModel.canFrameSelfies.collectAsState()
    val widescreenFraming by Widescreen.framing.collectAsState()
    val portraitSettings by Portrait.settings.collectAsState()
    var nightDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(nightSuggested) { if (!nightSuggested) nightDismissed = false }
    val floatingShutterEvents = remember {
        MutableSharedFlow<Boolean>(extraBufferCapacity = FLOATING_SHUTTER_BUFFER)
    }
    // FilmMaster: palm timer and voice command presses.
    val remoteShutterEvents = remember {
        MutableSharedFlow<Boolean>(extraBufferCapacity = FLOATING_SHUTTER_BUFFER)
    }

    val exposureState by viewModel.exposureAdjust.collectAsState()
    val exposureAdjust = exposureState?.let { (steps, range, locked) ->
        ExposureAdjust(
            steps = steps,
            range = range,
            locked = locked,
            onSteps = viewModel::setExposureSteps,
            onReset = viewModel::resetExposure,
            onLock = viewModel::lockFocusAndExposure
        )
    }

    CompositionLocalProvider(
        LocalExposureAdjust provides exposureAdjust,
        LocalShowThirdsGrid provides showThirdsGrid,
        LocalWidescreen provides widescreenMode,
        LocalSceneOptimizer provides extras.sceneOptimizer,
        LocalShotSuggestions provides extras.shotSuggestions,
        LocalVoiceCommands provides extras.voiceCommands,
        LocalGuidedFrame provides extras.guidedFrame,
        LocalMotionPhotos provides extras.motionPhotos,
        LocalZoomStabilization provides extras.zoomStabilization,
        // FilmMaster: FanCam follows the tapped subject with the tracker too.
        LocalTrackFocus provides viewModel::trackFocus.takeIf {
            extras.trackingAutofocus || fanCam == true
        },
        LocalShowMicBadge provides (
            slowMotionFps == null && timeLapseChoices == null && cinematicPan != true &&
                motionStatus == null
            ),
        LocalModeNote provides when {
            fanCamWorking -> "Making FanCam copy…"
            blurWorking -> "Adding the blur…"
            cinematicPan == true -> "Cinematic Pan · Saved at half speed, no sound"
            fanCam == true -> "FanCam · Tap a person, then record"
            cinematicBlur == true -> "Cinematic Blur · Background blurred behind people"
            singleTake == true -> "Single Take · 10 s of video, then the best photos are saved"
            else -> null
        },
        LocalCaptureTimer provides captureTimer,
        LocalBurst provides burst,
        LocalFloatingShutter provides floatingShutterEvents.takeIf { extras.floatingShutter },
        LocalRemoteShutter provides remoteShutterEvents,
        LocalShutterFeedbackPrefs provides ShutterFeedbackPrefs(extras.shutterSound, extras.haptics)
    ) {
    CaptureScaffold(
        state = scaffoldState,
        captureUiState = readyStateProvider,
        surfaceRequest = surfaceRequest,
        modifier = modifier,
        onNavigateToSettings = onNavigateToSettings,
        onRequestWindowColorMode = onRequestWindowColorMode,
        onRequiresImmersiveChange = onRequiresImmersiveChange,
        controlsVisible = !isDebugHidingComponents,
        snackBarUiState = snackBarUiState,
        cameraController = viewModel.cameraController,
        captureController = viewModel.captureController,
        quickSettingsController = viewModel.quickSettingsController,
        zoomController = viewModel.zoomController,
        snackBarController = viewModel.snackBarController,
        screenFlashController = viewModel.screenFlashController,
        imageWell = { imageWellModifier ->
            if (externalCaptureModeState.value == ExternalCaptureMode.Standard) {
                CaptureScaffoldDefaults.ImageWell(
                    uiState = imageWellState.value,
                    onClick = {
                        // FilmMaster: Instant View may have left an older shot chosen.
                        if (extras.instantView) viewModel.chooseShot(null)
                        onNavigateToPostCapture()
                    },
                    modifier = imageWellModifier
                )
            }
        },
        // FilmMaster: the only status icon across the top is the flash mode, at the left, shown
        // when the flash isn't off. One Camera Tools button holds Burst, Timer, Grid, Pro's dials
        // and the debug Lab.
        topBar = { slotModifier ->
            val flashState = remember { derivedStateOf { readyStateProvider().flashModeUiState } }
            Box(slotModifier.fillMaxWidth()) {
                FlashModeIndicator(
                    flashModeUiState = flashState.value,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
                )
                CameraToolsButton(
                    open = toolsOpen,
                    active = burst.enabled || (photoMode && groupShot != GroupShot.OFF) ||
                        (photoMode && exposureBlend != ExposureBlend.OFF) || captureTimer.seconds > 0 || underwater ||
                        (proMode && (filter != null || sticker != null || strokes.isNotEmpty())) ||
                        (proMode && !proUiState.controls.isAllAuto),
                    onClick = { toolsOpen = !toolsOpen },
                    modifier = Modifier.align(Alignment.CenterEnd)
                )
            }
        },
        errorDialog = { error, onDismiss ->
            CaptureScaffoldDefaults.ErrorDialog(
                error = error,
                onDismiss = {
                    onDismiss()
                    onCloseCamera()
                }
            )
        },
        overlay = { slotModifier ->
            if (currentDebugUiState is DebugUiState.Enabled) {
                DebugOverlay(
                    modifier = slotModifier,
                    onChangeZoomRatio = { ratio ->
                        setAbsoluteZoom(ratio, LensToZoom.PRIMARY)
                    },
                    debugUiState = currentDebugUiState,
                    {
                        val currentAudioState = audioState.value
                        AmplitudeToggleButton(
                            audioUiState = currentAudioState,
                            onToggleAudio = {
                                viewModel.captureController.setAudioEnabled(
                                    currentAudioState !is AudioUiState.Enabled.On
                                )
                            }
                        )
                    },
                    {
                        PauseResumeToggleButton(
                            onSetPause = viewModel.captureController::setPaused,
                            currentRecordingStateProvider = { videoRecordingState.value }
                        )
                    },
                    debugController = debugController
                )
            }
            // FilmMaster: the Pro focus peaking and histogram on the viewfinder.
            // FilmMaster: the flat profile's viewfinder looks normal; only the video is flat.
            FlatProfileViewfinder(enabled = proVideoMode && proUiState.controls.flatProfile)
            if (proMode) {
                ProOverlays(
                    state = proUiState,
                    peaking = proPeaking,
                    histogram = proHistogram,
                    zebra = zebra,
                    scope = if (toolsOpen) Scope.OFF else scope,
                    modifier = slotModifier.fillMaxSize()
                )
            }
            // FilmMaster: Phase 5 step 1: Underwater color, the Night chip and the Macro chip.
            UnderwaterColor(
                enabled = underwater && proMode,
                startReadout = proUiState.readout,
                onGains = viewModel::setUnderwaterGains
            )
            SuggestionChip(
                visible = nightSuggested && !nightDismissed && !toolsOpen,
                label = "☾ Night",
                onAccept = viewModel::switchToNight,
                onDismiss = { nightDismissed = true },
                modifier = slotModifier
            )
            // FilmMaster: Phase 8, Camera Extras.
            DirtyLensWarning(
                enabled = extras.dirtyLens && proMode && !toolsOpen && !proUiState.controls.flatProfile,
                modifier = slotModifier
            )
            EarbudShutter(enabled = extras.earbudShutter, shutter = remoteShutterEvents)
            MacroChip(active = macroActive, onTurnOff = viewModel::turnOffMacro, modifier = slotModifier)
            // FilmMaster: Sky Guide's constellations, in Motion's Astro style.
            if (skyGuideOn && motionStyle == MotionStyle.ASTRO && !toolsOpen) {
                SkyGuideOverlay(modifier = slotModifier)
            }
            // FilmMaster: Panorama's sweep guide.
            PanoramaGuide(
                status = panoramaStatus.takeIf { !toolsOpen },
                onDone = Panorama::finish,
                modifier = slotModifier
            )
            // FilmMaster: Add Me's first photo, to line up the second.
            AddMeGuide(
                ghost = addMeGhost.takeIf { photoMode && groupShot == GroupShot.ADD_ME && !toolsOpen },
                onRestart = AddMe::reset,
                modifier = slotModifier
            )
            // FilmMaster: Multiple Exposure's photos so far, with Done.
            MultiExposureGuide(
                stack = exposureStack.takeIf { photoMode && exposureBlend != ExposureBlend.OFF && !toolsOpen },
                modifier = slotModifier
            )
            // FilmMaster: floating shutter, when on in Camera Extras.
            if (extras.floatingShutter) {
                FloatingShutter(slotModifier.fillMaxSize())
            }
            // FilmMaster: Phase 0 step 4 manual-control test panel, debug builds only.
            if (BuildConfig.DEBUG && labOpen) {
                ManualControlsLab(open = true, onClose = { labOpen = false }, modifier = slotModifier)
            }
            // FilmMaster: Instant View and the Teleprompter; both stay out of the way of Camera Tools.
            val recording = videoRecordingState.value is VideoRecordingState.Active
            if (extras.instantView && !toolsOpen && !recording && !doodling) {
                val recentShots by viewModel.recentShots.collectAsState()
                InstantViewStrip(
                    recent = recentShots,
                    onOpen = {
                        viewModel.chooseShot(it)
                        onNavigateToPostCapture()
                    },
                    modifier = slotModifier
                )
            }
            if (prompterOn && proVideoMode && !toolsOpen && !doodling) {
                Teleprompter(teleprompter, recording, slotModifier)
            }
            if (scriptOpen) {
                ScriptEditor(
                    script = teleprompter.script,
                    onDone = {
                        viewModel.setTeleprompter(teleprompter.copy(script = it))
                        prompterOn = it.isNotBlank()
                        scriptOpen = false
                    },
                    modifier = slotModifier
                )
            }
            // FilmMaster: drawing a doodle, over everything.
            if (doodling) {
                DoodlePad(onDone = { Stickers.setDrawing(false) }, modifier = slotModifier)
            }
            // FilmMaster: Phase 8, Underwater Lock.
            UnderwaterLockOverlay(
                onZoomStep = { animateZoomTo(nextLockZoom(viewModel.currentZoom)) },
                modifier = slotModifier
            )
            // FilmMaster: the Camera Tools panel over the viewfinder.
            if (toolsOpen) {
                CameraToolsPanel(
                    burstOn = burst.enabled,
                    onBurstChange = burst::set,
                    timerSeconds = captureTimer.seconds,
                    onTimerChange = captureTimer::select,
                    palmOn = captureTimer.palm,
                    onPalmSelect = captureTimer::selectPalm,
                    gridOn = showThirdsGrid,
                    onGridChange = { on -> if (on != showThirdsGrid) viewModel.toggleThirdsGrid() },
                    onClose = { toolsOpen = false },
                    modifier = slotModifier,
                    onOpenLab = if (BuildConfig.DEBUG) {
                        {
                            toolsOpen = false
                            labOpen = true
                        }
                    } else {
                        null
                    },
                    slowMotionFps = slowMotionFps,
                    onSlowMotionFpsChange = viewModel::setSlowMotionFps,
                    timeLapse = timeLapseChoices,
                    onTimeLapseSpeedChange = viewModel::setTimeLapseSpeed,
                    onTimeLapseStyleChange = viewModel::setTimeLapseStyle,
                    onNightShutterChange = viewModel::setNightShutter,
                    cinematicPan = cinematicPan,
                    onCinematicPanChange = viewModel::setCinematicPan,
                    fanCam = fanCam,
                    onFanCamChange = viewModel::setFanCam,
                    cinematicBlur = cinematicBlur,
                    onCinematicBlurChange = viewModel::setCinematicBlur,
                    singleTake = singleTake,
                    onSingleTakeChange = viewModel::setSingleTake,
                    horizonLock = horizonLockOn.takeIf { singleTake != null },
                    onOpenDirectorsView = if (singleTake != null) {
                        {
                            toolsOpen = false
                            onNavigateToDirectorsView()
                        }
                    } else {
                        null
                    },
                    onOpenScan3d = if (photoMode || scanMode) {
                        {
                            toolsOpen = false
                            onNavigateToScan3d()
                        }
                    } else {
                        null
                    },
                    groupShot = groupShot.takeIf { photoMode },
                    blurFNumber = portraitSettings.fNumber,
                    motionStyle = motionStyle,
                    onMotionStyleChange = viewModel::setMotionStyle,
                    underwater = underwater.takeIf { proMode },
                    repeatShots = captureTimer.repeat.takeIf { photoMode || portraitMode || nightMode || widescreenMode },
                    onRepeatChange = captureTimer::selectRepeat,
                    zebra = zebra.takeIf { proMode },
                    onZebraChange = { zebra = it },
                    scope = scope,
                    onScopeChange = { scope = it },
                    selfieFraming = extras.selfieFraming.takeIf { canFrameSelfies },
                    onSelfieFramingChange = viewModel::setSelfieFraming,
                    widescreen = widescreenFraming.takeIf { widescreenMode },
                    portrait = portraitSettings.takeIf { portraitMode },
                    onUnderwaterChange = viewModel::setUnderwater,
                    onUnderwaterLock = {
                        toolsOpen = false
                        UnderwaterLock.set(true)
                    },
                    // Cinematic Blur and the Flat profile draw their own picture.
                    filterContent = if (proMode && cinematicBlur != true &&
                        !proUiState.controls.flatProfile
                    ) {
                        {
                            FilterSection(
                                myFilters = myFilters,
                                onSave = viewModel::saveFilter,
                                onDelete = viewModel::deleteFilter
                            )
                            // The script may be private, so a locked phone doesn't offer it.
                            if (proVideoMode && !LocalContext.current.isPhoneLocked) {
                                TeleprompterSection(
                                    on = prompterOn,
                                    onChange = { prompterOn = it },
                                    settings = teleprompter,
                                    onSettings = viewModel::setTeleprompter,
                                    onEdit = {
                                        toolsOpen = false
                                        scriptOpen = true
                                    }
                                )
                            }
                            // Group shots cut faces out of several photos: no stickers there.
                            val canDraw = !photoMode || groupShot == GroupShot.OFF
                            StickerSection(
                                onDraw = {
                                    toolsOpen = false
                                    Stickers.setDrawing(true)
                                }.takeIf { canDraw },
                                onOpenAr = {
                                    toolsOpen = false
                                    onNavigateToArDoodle()
                                }
                            )
                        }
                    } else {
                        null
                    },
                    proContent = if (proMode) {
                        {
                            ProDialsSection(
                                state = proUiState,
                                onChange = viewModel::setManualControls,
                                peaking = proPeaking,
                                onPeakingChange = { proPeaking = it },
                                histogram = proHistogram,
                                onHistogramChange = { proHistogram = it },
                                onCaptureChange = viewModel::setProCapture,
                                video = proVideoMode,
                                hdrVideo = hdrVideo,
                                presets = proPresets,
                                onSavePreset = viewModel::savePreset,
                                onLoadPreset = viewModel::loadPreset,
                                onDeletePreset = viewModel::deletePreset,
                                dialKeys = proDials,
                                onDialKeysChange = viewModel::setProDials
                            )
                        }
                    } else {
                        null
                    }
                )
            }
        }
    )
    }
}
