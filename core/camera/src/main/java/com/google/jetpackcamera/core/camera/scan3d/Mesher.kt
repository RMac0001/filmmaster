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

import com.google.jetpackcamera.core.camera.scan3d.VoxelGrid.Block
import com.google.jetpackcamera.core.camera.scan3d.VoxelGrid.Companion.CUBES
import com.google.jetpackcamera.core.camera.scan3d.VoxelGrid.Companion.SIDE
import kotlin.math.abs

/**
 * FilmMaster: Phase 8, 3D Scan. Draws the surface through a [VoxelGrid] with surface nets: one
 * point in every cell the surface crosses, and four cells around a crossed edge make two triangles.
 */
internal class Mesher(private val grid: VoxelGrid, private val minWeight: Int) {
    private val positions = Floats()
    private val normals = Floats()
    private val colors = Ints()
    private val triangles = Ints()

    /** The block being worked on and its neighbors one further along x (1), y (2) and z (4). */
    private val near = arrayOfNulls<Block>(8)
    private val corner = FloatArray(8)

    fun build(): ScanMesh {
        val work = grid.blocks.values.filter { block ->
            block.vertex.fill(-1)
            gather(block)
            // The surface crosses only between something behind it and something in front.
            near.any { it != null && it.nearest < 0f } && near.any { it != null && it.farthest > 0f }
        }
        for (block in work) {
            gather(block)
            for (index in 0 until CUBES) addPoint(block, index)
        }
        for (block in work) {
            gather(block)
            for (index in 0 until CUBES) addFaces(block, index)
        }
        return ScanMesh(
            positions.toArray(), normals.toArray(), colors.toArray(), triangles.toArray()
        )
    }

    private fun gather(block: Block) {
        near[0] = block
        for (n in 1..7) {
            near[n] = grid.blocks[
                VoxelGrid.key(block.x + (n and 1), block.y + (n shr 1 and 1), block.z + (n shr 2))
            ]
        }
    }

    private fun blockAt(x: Int, y: Int, z: Int): Block? =
        near[(x shr 3) or (y shr 3 shl 1) or (z shr 3 shl 2)]

    private fun indexAt(x: Int, y: Int, z: Int) = (x and 7) or (y and 7 shl 3) or (z and 7 shl 6)

    private fun addPoint(block: Block, index: Int) {
        val x = index and 7
        val y = index shr 3 and 7
        val z = index shr 6
        var inside = 0
        var closest = Float.MAX_VALUE
        var color = 0
        for (c in 0..7) {
            val cx = x + (c and 1)
            val cy = y + (c shr 1 and 1)
            val cz = z + (c shr 2)
            val from = blockAt(cx, cy, cz) ?: return
            val at = indexAt(cx, cy, cz)
            if (from.weight[at] < minWeight) return
            val distance = from.distance[at]
            corner[c] = distance
            if (distance < 0f) inside++
            if (from.colorWeight[at] > 0 && abs(distance) < closest) {
                closest = abs(distance)
                color = from.color[at]
            }
        }
        if (inside == 0 || inside == 8) return
        var sx = 0f
        var sy = 0f
        var sz = 0f
        var crossings = 0
        for (axis in 0..2) {
            val step = 1 shl axis
            for (a in 0..7) {
                if (a and step != 0) continue
                val b = a or step
                if (corner[a] < 0f == corner[b] < 0f) continue
                val along = corner[a] / (corner[a] - corner[b])
                sx += (a and 1) + if (axis == 0) along else 0f
                sy += (a shr 1 and 1) + if (axis == 1) along else 0f
                sz += (a shr 2) + if (axis == 2) along else 0f
                crossings++
            }
        }
        block.vertex[index] = colors.size
        positions.add((block.x * SIDE + x + sx / crossings) * grid.voxel)
        positions.add((block.y * SIDE + y + sy / crossings) * grid.voxel)
        positions.add((block.z * SIDE + z + sz / crossings) * grid.voxel)
        val normal = FloatArray(3)
        for (c in 0..7) {
            for (axis in 0..2) {
                normal[axis] += if (c and (1 shl axis) != 0) corner[c] else -corner[c]
            }
        }
        ScanMesh.unit(normal, 0)
        normal.forEach(normals::add)
        colors.add(color)
    }

    private fun addFaces(block: Block, index: Int) {
        if (block.weight[index] < minWeight) return
        val here = block.distance[index] < 0f
        val x = index and 7
        val y = index shr 3 and 7
        val z = index shr 6
        for (axis in 0..2) {
            val nx = x + if (axis == 0) 1 else 0
            val ny = y + if (axis == 1) 1 else 0
            val nz = z + if (axis == 2) 1 else 0
            val next = blockAt(nx, ny, nz) ?: continue
            val at = indexAt(nx, ny, nz)
            if (next.weight[at] < minWeight || next.distance[at] < 0f == here) continue
            // The other two axes, in the order that turns counterclockwise around this one.
            val b = (axis + 1) % 3
            val c = (axis + 2) % 3
            val one = block.vertex[index]
            val two = cell(block, x, y, z, b, -1)
            val three = cell(block, x, y, z, b, c)
            val four = cell(block, x, y, z, c, -1)
            if (one < 0 || two < 0 || three < 0 || four < 0) continue
            if (here) face(one, two, three, four) else face(four, three, two, one)
        }
    }

    private fun face(a: Int, b: Int, c: Int, d: Int) {
        triangles.add(a)
        triangles.add(b)
        triangles.add(c)
        triangles.add(a)
        triangles.add(c)
        triangles.add(d)
    }

    /** The point of the cell one back along [first], and along [second] unless that is -1. */
    private fun cell(block: Block, x: Int, y: Int, z: Int, first: Int, second: Int): Int {
        val cx = x - if (first == 0 || second == 0) 1 else 0
        val cy = y - if (first == 1 || second == 1) 1 else 0
        val cz = z - if (first == 2 || second == 2) 1 else 0
        val from = if (cx >= 0 && cy >= 0 && cz >= 0) {
            block
        } else {
            grid.blocks[
                VoxelGrid.key(
                    block.x + (cx shr 3), block.y + (cy shr 3), block.z + (cz shr 3)
                )
            ] ?: return -1
        }
        return from.vertex[indexAt(cx, cy, cz)]
    }
}

/** The surface through what this grid has seen at least [minWeight] times. */
fun VoxelGrid.mesh(minWeight: Int = 2): ScanMesh = Mesher(this, minWeight).build()

private class Floats {
    private var data = FloatArray(1024)
    private var size = 0

    fun add(value: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun toArray(): FloatArray = data.copyOf(size)
}

private class Ints {
    private var data = IntArray(1024)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun toArray(): IntArray = data.copyOf(size)
}
