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
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.jetpackcamera.core.camera.ardoodle.ArDoodleEngine
import com.google.jetpackcamera.feature.preview.directors.elapsed
import com.google.jetpackcamera.feature.preview.tools.DoodleTokens
import com.google.jetpackcamera.feature.preview.tools.PenBar
import kotlinx.coroutines.delay

private object ArTokens {
    /** Pen thicknesses in meters, in the order of [DoodleTokens.Widths]. */
    val Widths = listOf(0.004f, 0.009f, 0.02f)
    val Back = Color(0xAA000000)
    val Record = Color(0xFFE53935)
    val Selected = Color(0xFFFFD54F)
    const val SAVED_MILLIS = 2500L
}

/**
 * FilmMaster: AR Doodle (Camera Tools). Drawings are fixed in the room: walk around and they stay
 * where they were made. Saves photos and videos of them.
 */
@Composable
fun ArDoodleScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()
    }
    val engine = remember { ArDoodleEngine(context.applicationContext) }
    val state by engine.state.collectAsState()
    var color by remember { mutableIntStateOf(1) }
    var width by remember { mutableIntStateOf(1) }
    var onSurface by remember { mutableStateOf(false) }
    var deviceDegrees by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) deviceDegrees = ((orientation + 45) / 90 % 4) * 90
            }
        }
        listener.enable()
        onDispose {
            listener.disable()
            engine.close()
        }
    }
    LifecycleResumeEffect(Unit) {
        activity?.let { engine.resume(it) }
        onPauseOrDispose { engine.pause() }
    }
    var showSaved by remember { mutableStateOf(false) }
    LaunchedEffect(state.saved) {
        if (state.saved > 0) {
            showSaved = true
            delay(ArTokens.SAVED_MILLIS)
            showSaved = false
        }
    }
    BackHandler(onBack = onNavigateBack)
    val pen by rememberUpdatedState(Triple(color, width, onSurface))
    val recording = state.recordingSinceMillis != null

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) =
                            engine.setWindow(Surface(texture), w, h)

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) =
                            engine.setWindow(Surface(texture), w, h)

                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            engine.clearWindow()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .aspectRatio(ArDoodleEngine.ASPECT)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var at = down.position
                        while (true) {
                            val (c, w, surface) = pen
                            engine.touch(
                                at.x / size.width,
                                at.y / size.height,
                                DoodleTokens.Colors[c].second.toArgb(),
                                ArTokens.Widths[w],
                                surface
                            )
                            val change = awaitPointerEvent().changes
                                .firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            at = change.position
                        }
                        engine.lift()
                    }
                }
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp)
        ) {
            if (!recording) {
                PenBar(
                    color = color,
                    onColor = { color = it },
                    width = width,
                    onWidth = { width = it },
                    hint = if (onSurface) "Draw on a wall, table or floor" else "Draw in the air, then walk around it",
                    canUndo = state.strokes > 0,
                    onUndo = engine::undo,
                    onClear = engine::clear,
                    onDone = onNavigateBack
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlaceChip("In Air", !onSurface) { onSurface = false }
                    PlaceChip("On Surfaces", onSurface) { onSurface = true }
                }
            }
            state.recordingSinceMillis?.let {
                Text(
                    elapsed(it),
                    color = ArTokens.Record,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ArTokens.Back)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
            state.hint?.let {
                Text(
                    it,
                    color = Color.White,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ArTokens.Back)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
        ) {
            if (showSaved) Text("Saved to Photos", color = Color.White)
            Row(
                horizontalArrangement = Arrangement.spacedBy(36.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!recording) {
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable { engine.takePhoto(deviceDegrees) }
                            .semantics { contentDescription = "Take AR photo" }
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable {
                            if (recording) engine.stopRecording() else engine.startRecording(deviceDegrees)
                        }
                        .semantics {
                            contentDescription = if (recording) "Stop AR video" else "Start AR video"
                        }
                ) {
                    Box(
                        Modifier
                            .size(if (recording) 28.dp else 58.dp)
                            .clip(if (recording) RoundedCornerShape(6.dp) else CircleShape)
                            .background(ArTokens.Record)
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) Color.Black else Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) ArTokens.Selected else ArTokens.Back)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}
