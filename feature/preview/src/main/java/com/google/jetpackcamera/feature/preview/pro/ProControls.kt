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
package com.google.jetpackcamera.feature.preview.pro

import com.google.jetpackcamera.core.camera.RawStack
import androidx.compose.runtime.collectAsState
import com.google.jetpackcamera.model.ProPreset
import androidx.compose.foundation.layout.width
import com.google.jetpackcamera.model.ProCaptureOptions
import com.google.jetpackcamera.model.PhysicalLens
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.jetpackcamera.model.CaptureReadout
import com.google.jetpackcamera.model.KELVIN_RANGE
import com.google.jetpackcamera.model.ManualControlRanges
import com.google.jetpackcamera.model.ManualControls
import com.google.jetpackcamera.model.ManualExposure
import com.google.jetpackcamera.model.ManualFocus
import com.google.jetpackcamera.model.ManualWhiteBalance
import com.google.jetpackcamera.model.WhiteBalancePreset
import kotlin.math.abs
import kotlin.math.roundToInt

// FilmMaster: Pro manual controls (Phase 2), offered in Photo and Video.

/** What the Pro controls show: the settings in use, the lens limits, and what the camera is doing. */
internal data class ProUiState(
    val controls: ManualControls,
    val ranges: ManualControlRanges?,
    val readout: CaptureReadout?,
    val capture: ProCaptureOptions = ProCaptureOptions()
)

/** The Pro section's dials and switches, in their default order. Keys are stored by name. */
internal enum class ProDial(val title: String) {
    SHUTTER("Shutter"),
    ISO("ISO"),
    WHITE_BALANCE("White Balance"),
    FOCUS("Focus"),
    EXPOSURE("Exposure"),
    PEAKING("Peaking"),
    HISTOGRAM("Histogram");

    companion object {
        /** The dials to show, in order, from stored keys; null or unknown keys use the default. */
        fun fromKeys(keys: List<String>?): List<ProDial> =
            keys?.mapNotNull { key -> entries.firstOrNull { it.name == key } } ?: entries
    }
}

internal object ProTokens {
    val PanelShape = RoundedCornerShape(16.dp)
    val ChipShape = RoundedCornerShape(12.dp)
    val PanelBackground = Color.White.copy(alpha = 0.08f)
    val ChipBackground = Color.Black.copy(alpha = 0.55f)
    val ChipSelected = Color.White.copy(alpha = 0.25f)
    val Manual = Color(0xFFFFD600)
    val Spacing: Dp = 6.dp
    val HistogramTopPadding: Dp = 64.dp
    val ScopeDrop: Dp = 40.dp

    /** The viewfinder stays usable up to a 1 s shutter; longer comes with Long Exposure. */
    const val MAX_SHUTTER_NANOS = 1_000_000_000L
    const val NANOS_PER_SECOND = 1_000_000_000.0
    const val DEFAULT_KELVIN = 5500
    const val KELVIN_STEP = 100
    const val MAX_EV = 2f
    const val MAIN_LENS_MM = 24
    val LabelWidth: Dp = 102.dp
}

/** Shutter speeds in third stops, from 1/8000 s to 1 s. */
private val ShutterStops: List<Long> = listOf(
    8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400, 320, 250,
    200, 160, 125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4, 3
).map { (ProTokens.NANOS_PER_SECOND / it).toLong() } +
    listOf(0.4, 0.5, 0.6, 0.8, 1.0).map { (it * ProTokens.NANOS_PER_SECOND).toLong() }

/** ISO values in third stops. */
private val IsoStops = listOf(
    25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600,
    2000, 2500, 3200, 4000, 5000, 6400
)

/** What the Pro controls draw on the viewfinder: focus peaking (while focusing by hand) and the histogram. */
@Composable
internal fun ProOverlays(
    state: ProUiState,
    peaking: Boolean,
    histogram: Boolean,
    zebra: Zebra,
    scope: Scope,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize()) {
        if (zebra != Zebra.OFF) ZebraOverlay(zebra, Modifier.fillMaxSize())
        if (peaking && state.controls.focus is ManualFocus.Manual) {
            FocusPeakingOverlay(Modifier.fillMaxSize())
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 12.dp)
                .padding(top = ProTokens.HistogramTopPadding)
        ) {
            if (histogram) LiveHistogram()
            // Below the microphone label.
            if (scope != Scope.OFF) {
                ScopeView(scope, Modifier.padding(top = if (histogram) 0.dp else ProTokens.ScopeDrop))
            }
        }
    }
}

