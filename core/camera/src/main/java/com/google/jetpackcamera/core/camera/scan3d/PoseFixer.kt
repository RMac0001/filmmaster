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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** One spot on the object: its place, and the pixels where some photos show it. */
internal class Spot(
    val place: DoubleArray,
    val photos: IntArray,
    val across: FloatArray,
    val down: FloatArray
)

/**
 * FilmMaster: Phase 8, Object mode. ARCore knows where each photo was taken to a few millimeters;
 * matching the same spots across photos gets that down to a fraction of one (bundle adjustment).
 * It goes back and forth: the best places for the spots, then the best places for the photos.
 */
internal object PoseFixer {
    /** Copies of [photos] with better poses. [maps] are first, rough distances for each photo. */
    fun fix(
        photos: List<ObjectPhoto>,
        maps: List<DepthMap?>,
        others: List<List<Int>>
    ): List<ObjectPhoto> {
        val spots = photos.indices.toList().parallelStream()
            .map { i -> maps[i]?.let { spots(photos, i, it, others[i]) }.orEmpty() }
            .toList().flatten()
        val poses = photos.map { photo -> DoubleArray(16) { photo.pose[it].toDouble() } }
        settle(photos.map { it.lens }, poses, spots)
        return photos.mapIndexed { i, photo ->
            photo.at(FloatArray(16) { poses[i][it].toFloat() })
        }
    }

    // ---- Matching ------------------------------------------------------------------------------

    /** Corners of photo [index] found again in at least two of [others]. */
    private fun spots(
        photos: List<ObjectPhoto>,
        index: Int,
        map: DepthMap,
        others: List<Int>
    ): List<Spot> {
        val photo = photos[index]
        val lens = photo.lens
        return corners(photo, map).mapNotNull { (x, y) ->
            val d = map.meters[y * lens.width + x]
            val seen = others.mapNotNull { other ->
                find(photo, photos[other], x, y, d)?.let { other to it }
            }
            if (seen.size < 2) return@mapNotNull null
            val right = (x + 0.5f - lens.cx) / lens.fx * d
            val up = (lens.cy - y - 0.5f) / lens.fy * d
            val p = photo.pose
            Spot(
                DoubleArray(3) { (p[it] * right + p[4 + it] * up - p[8 + it] * d + p[12 + it]).toDouble() },
                intArrayOf(index) + seen.map { it.first },
                floatArrayOf(x + 0.5f) + seen.map { it.second.first },
                floatArrayOf(y + 0.5f) + seen.map { it.second.second }
            )
        }
    }

    /** The most corner-like pixel with a distance in each cell of a grid. */
    private fun corners(photo: ObjectPhoto, map: DepthMap): List<Pair<Int, Int>> {
        val w = photo.lens.width
        val h = photo.lens.height
        val found = ArrayList<Pair<Int, Int>>()
        for (cellY in EDGE until h - EDGE - CELL step CELL) {
            for (cellX in EDGE until w - EDGE - CELL step CELL) {
                var best = LEAST_CORNER
                var at: Pair<Int, Int>? = null
                for (y in cellY until cellY + CELL step 2) {
                    for (x in cellX until cellX + CELL step 2) {
                        if (map.meters[y * w + x] == 0f) continue
                        val score = cornerness(photo.light, w, x, y)
                        if (score > best) {
                            best = score
                            at = x to y
                        }
                    }
                }
                at?.let { found += it }
            }
        }
        return found
    }

    /** The smaller of the two ways the picture changes around a pixel: big only on a corner. */
    private fun cornerness(light: ByteArray, w: Int, x: Int, y: Int): Float {
        var xx = 0f
        var yy = 0f
        var xy = 0f
        for (j in y - 2..y + 2) {
            for (i in x - 2..x + 2) {
                val at = j * w + i
                val dx = ((light[at + 1].toInt() and 255) - (light[at - 1].toInt() and 255)) / 2f
                val dy = ((light[at + w].toInt() and 255) - (light[at - w].toInt() and 255)) / 2f
                xx += dx * dx
                yy += dy * dy
                xy += dx * dy
            }
        }
        val middle = (xx + yy) / 2f
        return (middle - sqrt((xx - yy) * (xx - yy) / 4f + xy * xy)) / 25f
    }

