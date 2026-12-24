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
package com.google.jetpackcamera.core.camera.cleanup

import android.content.Context
import android.opengl.GLES30
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * FilmMaster: Clean Up's picture side. Noise: each frame is averaged with the cleaned frames
 * before it wherever the picture hasn't changed, and smoothed within itself where it has.
 * Shadows: dark parts are raised, black and bright parts stay.
 */
@OptIn(UnstableApi::class)
internal class CleanUpEffect(
    private val reduceNoise: Boolean,
    private val brightenShadows: Boolean
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        CleanUpProgram(useHdr, reduceNoise, brightenShadows)
}

@OptIn(UnstableApi::class)
private class CleanUpProgram(
    useHdr: Boolean,
    private val reduceNoise: Boolean,
    private val brightenShadows: Boolean
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
    private val clean = program(CLEAN)
    private val finish = program(FINISH)
    private var size = Size(0, 0)

    // The cleaned frame before this one, and the one being made.
    private val textures = IntArray(2)
    private val framebuffers = IntArray(2)
    private var newest = 0
    private var hasHistory = false

    private fun program(fragment: String) = try {
        GlProgram(VERTEX, fragment).apply {
            setBufferAttribute(
                "aPosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        }
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        size = Size(inputWidth, inputHeight)
        if (reduceNoise) {
            deleteHistory()
            // Half floats: an average kept in 8 bits would leave trails behind.
            for (i in 0..1) {
                textures[i] = GlUtil.createTexture(inputWidth, inputHeight, true)
                framebuffers[i] = GlUtil.createFboForTexture(textures[i])
            }
        }
        hasHistory = false
        return size
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            var picture = inputTexId
            if (reduceNoise) {
                val output = IntArray(1)
                GLES30.glGetIntegerv(GLES30.GL_DRAW_FRAMEBUFFER_BINDING, output, 0)
                val next = 1 - newest
                GlUtil.focusFramebufferUsingCurrentContext(
                    framebuffers[next],
                    size.width,
                    size.height
                )
                clean.use()
                clean.setSamplerTexIdUniform("uFrame", inputTexId, 0)
                clean.setSamplerTexIdUniform(
                    "uHistory",
                    if (hasHistory) textures[newest] else inputTexId,
                    1
                )
                clean.setFloatUniform("uHasHistory", if (hasHistory) 1f else 0f)
                clean.setFloatsUniform("uPixel", floatArrayOf(1f / size.width, 1f / size.height))
                clean.bindAttributesAndUniforms()
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
                newest = next
                hasHistory = true
                picture = textures[newest]
                GlUtil.focusFramebufferUsingCurrentContext(output[0], size.width, size.height)
            }
            finish.use()
            finish.setSamplerTexIdUniform("uFrame", picture, 0)
            finish.setFloatUniform("uShadows", if (brightenShadows) SHADOWS else 0f)
            finish.bindAttributesAndUniforms()
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun flush() {
        super.flush()
        hasHistory = false
    }

    override fun release() {
        super.release()
        try {
            clean.delete()
            finish.delete()
            deleteHistory()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private fun deleteHistory() {
        for (i in 0..1) {
            if (textures[i] != 0) GlUtil.deleteTexture(textures[i])
            if (framebuffers[i] != 0) GlUtil.deleteFbo(framebuffers[i])
            textures[i] = 0
            framebuffers[i] = 0
        }
    }

    private companion object {
        const val SHADOWS = 0.9f

        const val VERTEX = """#version 300 es
in vec4 aPosition;
out vec2 vUv;
void main() {
    gl_Position = aPosition;
    vUv = aPosition.xy * 0.5 + 0.5;
}
"""

        const val CLEAN = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 outColor;
uniform sampler2D uFrame;
uniform sampler2D uHistory;
uniform float uHasHistory;
uniform vec2 uPixel;
const vec3 LUMA = vec3(0.299, 0.587, 0.114);
void main() {
    vec3 here = texture(uFrame, vUv).rgb;
    vec3 sum = vec3(0.0);
    float total = 0.0;
    vec3 now = vec3(0.0);
    vec3 before = vec3(0.0);
    for (int y = -2; y <= 2; y++) {
        for (int x = -2; x <= 2; x++) {
            vec2 at = vUv + vec2(float(x), float(y)) * uPixel;
            vec3 c = texture(uFrame, at).rgb;
            // Neighbors of about the same brightness and color count; edges stay sharp.
            vec3 d = c - here;
            float w = exp(-float(x * x + y * y) / 5.0 - dot(d, d) / 0.006);
            sum += c * w;
            total += w;
            now += c;
            before += texture(uHistory, at).rgb;
        }
    }
    vec3 smoothed = sum / total;
    // Change is judged on 5x5 averages, where the noise has mostly canceled out.
    vec3 change = abs(now - before) / 25.0;
    float moved = smoothstep(0.012, 0.045, max(dot(change, LUMA), max(change.r, max(change.g, change.b)) * 0.6));
    float share = mix(1.0, mix(0.14, 1.0, moved), uHasHistory);
    vec3 fresh = mix(here, smoothed, mix(0.35, 0.8, moved));
    outColor = vec4(mix(texture(uHistory, vUv).rgb, fresh, share), 1.0);
}
"""

        const val FINISH = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 outColor;
uniform sampler2D uFrame;
uniform float uShadows;
void main() {
    vec3 c = texture(uFrame, vUv).rgb;
    float y = max(dot(c, vec3(0.299, 0.587, 0.114)), 1e-4);
    float dark = 1.0 - min(y, 1.0);
    float raised = y + uShadows * y * dark * dark * dark;
    outColor = vec4(clamp(c * raised / y, 0.0, 1.0), 1.0);
}
"""
    }
}
