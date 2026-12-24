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
package com.google.jetpackcamera.core.camera.looks

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.framebuffer
import com.google.jetpackcamera.core.camera.portrait.texture2d
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TAG = "PhotoLook"

/** FilmMaster: puts a filter on a saved photo, at full size on the GPU. Blocking. */
internal object PhotoLook {
    /** Returns the filtered picture ([upright] is recycled), or [upright] if it fails. */
    fun render(upright: Bitmap, filter: ActiveFilter): Bitmap = try {
        renderOnGpu(upright, filter).also { upright.recycle() }
    } catch (e: Exception) {
        Log.w(TAG, "Filter failed; keeping the photo as taken", e)
        upright
    }

    private fun renderOnGpu(source: Bitmap, filter: ActiveFilter): Bitmap {
        val egl = EglCore()
        try {
            val w = source.width
            val h = source.height
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
            textureParameters(GLES30.GL_TEXTURE_2D)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, source, 0)
            val lut = lutTexture()
            uploadLut(lut, filter.params)

            val out = texture2d(GLES30.GL_RGBA8, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
            framebuffer(out)
            val program = egl.program(LookShaders.PHOTO)
            GLES30.glViewport(0, 0, w, h)
            GLES30.glUseProgram(program)
            bindSampler(program, "src", 0, GLES30.GL_TEXTURE_2D, ids[0])
            bindSampler(program, "lut", 1, GLES30.GL_TEXTURE_3D, lut)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "strength"), filter.strength)
            setGrain(program, w, h, filter.grain, 0f)
            egl.draw(program)

            val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            val error = GLES30.glGetError()
            check(error == GLES30.GL_NO_ERROR) { "GL error $error" }
            pixels.rewind()
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                .apply { copyPixelsFromBuffer(pixels) }
        } finally {
            // Deleting the context frees everything made in it.
            egl.release()
        }
    }
}

/** Film grain on a [w] x [h] picture; [program], one of [LookShaders], must be in use. */
internal fun setGrain(program: Int, w: Int, h: Int, grain: Float, seed: Float) {
    fun at(name: String) = GLES30.glGetUniformLocation(program, name)
    val long = maxOf(w, h).toFloat()
    GLES30.glUniform2f(at("shape"), w / long, h / long)
    GLES30.glUniform1f(at("grain"), grain)
    GLES30.glUniform1f(at("seed"), seed)
}

/** An empty 3D texture for a color table. */
internal fun lutTexture(): Int {
    val ids = IntArray(1)
    GLES30.glGenTextures(1, ids, 0)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, ids[0])
    textureParameters(GLES30.GL_TEXTURE_3D)
    GLES30.glTexParameteri(
        GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE
    )
    return ids[0]
}

internal fun uploadLut(texture: Int, params: FilterParams) {
    GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, texture)
    GLES30.glTexImage3D(
        GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, LUT_SIZE, LUT_SIZE, LUT_SIZE, 0,
        GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buildLut(params)
    )
}

internal object LookShaders {
    private const val LOOK = """
uniform highp sampler3D lut;
uniform float strength;
uniform vec2 shape;
uniform float grain;
uniform float seed;
${TextureShaders.GRAIN}
vec3 look(vec3 c) {
    const float n = float($LUT_SIZE);
    vec3 filtered = texture(lut, (c * (n - 1.0) + 0.5) / n).rgb;
    return grained(mix(c, filtered, strength), uv, shape, grain, seed);
}
"""

    const val PHOTO = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
$LOOK
out vec4 color;
void main() {
    color = vec4(look(clamp(texture(src, uv).rgb, 0.0, 1.0)), 1.0);
}
"""

    /** The camera picture, through the output's own [st] matrix. */
    const val LIVE = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
uniform samplerExternalOES cam;
uniform mat4 st;
$LOOK
out vec4 color;
void main() {
    vec3 c = texture(cam, (st * vec4(uv, 0.0, 1.0)).xy).rgb;
    color = vec4(look(clamp(c, 0.0, 1.0)), 1.0);
}
"""

    /**
     * A bitmap layer (row 0 = top, premultiplied alpha) over the picture. [axes] says where the
     * layer's right (xy) and down (zw) point.
     */
    const val LAYER = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D layer;
uniform vec4 axes;
out vec4 color;
void main() {
    vec2 p = vec2(uv.x - 0.5, 0.5 - uv.y);
    color = texture(layer, vec2(dot(p, axes.xy), dot(p, axes.zw)) + 0.5);
}
"""
}
