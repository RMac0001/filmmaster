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

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.google.common.truth.Truth.assertThat
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.ui.uistate.capture.CaptureButtonUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Burst counts only photos the camera had a place for. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BurstStateTest {

    @Test
    fun fullCamera_burstWaitsForAFreePlace() = runTest {
        val button = mutableStateOf<CaptureButtonUiState>(idle(isEnabled = true))
        val burst = BurstState()
        var shots = 0

        // The camera fills up with the first photo.
        burst.start(backgroundScope, button::awaitFreePlace) {
            shots++
            button.set(idle(isEnabled = false))
        }
        runCurrent()
        advanceTimeBy(WAIT_MILLIS)
        runCurrent()
        assertThat(shots).isEqualTo(1)
        assertThat(burst.count).isEqualTo(1)

        // One photo is saved, so there is room for one more.
        button.set(idle(isEnabled = true))
        runCurrent()
        assertThat(shots).isEqualTo(2)
        assertThat(burst.count).isEqualTo(2)

        burst.stop()
        assertThat(burst.running).isFalse()
    }

    @Test
    fun releasedWhileWaiting_takesNoMorePhotos() = runTest {
        val button = mutableStateOf<CaptureButtonUiState>(idle(isEnabled = false))
        val burst = BurstState()
        var shots = 0

        burst.start(backgroundScope, button::awaitFreePlace) { shots++ }
        runCurrent()
        burst.stop()
        button.set(idle(isEnabled = true))
        advanceTimeBy(WAIT_MILLIS)
        runCurrent()

        assertThat(shots).isEqualTo(0)
        assertThat(burst.count).isEqualTo(0)
    }

    private fun idle(isEnabled: Boolean) =
        CaptureButtonUiState.Enabled.Idle(CaptureMode.STANDARD, isEnabled = isEnabled)

    private fun androidx.compose.runtime.MutableState<CaptureButtonUiState>.set(
        state: CaptureButtonUiState
    ) {
        value = state
        Snapshot.sendApplyNotifications()
    }

    private companion object {
        const val WAIT_MILLIS = 2_000L
    }
}
