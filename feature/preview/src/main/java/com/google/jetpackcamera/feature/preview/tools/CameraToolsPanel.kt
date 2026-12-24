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
package com.google.jetpackcamera.feature.preview.tools

import com.google.jetpackcamera.core.camera.horizon.HorizonLock
import com.google.jetpackcamera.feature.preview.smart.SkyGuide
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.google.jetpackcamera.core.camera.group.Group
import com.google.jetpackcamera.core.camera.group.GroupShot
import com.google.jetpackcamera.core.camera.group.ExposureBlend
import com.google.jetpackcamera.core.camera.group.MultiExposure
import com.google.jetpackcamera.core.camera.motion.MotionStyle
import com.google.jetpackcamera.core.camera.portrait.BlurStyle
import com.google.jetpackcamera.core.camera.portrait.PORTRAIT_F_NUMBERS
import com.google.jetpackcamera.core.camera.portrait.DEFAULT_F_NUMBER
import com.google.jetpackcamera.core.camera.portrait.Portrait
import com.google.jetpackcamera.core.camera.portrait.PortraitLight
import com.google.jetpackcamera.core.camera.portrait.PortraitSettings
import com.google.jetpackcamera.core.camera.timelapse.NIGHT_SHUTTERS_MILLIS
import com.google.jetpackcamera.model.TimeLapseStyle
import com.google.jetpackcamera.core.camera.timelapse.TIME_LAPSE_SPEEDS
import com.google.jetpackcamera.core.camera.timelapse.TIME_LAPSE_AUTO
import com.google.jetpackcamera.core.camera.slowmo.SLOW_MOTION_FPS_4X
import com.google.jetpackcamera.core.camera.slowmo.SLOW_MOTION_FPS_8X
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.jetpackcamera.core.camera.widescreen.Widescreen
import com.google.jetpackcamera.core.camera.widescreen.WidescreenFraming
import com.google.jetpackcamera.feature.preview.pro.Scope
import com.google.jetpackcamera.feature.preview.pro.Zebra

// FilmMaster: one top-bar button opens this panel over the viewfinder. It holds what used to be
// separate top-bar icons (Burst, Timer, Grid), the Pro dials, and the debug Lab.

private object ToolsTokens {
    val ButtonSize: Dp = 40.dp
    val IconSize: Dp = 24.dp
    val PanelTopPadding: Dp = 60.dp
    val PanelMaxHeight: Dp = 560.dp
    val PanelShape = RoundedCornerShape(20.dp)
    val PanelBackground = Color.Black.copy(alpha = 0.82f)
    val OnBackground = Color.White.copy(alpha = 0.25f)
    val Active = Color(0xFFFFD600)
    val LabelWidth: Dp = 102.dp
}

/** The top-bar button. A yellow dot shows when something is on (Burst, Timer or manual Pro). */
@Composable
internal fun CameraToolsButton(
    open: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(ToolsTokens.ButtonSize)
            .clip(CircleShape)
            .then(
                if (open) Modifier.background(ToolsTokens.OnBackground, CircleShape) else Modifier
            )
            .semantics { contentDescription = "Camera tools" }
    ) {
        Box {
            Canvas(Modifier.size(ToolsTokens.IconSize)) {
                // Three slider lines with knobs.
                val stroke = 2.dp.toPx()
                val knob = 3.5.dp.toPx()
                listOf(0.25f to 0.65f, 0.5f to 0.3f, 0.75f to 0.55f).forEach { (y, x) ->
                    val cy = size.height * y
                    drawLine(
                        Color.White,
                        Offset(0f, cy),
                        Offset(size.width, cy),
                        stroke,
                        StrokeCap.Round
                    )
                    drawCircle(Color.White, knob, Offset(size.width * x, cy))
                }
            }
            if (active) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(7.dp)
                        .background(ToolsTokens.Active, CircleShape)
                )
            }
        }
    }
}

/**
 * The camera tools panel: Burst, Timer and Grid for every mode, then [proContent] in Photo and Video,
 * and [onOpenLab] in debug builds.
 */
