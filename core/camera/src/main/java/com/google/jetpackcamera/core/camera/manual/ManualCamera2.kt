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
package com.google.jetpackcamera.core.camera.manual

import kotlin.math.ln
import android.hardware.camera2.params.TonemapCurve
import kotlin.math.roundToInt
import kotlin.math.hypot
import com.google.jetpackcamera.model.PhysicalLens
import androidx.camera.core.ImageCapture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import com.google.jetpackcamera.model.CaptureReadout
import com.google.jetpackcamera.model.KELVIN_RANGE
import com.google.jetpackcamera.model.ManualControlRanges
import com.google.jetpackcamera.model.ManualControls
import com.google.jetpackcamera.model.ManualExposure
import com.google.jetpackcamera.model.ManualFocus
import com.google.jetpackcamera.model.ManualWhiteBalance
import com.google.jetpackcamera.model.WhiteBalancePreset

// FilmMaster: Phase 0 step 4, the Camera2 manual-control layer.

private val PRESET_AWB_MODES = mapOf(
    WhiteBalancePreset.INCANDESCENT to CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
    WhiteBalancePreset.FLUORESCENT to CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
    WhiteBalancePreset.WARM_FLUORESCENT to CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT,
    WhiteBalancePreset.DAYLIGHT to CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
    WhiteBalancePreset.CLOUDY_DAYLIGHT to CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
    WhiteBalancePreset.TWILIGHT to CameraMetadata.CONTROL_AWB_MODE_TWILIGHT,
    WhiteBalancePreset.SHADE to CameraMetadata.CONTROL_AWB_MODE_SHADE
)

/** Every request key this layer may set, so going back to Auto clears all of them. */
private val MANUAL_KEYS: List<CaptureRequest.Key<*>> = listOf(
    CaptureRequest.CONTROL_AE_MODE,
    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
    CaptureRequest.CONTROL_AE_LOCK,
    CaptureRequest.SENSOR_SENSITIVITY,
    CaptureRequest.SENSOR_EXPOSURE_TIME,
    CaptureRequest.CONTROL_AF_MODE,
    CaptureRequest.LENS_FOCUS_DISTANCE,
    CaptureRequest.CONTROL_AWB_MODE,
    CaptureRequest.CONTROL_AWB_LOCK,
    CaptureRequest.COLOR_CORRECTION_MODE,
    CaptureRequest.COLOR_CORRECTION_GAINS,
    CaptureRequest.COLOR_CORRECTION_TRANSFORM,
    CaptureRequest.TONEMAP_MODE,
    CaptureRequest.TONEMAP_CURVE
)

/** Reads what this lens allows for manual control. */
@OptIn(ExperimentalCamera2Interop::class)
fun CameraInfo.manualControlRanges(): ManualControlRanges {
    val info = Camera2CameraInfo.from(this)
    val capabilities =
        info.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?: IntArray(0)
    val manualSensor =
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities
    val manualPostProcessing =
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in capabilities
    val iso = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
    val exposure =
        info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val compensation =
        info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
    val awbModes =
        info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
            ?: IntArray(0)
    return ManualControlRanges(
        isoRange = if (manualSensor && iso != null) iso.lower..iso.upper else null,
        exposureTimeRangeNanos =
        if (manualSensor && exposure != null) exposure.lower..exposure.upper else null,
        minFocusDistanceDiopters = if (manualSensor) {
            info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                ?: 0f
        } else {
            0f
        },
        compensationRange = compensation?.let { it.lower..it.upper } ?: 0..0,
        compensationStep = info.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP
        )?.toFloat() ?: 0f,
        whiteBalancePresets = PRESET_AWB_MODES.filterValues { it in awbModes }.keys,
        supportsKelvin = manualPostProcessing && colorCalibration() != null,
        // FilmMaster: Phase 2 group 2.
        supportsRaw = ImageCapture.OUTPUT_FORMAT_RAW_JPEG in
            ImageCapture.getImageCaptureCapabilities(this).supportedOutputFormats,
        physicalLenses = physicalLenses()
    )
}

/** The lenses inside this camera, widest first. Crops of another lens's sensor are left out. */
@OptIn(ExperimentalCamera2Interop::class)
private fun CameraInfo.physicalLenses(): List<PhysicalLens> = physicalCameraInfos
    .mapNotNull { physical ->
        val info = Camera2CameraInfo.from(physical)
        val focal = info.getCameraCharacteristic(
            CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
        )?.firstOrNull() ?: return@mapNotNull null
        val size = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            ?: return@mapNotNull null
        val diagonal = hypot(size.width, size.height)
        if (diagonal <= 0f) return@mapNotNull null
        Triple(focal, diagonal, info.cameraId)
    }
    // Crops of a sensor share its lens (same focal length, smaller sensor): keep the full sensor.
    .groupBy { it.first }
    .map { (_, sameLens) -> sameLens.maxBy { it.second } }
    .map { (focal, diagonal, id) ->
        PhysicalLens(id, (focal * FULL_FRAME_DIAGONAL_MM / diagonal).roundToInt())
    }
    .sortedBy { it.equivalentFocalLengthMm }

