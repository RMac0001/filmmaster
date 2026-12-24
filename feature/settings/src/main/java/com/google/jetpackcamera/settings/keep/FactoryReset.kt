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
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.core.camera.DualCameraPlacement
import com.google.jetpackcamera.core.camera.looks.MyStickers
import com.google.jetpackcamera.core.camera.mic.MicRouter
import com.google.jetpackcamera.settings.R
import com.google.jetpackcamera.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "FactoryReset"

@HiltViewModel
internal class FactoryResetViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val store: SettingsToKeepStore
) : ViewModel() {
    /**
     * Clears every settings store, then starts the app again, so nothing held in memory (Pro
     * dials, filters, the open camera mode) outlives the reset. Photos and videos aren't touched.
     */
    fun reset(deleteMine: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                settings.resetToDefaults()
                store.resetToDefaults(deleteMine)
                DualCameraPlacement.forget(context)
                MicRouter.forgetManual(context)
                if (deleteMine) MyStickers.deleteAll(context)
            }
            Log.d(TAG, "Settings reset, my items deleted: $deleteMine")
            restart()
        }
    }

    private fun restart() {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)
        context.startActivity(Intent.makeRestartActivityTask(launcher?.component))
        exitProcess(0)
    }
}

/** FilmMaster: Phase 8, asks before Reset to Factory Settings. */
@Composable
internal fun FactoryResetDialog(onDismiss: () -> Unit) {
    val viewModel: FactoryResetViewModel = hiltViewModel()
    var deleteMine by rememberSaveable { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!resetting) onDismiss() },
        title = { Text(stringResource(R.string.reset_dialog_title)) },
        text = {
            Column {
                Text(stringResource(R.string.reset_dialog_message))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .toggleable(deleteMine, role = Role.Checkbox) { deleteMine = it }
                ) {
                    Checkbox(checked = deleteMine, onCheckedChange = null)
                    Text(
                        text = stringResource(R.string.reset_dialog_delete_mine),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !resetting,
                onClick = {
                    resetting = true
                    viewModel.reset(deleteMine)
                }
            ) { Text(stringResource(R.string.reset_dialog_confirm)) }
        },
        dismissButton = {
            TextButton(enabled = !resetting, onClick = onDismiss) {
                Text(stringResource(R.string.reset_dialog_cancel))
            }
        }
    )
}
