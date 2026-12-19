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

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalView
import com.google.jetpackcamera.core.camera.motionphoto.MotionPhoto
import kotlinx.coroutines.delay

/** FilmMaster: the Motion Photos switch (Settings > Camera Extras). */
val LocalMotionPhotos = compositionLocalOf { false }

private object MotionPhotoFeederTokens {
    const val FRAME_INTERVAL_MS = 66L
    const val FRAME_MAX_SIDE = 1440
}

/**
 * FilmMaster: while [enabled] (Photo mode, the switch on), copies the viewfinder about 15 times
 * a second into [MotionPhoto]'s rolling buffer for Motion Photos and Top Shot.
 */
@Composable
fun MotionPhotoFeeder(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(Unit) { onDispose { MotionPhoto.feeding = false } }
    LaunchedEffect(enabled) {
        MotionPhoto.feeding = false
        if (!enabled) return@LaunchedEffect
        while (true) {
            val started = SystemClock.uptimeMillis()
            val frame = findViewfinder(view)
                ?.let { copyFrameAsShown(it, MotionPhotoFeederTokens.FRAME_MAX_SIDE) }
            if (frame != null) {
                MotionPhoto.offer(frame)
                MotionPhoto.feeding = true
            }
            val spent = SystemClock.uptimeMillis() - started
            delay((MotionPhotoFeederTokens.FRAME_INTERVAL_MS - spent).coerceAtLeast(1L))
        }
    }
}
