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

import kotlin.math.max
import kotlin.math.min

// FilmMaster: where the eraser works. Plain numbers, kept apart from the drawing for testing.

/** A box in whole pixels; [right] and [bottom] are just outside it. */
internal data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top

    fun grown(by: Int) = Box(left - by, top - by, right + by, bottom + by)
    fun meets(other: Box) =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
    fun joined(other: Box) = Box(
        min(left, other.left), min(top, other.top),
        max(right, other.right), max(bottom, other.bottom)
    )
}

/**
 * The marked spots of a [width] x [height] mask, as boxes. Spots closer than [gap] count as one, so
 * each is filled with sharp surroundings of its own instead of one big soft patch.
 */
internal fun markedBoxes(mask: BooleanArray, width: Int, height: Int, gap: Int): List<Box> {
    val seen = BooleanArray(mask.size)
    val queue = IntArray(mask.size)
    val boxes = mutableListOf<Box>()
    for (start in mask.indices) {
        if (!mask[start] || seen[start]) continue
        var head = 0
        var tail = 0
        queue[tail++] = start
        seen[start] = true
        var box = Box(start % width, start / width, start % width + 1, start / width + 1)
        while (head < tail) {
            val at = queue[head++]
            val x = at % width
            val y = at / width
            box = Box(
                min(box.left, x), min(box.top, y), max(box.right, x + 1), max(box.bottom, y + 1)
            )
            for (ny in max(0, y - 1)..min(height - 1, y + 1)) {
                for (nx in max(0, x - 1)..min(width - 1, x + 1)) {
                    val next = ny * width + nx
                    if (mask[next] && !seen[next]) {
                        seen[next] = true
                        queue[tail++] = next
                    }
                }
            }
        }
        boxes += box
    }
    var i = 0
    while (i < boxes.size) {
        val other = (i + 1 until boxes.size).firstOrNull { boxes[i].grown(gap).meets(boxes[it]) }
        if (other == null) {
            i++
        } else {
            val joined = boxes[i].joined(boxes.removeAt(other))
            boxes[i] = joined
            // It may reach ones passed before.
            i = 0
        }
    }
    return boxes
}

/**
 * [mask] ([size] x [size], 0 to 1) grown by [radius] in every direction. The eraser needs the edge of
 * a thing covered too, or it draws the thing back.
 */
internal fun grownMask(mask: FloatArray, size: Int, radius: Int): FloatArray {
    fun pass(source: FloatArray, step: Int, across: Boolean): FloatArray =
        FloatArray(source.size) { i ->
            val at = if (across) i % size else i / size
            var most = 0f
            for (d in max(-step, -at)..min(step, size - 1 - at)) {
                most = max(most, source[i + if (across) d else d * size])
            }
            most
        }
    return pass(pass(mask, radius, true), radius, false)
}

/** [mask] softened by a box of [radius] each way. */
internal fun softMask(mask: FloatArray, size: Int, radius: Int): FloatArray {
    fun pass(source: FloatArray, across: Boolean): FloatArray = FloatArray(source.size) { i ->
        val at = if (across) i % size else i / size
        var sum = 0f
        for (d in -radius..radius) {
            val to = (at + d).coerceIn(0, size - 1) - at
            sum += source[i + if (across) to else to * size]
        }
        sum / (2 * radius + 1)
    }
    return pass(pass(mask, true), false)
}
