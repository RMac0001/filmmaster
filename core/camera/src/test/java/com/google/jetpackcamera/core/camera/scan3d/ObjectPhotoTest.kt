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
package com.google.jetpackcamera.core.camera.scan3d

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Test

class ObjectPhotoTest {
    private val lens = Lens(500f, 510f, 318f, 182f, 640, 360)

    /** A camera at ([x], [y], [z]) looking at the origin. */
    private fun photo(x: Float, y: Float, z: Float): ObjectPhoto {
        val back = ObjectBuilder.direction(FloatArray(3), floatArrayOf(x, y, z))
        val right = ObjectBuilder.direction(FloatArray(3), floatArrayOf(back[2], 0f, -back[0]))
        val up = floatArrayOf(
            back[1] * right[2] - back[2] * right[1],
            back[2] * right[0] - back[0] * right[2],
            back[0] * right[1] - back[1] * right[0]
        )
        val pose = right + 0f + up + 0f + back + 0f + floatArrayOf(x, y, z, 1f)
        return ObjectPhoto(ByteArray(0), IntArray(0), lens, pose, null, lens)
    }

    /** Where a photo sees a point: pixel across, pixel down, and how far away it is. */
    private fun ObjectPhoto.see(point: FloatArray): Triple<Float, Float, Float> {
        fun along(axis: Int) = (0..2).map { pose[axis * 4 + it] * (point[it] - pose[12 + it]) }.sum()
        val d = -along(2)
        return Triple(lens.fx * along(0) / d + lens.cx, lens.cy - lens.fy * along(1) / d, d)
    }

    private val point = floatArrayOf(0.04f, 0.06f, -0.05f)

    @Test
    fun aPixel_landsWhereTheOtherPhotoSeesIt() {
        val one = photo(0.1f, 0.3f, 0.6f)
        val two = photo(0.3f, 0.2f, 0.5f)
        val (u, v, d) = one.see(point)
        val (turn, shift) = PlaneSweep.toOther(one, two)
        val at = FloatArray(3) { turn[it] * u + turn[3 + it] * v + turn[6 + it] + shift[it] / d }
        val seen = two.see(point)
        assertThat(at[0] / at[2]).isWithin(0.01f).of(seen.first)
        assertThat(at[1] / at[2]).isWithin(0.01f).of(seen.second)
    }

    @Test
    fun colmapText_putsThePointInTheSamePixel() {
        // From all around, so every way of making a quaternion gets its turn.
        for ((x, z) in listOf(0.6f to 0.1f, -0.6f to 0.1f, 0.1f to 0.6f, 0.1f to -0.6f)) {
            val photo = photo(x, 0.3f, z)
            val n = colmapImages(listOf(photo)).split(" ").subList(1, 8).map { it.toDouble() }
            val (qw, qx, qy, qz) = n
            val turn = listOf(
                listOf(1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy - qz * qw), 2 * (qx * qz + qy * qw)),
                listOf(2 * (qx * qy + qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz - qx * qw)),
                listOf(2 * (qx * qz - qy * qw), 2 * (qy * qz + qx * qw), 1 - 2 * (qx * qx + qy * qy))
            )
            val at = turn.mapIndexed { row, r -> (0..2).sumOf { r[it] * point[it] } + n[4 + row] }
            val seen = photo.see(point)
            assertThat(lens.fx * at[0] / at[2] + lens.cx).isWithin(0.01).of(seen.first.toDouble())
            assertThat(lens.fy * at[1] / at[2] + lens.cy).isWithin(0.01).of(seen.second.toDouble())
            assertThat(at[2]).isWithin(1e-4).of(seen.third.toDouble())
        }
    }

    @Test
    fun settling_undoesTrackingErrors() {
        val random = java.util.Random(7)
        val truth = (0 until 16).map { i ->
            val turn = i * Math.PI / 8
            photo((0.6 * Math.sin(turn)).toFloat(), if (i % 2 == 0) 0.2f else 0.4f, (0.6 * Math.cos(turn)).toFloat())
        }
        val spots = (0 until 600).map {
            val place = DoubleArray(3) { random.nextGaussian() * 0.06 }
            val start = random.nextInt(16)
            val seen = IntArray(4) { (start + it) % 16 }
            val at = seen.map { truth[it].see(FloatArray(3) { i -> place[i].toFloat() }) }
            // A tenth of a pixel of matching error, and one match in thirty plain wrong.
            fun error() = (random.nextGaussian() * 0.1).toFloat() + if (random.nextInt(30) == 0) 4f else 0f
            Spot(
                DoubleArray(3) { place[it] + random.nextGaussian() * 0.004 }, seen,
                FloatArray(4) { at[it].first + error() }, FloatArray(4) { at[it].second + error() }
            )
        }
        val poses = truth.map { photo ->
            DoubleArray(16) { photo.pose[it] + if (it in 12..14) random.nextGaussian() * 0.002 else 0.0 }
        }
        PoseFixer.settle(truth.map { lens }, poses, spots)
        // How far spots land from where they were seen, in pixels: the middle one.
        val misses = spots.flatMap { spot ->
            spot.photos.indices.map { n ->
                val moved = truth[0].at(FloatArray(16) { i -> poses[spot.photos[n]][i].toFloat() })
                val (u, v) = moved.see(FloatArray(3) { spot.place[it].toFloat() })
                Math.hypot((u - spot.across[n]).toDouble(), (v - spot.down[n]).toDouble())
            }
        }.sorted()
        assertThat(misses[misses.size / 2]).isLessThan(0.15)
    }

    @Test
    fun photoZip_holdsThePhotosAndTheirPlaces() {
        val file = File.createTempFile("photo", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val one = photo(0.1f, 0.3f, 0.6f)
        val out = ByteArrayOutputStream()
        writePhotoZip(
            listOf(ObjectPhoto(one.light, one.colors, one.lens, one.pose, file, one.fullLens)), out
        )
        file.delete()
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entries[it.name] = zip.readBytes() }
        }
        assertThat(entries["images/001.jpg"]).isEqualTo(byteArrayOf(1, 2, 3))
        assertThat(entries["sparse/images.txt"]!!.decodeToString().trim()).endsWith(" 1 001.jpg")
        assertThat(entries["sparse/cameras.txt"]!!.decodeToString()).startsWith("1 PINHOLE 640 360 ")
    }

    @Test
    fun neighbors_areNeitherTooCloseNorTooFar() {
        val photos = listOf(0f, 0.01f, 0.15f, 0.3f, 3f).map { photo(it, 0f, 0.6f) }
        assertThat(ObjectBuilder.neighbors(photos, 0, FloatArray(3))).containsExactly(2, 3)
    }
}
