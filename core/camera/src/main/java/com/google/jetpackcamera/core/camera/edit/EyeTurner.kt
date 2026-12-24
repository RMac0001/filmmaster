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

import android.content.Context
import android.opengl.GLES30
import com.google.jetpackcamera.core.camera.motion.glBindSampler
import com.google.jetpackcamera.core.camera.motion.glFramebuffer
import com.google.jetpackcamera.core.camera.motion.glTexture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * FilmMaster: turns the eyes in video frames, for [EyeContact]. Icontact's small model says from
 * where each pixel around an eye should take its color; the colors come from the frame itself, so
 * nothing gets softer. The white light in the eye is lifted off first and laid back whole, since
 * it doesn't turn with the iris.
 *
 * Use it on the thread with the GL context.
 */
internal class EyeTurner(context: Context, private val hdr: Boolean) {
    private val faces = FaceFinder(context)
    private val lookProgram = linkProgram(QUAD, LOOK)
    private val turnProgram = linkProgram(QUAD, TURN)
    private val turns = List(2) { OneEye(it, SmallModel(context, "eye_warp.tflite")) }

    // The two eyes' models run side by side.
    private val otherEye = Executors.newSingleThreadExecutor()
    private val looks = mutableMapOf<Pair<Int, Int>, Target>()
    private var finished: Target? = null
    private var lastTime: Long? = null
    private val points = List(FACE_POINTS * 3) { SteadyValue(POINT_CUTOFF, POINT_BETA) }
    private val gazeUp = SteadyValue(GAZE_CUTOFF, GAZE_BETA)
    private val gazeRight = SteadyValue(GAZE_CUTOFF, GAZE_BETA)

    /** The frame in [texture] with its eyes turned, or [texture] itself if there is nothing to do. */
    fun turn(texture: Int, width: Int, height: Int, timeUs: Long, contact: EyeContact): Int {
        val seconds = lastTime?.let { (timeUs - it) / 1e6f } ?: -1f
        lastTime = timeUs
        // After a jump, or when the same frame is drawn again, nothing earlier counts.
        val fresh = seconds <= 0f || seconds > LONGEST_STEP
        if (fresh) forget()
        val view = TextureView(texture, width, height)
        val found = faces.find(view)
        if (found == null) {
            forget()
            return texture
        }
        val size = found.square().side
        val face = FaceMesh(
            FloatArray(found.points.size) { points[it].next(found.points[it] / size, seconds) * size },
            found.score
        )
        val gaze = face.gaze ?: return texture
        val needed = contact.lens - Gaze(
            gazeUp.next(gaze.up, seconds),
            gazeRight.next(gaze.right, seconds)
        )
        val head = Gaze(face.head.up - contact.headUp, face.head.right)
        val turning = turns.filter { it.start(view, face, needed, head, contact, seconds, fresh) }
        if (turning.isEmpty()) return texture
        val other = turning.getOrNull(1)?.let { otherEye.submit(it::work) }
        turning[0].work()
        other?.get()
        turning.forEach { it.finish(view) }
        return draw(texture, width, height)
    }

    private fun forget() {
        faces.forget()
        points.forEach { it.reset() }
        gazeUp.reset()
        gazeRight.reset()
        turns.forEach { it.forget() }
    }

