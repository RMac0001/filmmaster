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
import android.util.Log
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await

/** FilmMaster: whether Shot Suggestions is on (Settings > Camera Extras). */
val LocalShotSuggestions = compositionLocalOf { false }

private object ShotSuggestionsTokens {
    const val CHECK_INTERVAL_MS = 400L
    const val FRAME_MAX_SIDE = 480
    const val THIRD = 1f / 3f
    const val TWO_THIRDS = 2f / 3f
    const val CENTER = 0.5f

    /** A subject this close to the middle, or this wide, is best centered. */
    const val CENTER_ZONE = 0.1f
    const val WIDE_SUBJECT = 0.45f

    /** A face taller than this keeps its center lower than the top third, so the chin fits. */
    const val BIG_FACE = 0.3f
    const val BIG_FACE_Y = 0.42f

    /** Objects filling more or less of the frame than this aren't a subject. */
    const val MAX_OBJECT_AREA = 0.7f
    const val MIN_OBJECT_AREA = 0.02f

    /** Within this distance (as a fraction of the short side) the shot is lined up. */
    const val ALIGNED = 0.045f

    /** Each new reading moves the subject point this far toward it, to calm jitter. */
    const val SMOOTHING = 0.6f

    /** A new target must win this many readings in a row before the guide moves. */
    const val TARGET_STEADY = 2

    /** Readings without a subject before the guide disappears. */
    const val LOST_READINGS = 3

    val RingRadius = 22.dp
    val DotRadius = 6.dp
    val Stroke = 2.dp
    val Idle = Color.White
    val Good = Color(0xFFFDD663)
}

/** The subject and where it should go, both as fractions of the viewfinder (0..1). */
private data class Suggestion(val subject: Offset, val target: Offset)

/**
 * FilmMaster: Shot Suggestions, like Samsung's. In Photo mode, finds the main subject about
 * 2.5 times a second (faces with ML Kit face detection, otherwise the most prominent object
 * with ML Kit object detection) and draws a ring where it would sit best: on the nearer
 * third, or centered when it's already central or wide; faces at the top third. A dot marks
 * the subject now. When they meet, both turn yellow with a light tick. Drawn over the
 * viewfinder in the same space as the frames it reads.
 */
@Composable
internal fun ShotSuggestions(modifier: Modifier = Modifier) {
    val view = LocalView.current
    val haptics = LocalShutterFeedbackPrefs.current.haptics
    var suggestion by remember { mutableStateOf<Suggestion?>(null) }
    val faces = remember {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.08f)
                .build()
        )
    }
    val objects = remember {
        ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .build()
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            faces.close()
            objects.close()
        }
    }

    LaunchedEffect(Unit) {
        var subject: Offset? = null
        var target: Offset? = null
        var pending: Offset? = null
        var pendingCount = 0
        var misses = 0
        while (true) {
            delay(ShotSuggestionsTokens.CHECK_INTERVAL_MS)
            val frame = findViewfinder(view)
                ?.let { copyFrameAsShown(it, ShotSuggestionsTokens.FRAME_MAX_SIDE) }
                ?: continue
            val reading = try {
                findSubject(frame.width, frame.height, InputImage.fromBitmap(frame, 0), faces, objects)
            } catch (e: Exception) {
                Log.w(TAG, "Detection failed", e)
                null
            }
            if (reading == null) {
                if (++misses >= ShotSuggestionsTokens.LOST_READINGS) {
                    subject = null
                    target = null
                    suggestion = null
                }
                continue
            }
            misses = 0
            subject = subject?.let { it + (reading.subject - it) * ShotSuggestionsTokens.SMOOTHING }
                ?: reading.subject
            if (target == null) {
                target = reading.target
            } else if (reading.target != target) {
                if (reading.target == pending) pendingCount++ else {
                    pending = reading.target
                    pendingCount = 1
                }
                if (pendingCount >= ShotSuggestionsTokens.TARGET_STEADY) target = reading.target
            }
            suggestion = Suggestion(subject, target)
        }
    }

    val current = suggestion ?: return
    val subjectAnim by animateOffsetAsState(current.subject, label = "subject")
    val targetAnim by animateOffsetAsState(current.target, label = "target")
    val aligned = run {
        val dx = subjectAnim.x - targetAnim.x
        val dy = subjectAnim.y - targetAnim.y
        hypot(dx, dy) < ShotSuggestionsTokens.ALIGNED
    }
    LaunchedEffect(aligned) {
        if (aligned && haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    Canvas(modifier) {
        val color = if (aligned) ShotSuggestionsTokens.Good else ShotSuggestionsTokens.Idle
        val stroke = ShotSuggestionsTokens.Stroke.toPx()
        val ring = Offset(targetAnim.x * size.width, targetAnim.y * size.height)
        val dot = Offset(subjectAnim.x * size.width, subjectAnim.y * size.height)
        val ringRadius = ShotSuggestionsTokens.RingRadius.toPx()
        if (!aligned && (dot - ring).getDistance() > ringRadius) {
            drawLine(
                color = color.copy(alpha = 0.6f),
                start = dot,
                end = ring,
                strokeWidth = stroke,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 3, stroke * 3))
            )
        }
        drawCircle(Color.Black.copy(alpha = 0.3f), ringRadius, ring, style = Stroke(stroke * 2))
        drawCircle(color, ringRadius, ring, style = Stroke(stroke))
        drawCircle(color, ShotSuggestionsTokens.DotRadius.toPx(), dot)
    }
}