/**
 * The Pro dials (Shutter, ISO, White Balance, Focus, Exposure) and the Peaking and Histogram
 * switches, shown in the camera tools panel. Tapping a dial opens its slider below the row.
 */
@Composable
internal fun ProDialsSection(
    state: ProUiState,
    onChange: (ManualControls) -> Unit,
    peaking: Boolean,
    onPeakingChange: (Boolean) -> Unit,
    histogram: Boolean,
    onHistogramChange: (Boolean) -> Unit,
    onCaptureChange: (ProCaptureOptions) -> Unit,
    modifier: Modifier = Modifier,
    video: Boolean = false,
    hdrVideo: Boolean = false,
    presets: List<ProPreset> = emptyList(),
    onSavePreset: (String) -> Unit = {},
    onLoadPreset: (ProPreset) -> Unit = {},
    onDeletePreset: (ProPreset) -> Unit = {},
    dialKeys: List<String>? = null,
    onDialKeysChange: (List<String>) -> Unit = {}
) {
    var open by rememberSaveable { mutableStateOf<ProDial?>(null) }
    var editingDials by rememberSaveable { mutableStateOf(false) }
    val shownDials = ProDial.fromKeys(dialKeys)
    val controls = state.controls
    val ranges = state.ranges
    val capture = state.capture
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ProTokens.Spacing)) {
        if (video) {
            LabeledChips("Profile") {
                PanelChip("Standard", !controls.flatProfile) {
                    onChange(controls.copy(flatProfile = false))
                }
                if (!hdrVideo) {
                    PanelChip("Flat", controls.flatProfile) {
                        onChange(controls.copy(flatProfile = true))
                    }
                }
            }
            if (hdrVideo) {
                Text(
                    "Turn HDR off to use the Flat profile.",
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp
                )
            }
        }
        val lenses = ranges?.physicalLenses.orEmpty().takeIf { !video }.orEmpty()
        if (lenses.size > 1) {
            LabeledChips("Lens") {
                PanelChip("Auto", capture.physicalCameraId == null) {
                    onCaptureChange(capture.copy(physicalCameraId = null))
                }
                lenses.forEach { lens ->
                    PanelChip(lensLabel(lens, lenses), capture.physicalCameraId == lens.cameraId) {
                        onCaptureChange(capture.copy(physicalCameraId = lens.cameraId))
                    }
                }
            }
        }
        if (!video && ranges?.supportsRaw == true) {
            LabeledChips("RAW") {
                PanelChip("Off", !capture.raw) { onCaptureChange(capture.copy(raw = false)) }
                PanelChip("On", capture.raw) { onCaptureChange(capture.copy(raw = true)) }
            }
            // FilmMaster: multi-frame RAW merges several DNGs into one with less noise.
            if (capture.raw) {
                val rawFrames by RawStack.frames.collectAsState()
                LabeledChips("RAW Frames") {
                    RawStack.choices.forEach { n ->
                        PanelChip("$n", rawFrames == n) { RawStack.setFrames(n) }
                    }
                }
            }
        }
        PresetsRow(
            presets = presets,
            onSave = onSavePreset,
            onLoad = onLoadPreset,
            onDelete = onDeletePreset
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(ProTokens.Spacing)
        ) {
            shownDials.forEach { dial ->
                when (dial) {
                    ProDial.PEAKING ->
                        DialChip(dial.title, if (peaking) "On" else "Off", peaking, false) {
                            onPeakingChange(!peaking)
                        }
                    ProDial.HISTOGRAM ->
                        DialChip(dial.title, if (histogram) "On" else "Off", histogram, false) {
                            onHistogramChange(!histogram)
                        }
                    else -> {
                        if (dial == ProDial.EXPOSURE &&
                            controls.exposure is ManualExposure.Manual
                        ) {
                            return@forEach
                        }
                        if (dial == ProDial.FOCUS && ranges?.supportsManualFocus == false) {
                            return@forEach
                        }
                        DialChip(
                            title = dial.title,
                            value = dialValue(dial, state),
                            manual = isManual(dial, controls),
                            selected = open == dial,
                            onClick = { open = if (open == dial) null else dial }
                        )
                    }
                }
            }
            DialChip("Dials", "Edit", false, editingDials) { editingDials = !editingDials }
        }
        if (editingDials) {
            DialEditor(
                shown = shownDials,
                onChange = { dials -> onDialKeysChange(dials.map { it.name }) },
                onDone = { editingDials = false }
            )
        } else if (open != null && open in shownDials && ranges != null) {
            DialPanel(open!!, state, onChange)
        }
    }
}

