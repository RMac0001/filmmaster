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
package com.google.jetpackcamera.settings.keep

import androidx.datastore.preferences.core.intPreferencesKey
import com.google.jetpackcamera.model.ProPreset
import com.google.jetpackcamera.model.WhiteBalancePreset
import com.google.jetpackcamera.model.ManualWhiteBalance
import com.google.jetpackcamera.model.ManualFocus
import com.google.jetpackcamera.model.ManualExposure
import com.google.jetpackcamera.model.ManualControls
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.jetpackcamera.model.AspectRatio
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.FlashMode
import com.google.jetpackcamera.model.LensFacing
import com.google.jetpackcamera.model.StabilizationMode
import com.google.jetpackcamera.settings.model.CameraAppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsToKeepDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "filmmaster_settings_to_keep")

/** Which camera-screen choices survive closing the app. */
data class KeepChoices(
    val cameraMode: Boolean = true,
    val lens: Boolean = false,
    val zoom: Boolean = false,
    val perModeSettings: Boolean = true
)

/** One mode's own camera-screen values. */
data class ModeValues(
    val flashMode: FlashMode,
    val aspectRatio: AspectRatio,
    val targetFrameRate: Int,
    val stabilizationMode: StabilizationMode,
    val dynamicRange: DynamicRange
)

/** Everything remembered from the last time the camera screen was used. */
data class KeptState(
    val captureMode: CaptureMode? = null,
    val captureSubModeId: CaptureSubModeId? = null,
    val lensFacing: LensFacing? = null,
    val zoomRatios: Map<LensFacing, Float> = emptyMap(),
    val modeValues: Map<String, ModeValues> = emptyMap()
)

/** The key a mode's values are stored under: parent capture mode plus sub-mode. */
fun CameraAppSettings.modeKey(): String = "${captureMode.name}/${captureSubModeId.value}"

fun CameraAppSettings.modeValues(): ModeValues = ModeValues(
    flashMode = flashMode,
    aspectRatio = aspectRatio,
    targetFrameRate = targetFrameRate,
    stabilizationMode = stabilizationMode,
    dynamicRange = dynamicRange
)

fun CameraAppSettings.withModeValues(values: ModeValues): CameraAppSettings = copy(
    flashMode = values.flashMode,
    aspectRatio = values.aspectRatio,
    targetFrameRate = values.targetFrameRate,
    stabilizationMode = values.stabilizationMode,
    dynamicRange = values.dynamicRange
)

/** Switches on the Camera Extras page. */
data class CameraExtras(
    val shutterSound: Boolean = true,
    val haptics: Boolean = true,
    val hevc: Boolean = false,
    val highBitrate: Boolean = false,
    val floatingShutter: Boolean = false,
    val timestamp: Boolean = false,
    val heif: Boolean = false,
    val voiceCleanup: Boolean = false,
    val windFilter: Boolean = false,
    val sceneOptimizer: Boolean = false,
    val shotSuggestions: Boolean = false,
    val voiceCommands: Boolean = false,
    val trackingAutofocus: Boolean = false,
    val guidedFrame: Boolean = false,
    // Phase 5: Motion Photos (a short clip in each Photo-mode photo) with Top Shot.
    val motionPhotos: Boolean = false,
    // Phase 5: the viewfinder is steadied past 5x zoom (on by default, like Pixel's).
    val zoomStabilization: Boolean = true,
    // Phase 6: a strip of recent shots beside the viewfinder.
    val instantView: Boolean = false,
    // Phase 6: a sharper AI copy of photos zoomed past about 12x.
    val aiZoom: Boolean = false,
    // Phase 8: a hint to wipe the lens when the picture looks hazy.
    val dirtyLens: Boolean = false,
    // Phase 8: the play/pause button on earbuds presses the shutter.
    val earbudShutter: Boolean = false,
    // Phase 8: the front camera follows faces (a Camera Tools row).
    val selfieFraming: Boolean = false
)

