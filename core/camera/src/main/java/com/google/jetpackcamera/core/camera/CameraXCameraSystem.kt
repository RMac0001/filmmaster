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
@file:kotlin.OptIn(InternalCameraApi::class)

package com.google.jetpackcamera.core.camera

import android.annotation.SuppressLint
import com.google.jetpackcamera.core.camera.looks.ActiveFilter
import com.google.jetpackcamera.core.camera.looks.Framing
import com.google.jetpackcamera.core.camera.looks.PhotoStickers
import com.google.jetpackcamera.core.camera.portrait.PortraitSettings
import com.google.jetpackcamera.core.camera.widescreen.WidescreenFraming
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import com.google.jetpackcamera.core.camera.group.readPhoto
import com.google.jetpackcamera.core.camera.ai.AiZoom
import kotlinx.coroutines.flow.onEach
import com.google.jetpackcamera.core.camera.looks.StampLayer
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.Flow
import com.google.jetpackcamera.core.camera.looks.LiveLook
import com.google.jetpackcamera.core.camera.looks.SelfieFraming
import com.google.jetpackcamera.core.camera.motion.Motion
import com.google.jetpackcamera.core.camera.motion.MOTION_SUB_MODE_ID
import com.google.jetpackcamera.core.camera.panorama.PANORAMA_SUB_MODE_ID
import com.google.jetpackcamera.core.camera.panorama.Panorama
import com.google.jetpackcamera.core.camera.portrait.PORTRAIT_SUB_MODE_ID
import com.google.jetpackcamera.core.camera.portrait.SharpOriginals
import com.google.jetpackcamera.core.camera.widescreen.WIDESCREEN_SUB_MODE_ID
import com.google.jetpackcamera.core.camera.widescreen.Widescreen
import com.google.jetpackcamera.core.camera.motionphoto.MotionPhoto
import com.google.jetpackcamera.core.camera.group.AddMe
import com.google.jetpackcamera.core.camera.group.ExposureBlend
import com.google.jetpackcamera.core.camera.group.MultiExposure
import com.google.jetpackcamera.core.camera.group.BestTake
import com.google.jetpackcamera.core.camera.group.FrameJpeg
import com.google.jetpackcamera.core.camera.group.Group
import com.google.jetpackcamera.core.camera.group.GroupShot
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.google.jetpackcamera.core.camera.portrait.Portrait
import com.google.jetpackcamera.core.camera.cinematic.CINEMATIC_PAN_FPS
import com.google.jetpackcamera.model.TimeLapseStyle
import com.google.jetpackcamera.core.camera.timelapse.TimeLapse
import com.google.jetpackcamera.core.camera.timelapse.TIME_LAPSE_SUB_MODE_ID
import com.google.jetpackcamera.model.ProCaptureOptions
import com.google.jetpackcamera.model.TARGET_FPS_24
import android.app.Application
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.location.Location
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import androidx.annotation.OptIn
import androidx.camera.camera2.Camera2Config
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraXConfig
import androidx.camera.core.DynamicRange as CXDynamicRange
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCapture.OutputFileOptions
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.takePicture
import androidx.camera.lifecycle.ExperimentalCameraProviderConfiguration
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.Recorder
import androidx.core.net.toFile
import com.google.jetpackcamera.core.camera.CameraCoreUtil.getAllCamerasPropertiesJSONArray
import com.google.jetpackcamera.core.camera.CameraCoreUtil.writeFileExternalStorage
import com.google.jetpackcamera.core.camera.effects.CameraEffectFeatureKey
import com.google.jetpackcamera.core.camera.manual.manualControlRanges
import com.google.jetpackcamera.core.camera.lowlight.LowLightBoostAvailabilityChecker
import com.google.jetpackcamera.core.camera.lowlight.LowLightBoostEffectProvider
import com.google.jetpackcamera.core.camera.lowlight.LowLightBoostFeatureKey
import com.google.jetpackcamera.core.camera.postprocess.ImagePostProcessor
import com.google.jetpackcamera.core.camera.postprocess.ImagePostProcessorFeatureKey
import com.google.jetpackcamera.core.camera.submode.CameraSessionBinding
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeProvider
import com.google.jetpackcamera.core.common.FilePathGenerator
import com.google.jetpackcamera.model.AspectRatio
import com.google.jetpackcamera.model.CameraEffectId
import com.google.jetpackcamera.model.CameraEffectTarget
import com.google.jetpackcamera.model.CameraError
import com.google.jetpackcamera.model.CameraZoomRatio
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.DeviceRotation
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.model.FlashMode
import com.google.jetpackcamera.model.Illuminant
import com.google.jetpackcamera.model.ImageOutputFormat
import com.google.jetpackcamera.model.LensFacing
import com.google.jetpackcamera.model.ManualControls
import com.google.jetpackcamera.model.LensToZoom
import com.google.jetpackcamera.model.LowLightBoostAvailability
import com.google.jetpackcamera.model.LowLightBoostPriority
import com.google.jetpackcamera.model.LowLightBoostState
import com.google.jetpackcamera.model.MirrorMode
import com.google.jetpackcamera.model.SaveLocation
import com.google.jetpackcamera.model.StabilizationMode
import com.google.jetpackcamera.model.TARGET_FPS_15
import com.google.jetpackcamera.model.TARGET_FPS_30
import com.google.jetpackcamera.model.TARGET_FPS_60
import com.google.jetpackcamera.model.TARGET_FPS_AUTO
import com.google.jetpackcamera.model.TestPattern
import com.google.jetpackcamera.model.UNLIMITED_VIDEO_DURATION
import com.google.jetpackcamera.model.VideoQuality
import com.google.jetpackcamera.model.ZoomStrategy
import com.google.jetpackcamera.settings.model.CameraAppSettings
import com.google.jetpackcamera.settings.model.CameraConstraints
import com.google.jetpackcamera.settings.model.CameraFeaturePolicy
import com.google.jetpackcamera.settings.model.CameraSystemConstraints
import com.google.jetpackcamera.settings.model.PolicyOverrides
import com.google.jetpackcamera.settings.model.forCurrentLens
import com.google.jetpackcamera.settings.model.permits
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Provider
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import com.google.jetpackcamera.core.camera.slowmo.SLOW_MOTION_SUB_MODE_ID
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val BEST_TAKE_EXTRA_FRAMES = 4

// FilmMaster: a flash photo up to about 3 s after the camera goes back from a held video to photo
// makes the Pixel's camera driver ask for a 16 s exposure, lock up and restart (10 s lost).
private const val FLASH_SETTLE_MILLIS = 4_000L
private const val TAG = "CameraXCameraSystem"

/**
 * CameraX based implementation for [CameraSystem]
 *
 * @param defaultCoroutineContext The [CoroutineContext] used for CPU-bound background work. Any
 * [Job] in this context is ignored.
 * @param ioCoroutineContext The [CoroutineContext] used for blocking I/O work. Any [Job] in this
 * context is ignored.
 */
