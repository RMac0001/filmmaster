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

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A pinhole camera: focal lengths and center in pixels of a [width] by [height] picture. */
class Lens(
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
    val width: Int,
    val height: Int
) {
    fun scaledTo(w: Int, h: Int): Lens {
        val x = w.toFloat() / width
        val y = h.toFloat() / height
        return Lens(fx * x, fy * y, cx * x, cy * y, w, h)
    }
}

/** Distances in millimeters along the camera's axis, 0 when unknown, and how sure each is. */
class DepthPicture(val millimeters: ShortArray, val sureness: ByteArray, val lens: Lens)

/** A color picture; [rgb] takes a pixel and returns 0xRRGGBB. */
class ColorPicture(val lens: Lens, val rgb: (x: Int, y: Int) -> Int)

/**
 * FilmMaster: Phase 8, 3D Scan. Fuses many rough depth pictures into one solid: space is cut into
 * [voxel]-sized cubes near surfaces, each keeping its average signed distance to the surface and
 * its average color (a truncated signed distance field). Cubes are kept in blocks of 8 x 8 x 8,
 * made only where something was seen. Not thread safe.
 */
class VoxelGrid(
    val voxel: Float,
    private val maxBlocks: Int = MAX_BLOCKS,
    leastTruncation: Float = MIN_TRUNCATION
) {
    internal class Block(val x: Int, val y: Int, val z: Int) {
        /** Distance to the surface as a share of [truncation]: positive in front, up to 1. */
        val distance = FloatArray(CUBES) { 1f }
        val weight = ByteArray(CUBES)
        val color = IntArray(CUBES)
        val colorWeight = ByteArray(CUBES)
        val vertex = IntArray(CUBES)
        var nearest = 1f
        var farthest = 1f
    }

    internal val blocks = HashMap<Long, Block>()

    /** How far around a surface distances are kept; wider than the depth's own error. */
    private val truncation = max(voxel * 4f, leastTruncation)
    private val blockSize = voxel * SIDE
    private val touched = LinkedHashSet<Block>()

    /** Whether there is no room for more; what is there still improves. */
    var full = false
        private set

    /**
     * Adds a depth picture, seen from [pose] (a column-major matrix from the camera, which looks
     * along -z with y up, to the scan). Distances past [farthest] meters are left out.
     */
    fun add(depth: DepthPicture, color: ColorPicture?, pose: FloatArray, farthest: Float) {
        findBlocks(depth, pose, farthest)
        val shift = FloatArray(3) { row ->
            -(pose[row * 4] * pose[12] + pose[row * 4 + 1] * pose[13] + pose[row * 4 + 2] * pose[14])
        }
        for (block in touched) update(block, depth, color, pose, shift, farthest)
        touched.clear()
    }

    private fun findBlocks(depth: DepthPicture, pose: FloatArray, farthest: Float) {
        val lens = depth.lens
        val step = max(1, sqrt(lens.width * lens.height / MAX_SAMPLES.toFloat()).toInt())
        val point = FloatArray(3)
        for (v in step / 2 until lens.height step step) {
            for (u in step / 2 until lens.width step step) {
                val d = depthAt(depth, u, v)
                if (d <= NEAREST || d > farthest) continue
                val right = (u + 0.5f - lens.cx) / lens.fx
                val up = (lens.cy - v - 0.5f) / lens.fy
                var along = d - truncation
                while (along <= d + truncation) {
                    for (i in 0..2) {
                        point[i] = pose[i] * right * along + pose[4 + i] * up * along -
                            pose[8 + i] * along + pose[12 + i]
                    }
                    blockFor(
                        floor(point[0] / blockSize).toInt(),
                        floor(point[1] / blockSize).toInt(),
                        floor(point[2] / blockSize).toInt()
                    )?.let { touched += it }
                    along += blockSize / 2f
                }
            }
        }
    }

    private fun blockFor(x: Int, y: Int, z: Int): Block? {
        val key = key(x, y, z)
        blocks[key]?.let { return it }
        if (blocks.size >= maxBlocks) {
            full = true
            return null
        }
        return Block(x, y, z).also { blocks[key] = it }
    }

    private fun update(
        block: Block,
        depth: DepthPicture,
        color: ColorPicture?,
        pose: FloatArray,
        shift: FloatArray,
        farthest: Float
    ) {
        val lens = depth.lens
        var nearest = 1f
        var furthest = -1f
        for (index in 0 until CUBES) {
            val wx = (block.x * SIDE + (index and 7)) * voxel
            val wy = (block.y * SIDE + (index shr 3 and 7)) * voxel
            val wz = (block.z * SIDE + (index shr 6)) * voxel
            // The turn undone on the point, plus the shift, gives the camera's view of it.
            val away = -(pose[8] * wx + pose[9] * wy + pose[10] * wz + shift[2])
            if (away > NEAREST) {
                val right = (pose[0] * wx + pose[1] * wy + pose[2] * wz + shift[0]) / away
                val up = (pose[4] * wx + pose[5] * wy + pose[6] * wz + shift[1]) / away
                val u = floor(lens.fx * right + lens.cx).toInt()
                val v = floor(lens.cy - lens.fy * up).toInt()
                if (u in 0 until lens.width && v in 0 until lens.height) {
                    val d = depthAt(depth, u, v)
                    val gap = d - away
                    if (d > NEAREST && d <= farthest && gap >= -truncation) {
                        val old = block.weight[index].toInt()
                        val share = 1f / (old + 1)
                        block.distance[index] +=
                            (min(1f, gap / truncation) - block.distance[index]) * share
                        if (old < MAX_WEIGHT) block.weight[index] = (old + 1).toByte()
                        if (color != null && abs(gap) < max(voxel * 2f, truncation / 2f)) {
                            paint(block, index, color, right, up)
                        }
                    }
                }
            }
            nearest = min(nearest, block.distance[index])
            furthest = max(furthest, block.distance[index])
        }
        block.nearest = nearest
        block.farthest = furthest
    }

    private fun paint(block: Block, index: Int, picture: ColorPicture, right: Float, up: Float) {
        val lens = picture.lens
        val u = floor(lens.fx * right + lens.cx).toInt()
        val v = floor(lens.cy - lens.fy * up).toInt()
        if (u !in 0 until lens.width || v !in 0 until lens.height) return
        val new = picture.rgb(u, v)
        val old = block.color[index]
        val weight = block.colorWeight[index].toInt()
        fun mix(bits: Int): Int {
            val before = old shr bits and 255
            return ((before * weight + (new shr bits and 255)) / (weight + 1)) shl bits
        }
        block.color[index] = mix(16) or mix(8) or mix(0)
        if (weight < MAX_COLOR_WEIGHT) block.colorWeight[index] = (weight + 1).toByte()
    }

    private fun depthAt(depth: DepthPicture, u: Int, v: Int): Float {
        val at = v * depth.lens.width + u
        if (depth.sureness[at].toInt() and 255 < MIN_SURENESS) return 0f
        return (depth.millimeters[at].toInt() and 0xFFFF) / 1000f
    }

    internal companion object {
        const val SIDE = 8
        const val CUBES = SIDE * SIDE * SIDE
        const val MAX_WEIGHT = 60

        /** Enough blocks for a big room in 3 cm cubes; about 90 MB. */
        const val MAX_BLOCKS = 16_000
        private const val MAX_COLOR_WEIGHT = 20
        private const val MAX_SAMPLES = 40_000
        const val MIN_SURENESS = 100
        private const val MIN_TRUNCATION = 0.03f
        private const val NEAREST = 0.1f
        private const val BITS = 21
        private const val MASK = (1L shl BITS) - 1

        fun key(x: Int, y: Int, z: Int): Long =
            (x.toLong() and MASK) or ((y.toLong() and MASK) shl BITS) or
                ((z.toLong() and MASK) shl 2 * BITS)
    }
}
