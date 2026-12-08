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
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.core.camera.capability.CameraCapabilityChecker
import com.google.jetpackcamera.core.camera.capability.CameraCapabilityReport
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "CameraCapabilitiesVM"
private const val REPORT_DIR = "capability"
internal const val REPORT_JSON_NAME = "filmmaster_camera_capabilities.json"
internal const val REPORT_TEXT_NAME = "filmmaster_camera_capabilities.txt"

/** State of the capability check screen. */
internal sealed interface CapabilityUiState {
    data object Checking : CapabilityUiState

    /**
     * @property reportFile The full JSON report, saved in the app's cache for sharing.
     */
    data class Ready(val report: CameraCapabilityReport, val reportFile: File) :
        CapabilityUiState

    data class Failed(val message: String) : CapabilityUiState
}

/**
 * FilmMaster: runs [CameraCapabilityChecker] and saves its report to the cache, as JSON and as
 * plain text, so it can be shared or pulled with adb.
 */
@HiltViewModel
internal class CameraCapabilitiesViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow<CapabilityUiState>(CapabilityUiState.Checking)
    val uiState: StateFlow<CapabilityUiState> = _uiState.asStateFlow()

    init {
        runCheck()
    }

    fun runCheck() {
        _uiState.value = CapabilityUiState.Checking
        viewModelScope.launch {
            _uiState.value = try {
                val report = CameraCapabilityChecker(context).check()
                val jsonFile = withContext(Dispatchers.IO) { saveReport(report) }
                CapabilityUiState.Ready(report, jsonFile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Capability check failed", e)
                CapabilityUiState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun saveReport(report: CameraCapabilityReport): File {
        val dir = File(context.cacheDir, REPORT_DIR).apply { mkdirs() }
        File(dir, REPORT_TEXT_NAME).writeText(report.toPlainText())
        return File(dir, REPORT_JSON_NAME).apply { writeText(report.json) }
    }
}
