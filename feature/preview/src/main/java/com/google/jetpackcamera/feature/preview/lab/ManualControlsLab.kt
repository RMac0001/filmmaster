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
package com.google.jetpackcamera.feature.preview.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.data.camera.CameraSystemRepository
import com.google.jetpackcamera.model.CaptureReadout
import com.google.jetpackcamera.model.KELVIN_RANGE
import com.google.jetpackcamera.model.ManualControlRanges
import com.google.jetpackcamera.model.ManualControls
import com.google.jetpackcamera.model.ManualExposure
import com.google.jetpackcamera.model.ManualFocus
import com.google.jetpackcamera.model.ManualWhiteBalance
import com.google.jetpackcamera.model.WhiteBalancePreset
import com.google.jetpackcamera.settings.ConstraintsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// FilmMaster: Phase 0 step 4 test panel for the manual-control layer. Debug builds only; Pro
// mode's real controls come in Phase 2.

private val PanelPadding = 12.dp
private val PanelShape = RoundedCornerShape(16.dp)
private val PanelBackground = Color.Black.copy(alpha = 0.7f)
private val ChipSpacing = 6.dp

/** The Lab caps the shutter at 1 s so the viewfinder stays usable. */
private const val LAB_MAX_EXPOSURE_NANOS = 1_000_000_000L
private const val NANOS_PER_SECOND = 1_000_000_000.0
private const val DEFAULT_ISO = 100
private const val DEFAULT_EXPOSURE_NANOS = 16_666_666L
private const val DEFAULT_KELVIN = 5500

@HiltViewModel
internal class ManualControlsLabViewModel @Inject constructor(
    private val cameraSystemRepository: CameraSystemRepository,
    constraintsRepository: ConstraintsRepository
) : ViewModel() {
    val controls: StateFlow<ManualControls> = cameraSystemRepository.currentSettings
        .map { it?.manualControls ?: ManualControls() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), ManualControls())

    val ranges: StateFlow<ManualControlRanges?> = combine(
        constraintsRepository.systemConstraints,
        cameraSystemRepository.currentSettings
    ) { constraints, settings ->
        settings?.let { constraints?.perLensConstraints?.get(it.cameraLensFacing) }
            ?.manualControlRanges
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    val readout: StateFlow<CaptureReadout?> = cameraSystemRepository.currentCameraState
        .map { it.captureReadout }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    fun set(controls: ManualControls) {
        viewModelScope.launch {
            cameraSystemRepository.getCameraSystem().setManualControls(controls)
        }
    }
}

/** A button that opens the manual-control test panel over the viewfinder. */
@Composable
fun ManualControlsLab(modifier: Modifier = Modifier) {
    val viewModel: ManualControlsLabViewModel = hiltViewModel()
    val controls by viewModel.controls.collectAsState()
    val ranges by viewModel.ranges.collectAsState()
    val readout by viewModel.readout.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }

    // Full width so the button stays at the right whether or not the panel is open.
    Box(modifier.fillMaxWidth()) {
        SmallFloatingActionButton(
            onClick = { open = !open },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(PanelPadding)
        ) { Text(if (open) "×" else "M") }

        if (open) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 64.dp, start = PanelPadding, end = PanelPadding)
                    .fillMaxWidth()
                    .background(PanelBackground, PanelShape)
                    .padding(PanelPadding)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(readout.describe(), color = Color.White)
                val r = ranges
                if (r == null) {
                    Text("No manual-control limits for this lens", color = Color.White)
                } else {
                    ExposureControls(controls, r, readout, viewModel::set)
                    FocusControls(controls, r, readout, viewModel::set)
                    WhiteBalanceControls(controls, r, viewModel::set)
                }
                TextButton(onClick = { viewModel.set(ManualControls()) }) { Text("All auto") }
            }
        }
    }
}

@Composable
private fun ExposureControls(
    controls: ManualControls,
    ranges: ManualControlRanges,
    readout: CaptureReadout?,
    onChange: (ManualControls) -> Unit
) {
    val exposure = controls.exposure
    Label("Exposure")
    Chips {
        FilterChip(
            selected = exposure is ManualExposure.Auto,
            onClick = { onChange(controls.copy(exposure = ManualExposure.Auto())) },
            label = { Text("Auto") }
        )
        if (exposure is ManualExposure.Auto) {
            FilterChip(
                selected = exposure.locked,
                onClick = {
                    onChange(controls.copy(exposure = exposure.copy(locked = !exposure.locked)))
                },
                label = { Text("Lock") }
            )
        }
        val isoRange = ranges.isoRange
        val timeRange = ranges.exposureTimeRangeNanos
        if (isoRange != null && timeRange != null) {
            FilterChip(
                selected = exposure is ManualExposure.Manual,
                onClick = {
                    // Start from what auto exposure is using, so the picture doesn't jump.
                    val iso = (readout?.iso ?: DEFAULT_ISO).coerceIn(isoRange)
                    val time = (readout?.exposureTimeNanos ?: DEFAULT_EXPOSURE_NANOS)
                        .coerceIn(timeRange.first, minOf(timeRange.last, LAB_MAX_EXPOSURE_NANOS))
                    onChange(controls.copy(exposure = ManualExposure.Manual(iso, time)))
                },
                label = { Text("Manual") }
            )
        }
    }
    when (exposure) {
        is ManualExposure.Auto -> {
            val steps = ranges.compensationRange
            if (steps.last > steps.first) {
                Label("EV %+.1f".format(exposure.compensationSteps * ranges.compensationStep))
                Slider(
                    value = exposure.compensationSteps.toFloat(),
                    onValueChange = {
                        onChange(
                            controls.copy(
                                exposure = exposure.copy(compensationSteps = it.roundToInt())
                            )
                        )
                    },
                    valueRange = steps.first.toFloat()..steps.last.toFloat()
                )
            }
        }
        is ManualExposure.Manual -> {
            val isoRange = ranges.isoRange ?: return
            val timeRange = ranges.exposureTimeRangeNanos ?: return
            val maxTime = minOf(timeRange.last, LAB_MAX_EXPOSURE_NANOS)
            Label("ISO ${exposure.iso}")
            LogSlider(exposure.iso.toDouble(), isoRange.first.toDouble(), isoRange.last.toDouble()) {
                onChange(controls.copy(exposure = exposure.copy(iso = it.roundToInt())))
            }
            Label("Shutter ${formatShutter(exposure.exposureTimeNanos)}")
            LogSlider(
                exposure.exposureTimeNanos.toDouble(),
                timeRange.first.toDouble(),
                maxTime.toDouble()
            ) {
                onChange(controls.copy(exposure = exposure.copy(exposureTimeNanos = it.toLong())))
            }
        }
    }
}

