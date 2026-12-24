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
package com.google.jetpackcamera.feature.postcapture.ui

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import com.google.jetpackcamera.core.camera.motionphoto.MotionPhotoClip
import java.io.File

/** FilmMaster: Phase 8, whether the shown photo has a motion clip, and whether it is playing. */
@Stable
class MotionPhotoState {
    var clip by mutableStateOf<File?>(null)
        internal set
    var playing by mutableStateOf(false)
        private set

    fun toggle() {
        playing = !playing && clip != null
    }

    internal fun play() {
        playing = clip != null
    }

    internal fun stop() {
        playing = false
    }
}

/** Reads the clip out of [photo] and plays it once, the way Pixel's viewer does. */
@Composable
fun rememberMotionPhotoState(photo: Uri?): MotionPhotoState {
    val context = LocalContext.current
    val state = remember(photo) { MotionPhotoState() }
    LaunchedEffect(state) {
        if (photo == null) return@LaunchedEffect
        val file = File.createTempFile("viewer-motion", ".mp4", context.cacheDir)
        var kept = false
        try {
            if (MotionPhotoClip.copyTo(context.contentResolver, photo, file)) {
                kept = true
                state.clip = file
                state.play()
            }
        } finally {
            if (!kept) file.delete()
        }
    }
    DisposableEffect(state) {
        onDispose {
            state.stop()
            state.clip?.delete()
        }
    }
    return state
}

/** The clip, drawn over the still photo while it plays; it fades back to the still at the end. */
@OptIn(UnstableApi::class)
@Composable
fun MotionPhotoLayer(state: MotionPhotoState, modifier: Modifier = Modifier) {
    val clip = state.clip ?: return
    if (!state.playing) return
    val context = LocalContext.current
    var firstFrame by remember(clip) { mutableStateOf(false) }
    val player = remember(clip) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            setMediaItem(MediaItem.fromUri(Uri.fromFile(clip)))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrame = true
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) state.stop()
            }

            override fun onPlayerError(error: PlaybackException) = state.stop()
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    val alpha by animateFloatAsState(if (firstFrame) 1f else 0f, label = "motion photo")
    val presentation = rememberPresentationState(player)
    ContentFrame(
        player = player,
        // A TextureView fades and zooms with the photo; a SurfaceView can't.
        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha }
            .resizeWithContentScale(ContentScale.Fit, presentation.videoSizeDp),
        shutter = {}
    )
}