    /** Where [to] shows what is at a pixel of [from], [d] meters away; null when that isn't clear. */
    private fun find(from: ObjectPhoto, to: ObjectPhoto, x: Int, y: Int, d: Float): Pair<Float, Float>? {
        val (turn, shift) = PlaneSweep.toOther(from, to)
        val side = PATCH * 2 + 1
        val mine = FloatArray(side * side)
        val atX = FloatArray(mine.size)
        val atY = FloatArray(mine.size)
        for (j in 0 until side) {
            for (i in 0 until side) {
                val u = x + i - PATCH + 0.5f
                val v = y + j - PATCH + 0.5f
                val n = j * side + i
                mine[n] = (from.light[(y + j - PATCH) * from.lens.width + x + i - PATCH].toInt() and 255).toFloat()
                val z = turn[2] * u + turn[5] * v + turn[8] + shift[2] / d
                if (z <= 0f) return null
                atX[n] = (turn[0] * u + turn[3] * v + turn[6] + shift[0] / d) / z
                atY[n] = (turn[1] * u + turn[4] * v + turn[7] + shift[1] / d) / z
            }
        }
        val average = mine.average().toFloat()
        var varies = 0f
        for (n in mine.indices) {
            mine[n] -= average
            varies += mine[n] * mine[n]
        }
        val scores = FloatArray(SEARCH * SEARCH) { -1f }
        var best = -1
        for (n in scores.indices) {
            scores[n] = same(
                to, mine, varies, atX, atY,
                (n % SEARCH - SEARCH / 2).toFloat(), (n / SEARCH - SEARCH / 2).toFloat()
            )
            if (best < 0 || scores[n] > scores[best]) best = n
        }
        val i = best % SEARCH
        val j = best / SEARCH
        // At the edge of the search, the real place may be outside it.
        if (scores[best] < LEAST_MATCH || i == 0 || j == 0 || i == SEARCH - 1 || j == SEARCH - 1) {
            return null
        }
        fun between(low: Float, high: Float): Float {
            val bend = low + high - 2 * scores[best]
            return if (abs(bend) < 1e-6f) 0f else ((low - high) / (2 * bend)).coerceIn(-0.5f, 0.5f)
        }
        val middle = mine.size / 2
        return atX[middle] + i - SEARCH / 2 + between(scores[best - 1], scores[best + 1]) to
            atY[middle] + j - SEARCH / 2 + between(scores[best - SEARCH], scores[best + SEARCH])
    }

    private fun same(
        to: ObjectPhoto,
        mine: FloatArray,
        varies: Float,
        atX: FloatArray,
        atY: FloatArray,
        dx: Float,
        dy: Float
    ): Float {
        val w = to.lens.width
        val h = to.lens.height
        var sum = 0f
        var squares = 0f
        var both = 0f
        for (n in mine.indices) {
            val x = atX[n] + dx - 0.5f
            val y = atY[n] + dy - 0.5f
            val left = floor(x).toInt()
            val top = floor(y).toInt()
            if (left < 0 || top < 0 || left >= w - 1 || top >= h - 1) return -1f
            val a = x - left
            val b = y - top
            val at = top * w + left
            fun light(i: Int) = (to.light[i].toInt() and 255).toFloat()
            val value = (light(at) * (1 - a) + light(at + 1) * a) * (1 - b) +
                (light(at + w) * (1 - a) + light(at + w + 1) * a) * b
            sum += value
            squares += value * value
            both += value * mine[n]
        }
        val theirs = squares - sum * sum / mine.size
        return if (theirs < 1f || varies < 1f) -1f else both / sqrt(theirs * varies)
    }

    // ---- Settling ------------------------------------------------------------------------------

    /**
     * Moves [spots] and [poses] (column-major, changed in place) until the spots land on the pixels
     * where they were seen. A light pull toward the first poses keeps the size and place.
     */
    fun settle(lenses: List<Lens>, poses: List<DoubleArray>, spots: List<Spot>, rounds: Int = ROUNDS) {
        val first = poses.map { it.copyOf() }
        val seenBy = Array(poses.size) { ArrayList<Pair<Spot, Int>>() }
        spots.forEach { spot -> spot.photos.forEachIndexed { n, photo -> seenBy[photo] += spot to n } }
        repeat(rounds) {
            spots.parallelStream().forEach { spot -> place(lenses, poses, spot) }
            poses.indices.toList().parallelStream().forEach { i ->
                if (seenBy[i].size >= LEAST_SPOTS) aim(lenses[i], poses[i], first[i], seenBy[i])
            }
        }
    }

    /** One step toward the place that fits everything seen of [spot]. */
    private fun place(lenses: List<Lens>, poses: List<DoubleArray>, spot: Spot) {
        val sums = Sums(3)
        val row = DoubleArray(3)
        spot.photos.forEachIndexed { n, photo ->
            val pose = poses[photo]
            look(lenses[photo], pose, spot.place, spot.across[n], spot.down[n]) { miss, x, y, z, weight ->
                for (i in 0..2) row[i] = pose[i] * x + pose[4 + i] * y + pose[8 + i] * z
                sums.add(row, miss, weight)
            }
        }
        val step = sums.solve(0.01) ?: return
        for (i in 0..2) spot.place[i] += step[i]
    }

