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
package com.google.jetpackcamera

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.jetpackcamera.core.camera.group.ExposureBlend
import com.google.jetpackcamera.core.camera.group.Group
import com.google.jetpackcamera.core.camera.group.GroupShot
import com.google.jetpackcamera.core.camera.group.MultiExposure
import com.google.jetpackcamera.core.camera.looks.Stickers
import com.google.jetpackcamera.core.camera.widescreen.Widescreen
import com.google.jetpackcamera.feature.preview.recording.RecordingSessionBus
import com.google.jetpackcamera.ui.components.capture.UnderwaterLock
import com.google.jetpackcamera.ui.components.capture.isPhoneLocked
import com.google.jetpackcamera.ui.components.capture.whenUnlocked
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "LockScreenCamera"

/** How long a video may take to stop. */
private const val STOP_TIMEOUT_MILLIS = 3_000L

/** Time for the last photo or video to finish saving after the screen turns off. */
private const val SAVE_MILLIS = 15_000L

/**
 * FilmMaster: the camera that opens over the lock screen. It is a separate screen from
 * [MainActivity], so nothing from the unlocked app shows here:
 * - the thumbnail, the viewer and Instant View know only the shots taken since it opened;
 * - everything that opens another app (sharing, links, photo pickers) asks for an unlock first;
 * - turning the screen off ends the session, and the next one starts without its shots.
 *
 * Every opening is a new screen in a task of its own (documentLaunchMode in the manifest), so a
 * session that is still saving its last shot doesn't hold up the next one.
 */
@AndroidEntryPoint
class LockScreenCameraActivity : MainActivity() {
    override val overLockScreen: Boolean get() = true

    private var ended = false
    private var wasUnlocked = false

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = endSession()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        current?.endSession()
        current = this
        forgetEarlierUse()
        super.onCreate(savedInstanceState)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // The screen turning off by itself would end a video, so it stays on while recording.
        lifecycleScope.launch {
            RecordingSessionBus.isRecording.collect { recording ->
                if (recording) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        if (current === this) current = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        checkLock()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        checkLock()
    }

    /** A phone that was unlocked here and is locked again mustn't keep what the unlock opened. */
    private fun checkLock() {
        if (!isPhoneLocked) {
            wasUnlocked = true
        } else if (wasUnlocked) {
            endSession()
        }
    }

    /** Leaves the lock screen at once, then closes when the last shot has had time to save. */
    private fun endSession() {
        if (ended) return
        ended = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) setShowWhenLocked(false)
        moveTaskToBack(true)
        lifecycleScope.launch {
            stopRecording()
            delay(SAVE_MILLIS)
            finishAndRemoveTask()
        }
    }

    private suspend fun stopRecording() {
        RecordingSessionBus.requestStop()
        withTimeoutOrNull(STOP_TIMEOUT_MILLIS) { RecordingSessionBus.isRecording.first { !it } }
    }

    /**
     * Clears what the unlocked app may have left on the camera screen: Add Me's first photo,
     * Multiple Exposure's layers, stickers and doodles. A video it is still recording stops and is
     * saved, since only one screen can use the camera.
     */
    private fun forgetEarlierUse() {
        RecordingSessionBus.requestStop()
        Group.set(GroupShot.OFF)
        MultiExposure.setBlend(ExposureBlend.OFF)
        Stickers.select(null)
        Stickers.clearDoodle()
        Stickers.setDrawing(false)
        Widescreen.developed()
        UnderwaterLock.set(false)
    }

    // Everything that opens another app or a picker comes through these two.

    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) =
        openUnlocked(requestCode) { super.startActivityForResult(intent, requestCode, options) }

    @Deprecated("Deprecated in Java")
    override fun startIntentSenderForResult(
        intent: IntentSender,
        requestCode: Int,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: Bundle?
    ) = openUnlocked(requestCode) {
        super.startIntentSenderForResult(
            intent, requestCode, fillInIntent, flagsMask, flagsValues, extraFlags, options
        )
    }

    private fun openUnlocked(requestCode: Int, open: () -> Unit) {
        // On an unlocked phone the caller handles a missing app itself.
        if (!isPhoneLocked) {
            open()
            return
        }
        whenUnlocked(
            onCancel = {
                @Suppress("DEPRECATION")
                if (requestCode >= 0) onActivityResult(requestCode, Activity.RESULT_CANCELED, null)
            }
        ) {
            try {
                open()
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No app can open that", e)
                Toast.makeText(this, "No app on this phone can open that", Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    private companion object {
        /** The newest session; opening another one ends it. */
        var current: LockScreenCameraActivity? = null
    }
}
