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

/** FilmMaster: the editor's shader, the same for photos and videos. */
internal object EditShaders {
    /**
     * Needs `uniform sampler2D src` filled, [EditUniforms] set, and the picture position `p` (from
     * the top left). `srcAt` is where a source position (from the top left) is in the texture.
     */
    const val EDIT = """
uniform highp sampler3D lut;
uniform float strength;
uniform vec3 toU;
uniform vec3 toV;
uniform vec2 pixel;
uniform vec2 shape;
uniform vec4 tone;
uniform vec3 color;
uniform float sharpness;
uniform float vignette;
const vec3 LUMA = vec3(0.299, 0.587, 0.114);

vec3 edited(vec3 c, vec2 p) {
    float gain = exp2(tone.x * 0.9);
    c = tone.x > 0.0 ? c * gain / (1.0 + c * (gain - 1.0) * 0.6) : c * gain;
    c = clamp(c, 0.0, 1.0);
    c = tone.y > 0.0 ? mix(c, c * c * (3.0 - 2.0 * c), tone.y) : mix(c, vec3(0.5), -tone.y * 0.5);
    float y = max(dot(c, LUMA), 1e-4);
    float dark = 1.0 - y;
    float raised = y + tone.z * 1.8 * y * y * y * dark + tone.w * 1.3 * y * dark * dark * dark;
    c *= raised / y;
    vec3 balance = vec3(1.0 + 0.22 * color.x, 1.0 - 0.18 * color.y, 1.0 - 0.28 * color.x);
    float before = dot(c, LUMA);
    c *= balance;
    c *= before / max(dot(c, LUMA), 1e-4);
    y = dot(c, LUMA);
    c = clamp(mix(vec3(y), c, 1.0 + color.z), 0.0, 1.0);
    const float n = 33.0;
    c = mix(c, texture(lut, (c * (n - 1.0) + 0.5) / n).rgb, strength);
    vec2 d = (p - 0.5) * shape;
    return c * (1.0 - vignette * 0.85 * smoothstep(0.25, 1.05, length(d) * 1.414));
}

vec4 picture(vec2 p) {
    vec2 at = vec2(dot(toU, vec3(p, 1.0)), dot(toV, vec3(p, 1.0)));
    vec4 here = texture(src, srcAt(at));
    vec3 c = here.rgb;
    if (sharpness > 0.0) {
        vec3 around = texture(src, srcAt(at + vec2(pixel.x, 0.0))).rgb
            + texture(src, srcAt(at - vec2(pixel.x, 0.0))).rgb
            + texture(src, srcAt(at + vec2(0.0, pixel.y))).rgb
            + texture(src, srcAt(at - vec2(0.0, pixel.y))).rgb;
        c += clamp((c - around * 0.25) * sharpness * 2.0, -0.15, 0.15);
    }
    return vec4(edited(clamp(c, 0.0, 1.0), p), here.a);
}
"""

    /** A photo: textures have their first row at the top, and so does what's read back. */
    const val PHOTO = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
vec2 srcAt(vec2 at) { return at; }
$EDIT
out vec4 outColor;
void main() {
    outColor = vec4(picture(uv).rgb, 1.0);
}
"""
}

/** The numbers [EditShaders.EDIT] needs, handed to [floats] by uniform name. */
internal fun setEditUniforms(
    geometry: EditGeometry,
    look: EditLook,
    width: Int,
    height: Int,
    floats: (String, FloatArray) -> Unit
) {
    val m = geometry.toSource(width, height)
    floats("toU", floatArrayOf(m[0], m[1], m[2]))
    floats("toV", floatArrayOf(m[3], m[4], m[5]))
    // The sharpening reach follows the picture's size, so a small preview shows the same thing.
    val reach = (maxOf(width, height) / SHARPEN_SIDE).coerceAtLeast(1f)
    floats("pixel", floatArrayOf(reach / width, reach / height))
    val (outWidth, outHeight) = geometry.outputSize(width, height)
    val long = maxOf(outWidth, outHeight).toFloat()
    floats("shape", floatArrayOf(outWidth / long, outHeight / long))
    floats(
        "tone",
        floatArrayOf(
            look[Adjustment.EXPOSURE],
            look[Adjustment.CONTRAST],
            look[Adjustment.HIGHLIGHTS],
            look[Adjustment.SHADOWS]
        )
    )
    floats(
        "color",
        floatArrayOf(
            look[Adjustment.WARMTH],
            look[Adjustment.TINT],
            look[Adjustment.SATURATION]
        )
    )
    floats("sharpness", floatArrayOf(look[Adjustment.SHARPNESS]))
    floats("vignette", floatArrayOf(look[Adjustment.VIGNETTE]))
    floats("strength", floatArrayOf(if (look.filter == null) 0f else look.strength))
}

private const val SHARPEN_SIDE = 2400f
