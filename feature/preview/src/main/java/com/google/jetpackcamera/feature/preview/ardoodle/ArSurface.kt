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
package com.google.jetpackcamera.feature.preview.ardoodle

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.google.jetpackcamera.core.camera.ardoodle.ArStage

/** FilmMaster: where an AR screen's camera picture is drawn. Keeps the screen on. */
@Composable
internal fun ArSurface(stage: ArStage, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                keepScreenOn = true
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) =
                        stage.setWindow(Surface(texture), w, h)

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) =
                        stage.setWindow(Surface(texture), w, h)

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        stage.clearWindow()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }
            }
        },
        modifier = modifier
    )
}

/** The activity this is in, which ARCore needs for its install prompt. */
@Composable
internal fun rememberActivity(): Activity? {
    val context = LocalContext.current
    return remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()
    }
}
