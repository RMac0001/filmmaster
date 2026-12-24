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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scans a made-up ball, half red and half blue, from all around. */
@RunWith(RobolectricTestRunner::class)
class ScanMeshTest {
    private val lens = Lens(150f, 150f, 80f, 60f, 160, 120)

    /** A camera on a circle around the origin, looking at it from a little above. */
    private fun camera(turn: Double, away: Float, height: Double): FloatArray {
        val back = doubleArrayOf(sin(turn) * cos(height), sin(height), cos(turn) * cos(height))
        val right = doubleArrayOf(cos(turn), 0.0, -sin(turn))
        val up = doubleArrayOf(
            back[1] * right[2] - back[2] * right[1],
            back[2] * right[0] - back[0] * right[2],
            back[0] * right[1] - back[1] * right[0]
        )
        return FloatArray(16).also { m ->
            for (i in 0..2) {
                m[i] = right[i].toFloat()
                m[4 + i] = up[i].toFloat()
                m[8 + i] = back[i].toFloat()
                m[12 + i] = (back[i] * away).toFloat()
            }
            m[15] = 1f
        }
    }

    /** What the camera sees of the ball: distance along its axis and color, for each pixel. */
    private fun look(pose: FloatArray, error: (Int) -> Float): Pair<DepthPicture, ColorPicture> {
        val depth = ShortArray(lens.width * lens.height)
        val colors = IntArray(depth.size)
        for (v in 0 until lens.height) {
            for (u in 0 until lens.width) {
                val x = (u + 0.5f - lens.cx) / lens.fx
                val y = (lens.cy - v - 0.5f) / lens.fy
                val ray = FloatArray(3) { pose[it] * x + pose[4 + it] * y - pose[8 + it] }
                val eye = FloatArray(3) { pose[12 + it] }
                val a = ray.sumOf { (it * it).toDouble() }
                val b = 2 * (0..2).sumOf { (ray[it] * eye[it]).toDouble() }
                val c = eye.sumOf { (it * it).toDouble() } - RADIUS * RADIUS
                val inner = b * b - 4 * a * c
                if (inner < 0) continue
                val t = ((-b - sqrt(inner)) / (2 * a)).toFloat()
                val at = v * lens.width + u
                depth[at] = ((t + error(at)) * 1000).toInt().toShort()
                colors[at] = if (eye[0] + ray[0] * t > 0) RED else BLUE
            }
        }
        return DepthPicture(depth, ByteArray(depth.size) { -1 }, lens) to
            ColorPicture(lens) { x, y -> colors[y * lens.width + x] }
    }

    private fun ball(voxel: Float = 0.01f, error: (Int) -> Float = { 0f }): ScanMesh {
        val grid = VoxelGrid(voxel)
        for (height in listOf(-0.9, 0.0, 0.9)) {
            for (i in 0 until 16) {
                val pose = camera(i * PI / 8, 0.8f, height)
                val (depth, color) = look(pose, error)
                grid.add(depth, color, pose, 2f)
            }
        }
        return grid.mesh()
    }

    private fun ScanMesh.radii() = (0 until points).map { i ->
        sqrt((0..2).sumOf { (positions[i * 3 + it] * positions[i * 3 + it]).toDouble() })
    }

    @Test
    fun aBall_comesOutRoundAndClosed() {
        val mesh = ball().withoutSpecks()
        val radii = mesh.radii()
        assertThat(radii.average()).isWithin(0.004).of(RADIUS)
        assertThat(radii.count { abs(it - RADIUS) > 0.012 }).isLessThan(radii.size / 100 + 1)
        // Closed: every edge is walked once each way.
        val edges = HashSet<Long>()
        for (i in mesh.triangles.indices step 3) {
            for (corner in 0..2) {
                edges += mesh.triangles[i + corner].toLong() shl 32 or
                    mesh.triangles[i + (corner + 1) % 3].toLong()
            }
        }
        val open = edges.count { (it shl 32 or (it ushr 32)) !in edges }
        assertThat(open).isEqualTo(0)
    }

