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

// FilmMaster: the GLSL shared by the live Portrait effect and the saved photo.
//
// Coordinates: "b" is a picture coordinate (0..1). For the photo it is simply the upright
// picture with y = 0 at the top. For the live effect it is the camera texture's coordinate
// before the SurfaceTexture matrix. The people mask is always stored upright with row 0 at the
// top; bToQ turns b into a mask coordinate (identity for the photo), and qToB the other way.
// The live effect works both out from the SurfaceTexture matrix and the buffer's rotation,
// because some phones (this one) already turn the texture upright in that matrix.

internal object PortraitShaders {
    /** [BOKEH] samples, live and for saved pictures, where too few would show as ripples. */
    const val LIVE_TAPS = 64
    const val SAVED_TAPS = 200

    const val VERTEX = """#version 300 es
in vec2 pos;
out vec2 uv;
void main() {
    uv = pos * 0.5 + 0.5;
    gl_Position = vec4(pos, 0.0, 1.0);
}
"""

    /** b -> upright mask coordinate. */
    private const val MASK_UV = """
uniform mat4 bToQ;
vec2 maskUv(vec2 b) {
    return (bToQ * vec4(b, 0.0, 1.0)).xy;
}
"""

    /** Upright (y down) -> b, for drawing the live picture upright for segmentation. */
    private const val UPRIGHT_TO_B = """
uniform mat4 qToB;
vec2 bFromUpright(vec2 q) {
    return (qToB * vec4(q, 0.0, 1.0)).xy;
}
"""

    /** Live: the camera texture at b, into a small RGB copy laid out in b. */
    const val OES_COPY = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
uniform samplerExternalOES cam;
uniform mat4 st;
out vec4 color;
void main() {
    color = vec4(texture(cam, (st * vec4(uv, 0.0, 1.0)).xy).rgb, 1.0);
}
"""

    /** Live: the camera picture drawn upright (row 0 = top) for the segmenter to read. */
    const val OES_UPRIGHT = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
uniform samplerExternalOES cam;
uniform mat4 st;
$UPRIGHT_TO_B
out vec4 color;
void main() {
    vec2 b = bFromUpright(uv);
    color = vec4(texture(cam, (st * vec4(b, 0.0, 1.0)).xy).rgb, 1.0);
}
"""

    /**
     * A lens-like blur: `taps` samples on a sunflower spiral, bent to the lens style. Taps on the subject
     * count for little, so the subject doesn't bleed into the background, and bright taps count
     * more, so lights become bokeh balls. `style` is a BlurStyle; `sideways` says that the
     * picture's up runs along x.
     */
    const val BOKEH = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
uniform sampler2D mask;
uniform vec2 radius;
uniform int style;
uniform float sideways;
uniform int taps;
$MASK_UV
out vec4 color;
void main() {
    vec3 sum = vec3(0.0);
    float total = 0.0;
    // From the middle of the picture, 1 at the corners.
    vec2 fromMiddle = (uv - 0.5) / radius;
    float far = length(fromMiddle) / length(0.5 / radius);
    vec2 outward = far > 0.001 ? normalize(fromMiddle) : vec2(1.0, 0.0);
    vec2 around = vec2(-outward.y, outward.x);
    float swirl = smoothstep(0.1, 0.9, far);
    float glow = style == 3 ? 1.0 : 0.0;
    for (int i = 0; i < taps; i++) {
        float r = sqrt((float(i) + 0.5) / float(taps));
        float a = float(i) * 2.39996323;
        vec2 k = vec2(cos(a), sin(a)) * r;
        if (style == 1) {
            k = outward * k.x * (1.0 - 0.75 * swirl) + around * k.y * (1.0 + 0.7 * swirl);
        } else if (style == 2) {
            k *= sideways > 0.5 ? vec2(1.25, 0.55) : vec2(0.55, 1.25);
        } else if (style == 3) {
            k *= 1.35;
        }
        vec2 p = uv + k * radius;
        vec3 c = texture(src, p).rgb;
        float background = 1.0 - smoothstep(0.3, 0.7, texture(mask, maskUv(p)).r);
        float light = smoothstep(mix(0.8, 0.6, glow), 1.0, max(c.r, max(c.g, c.b)));
        float bright = 1.0 + mix(6.0, 11.0, glow) * light;
        float w = bright * (0.03 + background) * mix(1.0, exp(-2.2 * r * r), glow);
        sum += c * w;
        total += w;
    }
    vec3 c = sum / total;
    // The haze a soft lens spreads around lights.
    color = vec4(mix(c, 1.0 - (1.0 - c) * (1.0 - 0.18 * c), glow), 1.0);
}
"""

    /** The light looks, mixing the sharp subject over the blurred background. */
    private const val LOOK = """
uniform int light;
vec3 portrait(vec3 sharp, vec3 blurred, float m, vec2 upright) {
    if (light == 1) {
        vec3 s = clamp(sharp * 1.07 + 0.025, 0.0, 1.0) * vec3(1.03, 1.0, 0.97);
        return mix(blurred * 0.88, s, m);
    }
    if (light == 2) {
        float spot = 1.0 - smoothstep(0.2, 0.8, distance(upright, vec2(0.5, 0.42)));
        return mix(blurred * 0.1 * spot, clamp(sharp * 1.05, 0.0, 1.0), m);
    }
    if (light == 3) {
        float l = dot(sharp, vec3(0.299, 0.587, 0.114));
        l = clamp((l - 0.5) * 1.3 + 0.55, 0.0, 1.0);
        return mix(vec3(1.0), vec3(l), m);
    }
    if (light == 4) {
        // A virtual reflector: soft fill light that lifts the subject's shadows, a touch warm,
        // and leaves the highlights alone.
        float l = dot(sharp, vec3(0.299, 0.587, 0.114));
        vec3 fill = (1.0 - sharp) * 0.32 * (1.0 - smoothstep(0.15, 0.75, l));
        vec3 s = clamp(sharp + fill * vec3(1.04, 1.0, 0.94), 0.0, 1.0);
        return mix(blurred, s, m);
    }
    return mix(blurred, sharp, m);
}
"""

    /** Live: one output (viewfinder or video), b worked out from the output's own matrix. */
    const val LIVE_COMPOSITE = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
uniform samplerExternalOES cam;
uniform sampler2D blurred;
uniform sampler2D mask;
uniform mat4 st;
uniform mat4 toB;
uniform float allSharp;
$MASK_UV
$LOOK
out vec4 color;
void main() {
    vec2 b = (toB * vec4(uv, 0.0, 1.0)).xy;
    vec3 sharp = texture(cam, (st * vec4(b, 0.0, 1.0)).xy).rgb;
    vec2 m = maskUv(b);
    float subject = max(smoothstep(0.3, 0.7, texture(mask, m).r), allSharp);
    color = vec4(portrait(sharp, texture(blurred, b).rgb, subject, m), 1.0);
}
"""

