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
package com.google.jetpackcamera.ui.components.capture

import android.app.Activity
import android.app.ActivityManager
import android.util.Log
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

private object LockTokens {
    const val UNLOCK_MS = 3_000L
    const val STEP_MS = 50L

    /** A press shorter than this steps the zoom; anything longer is an unlock attempt. */
    const val TAP_MS = 600L
    const val HELP_MS = 8_000L
    val Background = Color.Black.copy(alpha = 0.65f)
    val Shape = RoundedCornerShape(20.dp)
}

/**
 * FilmMaster: Phase 8, Underwater Lock. Water presses a touchscreen at random, so while this is
 * on the screen ignores touches and the volume keys do the work: up is the shutter, a press of
 * down steps the zoom, and holding down for 3 seconds unlocks. The activity asks
 * [blocksTouch] and [takesKey] before anything else sees an event.
 */
object UnderwaterLock {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _holding = MutableStateFlow(false)

    /** Volume down is held. */
    internal val holding: StateFlow<Boolean> = _holding.asStateFlow()

    private val _zoomSteps = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    internal val zoomSteps: SharedFlow<Unit> = _zoomSteps.asSharedFlow()

    fun set(on: Boolean) {
        _on.value = on
        _holding.value = false
    }

    /** Volume down is still held from unlocking; the rest of that press isn't for the shutter. */
    private var letGo = true

    /** Volume down was held long enough. */
    internal fun unlock() {
        letGo = false
        set(false)
    }

    val blocksTouch: Boolean get() = _on.value

    /** True when the lock used up [event]; volume up goes on to the shutter button. */
    fun takesKey(event: KeyEvent): Boolean {
        if (!letGo && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val newPress = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
            letGo = newPress || event.action == KeyEvent.ACTION_UP
            if (!newPress) return true
        }
        if (!_on.value) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) _holding.value = true
                KeyEvent.ACTION_UP -> {
                    val held = event.eventTime - event.downTime
                    if (_holding.value && held < LockTokens.TAP_MS) _zoomSteps.tryEmit(Unit)
                    _holding.value = false
                }
            }
            KeyEvent.KEYCODE_BACK -> Unit
            else -> return false
        }
        return true
    }
}

/** The zoom after [current]: .5, 1, 2, 5, then back to the widest. */
fun nextLockZoom(current: Float): Float =
    listOf(0.5f, 1f, 2f, 5f).firstOrNull { it > current * 1.05f } ?: 0.5f

/** The lock's notes on the viewfinder. [onZoomStep] moves to the next zoom. */
@Composable
fun UnderwaterLockOverlay(onZoomStep: () -> Unit, modifier: Modifier = Modifier) {
    val on by UnderwaterLock.on.collectAsState()
    if (!on) return
    val activity = LocalActivity.current
    val holding by UnderwaterLock.holding.collectAsState()
    val currentOnZoomStep by rememberUpdatedState(onZoomStep)
    var progress by remember { mutableFloatStateOf(0f) }
    var help by remember { mutableStateOf(true) }

    BackHandler {}
    DisposableEffect(activity) {
        // Android's app pinning keeps a wet screen's stray swipes from leaving the camera.
        activity?.pin()
        onDispose {
            activity?.unpin()
            UnderwaterLock.set(false)
        }
    }
    LaunchedEffect(Unit) { UnderwaterLock.zoomSteps.collect { currentOnZoomStep() } }
    LaunchedEffect(holding) {
        progress = 0f
        if (!holding) {
            help = true
            delay(LockTokens.HELP_MS)
            help = false
            return@LaunchedEffect
        }
        var held = 0L
        while (held < LockTokens.UNLOCK_MS) {
            delay(LockTokens.STEP_MS)
            held += LockTokens.STEP_MS
            progress = held / LockTokens.UNLOCK_MS.toFloat()
        }
        UnderwaterLock.unlock()
    }

    Box(modifier.fillMaxSize()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 110.dp)
                .widthIn(max = 300.dp)
                .clip(LockTokens.Shape)
                .background(LockTokens.Background)
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            Text(
                if (holding && progress > 0.2f) "Keep Holding to Unlock" else "Underwater Lock",
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
            if (progress > 0.2f) {
                LinearProgressIndicator(progress = { progress })
            } else if (help) {
                Text(
                    "Volume Up: shutter\nVolume Down: zoom\nHold Volume Down 3 s: unlock",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

private fun Activity.pin() {
    try {
        startLockTask()
    } catch (e: RuntimeException) {
        Log.w("UnderwaterLock", "Can't pin the app; the lock works without it", e)
    }
}

private fun Activity.unpin() {
    val state = getSystemService(ActivityManager::class.java).lockTaskModeState
    if (state == ActivityManager.LOCK_TASK_MODE_NONE) return
    try {
        stopLockTask()
    } catch (e: RuntimeException) {
        Log.w("UnderwaterLock", "Can't unpin the app", e)
    }
}