@Composable
private fun DialChip(
    title: String,
    value: String,
    manual: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        Modifier
            .clip(ProTokens.ChipShape)
            .background(if (selected) ProTokens.ChipSelected else ProTokens.ChipBackground)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
        Text(
            value,
            color = if (manual) ProTokens.Manual else Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun DialPanel(dial: ProDial, state: ProUiState, onChange: (ManualControls) -> Unit) {
    val ranges = state.ranges ?: return
    val controls = state.controls
    Column(
        Modifier
            .fillMaxWidth()
            .clip(ProTokens.PanelShape)
            .background(ProTokens.PanelBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (dial) {
            ProDial.SHUTTER, ProDial.ISO -> ExposurePanel(dial, state, onChange)
            ProDial.WHITE_BALANCE -> WhiteBalancePanel(controls, ranges, onChange)
            ProDial.FOCUS -> FocusPanel(controls, ranges, state.readout, onChange)
            ProDial.EXPOSURE -> CompensationPanel(controls, ranges, onChange)
            ProDial.PEAKING, ProDial.HISTOGRAM -> {}
        }
    }
}

@Composable
private fun AutoManualChips(isAuto: Boolean, onAuto: () -> Unit, onManual: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(ProTokens.Spacing)) {
        PanelChip("Auto", isAuto, onAuto)
        PanelChip("Manual", !isAuto, onManual)
    }
}

@Composable
internal fun PanelChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            labelColor = Color.White,
            selectedLabelColor = Color.Black,
            selectedContainerColor = Color.White
        )
    )
}

@Composable
private fun ExposurePanel(dial: ProDial, state: ProUiState, onChange: (ManualControls) -> Unit) {
    val ranges = state.ranges ?: return
    val controls = state.controls
    val isoRange = ranges.isoRange
    val timeRange = ranges.exposureTimeRangeNanos
    if (isoRange == null || timeRange == null) {
        Text("This lens has no manual exposure.", color = Color.White)
        return
    }
    val shutters = ShutterStops.filter {
        it in timeRange && it <= ProTokens.MAX_SHUTTER_NANOS
    }
    val isos = IsoStops.filter { it in isoRange }
    val exposure = controls.exposure
    AutoManualChips(
        isAuto = exposure is ManualExposure.Auto,
        onAuto = { onChange(controls.copy(exposure = ManualExposure.Auto())) },
        onManual = {
            if (exposure is ManualExposure.Manual) return@AutoManualChips
            // Start from what auto exposure is using now, so the picture doesn't jump.
            val iso = nearest(isos, state.readout?.iso ?: isos.first())
            val time = nearest(shutters, state.readout?.exposureTimeNanos ?: shutters.first())
            onChange(controls.copy(exposure = ManualExposure.Manual(iso, time)))
        }
    )
    if (exposure !is ManualExposure.Manual) {
        Text(
            "Shutter and ISO are set together. Tap Manual to set them yourself.",
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 12.sp
        )
        return
    }
    if (dial == ProDial.SHUTTER) {
        StopSlider(
            label = formatShutter(exposure.exposureTimeNanos),
            stops = shutters,
            value = exposure.exposureTimeNanos
        ) { onChange(controls.copy(exposure = exposure.copy(exposureTimeNanos = it))) }
    } else {
        StopSlider(
            label = "ISO ${exposure.iso}",
            stops = isos,
            value = exposure.iso
        ) { onChange(controls.copy(exposure = exposure.copy(iso = it))) }
    }
}

