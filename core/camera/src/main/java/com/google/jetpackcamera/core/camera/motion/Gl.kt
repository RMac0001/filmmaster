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

import com.google.jetpackcamera.core.camera.portrait.EglCore

/** An [EglCore] and the programs Long Exposure draws with. Use it only on the thread that made it. */
internal class Gl {
    private val core = EglCore()

    /** Writes one camera frame as RGB, moved by `shift` (in texture units). */
    val frameProgram: Int = core.program(VERTEX_SHADER, FRAME_SHADER)

    /** Shrinks the brightness to 1/8 size (8x8 box average) for alignment. */
    val shrinkProgram: Int = core.program(VERTEX_SHADER, SHRINK_SHADER)

    /** Copies a texture, clamped to 0..1. */
    val copyProgram: Int = core.program(VERTEX_SHADER, COPY_SHADER)

    /** Action Pan: the sharp subject from one frame over the blended picture. */
    val compositeProgram: Int = core.program(VERTEX_SHADER, COMPOSITE_SHADER)

    /** Draws the full-screen quad with [program], already in use, into the bound framebuffer. */
    fun draw(program: Int) = core.draw(program)

    /** Deleting the context frees the programs made in it. */
    fun release() = core.release()

    private companion object {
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
