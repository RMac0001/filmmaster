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

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A colored surface in meters, y up. [positions] and [normals] have three numbers for each point,
 * [colors] one 0xRRGGBB, and [triangles] three points each, counterclockwise from outside.
 */
class ScanMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: IntArray,
    val triangles: IntArray
) {
    val points: Int get() = colors.size

    /** The smallest and largest x, y and z. */
    fun bounds(): Pair<FloatArray, FloatArray> {
        val low = FloatArray(3) { Float.MAX_VALUE }
        val high = FloatArray(3) { -Float.MAX_VALUE }
        for (i in positions.indices) {
            low[i % 3] = min(low[i % 3], positions[i])
            high[i % 3] = max(high[i % 3], positions[i])
        }
        return if (points == 0) FloatArray(3) to FloatArray(3) else low to high
    }

    /** Ready to keep: specks dropped, bumps eased, standing on y = 0 around the middle. */
    fun finished(): ScanMesh = withoutSpecks().smoothed().centered()

    /** Leaves out loose pieces much smaller than the biggest one. */
    fun withoutSpecks(): ScanMesh {
        val parent = IntArray(points) { it }
        fun root(of: Int): Int {
            var at = of
            while (parent[at] != at) {
                parent[at] = parent[parent[at]]
                at = parent[at]
            }
            return at
        }
        for (i in triangles.indices step 3) {
            val a = root(triangles[i])
            parent[root(triangles[i + 1])] = a
            parent[root(triangles[i + 2])] = a
        }
        val sizes = IntArray(points)
        for (i in triangles.indices step 3) sizes[root(triangles[i])]++
        val least = max(MIN_PIECE, ((sizes.maxOrNull() ?: 0) * SPECK).toInt())
        val biggest = sizes.maxOrNull() ?: 0
        val number = IntArray(points) { -1 }
        var count = 0
        for (point in 0 until points) {
            val size = sizes[root(point)]
            if (size > 0 && (size >= least || size == biggest)) number[point] = count++
        }
        val newPositions = FloatArray(count * 3)
        val newNormals = FloatArray(count * 3)
        val newColors = IntArray(count)
        for (point in 0 until points) {
            val to = number[point]
            if (to < 0) continue
            positions.copyInto(newPositions, to * 3, point * 3, point * 3 + 3)
            normals.copyInto(newNormals, to * 3, point * 3, point * 3 + 3)
            newColors[to] = colors[point]
        }
        val kept = IntArray(triangles.size)
        var used = 0
        for (i in triangles.indices step 3) {
            if (number[triangles[i]] < 0) continue
            for (corner in 0..2) kept[used++] = number[triangles[i + corner]]
        }
        return ScanMesh(newPositions, newNormals, newColors, kept.copyOf(used))
    }

    /** Eases bumps without shrinking the shape: each step in is followed by a slightly bigger one out. */
    fun smoothed(rounds: Int = SMOOTHING): ScanMesh {
        var now = positions
        repeat(rounds) { now = eased(eased(now, STEP_IN), STEP_OUT) }
        return ScanMesh(now, normalsOf(now), colors, triangles)
    }

    private fun eased(from: FloatArray, amount: Float): FloatArray {
        val sum = FloatArray(from.size)
        val count = IntArray(points)
        for (i in triangles.indices step 3) {
            for (corner in 0..2) {
                val a = triangles[i + corner]
                val b = triangles[i + (corner + 1) % 3]
                for (axis in 0..2) {
                    sum[a * 3 + axis] += from[b * 3 + axis]
                    sum[b * 3 + axis] += from[a * 3 + axis]
                }
                count[a]++
                count[b]++
            }
        }
        return FloatArray(from.size) {
            val neighbors = count[it / 3]
            if (neighbors == 0) from[it] else from[it] + (sum[it] / neighbors - from[it]) * amount
        }
    }

    private fun normalsOf(at: FloatArray): FloatArray {
        val result = FloatArray(at.size)
        for (i in triangles.indices step 3) {
            val a = triangles[i] * 3
            val b = triangles[i + 1] * 3
            val c = triangles[i + 2] * 3
            val ux = at[b] - at[a]
            val uy = at[b + 1] - at[a + 1]
            val uz = at[b + 2] - at[a + 2]
            val vx = at[c] - at[a]
            val vy = at[c + 1] - at[a + 1]
            val vz = at[c + 2] - at[a + 2]
            for (point in intArrayOf(a, b, c)) {
                result[point] += uy * vz - uz * vy
                result[point + 1] += uz * vx - ux * vz
                result[point + 2] += ux * vy - uy * vx
            }
        }
        for (i in result.indices step 3) unit(result, i)
        return result
    }

    fun centered(): ScanMesh {
        val (low, high) = bounds()
        val shift = floatArrayOf((low[0] + high[0]) / 2f, low[1], (low[2] + high[2]) / 2f)
        return ScanMesh(
            FloatArray(positions.size) { positions[it] - shift[it % 3] }, normals, colors, triangles
        )
    }

    companion object {
        private const val MIN_PIECE = 60
        private const val SPECK = 0.02f
        private const val SMOOTHING = 3
        private const val STEP_IN = 0.5f
        private const val STEP_OUT = -0.53f

        internal fun unit(numbers: FloatArray, at: Int) {
            val x = numbers[at]
            val y = numbers[at + 1]
            val z = numbers[at + 2]
            val length = sqrt(x * x + y * y + z * z)
            if (length < 1e-12f) {
                numbers[at + 1] = 1f
                return
            }
            numbers[at] = x / length
            numbers[at + 1] = y / length
            numbers[at + 2] = z / length
        }
    }
}