/** Phase 6: the Teleprompter's script and how it scrolls. */
data class TeleprompterSettings(
    val script: String = "",
    val wordsPerMinute: Int = 130,
    /** In sp. */
    val textSize: Int = 28
)

/**
 * FilmMaster's "Settings to keep" store, kept apart from JCA's settings file so JCA's format is
 * untouched. Holds the toggles from the Settings to keep page and the last camera-screen state.
 */
@Singleton
class SettingsToKeepStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore get() = context.settingsToKeepDataStore

    val choices: Flow<KeepChoices> = dataStore.data.map { prefs ->
        val defaults = KeepChoices()
        KeepChoices(
            cameraMode = prefs[KEEP_MODE] ?: defaults.cameraMode,
            lens = prefs[KEEP_LENS] ?: defaults.lens,
            zoom = prefs[KEEP_ZOOM] ?: defaults.zoom,
            perModeSettings = prefs[KEEP_PER_MODE] ?: defaults.perModeSettings
        )
    }

    suspend fun setChoices(choices: KeepChoices) {
        dataStore.edit { prefs ->
            prefs[KEEP_MODE] = choices.cameraMode
            prefs[KEEP_LENS] = choices.lens
            prefs[KEEP_ZOOM] = choices.zoom
            prefs[KEEP_PER_MODE] = choices.perModeSettings
        }
    }

    /** Whether the rule-of-thirds grid is shown; remembered across launches. */
    val showGrid: Flow<Boolean> = dataStore.data.map { it[SHOW_GRID] ?: false }

    suspend fun setShowGrid(show: Boolean) {
        dataStore.edit { it[SHOW_GRID] = show }
    }

    /** FilmMaster's Camera Extras page: shutter feedback and the other Phase 1 switches. */
    val extras: Flow<CameraExtras> = dataStore.data.map { prefs ->
        val defaults = CameraExtras()
        CameraExtras(
            shutterSound = prefs[SHUTTER_SOUND] ?: defaults.shutterSound,
            haptics = prefs[HAPTICS] ?: defaults.haptics,
            hevc = prefs[HEVC] ?: defaults.hevc,
            highBitrate = prefs[HIGH_BITRATE] ?: defaults.highBitrate,
            floatingShutter = prefs[FLOATING_SHUTTER] ?: defaults.floatingShutter,
            timestamp = prefs[TIMESTAMP] ?: defaults.timestamp,
            heif = prefs[HEIF] ?: defaults.heif,
            voiceCleanup = prefs[VOICE_CLEANUP] ?: defaults.voiceCleanup,
            windFilter = prefs[WIND_FILTER] ?: defaults.windFilter,
            sceneOptimizer = prefs[SCENE_OPTIMIZER] ?: defaults.sceneOptimizer,
            shotSuggestions = prefs[SHOT_SUGGESTIONS] ?: defaults.shotSuggestions,
            voiceCommands = prefs[VOICE_COMMANDS] ?: defaults.voiceCommands,
            trackingAutofocus = prefs[TRACKING_AUTOFOCUS] ?: defaults.trackingAutofocus,
            guidedFrame = prefs[GUIDED_FRAME] ?: defaults.guidedFrame,
            motionPhotos = prefs[MOTION_PHOTOS] ?: defaults.motionPhotos,
            zoomStabilization = prefs[ZOOM_STABILIZATION] ?: defaults.zoomStabilization,
            instantView = prefs[INSTANT_VIEW] ?: defaults.instantView,
            aiZoom = prefs[AI_ZOOM] ?: defaults.aiZoom,
            dirtyLens = prefs[DIRTY_LENS] ?: defaults.dirtyLens,
            earbudShutter = prefs[EARBUD_SHUTTER] ?: defaults.earbudShutter,
            selfieFraming = prefs[SELFIE_FRAMING] ?: defaults.selfieFraming
        )
    }

    suspend fun setExtras(extras: CameraExtras) {
        dataStore.edit { prefs ->
            prefs[SHUTTER_SOUND] = extras.shutterSound
            prefs[HAPTICS] = extras.haptics
            prefs[HEVC] = extras.hevc
            prefs[HIGH_BITRATE] = extras.highBitrate
            prefs[FLOATING_SHUTTER] = extras.floatingShutter
            prefs[TIMESTAMP] = extras.timestamp
            prefs[HEIF] = extras.heif
            prefs[VOICE_CLEANUP] = extras.voiceCleanup
            prefs[WIND_FILTER] = extras.windFilter
            prefs[SCENE_OPTIMIZER] = extras.sceneOptimizer
            prefs[SHOT_SUGGESTIONS] = extras.shotSuggestions
            prefs[VOICE_COMMANDS] = extras.voiceCommands
            prefs[TRACKING_AUTOFOCUS] = extras.trackingAutofocus
            prefs[GUIDED_FRAME] = extras.guidedFrame
            prefs[MOTION_PHOTOS] = extras.motionPhotos
            prefs[ZOOM_STABILIZATION] = extras.zoomStabilization
            prefs[INSTANT_VIEW] = extras.instantView
            prefs[AI_ZOOM] = extras.aiZoom
            prefs[DIRTY_LENS] = extras.dirtyLens
            prefs[EARBUD_SHUTTER] = extras.earbudShutter
            prefs[SELFIE_FRAMING] = extras.selfieFraming
        }
    }

    /** Saved Pro presets, in the order they were saved. */
    val presets: Flow<List<ProPreset>> =
        dataStore.data.map { decodePresets(it[PRESETS].orEmpty()) }

    suspend fun setPresets(presets: List<ProPreset>) {
        dataStore.edit { it[PRESETS] = encodePresets(presets) }
    }

    /** The Pro dials shown in the camera tools panel, in order (dial keys). Null: the default. */
    val proDials: Flow<List<String>?> = dataStore.data.map { prefs ->
        prefs[PRO_DIALS]?.split(',')?.filter { it.isNotBlank() }
    }

    suspend fun setProDials(keys: List<String>) {
        dataStore.edit { it[PRO_DIALS] = keys.joinToString(",") }
    }

    val teleprompter: Flow<TeleprompterSettings> = dataStore.data.map { prefs ->
        val defaults = TeleprompterSettings()
        TeleprompterSettings(
            script = prefs[PROMPTER_SCRIPT] ?: defaults.script,
            wordsPerMinute = prefs[PROMPTER_SPEED] ?: defaults.wordsPerMinute,
            textSize = prefs[PROMPTER_SIZE] ?: defaults.textSize
        )
    }

    suspend fun setTeleprompter(settings: TeleprompterSettings) {
        dataStore.edit { prefs ->
            prefs[PROMPTER_SCRIPT] = settings.script
            prefs[PROMPTER_SPEED] = settings.wordsPerMinute
            prefs[PROMPTER_SIZE] = settings.textSize
        }
    }

    /** FilmMaster: My Filters as (name, encoded numbers), in the order they were made. */
    val myFilters: Flow<List<Pair<String, String>>> = dataStore.data.map { prefs ->
        prefs[MY_FILTERS].orEmpty().lines().mapNotNull { line ->
            line.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }
    }

    suspend fun setMyFilters(filters: List<Pair<String, String>>) {
        dataStore.edit { prefs ->
            prefs[MY_FILTERS] = filters.joinToString("\n") { (name, numbers) -> "$name\t$numbers" }
        }
    }

    /**
     * Phase 8, Reset to Factory Settings. The things Roger made (Pro presets, My Filters and the
     * Teleprompter's script) stay unless [deleteMine].
     */
    suspend fun resetToDefaults(deleteMine: Boolean) {
        dataStore.edit { prefs ->
            val mine = listOf(PRESETS, MY_FILTERS, PROMPTER_SCRIPT)
                .mapNotNull { key -> prefs[key]?.let { Pair(key, it) } }
            prefs.clear()
            if (!deleteMine) mine.forEach { (key, value) -> prefs[key] = value }
        }
    }

    suspend fun readState(): KeptState = decodeState(dataStore.data.first()[STATE].orEmpty())

    suspend fun writeState(state: KeptState) {
        dataStore.edit { it[STATE] = encodeState(state) }
    }

    private companion object {
        val KEEP_MODE = booleanPreferencesKey("keep_mode")
        val KEEP_LENS = booleanPreferencesKey("keep_lens")
        val KEEP_ZOOM = booleanPreferencesKey("keep_zoom")
        val KEEP_PER_MODE = booleanPreferencesKey("keep_per_mode")
        val STATE = stringPreferencesKey("state")
        val SHOW_GRID = booleanPreferencesKey("show_grid")
        val SHUTTER_SOUND = booleanPreferencesKey("shutter_sound")
        val HAPTICS = booleanPreferencesKey("haptics")
        val HEVC = booleanPreferencesKey("hevc")
        val HIGH_BITRATE = booleanPreferencesKey("high_bitrate")
        val FLOATING_SHUTTER = booleanPreferencesKey("floating_shutter")
        val TIMESTAMP = booleanPreferencesKey("timestamp")
        val HEIF = booleanPreferencesKey("heif")
        val VOICE_CLEANUP = booleanPreferencesKey("voice_cleanup")
        val WIND_FILTER = booleanPreferencesKey("wind_filter")
        val SCENE_OPTIMIZER = booleanPreferencesKey("scene_optimizer")
        val SHOT_SUGGESTIONS = booleanPreferencesKey("shot_suggestions")
        val VOICE_COMMANDS = booleanPreferencesKey("voice_commands")
        val TRACKING_AUTOFOCUS = booleanPreferencesKey("tracking_autofocus")
        val GUIDED_FRAME = booleanPreferencesKey("guided_frame")
        val MOTION_PHOTOS = booleanPreferencesKey("motion_photos")
        val ZOOM_STABILIZATION = booleanPreferencesKey("zoom_stabilization")
        val INSTANT_VIEW = booleanPreferencesKey("instant_view")
        val AI_ZOOM = booleanPreferencesKey("ai_zoom")
        val DIRTY_LENS = booleanPreferencesKey("dirty_lens")
        val EARBUD_SHUTTER = booleanPreferencesKey("earbud_shutter")
        val SELFIE_FRAMING = booleanPreferencesKey("selfie_framing")
        val PROMPTER_SCRIPT = stringPreferencesKey("prompter_script")
        val PROMPTER_SPEED = intPreferencesKey("prompter_speed")
        val PROMPTER_SIZE = intPreferencesKey("prompter_size")
        val PRESETS = stringPreferencesKey("pro_presets")
        val MY_FILTERS = stringPreferencesKey("my_filters")
        val PRO_DIALS = stringPreferencesKey("pro_dials")
    }
}