    private fun draw(texture: Int, width: Int, height: Int): Int {
        val target = finished?.takeIf { it.width == width && it.height == height }
            ?: Target(width, height, hdr).also {
                finished?.release()
                finished = it
            }
        target.draw {
            GLES30.glUseProgram(turnProgram)
            glBindSampler(turnProgram, "src", 0, texture)
            GLES30.glUniform1f(at("hdr"), if (hdr) 1f else 0f)
            GLES30.glUniform2f(at("size"), width.toFloat(), height.toFloat())
            turns.forEach { it.setUniforms() }
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return target.texture
    }

    private fun at(name: String) = GLES30.glGetUniformLocation(turnProgram, name)

    fun release() {
        otherEye.shutdown()
        faces.close()
        looks.values.forEach { it.release() }
        finished?.release()
        turns.forEach { it.release() }
        GLES30.glDeleteProgram(lookProgram)
        GLES30.glDeleteProgram(turnProgram)
    }

    /** Lets the models see a texture. */
    private inner class TextureView(
        private val texture: Int,
        override val width: Int,
        override val height: Int
    ) : FaceView {
        override fun look(box: EyeBox, columns: Int, rows: Int): FloatArray {
            val target = looks.getOrPut(columns to rows) { Target(columns, rows, false) }
            val bytes = ByteBuffer.allocateDirect(columns * rows * 4).order(ByteOrder.nativeOrder())
            target.draw {
                GLES30.glUseProgram(lookProgram)
                glBindSampler(lookProgram, "src", 0, texture)
                fun at(name: String) = GLES30.glGetUniformLocation(lookProgram, name)
                GLES30.glUniform1f(at("hdr"), if (hdr) 1f else 0f)
                GLES30.glUniform2f(at("size"), width.toFloat(), height.toFloat())
                GLES30.glUniform2f(at("corner"), box.x, box.y)
                GLES30.glUniform2f(at("across"), box.acrossX, box.acrossY)
                GLES30.glUniform2f(at("down"), box.downX, box.downY)
                GLES30.glUniform2f(at("texel"), 1f / columns, 1f / rows)
                // Averages where the picture is shrunk.
                val shrink = hypot(box.acrossX, box.acrossY) / columns
                GLES30.glUniform1i(at("taps"), ceil(shrink / 2 - 0.1f).toInt().coerceIn(1, MOST_TAPS))
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
                GLES30.glReadPixels(
                    0, 0, columns, rows, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes
                )
            }
            val raw = ByteArray(columns * rows * 4)
            bytes.get(raw)
            return FloatArray(columns * rows * 3) {
                (raw[it / 3 * 4 + it % 3].toInt() and 255) / 255f
            }
        }
    }

    /** One eye's turn, steadied from frame to frame. [side] 0 is the picture's left. */
    private inner class OneEye(private val side: Int, private val warp: SmallModel) {
        // The model knows only the picture-left eye; the other is shown to it mirrored.
        private val mirrored = side == 1
        private var strength = 0f

        /** Across, down and brightness for each pixel of the patch; null while not turning. */
        private var moves: FloatArray? = null
        private var box: EyeBox? = null
        private var eye: Eye? = null
        private var patch = FloatArray(0)
        private var turn = Gaze(0f, 0f)
        private var lightBox = FloatArray(4)
        private var lightMove = FloatArray(2)
        private val movesTexture = glTexture(
            GLES30.GL_RGBA16F, WARP_WIDTH, WARP_HEIGHT, GLES30.GL_RGBA, GLES30.GL_FLOAT
        )
        private val lightTexture = glTexture(
            GLES30.GL_RGBA8, LIGHT_SIDE, LIGHT_SIDE, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
        )

        fun forget() {
            strength = 0f
            moves = null
            box = null
        }

        /**
         * Works out this frame's turn; false if the eye stays as it is, or else [work], on any
         * thread, and [finish] come next.
         */
        fun start(
            view: FaceView,
            face: FaceMesh,
            needed: Gaze,
            head: Gaze,
            contact: EyeContact,
            seconds: Float,
            fresh: Boolean
        ): Boolean {
            val eye = face.eye(side)
            val target = eyeStrength(needed, head, eye.open, face.score) * contact.strength
            val step = if (fresh) 1f else seconds / FADE_SECONDS
            strength += (target - strength).coerceIn(-step, step)
            // Less strength is a smaller turn, never a mix of two eyes.
            turn = needed * strength
            val around = EyeBox.around(eye)
            if (strength < MIN_STRENGTH || turn.size < MIN_TURN || around == null) {
                moves = null
                box = null
                return false
            }
            box = around
            this.eye = eye
            patch = view.look(around, WARP_WIDTH, WARP_HEIGHT)
            return true
        }

        fun work() {
            val answers = warp.run(
                if (mirrored) flipped(patch, WARP_WIDTH) else patch,
                floatArrayOf(
                    turn.up.coerceIn(-MAX_TURN, MAX_TURN),
                    (if (mirrored) -turn.right else turn.right).coerceIn(-MAX_TURN, MAX_TURN)
                )
            )
            steady(flow = answers.maxBy { it.size }, bright = answers.minBy { it.size })
        }

        fun finish(view: FaceView) {
            upload()
            liftLight(view, eye ?: return, box ?: return)
        }

        /** The model's answer shimmers a little even on a still eye, so it is eased in. */
        private fun steady(flow: FloatArray, bright: FloatArray) {
            val last = moves
            val now = FloatArray(WARP_WIDTH * WARP_HEIGHT * 4)
            var change = 0f
            for (i in bright.indices) {
                now[4 * i] = flow[2 * i]
                now[4 * i + 1] = flow[2 * i + 1]
                now[4 * i + 2] = bright[i]
                if (last != null) {
                    change += abs(now[4 * i] - last[4 * i]) + abs(now[4 * i + 1] - last[4 * i + 1])
                }
            }
            if (last != null) {
                val moved = (change / flow.size / QUICK_CHANGE).coerceAtMost(1f)
                val share = STEADY_SHARE + (1 - STEADY_SHARE) * moved
                for (i in now.indices) now[i] = last[i] + (now[i] - last[i]) * share
            }
            moves = now
        }

        private fun upload() {
            val now = moves ?: return
            val buffer = ByteBuffer.allocateDirect(now.size * 4).order(ByteOrder.nativeOrder())
            buffer.asFloatBuffer().put(now)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, movesTexture)
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0, WARP_WIDTH, WARP_HEIGHT,
                GLES30.GL_RGBA, GLES30.GL_FLOAT, buffer
            )
        }

