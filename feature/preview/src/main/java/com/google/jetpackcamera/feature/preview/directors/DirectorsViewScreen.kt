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
package com.google.jetpackcamera.feature.preview.directors

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.jetpackcamera.core.camera.directors.DirectorsCamera
import kotlinx.coroutines.delay

private object DirectorsTokens {
    val TileWidth = 96.dp
    val TileHeight = 128.dp
    val Shutter = 72.dp
    val Selected = Color(0xFFFFD54F)
    val Back = Color(0xAA000000)
    val Record = Color(0xFFE53935)
    const val SnapshotWidth = 108
    const val SnapshotHeight = 192
    const val SnapshotMillis = 150L
}

/**
 * FilmMaster: Director's View (Video > Camera Tools). The main picture records; live tiles show
 * what the other lenses see, and a tap on a tile switches to that lens, while recording too.
 */
@Composable
fun DirectorsViewScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val camera = remember { DirectorsCamera(context.applicationContext) }
    val state by camera.state.collectAsState()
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
            camera.close()
        }
    }
    val recording = state.recordingSinceMillis != null
    // The main picture, copied small: the selected lens's tile shows it live, and a lens that
    // isn't streaming keeps the last copy from when it was the main picture.
    val textureView = remember { mutableStateOf<TextureView?>(null) }
    val snapshots = remember { mutableStateMapOf<String, Bitmap>() }
    val selectedId = state.lenses.getOrNull(state.selected)?.physicalId
    LaunchedEffect(selectedId) {
        if (selectedId == null) return@LaunchedEffect
        while (true) {
            textureView.value?.takeIf { it.isAvailable }
                ?.getBitmap(DirectorsTokens.SnapshotWidth, DirectorsTokens.SnapshotHeight)
                ?.let { snapshots[selectedId] = it }
            delay(DirectorsTokens.SnapshotMillis)
        }
    }
    BackHandler {
        if (recording) camera.stopRecording()
        onNavigateBack()
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { textureView.value = it }.apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                            texture.setDefaultBufferSize(DirectorsCamera.WIDTH, DirectorsCamera.HEIGHT)
                            camera.start(Surface(texture))
                        }

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) = Unit
                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean = true
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .aspectRatio(DirectorsCamera.HEIGHT.toFloat() / DirectorsCamera.WIDTH)
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth()
        ) {
            Text(
                "‹ Back",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(DirectorsTokens.Back)
                    .clickable {
                        if (recording) camera.stopRecording()
                        onNavigateBack()
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val since = state.recordingSinceMillis
                Text(
                    if (since != null) elapsed(since) else "Director's View",
                    color = if (since != null) DirectorsTokens.Record else Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Box(Modifier.width(64.dp))
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
        ) {
            state.error?.let {
                Text(it, color = Color.White, modifier = Modifier.background(DirectorsTokens.Back).padding(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                state.lenses.forEachIndexed { i, lens ->
                    val streamed = state.tiles[lens.physicalId]?.takeIf { i != state.selected }
                    val copy = snapshots[lens.physicalId]
                    Box(
                        contentAlignment = Alignment.BottomCenter,
                        modifier = Modifier
                            .size(DirectorsTokens.TileWidth, DirectorsTokens.TileHeight)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.DarkGray)
                            .border(
                                3.dp,
                                if (i == state.selected) DirectorsTokens.Selected else Color.Transparent,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { camera.selectLens(i) }
                    ) {
                        if (streamed != null) {
                            // Streamed tiles come sideways, as the sensor sees them; turn them upright.
                            Image(
                                bitmap = streamed.asImageBitmap(),
                                contentDescription = lens.label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(DirectorsTokens.TileHeight, DirectorsTokens.TileWidth)
                                    .align(Alignment.Center)
                                    .rotate(90f)
                            )
                        } else if (copy != null) {
                            Image(
                                bitmap = copy.asImageBitmap(),
                                contentDescription = lens.label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Text(
                            lens.label,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .padding(6.dp)
                                .clip(CircleShape)
                                .background(DirectorsTokens.Back)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(DirectorsTokens.Shutter)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable {
                        if (recording) camera.stopRecording() else camera.startRecording(deviceDegrees)
                    }
            ) {
                Box(
                    Modifier
                        .size(if (recording) 28.dp else 58.dp)
                        .clip(if (recording) RoundedCornerShape(6.dp) else CircleShape)
                        .background(DirectorsTokens.Record)
                )
            }
            if (state.lastSaved != null && !recording) {
                Text("Saved to Photos", color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun elapsed(sinceMillis: Long): String {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(sinceMillis) {
        while (true) {
            now = android.os.SystemClock.elapsedRealtime()
            delay(250)
        }
    }
    val s = ((now - sinceMillis) / 1000).toInt()
    return "%d:%02d".format(s / 60, s % 60)
}
