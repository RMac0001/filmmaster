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

import android.content.Intent
import android.provider.MediaStore
import android.util.Log
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.DebugSettings
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.model.LensFacing
import dagger.hilt.android.scopes.ActivityRetainedScoped
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "CameraLaunchConfig"
internal const val KEY_DEBUG_MODE = "KEY_DEBUG_MODE"
internal const val KEY_DEBUG_SINGLE_LENS_MODE = "KEY_DEBUG_SINGLE_LENS_MODE"

/**
 * Retained configuration options supplied at launch (such as from intent extras).
 */
data class CameraLaunchConfig(
    val externalCaptureMode: ExternalCaptureMode = ExternalCaptureMode.Standard,
    val debugSettings: DebugSettings = DebugSettings(),
    // FilmMaster: the mode a camera shortcut asks for, or null to open as usual.
    val openMode: CaptureMode? = null,
    // FilmMaster: opened over the lock screen, so older shots stay hidden.
    val overLockScreen: Boolean = false
)

/**
 * Parses [ExternalCaptureMode] from an [Intent].
 */
internal fun Intent.toExternalCaptureMode(): ExternalCaptureMode = when (action) {
    MediaStore.ACTION_IMAGE_CAPTURE -> ExternalCaptureMode.ImageCapture
    MediaStore.ACTION_VIDEO_CAPTURE -> ExternalCaptureMode.VideoCapture
    // FilmMaster: only a caller that sends its list of files is asking for several photos.
    MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA ->
        if (hasExtra(MediaStore.EXTRA_OUTPUT)) {
            ExternalCaptureMode.MultipleImageCapture
        } else {
            ExternalCaptureMode.Standard
        }
    MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE,
    MediaStore.INTENT_ACTION_VIDEO_CAMERA -> ExternalCaptureMode.Standard
    else -> {
        if (action != null) {
            Log.w(TAG, "Ignoring external intent with unknown action: $action")
        }
        ExternalCaptureMode.Standard
    }
}

/**
 * FilmMaster: the mode a camera shortcut (such as a double press of the power button) asks for, or
 * null for any other launch. Reopening from Recents repeats the old intent, so it doesn't count.
 */
internal fun Intent.toOpenMode(): CaptureMode? = when {
    flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 -> null
    toExternalCaptureMode() != ExternalCaptureMode.Standard -> null
    action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA ||
        action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE -> CaptureMode.STANDARD
    action == MediaStore.INTENT_ACTION_VIDEO_CAMERA -> CaptureMode.VIDEO_ONLY
    else -> null
}

/**
 * Parses [DebugSettings] from an [Intent].
 */
internal fun Intent.toDebugSettings(): DebugSettings = DebugSettings(
    isDebugModeEnabled = getBooleanExtra(KEY_DEBUG_MODE, false),
    singleLensMode = getStringExtra(KEY_DEBUG_SINGLE_LENS_MODE)?.let {
        when (it.lowercase()) {
            "back" -> LensFacing.BACK
            "front" -> LensFacing.FRONT
            else -> {
                Log.e(
                    TAG,
                    "Invalid debug single lens mode argument: \"$it\". Valid values are \"FRONT\" or \"BACK\""
                )
                null
            }
        }
    }
)

/**
 * Activity-retained provider that manages [CameraLaunchConfig] reactively.
 */
@ActivityRetainedScoped
class CameraLaunchConfigProvider @Inject constructor() {
    private val _config = MutableStateFlow(CameraLaunchConfig())

    /**
     * The current [CameraLaunchConfig] state flow.
     */
    val config: StateFlow<CameraLaunchConfig> = _config.asStateFlow()

    private val _openModeRequests = MutableSharedFlow<CaptureMode>(extraBufferCapacity = 1)

    /** FilmMaster: modes asked for by camera shortcuts while the app is already open. */
    val openModeRequests: SharedFlow<CaptureMode> = _openModeRequests.asSharedFlow()

    /**
     * FilmMaster: handles an intent sent to the app while it is open. Returns false when it needs
     * a fresh start, because it is another app's capture request or this copy is serving one.
     */
    fun onNewIntent(intent: Intent): Boolean {
        if (config.value.externalCaptureMode != ExternalCaptureMode.Standard ||
            intent.toExternalCaptureMode() != ExternalCaptureMode.Standard
        ) {
            return false
        }
        intent.toOpenMode()?.let { mode ->
            // Also kept in the config, in case the camera hasn't started yet.
            _config.update { it.copy(openMode = mode) }
            _openModeRequests.tryEmit(mode)
        }
        return true
    }

    /**
     * Updates the configuration by parsing the provided [intent].
     */
    fun setIntent(intent: Intent?, overLockScreen: Boolean = false) {
        if (intent == null) {
            _config.update { it.copy(overLockScreen = overLockScreen) }
            return
        }
        _config.value = CameraLaunchConfig(
            externalCaptureMode = intent.toExternalCaptureMode(),
            debugSettings = intent.toDebugSettings(),
            openMode = intent.toOpenMode(),
            overLockScreen = overLockScreen
        )
    }

    /**
     * Directly sets a new [config] value.
     */
    fun setConfig(config: CameraLaunchConfig) {
        _config.value = config
    }
}