// The state is stored as simple text lines so no schema or migration is needed:
//   mode=<CaptureMode>/<sub-mode id>
//   lens=<LensFacing>
//   zoom=<LensFacing>:<ratio>
//   values=<mode key>|<flash>|<aspect>|<fps>|<stabilization>|<dynamic range>
private fun encodeState(state: KeptState): String = buildList {
    if (state.captureMode != null && state.captureSubModeId != null) {
        add("mode=${state.captureMode.name}/${state.captureSubModeId.value}")
    }
    state.lensFacing?.let { add("lens=${it.name}") }
    state.zoomRatios.forEach { (lens, ratio) -> add("zoom=${lens.name}:$ratio") }
    state.modeValues.forEach { (key, v) ->
        add(
            "values=$key|${v.flashMode.name}|${v.aspectRatio.name}|${v.targetFrameRate}|" +
                "${v.stabilizationMode.name}|${v.dynamicRange.name}"
        )
    }
}.joinToString("\n")

private fun decodeState(text: String): KeptState {
    var state = KeptState()
    for (line in text.lineSequence()) {
        val (name, value) = line.split("=", limit = 2).takeIf { it.size == 2 } ?: continue
        // Values from an older build that no longer parse are skipped, not fatal.
        runCatching {
            when (name) {
                "mode" -> {
                    val (mode, subMode) = value.split("/", limit = 2)
                    state = state.copy(
                        captureMode = CaptureMode.valueOf(mode),
                        captureSubModeId = CaptureSubModeId(subMode)
                    )
                }
                "lens" -> state = state.copy(lensFacing = LensFacing.valueOf(value))
                "zoom" -> {
                    val (lens, ratio) = value.split(":", limit = 2)
                    state = state.copy(
                        zoomRatios = state.zoomRatios + (LensFacing.valueOf(lens) to ratio.toFloat())
                    )
                }
                "values" -> {
                    val parts = value.split("|")
                    val values = ModeValues(
                        flashMode = FlashMode.valueOf(parts[1]),
                        aspectRatio = AspectRatio.valueOf(parts[2]),
                        targetFrameRate = parts[3].toInt(),
                        stabilizationMode = StabilizationMode.valueOf(parts[4]),
                        dynamicRange = DynamicRange.valueOf(parts[5])
                    )
                    state = state.copy(modeValues = state.modeValues + (parts[0] to values))
                }
            }
        }
    }
    return state
}

