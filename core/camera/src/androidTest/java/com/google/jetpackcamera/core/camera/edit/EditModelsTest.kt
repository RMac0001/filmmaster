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

package com.google.jetpackcamera.core.camera.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the editor's models on the phone; the log (tag AiModels) has times and results. */
@RunWith(AndroidJUnit4::class)
class EditModelsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun eraserRemovesWhatIsMarked() {
        val photo = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val mask = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val red = Paint().apply { color = Color.RED }
        Canvas(photo).apply {
            drawColor(Color.rgb(90, 130, 170))
            drawRect(480f, 480f, 560f, 560f, red)
        }
        Canvas(mask).drawRect(118f, 118f, 142f, 142f, red)
        val t0 = SystemClock.elapsedRealtime()
        Eraser(context).use { eraser ->
            val t1 = SystemClock.elapsedRealtime()
            val patch = eraser.erase(photo, mask).single()
            Log.i("AiModels", "Eraser: load ${t1 - t0} ms, fill ${SystemClock.elapsedRealtime() - t1} ms")
            val filled = patch.pixels.getPixel(520 - patch.left, 520 - patch.top)
            Log.i("AiModels", "Eraser filled with ${Integer.toHexString(filled)}")
            assertThat(t1 - t0).isLessThan(10_000L)
            assertThat(Color.red(filled)).isLessThan(130)
            assertThat(Color.blue(filled)).isGreaterThan(130)
        }
    }

    @Test
    fun faceModelsRun() {
        check("face_detector.tflite", picture(DETECTOR_SIZE, DETECTOR_SIZE))
        check("face_landmarks_detector.tflite", picture(256, 256))
        check("iris_landmark.tflite", picture(64, 64))
        check("eye_warp.tflite", picture(WARP_WIDTH, WARP_HEIGHT), floatArrayOf(5f, 10f))
    }

    /** A model that keeps its first answer would correct only one frame of a video. */
    @Test
    fun faceModelsFollowANewPicture() {
        for ((name, width, height) in listOf(
            Triple("face_detector.tflite", DETECTOR_SIZE, DETECTOR_SIZE),
            Triple("face_landmarks_detector.tflite", 256, 256),
            Triple("iris_landmark.tflite", 64, 64),
            Triple("eye_warp.tflite", WARP_WIDTH, WARP_HEIGHT)
        )) {
            val first = picture(width, height)
            val second = FloatArray(first.size) { 1 - first[it] * first[it] }
            fun inputs(picture: FloatArray, up: Float) =
                if (name == "eye_warp.tflite") arrayOf(picture, floatArrayOf(up, 0f)) else arrayOf(picture)
            val fresh = SmallModel(context, name).use { it.run(*inputs(second, 12f)) }
            SmallModel(context, name).use { model ->
                val before = model.run(*inputs(first, -12f))
                val after = model.run(*inputs(second, 12f))
                for (i in fresh.indices) {
                    fun apart(a: FloatArray, b: FloatArray) = a.indices.maxOf { abs(a[it] - b[it]) }
                    Log.i(
                        "AiModels",
                        "$name output $i (${fresh[i].size}): from a fresh model " +
                            "${apart(after[i], fresh[i])}, from the first picture ${apart(after[i], before[i])}"
                    )
                    assertThat(apart(after[i], fresh[i])).isLessThan(0.01f)
                }
            }
        }
    }

    /** The same smooth picture every time, so two LiteRT versions' answers can be compared. */
    private fun picture(width: Int, height: Int) = FloatArray(width * height * 3) {
        (it / 3 % width + it / 3 / width) / (width + height).toFloat()
    }

    private fun check(
        name: String,
        vararg inputs: FloatArray
    ) = SmallModel(context, name).use { model ->
        model.run(*inputs)
        val t = SystemClock.elapsedRealtime()
        val answers = model.run(*inputs)
        val took = SystemClock.elapsedRealtime() - t
        val sums = answers.map { "%.4f".format(it.sum()) }.sorted()
        Log.i("AiModels", "$name: $took ms, $sums")
        assertThat(answers.all { answer -> answer.all { it.isFinite() } }).isTrue()
    }
}
