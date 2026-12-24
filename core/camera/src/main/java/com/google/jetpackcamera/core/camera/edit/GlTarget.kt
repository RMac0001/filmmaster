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

import android.opengl.GLES30
import com.google.jetpackcamera.core.camera.motion.glFramebuffer
import com.google.jetpackcamera.core.camera.motion.glTexture

/** A picture to draw into, 16-bit when [half]. */
internal class GlTarget(val width: Int, val height: Int, half: Boolean) {
    val texture: Int
    val framebuffer: Int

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