@Composable
private fun FocusControls(
    controls: ManualControls,
    ranges: ManualControlRanges,
    readout: CaptureReadout?,
    onChange: (ManualControls) -> Unit
) {
    if (!ranges.supportsManualFocus) return
    val focus = controls.focus
    Label("Focus")
    Chips {
        FilterChip(
            selected = focus == ManualFocus.Auto,
            onClick = { onChange(controls.copy(focus = ManualFocus.Auto)) },
            label = { Text("Auto") }
        )
        FilterChip(
            selected = focus is ManualFocus.Manual,
            onClick = {
                val start = (readout?.focusDistanceDiopters ?: 0f)
                    .coerceIn(0f, ranges.minFocusDistanceDiopters)
                onChange(controls.copy(focus = ManualFocus.Manual(start)))
            },
            label = { Text("Manual") }
        )
    }
    if (focus is ManualFocus.Manual) {
        Label("Distance ${formatDistance(focus.diopters)}")
        Slider(
            value = focus.diopters,
            onValueChange = { onChange(controls.copy(focus = ManualFocus.Manual(it))) },
            valueRange = 0f..ranges.minFocusDistanceDiopters
        )
    }
}

@Composable
private fun WhiteBalanceControls(
    controls: ManualControls,
    ranges: ManualControlRanges,
    onChange: (ManualControls) -> Unit
) {
    val wb = controls.whiteBalance
    Label("White balance")
    Chips {
        FilterChip(
            selected = wb is ManualWhiteBalance.Auto,
            onClick = { onChange(controls.copy(whiteBalance = ManualWhiteBalance.Auto())) },
            label = { Text("Auto") }
        )
        if (wb is ManualWhiteBalance.Auto) {
            FilterChip(
                selected = wb.locked,
                onClick = { onChange(controls.copy(whiteBalance = wb.copy(locked = !wb.locked))) },
                label = { Text("Lock") }
            )
        }
        if (ranges.supportsKelvin) {
            FilterChip(
                selected = wb is ManualWhiteBalance.Kelvin,
                onClick = {
                    onChange(
                        controls.copy(whiteBalance = ManualWhiteBalance.Kelvin(DEFAULT_KELVIN))
                    )
                },
                label = { Text("Kelvin") }
            )
        }
        WhiteBalancePreset.entries.filter { it in ranges.whiteBalancePresets }.forEach { preset ->
            FilterChip(
                selected = (wb as? ManualWhiteBalance.Preset)?.preset == preset,
                onClick = { onChange(controls.copy(whiteBalance = ManualWhiteBalance.Preset(preset))) },
                label = { Text(preset.label()) }
            )
        }
    }
    if (wb is ManualWhiteBalance.Kelvin) {
        Label("${wb.kelvin} K")
        Slider(
            value = wb.kelvin.toFloat(),
            onValueChange = {
                onChange(controls.copy(whiteBalance = ManualWhiteBalance.Kelvin(it.roundToInt())))
            },
            valueRange = KELVIN_RANGE.first.toFloat()..KELVIN_RANGE.last.toFloat()
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun Chips(content: @Composable () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
        modifier = Modifier.horizontalScroll(rememberScrollState())
    ) { content() }
}

/** A slider that moves evenly in stops, for ISO and shutter. */
@Composable
private fun LogSlider(value: Double, min: Double, max: Double, onChange: (Double) -> Unit) {
    val span = ln(max / min)
    Slider(
        value = (ln(value.coerceIn(min, max) / min) / span).toFloat(),
        onValueChange = { onChange(min * (max / min).pow(it.toDouble())) }
    )
}

/** "WARM_FLUORESCENT" becomes "Warm Fluorescent": each word capitalized. */
private fun WhiteBalancePreset.label(): String =
    name.split('_').joinToString(" ") { word ->
        word.lowercase().replaceFirstChar { it.uppercase() }
    }

private fun CaptureReadout?.describe(): String {
    if (this == null) return "Waiting for the camera…"
    return listOfNotNull(
        iso?.let { "ISO $it" },
        exposureTimeNanos?.let { formatShutter(it) },
        focusDistanceDiopters?.let { formatDistance(it) },
        if (redGain != null && blueGain != null) "R %.2f B %.2f".format(redGain, blueGain) else null
    ).joinToString("  ·  ")
}

private fun formatShutter(nanos: Long): String {
    val seconds = nanos / NANOS_PER_SECOND
    return if (seconds >= 0.3) "%.1f s".format(seconds) else "1/${(1 / seconds).roundToInt()} s"
}

private fun formatDistance(diopters: Float): String =
    if (diopters <= 0f) "∞" else "%.2f m".format(1 / diopters)
