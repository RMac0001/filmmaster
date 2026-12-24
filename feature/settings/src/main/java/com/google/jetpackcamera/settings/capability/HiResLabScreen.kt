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
package com.google.jetpackcamera.settings.capability

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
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
import com.google.jetpackcamera.core.camera.lab.DepthSensorExperiment
import com.google.jetpackcamera.core.camera.lab.HiResExperiment
import com.google.jetpackcamera.core.camera.lab.MultiLensExperiment
import com.google.jetpackcamera.settings.R
import com.google.jetpackcamera.settings.ui.SectionHeader
import com.google.jetpackcamera.settings.ui.SettingsPageHeader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "HiResLab"
private val LabPadding = 16.dp

internal sealed interface HiResLabUiState {
    data object Idle : HiResLabUiState
    data class Running(val currentTrial: String) : HiResLabUiState
    data class Done(val report: HiResExperiment.Report) : HiResLabUiState
    data class Failed(val message: String) : HiResLabUiState

    // FilmMaster Phase 5: the multi-lens test's report.
    data class Lines(val lines: List<String>) : HiResLabUiState
}

/** FilmMaster Phase 0b: runs [HiResExperiment]. Debug builds only. */
@HiltViewModel
internal class HiResLabViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val _uiState = MutableStateFlow<HiResLabUiState>(HiResLabUiState.Idle)
    val uiState: StateFlow<HiResLabUiState> = _uiState.asStateFlow()

    /** FilmMaster Phase 5: Director's View's test: several back lenses streaming at once. */
    fun runMultiLens() = runLines("multi-lens") { MultiLensExperiment(context).run(it) }

    /** FilmMaster Phase 8: the laser distance sensor and the depth streams, for 3D Scan. */
    fun runDepthSensors() = runLines("3D sensors") { DepthSensorExperiment(context).run(it) }

    private fun runLines(name: String, test: suspend ((String) -> Unit) -> List<String>) {
        if (_uiState.value is HiResLabUiState.Running) return
        _uiState.value = HiResLabUiState.Running(name)
        viewModelScope.launch {
            _uiState.value = try {
                HiResLabUiState.Lines(test { _uiState.value = HiResLabUiState.Running(it) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "The $name test failed", e)
                HiResLabUiState.Failed("${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    fun run() {
        if (_uiState.value is HiResLabUiState.Running) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            _uiState.value = HiResLabUiState.Failed("Needs Android 12 or later")
            return
        }
        _uiState.value = HiResLabUiState.Running("starting")
        viewModelScope.launch {
            _uiState.value = try {
                val report = HiResExperiment(context).run { trial ->
                    _uiState.value = HiResLabUiState.Running(trial)
                }
                HiResLabUiState.Done(report)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Experiment failed", e)
                HiResLabUiState.Failed("${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}

/** FilmMaster Phase 0b: the debug-only high-resolution Lab screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HiResLabScreen(onNavigateBack: () -> Unit) {
    val viewModel: HiResLabViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            SettingsPageHeader(
                title = stringResource(R.string.hires_lab_title),
                navBack = onNavigateBack
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
        ) {
            item {
                Text(
                    text = stringResource(R.string.hires_lab_description),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(LabPadding)
                )
            }
            item {
                Button(
                    onClick = viewModel::run,
                    enabled = uiState !is HiResLabUiState.Running,
                    modifier = Modifier.padding(horizontal = LabPadding)
                ) {
                    Text(stringResource(R.string.hires_lab_run))
                }
            }
            item {
                Button(
                    onClick = viewModel::runMultiLens,
                    enabled = uiState !is HiResLabUiState.Running,
                    modifier = Modifier.padding(horizontal = LabPadding)
                ) {
                    Text("Run Multi-Lens Test")
                }
            }
            item {
                Button(
                    onClick = viewModel::runDepthSensors,
                    enabled = uiState !is HiResLabUiState.Running,
                    modifier = Modifier.padding(horizontal = LabPadding)
                ) {
                    Text("Run 3D Sensor Test")
                }
            }
            when (val state = uiState) {
                HiResLabUiState.Idle -> Unit
                is HiResLabUiState.Running -> item {
                    Text(
                        text = stringResource(R.string.hires_lab_running, state.currentTrial),
                        modifier = Modifier.padding(LabPadding)
                    )
                }
                is HiResLabUiState.Lines -> items(state.lines) { line ->
                    ListItem(headlineContent = { Text(line) })
                }
                is HiResLabUiState.Failed -> item {
                    Text(text = state.message, modifier = Modifier.padding(LabPadding))
                }
                is HiResLabUiState.Done -> {
                    items(state.report.header) { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = LabPadding)
                        )
                    }
                    for (result in state.report.results) {
                        item {
                            SectionHeader(
                                title = "${result.trial.name}: ${result.outcome}",
                                modifier = Modifier.padding(top = LabPadding)
                            )
                        }
                        items(result.lines) { line -> ListItem(headlineContent = { Text(line) }) }
                    }
                }
            }
        }
    }
}
