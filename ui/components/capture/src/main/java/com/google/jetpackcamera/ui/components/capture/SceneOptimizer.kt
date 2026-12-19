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

import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.google.jetpackcamera.core.camera.FilmMasterPhoto
import com.google.jetpackcamera.core.camera.SceneLook
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await

/** FilmMaster: whether Scene Optimizer is on (Settings > Camera Extras). */
val LocalSceneOptimizer = compositionLocalOf { false }

private object SceneOptimizerTokens {
    const val CHECK_INTERVAL_MS = 1_500L
    const val FRAME_MAX_SIDE = 512
    const val MIN_CONFIDENCE = 0.6f

    /** A scene must be seen this many checks in a row to show, or missed to go away. */
    const val STEADY_CHECKS = 2
    val Top = 60.dp
    val Start = 16.dp
    val Shape = RoundedCornerShape(50)
    val Background = Color.Black.copy(alpha = 0.55f)
    val OnColor = Color(0xFFFDD663)
}

/**
 * ML Kit image-labeler labels (lowercase) for each scene, in priority order: when two scenes
 * are equally likely, the earlier one wins.
 */
private val sceneLabels: List<Pair<SceneLook, Set<String>>> = listOf(
    SceneLook.FOOD to setOf(
        "food", "dessert", "cake", "pizza", "bread", "fruit", "vegetable", "cookie", "sandwich",
        "hamburger", "sushi", "noodle", "pasta", "salad", "meal", "dish", "cuisine", "soup",
        "baked goods", "fast food", "junk food", "bento", "cheese", "chocolate", "ice cream",
        "cupcake", "pie", "breakfast", "lunch", "dinner", "egg", "pancake", "doughnut"
    ),
    SceneLook.SUNSET to setOf("sunset", "sunrise", "dusk", "afterglow"),
    SceneLook.FLOWERS to setOf("flower", "petal", "rose", "bouquet", "blossom"),
    SceneLook.PETS to setOf("dog", "cat", "pet", "puppy", "kitten"),
    SceneLook.PEOPLE to setOf("selfie", "smile", "beard", "eyelash", "skin", "baby", "child"),
    SceneLook.SNOW to setOf("snow", "skiing", "ski", "iceberg", "glacier"),
    SceneLook.BEACH to setOf("beach", "sand", "sea", "ocean", "surfing", "coast", "lake"),
    SceneLook.GREENERY to setOf(
        "plant", "tree", "grass", "forest", "leaf", "garden", "jungle", "moss", "lawn", "field"
    ),
    SceneLook.SKY to setOf("sky", "cloud"),
    SceneLook.TEXT to setOf("paper", "poster", "newspaper", "document", "receipt")
)

/**
 * FilmMaster: Scene Optimizer. In Photo mode, names the scene about every 1.5 s with ML Kit's
 * on-device image labeler and shows it at the top left; the saved photo gets that scene's look
 * ([SceneLook], applied by [FilmMasterPhoto]). Tap the label to turn the look off for this
 * scene; it comes back when the scene changes.
 */
@Composable
fun SceneOptimizer(enabled: Boolean, modifier: Modifier = Modifier) {
    val view = LocalView.current
    var scene by remember { mutableStateOf<SceneLook?>(null) }
    var turnedOff by remember { mutableStateOf<SceneLook?>(null) }
    // Made only while switched on, so the ML Kit model isn't loaded for nothing.
    val labeler = remember(enabled) {
        if (!enabled) return@remember null
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(SceneOptimizerTokens.MIN_CONFIDENCE)
                .build()
        )
    }
    DisposableEffect(labeler) {
        onDispose {
            labeler?.close()
            FilmMasterPhoto.sceneLook = null
        }
    }

    LaunchedEffect(enabled) {
        scene = null
        turnedOff = null
        if (!enabled || labeler == null) return@LaunchedEffect
        var candidate: SceneLook? = null
        var count = 0
        while (true) {
            delay(SceneOptimizerTokens.CHECK_INTERVAL_MS)
            val frame = findViewfinder(view)
                ?.let { copyFrameAsShown(it, SceneOptimizerTokens.FRAME_MAX_SIDE) }
                ?: continue
            val seen = try {
                pickScene(labeler.process(InputImage.fromBitmap(frame, 0)).await())
            } catch (e: Exception) {
                Log.w(TAG, "Labeling failed", e)
                continue
            }
            if (seen == candidate) count++ else {
                candidate = seen
                count = 1
            }
            if (count >= SceneOptimizerTokens.STEADY_CHECKS && scene != candidate) {
                scene = candidate
                if (turnedOff != candidate) turnedOff = null
            }
        }
    }

    val active = scene?.takeIf { enabled && it != turnedOff }
    DisposableEffect(active) {
        FilmMasterPhoto.sceneLook = active
        onDispose { }
    }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = enabled && scene != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = SceneOptimizerTokens.Start, top = SceneOptimizerTokens.Top)
        ) {
            val shown = scene ?: return@AnimatedVisibility
            val off = shown == turnedOff
            Text(
                text = if (off) "${shown.label} · Off" else shown.label,
                color = if (off) Color.LightGray else SceneOptimizerTokens.OnColor,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .clip(SceneOptimizerTokens.Shape)
                    .background(SceneOptimizerTokens.Background)
                    .clickable(role = Role.Switch) { turnedOff = if (off) null else shown }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}

private fun pickScene(labels: List<com.google.mlkit.vision.label.ImageLabel>): SceneLook? {
    var best: SceneLook? = null
    var bestConfidence = 0f
    for ((look, names) in sceneLabels) {
        val confidence = labels
            .filter { it.text.lowercase() in names }
            .maxOfOrNull { it.confidence } ?: continue
        if (confidence > bestConfidence) {
            best = look
            bestConfidence = confidence
        }
    }
    return best
}

private const val TAG = "SceneOptimizer"
