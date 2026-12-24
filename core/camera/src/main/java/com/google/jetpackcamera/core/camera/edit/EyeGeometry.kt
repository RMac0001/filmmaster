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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// FilmMaster: the arithmetic of Eye Contact. The method and its limits are Icontact's (MIT or
// Apache-2.0, https://github.com/berkayozdemr/icontact). Everything is in pixels from the top left
// of the upright picture; "left" and "right" are the picture's, not the person's.

/** Degrees up, and towards the right of the picture. */
data class Gaze(val up: Float, val right: Float) {
    operator fun plus(other: Gaze) = Gaze(up + other.up, right + other.right)
    operator fun minus(other: Gaze) = Gaze(up - other.up, right - other.right)
    operator fun times(by: Float) = Gaze(up * by, right * by)
    val size get() = hypot(up, right)
}

/** A square of the picture for a model to look at, turned clockwise by [rotation] radians. */
internal data class FaceSquare(
    val centerX: Float,
    val centerY: Float,
    val side: Float,
    val rotation: Float
) {
    /** The corner and the two edges, as [EyeBox] has them. */
    val box: EyeBox
        get() {
            val across = cos(rotation) * side to sin(rotation) * side
            val down = -across.second to across.first
            return EyeBox(
                centerX - (across.first + down.first) / 2,
                centerY - (across.second + down.second) / 2,
                across.first, across.second, down.first, down.second
            )
        }
}

/** A level rectangle in the picture: its top left corner, its top edge and its left edge. */
internal data class EyeBox(
    val x: Float,
    val y: Float,
    val acrossX: Float,
    val acrossY: Float,
    val downX: Float,
    val downY: Float
) {
    fun toPictureX(u: Float, v: Float) = x + u * acrossX + v * downX
    fun toPictureY(u: Float, v: Float) = y + u * acrossY + v * downY

    companion object {
        /** What the warp model expects around the eye corners; null for an eye too small to turn. */
        fun around(eye: Eye): EyeBox? {
            val dx = eye.rightX - eye.leftX
            val dy = eye.rightY - eye.leftY
            val corners = hypot(dx, dy)
            if (!corners.isFinite() || corners < MIN_CORNERS) return null
            val acrossX = dx / CORNER_SHARE
            val acrossY = dy / CORNER_SHARE
            val downX = -acrossY * WARP_HEIGHT / WARP_WIDTH
            val downY = acrossX * WARP_HEIGHT / WARP_WIDTH
            return EyeBox(
                (eye.leftX + eye.rightX - acrossX - downX) / 2,
                (eye.leftY + eye.rightY - acrossY - downY) / 2,
                acrossX, acrossY, downX, downY
            )
        }
    }
}

/** One eye: its corners, the middle of its iris and the iris's width. */
internal data class Eye(
    val leftX: Float,
    val leftY: Float,
    val rightX: Float,
    val rightY: Float,
    val irisX: Float,
    val irisY: Float,
    val irisWidth: Float,
    /** The gap between the lids over the eye's width: about 0.3 open, under 0.1 shut. */
    val open: Float
) {
    /** How far the eyeball is turned, by where the iris sits between the corners. */
    val gaze: Gaze?
        get() {
            val dx = rightX - leftX
            val dy = rightY - leftY
            val length = hypot(dx, dy)
            val radius = irisWidth * EYEBALL_PER_IRIS
            if (length < 1e-3f || !(radius >= 1f)) return null
            val x = irisX - (leftX + rightX) / 2
            val y = irisY - (leftY + rightY) / 2
            fun angle(shift: Float) = degrees(asin((shift / radius).coerceIn(-1f, 1f)))
            return Gaze(
                -angle((y * dx - x * dy) / length) * GAIN_UP,
                angle((x * dx + y * dy) / length) * GAIN_RIGHT
            )
        }
}

/** The 478 points of a face: x, y and depth for each. */
internal class FaceMesh(val points: FloatArray, val score: Float) {
    private fun x(i: Int) = points[3 * i]
    private fun y(i: Int) = points[3 * i + 1]
    private fun gap(a: Int, b: Int) = hypot(x(a) - x(b), y(a) - y(b))

