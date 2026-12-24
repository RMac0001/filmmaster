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

// FilmMaster: Phase 8, film grain and textures. Both are made in the shader from the place in the
// picture, sized to its longer side, so a small preview and the full photo look the same.

/** What lies over the picture, as on an old print. */
enum class Texture(val label: String) {
    NONE("Off"),
    PAPER("Paper"),
    DUST("Dust"),
    LIGHT_LEAK("Light Leak")
}

internal object TextureShaders {
    /**
     * `grained(color, p, shape, amount, seed)`: `p` runs from 0 to 1 and `shape` is the picture's
     * sides over its longer one. A new `seed` for each video frame makes the grain dance.
     */
    const val GRAIN = """
float grainHash(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float grainNoise(vec2 p) {
    vec2 cell = floor(p);
    vec2 t = fract(p);
    t = t * t * (3.0 - 2.0 * t);
    return mix(
        mix(grainHash(cell), grainHash(cell + vec2(1.0, 0.0)), t.x),
        mix(grainHash(cell + vec2(0.0, 1.0)), grainHash(cell + vec2(1.0, 1.0)), t.x),
        t.y
    );
}

vec3 grained(vec3 c, vec2 p, vec2 shape, float amount, float seed) {
    if (amount <= 0.0) return c;
    vec2 at = p * shape * 1500.0 + seed * vec2(37.0, 17.0);
    float n = grainNoise(at) * 0.65 + grainNoise(at * 2.13 + 71.0) * 0.35 - 0.5;
    float y = clamp(dot(c, vec3(0.299, 0.587, 0.114)), 0.0, 1.0);
    // Film shows its grain most in the mid-tones.
    return clamp(c + n * amount * 0.42 * (0.3 + 2.8 * y * (1.0 - y)), 0.0, 1.0);
}
"""

    /** `textured(color, p, shape, kind, amount)`, where `kind` is a [Texture]. Needs [GRAIN]. */
    const val TEXTURE = """
vec3 textured(vec3 c, vec2 p, vec2 shape, float kind, float amount) {
    vec2 at = p * shape;
    if (kind < 0.5 || amount <= 0.0) return c;
    if (kind < 1.5) {
        float fibers = grainNoise(at * vec2(90.0, 420.0)) * 0.3
            + grainNoise(at * vec2(420.0, 90.0)) * 0.3
            + grainNoise(at * 14.0) * 0.4;
        c = mix(c, 0.06 + c * 0.9, amount);
        return clamp(c * (1.0 + (fibers - 0.55) * 0.55 * amount), 0.0, 1.0);
    }
    if (kind < 2.5) {
        vec2 cell = floor(at * 34.0);
        float speck = 0.0;
        if (grainHash(cell + 3.0) < 0.16) {
            vec2 middle = 0.25 + 0.5 * vec2(grainHash(cell + 11.0), grainHash(cell + 23.0));
            vec2 off = fract(at * 34.0) - middle;
            off.x *= 0.4 + 1.6 * grainHash(cell + 31.0);
            off += 0.06 * (vec2(grainNoise(at * 500.0), grainNoise(at * 500.0 + 9.0)) - 0.5);
            float size = 0.025 + 0.06 * grainHash(cell + 41.0);
            speck = smoothstep(size, size * 0.5, length(off));
        }
        // A few long scratches that waver as they run down.
        float line = at.x * 9.0 + 0.08 * grainNoise(vec2(at.y * 7.0, 5.0));
        float lane = floor(line);
        float here = 0.2 + 0.6 * grainHash(vec2(lane, 7.0));
        float scratch = smoothstep(0.008, 0.0, abs(fract(line) - here))
            * step(grainHash(vec2(lane, 19.0)), 0.4)
            * smoothstep(0.45, 0.65, grainNoise(vec2(lane * 5.0, at.y * 4.0)));
        return mix(c, vec3(0.95, 0.93, 0.88), amount * max(speck, scratch * 0.6));
    }
    float edge = 1.0 - p.x + 0.22 * (grainNoise(vec2(p.y * 2.6, 2.0)) - 0.5);
    float leak = smoothstep(0.42, 0.0, edge) * (0.55 + 0.45 * grainNoise(vec2(p.y * 1.7, 8.0)));
    vec3 light = mix(vec3(0.95, 0.2, 0.05), vec3(1.0, 0.72, 0.3), smoothstep(0.2, 0.9, leak));
    return 1.0 - (1.0 - c) * (1.0 - light * leak * amount);
}
"""
}
