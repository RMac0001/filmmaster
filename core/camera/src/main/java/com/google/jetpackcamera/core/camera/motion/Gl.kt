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
package com.google.jetpackcamera.core.camera.motion

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * An OpenGL ES 3 context with a 1x1 pbuffer, current on the thread that made it, and the
 * programs Long Exposure draws with. Everything here must be used on that one thread.
 */
internal class Gl {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface
    private val quad: Int

    /** Writes one camera frame as RGB, moved by `shift` (in texture units). */
    val frameProgram: Int

    /** Shrinks the brightness to 1/8 size (8x8 box average) for alignment. */
    val shrinkProgram: Int

    /** Copies a texture, clamped to 0..1. */
    val copyProgram: Int

    /** Action Pan: the sharp subject from one frame over the blended picture. */
    val compositeProgram: Int

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, BITS, EGL14.EGL_GREEN_SIZE, BITS,
            EGL14.EGL_BLUE_SIZE, BITS, EGL14.EGL_ALPHA_SIZE, BITS,
            EGL14.EGL_NONE
        )
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)) {
            "eglChooseConfig failed"
        }
        check(count[0] > 0) { "No OpenGL ES 3 config" }
        context = EGL14.eglCreateContext(
            display,
            configs[0],
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, GLES_VERSION, EGL14.EGL_NONE),
            0
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        surface = EGL14.eglCreatePbufferSurface(
            display,
            configs[0],
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0
        )
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }

        frameProgram = program(FRAME_SHADER)
        shrinkProgram = program(SHRINK_SHADER)
        copyProgram = program(COPY_SHADER)
        compositeProgram = program(COMPOSITE_SHADER)

        // A triangle strip covering the whole target.
        val vertices = ByteBuffer.allocateDirect(QUAD.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(QUAD)
        vertices.position(0)
        val buffers = IntArray(1)
        GLES30.glGenBuffers(1, buffers, 0)
        quad = buffers[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quad)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            QUAD.size * Float.SIZE_BYTES,
            vertices,
            GLES30.GL_STATIC_DRAW
        )
    }

    /** Draws the full-screen quad with [program], already in use, into the bound framebuffer. */
    fun draw(program: Int) {
        val position = GLES30.glGetAttribLocation(program, "pos")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quad)
        GLES30.glEnableVertexAttribArray(position)
        GLES30.glVertexAttribPointer(position, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, QUAD.size / 2)
        GLES30.glDisableVertexAttribArray(position)
    }

    fun release() {
        GLES30.glDeleteBuffers(1, intArrayOf(quad), 0)
        GLES30.glDeleteProgram(frameProgram)
        GLES30.glDeleteProgram(shrinkProgram)
        GLES30.glDeleteProgram(copyProgram)
        GLES30.glDeleteProgram(compositeProgram)
        EGL14.eglMakeCurrent(
            display,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_CONTEXT
        )
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }

    private fun program(fragmentSource: String): Int {
        val vertex = shader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = shader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertex)
        GLES30.glAttachShader(program, fragment)
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "Link failed: ${GLES30.glGetProgramInfoLog(program)}" }
        GLES30.glDeleteShader(vertex)
        GLES30.glDeleteShader(fragment)
        return program
    }

    private fun shader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "Compile failed: ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private companion object {
        const val BITS = 8
        const val GLES_VERSION = 3
        val QUAD = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

        // Texture row 0 (the top of the picture) lands on framebuffer row 0, which is the first
        // row glReadPixels returns, so read-backs come out top first.
        const val VERTEX_SHADER = """#version 300 es
in vec2 pos;
out vec2 uv;
void main() {
    uv = pos * 0.5 + 0.5;
    gl_Position = vec4(pos, 0.0, 1.0);
}
"""

        // Full-range BT.601, as camera YUV is.
        const val FRAME_SHADER = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D yTex;
uniform sampler2D uvTex;
uniform vec2 shift;
out vec4 color;
void main() {
    vec2 p = uv + shift;
    float y = texture(yTex, p).r;
    vec2 c = texture(uvTex, p).rg - 0.5;
    color = vec4(
        y + 1.402 * c.y,
        y - 0.344136 * c.x - 0.714136 * c.y,
        y + 1.772 * c.x,
        1.0
    );
}
"""

        // 16 bilinear taps, each the average of 2x2 texels, cover the 8x8 block.
        const val SHRINK_SHADER = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D yTex;
uniform vec2 texel;
out vec4 color;
void main() {
    float sum = 0.0;
    for (int j = 0; j < 4; j++) {
        for (int i = 0; i < 4; i++) {
            vec2 offset = vec2(float(i * 2 - 3), float(j * 2 - 3)) * texel;
            sum += texture(yTex, uv + offset).r;
        }
    }
    color = vec4(vec3(sum / 16.0), 1.0);
}
"""

        // The mask's soft edge (confidence 0.35 to 0.65) blends the two.
        const val COMPOSITE_SHADER = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
uniform sampler2D yTex;
uniform sampler2D uvTex;
uniform sampler2D mask;
out vec4 color;
void main() {
    float y = texture(yTex, uv).r;
    vec2 c = texture(uvTex, uv).rg - 0.5;
    vec3 subject = vec3(
        y + 1.402 * c.y,
        y - 0.344136 * c.x - 0.714136 * c.y,
        y + 1.772 * c.x
    );
    float a = smoothstep(0.35, 0.65, texture(mask, uv).r);
    color = vec4(clamp(mix(texture(src, uv).rgb, subject, a), 0.0, 1.0), 1.0);
}
"""

        const val COPY_SHADER = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
out vec4 color;
void main() {
    color = vec4(clamp(texture(src, uv).rgb, 0.0, 1.0), 1.0);
}
"""
    }
}

/** A texture of [width] by [height] with linear filtering and clamped edges. */
internal fun glTexture(internalFormat: Int, width: Int, height: Int, format: Int, type: Int): Int {
    val ids = IntArray(1)
    GLES30.glGenTextures(1, ids, 0)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
    GLES30.glTexImage2D(
        GLES30.GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, type, null
    )
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(
        GLES30.GL_TEXTURE_2D,
        GLES30.GL_TEXTURE_WRAP_S,
        GLES30.GL_CLAMP_TO_EDGE
    )
    GLES30.glTexParameteri(
        GLES30.GL_TEXTURE_2D,
        GLES30.GL_TEXTURE_WRAP_T,
        GLES30.GL_CLAMP_TO_EDGE
    )
    return ids[0]
}

/** A framebuffer drawing into [texture]. */
internal fun glFramebuffer(texture: Int): Int {
    val ids = IntArray(1)
    GLES30.glGenFramebuffers(1, ids, 0)
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ids[0])
    GLES30.glFramebufferTexture2D(
        GLES30.GL_FRAMEBUFFER,
        GLES30.GL_COLOR_ATTACHMENT0,
        GLES30.GL_TEXTURE_2D,
        texture,
        0
    )
    val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
    check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "Framebuffer incomplete: $status" }
    return ids[0]
}

/** Binds [texture] to texture unit [unit] and points [program]'s sampler [name] at it. */
internal fun glBindSampler(program: Int, name: String, unit: Int, texture: Int) {
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
    GLES30.glUniform1i(GLES30.glGetUniformLocation(program, name), unit)
}