    /** The picture-left eye (0) or the other (1). */
    fun eye(side: Int): Eye {
        val (left, right, iris, top, bottom) = EYE_POINTS[side]
        return Eye(
            x(left), y(left), x(right), y(right), x(iris), y(iris),
            (gap(iris + 1, iris + 3) + gap(iris + 2, iris + 4)) / 2,
            gap(top, bottom) / gap(left, right).coerceAtLeast(1e-6f)
        )
    }

    /** The square the iris model looks at for an eye. */
    fun irisSquare(side: Int): FaceSquare = eye(side).run {
        FaceSquare(
            (leftX + rightX) / 2,
            (leftY + rightY) / 2,
            hypot(rightX - leftX, rightY - leftY) * IRIS_ROOM,
            atan2(rightY - leftY, rightX - leftX)
        )
    }

    /** Puts the middle of an iris, and the points around it with it, somewhere else. */
    fun moveIris(side: Int, x: Float, y: Float) {
        val first = EYE_POINTS[side][2]
        val dx = x - x(first)
        val dy = y - y(first)
        for (i in first..first + 4) {
            points[3 * i] += dx
            points[3 * i + 1] += dy
        }
    }

    /** Which way the head faces, good to a few degrees. */
    val head: Gaze by lazy {
        fun line(from: Int, to: Int) = FloatArray(3) { points[3 * to + it] - points[3 * from + it] }
        fun unit(v: FloatArray): FloatArray {
            val length = hypot(hypot(v[0], v[1]), v[2]).coerceAtLeast(1e-6f)
            return FloatArray(3) { v[it] / length }
        }
        val across = unit(line(LEFT_CHEEK, RIGHT_CHEEK))
        val down = line(FOREHEAD, CHIN)
        val along = down[0] * across[0] + down[1] * across[1] + down[2] * across[2]
        val square = unit(FloatArray(3) { down[it] - across[it] * along })
        val faceX = -(across[1] * square[2] - across[2] * square[1])
        val faceY = -(across[2] * square[0] - across[0] * square[2])
        val faceZ = -(across[0] * square[1] - across[1] * square[0])
        Gaze(degrees(asin((-faceY).coerceIn(-1f, 1f))), degrees(atan2(faceX, -faceZ)))
    }

    /** Where the eyes look, apart from an offset that differs from person to person. */
    val gaze: Gaze?
        get() {
            val eyes = listOfNotNull(eye(0).gaze, eye(1).gaze)
            if (eyes.isEmpty()) return null
            return eyes.reduce(Gaze::plus) * (1f / eyes.size) + head
        }

    /** Where to look for this face in the next frame. */
    fun square(): FaceSquare {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (i in 0 until FACE_POINTS) {
            left = min(left, x(i))
            right = max(right, x(i))
            top = min(top, y(i))
            bottom = max(bottom, y(i))
        }
        val from = EYE_POINTS[0][0]
        val to = EYE_POINTS[1][1]
        return FaceSquare(
            (left + right) / 2,
            (top + bottom) / 2,
            max(right - left, bottom - top) * FACE_ROOM,
            atan2(y(to) - y(from), x(to) - x(from))
        )
    }

    private companion object {
        const val IRIS_ROOM = 2.3f
        const val FOREHEAD = 10
        const val CHIN = 152
        const val LEFT_CHEEK = 234
        const val RIGHT_CHEEK = 454

        // Left corner, right corner, first iris point, upper lid, lower lid.
        val EYE_POINTS = arrayOf(
            intArrayOf(33, 133, 468, 159, 145),
            intArrayOf(362, 263, 473, 386, 374)
        )
    }
}

/**
 * The most certain face among the detector's guesses, or null. [boxes] has 16 numbers for each
 * guess, [scores] one; the answer is in shares of [view].
 */
