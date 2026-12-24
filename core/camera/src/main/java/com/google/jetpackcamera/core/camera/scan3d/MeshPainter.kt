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
import com.google.jetpackcamera.core.camera.portrait.glProgram
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** FilmMaster: draws a [ScanMesh]. Make and use it on a thread with a GL context. */
internal class MeshPainter {
    private val program = glProgram(VERTEX, FRAGMENT)
    private val buffers = IntArray(2).also { GLES30.glGenBuffers(2, it, 0) }
    private var count = 0

    fun load(mesh: ScanMesh) {
        val points = ByteBuffer.allocateDirect(mesh.points * STRIDE).order(ByteOrder.nativeOrder())
        for (i in 0 until mesh.points) {
            for (axis in 0..2) points.putFloat(mesh.positions[i * 3 + axis])
            for (axis in 0..2) points.putFloat(mesh.normals[i * 3 + axis])
            val color = mesh.colors[i]
            points.put((color shr 16).toByte()).put((color shr 8).toByte()).put(color.toByte())
            points.put(-1)
        }
        points.rewind()
        val indices = ByteBuffer.allocateDirect(mesh.triangles.size * Int.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        indices.asIntBuffer().put(mesh.triangles)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, points.capacity(), points, GLES30.GL_DYNAMIC_DRAW
        )
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffers[1])
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.capacity(), indices, GLES30.GL_DYNAMIC_DRAW
        )
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        count = mesh.triangles.size
    }

    fun clear() {
        count = 0
    }

    /**
     * Draws the nearest surface only, [alpha] solid, into a target with a depth buffer. [clay] is
     * how much of the shape's own shading replaces its colors.
     */
    fun draw(modelView: FloatArray, projection: FloatArray, alpha: Float, clay: Float) {
        if (count == 0) return
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(at("modelView"), 1, false, modelView, 0)
        GLES30.glUniformMatrix4fv(at("projection"), 1, false, projection, 0)
        GLES30.glUniform1f(at("alpha"), alpha)
        GLES30.glUniform1f(at("clay"), clay)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffers[1])
        for (i in 0..2) GLES30.glEnableVertexAttribArray(i)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, STRIDE, 0)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, STRIDE, 12)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_UNSIGNED_BYTE, true, STRIDE, 24)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        // Depth alone first, so a see-through surface doesn't show the ones behind it.
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        for (i in 0..2) GLES30.glDisableVertexAttribArray(i)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun at(name: String) = GLES30.glGetUniformLocation(program, name)

    private companion object {
        const val STRIDE = 28
        const val VERTEX = """#version 300 es
layout(location = 0) in vec3 pos;
layout(location = 1) in vec3 normal;
layout(location = 2) in vec4 tint;
uniform mat4 modelView;
uniform mat4 projection;
out vec3 n;
out vec3 color;
void main() {
    n = mat3(modelView) * normal;
    color = tint.rgb;
    gl_Position = projection * modelView * vec4(pos, 1.0);
}
"""
        const val FRAGMENT = """#version 300 es
precision highp float;
in vec3 n;
in vec3 color;
uniform float alpha;
uniform float clay;
out vec4 result;
void main() {
    vec3 u = normalize(n);
    if (!gl_FrontFacing) u = -u;
    float light = 0.35 + 0.65 * max(dot(u, normalize(vec3(-0.3, 0.6, 0.75))), 0.0);
    result = vec4(mix(color, vec3(0.93, 0.90, 0.85) * light, clay), alpha);
}
"""
    }
}
