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

import android.graphics.Rect
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.ui.components.capture.scan.Pill
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await

/** FilmMaster: Guided Frame on or off (Settings > Camera Extras). */
val LocalGuidedFrame = compositionLocalOf { false }

private object GuidedFrameTokens {
    const val CHECK_INTERVAL_MS = 400L
    const val FRAME_MAX_SIDE = 480

    /** Where the faces' center should sit, as fractions of the frame, and how far off is OK. */
    const val TARGET_X = 0.5f
    const val TARGET_Y = 0.42f
    const val SLACK = 0.12f

    /** The faces' width as a fraction of the frame: closer below, farther above. */
    const val MIN_WIDTH = 0.18f
    const val MAX_WIDTH = 0.65f

    /** Good readings in a row (after "Hold still") before the photo is taken. */
    const val STEADY_READINGS = 3

    /** The same hint is spoken again after this long. */
    const val REPEAT_MS = 3_500L
    const val AFTER_PHOTO_MS = 5_000L
    const val PRESS_MS = 60L
    val NoteTop = 188.dp
}

/**
 * FilmMaster: Guided Frame. In Photo mode, ML Kit's on-device face detection looks at the
 * viewfinder every 0.4 s, and Android's text-to-speech says how to move the phone ("Move phone
 * left", "Move phone closer"), with a tick of vibration each time the hint changes. Once the
 * face (or the group) is centered and the right size, it says "Hold still" and takes the photo
 * by itself. Works with either camera: the hint is always to move the phone toward where the face
 * is on the screen.
 */
@Composable
fun GuidedFrame(enabled: Boolean, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val context = LocalContext.current
    val remote = LocalRemoteShutter.current
    val timer = LocalCaptureTimer.current
    var hint by remember { mutableStateOf<String?>(null) }
    val armed = enabled && remote != null
    // Made only while switched on, so the ML Kit model isn't loaded for nothing.
    val detector = remember(armed) {
        if (!armed) return@remember null
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.08f)
                .build()
        )
    }
    DisposableEffect(detector) { onDispose { detector?.close() } }

    var speech by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(armed) {
        var tts: TextToSpeech? = null
        if (armed) {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.US
                    speech = tts
                } else {
                    Log.w(TAG, "Text-to-speech didn't start: $status")
                }
            }
        }
        onDispose {
            speech = null
            tts?.stop()
            tts?.shutdown()
        }
    }

    LaunchedEffect(armed) {
        hint = null
        if (!armed || detector == null) return@LaunchedEffect
        var spoken: String? = null
        var spokenAt = 0L
        var faceCount = 0
        var steady = 0
        var quietUntil = 0L
        fun say(text: String, force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            hint = text
            if (!force && text == spoken && now - spokenAt < GuidedFrameTokens.REPEAT_MS) return
            if (text != spoken) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            spoken = text
            spokenAt = now
            speech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "guided-frame")
        }
        while (true) {
            delay(GuidedFrameTokens.CHECK_INTERVAL_MS)
            if (timer.remaining > 0 || SystemClock.elapsedRealtime() < quietUntil) continue
            val frame = findViewfinder(view)
                ?.let { copyFrameAsShown(it, GuidedFrameTokens.FRAME_MAX_SIDE) }
                ?: continue
            val faces = try {
                detector.process(InputImage.fromBitmap(frame, 0)).await()
            } catch (e: Exception) {
                Log.w(TAG, "Face detection failed", e)
                continue
            }
            if (faces.isEmpty()) {
                steady = 0
                faceCount = 0
                say("No face detected")
                continue
            }
            if (faces.size != faceCount) {
                faceCount = faces.size
                if (faceCount > 1) say("$faceCount faces", force = true)
            }
            val group = Rect(faces.first().boundingBox).apply {
                faces.drop(1).forEach { union(it.boundingBox) }
            }
            val next = guidance(group, frame.width, frame.height)
            if (next != null) {
                steady = 0
                say(next)
                continue
            }
            if (steady == 0) say("Hold still")
            if (++steady >= GuidedFrameTokens.STEADY_READINGS) {
                steady = 0
                remote?.emit(true)
                delay(GuidedFrameTokens.PRESS_MS)
                remote?.emit(false)
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                say("Photo taken", force = true)
                quietUntil = SystemClock.elapsedRealtime() + GuidedFrameTokens.AFTER_PHOTO_MS
            }
        }
    }

    val text = hint
    if (!armed || text == null) return
    Box(modifier.fillMaxSize()) {
        Pill(
            text = "Guided Frame · $text",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = GuidedFrameTokens.NoteTop)
        )
    }
}

/**
 * The hint for faces at [box] in a [width] x [height] frame as shown on screen, or null when
 * they're framed well. The phone moves toward where the faces are: that brings them to the
 * middle with either camera.
 */
private fun guidance(box: Rect, width: Int, height: Int): String? {
    val cx = box.exactCenterX() / width
    val cy = box.exactCenterY() / height
    val size = box.width().toFloat() / width
    val dx = cx - GuidedFrameTokens.TARGET_X
    val dy = cy - GuidedFrameTokens.TARGET_Y
    val offX = abs(dx) > GuidedFrameTokens.SLACK
    val offY = abs(dy) > GuidedFrameTokens.SLACK
    return when {
        size > GuidedFrameTokens.MAX_WIDTH -> "Move phone farther away"
        offX && (!offY || abs(dx) >= abs(dy)) ->
            if (dx < 0) "Move phone left" else "Move phone right"
        offY -> if (dy < 0) "Move phone up" else "Move phone down"
        size < GuidedFrameTokens.MIN_WIDTH -> "Move phone closer"
        else -> null
    }
}

private const val TAG = "GuidedFrame"
