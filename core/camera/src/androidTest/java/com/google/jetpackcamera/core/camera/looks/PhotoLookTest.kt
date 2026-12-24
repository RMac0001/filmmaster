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
package com.google.jetpackcamera.core.camera.looks

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith

/** FilmMaster: filters on the phone's real GPU. */
@RunWith(AndroidJUnit4::class)
class PhotoLookTest {
    /** A 12 MP color sweep, brighter downward. */
    private fun sweep(width: Int = 4080, height: Int = 3072): Bitmap {
        val row = IntArray(width)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                row[x] = Color.rgb(x * 255 / width, y * 255 / height, 255 - x * 255 / width)
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1)
        }
        return bitmap
    }

    private fun check(params: FilterParams, strength: Float) {
        val source = sweep()
        val copy = source.copy(Bitmap.Config.ARGB_8888, true)
        val start = System.nanoTime()
        val out = PhotoLook.render(copy, ActiveFilter(params, strength))
        Log.i("PhotoLookTest", "12 MP in ${(System.nanoTime() - start) / 1_000_000} ms")
        assertThat(copy.isRecycled).isTrue()
        val expected = FloatArray(3)
        for ((x, y) in listOf(100 to 100, 2000 to 1500, 4000 to 3000, 500 to 2900, 3900 to 90)) {
            val c = source.getPixel(x, y)
            val rgb = listOf(Color.red(c), Color.green(c), Color.blue(c)).map { it / 255f }
            params.apply(rgb[0], rgb[1], rgb[2], expected)
            val p = out.getPixel(x, y)
            listOf(Color.red(p), Color.green(p), Color.blue(p)).forEachIndexed { i, got ->
                val want = (rgb[i] + (expected[i] - rgb[i]) * strength) * 255f
                assertThat(abs(got - want)).isLessThan(5f)
            }
        }
        source.recycle()
        out.recycle()
    }

    @Test
    fun builtInFiltersMatchTheirNumbers() {
        listOf("Vivid", "Noir", "Sepia").forEach { name ->
            check(Filters.BUILT_IN.first { it.name == name }.params, 1f)
        }
    }

    @Test
    fun strengthBlends() = check(Filters.BUILT_IN.first { it.name == "Golden" }.params, 0.5f)

    @Test
    fun plainParamsLeaveThePhotoAlone() = check(FilterParams(), 1f)
}