        /** Finds the light on the iris, and where it goes when the iris turns. */
        private fun liftLight(view: FaceView, eye: Eye, around: EyeBox) {
            // Whole pixels where they fit, so that taking the light out leaves nothing behind.
            val reach = lightReach(eye.irisWidth)
            val wide = ceil(eye.irisWidth + 2 * reach + 3)
            val scale = max(1f, wide / LIGHT_SIDE)
            val area = LIGHT_SIDE * scale
            val left = (eye.irisX - area / 2).toInt().toFloat()
            val top = (eye.irisY - area / 2).toInt().toFloat()
            val picture = view.look(EyeBox(left, top, area, 0f, 0f, area), LIGHT_SIDE, LIGHT_SIDE)
            val light = lightOnIris(
                picture, LIGHT_SIDE, (eye.irisX - left) / scale, (eye.irisY - top) / scale,
                eye.irisWidth / scale
            )
            val bytes = ByteBuffer.allocateDirect(LIGHT_SIDE * LIGHT_SIDE * 4)
            if (light != null) {
                for (i in 0 until LIGHT_SIDE * LIGHT_SIDE) {
                    for (c in 0..2) bytes.put(4 * i + c, (light.layer[3 * i + c] * 255 + 0.5f).toInt().toByte())
                }
                val move = moveAt(around, left + light.x * scale, top + light.y * scale)
                lightMove = floatArrayOf(move.first * LIGHT_FOLLOWS, move.second * LIGHT_FOLLOWS)
            } else {
                lightMove = FloatArray(2)
            }
            lightBox = floatArrayOf(left, top, area, area)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lightTexture)
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0, LIGHT_SIDE, LIGHT_SIDE,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes
            )
        }

        /** How far away the color at a place in the picture comes from; the shader does the same. */
        private fun moveAt(box: EyeBox, x: Float, y: Float): Pair<Float, Float> {
            val now = moves ?: return 0f to 0f
            val dx = x - box.x
            val dy = y - box.y
            val u = (dx * box.acrossX + dy * box.acrossY) /
                (box.acrossX * box.acrossX + box.acrossY * box.acrossY)
            val v = (dx * box.downX + dy * box.downY) /
                (box.downX * box.downX + box.downY * box.downY)
            if (u !in 0f..1f || v !in 0f..1f) return 0f to 0f
            val column = ((if (mirrored) 1 - u else u) * WARP_WIDTH).toInt().coerceIn(0, WARP_WIDTH - 1)
            val row = (v * WARP_HEIGHT).toInt().coerceIn(0, WARP_HEIGHT - 1)
            val i = 4 * (row * WARP_WIDTH + column)
            val across = now[i] * (if (mirrored) -0.5f else 0.5f)
            val down = now[i + 1] * 0.5f
            return across * box.acrossX + down * box.downX to across * box.acrossY + down * box.downY
        }

        fun setUniforms() {
            val now = box
            GLES30.glUniform1f(at("on$side"), if (now == null) 0f else 1f)
            glBindSampler(turnProgram, "moves$side", 1 + 2 * side, movesTexture)
            glBindSampler(turnProgram, "light$side", 2 + 2 * side, lightTexture)
            if (now == null) return
            GLES30.glUniform2f(at("corner$side"), now.x, now.y)
            GLES30.glUniform2f(at("across$side"), now.acrossX, now.acrossY)
            GLES30.glUniform2f(at("down$side"), now.downX, now.downY)
            GLES30.glUniform4fv(at("lightBox$side"), 1, lightBox, 0)
            GLES30.glUniform2fv(at("lightMove$side"), 1, lightMove, 0)
        }

        fun release() {
            warp.close()
            GLES30.glDeleteTextures(2, intArrayOf(movesTexture, lightTexture), 0)
        }
    }

    /** A texture to draw into. */
    private class Target(val width: Int, val height: Int, half: Boolean) {
        val texture: Int
        private val framebuffer: Int

        init {
            val before = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, before, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            texture = if (half) {
                glTexture(GLES30.GL_RGBA16F, width, height, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT)
            } else {
                glTexture(GLES30.GL_RGBA8, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
            }
            framebuffer = glFramebuffer(texture)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, before[0])
        }

        /** Runs [draw] into this and puts back what was drawn into before. */
        inline fun draw(draw: () -> Unit) {
            val before = IntArray(1)
            val port = IntArray(4)
            GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, before, 0)
            GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, port, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
            GLES30.glViewport(0, 0, width, height)
            draw()
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, before[0])
            GLES30.glViewport(port[0], port[1], port[2], port[3])
        }

        fun release() {
            GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        }
    }

    private companion object {
        const val MAX_TURN = 30f
        const val MIN_TURN = 0.05f
        const val MIN_STRENGTH = 0.005f
        const val FADE_SECONDS = 0.15f
        const val LONGEST_STEP = 0.5f
        const val STEADY_SHARE = 0.25f
        const val QUICK_CHANGE = 0.004f
        const val POINT_CUTOFF = 3f

        // Icontact's 300 is for face widths; a face's square is 1.5 of them.
        const val POINT_BETA = 450f
        const val GAZE_CUTOFF = 1f
        const val GAZE_BETA = 0.2f
        const val LIGHT_SIDE = 96

        /** The light slides about half as far as the iris. */
        const val LIGHT_FOLLOWS = 0.5f
        const val MOST_TAPS = 8

        // uv is from the top left of the target, whose first row is the picture's top.
        const val QUAD = """#version 300 es
out vec2 uv;
void main() {
    uv = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
}
"""

        const val LOOK = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
uniform float hdr;
uniform vec2 size;
uniform vec2 corner;
uniform vec2 across;
uniform vec2 down;
uniform vec2 texel;
uniform int taps;
out vec4 color;
${EditShaders.HDR}
void main() {
    vec3 sum = vec3(0.0);
    for (int j = 0; j < taps; j++) {
        for (int i = 0; i < taps; i++) {
            vec2 p = uv + ((vec2(float(i), float(j)) + 0.5) / float(taps) - 0.5) * texel;
            vec2 at = (corner + p.x * across + p.y * down) / size;
            if (at == clamp(at, 0.0, 1.0)) {
                sum += toSdr(texture(src, vec2(at.x, 1.0 - at.y)).rgb);
            }
        }
    }
    color = vec4(sum / float(taps * taps), 1.0);
}
"""

        // Media3 keeps the first row at the bottom, in and out.
        const val TURN = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
uniform float hdr;
uniform vec2 size;
uniform float on0;
uniform float on1;
uniform highp sampler2D moves0;
uniform highp sampler2D moves1;
uniform sampler2D light0;
uniform sampler2D light1;
uniform vec2 corner0;
uniform vec2 corner1;
uniform vec2 across0;
uniform vec2 across1;
uniform vec2 down0;
uniform vec2 down1;
uniform vec4 lightBox0;
uniform vec4 lightBox1;
uniform vec2 lightMove0;
uniform vec2 lightMove1;
out vec4 color;
${EditShaders.HDR}

vec3 pictureAt(vec2 p) {
    return toSdr(texture(src, vec2(p.x / size.x, 1.0 - p.y / size.y)).rgb);
}

vec3 lightAt(sampler2D light, vec4 box, vec2 p) {
    vec2 at = (p - box.xy) / box.zw;
    return at == clamp(at, 0.0, 1.0) ? texture(light, at).rgb : vec3(0.0);
}

float fade(float t) {
    return smoothstep(0.0, 1.0, (1.0 - abs(t - 0.5) * 2.0) / 0.3);
}

bool turned(
    vec2 p, vec2 corner, vec2 across, vec2 down, float flip,
    sampler2D moves, sampler2D light, vec4 lightBox, vec2 lightMove, out vec3 c
) {
    vec2 d = p - corner;
    vec2 at = vec2(dot(d, across) / dot(across, across), dot(d, down) / dot(down, down));
    c = vec3(0.0);
    if (at != clamp(at, 0.0, 1.0)) return false;
    float m = fade(at.x) * fade(at.y);
    vec3 move = texture(moves, vec2(flip > 0.5 ? 1.0 - at.x : at.x, at.y)).xyz * m;
    if (flip > 0.5) move.x = -move.x;
    vec2 from = p + 0.5 * (move.x * across + move.y * down);
    c = pictureAt(from) - lightAt(light, lightBox, from) + move.z
        + lightAt(light, lightBox, p + lightMove * m);
    return true;
}

void main() {
    vec4 here = texture(src, uv);
    vec2 p = vec2(uv.x, 1.0 - uv.y) * size;
    vec3 c;
    bool changed = on0 > 0.5 &&
        turned(p, corner0, across0, down0, 0.0, moves0, light0, lightBox0, lightMove0, c);
    if (!changed && on1 > 0.5) {
        changed = turned(p, corner1, across1, down1, 1.0, moves1, light1, lightBox1, lightMove1, c);
    }
    color = changed ? vec4(toHdr(clamp(c, 0.0, 1.0)), here.a) : here;
}
"""
    }
}