private const val FULL_FRAME_DIAGONAL_MM = 43.27f

private const val DAYLIGHT_KELVIN = 5500.0

/**
 * Sets this layer's keys on [builder] for [controls], after clearing them all, so that all-Auto
 * leaves the builder as it would be without this layer.
 */
@OptIn(ExperimentalCamera2Interop::class)
fun applyManualControls(
    cameraInfo: CameraInfo,
    controls: ManualControls,
    builder: CaptureRequestOptions.Builder
) {
    MANUAL_KEYS.forEach { builder.clearCaptureRequestOption(it) }
    if (controls.isAllAuto) return

    when (val exposure = controls.exposure) {
        is ManualExposure.Auto -> {
            if (exposure.compensationSteps != 0) {
                builder.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    exposure.compensationSteps
                )
            }
            if (exposure.locked) builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        }
        is ManualExposure.Manual -> {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_OFF
            )
            builder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, exposure.iso)
            builder.setCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                exposure.exposureTimeNanos
            )
        }
    }

    (controls.focus as? ManualFocus.Manual)?.let { focus ->
        builder.setCaptureRequestOption(
            CaptureRequest.CONTROL_AF_MODE,
            CameraMetadata.CONTROL_AF_MODE_OFF
        )
        builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus.diopters)
    }

    when (val wb = controls.whiteBalance) {
        is ManualWhiteBalance.Auto ->
            if (wb.locked) builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
        is ManualWhiteBalance.Preset -> PRESET_AWB_MODES[wb.preset]?.let {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, it)
        }
        is ManualWhiteBalance.Kelvin -> cameraInfo.colorCalibration()?.let { calibration ->
            val (gains, transform) = calibration.forKelvin(wb.kelvin.toDouble())
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CameraMetadata.CONTROL_AWB_MODE_OFF
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            )
            builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, gains)
            builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
        }
        // FilmMaster: Underwater's gains, with the daylight color matrix.
        is ManualWhiteBalance.Gains -> cameraInfo.colorCalibration()?.let { calibration ->
            val (_, transform) = calibration.forKelvin(DAYLIGHT_KELVIN)
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CameraMetadata.CONTROL_AWB_MODE_OFF
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                RggbChannelVector(wb.red, 1f, 1f, wb.blue)
            )
            builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
        }
    }

    // FilmMaster: Pro Video's flat profile replaces the normal tone curve.
    if (controls.flatProfile) {
        builder.setCaptureRequestOption(
            CaptureRequest.TONEMAP_MODE,
            CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE
        )
        builder.setCaptureRequestOption(CaptureRequest.TONEMAP_CURVE, FLAT_CURVE)
    }
}

/**
 * A Log-style curve from linear sensor light to output: lifted blacks (0.09), 18% gray at about
 * 0.42, and gently compressed highlights up to 0.9, so shadows and highlights keep detail for
 * grading. y = 0.09 + 0.81 * ln(1 + 8x) / ln(9).
 */
private val FLAT_CURVE: TonemapCurve by lazy {
    val points = FloatArray(FLAT_CURVE_POINTS * 2)
    for (i in 0 until FLAT_CURVE_POINTS) {
        val x = i / (FLAT_CURVE_POINTS - 1f)
        points[2 * i] = x
        points[2 * i + 1] = FLAT_BLACK + FLAT_RANGE * ln(1 + FLAT_K * x) / ln(1 + FLAT_K)
    }
    TonemapCurve(points, points, points)
}

private const val FLAT_CURVE_POINTS = 64
private const val FLAT_BLACK = 0.09f
private const val FLAT_RANGE = 0.81f
private const val FLAT_K = 8f

/** Reads the settings the camera actually used for [result]. */
fun CaptureResult.toCaptureReadout(): CaptureReadout {
    val gains = get(CaptureResult.COLOR_CORRECTION_GAINS)
    val green = gains?.let { (it.greenEven + it.greenOdd) / 2f }?.takeIf { it > 0f }
    return CaptureReadout(
        iso = get(CaptureResult.SENSOR_SENSITIVITY),
        exposureTimeNanos = get(CaptureResult.SENSOR_EXPOSURE_TIME),
        focusDistanceDiopters = get(CaptureResult.LENS_FOCUS_DISTANCE),
        redGain = green?.let { gains.red / it },
        blueGain = green?.let { gains.blue / it }
    )
}

// ---- Kelvin white balance -------------------------------------------------------------------
// The phone has no color temperature mode, so FilmMaster works out the white balance gains and
// color matrix the way DNG raw converters do: blend the sensor's two calibrated color matrices
// by inverse temperature, find the camera's response to white light of that temperature, and
// neutralize it.

