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
import com.google.jetpackcamera.core.camera.looks.TextureShaders

/** FilmMaster: the editor's shader, the same for photos and videos. */
internal object EditShaders {
    const val ORIGINAL = 0
    const val CLEAR = 1
    const val BLUR = 2
    const val SOLID = 3
    const val PHOTO_BEHIND = 4

    /**
     * With the uniform `hdr` over 0.5, video frames are linear BT.2020 light where 1 is 1000 nits.
     * `toSdr` squeezes them into the range the edits work in and `toHdr` is its exact inverse, so
     * HDR stays HDR. Otherwise both do nothing.
     */
    const val HDR = """
const mat3 TO_709 = mat3(1.6605, -0.1246, -0.0182, -0.5876, 1.1329, -0.1006, -0.0728, -0.0083, 1.1187);
const mat3 TO_2020 = mat3(0.6274, 0.0691, 0.0164, 0.3293, 0.9195, 0.0880, 0.0433, 0.0114, 0.8956);
const float WHITE = 4.926;

vec3 toSdr(vec3 c) {
    if (hdr < 0.5) return c;
    c = max(TO_709 * c * WHITE, 0.0);
    c = c * (1.0 + c / (WHITE * WHITE)) / (1.0 + c);
    return pow(clamp(c, 0.0, 1.0), vec3(1.0 / 2.2));
}

vec3 toHdr(vec3 c) {
    if (hdr < 0.5) return c;
    c = pow(c, vec3(2.2));
    vec3 less = 1.0 - c;
    c = 0.5 * WHITE * WHITE * (sqrt(less * less + 4.0 * c / (WHITE * WHITE)) - less);
    return max(TO_2020 * c / WHITE, 0.0);
}
"""

    /**
     * Needs `src` filled and [setEditUniforms] called; `srcAt` is where a source position (from the
     * top left) is in the texture. `edited(sharpened(sourceAt(p)).rgb, p)` is the finished color at
     * the position `p`, from the top left.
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
// Grain, the texture and its strength, and the grain's seed.
uniform vec4 finish;
${TextureShaders.GRAIN}
${TextureShaders.TEXTURE}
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
    c *= 1.0 - vignette * 0.85 * smoothstep(0.25, 1.05, length(d) * 1.414);
    c = textured(c, p, shape, finish.y, finish.z);
    return grained(c, p, shape, finish.x, finish.w);
}

vec2 sourceAt(vec2 p) {
    return vec2(dot(toU, vec3(p, 1.0)), dot(toV, vec3(p, 1.0)));
}

vec4 sharpened(vec2 at) {
    vec4 here = texture(src, srcAt(at));
    vec3 c = here.rgb;
    if (sharpness > 0.0) {
        vec3 around = texture(src, srcAt(at + vec2(pixel.x, 0.0))).rgb
            + texture(src, srcAt(at - vec2(pixel.x, 0.0))).rgb
            + texture(src, srcAt(at + vec2(0.0, pixel.y))).rgb
            + texture(src, srcAt(at - vec2(0.0, pixel.y))).rgb;
        c += clamp((c - around * 0.25) * sharpness * 2.0, -0.15, 0.15);
    }
    return vec4(clamp(c, 0.0, 1.0), here.a);
}
"""

    /** A photo: textures have their first row at the top, and so does what's read back. */
    const val PHOTO = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
vec2 srcAt(vec2 at) { return at; }
$EDIT
uniform int backdrop;
uniform sampler2D subject;
uniform sampler2D back;
uniform vec3 backColor;
uniform vec2 backScale;
out vec4 outColor;
void main() {
    vec2 at = sourceAt(uv);
    vec4 here = sharpened(at);
    if (backdrop == $ORIGINAL) {
        outColor = vec4(edited(here.rgb, uv) * here.a, here.a);
        return;
    }
    float kept = smoothstep(0.35, 0.85, texture(subject, at).a) * here.a;
    if (backdrop == $CLEAR) {
        outColor = vec4(edited(here.rgb, uv) * kept, kept);
    } else if (backdrop == $SOLID) {
        outColor = vec4(mix(backColor, edited(here.rgb, uv), kept), 1.0);
    } else {
        vec2 there = backdrop == $BLUR ? at : (uv - 0.5) * backScale + 0.5;
        outColor = vec4(edited(mix(texture(back, there).rgb, here.rgb, kept), uv), 1.0);
    }
}
"""
}

/** The numbers [EditShaders.EDIT] needs, handed to [floats] by uniform name. */
internal fun setEditUniforms(
    geometry: EditGeometry,
    look: EditLook,
    width: Int,
    height: Int,
    seed: Float,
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
    floats(
        "finish",
        floatArrayOf(look.grain, look.texture.ordinal.toFloat(), look.textureStrength, seed)
    )
    floats("vignette", floatArrayOf(look[Adjustment.VIGNETTE]))
    floats("strength", floatArrayOf(if (look.filter == null) 0f else look.strength))
}

/** The same, set on [program], which must be in use. */
internal fun setEditUniforms(
    program: Int,
    geometry: EditGeometry,
    look: EditLook,
    width: Int,
    height: Int,
    seed: Float = 0f
) = setEditUniforms(geometry, look, width, height, seed) { name, v ->
    val at = GLES30.glGetUniformLocation(program, name)
    when (v.size) {
        1 -> GLES30.glUniform1f(at, v[0])
        2 -> GLES30.glUniform2f(at, v[0], v[1])
        3 -> GLES30.glUniform3f(at, v[0], v[1], v[2])
        else -> GLES30.glUniform4f(at, v[0], v[1], v[2], v[3])
    }
}

private const val SHARPEN_SIDE = 2400f