@Composable
private fun <T : Comparable<T>> StopSlider(
    label: String,
    stops: List<T>,
    value: T,
    onValue: (T) -> Unit
) {
    if (stops.isEmpty()) return
    val index = stops.indexOfFirst { it >= value }.let { if (it < 0) stops.lastIndex else it }
    Text(label, color = ProTokens.Manual, fontWeight = FontWeight.SemiBold)
    Slider(
        value = index.toFloat(),
        onValueChange = { onValue(stops[it.roundToInt().coerceIn(0, stops.lastIndex)]) },
        valueRange = 0f..stops.lastIndex.toFloat(),
        steps = (stops.size - 2).coerceAtLeast(0)
    )
}

@Composable
private fun WhiteBalancePanel(
    controls: ManualControls,
    ranges: ManualControlRanges,
    onChange: (ManualControls) -> Unit
) {
    val wb = controls.whiteBalance
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(ProTokens.Spacing)
    ) {
        PanelChip("Auto", wb is ManualWhiteBalance.Auto) {
            onChange(controls.copy(whiteBalance = ManualWhiteBalance.Auto()))
        }
        if (ranges.supportsKelvin) {
            PanelChip("Kelvin", wb is ManualWhiteBalance.Kelvin) {
                if (wb !is ManualWhiteBalance.Kelvin) {
                    onChange(
                        controls.copy(
                            whiteBalance = ManualWhiteBalance.Kelvin(ProTokens.DEFAULT_KELVIN)
                        )
                    )
                }
            }
        }
        WhiteBalancePreset.entries.filter { it in ranges.whiteBalancePresets }.forEach { preset ->
            PanelChip(preset.label(), (wb as? ManualWhiteBalance.Preset)?.preset == preset) {
                onChange(controls.copy(whiteBalance = ManualWhiteBalance.Preset(preset)))
            }
        }
    }
    if (wb is ManualWhiteBalance.Kelvin) {
        Text("${wb.kelvin} K", color = ProTokens.Manual, fontWeight = FontWeight.SemiBold)
        Slider(
            value = wb.kelvin.toFloat(),
            onValueChange = {
                val k = (it / ProTokens.KELVIN_STEP).roundToInt() * ProTokens.KELVIN_STEP
                onChange(controls.copy(whiteBalance = ManualWhiteBalance.Kelvin(k)))
            },
            valueRange = KELVIN_RANGE.first.toFloat()..KELVIN_RANGE.last.toFloat()
        )
    }
}