class CameraXCameraSystem(
    private val application: Application,
    defaultCoroutineContext: CoroutineContext,
    ioCoroutineContext: CoroutineContext,
    private val filePathGenerator: FilePathGenerator,
    availabilityCheckers:
    Map<LowLightBoostFeatureKey, @JvmSuppressWildcards Provider<LowLightBoostAvailabilityChecker>>,
    effectProviders:
    Map<LowLightBoostFeatureKey, @JvmSuppressWildcards Provider<LowLightBoostEffectProvider>>,
    val imagePostProcessors:
    Map<ImagePostProcessorFeatureKey, @JvmSuppressWildcards Provider<ImagePostProcessor>>,
    private val cameraEffectProviders:
    Map<CameraEffectFeatureKey, @JvmSuppressWildcards Provider<CameraEffectProvider>>,
    private val captureSubModeProviders:
    Map<CaptureSubModeFeatureKey, @JvmSuppressWildcards Provider<CaptureSubModeProvider>> =
        emptyMap(),
    private val defaultCaptureSubModes:
    Map<CaptureMode, @JvmSuppressWildcards CaptureSubModeFeatureKey> =
        emptyMap(),
    private val cameraFeaturePolicy: CameraFeaturePolicy = CameraFeaturePolicy(),
    /**
     * The maximum number of still captures allowed in flight at once. The effective limit is the
     * lower of this and the active capture sub-mode's
     * [CaptureSubModeProvider.maxInFlightCaptures]. Host apps that leave the capture screen after
     * each photo can set this to 1 to disable the shutter until it is saved.
     */
    private val maxInFlightCaptures: Int = DEFAULT_MAX_IN_FLIGHT_CAPTURES
) : CameraSystem {
    // Strip any Job so that withContext() keeps the work a child of the calling coroutine.
    private val defaultCoroutineContext = defaultCoroutineContext.minusKey(Job)
    private val ioCoroutineContext = ioCoroutineContext.minusKey(Job)

    init {
        require(maxInFlightCaptures >= 1) {
            "maxInFlightCaptures must be at least 1, was $maxInFlightCaptures"
        }
    }

    private lateinit var cameraProvider: ProcessCameraProvider

    private data class BoundImageCapture(val useCase: ImageCapture, val isMirrored: Boolean)

    // Coordinates still captures with session restarts so that a restart never aborts a capture in
    // flight, and a capture requested during a restart is taken by the new session.
    private val imageCaptureGate = CaptureSessionGate<BoundImageCapture>(
        onInFlightCapturesChanged = { delta ->
            currentCameraState.update { old ->
                old.copy(
                    inFlightCapturesCount = (old.inFlightCapturesCount + delta).coerceAtLeast(0)
                )
            }
        },
        onRestartingChanged = { isRestarting ->
            currentCameraState.update { old -> old.copy(isSessionRestarting = isRestarting) }
        }
    )

    // FilmMaster: runs the callbacks of photos taken into memory.
    private val defaultExecutor = (
        this.defaultCoroutineContext[ContinuationInterceptor] as? CoroutineDispatcher
            ?: Dispatchers.Default
        ).asExecutor()

    // FilmMaster: Best Take and Add Me finish their photos here, after the shutter returns.
    private val groupScope by lazy {
        CoroutineScope(
            SupervisorJob() + this.defaultCoroutineContext +
                // Extras only: a failure here must not close the app; the photo is already saved.
                CoroutineExceptionHandler { _, e -> Log.e(TAG, "Couldn't finish an extra photo", e) }
        )
    }

    /** FilmMaster: takes one photo into memory for Best Take; null if the camera refuses. */
    private suspend fun ImageCapture.captureToMemory(): FrameJpeg? =
        suspendCancellableCoroutine { cont ->
            takePicture(
                defaultExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: androidx.camera.core.ImageProxy) {
                        val frame = try {
                            if (image.format == android.graphics.ImageFormat.JPEG) {
                                val buffer = image.planes[0].buffer
                                val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                                FrameJpeg(bytes, image.imageInfo.rotationDegrees)
                            } else {
                                null
                            }
                        } finally {
                            image.close()
                        }
                        if (cont.isActive) cont.resume(frame)
                    }

                    override fun onError(exception: androidx.camera.core.ImageCaptureException) {
                        Log.w(TAG, "Best Take frame failed", exception)
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }

    private lateinit var systemConstraints: CameraSystemConstraints

    private val screenFlashEvents: Channel<CameraSystem.ScreenFlashEvent> =
        Channel(capacity = Channel.UNLIMITED)
    private val focusMeteringEvents =
        Channel<CameraEvent.FocusMeteringEvent>(capacity = Channel.CONFLATED)
    private val videoCaptureControlEvents = Channel<VideoCaptureControlEvent>()

    // FilmMaster: true while a video held from Photo mode needs the video stream that a flash
    // photo session leaves out (see [flashNeedsPhotoOnly]).
    private val flashVideoHeld = MutableStateFlow(false)

    // FilmMaster: when a flash photo is safe again after a held video (elapsedRealtime).
    @Volatile
    private var flashReadyAt = 0L

    private val currentSettings = MutableStateFlow<CameraAppSettings?>(null)
    private var externalCaptureMode: ExternalCaptureMode = ExternalCaptureMode.Standard

    // Per-lens default sub-modes that failed to bind during the current initialization cycle.
    // Excluded by defaultCaptureSubModeIdForLens() so that reverting to CaptureSubModeId.DEFAULT
    // falls back to the base camera instead of re-resolving to the same failing override.
    private val failedDefaultSubModes: MutableSet<Pair<LensFacing, CaptureSubModeId>> =
        ConcurrentHashMap.newKeySet()

    private val registeredSubModes: Map<CaptureSubModeId, RegisteredSubMode> by lazy {
        buildMap {
            for ((key, providerRef) in captureSubModeProviders) {
                require(key.id != CaptureSubModeId.DEFAULT) {
                    "CaptureSubModeFeatureKey must not use CaptureSubModeId.DEFAULT: $key"
                }
                val provider = providerRef.get()
                require(key.id == provider.descriptor.id) {
                    "CaptureSubModeFeatureKey.id (${key.id}) does not match " +
                        "provider.descriptor.id (${provider.descriptor.id})"
                }
                require(provider.maxInFlightCaptures >= 1) {
                    "Provider ${key.id} maxInFlightCaptures must be at least 1, was " +
                        "${provider.maxInFlightCaptures}"
                }
                val captureModeConfig = provider.featurePolicy.captureMode
                require(
                    captureModeConfig == null ||
                        captureModeConfig.permits(provider.descriptor.parentCaptureMode)
                ) {
                    "Provider ${key.id} featurePolicy.captureMode ($captureModeConfig) " +
                        "excludes its own parentCaptureMode " +
                        "(${provider.descriptor.parentCaptureMode})"
                }
                val previous = put(key.id, RegisteredSubMode(key, provider))
                require(previous == null) {
                    "Duplicate CaptureSubModeId registered: ${key.id}"
                }
            }
            for ((captureMode, defaultKey) in defaultCaptureSubModes) {
                val registered = get(defaultKey.id)
                require(registered != null) {
                    "Default capture sub-mode ${defaultKey.id} for $captureMode is not " +
                        "registered in captureSubModeProviders"
                }
                require(registered.provider.descriptor.parentCaptureMode == captureMode) {
                    "Default capture sub-mode ${defaultKey.id} has parentCaptureMode " +
                        "${registered.provider.descriptor.parentCaptureMode}, expected $captureMode"
                }
            }
        }
    }

    private val subModeProviderMap: Map<CaptureSubModeFeatureKey, CaptureSubModeProvider> by lazy {
        registeredSubModes.values.associate { it.key to it.provider }
    }

    // Could be improved by setting initial value only when camera is initialized
    private var currentCameraState =
        MutableStateFlow(CameraState(maxInFlightCaptures = maxInFlightCaptures))
    override fun getCurrentCameraState(): StateFlow<CameraState> = currentCameraState.asStateFlow()

    private val _systemConstraints = MutableStateFlow<CameraSystemConstraints?>(null)
    override fun getSystemConstraints(): StateFlow<CameraSystemConstraints?> =
        _systemConstraints.asStateFlow()

    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)

    override fun getSurfaceRequest(): StateFlow<SurfaceRequest?> = _surfaceRequest.asStateFlow()

    private val lowLightBoostAvailabilityChecker: LowLightBoostAvailabilityChecker?
    private val lowLightBoostEffectProvider: LowLightBoostEffectProvider?

    init {
        // FilmMaster: where Portrait and Cinematic Blur keep what the camera saw.
        SharpOriginals.setUp(application)
        val entry = availabilityCheckers.entries.firstOrNull()
        if (entry == null) {
            Log.d(TAG, "No LowLightBoost implementation found.")
            lowLightBoostAvailabilityChecker = null
            lowLightBoostEffectProvider = null
        } else {
            Log.d(TAG, "Using LowLightBoost implementation with key: ${entry.key}")
            lowLightBoostAvailabilityChecker = entry.value.get()
            val effectProviderForKey = requireNotNull(effectProviders[entry.key]) {
                "LowLightBoostEffectProvider missing for feature key ${entry.key}"
            }
            lowLightBoostEffectProvider = effectProviderForKey.get()
        }
    }

    override suspend fun initialize(
        cameraAppSettings: CameraAppSettings,
        externalCaptureMode: ExternalCaptureMode,
        cameraPropertiesJSONCallback: (result: String) -> Unit
    ) {
        failedDefaultSubModes.clear()
        this.externalCaptureMode = externalCaptureMode
        val debugSettings = cameraAppSettings.debugSettings
        cameraProvider = try {
            configureAndGetCameraProvider(
                context = application,
                singleLensMode = debugSettings.singleLensMode
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize CameraProvider", e)
            systemConstraints = CameraSystemConstraints(
                availableLenses = emptyList(),
                perLensConstraints = emptyMap()
            )
            _systemConstraints.value = systemConstraints
            currentSettings.value = cameraAppSettings
            currentCameraState.update { old ->
                old.copy(
                    isCameraRunning = false,
                    cameraError = CameraError.FatalCameraError
                )
            }
            return
        }

        // updates values for available cameras
        val availableCameraLenses =
            listOf(
                LensFacing.FRONT,
                LensFacing.BACK
            ).filter {
                cameraProvider.hasCamera(it.toCameraSelector())
            }

        if (availableCameraLenses.isEmpty()) {
            Log.w(TAG, "No available cameras detected during initialization")
            currentCameraState.update { old ->
                old.copy(
                    isCameraRunning = false,
                    cameraError = CameraError.CameraRemoved
                )
            }
        }

        // verify the initial camera exists
        val settingsWithVerifiedLens =
            if (cameraAppSettings.cameraLensFacing !in availableCameraLenses &&
                availableCameraLenses.isNotEmpty()
            ) {
                cameraAppSettings.copy(cameraLensFacing = availableCameraLenses.first())
            } else {
                cameraAppSettings
            }

        val subModeDescriptors = registeredSubModes.mapValues { (_, reg) ->
            reg.provider.descriptor
        }
        val subModePolicies = registeredSubModes.mapValues { (_, reg) ->
            reg.provider.featurePolicy
        }

        // Build and update the system constraints
        systemConstraints = CameraSystemConstraints(
            availableLenses = availableCameraLenses,
            captureSubModeDescriptors = subModeDescriptors,
            captureSubModePolicies = subModePolicies,
            perLensConstraints = buildMap {
                val availableCameraInfos = cameraProvider.availableCameraInfos
                for (lensFacing in availableCameraLenses) {
                    val selector = lensFacing.toCameraSelector()
                    selector.filter(availableCameraInfos).firstOrNull()?.let { camInfo ->
                        val videoCapabilities = Recorder.getVideoCapabilities(camInfo)
                        val reportedDynamicRanges =
                            videoCapabilities.supportedDynamicRanges
                                .mapNotNull(CXDynamicRange::toSupportedAppDynamicRange)
                                .toSet()
                        // TODO(temcguir): Move this check into the constraints repository
                        //  alongside the cached feature combination checks from the Feature
                        //  Group API adoption, instead of special-casing the capability here.
                        //  See https://github.com/google/jetpack-camera-app/issues/457.
                        // CameraX reports the dynamic ranges from the camera's dynamic range
                        // profiles map, but only enables 10-bit stream combinations when the
                        // camera also advertises the DYNAMIC_RANGE_TEN_BIT capability. Some
                        // devices publish 10-bit profiles without that capability, so binding
                        // an HDR VideoCapture fails even though HLG10 is reported as supported.
                        val supportedDynamicRanges =
                            camInfo.cameraCharacteristics.filterSupportedVideoDynamicRanges(
                                lensFacing = lensFacing,
                                reportedDynamicRanges = reportedDynamicRanges
                            )
                        val supportedVideoQualitiesMap =
                            buildMap {
                                for (dynamicRange in supportedDynamicRanges) {
                                    val supportedVideoQualities =
                                        videoCapabilities.getSupportedQualities(
                                            dynamicRange.toCXDynamicRange()
                                        ).map { it.toVideoQuality() }
                                    put(dynamicRange, supportedVideoQualities)
                                }
                            }
                        val zoomState = camInfo.zoomState.value
                        val supportedZoomRange: Range<Float>? =
                            zoomState?.let { Range(it.minZoomRatio, it.maxZoomRatio) }

                        val supportedStabilizationModes = buildSet {
                            if (camInfo.isPreviewStabilizationSupported) {
                                add(StabilizationMode.ON)
                                add(StabilizationMode.AUTO)
                            }

                            if (camInfo.isVideoStabilizationSupported) {
                                add(StabilizationMode.HIGH_QUALITY)
                            }

                            if (camInfo.isOpticalStabilizationSupported) {
                                add(StabilizationMode.OPTICAL)
                                add(StabilizationMode.AUTO)
                            }

                            add(StabilizationMode.OFF)
                        }

                        val unsupportedStabilizationFpsMap = buildMap {
                            for (stabilizationMode in supportedStabilizationModes) {
                                when (stabilizationMode) {
                                    StabilizationMode.ON -> setOf(TARGET_FPS_15, TARGET_FPS_60)
                                    StabilizationMode.HIGH_QUALITY -> setOf(TARGET_FPS_60)
                                    StabilizationMode.OPTICAL -> emptySet()
                                    else -> null
                                }?.let { put(stabilizationMode, it) }
                            }
                        }

                        val supportedFixedFrameRates =
                            camInfo.filterSupportedFixedFrameRates(FIXED_FRAME_RATES)
                        val supportedImageFormats = camInfo.supportedImageFormats
                        val supportedIlluminants = generateSupportedIlluminants(
                            camInfo,
                            lensFacing,
                            settingsWithVerifiedLens
                        )
                        val supportedFlashModes = generateSupportedFlashModes(supportedIlluminants)

                        val supportedTestPatterns = if (debugSettings.isDebugModeEnabled) {
                            camInfo.availableTestPatterns
                        } else {
                            setOf(TestPattern.Off)
                        }

                        val supportedCaptureSubModes = registeredSubModes.values
                            .filter { (_, provider) ->
                                provider.isSupported(application, cameraProvider, camInfo) &&
                                    cameraFeaturePolicy.isCompatibleWith(provider.featurePolicy)
                            }
                            .map { (key, _) -> key.id }
                            .toSet()

                        val lensDefaultCaptureSubModes = defaultCaptureSubModes
                            .mapNotNull { (captureMode, key) ->
                                key.id.takeIf { it in supportedCaptureSubModes }?.let {
                                    captureMode to it
                                }
                            }
                            .toMap()

                        val supportedImageFormatsBySubMode = buildMap {
                            for (subModeId in supportedCaptureSubModes) {
                                val binding =
                                    registeredSubModes[subModeId]?.provider?.sessionBinding
                                if (binding is CameraSessionBinding.SingleCamera) {
                                    try {
                                        val subModeSelector =
                                            binding.transformCameraSelector(
                                                cameraProvider,
                                                selector
                                            )
                                        val subModeCameraInfo =
                                            cameraProvider.getCameraInfo(subModeSelector)
                                        put(subModeId, subModeCameraInfo.supportedImageFormats)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        Log.w(
                                            TAG,
                                            "Failed to query image formats for sub-mode " +
                                                "$subModeId on $lensFacing",
                                            e
                                        )
                                    }
                                }
                            }
                        }

                        put(
                            lensFacing,
                            CameraConstraints(
                                supportedStabilizationModes = supportedStabilizationModes,
                                supportedFixedFrameRates = supportedFixedFrameRates,
                                supportedDynamicRanges = supportedDynamicRanges,
                                supportedImageFormatsMap = mapOf(
                                    // Only JPEG is supported in single-stream mode (represented by true),
                                    // since single-stream mode uses CameraEffect, which does not support
                                    // Ultra HDR now.
                                    Pair(true, setOf(ImageOutputFormat.JPEG)),
                                    Pair(false, supportedImageFormats)
                                ),
                                supportedEffects = cameraEffectProviders.keys.map { it.id }.toSet(),
                                effectTargetsMap = cameraEffectProviders.map { (key, provider) ->
                                    key.id to provider.get().targets
                                }.toMap(),
                                supportedVideoQualitiesMap = supportedVideoQualitiesMap,
                                supportedIlluminants = supportedIlluminants,
                                supportedFlashModes = supportedFlashModes,
                                supportedZoomRange = supportedZoomRange,
                                unsupportedStabilizationFpsMap = unsupportedStabilizationFpsMap,
                                supportedTestPatterns = supportedTestPatterns,
                                supportedCaptureSubModes = supportedCaptureSubModes,
                                defaultCaptureSubModes = lensDefaultCaptureSubModes,
                                supportedImageFormatsBySubMode = supportedImageFormatsBySubMode,
                                // FilmMaster: manual-control limits.
                                manualControlRanges = camInfo.manualControlRanges()
                            )
                        )
                    }
                }
            }
        )

        _systemConstraints.value = systemConstraints

        currentSettings.value =
            settingsWithVerifiedLens
                .tryApplyDynamicRangeConstraints()
                .tryApplyAspectRatioForExternalCapture(settingsWithVerifiedLens.captureMode)
                .tryApplyImageFormatConstraints()
                .tryApplyFrameRateConstraints()
                .tryApplyStabilizationConstraints()
                .tryApplyFlashModeConstraints()
                .tryApplyCaptureModeConstraints()
                .tryApplyVideoQualityConstraints()
                .tryApplyTestPatternConstraints()
                .tryApplyCaptureSubModeConstraints()
        if (debugSettings.isDebugModeEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            withContext(ioCoroutineContext) {
                val cameraPropertiesJSON =
                    getAllCamerasPropertiesJSONArray(cameraProvider.availableCameraInfos).toString()
                val fileDir = File(application.getExternalFilesDir(null), "Debug")
                fileDir.mkdirs()
                val file = File(
                    fileDir,
                    "JCACameraProperties.json"
                )
                writeFileExternalStorage(file, cameraPropertiesJSON)
                cameraPropertiesJSONCallback.invoke(cameraPropertiesJSON)
                Log.d(
                    TAG,
                    "JCACameraProperties written to ${file.path}. \n" +
                        cameraPropertiesJSON
                )
            }
        }
    }

    private suspend fun generateSupportedIlluminants(
        camInfo: CameraInfo,
        lensFacing: LensFacing,
        cameraAppSettings: CameraAppSettings
    ): Set<Illuminant> {
        return buildSet {
            if (camInfo.hasFlashUnit()) {
                add(Illuminant.FLASH_UNIT)
            }

            if (lensFacing == LensFacing.FRONT) {
                add(Illuminant.SCREEN)
            }

            val llbAvailability =
                camInfo.getLowLightBoostAvailability(application, lowLightBoostAvailabilityChecker)
            if (llbAvailability == LowLightBoostAvailability.AE_MODE_ONLY ||
                (
                    llbAvailability ==
                        LowLightBoostAvailability.AE_MODE_AND_CAMERA_EFFECT &&
                        cameraAppSettings.lowLightBoostPriority ==
                        LowLightBoostPriority.PRIORITIZE_AE_MODE
                    )
            ) {
                add(Illuminant.LOW_LIGHT_BOOST_AE_MODE)
            }
            if (llbAvailability ==
                LowLightBoostAvailability.CAMERA_EFFECT_ONLY ||
                (
                    llbAvailability ==
                        LowLightBoostAvailability.AE_MODE_AND_CAMERA_EFFECT &&
                        cameraAppSettings.lowLightBoostPriority ==
                        LowLightBoostPriority.PRIORITIZE_GOOGLE_PLAY_SERVICES
                    )
            ) {
                add(Illuminant.LOW_LIGHT_BOOST_CAMERA_EFFECT)
            }
        }
    }

    private suspend fun generateSupportedFlashModes(
        supportedIlluminants: Set<Illuminant>
    ): Set<FlashMode> {
        return buildSet {
            add(FlashMode.OFF)
            if ((
                    setOf(
                        Illuminant.FLASH_UNIT,
                        Illuminant.SCREEN
                    ) intersect supportedIlluminants
                    ).isNotEmpty()
            ) {
                add(FlashMode.ON)
                add(FlashMode.AUTO)
            }

            if (Illuminant.LOW_LIGHT_BOOST_AE_MODE in supportedIlluminants ||
                Illuminant.LOW_LIGHT_BOOST_CAMERA_EFFECT in supportedIlluminants
            ) {
                add(FlashMode.LOW_LIGHT_BOOST)
            }
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    override suspend fun runCamera() = coroutineScope {
        Log.d(TAG, "runCamera")

        launch {
            handleLowLightBoostErrors()
        }
        launch {
            handleCaptureSubModeErrors()
        }

        if (!this@CameraXCameraSystem::cameraProvider.isInitialized) {
            Log.e(TAG, "CameraProvider is not initialized; emitting FatalCameraError.")
            currentCameraState.update { old ->
                old.copy(
                    isCameraRunning = false,
                    cameraError = CameraError.FatalCameraError
                )
            }
            rejectStillCaptures()
            kotlinx.coroutines.awaitCancellation()
        }

        if (systemConstraints.availableLenses.isEmpty()) {
            Log.e(TAG, "No available cameras on device; emitting CameraRemoved error.")
            currentCameraState.update { old ->
                old.copy(
                    isCameraRunning = false,
                    cameraError = CameraError.CameraRemoved
                )
            }
            rejectStillCaptures()
            kotlinx.coroutines.awaitCancellation()
        }

        clearCameraError()

        val transientSettings = MutableStateFlow<TransientSessionSettings?>(null)
        currentSettings
            .filterNotNull()
            // FilmMaster: a held video rebinds a flash photo session with its video stream.
            .combine(flashVideoHeld) { settings, videoHeld -> settings to videoHeld }
            // FilmMaster: a filter needs its drawing effect; never swapped mid-recording.
            .combine(liveLook()) { (settings, videoHeld), look ->
                Triple(settings, videoHeld, look)
            }
            .map { (currentCameraSettings, videoHeld, wantsLiveLook) ->
                transientSettings.value = TransientSessionSettings(
                    isAudioEnabled = currentCameraSettings.audioEnabled,
                    deviceRotation = currentCameraSettings.deviceRotation,
                    flashMode = currentCameraSettings.flashMode,
                    primaryLensFacing = currentCameraSettings.cameraLensFacing,
                    zoomRatios = currentCameraSettings.defaultZoomRatios,
                    testPattern = currentCameraSettings.debugSettings.testPattern,
                    // FilmMaster: manual controls.
                    manualControls = currentCameraSettings.manualControls
                )

                val activeSubMode =
                    registeredSubModes[currentCameraSettings.activeCaptureSubModeId]
                val activeSubModeBinding = activeSubMode?.provider?.sessionBinding
                if (activeSubMode != null &&
                    activeSubModeBinding is CameraSessionBinding.Custom
                ) {
                    PerpetualSessionSettings.CustomSession(
                        subModeKey = activeSubMode.key,
                        aspectRatio = currentCameraSettings.aspectRatio,
                        captureMode = currentCameraSettings.captureMode,
                        mirrorMode = currentCameraSettings.mirrorMode
                    )
                } else {
                    val cameraConstraints =
                        systemConstraints.forCurrentLens(currentCameraSettings)
                    if (cameraConstraints == null) {
                        Log.e(
                            TAG,
                            "Could not retrieve constraints for " +
                                "${currentCameraSettings.cameraLensFacing}"
                        )
                        currentCameraState.update { old ->
                            old.copy(
                                isCameraRunning = false,
                                cameraError = CameraError.CameraRemoved
                            )
                        }
                        return@map null
                    }

                    val resolvedStabilizationMode = resolveStabilizationMode(
                        requestedStabilizationMode = currentCameraSettings.stabilizationMode,
                        captureMode = currentCameraSettings.captureMode,
                        targetFrameRate = currentCameraSettings.targetFrameRate,
                        cameraConstraints = cameraConstraints
                    )

                    // FilmMaster: Cinematic Pan in plain Video mode: 60 fps, stabilized, SDR.
                    val cinematicPan = currentCameraSettings.cinematicPan &&
                        activeSubMode == null &&
                        currentCameraSettings.captureMode == CaptureMode.VIDEO_ONLY

                    // FilmMaster: FanCam in plain Video mode: 4K (when the lens has it), SDR.
                    val fanCam = currentCameraSettings.fanCam && !cinematicPan &&
                        activeSubMode == null &&
                        currentCameraSettings.captureMode == CaptureMode.VIDEO_ONLY
                    // FilmMaster: Cinematic Blur in plain Video mode: SDR, with the blur effect.
                    val cinematicBlur = currentCameraSettings.cinematicBlur && !cinematicPan &&
                        !fanCam && activeSubMode == null &&
                        currentCameraSettings.captureMode == CaptureMode.VIDEO_ONLY
                    // FilmMaster: filters in plain Photo and Video, in standard range. The Flat
                    // profile and Cinematic Blur have their own picture.
                    val liveLook = (wantsLiveLook.look || wantsLiveLook.framing &&
                        currentCameraSettings.cameraLensFacing == LensFacing.FRONT) &&
                        activeSubMode == null && !cinematicBlur &&
                        currentCameraSettings.captureMode != CaptureMode.IMAGE_ONLY &&
                        !currentCameraSettings.manualControls.flatProfile
                    val fanCam4k = fanCam && cameraConstraints.supportedVideoQualitiesMap[
                        DynamicRange.SDR
                    ]?.contains(VideoQuality.UHD) == true

                    val activeCameraEffect = cameraEffectProviders.keys.firstOrNull {
                        it.id == currentCameraSettings.selectedCameraEffect
                    }

                    PerpetualSessionSettings.SingleCamera(
                        aspectRatio = currentCameraSettings.aspectRatio,
                        captureMode = currentCameraSettings.captureMode,
                        activeCameraEffect = activeCameraEffect,
                        targetFrameRate = if (cinematicPan) {
                            CINEMATIC_PAN_FPS
                        } else {
                            currentCameraSettings.targetFrameRate
                        },
                        // FilmMaster: JCA turns stabilization off at 60 fps in general; this
                        // phone keeps preview stabilization at 60 fps.
                        stabilizationMode = if (cinematicPan &&
                            StabilizationMode.ON in cameraConstraints.supportedStabilizationModes
                        ) {
                            StabilizationMode.ON
                        } else {
                            resolvedStabilizationMode
                        },
                        dynamicRange = if (cinematicPan || fanCam || cinematicBlur || liveLook) {
                            DynamicRange.SDR
                        } else {
                            currentCameraSettings.dynamicRange
                        },
                        videoQuality = if (fanCam4k) {
                            VideoQuality.UHD
                        } else {
                            currentCameraSettings.videoQuality
                        },
                        mirrorMode = currentCameraSettings.mirrorMode,
                        imageFormat = currentCameraSettings.imageFormat,
                        lowLightBoostPriority = currentCameraSettings.lowLightBoostPriority,
                        activeCaptureSubMode = activeSubMode?.key,
                        // FilmMaster: Pro capture choices apply in plain Photo and Video.
                        proCapture = if (activeSubMode == null) {
                            currentCameraSettings.proCapture
                        } else {
                            ProCaptureOptions()
                        },
                        // FilmMaster: the back flash fires only without the video stream.
                        photoOnlyForFlash = currentCameraSettings.flashNeedsPhotoOnly() &&
                            !videoHeld,
                        // FilmMaster: Slow Motion records through a high-speed session.
                        highSpeedFps = currentCameraSettings.slowMotionFps.takeIf {
                            activeSubMode?.key?.id == SLOW_MOTION_SUB_MODE_ID
                        },
                        // FilmMaster: Time Lapse records from frame analysis.
                        timeLapseStyle = currentCameraSettings.timeLapseStyle.takeIf {
                            activeSubMode?.key?.id == TIME_LAPSE_SUB_MODE_ID
                        },
                        motion = activeSubMode?.key?.id == MOTION_SUB_MODE_ID,
                        panorama = activeSubMode?.key?.id == PANORAMA_SUB_MODE_ID,
                        portrait = activeSubMode?.key?.id == PORTRAIT_SUB_MODE_ID,
                        cinematicPan = cinematicPan,
                        fanCam = fanCam,
                        cinematicBlur = cinematicBlur,
                        singleTake = currentCameraSettings.singleTake && !cinematicPan &&
                            !fanCam && !cinematicBlur && activeSubMode == null &&
                            currentCameraSettings.captureMode == CaptureMode.VIDEO_ONLY,
                        liveLook = liveLook,
                        selfieFraming = liveLook && wantsLiveLook.framing &&
                            currentCameraSettings.cameraLensFacing == LensFacing.FRONT
                    )
                }
            }
            .distinctUntilChanged()
            // collectLatest cancels the running session as soon as new settings arrive, and
            // stopping the camera aborts any still capture in flight. Wait for in-flight captures
            // to finish first; captures requested meanwhile wait for the new session.
            .map { sessionSettings -> sessionSettings to imageCaptureGate.closeAndAwaitIdle() }
            .collectLatest { (sessionSettings, restart) ->
                if (sessionSettings == null) {
                    // No session can start with these settings. Fail still captures right away
                    // instead of leaving them to wait for one.
                    imageCaptureGate.open(restart, null)
                    kotlinx.coroutines.awaitCancellation()
                }
                coroutineScope {
                    with(
                        CameraSessionContext(
                            context = application,
                            cameraProvider = cameraProvider,
                            backgroundContext = defaultCoroutineContext,
                            screenFlashEvents = screenFlashEvents,
                            filePathGenerator = filePathGenerator,
                            focusMeteringEvents = focusMeteringEvents,
                            videoCaptureControlEvents = videoCaptureControlEvents,
                            currentCameraState = currentCameraState,
                            surfaceRequests = _surfaceRequest,
                            transientSettings = transientSettings,
                            lowLightBoostEffectProvider = lowLightBoostEffectProvider,
                            cameraEffectProviders = cameraEffectProviders,
                            captureSubModeProviders = subModeProviderMap,
                            sessionSettings = sessionSettings,
                            perLensConstraints = systemConstraints.perLensConstraints,
                            maxInFlightCaptures = maxInFlightCaptures
                        )
                    ) {
                        try {
                            when (sessionSettings) {
                                is PerpetualSessionSettings.SingleCamera -> runSingleCameraSession(
                                    sessionSettings,
                                    awaitCapturesBeforeRestart =
                                    imageCaptureGate::closeAndAwaitIdle,
                                    onImageCaptureBound = { rebind, imageCapture, lensFacing ->
                                        imageCaptureGate.open(
                                            rebind,
                                            imageCapture?.let {
                                                BoundImageCapture(
                                                    useCase = it,
                                                    isMirrored = sessionSettings.mirrorMode
                                                        .appliesTo(lensFacing)
                                                )
                                            }
                                        )
                                    }
                                )

                                is PerpetualSessionSettings.CustomSession -> {
                                    val provider =
                                        captureSubModeProviders[sessionSettings.subModeKey]
                                    val runner = requireNotNull(
                                        provider?.sessionBinding as? CameraSessionBinding.Custom
                                    ) {
                                        "Custom session runner missing for sub-mode: " +
                                            "${sessionSettings.subModeKey}"
                                    }
                                    currentCameraState.update { old ->
                                        old.copy(
                                            maxInFlightCaptures = minOf(
                                                maxInFlightCaptures,
                                                provider.maxInFlightCaptures
                                            )
                                        )
                                    }
                                    // Custom sessions don't bind an ImageCapture use case.
                                    imageCaptureGate.open(restart, null)
                                    runner.runSession(this)
                                }
                            }
                        } finally {
                            // TODO(tm): This shouldn't be necessary. Cancellation of the
                            //  coroutineScope by collectLatest should cause this to
                            //  occur naturally.
                            cameraProvider.unbindAll()
                        }
                    }
                }
            }
    }

    /**
     * Makes still captures fail right away, for when the camera cannot start. Otherwise they would
     * wait for a camera session that never binds. This lasts until the calling coroutine completes
     * or the camera session restarts.
     */
    private suspend fun rejectStillCaptures() {
        imageCaptureGate.open(imageCaptureGate.closeAndAwaitIdle(), null)
    }

    override fun clearCameraError() {
        currentCameraState.update { old ->
            old.copy(cameraError = null)
        }
    }

    override suspend fun takePicture(onCaptureStarted: (() -> Unit)) {
        imageCaptureGate.withCapture { bound ->
            try {
                val imageProxy = bound.useCase.takePicture(onCaptureStarted)
                Log.d(TAG, "onCaptureSuccess")
                imageProxy.close()
            } catch (exception: Exception) {
                Log.d(TAG, "takePicture onError: $exception")
                throw exception
            }
        }
    }

    // TODO(b/319733374): Return bitmap for external mediastore capture without URI
    @SuppressLint("RestrictedApi") // FilmMaster: OutputFileResults is made here.
    override suspend fun takePicture(
        contentResolver: ContentResolver,
        saveLocation: SaveLocation,
        location: Location?,
        onCaptureStarted: (() -> Unit)
    ): ImageCapture.OutputFileResults = if (
        // FilmMaster: Motion mode builds its photo from a few seconds of frames.
        currentSettings.value?.activeCaptureSubModeId == MOTION_SUB_MODE_ID &&
        saveLocation is SaveLocation.Default
    ) {
        val saved = Motion.takePhoto(contentResolver, filePathGenerator, onCaptureStarted)
        ImageCapture.OutputFileResults(FilmMasterPhoto.process(contentResolver, saved)).also {
            Log.d(TAG, "Saved image to ${it.savedUri}")
        }
    } else if (
        // FilmMaster: Panorama mode stitches its photo from a sweep.
        currentSettings.value?.activeCaptureSubModeId == PANORAMA_SUB_MODE_ID &&
        saveLocation is SaveLocation.Default
    ) {
        val saved = Panorama.takePhoto(contentResolver, filePathGenerator, onCaptureStarted)
        ImageCapture.OutputFileResults(saved).also { Log.d(TAG, "Saved image to ${it.savedUri}") }
    } else {
        takeStillPicture(contentResolver, saveLocation, location, onCaptureStarted)
    }

    @SuppressLint("RestrictedApi")
    private suspend fun takeStillPicture(
        contentResolver: ContentResolver,
        saveLocation: SaveLocation,
        location: Location?,
        onCaptureStarted: (() -> Unit)
    ): ImageCapture.OutputFileResults {
        // FilmMaster: a mode change made while this photo is taken shows in currentSettings at
        // once, so what the photo needs is read when the capture starts and kept in here.
        val shot = imageCaptureGate.withCapture { bound ->
            val metadata = ImageCapture.Metadata().apply {
                this.location = location?.takeIfInBounds()
                isReversedHorizontal = bound.isMirrored
            }
            val settings = currentSettings.value
            // FilmMaster: the filter and stickers on screen when the shutter was pressed (plain
            // Photo mode). Group shots cut faces out of several photos, so they get no stickers.
            val plainPhoto = settings?.captureMode == CaptureMode.STANDARD &&
                settings.activeCaptureSubModeId == CaptureSubModeId.DEFAULT
            val group = Group.shot.value.takeIf {
                plainPhoto && saveLocation is SaveLocation.Default
            } ?: GroupShot.OFF
            val filter = LiveLook.photoFilter().takeIf { plainPhoto }
            // FilmMaster: Selfie Framing's crop when the shutter was pressed.
            val framing = SelfieFraming.current?.takeIf {
                plainPhoto && !it.isFull && settings?.cameraLensFacing == LensFacing.FRONT
            }
            val stickers = LiveLook.photoStickers().takeIf {
                plainPhoto && Group.shot.value == GroupShot.OFF
            }
            // FilmMaster: Portrait mode finishes each photo with the blur.
            val portrait = Portrait.settings.value.takeIf {
                settings?.activeCaptureSubModeId == PORTRAIT_SUB_MODE_ID
            }
            // FilmMaster: Widescreen mode keeps a 65:24 strip.
            val widescreen = Widescreen.framing.value.takeIf {
                settings?.activeCaptureSubModeId == WIDESCREEN_SUB_MODE_ID
            }
            // FilmMaster: how far this photo is stretched past its lens, for AI Zoom.
            val stretch = settings?.cameraLensFacing?.let { facing ->
                AiZoom.stretch(
                    currentCameraState.value.zoomRatios[facing] ?: 1f,
                    front = facing == LensFacing.FRONT
                )
            } ?: 1f
            // FilmMaster: the JPEG's name, reused for a RAW photo's DNG.
            var jpegFileName: String? = null
            // FilmMaster: Motion Photos marks the shutter press, to cut the clip around it.
            val motionShutter =
                if (saveLocation is SaveLocation.Default) MotionPhoto.shutter() else null
            val (outputFileOptions, closeable) = when (saveLocation) {
                is SaveLocation.Default -> {
                    val filename = filePathGenerator.generateImageFilename()
                    jpegFileName = filename
                    val contentValues = ContentValues()
                    contentValues.put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    contentValues.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    val relativePath = filePathGenerator.relativeImageOutputPath
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { // Android 10+
                        contentValues.put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            relativePath
                        )
                    }
                    val options = OutputFileOptions.Builder(
                        contentResolver,
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        contentValues
                    )
                        .setMetadata(metadata)
                        .build()
                    options to null
                }

                is SaveLocation.Explicit -> {
                    try {
                        val imageCaptureUri = saveLocation.locationUri
                        val outputStream = contentResolver.openOutputStream(imageCaptureUri)
                            ?: throw RuntimeException("Provider recently crashed.")
                        val options = OutputFileOptions.Builder(outputStream)
                            .setMetadata(metadata)
                            .build()
                        options to outputStream
                    } catch (e: FileNotFoundException) {
                        Log.d(TAG, "takePicture onError: $e")
                        throw e
                    }
                }

                is SaveLocation.Cache -> {
                    // 1. Get the app's cache directory
                    val cacheDir = saveLocation.cacheDir?.toFile() ?: application.cacheDir

                    // 2. Create a unique temporary file
                    val tempFile = File.createTempFile(
                        "JCA_IMG_CAPTURE_TEMP_",
                        ".jpg", // Use .jpg to support Ultra HDR
                        cacheDir
                    )
                    Log.d(TAG, "cached image location: ${tempFile.absolutePath}")

                    // 3. Build OutputFileOptions directly with the File object
                    val options = OutputFileOptions.Builder(tempFile)
                        .setMetadata(metadata)
                        .build()

                    // 4. Return options. Since CameraX manages the stream, we return null for the 'closeable'.
                    options to null
                }
            }

            val results = try {
                // FilmMaster: let the camera settle after a held video, or the flash locks it up.
                if (settings?.flashNeedsPhotoOnly() == true) {
                    delay(flashReadyAt - SystemClock.elapsedRealtime())
                }
                // FilmMaster: Pro mode with RAW on also saves a DNG.
                if (bound.useCase.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG &&
                    saveLocation is SaveLocation.Default
                ) {
                    FilmMasterRaw.takePicture(
                        bound.useCase,
                        contentResolver,
                        filePathGenerator.relativeImageOutputPath,
                        jpegFileName ?: filePathGenerator.generateImageFilename(),
                        outputFileOptions,
                        onCaptureStarted,
                        frames = RawStack.frames.value,
                        cacheDir = application.cacheDir
                    )
                } else {
                    bound.useCase.takePicture(
                        outputFileOptions,
                        onCaptureStarted
                    )
                }
            } finally {
                closeable?.close()
            }
            // FilmMaster: Best Take's few quick frames right after the photo, kept in memory.
            val extraFrames = mutableListOf<FrameJpeg>()
            if (group == GroupShot.BEST_TAKE && results.savedUri != null) {
                repeat(BEST_TAKE_EXTRA_FRAMES) {
                    bound.useCase.captureToMemory()?.let { extraFrames += it }
                }
            }
            StillShot(
                results = results,
                plainPhoto = plainPhoto,
                group = group,
                extraFrames = extraFrames,
                filter = filter,
                stickers = stickers,
                framing = framing,
                portrait = portrait,
                widescreen = widescreen,
                stretch = stretch,
                motionShutter = motionShutter
            )
        }
        // Post-process after the capture has ended, so that a pending session restart doesn't
        // wait for post-processing.
        val outputFileResults = finishStill(contentResolver, saveLocation, shot)
        outputFileResults.savedUri?.let {
            for ((key, value) in imagePostProcessors) {
                value.get().postProcessImage(it)
                Log.d(TAG, "Post processed image with $key")
            }
            Log.d(TAG, "Saved image to $it")
        }
        return outputFileResults
    }

    /** FilmMaster: a photo just taken, with what was chosen when its shutter was pressed. */
    private class StillShot(
        val results: ImageCapture.OutputFileResults,
        val plainPhoto: Boolean,
        val group: GroupShot,
        val extraFrames: List<FrameJpeg>,
        val filter: ActiveFilter?,
        val stickers: PhotoStickers?,
        val framing: Framing?,
        val portrait: PortraitSettings?,
        val widescreen: WidescreenFraming?,
        val stretch: Float,
        val motionShutter: Long?
    )

    /**
     * FilmMaster: everything done to a photo once the camera is finished with it: the stamp, HEIF,
     * Portrait's blur, filters, group shots, AI Zoom and Motion Photos.
     */
    @SuppressLint("RestrictedApi")
    private suspend fun finishStill(
        contentResolver: ContentResolver,
        saveLocation: SaveLocation,
        shot: StillShot
    ): ImageCapture.OutputFileResults {
        val saved = shot.results.savedUri
        if (saveLocation !is SaveLocation.Default || saved == null) {
            shot.motionShutter?.let { MotionPhoto.cancel(it) }
            return shot.results
        }
        val uri = FilmMasterPhoto.process(
            contentResolver,
            saved,
            portrait = shot.portrait,
            filter = shot.filter,
            stickers = shot.stickers,
            framing = shot.framing,
            widescreen = shot.widescreen
        )
        // FilmMaster: Best Take and Add Me (Camera Tools > Group) in Photo mode.
        when (shot.group) {
            GroupShot.BEST_TAKE -> groupScope.launch {
                BestTake.merge(contentResolver, uri, shot.extraFrames, shot.filter)
            }
            GroupShot.ADD_ME -> groupScope.launch { AddMe.onPhoto(contentResolver, uri) }
            GroupShot.OFF -> {}
        }
        // FilmMaster: Multiple Exposure layers each photo onto the ones before.
        if (shot.plainPhoto && MultiExposure.blend.value != ExposureBlend.OFF) {
            groupScope.launch { MultiExposure.onPhoto(contentResolver, uri) }
        }
        // FilmMaster: AI Zoom's sharper copy, made in the background. The photo is read now,
        // before Motion Photos adds its clip to it.
        if (shot.plainPhoto && AiZoom.helps(shot.stretch)) {
            withContext(Dispatchers.IO) { readPhoto(contentResolver, uri) }?.let { photo ->
                groupScope.launch {
                    AiZoom.enhance(application, contentResolver, photo, shot.stretch)
                }
            }
        }
        // FilmMaster: the motion clip is joined to the saved photo in the background.
        shot.motionShutter?.let { MotionPhoto.finishLater(contentResolver, uri, it) }
        return ImageCapture.OutputFileResults(uri)
    }

    override suspend fun startVideoRecording(
        saveLocation: SaveLocation,
        location: Location?,
        onVideoRecord: (OnVideoRecordEvent) -> Unit
    ) {
        // FilmMaster: a flash photo session has no video stream, so a held video binds the
        // camera again with one, and goes back to photo only once the video is saved.
        val needsVideoStream = currentSettings.value?.flashNeedsPhotoOnly() == true
        if (needsVideoStream) flashVideoHeld.value = true
        val onEvent: (OnVideoRecordEvent) -> Unit = if (needsVideoStream) {
            { event ->
                onVideoRecord(event)
                if (event is OnVideoRecordEvent.OnVideoRecorded ||
                    event is OnVideoRecordEvent.OnVideoRecordError
                ) {
                    flashReadyAt = SystemClock.elapsedRealtime() + FLASH_SETTLE_MILLIS
                    flashVideoHeld.value = false
                }
            }
        } else {
            onVideoRecord
        }
        try {
            videoCaptureControlEvents.send(
                VideoCaptureControlEvent.StartRecordingEvent(
                    saveLocation = saveLocation,
                    maxVideoDuration = currentSettings.value?.maxVideoDurationMillis
                        ?: UNLIMITED_VIDEO_DURATION,
                    location = location?.takeIfInBounds(),
                    onVideoRecord = onEvent
                )
            )
        } catch (e: Exception) {
            if (needsVideoStream) flashVideoHeld.value = false
            throw e
        }
    }

    /**
     * FilmMaster: in Photo mode (photo and video bound together) the camera runs a video session,
     * where CameraX fakes the back flash with a short torch that doesn't light the photo. With the
     * back flash on or auto, Photo mode binds only the photo stream so the real flash fires.
     */
    private fun CameraAppSettings.flashNeedsPhotoOnly(): Boolean =
        captureMode == CaptureMode.STANDARD &&
            cameraLensFacing == LensFacing.BACK &&
            (flashMode == FlashMode.ON || flashMode == FlashMode.AUTO) &&
            registeredSubModes[activeCaptureSubModeId] == null

    override suspend fun pauseVideoRecording() {
        videoCaptureControlEvents.send(VideoCaptureControlEvent.PauseRecordingEvent)
    }

    override suspend fun resumeVideoRecording() {
        videoCaptureControlEvents.send(VideoCaptureControlEvent.ResumeRecordingEvent)
    }

    override suspend fun stopVideoRecording() {
        videoCaptureControlEvents.send(VideoCaptureControlEvent.StopRecordingEvent)
    }

    override fun changeZoomRatio(newZoomState: CameraZoomRatio) {
        currentSettings.update { old ->
            old?.tryApplyNewZoomRatio(newZoomState) ?: old
        }
    }

    // FilmMaster: manual controls.
    override fun setManualControls(controls: ManualControls) {
        currentSettings.update { old -> old?.copy(manualControls = controls) }
    }

    // FilmMaster: Pro mode's RAW and lens lock; changing them binds the camera again.
    override fun setProCapture(options: ProCaptureOptions) {
        currentSettings.update { old -> old?.copy(proCapture = options) }
    }

    // FilmMaster: Slow Motion's speed; changing it binds the camera again.
    override fun setSlowMotionFps(fps: Int) {
        currentSettings.update { old -> old?.copy(slowMotionFps = fps) }
    }

    // FilmMaster: Time Lapse's speed; read when a recording starts, so no new binding.
    override fun setTimeLapseSpeed(speed: Int) {
        TimeLapse.selectSpeed(speed)
        currentSettings.update { old -> old?.copy(timeLapseSpeed = speed) }
    }

    /** FilmMaster: what the drawing effect is wanted for. */
    private data class LookWants(val look: Boolean = false, val framing: Boolean = false)

    /** FilmMaster: [LookWants], held as they were while a recording runs. */
    private fun liveLook(): Flow<LookWants> = combine(
        combine(LiveLook.wanted, SelfieFraming.wanted) { look, framing -> LookWants(look, framing) },
        currentCameraState.map { it.videoRecordingState is VideoRecordingState.Inactive }
            .distinctUntilChanged()
            .onEach { idle -> StampLayer.recording = !idle }
    ) { wanted, idle -> wanted to idle }
        .scan(LookWants()) { shown, (wanted, idle) -> if (idle) wanted else shown }
        .distinctUntilChanged()

    // FilmMaster: Time Lapse's style; Night and Star Trails bind a 4K frame stream.
    override fun setTimeLapseStyle(style: TimeLapseStyle) {
        currentSettings.update { old -> old?.copy(timeLapseStyle = style) }
    }

    // FilmMaster: Cinematic Pan; binds the camera again at 60 fps.
    override fun setCinematicPan(on: Boolean) {
        currentSettings.update { old ->
            old?.copy(cinematicPan = on, fanCam = false, cinematicBlur = false, singleTake = false)
        }
    }

    // FilmMaster: FanCam; binds the camera again in 4K standard range.
    override fun setFanCam(on: Boolean) {
        currentSettings.update { old ->
            old?.copy(fanCam = on, cinematicPan = false, cinematicBlur = false, singleTake = false)
        }
    }

    // FilmMaster: Single Take; recordings stop at 10 s and the best stills are saved.
    override fun setSingleTake(on: Boolean) {
        currentSettings.update { old ->
            old?.copy(singleTake = on, cinematicPan = false, fanCam = false, cinematicBlur = false)
        }
    }

    // FilmMaster: Cinematic Blur; binds the camera again with the blur effect.
    override fun setCinematicBlur(on: Boolean) {
        currentSettings.update { old ->
            old?.copy(cinematicBlur = on, cinematicPan = false, fanCam = false, singleTake = false)
        }
    }

    // FilmMaster: Night and Star Trails shutter; read when a recording starts.
    override fun setNightShutter(millis: Int) {
        TimeLapse.selectShutter(millis)
        currentSettings.update { old -> old?.copy(nightShutterMillis = millis) }
    }

    override fun setTestPattern(newTestPattern: TestPattern) {
        currentSettings.update { old ->
            old?.copy(debugSettings = old.debugSettings.copy(testPattern = newTestPattern)) ?: old
        }
    }

    // Sets the camera to the designated lensFacing direction
    override suspend fun setLensFacing(lensFacing: LensFacing) {
        // TODO: Handle lens flipping during recording when only one lens supports HDR.
        // We should define the expected behavior (e.g., disable flip button, stop recording with error,
        // or fallback to SDR mid-recording if supported by CameraX).
        currentSettings.update { old ->
            if (systemConstraints.availableLenses.contains(lensFacing)) {
                // The active sub-mode is kept, so that if it is also supported on the new lens,
                // tryApplyCaptureSubModeConstraints continues it and keeps its override record.
                old?.copy(cameraLensFacing = lensFacing)
                    ?.tryApplyDynamicRangeConstraints()
                    ?.tryApplyImageFormatConstraints()
                    ?.tryApplyFlashModeConstraints()
                    ?.tryApplyCaptureModeConstraints()
                    ?.tryApplyTestPatternConstraints()
                    ?.tryApplyCaptureSubModeConstraints()
            } else {
                old
            }
        }
    }

    /**
     * Applies an appropriate Capture Mode for given settings, if necessary
     *
     * Should be applied whenever
     * [tryApplyImageFormatConstraints] or
     * [tryApplyDynamicRangeConstraints] would be called
     *
     * @param defaultCaptureMode if multiple capture modes are supported by the device, this capture
     * mode will be applied. If left null, it will not change the current capture mode.
     */
    private fun CameraAppSettings.tryApplyCaptureModeConstraints(
        defaultCaptureMode: CaptureMode? = null
    ): CameraAppSettings {
        Log.d(TAG, "applying capture mode constraints")
        return systemConstraints.perLensConstraints[cameraLensFacing]?.let {
            val newCaptureMode = defaultCaptureMode ?: return this

            Log.d(TAG, "new capture mode $newCaptureMode")
            this@tryApplyCaptureModeConstraints.copy(
                captureMode = newCaptureMode
            ).tryApplyAspectRatioForExternalCapture(newCaptureMode)
        } ?: this
    }

    private fun CameraAppSettings.tryApplyNewZoomRatio(
        newZoomState: CameraZoomRatio
    ): CameraAppSettings {
        val lensFacing = when (newZoomState.changeType.lensToZoom) {
            LensToZoom.PRIMARY -> cameraLensFacing

            LensToZoom.SECONDARY -> {
                cameraLensFacing.flip()
            }
        }
        // no-op if lens doesn't exist
        if (systemConstraints.perLensConstraints[lensFacing] == null) {
            return this
        }

        return systemConstraints.perLensConstraints[lensFacing]?.let { constraints ->
            val newZoomRatio = constraints.supportedZoomRange?.let { zoomRatioRange ->
                when (val change = newZoomState.changeType) {
                    is ZoomStrategy.Absolute -> change.value
                    is ZoomStrategy.Scale -> (
                        this.defaultZoomRatios
                            [lensFacing]
                            ?: 1.0f
                        ) *
                        change.value

                    is ZoomStrategy.Increment -> {
                        (this.defaultZoomRatios[lensFacing] ?: 1.0f) + change.value
                    }
                }.coerceIn(zoomRatioRange.lower, zoomRatioRange.upper)
            } ?: 1f
            this@tryApplyNewZoomRatio
                .copy(
                    defaultZoomRatios = this.defaultZoomRatios.toMutableMap().apply {
                        put(lensFacing, newZoomRatio)
                    }
                )
        } ?: this
    }

    private fun CameraAppSettings.tryApplyDynamicRangeConstraints(): CameraAppSettings =
        systemConstraints.perLensConstraints[cameraLensFacing]?.let { constraints ->
            with(constraints.supportedDynamicRanges) {
                val newDynamicRange = if (contains(dynamicRange) &&
                    flashMode != FlashMode.LOW_LIGHT_BOOST &&
                    captureMode != CaptureMode.STANDARD
                ) {
                    dynamicRange
                } else {
                    // TODO: Consider preserving user preference for HDR instead of permanently
                    //  resetting to SDR here when switching lenses.
                    DynamicRange.SDR
                }

                this@tryApplyDynamicRangeConstraints.copy(
                    dynamicRange = newDynamicRange
                )
            }
        } ?: this

    private fun CameraAppSettings.tryApplyAspectRatioForExternalCapture(
        captureMode: CaptureMode
    ): CameraAppSettings = when (captureMode) {
        CaptureMode.STANDARD -> this
        CaptureMode.IMAGE_ONLY ->
            // TODO: Consider preserving user preference or initial CameraFeaturePolicy aspect ratio
            //  when switching back from VIDEO_ONLY mode instead of hardcoding 3:4.
            this.copy(aspectRatio = AspectRatio.THREE_FOUR)

        CaptureMode.VIDEO_ONLY ->
            this.copy(aspectRatio = AspectRatio.NINE_SIXTEEN)
    }

    private fun CameraAppSettings.affectsImageCapture(): Boolean {
        val activeEffectTargets = systemConstraints.perLensConstraints[cameraLensFacing]
            ?.effectTargetsMap?.get(selectedCameraEffect) ?: emptySet()
        return activeEffectTargets.contains(CameraEffectTarget.IMAGE_CAPTURE)
    }

    private fun CameraAppSettings.tryApplyImageFormatConstraints(): CameraAppSettings =
        systemConstraints.perLensConstraints[cameraLensFacing]?.let { constraints ->
            with(
                constraints.supportedImageFormatsFor(
                    activeCaptureSubModeId,
                    affectsImageCapture()
                )
            ) {
                // Prioritize Low Light Boost over Ultra HDR to maintain consistency with
                // Video HDR / Low Light Boost conflict resolution.
                val newImageFormat = if (this != null && contains(imageFormat) &&
                    captureMode != CaptureMode.STANDARD &&
                    flashMode != FlashMode.LOW_LIGHT_BOOST
                ) {
                    imageFormat
                } else {
                    // TODO: Consider preserving user preference for HDR instead of permanently resetting to JPEG here when switching lenses.
                    ImageOutputFormat.JPEG
                }

                this@tryApplyImageFormatConstraints.copy(
                    imageFormat = newImageFormat
                )
            }
        } ?: this

    private fun CameraAppSettings.tryApplyFrameRateConstraints(): CameraAppSettings =
        systemConstraints.perLensConstraints[cameraLensFacing]?.let { constraints ->
            with(constraints.supportedFixedFrameRates) {
                val newTargetFrameRate = if (contains(targetFrameRate)) {
                    targetFrameRate
                } else {
                    TARGET_FPS_AUTO
                }

                this@tryApplyFrameRateConstraints.copy(
                    targetFrameRate = newTargetFrameRate
                )
            }
        } ?: this

    private fun CameraAppSettings.tryApplyStabilizationConstraints(): CameraAppSettings =
        systemConstraints.perLensConstraints[cameraLensFacing]?.let { constraints ->
            with(constraints) {
                val newStabilizationMode = if (stabilizationMode != StabilizationMode.AUTO &&
                    stabilizationMode in constraints.supportedStabilizationModes &&
                    targetFrameRate !in stabilizationMode.unsupportedFpsSet
                ) {
                    stabilizationMode
                } else {
                    StabilizationMode.AUTO
                }

                this@tryApplyStabilizationConstraints.copy(
                    stabilizationMode = newStabilizationMode
                )
            }
        } ?: this

    private fun CameraAppSettings.tryApplyVideoQualityConstraints(): CameraAppSettings =
        systemConstraints.perLensConstraints[cameraLensFacing]?.let { constraints ->
            with(constraints.supportedVideoQualitiesMap) {
                val newVideoQuality = get(dynamicRange).let {
                    if (it == null) {
                        VideoQuality.UNSPECIFIED
                    } else if (it.contains(videoQuality)) {
                        videoQuality
                    } else {
                        VideoQuality.UNSPECIFIED
                    }
                }

                this@tryApplyVideoQualityConstraints.copy(
                    videoQuality = newVideoQuality
                )
            }
        } ?: this

    private fun CameraAppSettings.tryApplyFlashModeConstraints(): CameraAppSettings =
        systemConstraints.perLensConstraints[cameraLensFacing]?.let { constraints ->
            with(constraints.supportedFlashModes) {
                val newFlashMode = if (contains(flashMode)) {
                    flashMode
                } else {
                    FlashMode.OFF
                }

                this@tryApplyFlashModeConstraints.copy(
                    flashMode = newFlashMode
                )
            }
        } ?: this

    private fun CameraAppSettings.tryApplyTestPatternConstraints(): CameraAppSettings =
        systemConstraints.perLensConstraints[cameraLensFacing]?.let { constraints ->
            if (debugSettings.testPattern in constraints.supportedTestPatterns) {
                this
            } else {
                copy(debugSettings = debugSettings.copy(testPattern = TestPattern.Off))
            }
        } ?: this

    /**
     * Keeps [CameraAppSettings.captureSubModeId] only if that sub-mode is supported and compatible
     * with these settings, resolves the effective provider (including any per-lens default override
     * for [CameraAppSettings.captureMode]), and enforces its [CaptureSubModeProvider.featurePolicy]
     * intersected with the host application's [CameraFeaturePolicy].
     *
     * The values replaced by the policy are recorded in [CameraAppSettings.captureSubModeOverrides]
     * when a sub-mode becomes active, and are restored when it ends (see [PolicyOverrides]).
     *
     * This has no side effects, so it is safe to call from `MutableStateFlow.update`, which may
     * run its function more than once.
     */
    private fun CameraAppSettings.tryApplyCaptureSubModeConstraints(): CameraAppSettings {
        val requestedSubModeId = if (captureSubModeId != CaptureSubModeId.DEFAULT) {
            captureSubModeId
        } else {
            defaultCaptureSubModeIdForLens()
        }

        // The override record belongs to activeCaptureSubModeId, which is set together with it.
        val isContinuingSameProvider = captureSubModeOverrides != null &&
            activeCaptureSubModeId == requestedSubModeId &&
            resolveCaptureSubModeProvider(requestedSubModeId) != null

        val baseSettings = if (isContinuingSameProvider) {
            this
        } else {
            // The sub-mode that replaced these values has ended. Restore them before evaluating the
            // next provider. They are checked against the current lens below, after the next
            // provider's policy (if any) applies, so that a value the next provider replaces again
            // can't reset settings that depend on it.
            withRestoredCaptureSubModeOverrides()
        }

        val explicitProvider = if (baseSettings.captureSubModeId != CaptureSubModeId.DEFAULT) {
            baseSettings.resolveCaptureSubModeProvider(baseSettings.captureSubModeId)
        } else {
            null
        }
        val selectedSlotId = if (explicitProvider != null) {
            baseSettings.captureSubModeId
        } else {
            CaptureSubModeId.DEFAULT
        }
        val settings = if (baseSettings.captureSubModeId == selectedSlotId) {
            baseSettings
        } else {
            baseSettings.copy(captureSubModeId = selectedSlotId)
        }

        val resolvedProvider = explicitProvider
            ?: settings.resolveCaptureSubModeProvider(settings.defaultCaptureSubModeIdForLens())
        val resolvedSubModeId = resolvedProvider?.descriptor?.id ?: CaptureSubModeId.DEFAULT

        if (resolvedProvider == null) {
            val defaultSettings = settings.copy(
                captureSubModeId = CaptureSubModeId.DEFAULT,
                activeCaptureSubModeId = CaptureSubModeId.DEFAULT
            )
            return if (captureSubModeOverrides != null) {
                defaultSettings.tryApplyCaptureSubModeChangeConstraints(previous = this)
            } else {
                defaultSettings.tryApplyImageFormatConstraints()
            }
        }

        // Enforce the sub-mode's policy within the host application's policy.
        val policy = cameraFeaturePolicy.intersect(resolvedProvider.featurePolicy)
        val enforced = policy.enforceRestrictions(settings)
            .copy(activeCaptureSubModeId = resolvedSubModeId)
            .tryApplyCaptureSubModeChangeConstraints(
                previous = this,
                checkFrameRate = policy.targetFrameRate != null,
                checkStabilization = policy.stabilizationMode != null
            )

        return enforced.copy(
            // Keep the record from when a continuing sub-mode became active.
            captureSubModeOverrides = settings.captureSubModeOverrides
                ?: PolicyOverrides(beforeEnforcement = settings, afterEnforcement = enforced)
        )
    }

    /**
     * Restores the values recorded in [CameraAppSettings.captureSubModeOverrides], clears the
     * record, and checks the restored values against the current lens. Returns these settings
     * unchanged if there is no record.
     */
    private fun CameraAppSettings.restoreCaptureSubModeOverrides(): CameraAppSettings =
        if (captureSubModeOverrides == null) {
            this
        } else {
            withRestoredCaptureSubModeOverrides()
                .tryApplyCaptureSubModeChangeConstraints(previous = this)
        }

    /**
     * Restores the values recorded in [CameraAppSettings.captureSubModeOverrides] and clears the
     * record, without checking the restored values against the current lens. Returns these settings
     * unchanged if there is no record.
     */
    private fun CameraAppSettings.withRestoredCaptureSubModeOverrides(): CameraAppSettings {
        val overrides = captureSubModeOverrides ?: return this
        return overrides.restore(
            copy(
                activeCaptureSubModeId = CaptureSubModeId.DEFAULT,
                captureSubModeOverrides = null
            )
        )
    }

    /**
     * Checks the settings that a capture sub-mode's policy or the restoration of the values it
     * replaced may have changed against the current lens.
     *
     * The flash mode is checked first because the dynamic range and image format constraints
     * depend on it. The frame rate and stabilization mode are only checked if [checkFrameRate] or
     * [checkStabilization] is set, or if they differ from [previous].
     */
    private fun CameraAppSettings.tryApplyCaptureSubModeChangeConstraints(
        previous: CameraAppSettings,
        checkFrameRate: Boolean = false,
        checkStabilization: Boolean = false
    ): CameraAppSettings {
        val checked = tryApplyFlashModeConstraints()
            .tryApplyDynamicRangeConstraints()
            .tryApplyImageFormatConstraints()
            .tryApplyVideoQualityConstraints()
        val frameRateChanged =
            checkFrameRate || checked.targetFrameRate != previous.targetFrameRate
        return checked
            .let { if (frameRateChanged) it.tryApplyFrameRateConstraints() else it }
            .let {
                if (frameRateChanged ||
                    checkStabilization ||
                    it.stabilizationMode != previous.stabilizationMode
                ) {
                    it.tryApplyStabilizationConstraints()
                } else {
                    it
                }
            }
    }

    /**
     * Applies [change] to these settings and, if a capture sub-mode is active, to the values
     * restored when it ends.
     *
     * While a capture sub-mode is active, a change that its policy doesn't permit is only applied
     * to the restored values, so that it can't change dependent settings (for example, a blocked
     * [FlashMode.LOW_LIGHT_BOOST] resetting the dynamic range to [DynamicRange.SDR]).
     */
    private fun CameraAppSettings.withUserChange(
        change: CameraAppSettings.() -> CameraAppSettings
    ): CameraAppSettings {
        val requested = change()
        val permitted = activeCaptureSubModePolicy()?.enforceRestrictions(requested) ?: requested
        return permitted.copy(
            captureSubModeOverrides = captureSubModeOverrides?.withRequestedChange { it.change() }
        )
    }

    /**
     * Returns the active capture sub-mode's policy within the host application's policy, or null
     * if no capture sub-mode is active.
     */
    private fun CameraAppSettings.activeCaptureSubModePolicy(): CameraFeaturePolicy? =
        registeredSubModes[activeCaptureSubModeId]?.provider?.featurePolicy
            ?.let(cameraFeaturePolicy::intersect)

    private fun CameraAppSettings.defaultCaptureSubModeIdForLens(): CaptureSubModeId =
        systemConstraints.forCurrentLens(this)
            ?.defaultCaptureSubModes
            ?.get(captureMode)
            ?.takeIf { (cameraLensFacing to it) !in failedDefaultSubModes }
            ?: CaptureSubModeId.DEFAULT

    /**
     * Returns the provider of [subModeId] if that sub-mode is registered, supported on the current
     * lens, matches [CameraAppSettings.captureMode], and is compatible with these settings;
     * otherwise null.
     */
    private fun CameraAppSettings.resolveCaptureSubModeProvider(
        subModeId: CaptureSubModeId = captureSubModeId
    ): CaptureSubModeProvider? {
        if (subModeId == CaptureSubModeId.DEFAULT) {
            return null
        }
        val lensConstraints = systemConstraints.forCurrentLens(this)
        val provider = registeredSubModes[subModeId]?.provider ?: return null
        val isSupportedOnLens =
            lensConstraints?.supportedCaptureSubModes?.contains(subModeId) == true
        return provider.takeIf {
            isSupportedOnLens &&
                it.descriptor.parentCaptureMode == captureMode &&
                it.isCompatibleWith(this, systemConstraints, externalCaptureMode)
        }
    }

    override suspend fun tapToFocus(x: Float, y: Float) {
        focusMeteringEvents.send(CameraEvent.FocusMeteringEvent(x, y))
    }

    // FilmMaster: AE/AF lock.
    override suspend fun lockFocus(x: Float, y: Float) {
        focusMeteringEvents.send(CameraEvent.FocusMeteringEvent(x, y, lock = true))
    }

    // FilmMaster: tracking autofocus.
    override suspend fun trackFocus(x: Float, y: Float) {
        focusMeteringEvents.trySend(CameraEvent.FocusMeteringEvent(x, y, track = true))
    }

    override fun getScreenFlashEvents() = screenFlashEvents
    override fun getCurrentSettings() = currentSettings.asStateFlow()

    override fun setFlashMode(flashMode: FlashMode) {
        currentSettings.update { old ->
            old?.withUserChange { copy(flashMode = flashMode) }
                ?.tryApplyDynamicRangeConstraints()
                ?.tryApplyImageFormatConstraints()
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override fun isScreenFlashEnabled() =
        imageCaptureGate.currentTarget?.useCase?.let { imageCapture ->
            imageCapture.flashMode == ImageCapture.FLASH_MODE_SCREEN &&
                imageCapture.screenFlash != null
        } ?: false

    override suspend fun setAspectRatio(aspectRatio: AspectRatio) {
        currentSettings.update { old ->
            old?.withUserChange { copy(aspectRatio = aspectRatio) }
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setVideoQuality(videoQuality: VideoQuality) {
        currentSettings.update { old ->
            old?.withUserChange { copy(videoQuality = videoQuality) }
                ?.tryApplyVideoQualityConstraints()
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setMirrorMode(mirrorMode: MirrorMode) {
        currentSettings.update { old ->
            old?.withUserChange { copy(mirrorMode = mirrorMode) }
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setLowLightBoostPriority(lowLightBoostPriority: LowLightBoostPriority) {
        currentSettings.update { old ->
            old?.copy(lowLightBoostPriority = lowLightBoostPriority)
        }
    }

    override suspend fun setCameraEffect(cameraEffect: CameraEffectId) {
        currentSettings.update { old ->
            old?.withUserChange { copy(selectedCameraEffect = cameraEffect) }
                ?.tryApplyImageFormatConstraints()
                ?.tryApplyCaptureModeConstraints()
                ?.tryApplyVideoQualityConstraints()
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setDynamicRange(dynamicRange: DynamicRange) {
        currentSettings.update { old ->
            old?.withUserChange { copy(dynamicRange = dynamicRange) }
                ?.tryApplyDynamicRangeConstraints()
                ?.tryApplyCaptureModeConstraints()
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override fun setDeviceRotation(deviceRotation: DeviceRotation) {
        currentSettings.update { old ->
            old?.copy(deviceRotation = deviceRotation)
        }
    }

    override suspend fun setImageFormat(imageFormat: ImageOutputFormat) {
        currentSettings.update { old ->
            old?.withUserChange { copy(imageFormat = imageFormat) }
                ?.tryApplyImageFormatConstraints()
                ?.tryApplyCaptureModeConstraints()
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setMaxVideoDuration(durationInMillis: Long) {
        currentSettings.update { old ->
            old?.copy(
                maxVideoDurationMillis = durationInMillis
            )
        }
    }

    override suspend fun setStabilizationMode(stabilizationMode: StabilizationMode) {
        currentSettings.update { old ->
            old?.withUserChange { copy(stabilizationMode = stabilizationMode) }
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setTargetFrameRate(targetFrameRate: Int) {
        currentSettings.update { old ->
            old?.withUserChange { copy(targetFrameRate = targetFrameRate) }
                ?.tryApplyFrameRateConstraints()
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setAudioEnabled(isAudioEnabled: Boolean) {
        currentSettings.update { old ->
            old?.copy(audioEnabled = isAudioEnabled)
        }
    }

    override suspend fun setCaptureMode(captureMode: CaptureMode) {
        currentSettings.update { old ->
            val base = if (old != null && old.captureMode != captureMode) {
                // Restore values replaced by an ending sub-mode before the new capture mode applies
                // its own defaults, so that those defaults take precedence.
                old.restoreCaptureSubModeOverrides().copy(
                    captureMode = captureMode,
                    captureSubModeId = CaptureSubModeId.DEFAULT
                )
            } else {
                old
            }
            base
                ?.tryApplyDynamicRangeConstraints()
                ?.tryApplyAspectRatioForExternalCapture(captureMode)
                ?.tryApplyImageFormatConstraints()
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    override suspend fun setCaptureSubMode(captureSubModeId: CaptureSubModeId) {
        currentSettings.update { old ->
            old?.copy(captureSubModeId = captureSubModeId)
                ?.tryApplyCaptureSubModeConstraints()
        }
    }

    private suspend fun handleLowLightBoostErrors() {
        currentCameraState.map { it.lowLightBoostState }.distinctUntilChanged().collect { state ->
            if (state is LowLightBoostState.Error) {
                if (currentSettings.value?.flashMode == FlashMode.LOW_LIGHT_BOOST) {
                    setFlashMode(FlashMode.OFF)
                }
            }
        }
    }

    private suspend fun handleCaptureSubModeErrors() {
        currentCameraState.map { it.captureSubModeState }.distinctUntilChanged().collect { state ->
            if (state is CaptureSubModeState.Error) {
                val settings = currentSettings.value
                if (settings?.activeCaptureSubModeId == state.subModeId) {
                    if (settings.captureSubModeId == CaptureSubModeId.DEFAULT) {
                        failedDefaultSubModes.add(settings.cameraLensFacing to state.subModeId)
                    }
                    setCaptureSubMode(CaptureSubModeId.DEFAULT)
                }
            }
        }
    }

    companion object {
        @OptIn(markerClass = [ExperimentalCameraProviderConfiguration::class])
        private suspend fun configureAndGetCameraProvider(
            context: Context,
            singleLensMode: LensFacing? = null
        ): ProcessCameraProvider {
            singleLensMode?.let {
                try {
                    Log.d(TAG, "Configuring camera provider for single lens mode: $it")
                    ProcessCameraProvider.configureInstance(
                        CameraXConfig.Builder.fromConfig(
                            Camera2Config.defaultConfig()
                        ).setAvailableCamerasLimiter(it.toCameraSelector()).build()
                    )
                } catch (_: IllegalStateException) {
                    // No-op. CameraX is already configured.
                    Log.d(TAG, "CameraX camera provider already configured")
                }
            }
            return ProcessCameraProvider.awaitInstance(context)
        }

        // FilmMaster: 24 fps added.
        private val FIXED_FRAME_RATES =
            setOf(TARGET_FPS_15, TARGET_FPS_24, TARGET_FPS_30, TARGET_FPS_60)
    }
}

private data class RegisteredSubMode(
    val key: CaptureSubModeFeatureKey,
    val provider: CaptureSubModeProvider
)
