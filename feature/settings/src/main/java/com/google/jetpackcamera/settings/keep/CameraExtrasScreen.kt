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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.settings.R
import com.google.jetpackcamera.settings.ui.SettingsPageHeader
import com.google.jetpackcamera.settings.ui.SwitchSettingUI
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
internal class CameraExtrasViewModel @Inject constructor(
    private val store: SettingsToKeepStore
) : ViewModel() {
    val extras: StateFlow<CameraExtras?> = store.extras
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    fun update(change: (CameraExtras) -> CameraExtras) {
        val current = extras.value ?: return
        viewModelScope.launch { store.setExtras(change(current)) }
    }
}

/** FilmMaster: Settings > Camera Extras, FilmMaster's own camera switches. */
@Composable
fun CameraExtrasScreen(onNavigateBack: () -> Unit) {
    val viewModel: CameraExtrasViewModel = hiltViewModel()
    val extras by viewModel.extras.collectAsState()

    Scaffold(
        topBar = {
            SettingsPageHeader(
                title = stringResource(R.string.extras_title),
                navBack = onNavigateBack
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            val current = extras ?: return@Column
            SwitchSettingUI(
                title = stringResource(R.string.extras_shutter_sound_title),
                description = stringResource(R.string.extras_shutter_sound_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(shutterSound = on) } },
                settingValue = current.shutterSound,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_haptics_title),
                description = stringResource(R.string.extras_haptics_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(haptics = on) } },
                settingValue = current.haptics,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_floating_shutter_title),
                description = stringResource(R.string.extras_floating_shutter_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(floatingShutter = on) } },
                settingValue = current.floatingShutter,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_scene_optimizer_title),
                description = stringResource(R.string.extras_scene_optimizer_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(sceneOptimizer = on) } },
                settingValue = current.sceneOptimizer,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_shot_suggestions_title),
                description = stringResource(R.string.extras_shot_suggestions_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(shotSuggestions = on) } },
                settingValue = current.shotSuggestions,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_voice_commands_title),
                description = stringResource(R.string.extras_voice_commands_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(voiceCommands = on) } },
                settingValue = current.voiceCommands,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_tracking_af_title),
                description = stringResource(R.string.extras_tracking_af_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(trackingAutofocus = on) } },
                settingValue = current.trackingAutofocus,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_guided_frame_title),
                description = stringResource(R.string.extras_guided_frame_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(guidedFrame = on) } },
                settingValue = current.guidedFrame,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_motion_photos_title),
                description = stringResource(R.string.extras_motion_photos_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(motionPhotos = on) } },
                settingValue = current.motionPhotos,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_ai_zoom_title),
                description = stringResource(R.string.extras_ai_zoom_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(aiZoom = on) } },
                settingValue = current.aiZoom,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_dirty_lens_title),
                description = stringResource(R.string.extras_dirty_lens_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(dirtyLens = on) } },
                settingValue = current.dirtyLens,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_earbud_shutter_title),
                description = stringResource(R.string.extras_earbud_shutter_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(earbudShutter = on) } },
                settingValue = current.earbudShutter,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_instant_view_title),
                description = stringResource(R.string.extras_instant_view_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(instantView = on) } },
                settingValue = current.instantView,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_zoom_stabilization_title),
                description = stringResource(R.string.extras_zoom_stabilization_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(zoomStabilization = on) } },
                settingValue = current.zoomStabilization,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_timestamp_title),
                description = stringResource(R.string.extras_timestamp_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(timestamp = on) } },
                settingValue = current.timestamp,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_heif_title),
                description = stringResource(R.string.extras_heif_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(heif = on) } },
                settingValue = current.heif,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_hevc_title),
                description = stringResource(R.string.extras_hevc_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(hevc = on) } },
                settingValue = current.hevc,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_bitrate_title),
                description = stringResource(R.string.extras_bitrate_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(highBitrate = on) } },
                settingValue = current.highBitrate,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_voice_cleanup_title),
                description = stringResource(R.string.extras_voice_cleanup_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(voiceCleanup = on) } },
                settingValue = current.voiceCleanup,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.extras_wind_filter_title),
                description = stringResource(R.string.extras_wind_filter_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(windFilter = on) } },
                settingValue = current.windFilter,
                enabled = true
            )
        }
    }
}