private class ColorCalibration(
    val temperature1: Double,
    val temperature2: Double,
    val colorMatrix1: DoubleArray,
    val colorMatrix2: DoubleArray,
    val forwardMatrix1: DoubleArray,
    val forwardMatrix2: DoubleArray
) {
    fun forKelvin(kelvin: Double): Pair<RggbChannelVector, ColorSpaceTransform> {
        val t = kelvin.coerceIn(KELVIN_RANGE.first.toDouble(), KELVIN_RANGE.last.toDouble())
        val weight = ((1 / t - 1 / temperature2) / (1 / temperature1 - 1 / temperature2))
            .coerceIn(0.0, 1.0)
        val colorMatrix = blend(colorMatrix1, colorMatrix2, weight)
        val forwardMatrix = blend(forwardMatrix1, forwardMatrix2, weight)

        val (x, y) = planckianXy(t)
        val white = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
        val neutral = multiply(colorMatrix, white)
        val gains = RggbChannelVector(
            (neutral[1] / neutral[0]).toFloat(),
            1f,
            1f,
            (neutral[1] / neutral[2]).toFloat()
        )
        val transform = toTransform(multiplyMatrices(XYZ_D50_TO_LINEAR_SRGB, forwardMatrix))
        return gains to transform
    }
}

@OptIn(ExperimentalCamera2Interop::class)
private fun CameraInfo.colorCalibration(): ColorCalibration? {
    val info = Camera2CameraInfo.from(this)
    val illuminant1 =
        info.getCameraCharacteristic(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1)
    val illuminant2 =
        info.getCameraCharacteristic(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)
            ?.toInt()
    val temperature1 = illuminant1?.let(::illuminantKelvin) ?: return null
    val temperature2 = illuminant2?.let(::illuminantKelvin) ?: return null
    if (temperature1 == temperature2) return null
    return ColorCalibration(
        temperature1 = temperature1,
        temperature2 = temperature2,
        colorMatrix1 = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)
            ?.toDoubles() ?: return null,
        colorMatrix2 = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)
            ?.toDoubles() ?: return null,
        forwardMatrix1 = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_FORWARD_MATRIX1)
            ?.toDoubles() ?: return null,
        forwardMatrix2 = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_FORWARD_MATRIX2)
            ?.toDoubles() ?: return null
    )
}

private fun illuminantKelvin(illuminant: Int): Double? = when (illuminant) {
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN -> 2856.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_ISO_STUDIO_TUNGSTEN -> 3200.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_COOL_WHITE_FLUORESCENT -> 4150.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50 -> 5003.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FINE_WEATHER -> 5503.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65 -> 6504.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75 -> 7504.0
    else -> null
}

/** CIE 1931 chromaticity of a black body, Kim et al. cubic fit (1667 K to 25000 K). */
private fun planckianXy(t: Double): Pair<Double, Double> {
    val t2 = t * t
    val t3 = t2 * t
    val x = if (t <= 4000) {
        -0.2661239e9 / t3 - 0.2343589e6 / t2 + 0.8776956e3 / t + 0.179910
    } else {
        -3.0258469e9 / t3 + 2.1070379e6 / t2 + 0.2226347e3 / t + 0.240390
    }
    val x2 = x * x
    val x3 = x2 * x
    val y = when {
        t <= 2222 -> -1.1063814 * x3 - 1.34811020 * x2 + 2.18555832 * x - 0.20219683
        t <= 4000 -> -0.9549476 * x3 - 1.37418593 * x2 + 2.09137015 * x - 0.16748867
        else -> 3.0817580 * x3 - 5.87338670 * x2 + 3.75112997 * x - 0.37001483
    }
    return x to y
}

/** XYZ (D50) to linear sRGB (D65), Bradford adapted. */
private val XYZ_D50_TO_LINEAR_SRGB = doubleArrayOf(
    3.1338561, -1.6168667, -0.4906146,
    -0.9787684, 1.9161415, 0.0334540,
    0.0719453, -0.2289914, 1.4052427
)

private fun ColorSpaceTransform.toDoubles(): DoubleArray =
    DoubleArray(9) { getElement(it % 3, it / 3).toDouble() }

private fun blend(a: DoubleArray, b: DoubleArray, weightA: Double): DoubleArray =
    DoubleArray(9) { a[it] * weightA + b[it] * (1 - weightA) }

private fun multiply(m: DoubleArray, v: DoubleArray): DoubleArray =
    DoubleArray(3) { r -> m[r * 3] * v[0] + m[r * 3 + 1] * v[1] + m[r * 3 + 2] * v[2] }

private fun multiplyMatrices(a: DoubleArray, b: DoubleArray): DoubleArray =
    DoubleArray(9) { i ->
        val r = i / 3
        val c = i % 3
        a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }

private const val TRANSFORM_DENOMINATOR = 10000

private fun toTransform(m: DoubleArray): ColorSpaceTransform = ColorSpaceTransform(
    IntArray(18) { i ->
        if (i % 2 == 0) {
            Math.round(m[i / 2] * TRANSFORM_DENOMINATOR).toInt()
        } else {
            TRANSFORM_DENOMINATOR
        }
    }
)
