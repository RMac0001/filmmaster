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

import android.graphics.Bitmap
import android.opengl.GLES30
import com.google.android.gms.tasks.Tasks
import com.google.jetpackcamera.core.camera.portrait.PortraitSettings
import com.google.jetpackcamera.core.camera.portrait.PortraitShaders
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * FilmMaster: Phase 8, the editor's background blur on video frames. ML Kit finds the people in
 * each frame, the background gets Portrait's lens blur, and the edge between them follows the
 * picture's own edges. Use it on the thread with the GL context.
 */
internal class FrameBlur(private val hdr: Boolean) {
    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
    )
    private val lookProgram = linkProgram(QUAD, LOOK)
    private val copyProgram = linkProgram(QUAD, PortraitShaders.COPY)
    private val refineProgram = linkProgram(QUAD, PortraitShaders.REFINE_MASK)
    private val bokehProgram = linkProgram(QUAD, PortraitShaders.BOKEH)
    private val mixProgram = linkProgram(QUAD, MIX)
    private var size = 0 to 0
    private var look: GlTarget? = null
    private var small: GlTarget? = null
    private var blurred: GlTarget? = null
    private var refined: GlTarget? = null
    private var finished: GlTarget? = null
    private var maskTexture = 0
    private var maskSize = 0 to 0
    private var lastMask: ByteArray? = null
    private var lastTime = Long.MIN_VALUE

    /** The frame in [texture], first row at the bottom, with [settings]' blur. */
    fun blur(texture: Int, width: Int, height: Int, timeUs: Long, settings: PortraitSettings): Int {
        prepare(width, height)
        // The same frame drawn again, while a slider moves, has the same people.
        if (timeUs != lastTime || lastMask == null) findPeople(texture, timeUs)
        // A mask of white is people everywhere, or nobody: then all stays sharp.
        val turned = if (settings.onBackground) lastMask!!.turnedAround() else lastMask!!
        upload(turned)
        val small = small!!
        val blurred = blurred!!
        val refined = refined!!
        val finished = finished!!
        draw(small, copyProgram) { sampler("src", 0, texture) }
        draw(refined, refineProgram) {
            sampler("full", 0, texture)
            sampler("small", 1, small.texture)
            sampler("mask", 2, maskTexture)
            GLES30.glUniform2f(place("maskTexel"), 1f / maskSize.first, 1f / maskSize.second)
        }
        draw(blurred, bokehProgram) {
            sampler("src", 0, small.texture)
            sampler("mask", 1, refined.texture)
            val reach = settings.blurRadius * max(width, height)
            GLES30.glUniform2f(place("radius"), reach / width, reach / height)
            GLES30.glUniform1i(place("style"), settings.style.ordinal)
            GLES30.glUniform1f(place("sideways"), 0f)
            GLES30.glUniform1i(place("taps"), PortraitShaders.SAVED_TAPS)
            GLES30.glUniformMatrix4fv(place("bToQ"), 1, false, IDENTITY, 0)
        }
        draw(finished, mixProgram) {
            sampler("sharpTex", 0, texture)
            sampler("blurred", 1, blurred.texture)
            sampler("mask", 2, refined.texture)
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return finished.texture
    }

    private fun prepare(width: Int, height: Int) {
        if (size == width to height) return
        releaseTargets()
        size = width to height
        lastMask = null
        fun target(longSide: Int, half: Boolean): GlTarget {
            val scale = minOf(1f, longSide.toFloat() / max(width, height))
            return GlTarget(
                (width * scale).roundToInt().coerceAtLeast(2),
                (height * scale).roundToInt().coerceAtLeast(2),
                half
            )
        }
        look = target(LOOK_SIDE, false)
        small = target(BLUR_SIDE, hdr)
        blurred = target(BLUR_SIDE, hdr)
        refined = target(BLUR_SIDE, false)
        finished = GlTarget(width, height, hdr)
    }

    private fun findPeople(texture: Int, timeUs: Long) {
        val view = look!!
        val bytes = ByteBuffer.allocateDirect(view.width * view.height * 4)
        view.draw {
            GLES30.glUseProgram(lookProgram)
            bindSampler(lookProgram, "src", 0, GLES30.GL_TEXTURE_2D, texture)
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(lookProgram, "hdr"), if (hdr) 1f else 0f
            )
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glReadPixels(
                0, 0, view.width, view.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes
            )
        }
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        bytes.rewind()
        picture.copyPixelsFromBuffer(bytes)
        val found = try {
            Tasks.await(segmenter.process(InputImage.fromBitmap(picture, 0)))
        } finally {
            picture.recycle()
        }
        val (w, h) = found.width to found.height
        val now = FloatArray(w * h)
        found.buffer.apply { rewind() }.asFloatBuffer().get(now)
        var people = 0
        for (value in now) if (value > 0.5f) people++
        val nobody = people < now.size * MIN_PERSON_SHARE
        val step = timeUs - lastTime
        val last = lastMask?.takeIf { maskSize == w to h && step in 1..LONGEST_STEP_US }
        // The frame is upright for the model; its texture has the first row at the bottom.
        val mask = ByteArray(w * h)
        for (y in 0 until h) {
            var from = (h - 1 - y) * w
            for (i in y * w until (y + 1) * w) {
                var value = if (nobody) 255f else now[from] * 255f
                if (last != null) {
                    value = (last[i].toInt() and 255) * (1 - EASE) + value * EASE
                }
                mask[i] = (value + 0.5f).toInt().coerceIn(0, 255).toByte()
                from++
            }
        }
        lastMask = mask
        maskSize = w to h
        lastTime = timeUs
    }

    private fun upload(mask: ByteArray) {
        if (maskTexture == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            maskTexture = ids[0]
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTexture)
        for (filter in intArrayOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) {
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, filter, GLES30.GL_LINEAR)
        }
        for (wrap in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) {
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, wrap, GLES30.GL_CLAMP_TO_EDGE)
        }
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val data = ByteBuffer.allocateDirect(mask.size).put(mask)
        data.rewind()
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, maskSize.first, maskSize.second, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, data
        )
    }

    private class Setup(private val program: Int) {
        fun place(name: String) = GLES30.glGetUniformLocation(program, name)
        fun sampler(name: String, unit: Int, texture: Int) =
            bindSampler(program, name, unit, GLES30.GL_TEXTURE_2D, texture)
    }

    private fun draw(target: GlTarget, program: Int, setUp: Setup.() -> Unit) = target.draw {
        GLES30.glUseProgram(program)
        Setup(program).setUp()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun releaseTargets() {
        listOf(look, small, blurred, refined, finished).forEach { it?.release() }
    }

    fun release() {
        segmenter.close()
        releaseTargets()
        if (maskTexture != 0) GLES30.glDeleteTextures(1, intArrayOf(maskTexture), 0)
        listOf(lookProgram, copyProgram, refineProgram, bokehProgram, mixProgram)
            .forEach { GLES30.glDeleteProgram(it) }
    }

    internal companion object {
        private const val LOOK_SIDE = 320
        private const val BLUR_SIDE = 960
        private const val MIN_PERSON_SHARE = 0.01f
        private const val EASE = 0.75f
        private const val LONGEST_STEP_US = 200_000L
        private val IDENTITY = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

        /** What was sharp is blurred and the other way around; all sharp stays so. */
        fun ByteArray.turnedAround(): ByteArray =
            if (all { it == (-1).toByte() }) {
                this
            } else {
                ByteArray(size) { (255 - (this[it].toInt() and 255)).toByte() }
            }

        private const val QUAD = """#version 300 es
out vec2 uv;
void main() {
    uv = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
}
"""

        /** Upright and in standard colors, for the model. */
        private const val LOOK = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
uniform float hdr;
${EditShaders.HDR}
out vec4 color;
void main() {
    color = vec4(toSdr(texture(src, vec2(uv.x, 1.0 - uv.y)).rgb), 1.0);
}
"""

        private const val MIX = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D sharpTex;
uniform sampler2D blurred;
uniform sampler2D mask;
out vec4 color;
void main() {
    float subject = smoothstep(0.25, 0.75, texture(mask, uv).r);
    color = vec4(mix(texture(blurred, uv).rgb, texture(sharpTex, uv).rgb, subject), 1.0);
}
"""
    }
}
