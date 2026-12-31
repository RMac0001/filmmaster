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
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private const val TURN_TIMEOUT_MILLIS = 1_000L
private const val TURN_CHECK_MILLIS = 16L

/**
 * FilmMaster: holds the screen upright, as the camera screen needs, and waits for a sideways screen
 * to finish turning. Gives up after a second, so nothing gets stuck.
 */
suspend fun Activity.turnUpright() {
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
    withTimeoutOrNull(TURN_TIMEOUT_MILLIS) {
        while (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            delay(TURN_CHECK_MILLIS)
        }
    }
}