/** Finds the subject in the frame and where it should go, or null if there's no clear one. */
private suspend fun findSubject(
    width: Int,
    height: Int,
    image: InputImage,
    faceDetector: com.google.mlkit.vision.face.FaceDetector,
    objectDetector: com.google.mlkit.vision.objects.ObjectDetector
): Suggestion? {
    val faces = faceDetector.process(image).await()
    if (faces.isNotEmpty()) {
        // Several faces are framed as a group.
        val group = Rect(faces.first().boundingBox)
        faces.forEach { group.union(it.boundingBox) }
        val box = normalized(group, width, height)
        val cx = box.centerX()
        val faceHeight = box.height()
        val tx = horizontalTarget(cx, box.width())
        val ty = if (faceHeight > ShotSuggestionsTokens.BIG_FACE) {
            ShotSuggestionsTokens.BIG_FACE_Y
        } else {
            ShotSuggestionsTokens.THIRD
        }
        return Suggestion(Offset(cx, box.centerY()), Offset(tx, ty))
    }
    val found = objectDetector.process(image).await().firstOrNull() ?: return null
    val box = normalized(found.boundingBox, width, height)
    val area = box.width() * box.height()
    if (area > ShotSuggestionsTokens.MAX_OBJECT_AREA || area < ShotSuggestionsTokens.MIN_OBJECT_AREA) {
        return null
    }
    val cy = box.centerY()
    val ty = listOf(
        ShotSuggestionsTokens.THIRD,
        ShotSuggestionsTokens.CENTER,
        ShotSuggestionsTokens.TWO_THIRDS
    ).minBy { abs(it - cy) }
    return Suggestion(
        Offset(box.centerX(), cy),
        Offset(horizontalTarget(box.centerX(), box.width()), ty)
    )
}

/** Centered when already central or wide; otherwise the nearer third line. */
private fun horizontalTarget(cx: Float, width: Float): Float = when {
    abs(cx - ShotSuggestionsTokens.CENTER) < ShotSuggestionsTokens.CENTER_ZONE ||
        width > ShotSuggestionsTokens.WIDE_SUBJECT -> ShotSuggestionsTokens.CENTER
    cx < ShotSuggestionsTokens.CENTER -> ShotSuggestionsTokens.THIRD
    else -> ShotSuggestionsTokens.TWO_THIRDS
}

private fun normalized(rect: Rect, width: Int, height: Int) = android.graphics.RectF(
    rect.left.toFloat() / width,
    rect.top.toFloat() / height,
    rect.right.toFloat() / width,
    rect.bottom.toFloat() / height
)

private const val TAG = "ShotSuggestions"