/** The light on an iris: what it adds to the picture, and its middle. */
internal class IrisLight(val layer: FloatArray, val x: Float, val y: Float)

/** Anything that fits in a window reaching this many pixels each way can be a light. */
internal fun lightReach(irisWidth: Float): Int =
    ceil((LIGHT_WIDTH * irisWidth - 1) / 2).toInt().coerceIn(1, 16)

/**
 * Finds the reflection of a lamp or window on the iris at [x], [y] in a [side] x [side] RGB
 * [picture] (0 to 1): bright spots much narrower than the iris. Null if there is none.
 */
internal fun lightOnIris(
    picture: FloatArray,
    side: Int,
    x: Float,
    y: Float,
    irisWidth: Float
): IrisLight? {
    if (irisWidth < MIN_IRIS) return null
    val reach = lightReach(irisWidth)
    // Only the iris and what the search reaches from it.
    val half = irisWidth / 2 + 2 * reach + 1
    val size = ceil(2 * half).toInt().coerceAtMost(side)
    val left = (x - half).toInt().coerceIn(0, side - size)
    val top = (y - half).toInt().coerceIn(0, side - size)
    val near = FloatArray(size * size * 3) {
        val pixel = it / 3
        picture[3 * ((top + pixel / size) * side + left + pixel % size) + it % 3]
    }
    // The darkest around each pixel, then the brightest of those: small bright spots are gone.
    val without = spread(spread(near, size, reach, brightest = false), size, reach, true)
    val layer = FloatArray(picture.size)
    var sum = 0f
    var sumX = 0f
    var sumY = 0f
    for (row in top until top + size) {
        for (column in left until left + size) {
            val i = 3 * (row * side + column)
            val k = 3 * ((row - top) * size + column - left)
            val r = near[k] - without[k]
            val g = near[k + 1] - without[k + 1]
            val b = near[k + 2] - without[k + 2]
            val light = 0.299f * r + 0.587f * g + 0.114f * b
            val away = hypot(column + 0.5f - x, row + 0.5f - y) / irisWidth
            val keep = smooth((light - LIGHT_NONE) / (LIGHT_FULL - LIGHT_NONE)) *
                (1 - smooth((away - 0.4f) / 0.1f))
            if (keep <= 0f) continue
            layer[i] = max(r, 0f) * keep
            layer[i + 1] = max(g, 0f) * keep
            layer[i + 2] = max(b, 0f) * keep
            sum += light * keep
            sumX += light * keep * (column + 0.5f)
            sumY += light * keep * (row + 0.5f)
        }
    }
    return if (sum < LIGHT_FULL) null else IrisLight(layer, sumX / sum, sumY / sum)
}

/** The brightest or darkest value within [reach] pixels along the rows, then the columns. */
private fun spread(from: FloatArray, side: Int, reach: Int, brightest: Boolean): FloatArray {
    fun pass(source: FloatArray, step: Int, line: Int): FloatArray {
        val out = FloatArray(source.size)
        for (a in 0 until side) {
            for (b in 0 until side) {
                val first = max(0, b - reach)
                val last = min(side - 1, b + reach)
                for (c in 0..2) {
                    var best = source[a * line + first * step + c]
                    for (k in first + 1..last) {
                        val value = source[a * line + k * step + c]
                        if (if (brightest) value > best else value < best) best = value
                    }
                    out[a * line + b * step + c] = best
                }
            }
        }
        return out
    }
    return pass(pass(from, 3, 3 * side), 3 * side, 3)
}

private fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

private const val LIGHT_WIDTH = 0.34f
private const val LIGHT_NONE = 14f / 255
private const val LIGHT_FULL = 34f / 255
private const val MIN_IRIS = 6f