    /** Photo: shrinks the full picture (plain copy; the GPU's filtering does the averaging). */
    const val COPY = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
out vec4 color;
void main() {
    color = vec4(texture(src, uv).rgb, 1.0);
}
"""

    /**
     * Photo: the low-resolution subject mask brought up to full size, following the photo's own
     * edges (joint bilateral upsampling): each nearby mask sample counts more when the small
     * picture's color there matches this pixel's color.
     */
    const val REFINE_MASK = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D full;
uniform sampler2D small;
uniform sampler2D mask;
uniform vec2 maskTexel;
out vec4 color;
void main() {
    vec3 c = texture(full, uv).rgb;
    float sum = 0.0;
    float total = 0.0;
    for (int j = -2; j <= 2; j++) {
        for (int i = -2; i <= 2; i++) {
            vec2 p = uv + vec2(float(i), float(j)) * maskTexel;
            vec3 d = texture(small, p).rgb - c;
            float w = exp(-dot(d, d) * 60.0) * exp(-float(i * i + j * j) * 0.25);
            sum += texture(mask, p).r * w;
            total += w;
        }
    }
    color = vec4(vec3(sum / max(total, 1e-4)), 1.0);
}
"""

    /** Photo: the finished picture, with gentle skin smoothing inside up to 4 face ovals. */
    const val PHOTO_COMPOSITE = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D sharpTex;
uniform sampler2D blurred;
uniform sampler2D mask;
uniform vec2 texel;
uniform int faceCount;
uniform vec4 faces[4];
$LOOK
out vec4 color;
vec3 smoothSkin(vec3 c, float radius) {
    vec3 sum = c;
    float total = 1.0;
    for (int j = -2; j <= 2; j++) {
        for (int i = -2; i <= 2; i++) {
            if (i == 0 && j == 0) continue;
            vec3 s = texture(sharpTex, uv + vec2(float(i), float(j)) * texel * radius).rgb;
            vec3 d = s - c;
            float w = exp(-dot(d, d) * 180.0);
            sum += s * w;
            total += w;
        }
    }
    return sum / total;
}
void main() {
    vec3 sharp = texture(sharpTex, uv).rgb;
    for (int k = 0; k < 4; k++) {
        if (k >= faceCount) break;
        vec4 f = faces[k];
        vec2 d = (uv - f.xy) / f.zw;
        float inside = 1.0 - smoothstep(0.7, 1.0, length(d));
        if (inside > 0.0) {
            vec3 soft = smoothSkin(sharp, f.z / texel.x * 0.006);
            sharp = mix(sharp, soft, inside * 0.55);
        }
    }
    float subject = smoothstep(0.25, 0.75, texture(mask, uv).r);
    color = vec4(portrait(sharp, texture(blurred, uv).rgb, subject, uv), 1.0);
}
"""
}
