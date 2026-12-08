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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

private val IntroPadding = 20.dp

@HiltViewModel
internal class SettingsToKeepViewModel @Inject constructor(
    private val store: SettingsToKeepStore
) : ViewModel() {
    val choices: StateFlow<KeepChoices?> = store.choices
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    fun update(change: (KeepChoices) -> KeepChoices) {
        val current = choices.value ?: return
        viewModelScope.launch { store.setChoices(change(current)) }
    }
}

/** FilmMaster: Settings > Settings to keep, which camera-screen choices survive closing the app. */
@Composable
fun SettingsToKeepScreen(onNavigateBack: () -> Unit) {
    val viewModel: SettingsToKeepViewModel = hiltViewModel()
    val choices by viewModel.choices.collectAsState()

    Scaffold(
        topBar = {
            SettingsPageHeader(
                title = stringResource(R.string.keep_title),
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
            Text(
                text = stringResource(R.string.keep_intro),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(IntroPadding)
            )
            val current = choices ?: return@Column
            SwitchSettingUI(
                title = stringResource(R.string.keep_mode_title),
                description = stringResource(R.string.keep_mode_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(cameraMode = on) } },
                settingValue = current.cameraMode,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.keep_lens_title),
                description = stringResource(R.string.keep_lens_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(lens = on) } },
                settingValue = current.lens,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.keep_zoom_title),
                description = stringResource(R.string.keep_zoom_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(zoom = on) } },
                settingValue = current.zoom,
                enabled = true
            )
            SwitchSettingUI(
                title = stringResource(R.string.keep_per_mode_title),
                description = stringResource(R.string.keep_per_mode_description),
                leadingIcon = null,
                onSwitchChanged = { on -> viewModel.update { it.copy(perModeSettings = on) } },
                settingValue = current.perModeSettings,
                enabled = true
            )
        }
    }
}
