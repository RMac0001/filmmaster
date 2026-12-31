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
package com.google.jetpackcamera.core.camera.portrait

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * FilmMaster: an OpenGL ES 3 context, current on the thread that made it, that can draw into
 * window surfaces (viewfinder, video encoder) or offscreen. Everything must stay on that thread.
 * It sees the textures of [share], a context on another thread.
 */
internal class EglCore(share: EGLContext = EGL14.EGL_NO_CONTEXT) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val pbuffer: EGLSurface
    private val quad: Int

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT or EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, BITS, EGL14.EGL_GREEN_SIZE, BITS,
            EGL14.EGL_BLUE_SIZE, BITS, EGL14.EGL_ALPHA_SIZE, BITS,
            // Lets the video encoder take these frames.
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)) {
            "eglChooseConfig failed"
        }
        check(count[0] > 0) { "No OpenGL ES 3 config" }
        config = configs[0]!!
        context = EGL14.eglCreateContext(
            display,
            config,
            share,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, GLES_VERSION, EGL14.EGL_NONE),
            0
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        pbuffer = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0
        )
        makeCurrentOffscreen()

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

    fun makeCurrentOffscreen() {
        check(EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) { "eglMakeCurrent failed" }
    }

    fun windowSurface(surface: Surface): EGLSurface =
        EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)

    fun makeCurrent(surface: EGLSurface): Boolean =
        EGL14.eglMakeCurrent(display, surface, surface, context)

    fun swap(surface: EGLSurface, timestampNanos: Long) {
        EGLExt.eglPresentationTimeANDROID(display, surface, timestampNanos)
        EGL14.eglSwapBuffers(display, surface)
    }

    fun destroy(surface: EGLSurface) {
        EGL14.eglDestroySurface(display, surface)
    }

    /** Draws the full-screen quad with [program], already in use, into the bound target. */
    fun draw(program: Int) {
        val position = GLES30.glGetAttribLocation(program, "pos")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quad)
        GLES30.glEnableVertexAttribArray(position)
        GLES30.glVertexAttribPointer(position, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, QUAD.size / 2)
        GLES30.glDisableVertexAttribArray(position)
    }

    fun program(fragmentSource: String): Int = program(PortraitShaders.VERTEX, fragmentSource)

    fun program(vertexSource: String, fragmentSource: String): Int =
        glProgram(vertexSource, fragmentSource)

    fun release() {
        GLES30.glDeleteBuffers(1, intArrayOf(quad), 0)
        EGL14.eglMakeCurrent(
            display,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_CONTEXT
        )
        EGL14.eglDestroySurface(display, pbuffer)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }

    private companion object {
        const val BITS = 8
        const val GLES_VERSION = 3
        const val EGL_RECORDABLE_ANDROID = 0x3142
        val QUAD = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    }
}

/** Builds a program in the current context, from any thread that has one. */
internal fun glProgram(vertexSource: String, fragmentSource: String): Int {
    val vertex = shader(GLES30.GL_VERTEX_SHADER, vertexSource)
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

/** A texture with linear filtering and clamped edges. */
internal fun texture2d(internalFormat: Int, width: Int, height: Int, format: Int, type: Int): Int {
    val ids = IntArray(1)
    GLES30.glGenTextures(1, ids, 0)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
    GLES30.glTexImage2D(
        GLES30.GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, type, null
    )
    textureParameters(GLES30.GL_TEXTURE_2D)
    return ids[0]
}

internal fun textureParameters(target: Int) {
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
}

internal fun framebuffer(texture: Int): Int {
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

internal fun bindSampler(program: Int, name: String, unit: Int, target: Int, texture: Int) {
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
    GLES30.glBindTexture(target, texture)
    GLES30.glUniform1i(GLES30.glGetUniformLocation(program, name), unit)
}

/** Binds the plain [texture] to texture unit [unit] and points [program]'s sampler [name] at it. */
internal fun bindSampler(program: Int, name: String, unit: Int, texture: Int) =
    bindSampler(program, name, unit, GLES30.GL_TEXTURE_2D, texture)

/** A new texture holding [picture], with linear filtering and clamped edges. */
internal fun uploadPicture(picture: Bitmap): Int {
    val ids = IntArray(1)
    GLES30.glGenTextures(1, ids, 0)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
    textureParameters(GLES30.GL_TEXTURE_2D)
    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, picture, 0)
    return ids[0]
}

/** Reads the [w] x [h] picture in the bound framebuffer back. */
internal fun readPicture(w: Int, h: Int): Bitmap {
    val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
    GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
    pixels.rewind()
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        .apply { copyPixelsFromBuffer(pixels) }
}
