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
package com.google.jetpackcamera.core.camera.ardoodle

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** FilmMaster: a rounded tube through a stroke's points, for drawing it as a solid thing. */
internal object Tube {
    const val SIDES = 8

    /** Position and normal. */
    const val FLOATS_PER_VERTEX = 6

    /** Rings of [SIDES] vertices, closed to a point at both ends. [points] is x, y, z in turn. */
    fun vertices(points: List<FloatArray>, radius: Float): FloatArray {
        if (points.isEmpty()) return FloatArray(0)
        val path = rounded(points, radius)
        val out = FloatArray(path.size * SIDES * FLOATS_PER_VERTEX)
        var side = floatArrayOf(1f, 0f, 0f)
        var o = 0
        for (i in path.indices) {
            val along = unit(minus(path[minOf(i + 1, path.lastIndex)].at, path[maxOf(i - 1, 0)].at))
                ?: floatArrayOf(0f, 0f, 1f)
            // Carry the last ring's direction along, so the tube doesn't twist.
            val flat = minus(side, times(along, dot(side, along)))
            side = unit(flat) ?: unit(cross(along, floatArrayOf(0f, 1f, 0f)))
                ?: unit(cross(along, floatArrayOf(1f, 0f, 0f)))!!
            val up = cross(along, side)
            for (s in 0 until SIDES) {
                val angle = 2 * PI * s / SIDES
                val c = cos(angle).toFloat()
                val d = sin(angle).toFloat()
                for (k in 0..2) {
                    val n = side[k] * c + up[k] * d
                    out[o + k] = path[i].at[k] + n * path[i].radius
                    out[o + 3 + k] = n
                }
                o += FLOATS_PER_VERTEX
            }
        }
        return out
    }

    /** Triangles joining each ring to the next. */
    fun indices(vertexFloats: Int): IntArray {
        val rings = vertexFloats / FLOATS_PER_VERTEX / SIDES
        if (rings < 2) return IntArray(0)
        val out = IntArray((rings - 1) * SIDES * 6)
        var o = 0
        for (r in 0 until rings - 1) for (s in 0 until SIDES) {
            val a = r * SIDES + s
            val b = r * SIDES + (s + 1) % SIDES
            for (index in intArrayOf(a, b, a + SIDES, b, b + SIDES, a + SIDES)) out[o++] = index
        }
        return out
    }

    private class Ring(val at: FloatArray, val radius: Float)

    /** Adds shrinking rings at both ends, so they look rounded. */
    private fun rounded(points: List<FloatArray>, radius: Float): List<Ring> {
        val first = points.first()
        val last = points.last()
        val start = points.firstNotNullOfOrNull { unit(minus(first, it)) } ?: floatArrayOf(-1f, 0f, 0f)
        val end = points.asReversed().firstNotNullOfOrNull { unit(minus(last, it)) }
            ?: floatArrayOf(1f, 0f, 0f)
        fun cap(at: FloatArray, out: FloatArray, step: Int): Ring {
            val angle = PI / 2 * step / CAP_RINGS
            return Ring(plus(at, times(out, radius * sin(angle).toFloat())), radius * cos(angle).toFloat())
        }
        return (CAP_RINGS downTo 1).map { cap(first, start, it) } +
            points.map { Ring(it, radius) } +
            (1..CAP_RINGS).map { cap(last, end, it) }
    }

    private const val CAP_RINGS = 3

    private fun minus(a: FloatArray, b: FloatArray) = FloatArray(3) { a[it] - b[it] }
    private fun plus(a: FloatArray, b: FloatArray) = FloatArray(3) { a[it] + b[it] }
    private fun times(a: FloatArray, by: Float) = FloatArray(3) { a[it] * by }
    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
    )

    private fun unit(a: FloatArray): FloatArray? {
        val length = sqrt(dot(a, a))
        return if (length < 1e-5f) null else times(a, 1f / length)
    }
}
