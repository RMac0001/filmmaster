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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// FilmMaster: Phase 5 step 2, Portrait mode. The phone offers no Bokeh extension, so FilmMaster
// blurs the background itself: live on the viewfinder (PortraitEffect, a GPU camera effect with
// ML Kit selfie segmentation) and at full size on the saved photo (PortraitPhoto).

/** Samsung-style portrait lighting. */
enum class PortraitLight(val label: String) {
    NATURAL("Natural"),

    /** The subject a little brighter and warmer; the background a little darker. */
    STUDIO("Studio"),

    /** A spotlight on the subject; the background falls to black. */
    STAGE("Stage"),

    /** The subject in crisp black and white on a white background. */
    HIGH_KEY_MONO("High-Key Mono"),

    /** Samsung Expert RAW's Virtual Reflector: soft fill light that lifts shadows on the subject. */
    REFLECTOR("Reflector")
}

/** Phase 8: the character of the background blur, like different kinds of lenses. */
enum class BlurStyle(val label: String) {
    ROUND("Round"),

    /** Blur that turns around the middle of the picture, stronger toward the corners. */
    SWIRLY("Swirly"),

    /** Tall oval highlights, as from a wide cinema lens. */
    OVAL("Oval"),

    /** Soft-edged blur with glowing highlights. */
    SOFT_GLOW("Soft Glow")
}

/**
 * @param fNumber the virtual aperture: f/1.4 blurs the most, f/16 hardly at all.
 * @param retouch softens skin on faces in the saved photo.
 */
data class PortraitSettings(
    val light: PortraitLight = PortraitLight.NATURAL,
    val fNumber: Float = DEFAULT_F_NUMBER,
    val retouch: Boolean = true,
    val style: BlurStyle = BlurStyle.ROUND,
    /** The background is sharp and the subject blurred. */
    val onBackground: Boolean = false
) {
    /** Blur radius as a share of the picture's long side. */
    val blurRadius: Float
        get() = MAX_BLUR_RADIUS * (MIN_F_NUMBER / fNumber.coerceIn(MIN_F_NUMBER, MAX_F_NUMBER))
}

/** The virtual apertures Camera Tools offers. */
val PORTRAIT_F_NUMBERS = listOf(1.4f, 2f, 2.8f, 4f, 5.6f, 8f, 16f)

const val MIN_F_NUMBER = 1.4f
const val MAX_F_NUMBER = 16f
const val DEFAULT_F_NUMBER = 2.8f
private const val MAX_BLUR_RADIUS = 0.022f

/** The Portrait choices, shared by Camera Tools, the live effect and the photo. */
object Portrait {
    private val _settings = MutableStateFlow(PortraitSettings())
    val settings: StateFlow<PortraitSettings> = _settings.asStateFlow()

    fun setLight(light: PortraitLight) = _settings.update { it.copy(light = light) }
    fun setFNumber(fNumber: Float) = _settings.update { it.copy(fNumber = fNumber) }
    fun setStyle(style: BlurStyle) = _settings.update { it.copy(style = style) }
    fun setRetouch(on: Boolean) = _settings.update { it.copy(retouch = on) }
}
