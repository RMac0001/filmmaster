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
package com.google.jetpackcamera.feature.preview.smart

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.util.Log
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

private const val TAG = "EarbudShutter"
private const val SILENCE_RATE = 8_000
private const val PRESS_MS = 80L

/**
 * FilmMaster: Phase 8, the play/pause button on earbuds presses the shutter, while the camera
 * screen is in front. Android sends that button to the app that played sound last, so this
 * plays silence; music from another app isn't stopped, but may take the button back.
 */
@Composable
internal fun EarbudShutter(enabled: Boolean, shutter: MutableSharedFlow<Boolean>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentShutter by rememberUpdatedState(shutter)
    LifecycleResumeEffect(enabled) {
        val button = if (enabled) {
            HeadsetButton(context) {
                scope.launch {
                    currentShutter.emit(true)
                    delay(PRESS_MS)
                    currentShutter.emit(false)
                }
            }
        } else {
            null
        }
        onPauseOrDispose { button?.release() }
    }
}

private class HeadsetButton(context: Context, onPress: () -> Unit) {
    private val session = MediaSession(context, TAG)
    private val silence: AudioTrack? = try {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SILENCE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(SILENCE_RATE * 2)
            .build()
            .apply {
                write(ShortArray(SILENCE_RATE), 0, SILENCE_RATE)
                setLoopPoints(0, SILENCE_RATE, -1)
                play()
            }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Can't play silence; the earbud button may not arrive", e)
        null
    }

    init {
        session.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                val event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    ?: return false
                val ours = when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_HEADSETHOOK -> true
                    else -> false
                }
                if (ours && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onPress()
                return ours
            }
        })
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PAUSE)
                .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                .build()
        )
        session.isActive = true
    }

    fun release() {
        session.release()
        silence?.release()
    }
}