@Composable
private fun FocusPanel(
    controls: ManualControls,
    ranges: ManualControlRanges,
    readout: CaptureReadout?,
    onChange: (ManualControls) -> Unit
) {
    val focus = controls.focus
    val maxDiopters = ranges.minFocusDistanceDiopters
    AutoManualChips(
        isAuto = focus == ManualFocus.Auto,
        onAuto = { onChange(controls.copy(focus = ManualFocus.Auto)) },
        onManual = {
            if (focus is ManualFocus.Manual) return@AutoManualChips
            val start = (readout?.focusDistanceDiopters ?: 0f).coerceIn(0f, maxDiopters)
            onChange(controls.copy(focus = ManualFocus.Manual(start)))
        }
    )
    if (focus is ManualFocus.Manual) {
        Text(
            formatDistance(focus.diopters),
            color = ProTokens.Manual,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = focus.diopters,
            onValueChange = { onChange(controls.copy(focus = ManualFocus.Manual(it))) },
            valueRange = 0f..maxDiopters
        )
        Row(Modifier.fillMaxWidth()) {
            Text("Far", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("Near", color = Color.White, fontSize = 12.sp, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun CompensationPanel(
    controls: ManualControls,
    ranges: ManualControlRanges,
    onChange: (ManualControls) -> Unit
) {
    val exposure = controls.exposure as? ManualExposure.Auto ?: return
    val step = ranges.compensationStep
    if (step <= 0f) return
    val limit = (ProTokens.MAX_EV / step).toInt()
    val min = maxOf(ranges.compensationRange.first, -limit)
    val max = minOf(ranges.compensationRange.last, limit)
    Text(
        formatEv(exposure.compensationSteps * step),
        color = if (exposure.compensationSteps != 0) ProTokens.Manual else Color.White,
        fontWeight = FontWeight.SemiBold
    )
    Slider(
        value = exposure.compensationSteps.toFloat(),
        onValueChange = {
            onChange(controls.copy(exposure = exposure.copy(compensationSteps = it.roundToInt())))
        },
        valueRange = min.toFloat()..max.toFloat(),
        steps = (max - min - 1).coerceAtLeast(0)
    )
}

@Composable
internal fun LabeledChips(label: String, chips: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, modifier = Modifier.width(ProTokens.LabelWidth))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(ProTokens.Spacing)
        ) { chips() }
    }
}

/**
 * "Ultra Wide" for a lens wider than the main one, "Main" for the one nearest a 24 mm view, and
 * "Telephoto" for a longer one.
 */
private fun lensLabel(lens: PhysicalLens, all: List<PhysicalLens>): String {
    val main = all.minByOrNull { abs(it.equivalentFocalLengthMm - ProTokens.MAIN_LENS_MM) }
        ?: return "${lens.equivalentFocalLengthMm} mm"
    return when {
        lens == main -> "Main"
        lens.equivalentFocalLengthMm < main.equivalentFocalLengthMm -> "Ultra Wide"
        else -> "Telephoto"
    }
}

private fun isManual(dial: ProDial, controls: ManualControls): Boolean = when (dial) {
    ProDial.SHUTTER, ProDial.ISO -> controls.exposure is ManualExposure.Manual
    ProDial.WHITE_BALANCE -> controls.whiteBalance !is ManualWhiteBalance.Auto
    ProDial.FOCUS -> controls.focus is ManualFocus.Manual
    ProDial.EXPOSURE -> (controls.exposure as? ManualExposure.Auto)?.compensationSteps != 0
    ProDial.PEAKING, ProDial.HISTOGRAM -> false
}

private fun dialValue(dial: ProDial, state: ProUiState): String {
    val controls = state.controls
    val readout = state.readout
    val exposure = controls.exposure
    return when (dial) {
        ProDial.SHUTTER -> when (exposure) {
            is ManualExposure.Manual -> formatShutter(exposure.exposureTimeNanos)
            is ManualExposure.Auto ->
                readout?.exposureTimeNanos?.let { "A " + formatShutter(it) } ?: "Auto"
        }
        ProDial.ISO -> when (exposure) {
            is ManualExposure.Manual -> "${exposure.iso}"
            is ManualExposure.Auto -> readout?.iso?.let { "A $it" } ?: "Auto"
        }
        ProDial.WHITE_BALANCE -> when (val wb = controls.whiteBalance) {
            is ManualWhiteBalance.Auto -> "Auto"
            is ManualWhiteBalance.Kelvin -> "${wb.kelvin} K"
            is ManualWhiteBalance.Preset -> wb.preset.label()
            is ManualWhiteBalance.Gains -> "Underwater"
        }
        ProDial.FOCUS -> when (val focus = controls.focus) {
            ManualFocus.Auto -> "Auto"
            is ManualFocus.Manual -> formatDistance(focus.diopters)
        }
        ProDial.EXPOSURE -> {
            val step = state.ranges?.compensationStep ?: 0f
            formatEv(((exposure as? ManualExposure.Auto)?.compensationSteps ?: 0) * step)
        }
        ProDial.PEAKING, ProDial.HISTOGRAM -> ""
    }
}

private fun nearest(stops: List<Long>, value: Long): Long =
    stops.minByOrNull { abs(it - value) } ?: value

private fun nearest(stops: List<Int>, value: Int): Int =
    stops.minByOrNull { abs(it - value) } ?: value

/** "WARM_FLUORESCENT" becomes "Warm Fluorescent". */
private fun WhiteBalancePreset.label(): String =
    name.split('_').joinToString(" ") { word ->
        word.lowercase().replaceFirstChar { it.uppercase() }
    }

private fun formatShutter(nanos: Long): String {
    val seconds = nanos / ProTokens.NANOS_PER_SECOND
    return if (seconds >= 0.3) {
        "%.1f s".format(seconds).replace(".0 s", " s")
    } else {
        "1/${(1 / seconds).roundToInt()}"
    }
}

private fun formatDistance(diopters: Float): String = when {
    diopters <= 0.01f -> "∞"
    1 / diopters >= 10f -> "%.0f m".format(1 / diopters)
    1 / diopters >= 1f -> "%.1f m".format(1 / diopters)
    else -> "%.0f cm".format(100 / diopters)
}

private fun formatEv(ev: Float): String = if (abs(ev) < 0.05f) "0.0" else "%+.1f".format(ev)
