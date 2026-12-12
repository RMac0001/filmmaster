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
    val heif: Boolean = false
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
            heif = prefs[HEIF] ?: defaults.heif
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
