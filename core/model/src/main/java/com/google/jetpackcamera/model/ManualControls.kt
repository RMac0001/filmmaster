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
package com.google.jetpackcamera.model

/**
 * FilmMaster: manual camera controls, applied through Camera2 request options. Everything is
 * [ManualExposure.Auto], [ManualFocus.Auto] and [ManualWhiteBalance.Auto] by default, which leaves
 * the camera exactly as it behaves without this layer.
 */
data class ManualControls(
    val exposure: ManualExposure = ManualExposure.Auto(),
    val focus: ManualFocus = ManualFocus.Auto,
    val whiteBalance: ManualWhiteBalance = ManualWhiteBalance.Auto(),
    /** FilmMaster: Pro Video's flat, Log-style tone curve, for grading later. */
    val flatProfile: Boolean = false
) {
    val isAllAuto: Boolean
        get() = exposure == ManualExposure.Auto() &&
            focus == ManualFocus.Auto &&
            whiteBalance == ManualWhiteBalance.Auto() &&
            !flatProfile
}

sealed interface ManualExposure {
    /** Auto exposure, shifted by [compensationSteps] (see [ManualControlRanges.compensationStep]). */
    data class Auto(val compensationSteps: Int = 0, val locked: Boolean = false) : ManualExposure

    /** Fixed ISO and shutter time. Flash does not fire while this is set. */
    data class Manual(val iso: Int, val exposureTimeNanos: Long) : ManualExposure
}

sealed interface ManualFocus {
    data object Auto : ManualFocus

    /** Focus distance in diopters (1 / meters); 0 is infinity. */
    data class Manual(val diopters: Float) : ManualFocus
}

sealed interface ManualWhiteBalance {
    data class Auto(val locked: Boolean = false) : ManualWhiteBalance
    data class Preset(val preset: WhiteBalancePreset) : ManualWhiteBalance

    /** A color temperature, worked out by FilmMaster since the phone has no Kelvin mode. */
    data class Kelvin(val kelvin: Int) : ManualWhiteBalance

    /**
     * FilmMaster: white balance gains (red and blue, relative to green) set directly, with the
     * daylight color matrix. Underwater mode updates them a few times a second.
     */
    data class Gains(val red: Float, val blue: Float) : ManualWhiteBalance
}

enum class WhiteBalancePreset {
    INCANDESCENT,
    FLUORESCENT,
    WARM_FLUORESCENT,
    DAYLIGHT,
    CLOUDY_DAYLIGHT,
    TWILIGHT,
    SHADE
}

/** What one lens allows, read from its camera characteristics. Null ranges are not supported. */
data class ManualControlRanges(
    val isoRange: IntRange?,
    val exposureTimeRangeNanos: LongRange?,
    /** Closest focus in diopters; 0 means fixed focus. */
    val minFocusDistanceDiopters: Float,
    val compensationRange: IntRange,
    /** EV per compensation step. */
    val compensationStep: Float,
    val whiteBalancePresets: Set<WhiteBalancePreset>,
    val supportsKelvin: Boolean,
    // FilmMaster: Phase 2 group 2.
    /** Whether this camera can save a RAW (DNG) file alongside each JPEG. */
    val supportsRaw: Boolean = false,
    /** The lenses inside this camera that Pro mode can lock to, widest first. */
    val physicalLenses: List<PhysicalLens> = emptyList()
) {
    val supportsManualExposure: Boolean get() = isoRange != null && exposureTimeRangeNanos != null
    val supportsManualFocus: Boolean get() = minFocusDistanceDiopters > 0f
}

/** What the camera is actually using, read from the latest preview frame. */
data class CaptureReadout(
    val iso: Int?,
    val exposureTimeNanos: Long?,
    val focusDistanceDiopters: Float?,
    /** White balance gains as red / blue relative to green. */
    val redGain: Float?,
    val blueGain: Float?
)

/** Kelvin range offered for [ManualWhiteBalance.Kelvin]. */
val KELVIN_RANGE = 2000..10000

/** FilmMaster: a named set of Pro settings the user saved, to load again later. */
data class ProPreset(val name: String, val controls: ManualControls)