    /** One step toward the pose that fits every spot this photo shows. */
    private fun aim(lens: Lens, pose: DoubleArray, first: DoubleArray, seen: List<Pair<Spot, Int>>) {
        val sums = Sums(6)
        val row = DoubleArray(6)
        for ((spot, n) in seen) {
            val local = local(pose, spot.place)
            look(lens, pose, spot.place, spot.across[n], spot.down[n]) { miss, x, y, z, weight ->
                // Moving the camera moves the spot the other way; turning it swings the spot.
                row[0] = -x
                row[1] = -y
                row[2] = -z
                row[3] = y * local[2] - z * local[1]
                row[4] = z * local[0] - x * local[2]
                row[5] = x * local[1] - y * local[0]
                sums.add(row, miss, weight)
            }
        }
        // As if this many pixels a meter pulled the camera back to where it started.
        for (axis in 0..2) {
            row.fill(0.0)
            row[axis] = PULL
            val gap = (0..2).sumOf { pose[axis * 4 + it] * (first[12 + it] - pose[12 + it]) }
            sums.add(row, gap * PULL, 1.0)
        }
        val step = sums.solve(1e-6) ?: return
        val moved = DoubleArray(3) { i -> (0..2).sumOf { pose[it * 4 + i] * step[it] } }
        for (i in 0..2) pose[12 + i] += moved[i]
        turn(pose, step[3], step[4], step[5])
    }

    /** Turns [pose] around its own axes by a small rotation vector. */
    private fun turn(pose: DoubleArray, x: Double, y: Double, z: Double) {
        val angle = sqrt(x * x + y * y + z * z)
        if (angle < 1e-12) return
        val a = doubleArrayOf(x / angle, y / angle, z / angle)
        val c = cos(angle)
        val s = sin(angle)
        val spin = Array(3) { row ->
            DoubleArray(3) { column ->
                val cross = when ((column - row + 3) % 3) {
                    1 -> -a[(row + 2) % 3]
                    2 -> a[(row + 1) % 3]
                    else -> 0.0
                }
                (if (row == column) c else 0.0) + (1 - c) * a[row] * a[column] + s * cross
            }
        }
        val old = pose.copyOf()
        for (row in 0..2) {
            for (column in 0..2) {
                pose[column * 4 + row] = (0..2).sumOf { old[it * 4 + row] * spin[it][column] }
            }
        }
    }

    private fun local(pose: DoubleArray, place: DoubleArray) = DoubleArray(3) { axis ->
        (0..2).sumOf { pose[axis * 4 + it] * (place[it] - pose[12 + it]) }
    }

    /**
     * How far off a spot lands, across and down: [use] gets the miss in pixels, how the pixel
     * changes as the spot moves along the camera's x, y and z, and how much to trust it.
     */
    private inline fun look(
        lens: Lens,
        pose: DoubleArray,
        place: DoubleArray,
        across: Float,
        down: Float,
        use: (miss: Double, x: Double, y: Double, z: Double, weight: Double) -> Unit
    ) {
        val (x, y, z) = local(pose, place)
        val d = -z
        if (d < 0.05) return
        val missX = across - (lens.fx * x / d + lens.cx)
        val missY = down - (lens.cy - lens.fy * y / d)
        val miss = sqrt(missX * missX + missY * missY)
        // Far misses are wrong matches, so they count for less and less.
        val weight = if (miss < TRUSTED) 1.0 else (TRUSTED / miss) * (TRUSTED / miss)
        use(missX, lens.fx / d, 0.0, lens.fx * x / (d * d), weight)
        use(missY, 0.0, -lens.fy / d, -lens.fy * y / (d * d), weight)
    }

    /** Least squares for [size] unknowns. */
    private class Sums(private val size: Int) {
        private val left = Array(size) { DoubleArray(size + 1) }

        fun add(row: DoubleArray, value: Double, weight: Double) {
            for (i in 0 until size) {
                for (j in 0 until size) left[i][j] += weight * row[i] * row[j]
                left[i][size] += weight * row[i] * value
            }
        }

        fun solve(damping: Double): DoubleArray? {
            for (i in 0 until size) left[i][i] += left[i][i] * damping + 1e-9
            for (i in 0 until size) {
                val pivot = (i until size).maxBy { abs(left[it][i]) }
                if (abs(left[pivot][i]) < 1e-12) return null
                left[i] = left[pivot].also { left[pivot] = left[i] }
                for (j in i + 1 until size) {
                    val share = left[j][i] / left[i][i]
                    for (k in i..size) left[j][k] -= share * left[i][k]
                }
            }
            val result = DoubleArray(size)
            for (i in size - 1 downTo 0) {
                result[i] = (left[i][size] - (i + 1 until size).sumOf { left[i][it] * result[it] }) /
                    left[i][i]
            }
            return result
        }
    }

    private const val CELL = 16
    private const val EDGE = 8
    private const val LEAST_CORNER = 6f
    private const val PATCH = 5

    /** Pixels searched across and down, around where the pose says the spot should be. */
    private const val SEARCH = 11
    private const val LEAST_MATCH = 0.8f
    private const val LEAST_SPOTS = 12
    private const val ROUNDS = 60
    private const val TRUSTED = 1.0
    private const val PULL = 30.0
}