internal fun bestFace(boxes: FloatArray, scores: FloatArray, view: FaceSquare): FaceSquare? {
    val best = scores.indices.maxBy { scores[it] }
    if (sigmoid(scores[best]) < MIN_FACE) return null
    // Center x and y, width, height, then the two eyes.
    fun decode(i: Int): FloatArray {
        val (anchorX, anchorY) = anchor(i)
        return FloatArray(8) {
            val offset = if (it == 2 || it == 3) 0f else if (it % 2 == 0) anchorX else anchorY
            boxes[16 * i + it] / DETECTOR_SIZE + offset
        }
    }
    val chosen = decode(best)
    val sum = FloatArray(8)
    var total = 0f
    for (i in scores.indices) {
        val score = sigmoid(scores[i])
        if (score < MIN_FACE) continue
        val face = decode(i)
        if (overlap(face, chosen) <= SAME_FACE) continue
        for (k in sum.indices) sum[k] += face[k] * score
        total += score
    }
    for (k in sum.indices) sum[k] /= total
    return FaceSquare(
        view.centerX + (sum[0] - 0.5f) * view.side,
        view.centerY + (sum[1] - 0.5f) * view.side,
        max(sum[2], sum[3]) * view.side * FACE_ROOM,
        atan2(sum[7] - sum[5], sum[6] - sum[4])
    )
}

/** A 16 x 16 grid with 2 guesses a cell, then 8 x 8 with 6. */
private fun anchor(i: Int): Pair<Float, Float> {
    val (grid, cell) = if (i < 512) 16 to i / 2 else 8 to (i - 512) / 6
    return (cell % grid + 0.5f) / grid to (cell / grid + 0.5f) / grid
}

private fun overlap(a: FloatArray, b: FloatArray): Float {
    val width = min(a[0] + a[2] / 2, b[0] + b[2] / 2) - max(a[0] - a[2] / 2, b[0] - b[2] / 2)
    val height = min(a[1] + a[3] / 2, b[1] + b[3] / 2) - max(a[1] - a[3] / 2, b[1] - b[3] / 2)
    if (width <= 0 || height <= 0) return 0f
    return width * height / (a[2] * a[3] + b[2] * b[3] - width * height)
}

/**
 * How much of the turn to make, 0 to 1. A glance far away, a head turned aside, a blink or an
 * unsure face each hold it back.
 */
internal fun eyeStrength(needed: Gaze, head: Gaze, open: Float, score: Float): Float =
    falling(needed.size, 15f, 30f) *
        // The model smears the iris on wider sideways turns.
        falling(abs(needed.right), 5f, 12f) *
        falling(head.size, 20f, 35f) *
        (1 - falling(open, 0.10f, 0.18f)) *
        (1 - falling(score, 0.5f, 0.8f))

private fun falling(value: Float, full: Float, none: Float) =
    ((none - value) / (none - full)).coerceIn(0f, 1f)

/** The "1 Euro" filter: steady while a value rests, quick when it moves. */
internal class SteadyValue(private val minCutoff: Float, private val beta: Float) {
    private var value = Float.NaN
    private var speed = 0f

    fun next(raw: Float, seconds: Float): Float {
        if (value.isNaN()) {
            value = raw
        } else if (seconds > 0) {
            speed += share(1f, seconds) * ((raw - value) / seconds - speed)
            value += share(minCutoff + beta * abs(speed), seconds) * (raw - value)
        }
        return value
    }

    fun reset() {
        value = Float.NaN
        speed = 0f
    }

    private fun share(cutoff: Float, seconds: Float): Float {
        val r = 2 * PI.toFloat() * cutoff * seconds
        return r / (r + 1)
    }
}

internal fun sigmoid(x: Float): Float =
    (1 / (1 + kotlin.math.exp(-x.coerceIn(-50f, 50f))))

private fun degrees(radians: Float) = radians * 180f / PI.toFloat()

internal const val WARP_WIDTH = 96
internal const val WARP_HEIGHT = 64
internal const val DETECTOR_SIZE = 128
internal const val FACE_POINTS = 478
internal const val MIN_FACE = 0.5f

/** A face's square is this much wider than the face. */
private const val FACE_ROOM = 1.5f
private const val SAME_FACE = 0.3f

/** Between the eye corners, as a share of the patch the warp model sees. */
private const val CORNER_SHARE = 0.55f
private const val MIN_CORNERS = 10f

/** An eyeball's radius over its iris's width, on average. */
private const val EYEBALL_PER_IRIS = 12f / 11.7f

// The iris model follows a turned eye only part of the way; these make up for it. Measured on
// portraits whose eyes were turned by known angles.
private const val GAIN_UP = 1.9f
private const val GAIN_RIGHT = 1.2f