    @Test
    fun trianglesAndNormals_faceOut() {
        val mesh = ball().smoothed()
        var out = 0
        for (i in mesh.triangles.indices step 3) {
            val (a, b, c) = (0..2).map { corner ->
                val p = mesh.triangles[i + corner] * 3
                FloatArray(3) { mesh.positions[p + it] }
            }
            val u = FloatArray(3) { b[it] - a[it] }
            val v = FloatArray(3) { c[it] - a[it] }
            val n = floatArrayOf(
                u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]
            )
            if ((0..2).sumOf { (n[it] * a[it]).toDouble() } > 0) out++
        }
        assertThat(out.toDouble() / (mesh.triangles.size / 3)).isGreaterThan(0.99)
        val outward = (0 until mesh.points).count { i ->
            (0..2).sumOf { (mesh.normals[i * 3 + it] * mesh.positions[i * 3 + it]).toDouble() } > 0
        }
        assertThat(outward.toDouble() / mesh.points).isGreaterThan(0.99)
    }

    @Test
    fun colors_landOnTheirSide() {
        val mesh = ball()
        val sure = (0 until mesh.points).filter { abs(mesh.positions[it * 3]) > 0.03f }
        val right = sure.count { i ->
            val red = mesh.colors[i] shr 16 and 255
            val blue = mesh.colors[i] and 255
            if (mesh.positions[i * 3] > 0) red > blue else blue > red
        }
        assertThat(right.toDouble() / sure.size).isGreaterThan(0.97)
    }

    @Test
    fun noisyDepth_averagesOut() {
        val random = java.util.Random(1)
        val radii = ball { (random.nextGaussian() * 0.015).toFloat() }.finished().let { mesh ->
            val (low, high) = mesh.bounds()
            listOf(high[0] - low[0], high[1] - low[1], high[2] - low[2]).map { it / 2.0 }
        }
        radii.forEach { assertThat(it).isWithin(0.02).of(RADIUS) }
    }

    @Test
    fun specks_areDropped() {
        val big = ball(0.02f)
        val one = big.points
        val mesh = ScanMesh(
            big.positions + floatArrayOf(5f, 5f, 5f, 5.1f, 5f, 5f, 5f, 5.1f, 5f),
            big.normals + FloatArray(9),
            big.colors + IntArray(3),
            big.triangles + intArrayOf(one, one + 1, one + 2)
        )
        assertThat(mesh.withoutSpecks().bounds().second.max()).isLessThan(1f)
    }

    @Test
    fun aFullGrid_keepsGoing() {
        val grid = VoxelGrid(0.01f, maxBlocks = 20)
        val pose = camera(0.0, 0.8f, 0.0)
        val (depth, color) = look(pose) { 0f }
        repeat(3) { grid.add(depth, color, pose, 2f) }
        assertThat(grid.full).isTrue()
        assertThat(grid.blocks.size).isEqualTo(20)
    }

    @Test
    fun files_haveWhatTheyPromise() {
        val mesh = ball(0.02f).finished()
        val files = MeshFormat.entries.associateWith { format ->
            ByteArrayOutputStream().also { format.write(mesh, it) }.toByteArray()
        }
        val glb = ByteBuffer.wrap(files.getValue(MeshFormat.GLB)).order(ByteOrder.LITTLE_ENDIAN)
        assertThat(glb.getInt(8)).isEqualTo(glb.capacity())
        val obj = String(files.getValue(MeshFormat.OBJ))
        assertThat(obj.lines().count { it.startsWith("v ") }).isEqualTo(mesh.points)
        assertThat(obj.lines().count { it.startsWith("f ") }).isEqualTo(mesh.triangles.size / 3)
        val ply = files.getValue(MeshFormat.PLY)
        val header = String(ply, Charsets.ISO_8859_1).indexOf("end_header\n") + 11
        assertThat(ply.size - header).isEqualTo(mesh.points * 27 + mesh.triangles.size / 3 * 13)
    }

    private companion object {
        const val RADIUS = 0.2
        const val RED = 0xE02020
        const val BLUE = 0x2020E0
    }
}
