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

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.jetpackcamera.ui.components.capture.scan.Pill
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** FilmMaster: whether Voice Commands is on (Settings > Camera Extras). */
val LocalVoiceCommands = compositionLocalOf { false }

private object VoiceCommandsTokens {
    const val PRESS_MS = 60L
    const val RESTART_MS = 250L
    const val BUSY_RETRY_MS = 1_000L
    const val NOTE_SHOW_MS = 2_000L
    val NoteTop = 150.dp
}

private val photoWords = listOf("cheese", "smile", "capture", "shoot", "take a picture", "take a photo")
private val videoWords = listOf("record video", "start recording", "record", "action")

/**
 * FilmMaster: voice commands, like Samsung's. While the camera screen is open in Photo or Video
 * (not recording), Android's on-device speech recognizer listens for "Cheese", "Smile",
 * "Capture", "Shoot" (a photo) or, in Video, "Record video" (start recording); the shutter is
 * pressed through [LocalRemoteShutter], so the self-timer still applies. Stops while
 * recording, because the recording needs the microphone; and when the app goes to the
 * background.
 */
@Composable
fun VoiceCommands(enabled: Boolean, videoMode: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val remote = LocalRemoteShutter.current
    val scope = rememberCoroutineScope()
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var note by remember { mutableStateOf<String?>(null) }
    val currentVideoMode by rememberUpdatedState(videoMode)

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val listening = enabled && resumed && remote != null
    DisposableEffect(listening) {
        if (!listening) return@DisposableEffect onDispose { }
        val listener = CommandListener(context) { phrase ->
            val words = if (currentVideoMode) videoWords else photoWords
            val hit = words.firstOrNull { phrase.contains(it) } ?: return@CommandListener false
            scope.launch {
                note = "“${hit.replaceFirstChar { it.titlecase(Locale.US) }}”"
                remote?.emit(true)
                delay(VoiceCommandsTokens.PRESS_MS)
                remote?.emit(false)
                delay(VoiceCommandsTokens.NOTE_SHOW_MS)
                note = null
            }
            true
        }
        listener.start()
        onDispose { listener.stop() }
    }

    if (!listening) return
    Box(modifier.fillMaxSize()) {
        Pill(
            text = note ?: if (videoMode) "Listening · Say “Record video”" else "Listening · Say “Cheese”",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = VoiceCommandsTokens.NoteTop)
        )
    }
}

/**
 * Keeps a [SpeechRecognizer] listening, restarting it after each result or error. [onPhrase]
 * gets each partial and final transcript in lowercase and returns true when it acted on it;
 * listening then starts afresh so the same words don't fire twice.
 */
private class CommandListener(
    private val context: Context,
    private val onPhrase: (String) -> Boolean
) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false

    fun start() {
        running = true
        listen()
    }

    fun stop() {
        running = false
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
    }

    private fun create(): SpeechRecognizer? {
        // On-device recognition keeps the audio on the phone (Android 12+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        ) {
            return SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return null
        return SpeechRecognizer.createSpeechRecognizer(context)
    }

    private fun listen() {
        if (!running) return
        val current = recognizer ?: create()?.also {
            it.setRecognitionListener(callbacks)
            recognizer = it
        }
        if (current == null) {
            Log.w(TAG, "No speech recognizer on this phone")
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        current.startListening(intent)
    }

    private fun restart(afterMs: Long = VoiceCommandsTokens.RESTART_MS) {
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ listen() }, afterMs)
    }

    private fun handle(results: Bundle?): Boolean {
        val phrases = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        return phrases.any { onPhrase(it.lowercase(Locale.US)) }
    }

    private val callbacks = object : RecognitionListener {
        override fun onPartialResults(partialResults: Bundle?) {
            if (handle(partialResults)) {
                recognizer?.cancel()
                restart()
            }
        }

        override fun onResults(results: Bundle?) {
            handle(results)
            restart()
        }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    Log.w(TAG, "No microphone permission")
                    running = false
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> restart(VoiceCommandsTokens.BUSY_RETRY_MS)
                SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                    // Start over with a fresh recognizer.
                    recognizer?.destroy()
                    recognizer = null
                    restart(VoiceCommandsTokens.BUSY_RETRY_MS)
                }
                else -> restart()
            }
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}

private const val TAG = "VoiceCommands"
