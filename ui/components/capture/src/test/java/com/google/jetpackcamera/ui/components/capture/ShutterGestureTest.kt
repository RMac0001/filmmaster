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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.ui.uistate.capture.CaptureButtonUiState
import com.google.jetpackcamera.ui.uistate.capture.CaptureButtonUiState.Enabled.Idle
import com.google.jetpackcamera.ui.uistate.capture.CaptureButtonUiState.Enabled.Recording
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * FilmMaster: Bug 1, a quick swipe on the shutter started a recording that didn't stop. Some cases
 * follow JCA's CaptureButtonGestureTest (#679).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ShutterGestureTest {
    @get:Rule
    val rule = createComposeRule()

    private var uiState: CaptureButtonUiState by mutableStateOf(Idle(CaptureMode.STANDARD))
    private var showing by mutableStateOf(true)
    private var photos = 0
    private var starts = 0
    private var stops = 0
    private var zoomed = 0f
    private var locked = false
    private val timer = CaptureTimerState()
    private val burst = BurstState()

    /** Shows the shutter. With [cameraAnswers], it reports a recording as soon as it is asked. */
    private fun show(cameraAnswers: Boolean = true) {
        rule.setContent {
            CompositionLocalProvider(
                LocalDisableAnimations provides true,
                LocalCaptureTimer provides timer,
                LocalBurst provides burst
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (showing) {
                        CaptureButton(
                            captureButtonUiState = uiState,
                            onCaptureImage = { photos++ },
                            onIncrementZoom = { zoomed += it },
                            onStartVideoRecording = {
                                starts++
                                if (cameraAnswers) recording()
                            },
                            onStopVideoRecording = {
                                stops++
                                uiState = Idle(CaptureMode.STANDARD)
                            },
                            onLockVideoRecording = {
                                locked = it
                                if (uiState is Recording) recording()
                            }
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun recording() {
        uiState = if (locked) Recording.LockedRecording else Recording.PressedRecording
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag(CAPTURE_BUTTON).performTouchInput(block)
        rule.waitForIdle()
    }

    private fun waitMillis(millis: Long) {
        rule.mainClock.advanceTimeBy(millis)
        rule.waitForIdle()
    }

    private fun TouchInjectionScope.quickSwipe(to: Offset) {
        down(center)
        moveTo(to)
        up()
    }

    /** Presses until the hold counts as long; the finger stays down. */
    private fun hold() {
        touch { down(center) }
        waitMillis(HOLD_MILLIS)
    }

    @Test
    fun quickSwipe_neverTakesAPhotoOrStartsAVideo() {
        show()
        for (mode in listOf(CaptureMode.STANDARD, CaptureMode.VIDEO_ONLY)) {
            rule.runOnIdle { uiState = Idle(mode) }
            touch { quickSwipe(Offset(centerX, top - SWIPE_PX)) }
            waitMillis(HOLD_MILLIS)
            touch { quickSwipe(Offset(left - SWIPE_PX, centerY)) }
            waitMillis(HOLD_MILLIS)
        }
        assertThat(photos).isEqualTo(0)
        assertThat(starts).isEqualTo(0)
        assertThat(ShutterTouch.held).isFalse()
    }

    @Test
    fun quickSwipe_withBurstOn_takesNoPhotos() {
        burst.set(true)
        show()
        touch { quickSwipe(Offset(centerX, top - SWIPE_PX)) }
        waitMillis(HOLD_MILLIS)
        assertThat(burst.running).isFalse()
        assertThat(photos).isEqualTo(0)
    }

    @Test
    fun tapAfterAQuickSwipe_takesOnePhoto() {
        show()
        touch { quickSwipe(Offset(centerX, top - SWIPE_PX)) }
        waitMillis(HOLD_MILLIS)
        touch { click() }
        assertThat(photos).isEqualTo(1)
        assertThat(starts).isEqualTo(0)
    }

    @Test
    fun hold_recordsUntilTheFingerLifts() {
        show()
        hold()
        assertThat(starts).isEqualTo(1)
        assertThat(stops).isEqualTo(0)
        touch { up() }
        assertThat(stops).isEqualTo(1)
        assertThat(photos).isEqualTo(0)
    }

    @Test
    fun hold_liftedBeforeTheCameraReportsRecording_stops() {
        show(cameraAnswers = false)
        hold()
        touch { up() }
        assertThat(starts).isEqualTo(1)
        assertThat(stops).isEqualTo(1)
    }

    @Test
    fun holdAndDragUp_zoomsAndStillStops() {
        show()
        hold()
        touch { repeat(DRAG_STEPS) { moveBy(Offset(0f, -DRAG_STEP_PX)) } }
        assertThat(zoomed).isGreaterThan(0f)
        assertThat(stops).isEqualTo(0)
        touch { up() }
        assertThat(stops).isEqualTo(1)
    }

    @Test
    fun slideToLock_keepsRecording_andOneTapStopsIt() {
        show()
        hold()
        touch { repeat(DRAG_STEPS) { moveBy(Offset(-DRAG_STEP_PX, 0f)) } }
        touch { up() }
        assertThat(locked).isTrue()
        assertThat(stops).isEqualTo(0)
        touch { click() }
        assertThat(stops).isEqualTo(1)
    }

    @Test
    fun oneTap_stopsARecordingNobodyHolds() {
        show()
        rule.runOnIdle { uiState = Recording.PressedRecording }
        touch { click() }
        assertThat(stops).isEqualTo(1)
        assertThat(starts).isEqualTo(0)
    }

    @Test
    fun shutterRemovedWhileHeld_stopsTheRecording() {
        show()
        hold()
        rule.runOnIdle { showing = false }
        rule.waitForIdle()
        assertThat(stops).isEqualTo(1)
    }

    @Test
    fun shutterRemovedBeforeTheHoldCounts_doesNothing() {
        show()
        touch { down(center) }
        rule.runOnIdle { showing = false }
        rule.waitForIdle()
        waitMillis(HOLD_MILLIS)
        assertThat(photos + starts + stops).isEqualTo(0)
        assertThat(ShutterTouch.held).isFalse()
    }

    @Test
    fun heldInVideoModeWithTheTimer_recordsHandsFree_andOneTapStopsIt() {
        timer.select(3)
        uiState = Idle(CaptureMode.VIDEO_ONLY)
        show()
        hold()
        touch { up() }
        assertThat(stops).isEqualTo(0)
        waitMillis(TIMER_MILLIS)
        assertThat(starts).isEqualTo(1)
        assertThat(uiState).isEqualTo(Recording.LockedRecording)
        touch { click() }
        assertThat(stops).isEqualTo(1)
    }

    private companion object {
        const val HOLD_MILLIS = 1_000L
        const val TIMER_MILLIS = 4_000L
        const val SWIPE_PX = 300f
        const val DRAG_STEPS = 10
        const val DRAG_STEP_PX = 30f
    }
}
