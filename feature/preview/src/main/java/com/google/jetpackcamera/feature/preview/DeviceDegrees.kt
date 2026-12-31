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
package com.google.jetpackcamera.feature.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.google.jetpackcamera.ui.components.capture.debouncedOrientationFlow
import kotlinx.coroutines.flow.map

/** FilmMaster: how far the phone is turned clockwise from upright: 0, 90, 180 or 270. */
@Composable
internal fun rememberDeviceDegrees(): Int {
    val context = LocalContext.current
    val degrees = remember(context) {
        debouncedOrientationFlow(context).map { it.toClockwiseRotationDegrees() }
    }
    return degrees.collectAsState(0).value
}
