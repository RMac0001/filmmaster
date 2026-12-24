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
import kotlin.math.acos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * FilmMaster: Phase 8, Object mode. Makes a model from photos taken around an object: distances
 * for each photo ([PlaneSweep]), better places for the photos ([PoseFixer]), distances again, and
 * those that other photos agree with fused in a [VoxelGrid].
 */
internal object ObjectBuilder {
    /**
     * Whatever lies within [radius] meters of [center] is the object. [onProgress] gets 0 to 1.
     * Takes about a minute for 40 photos, on a thread without a GL context.
     */
    fun build(
        photos: List<ObjectPhoto>,
        center: FloatArray,
        radius: Float,
        onProgress: (Float) -> Unit
    ): ScanMesh? {
        val others = photos.indices.map { neighbors(photos, it, center) }
        val rough = sweep(photos, others, center, radius) { onProgress(it * 0.4f) }
        val fixed = PoseFixer.fix(photos, rough, others)
        val maps = sweep(fixed, others, center, radius) { onProgress(0.5f + it * 0.4f) }
        val voxel = radius / DETAIL
        val grid = VoxelGrid(voxel, leastTruncation = voxel * 4f)
        fixed.forEachIndexed { i, photo ->
            onProgress(0.9f + 0.1f * i / photos.size)
            val map = maps[i] ?: return@forEachIndexed
            val agreed = agreed(fixed, maps, i, others[i], center, radius)
            grid.add(
                DepthPicture(agreed, ByteArray(agreed.size) { -1 }, map.lens),
                ColorPicture(photo.lens) { x, y -> photo.colors[y * photo.lens.width + x] },
                photo.pose,
                FARTHEST
            )
        }
        onProgress(1f)
        return grid.mesh().finished().takeIf { it.triangles.isNotEmpty() }
    }

    private fun sweep(
        photos: List<ObjectPhoto>,
        others: List<List<Int>>,
        center: FloatArray,
        radius: Float,
        onProgress: (Float) -> Unit
    ): List<DepthMap?> = PlaneSweep(photos).use { sweep ->
        photos.indices.map { i ->
            onProgress(i.toFloat() / photos.size)
            if (others[i].isEmpty()) return@map null
            val middle = away(photos[i], center)
            sweep.depth(i, others[i], max(NEAREST, middle - radius), middle + radius)
        }
    }

    /** The photos to compare with: far enough apart to tell distance, near enough to look alike. */
    fun neighbors(photos: List<ObjectPhoto>, index: Int, center: FloatArray): List<Int> {
        val from = direction(photos[index].eye, center)
        return photos.indices.filter { it != index }
            .map { it to angle(from, direction(photos[it].eye, center)) }
            .filter { (_, angle) -> angle in MIN_ANGLE..MAX_ANGLE }
            .sortedBy { (_, angle) -> abs(angle - BEST_ANGLE) }
            .take(PlaneSweep.MAX_OTHERS)
            .map { it.first }
    }

    /** Photo [index]'s distances in millimeters where at least two other photos found the same. */
    private fun agreed(
        photos: List<ObjectPhoto>,
        maps: List<DepthMap?>,
        index: Int,
        others: List<Int>,
        center: FloatArray,
        radius: Float
    ): ShortArray {
        val photo = photos[index]
        val lens = photo.lens
        val pose = photo.pose
        val meters = maps[index]!!.meters
        val needed = if (others.size > 1) 2 else 1
        val point = FloatArray(3)
        return ShortArray(meters.size) { at ->
            val d = meters[at]
            if (d == 0f) return@ShortArray 0
            val x = (at % lens.width + 0.5f - lens.cx) / lens.fx * d
            val y = (lens.cy - at / lens.width - 0.5f) / lens.fy * d
            for (i in 0..2) point[i] = pose[i] * x + pose[4 + i] * y - pose[8 + i] * d + pose[12 + i]
            if (distance(point, center) > radius) return@ShortArray 0
            val votes = others.count { other -> sees(photos[other], maps[other], point) }
            if (votes >= needed) (d * 1000f).toInt().toShort() else 0
        }
    }

    private fun sees(photo: ObjectPhoto, map: DepthMap?, point: FloatArray): Boolean {
        val pose = photo.pose
        val lens = photo.lens
        fun along(axis: Int) = (0..2).sumOf {
            (pose[axis * 4 + it] * (point[it] - pose[12 + it])).toDouble()
        }.toFloat()
        val d = -along(2)
        if (map == null || d <= NEAREST) return false
        val u = floor(lens.fx * along(0) / d + lens.cx).toInt()
        val v = floor(lens.cy - lens.fy * along(1) / d).toInt()
        if (u !in 0 until lens.width || v !in 0 until lens.height) return false
        return abs(map.meters[v * lens.width + u] - d) < d * AGREEMENT
    }

    /** How far [point] is from a photo along the way it looks. */
    private fun away(photo: ObjectPhoto, point: FloatArray): Float = -(0..2).sumOf {
        (photo.pose[8 + it] * (point[it] - photo.pose[12 + it])).toDouble()
    }.toFloat()

    fun direction(from: FloatArray, to: FloatArray): FloatArray {
        val length = distance(from, to).coerceAtLeast(1e-6f)
        return FloatArray(3) { (to[it] - from[it]) / length }
    }

    /** Between two directions, in degrees. */
    fun angle(a: FloatArray, b: FloatArray): Float = Math.toDegrees(
        acos((0..2).sumOf { (a[it] * b[it]).toDouble() }.coerceIn(-1.0, 1.0))
    ).toFloat()

    fun distance(a: FloatArray, b: FloatArray): Float =
        sqrt((0..2).sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() }).toFloat()

    /** Voxels from the middle of the object to its edge. */
    private const val DETAIL = 90f
    private const val NEAREST = 0.1f
    private const val FARTHEST = 10f
    private const val MIN_ANGLE = 6f
    private const val MAX_ANGLE = 40f
    private const val BEST_ANGLE = 15f

    /** How much two photos' distances may differ, as a share of the distance. */
    private const val AGREEMENT = 0.012f
}