// FilmMaster: Pro presets are stored one per line, fields split by tabs:
//   name, exposure (A:<steps> | M:<iso>:<nanos>), focus (A | M:<diopters>),
//   white balance (A | P:<preset> | K:<kelvin>), flat profile (1 | 0)
private fun encodePresets(presets: List<ProPreset>): String = presets.joinToString("\n") { p ->
    val c = p.controls
    val exposure = when (val e = c.exposure) {
        is ManualExposure.Auto -> "A:${e.compensationSteps}"
        is ManualExposure.Manual -> "M:${e.iso}:${e.exposureTimeNanos}"
    }
    val focus = when (val f = c.focus) {
        ManualFocus.Auto -> "A"
        is ManualFocus.Manual -> "M:${f.diopters}"
    }
    val wb = when (val w = c.whiteBalance) {
        is ManualWhiteBalance.Auto -> "A"
        is ManualWhiteBalance.Preset -> "P:${w.preset.name}"
        is ManualWhiteBalance.Kelvin -> "K:${w.kelvin}"
        // FilmMaster: Underwater's live gains aren't kept in a preset.
        is ManualWhiteBalance.Gains -> "A"
    }
    listOf(p.name, exposure, focus, wb, if (c.flatProfile) "1" else "0").joinToString("\t")
}

private fun decodePresets(text: String): List<ProPreset> = text.lines().mapNotNull { line ->
    val f = line.split('\t')
    if (f.size < 5 || f[0].isBlank()) return@mapNotNull null
    runCatching {
        val e = f[1].split(':')
        val exposure = if (e[0] == "M") {
            ManualExposure.Manual(e[1].toInt(), e[2].toLong())
        } else {
            ManualExposure.Auto(e.getOrNull(1)?.toInt() ?: 0)
        }
        val focus = if (f[2].startsWith("M:")) {
            ManualFocus.Manual(f[2].substring(2).toFloat())
        } else {
            ManualFocus.Auto
        }
        val wb = when {
            f[3].startsWith("P:") -> ManualWhiteBalance.Preset(
                WhiteBalancePreset.valueOf(f[3].substring(2))
            )
            f[3].startsWith("K:") -> ManualWhiteBalance.Kelvin(f[3].substring(2).toInt())
            else -> ManualWhiteBalance.Auto()
        }
        ProPreset(f[0], ManualControls(exposure, focus, wb, flatProfile = f[4] == "1"))
    }.getOrNull()
}
