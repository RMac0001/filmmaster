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

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import com.google.jetpackcamera.feature.postcapture.R
import kotlinx.coroutines.delay

private const val CONTROLS_AUTO_HIDE_MS = 3000L
private const val POSITION_POLL_MS = 200L

/**
 * FilmMaster video viewer: the original JCA video surface plus playback controls
 * (play/pause, a seek bar with elapsed and total time, and mute).
 *
 * Tap the video to show or hide the controls. They hide on their own after a few seconds
 * while the video is playing. Pinch to zoom, drag to pan while zoomed, double-tap to zoom in
 * or back out. Zoom only affects the picture; the controls stay put.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerWithControls(modifier: Modifier, player: Player?) {
    val presentationState = rememberPresentationState(player)
    var controlsVisible by remember { mutableStateOf(true) }
    val zoomState = remember(player) { MediaZoomState() }

    Box(
        modifier = modifier
            .clipToBounds()
            .pinchToZoom(zoomState)
            .pointerInput(zoomState) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = { zoomState.toggleAt(it, size) }
                )
            }
    ) {
        ContentFrame(
            modifier = Modifier
                .fillMaxSize()
                .align(Alignment.Center)
                .zoomedBy(zoomState)
                .testTag(VIEWER_POST_CAPTURE_VIDEO)
                .resizeWithContentScale(ContentScale.Fit, presentationState.videoSizeDp),
            player = player
        )
        if (player != null) {
            PlaybackControls(
                player = player,
                visible = controlsVisible,
                onAutoHide = { controlsVisible = false },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

@Composable
private fun PlaybackControls(
    player: Player,
    visible: Boolean,
    onAutoHide: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isPlaying by remember(player) { mutableStateOf(player.isPlaying) }
    var isMuted by remember(player) { mutableStateOf(player.volume == 0f) }
    var positionMs by remember(player) { mutableLongStateOf(0L) }
    var durationMs by remember(player) { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableFloatStateOf(0f) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player) {
        while (true) {
            if (!isScrubbing) positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
            delay(POSITION_POLL_MS)
        }
    }

    LaunchedEffect(visible, isPlaying, isScrubbing) {
        if (visible && isPlaying && !isScrubbing) {
            delay(CONTROLS_AUTO_HIDE_MS)
            onAutoHide()
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 96.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(28.dp))
                .padding(horizontal = 4.dp)
        ) {
            IconButton(
                onClick = {
                    if (player.isPlaying) {
                        player.pause()
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                        player.play()
                    }
                }
            ) {
                Icon(
                    painter = painterResource(
                        if (isPlaying) R.drawable.ic_fm_pause else R.drawable.ic_fm_play
                    ),
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White
                )
            }
            Text(
                text = formatPlaybackTime(
                    if (isScrubbing) scrubPositionMs.toLong() else positionMs
                ),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium
            )
            Slider(
                value = if (isScrubbing) {
                    scrubPositionMs
                } else {
                    positionMs.toFloat().coerceAtMost(durationMs.toFloat())
                },
                onValueChange = {
                    isScrubbing = true
                    scrubPositionMs = it
                },
                onValueChangeFinished = {
                    player.seekTo(scrubPositionMs.toLong())
                    positionMs = scrubPositionMs.toLong()
                    isScrubbing = false
                },
                valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
            Text(
                text = formatPlaybackTime(durationMs),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium
            )
            IconButton(
                onClick = {
                    val mute = !isMuted
                    player.volume = if (mute) 0f else 1f
                    isMuted = mute
                }
            ) {
                Icon(
                    painter = painterResource(
                        if (isMuted) R.drawable.ic_fm_volume_off else R.drawable.ic_fm_volume_up
                    ),
                    contentDescription = if (isMuted) "Unmute" else "Mute",
                    tint = Color.White
                )
            }
        }
    }
}

private fun formatPlaybackTime(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