@Composable
internal fun CameraToolsPanel(
    burstOn: Boolean,
    onBurstChange: (Boolean) -> Unit,
    timerSeconds: Int,
    onTimerChange: (Int) -> Unit,
    // FilmMaster: the palm timer (raise a hand to press the shutter).
    palmOn: Boolean,
    onPalmSelect: () -> Unit,
    gridOn: Boolean,
    onGridChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLab: (() -> Unit)? = null,
    proContent: (@Composable () -> Unit)? = null,
    // FilmMaster: Slow Motion's capture rate (120 or 240 fps); null outside Slow Motion.
    slowMotionFps: Int? = null,
    onSlowMotionFpsChange: (Int) -> Unit = {},
    // FilmMaster: Time Lapse's choices; null outside Time Lapse.
    timeLapse: TimeLapseChoices? = null,
    onTimeLapseSpeedChange: (Int) -> Unit = {},
    onTimeLapseStyleChange: (TimeLapseStyle) -> Unit = {},
    onNightShutterChange: (Int) -> Unit = {},
    // FilmMaster: Video mode's Cinematic Pan; null outside plain Video.
    cinematicPan: Boolean? = null,
    onCinematicPanChange: (Boolean) -> Unit = {},
    // FilmMaster: Video mode's FanCam; null outside plain Video.
    fanCam: Boolean? = null,
    onFanCamChange: (Boolean) -> Unit = {},
    // FilmMaster: Video mode's Cinematic Blur; null outside plain Video.
    cinematicBlur: Boolean? = null,
    onCinematicBlurChange: (Boolean) -> Unit = {},
    // FilmMaster: Photo mode's Best Take and Add Me; null outside plain Photo.
    groupShot: GroupShot? = null,
    // FilmMaster: Video mode's Horizon Lock; null outside plain Video.
    horizonLock: Boolean? = null,
    // FilmMaster: opens Director's View; null outside plain Video.
    onOpenDirectorsView: (() -> Unit)? = null,
    // FilmMaster: opens 3D Scan and Measure; null outside Photo and Scan.
    onOpenScan3d: (() -> Unit)? = null,
    // FilmMaster: Video mode's Single Take; null outside plain Video.
    singleTake: Boolean? = null,
    onSingleTakeChange: (Boolean) -> Unit = {},
    /** FilmMaster: the shared virtual aperture, for Cinematic Blur. */
    blurFNumber: Float = DEFAULT_F_NUMBER,
    // FilmMaster: Motion mode's style; null outside Motion mode.
    motionStyle: MotionStyle? = null,
    onMotionStyleChange: (MotionStyle) -> Unit = {},
    // FilmMaster: Underwater color correction; null outside Photo and Video.
    underwater: Boolean? = null,
    onUnderwaterChange: (Boolean) -> Unit = {},
    /** FilmMaster: touch off, volume keys work the camera. */
    onUnderwaterLock: () -> Unit = {},
    // FilmMaster: Portrait mode's choices; null outside Portrait.
    portrait: PortraitSettings? = null,
    // FilmMaster: the crop that follows faces; null when the front camera isn't in use.
    selfieFraming: Boolean? = null,
    onSelfieFramingChange: (Boolean) -> Unit = {},
    // FilmMaster: Widescreen mode's framing; null outside Widescreen.
    widescreen: WidescreenFraming? = null,
    // FilmMaster: the Filter row; null outside Photo and Video.
    filterContent: (@Composable () -> Unit)? = null,
    // FilmMaster: the repeat timer's photos per press; null where a press isn't one photo.
    repeatShots: Int? = null,
    onRepeatChange: (Int) -> Unit = {},
    // FilmMaster: zebra stripes and the scopes; null outside Photo and Video.
    zebra: Zebra? = null,
    onZebraChange: (Zebra) -> Unit = {},
    scope: Scope = Scope.OFF,
    onScopeChange: (Scope) -> Unit = {}
) {
    Column(
        modifier
            .padding(top = ToolsTokens.PanelTopPadding, start = 12.dp, end = 12.dp)
            .fillMaxWidth()
            .heightIn(max = ToolsTokens.PanelMaxHeight)
            .clip(ToolsTokens.PanelShape)
            .background(ToolsTokens.PanelBackground)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Camera Tools",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onClose) { Text("Done") }
        }
        if (slowMotionFps != null) {
            OptionRow("Speed") {
                ToolChip("4x", slowMotionFps == SLOW_MOTION_FPS_4X) {
                    onSlowMotionFpsChange(SLOW_MOTION_FPS_4X)
                }
                ToolChip("8x", slowMotionFps == SLOW_MOTION_FPS_8X) {
                    onSlowMotionFpsChange(SLOW_MOTION_FPS_8X)
                }
            }
        }
        if (selfieFraming != null) {
            OptionRow("Selfie Framing") {
                ToolChip("Off", !selfieFraming) { onSelfieFramingChange(false) }
                ToolChip("On", selfieFraming) { onSelfieFramingChange(true) }
            }
        }
        if (widescreen != null) {
            OptionRow("Framing") {
                WidescreenFraming.entries.forEach { framing ->
                    ToolChip(framing.label, widescreen == framing) { Widescreen.setFraming(framing) }
                }
            }
        }
        if (portrait != null) {
            OptionRow("Light") {
                PortraitLight.entries.forEach { light ->
                    ToolChip(light.label, portrait.light == light) { Portrait.setLight(light) }
                }
            }
            OptionRow("Aperture") {
                PORTRAIT_F_NUMBERS.forEach { f ->
                    val label = if (f % 1f == 0f) "f/${f.toInt()}" else "f/$f"
                    ToolChip(label, portrait.fNumber == f) { Portrait.setFNumber(f) }
                }
            }
            OptionRow("Blur Style") {
                BlurStyle.entries.forEach { style ->
                    ToolChip(style.label, portrait.style == style) { Portrait.setStyle(style) }
                }
            }
            OptionRow("Retouch") {
                ToolChip("Off", !portrait.retouch) { Portrait.setRetouch(false) }
                ToolChip("On", portrait.retouch) { Portrait.setRetouch(true) }
            }
        }
        if (motionStyle != null) {
            OptionRow("Style") {
                MotionStyle.entries.forEach { style ->
                    ToolChip(style.label, motionStyle == style) { onMotionStyleChange(style) }
                }
            }
            // FilmMaster: Sky Guide draws the constellations over the viewfinder for Astro.
            if (motionStyle == MotionStyle.ASTRO) {
                val sky by SkyGuide.on.collectAsState()
                OptionRow("Sky Guide") {
                    ToolChip("Off", !sky) { SkyGuide.set(false) }
                    ToolChip("On", sky) { SkyGuide.set(true) }
                }
            }
        }
        if (cinematicPan != null) {
            val fan = fanCam == true
            val blur = cinematicBlur == true
            val single = singleTake == true
            OptionRow("Style") {
                ToolChip("Normal", !cinematicPan && !fan && !blur && !single) {
                    onCinematicPanChange(false)
                    onFanCamChange(false)
                    onCinematicBlurChange(false)
                    onSingleTakeChange(false)
                }
                ToolChip("Single Take", single) { onSingleTakeChange(true) }
                ToolChip("Cinematic Blur", blur) { onCinematicBlurChange(true) }
                ToolChip("Cinematic Pan", cinematicPan) { onCinematicPanChange(true) }
                ToolChip("FanCam", fan) { onFanCamChange(true) }
            }
            if (blur) {
                OptionRow("Aperture") {
                    PORTRAIT_F_NUMBERS.forEach { f ->
                        val label = if (f % 1f == 0f) "f/${f.toInt()}" else "f/$f"
                        ToolChip(label, blurFNumber == f) { Portrait.setFNumber(f) }
                    }
                }
                val blurSettings by Portrait.settings.collectAsState()
                OptionRow("Blur Style") {
                    BlurStyle.entries.forEach { style ->
                        ToolChip(style.label, blurSettings.style == style) {
                            Portrait.setStyle(style)
                        }
                    }
                }
            }
        }
        if (timeLapse != null) {
            OptionRow("Style") {
                TimeLapseStyle.entries.forEach { style ->
                    ToolChip(style.label(), timeLapse.style == style) {
                        onTimeLapseStyleChange(style)
                    }
                }
            }
            if (timeLapse.style == TimeLapseStyle.STANDARD ||
                timeLapse.style == TimeLapseStyle.HYPERLAPSE
            ) {
                OptionRow("Speed") {
                    TIME_LAPSE_SPEEDS.forEach { speed ->
                        val label = if (speed == TIME_LAPSE_AUTO) "Auto" else "${speed}x"
                        ToolChip(label, timeLapse.speed == speed) { onTimeLapseSpeedChange(speed) }
                    }
                }
            } else {
                OptionRow("Shutter") {
                    NIGHT_SHUTTERS_MILLIS.forEach { millis ->
                        val label = if (millis == TIME_LAPSE_AUTO) "Auto" else "${millis / 1000} s"
                        ToolChip(label, timeLapse.shutterMillis == millis) {
                            onNightShutterChange(millis)
                        }
                    }
                }
            }
        }
        if (onOpenScan3d != null) {
            OptionRow("3D Scan") {
                ToolChip("Open", false) { onOpenScan3d() }
            }
        }
        if (onOpenDirectorsView != null) {
            OptionRow("Director's View") {
                ToolChip("Open", false) { onOpenDirectorsView() }
            }
        }
        if (horizonLock != null) {
            OptionRow("Horizon Lock") {
                ToolChip("Off", !horizonLock) { HorizonLock.set(false) }
                ToolChip("On", horizonLock) { HorizonLock.set(true) }
            }
        }
        if (groupShot != null) {
            OptionRow("Group") {
                GroupShot.entries.forEach { shot ->
                    ToolChip(shot.label, groupShot == shot) { Group.set(shot) }
                }
            }
            val blend by MultiExposure.blend.collectAsState()
            OptionRow("Multiple Exposure") {
                ExposureBlend.entries.forEach { b ->
                    ToolChip(b.label, blend == b) { MultiExposure.setBlend(b) }
                }
            }
        }
        filterContent?.invoke()
        // FilmMaster: Motion mode takes one multi-frame photo per press, so no burst.
        if (motionStyle == null) {
            OptionRow("Burst") {
                ToolChip("Off", !burstOn) { onBurstChange(false) }
                ToolChip("On", burstOn) { onBurstChange(true) }
            }
        }
        OptionRow("Timer") {
            listOf(0 to "Off", 3 to "3 s", 10 to "10 s").forEach { (seconds, label) ->
                ToolChip(label, !palmOn && timerSeconds == seconds) { onTimerChange(seconds) }
            }
            ToolChip("Palm", palmOn) { onPalmSelect() }
        }
        if (repeatShots != null) {
            OptionRow("Repeat") {
                listOf(1 to "Off", 3 to "3 Photos", 5 to "5 Photos", 10 to "10 Photos")
                    .forEach { (photos, label) ->
                        ToolChip(label, repeatShots == photos) { onRepeatChange(photos) }
                    }
            }
        }
        OptionRow("Grid") {
            ToolChip("Off", !gridOn) { onGridChange(false) }
            ToolChip("On", gridOn) { onGridChange(true) }
        }
        if (zebra != null) {
            OptionRow("Zebra") {
                Zebra.entries.forEach { z -> ToolChip(z.label, zebra == z) { onZebraChange(z) } }
            }
            OptionRow("Scope") {
                Scope.entries.forEach { s -> ToolChip(s.label, scope == s) { onScopeChange(s) } }
            }
        }
        if (underwater != null) {
            OptionRow("Underwater") {
                ToolChip("Off", !underwater) { onUnderwaterChange(false) }
                ToolChip("On", underwater) { onUnderwaterChange(true) }
            }
            OptionRow("Underwater Lock") {
                ToolChip("Turn On", false) { onUnderwaterLock() }
            }
        }
        if (proContent != null) {
            Text("Pro", color = Color.White, fontWeight = FontWeight.SemiBold)
            proContent()
        }
        if (onOpenLab != null) {
            TextButton(onClick = onOpenLab) { Text("Lab: Manual Controls (debug)") }
        }
    }
}

/** FilmMaster: Time Lapse's choices as Camera Tools shows them. */
data class TimeLapseChoices(val style: TimeLapseStyle, val speed: Int, val shutterMillis: Int)

private fun TimeLapseStyle.label(): String = when (this) {
    TimeLapseStyle.STANDARD -> "Standard"
    TimeLapseStyle.HYPERLAPSE -> "Hyperlapse"
    TimeLapseStyle.NIGHT -> "Night"
    TimeLapseStyle.STAR_TRAILS -> "Star Trails"
}

@Composable
private fun OptionRow(label: String, chips: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, modifier = Modifier.width(ToolsTokens.LabelWidth))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) { chips() }
    }
}

@Composable
private fun ToolChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
