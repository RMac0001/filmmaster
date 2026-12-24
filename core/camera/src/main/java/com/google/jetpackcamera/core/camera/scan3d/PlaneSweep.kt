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

import android.opengl.GLES30
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.framebuffer
import com.google.jetpackcamera.core.camera.portrait.texture2d
import java.nio.ByteBuffer

/** Distances along a photo's axis in meters, 0 where none was found. */
internal class DepthMap(val meters: FloatArray, val lens: Lens)

/**
 * FilmMaster: Phase 8, Object mode. Finds how far everything in a photo is by comparing it with
 * photos taken from nearby (plane-sweep stereo on the GPU): for each of many distances, the other
 * photos are laid over this one as if everything were that far away, and each spot keeps the
 * distance where they match best. Make, use and close it on one thread.
 */
internal class PlaneSweep(private val photos: List<ObjectPhoto>) : AutoCloseable {
    private val core = EglCore()
    private val width = photos[0].lens.width
    private val height = photos[0].lens.height
    private val sweep = core.program(COMMON + SWEEP)
    private val refine = core.program(COMMON + REFINE)
    private val array: Int
    private val textures = IntArray(2)
    private val targets = IntArray(2)
    private val pixels = ByteBuffer.allocateDirect(width * height * 4)

    init {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        array = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, array)
        GLES30.glTexStorage3D(
            GLES30.GL_TEXTURE_2D_ARRAY, 1, GLES30.GL_R8, width, height, photos.size
        )
        val linear = GLES30.GL_LINEAR
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_MIN_FILTER, linear)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_MAG_FILTER, linear)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        photos.forEachIndexed { i, photo ->
            val bytes = ByteBuffer.allocateDirect(photo.light.size).put(photo.light)
            bytes.rewind()
            GLES30.glTexSubImage3D(
                GLES30.GL_TEXTURE_2D_ARRAY, 0, 0, 0, i, width, height, 1,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, bytes
            )
        }
        for (i in 0..1) {
            textures[i] = texture2d(
                GLES30.GL_RGBA8, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
            )
            // The first holds two-byte numbers, which can't be blended with their neighbors.
            for (filter in intArrayOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) {
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, filter, GLES30.GL_NEAREST)
            }
            targets[i] = framebuffer(textures[i])
        }
        // The depth test keeps the best match: a better one counts as nearer.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targets[0])
        GLES30.glGenRenderbuffers(1, ids, 0)
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, ids[0])
        GLES30.glRenderbufferStorage(
            GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, width, height
        )
        GLES30.glFramebufferRenderbuffer(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, ids[0]
        )
        GLES30.glViewport(0, 0, width, height)
    }

    /** Distances from [near] to [far] meters for photo [index], compared with photos [others]. */
    fun depth(index: Int, others: List<Int>, near: Float, far: Float): DepthMap {
        val low = 1f / far
        val step = (1f / near - low) / (PLANES - 1)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targets[0])
        GLES30.glUseProgram(sweep)
        prepare(sweep, index, others, low, step)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val plane = GLES30.glGetUniformLocation(sweep, "plane")
        for (i in 0 until PLANES) {
            GLES30.glUniform1f(plane, i.toFloat())
            core.draw(sweep)
            // Small helpings, so the rest of the phone gets its turn on the GPU.
            if (i % 8 == 7) GLES30.glFinish()
        }
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targets[1])
        GLES30.glUseProgram(refine)
        prepare(refine, index, others, low, step)
        bindSampler(refine, "best", 1, GLES30.GL_TEXTURE_2D, textures[0])
        core.draw(refine)
        pixels.rewind()
        GLES30.glReadPixels(
            0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels
        )
        val meters = FloatArray(width * height)
        for (i in meters.indices) {
            val at = i * 4
            val match = (pixels.get(at + 2).toInt() and 255) / 255f
            val detail = pixels.get(at + 3).toInt() and 255
            if (match < MIN_MATCH || detail < MIN_DETAIL) continue
            val whole = (pixels.get(at).toInt() and 255) * 256 + (pixels.get(at + 1).toInt() and 255)
            val position = whole / 65535f * (PLANES - 1)
            // The first and last mean "beyond the range".
            if (position < 1f || position > PLANES - 2f) continue
            meters[i] = 1f / (low + position * step)
        }
        return DepthMap(meters, photos[index].lens)
    }

    private fun prepare(program: Int, index: Int, others: List<Int>, low: Float, step: Float) {
        fun at(name: String) = GLES30.glGetUniformLocation(program, name)
        bindSampler(program, "photos", 0, GLES30.GL_TEXTURE_2D_ARRAY, array)
        GLES30.glUniform2f(at("size"), width.toFloat(), height.toFloat())
        GLES30.glUniform1f(at("self"), index.toFloat())
        GLES30.glUniform1i(at("count"), others.size)
        GLES30.glUniform1f(at("low"), low)
        GLES30.glUniform1f(at("span"), step)
        GLES30.glUniform1f(at("planes"), PLANES.toFloat())
        others.forEachIndexed { i, other ->
            val (turn, shift) = toOther(photos[index], photos[other])
            GLES30.glUniform1f(at("layer[$i]"), other.toFloat())
            GLES30.glUniformMatrix3fv(at("turn[$i]"), 1, false, turn, 0)
            GLES30.glUniform3fv(at("shift[$i]"), 1, shift, 0)
        }
    }

    override fun close() = core.release()

    companion object {
        const val PLANES = 128
        const val MAX_OTHERS = 4
        private const val MIN_MATCH = 0.6f
        private const val MIN_DETAIL = 6

        /**
         * A column-major matrix T and a shift s such that T * (u, v, 1) + s / distance is where
         * [from]'s pixel lands in [to], times the last number.
         */
        fun toOther(from: ObjectPhoto, to: ObjectPhoto): Pair<FloatArray, FloatArray> {
            val a = from.pose
            val b = to.pose
            val f = from.lens
            val t = to.lens
            // From one camera to the other: b's turn undone, after a's.
            fun turn(row: Int, column: Int) =
                (0..2).sumOf { (b[row * 4 + it] * a[column * 4 + it]).toDouble() }
            fun gap(row: Int) =
                (0..2).sumOf { (b[row * 4 + it] * (a[12 + it] - b[12 + it])).toDouble() }
            // Columns: what u, v and 1 each add to the direction seen from the first camera.
            val rays = Array(3) { row ->
                doubleArrayOf(
                    turn(row, 0) / f.fx,
                    -turn(row, 1) / f.fy,
                    -turn(row, 0) * f.cx / f.fx + turn(row, 1) * f.cy / f.fy - turn(row, 2)
                )
            }
            fun project(x: Double, y: Double, z: Double) = floatArrayOf(
                (t.fx * x - t.cx * z).toFloat(), (-t.cy * z - t.fy * y).toFloat(), (-z).toFloat()
            )
            val matrix = FloatArray(9)
            for (column in 0..2) {
                project(rays[0][column], rays[1][column], rays[2][column])
                    .copyInto(matrix, column * 3)
            }
            return matrix to project(gap(0), gap(1), gap(2))
        }

        private const val COMMON = """#version 300 es
precision highp float;
precision highp sampler2DArray;
uniform sampler2DArray photos;
uniform vec2 size;
uniform float self;
uniform int count;
uniform float layer[4];
uniform mat3 turn[4];
uniform vec3 shift[4];
uniform float low;
uniform float span;
uniform float planes;
out vec4 result;
const int REACH = 2;
const float GAP = 1.5;
const float SPOTS = 25.0;

// How this spot and its surroundings vary: x the average, y the variation.
vec2 own(vec2 p) {
    float sum = 0.0;
    float squares = 0.0;
    for (int j = -REACH; j <= REACH; j++) for (int i = -REACH; i <= REACH; i++) {
        float v = texture(photos, vec3((p + vec2(i, j) * GAP) / size, self)).r;
        sum += v;
        squares += v * v;
    }
    sum /= SPOTS;
    return vec2(sum, max(squares / SPOTS - sum * sum, 0.0));
}

// How well the other photos match at this distance, -1 to 1: the better half of them, because
// something may stand in the way in the rest.
float match(vec2 p, float inverse, vec2 mine) {
    float first = -1.0;
    float second = -1.0;
    for (int k = 0; k < count; k++) {
        float sum = 0.0;
        float squares = 0.0;
        float both = 0.0;
        bool seen = true;
        for (int j = -REACH; j <= REACH; j++) for (int i = -REACH; i <= REACH; i++) {
            vec2 q = p + vec2(i, j) * GAP;
            vec3 at = turn[k] * vec3(q, 1.0) + shift[k] * inverse;
            vec2 uv = at.xy / at.z / size;
            if (at.z <= 0.0 || uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) seen = false;
            float v = texture(photos, vec3(uv, layer[k])).r;
            float r = texture(photos, vec3(q / size, self)).r;
            sum += v;
            squares += v * v;
            both += v * r;
        }
        sum /= SPOTS;
        float varies = max(squares / SPOTS - sum * sum, 0.0);
        float same = seen
            ? (both / SPOTS - sum * mine.x) / sqrt(max(varies * mine.y, 1e-9)) : -1.0;
        if (same > first) { second = first; first = same; } else if (same > second) second = same;
    }
    return count > 1 ? (first + second) * 0.5 : first;
}

vec2 pack(float share) {
    float whole = floor(clamp(share, 0.0, 1.0) * 65535.0 + 0.5);
    float high = floor(whole / 256.0);
    return vec2(high, whole - high * 256.0) / 255.0;
}
"""
        private const val SWEEP = """
uniform float plane;
void main() {
    vec2 mine = own(gl_FragCoord.xy);
    float same = match(gl_FragCoord.xy, low + plane * span, mine);
    gl_FragDepth = clamp(0.5 - 0.49 * same, 0.0, 1.0);
    result = vec4(pack(plane / (planes - 1.0)), max(same, 0.0), 1.0);
}
"""
        private const val REFINE = """
uniform sampler2D best;
void main() {
    vec2 raw = texelFetch(best, ivec2(gl_FragCoord.xy), 0).rg * 255.0;
    float plane = (raw.x * 256.0 + raw.y) / 65535.0 * (planes - 1.0);
    vec2 mine = own(gl_FragCoord.xy);
    float same = -2.0;
    float at = plane;
    for (int i = -4; i <= 4; i++) {
        float p = plane + float(i) * 0.2;
        float s = match(gl_FragCoord.xy, low + p * span, mine);
        if (s > same) { same = s; at = p; }
    }
    result = vec4(pack(at / (planes - 1.0)), max(same, 0.0), min(sqrt(mine.y) * 4.0, 1.0));
}
"""
    }
}
