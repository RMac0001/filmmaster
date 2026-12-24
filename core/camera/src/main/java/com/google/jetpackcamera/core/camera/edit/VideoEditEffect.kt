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
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.google.jetpackcamera.core.camera.looks.FilterParams
import com.google.jetpackcamera.core.camera.looks.lutTexture
import com.google.jetpackcamera.core.camera.looks.uploadLut
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import kotlin.math.min
import kotlin.math.roundToInt

/** Everything done to a video. [endMillis] null is the video's own end. */
data class VideoEdit(
    val geometry: EditGeometry = EditGeometry(),
    val look: EditLook = EditLook(),
    val startMillis: Long = 0,
    val endMillis: Long? = null,
    val muted: Boolean = false
) {
    val changesPicture get() = geometry != EditGeometry() || look != EditLook()
}

/** FilmMaster: the photo editor's changes, on a video. */
@OptIn(UnstableApi::class)
internal class VideoEditEffect(
    /** Asked for each frame, so the preview follows the sliders. */
    private val edit: () -> VideoEdit,
    /** The preview's size, which the picture is fitted into; null makes the finished size. */
    private val fitInto: Size?
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        VideoEditProgram(useHdr, edit, fitInto)
}

/**
 * An effect for a player that shows a video with whatever [edit] gives at the time, fitted into
 * [width] x [height].
 */
@OptIn(UnstableApi::class)
fun videoEditPreview(width: Int, height: Int, edit: () -> VideoEdit): Effect =
    VideoEditEffect(edit, Size(width, height))

@OptIn(UnstableApi::class)
private class VideoEditProgram(
    private val hdr: Boolean,
    private val edit: () -> VideoEdit,
    private val fitInto: Size?
) : BaseGlShaderProgram(hdr, /* texturePoolCapacity = */ 1) {
    private val program = link(VERTEX, FRAGMENT)
    private val lut = lutTexture()
    private var lutFor: FilterParams? = null
    private var input = Size(1, 1)
    private var output = Size(1, 1)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        input = Size(inputWidth, inputHeight)
        output = fitInto ?: edit().geometry.outputSize(inputWidth, inputHeight).let { (w, h) ->
            // Encoders want even sizes.
            Size((w / 2 * 2).coerceAtLeast(2), (h / 2 * 2).coerceAtLeast(2))
        }
        return output
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val now = edit()
            GLES30.glClearColor(0f, 0f, 0f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            if (fitInto != null) {
                val (w, h) = now.geometry.outputSize(input.width, input.height)
                val scale = min(output.width.toFloat() / w, output.height.toFloat() / h)
                val width = (w * scale).roundToInt()
                val height = (h * scale).roundToInt()
                GLES30.glViewport(
                    (output.width - width) / 2, (output.height - height) / 2, width, height
                )
            }
            val params = now.look.filter?.params ?: NO_FILTER
            GLES30.glUseProgram(program)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            if (lutFor != params) {
                uploadLut(lut, params)
                lutFor = params
            }
            bindSampler(program, "src", 0, GLES30.GL_TEXTURE_2D, inputTexId)
            bindSampler(program, "lut", 1, GLES30.GL_TEXTURE_3D, lut)
            setEditUniforms(program, now.geometry, now.look, input.width, input.height)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "hdr"), if (hdr) 1f else 0f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        GLES30.glDeleteProgram(program)
        GLES30.glDeleteTextures(1, intArrayOf(lut), 0)
    }

    private companion object {
        val NO_FILTER = FilterParams()

        const val VERTEX = """#version 300 es
out vec2 uv;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    uv = vec2(corner.x, 1.0 - corner.y);
    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
}
"""

        // Media3 keeps the first row at the bottom. HDR frames come as linear BT.2020 light where
        // 1 is 1000 nits. They are squeezed into the range the edits work in and let out again by the
        // exact inverse, so HDR stays HDR.
        const val FRAGMENT = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
uniform float hdr;
vec2 srcAt(vec2 at) { return vec2(at.x, 1.0 - at.y); }
${EditShaders.EDIT}
const mat3 TO_709 = mat3(1.6605, -0.1246, -0.0182, -0.5876, 1.1329, -0.1006, -0.0728, -0.0083, 1.1187);
const mat3 TO_2020 = mat3(0.6274, 0.0691, 0.0164, 0.3293, 0.9195, 0.0880, 0.0433, 0.0114, 0.8956);
const float WHITE = 4.926;
out vec4 outColor;
void main() {
    vec3 c = sharpened(sourceAt(uv)).rgb;
    if (hdr > 0.5) {
        c = max(TO_709 * c * WHITE, 0.0);
        c = c * (1.0 + c / (WHITE * WHITE)) / (1.0 + c);
        c = pow(clamp(c, 0.0, 1.0), vec3(1.0 / 2.2));
    }
    c = edited(c, uv);
    if (hdr > 0.5) {
        c = pow(c, vec3(2.2));
        vec3 less = 1.0 - c;
        c = 0.5 * WHITE * WHITE * (sqrt(less * less + 4.0 * c / (WHITE * WHITE)) - less);
        c = max(TO_2020 * c / WHITE, 0.0);
    }
    outColor = vec4(c, 1.0);
}
"""
    }
}

/** Compiles and links a GL program. */
private fun link(vertex: String, fragment: String): Int {
    val program = GLES30.glCreateProgram()
    val status = IntArray(1)
    for ((type, source) in listOf(
        GLES30.GL_VERTEX_SHADER to vertex,
        GLES30.GL_FRAGMENT_SHADER to fragment
    )) {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "Shader: ${GLES30.glGetShaderInfoLog(shader)}" }
        GLES30.glAttachShader(program, shader)
        GLES30.glDeleteShader(shader)
    }
    GLES30.glLinkProgram(program)
    GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
    check(status[0] != 0) { "Program: ${GLES30.glGetProgramInfoLog(program)}" }
    return program
}
