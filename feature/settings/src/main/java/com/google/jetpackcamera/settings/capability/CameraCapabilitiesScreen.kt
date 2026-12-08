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
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import com.google.jetpackcamera.core.camera.capability.CameraCapabilityReport
import com.google.jetpackcamera.core.camera.capability.CapabilityItem
import com.google.jetpackcamera.settings.R
import com.google.jetpackcamera.settings.ui.SectionHeader
import com.google.jetpackcamera.settings.ui.SettingsPageHeader
import java.io.File

private object CapabilityTokens {
    val ContentPadding = 16.dp
    val ButtonGap = 12.dp
    val MarkWidth = 24.dp
    val LoadingSize = 48.dp
}

/**
 * FilmMaster: Phase 0's capability check. Shows what this phone's cameras open to FilmMaster,
 * with a button to share the full report.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraCapabilitiesScreen(onNavigateBack: () -> Unit) {
    val viewModel: CameraCapabilitiesViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            SettingsPageHeader(
                title = stringResource(R.string.capability_title),
                navBack = onNavigateBack,
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        when (val state = uiState) {
            CapabilityUiState.Checking -> Box(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(Modifier.size(CapabilityTokens.LoadingSize))
            }

            is CapabilityUiState.Failed -> Box(
                modifier = Modifier
                    .padding(innerPadding)
                    .padding(CapabilityTokens.ContentPadding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.capability_failed, state.message))
            }

            is CapabilityUiState.Ready -> ReportList(
                report = state.report,
                reportFile = state.reportFile,
                onCheckAgain = viewModel::runCheck,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}

@Composable
private fun ReportList(
    report: CameraCapabilityReport,
    reportFile: File,
    onCheckAgain: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            Text(
                text = report.device,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(CapabilityTokens.ContentPadding)
            )
        }
        item {
            Row(
                modifier = Modifier.padding(horizontal = CapabilityTokens.ContentPadding),
                horizontalArrangement = Arrangement.spacedBy(CapabilityTokens.ButtonGap)
            ) {
                Button(onClick = { shareReport(context, report, reportFile) }) {
                    Text(stringResource(R.string.capability_share))
                }
                OutlinedButton(onClick = onCheckAgain) {
                    Text(stringResource(R.string.capability_check_again))
                }
            }
        }
        for (section in report.sections) {
            item(key = section.title) {
                SectionHeader(
                    title = section.title,
                    modifier = Modifier.padding(top = CapabilityTokens.ContentPadding)
                )
            }
            items(section.items) { item -> CapabilityRow(item) }
        }
    }
}

@Composable
private fun CapabilityRow(item: CapabilityItem) {
    val (mark, color) = when (item.supported) {
        true -> "✓" to MaterialTheme.colorScheme.primary
        false -> "✕" to MaterialTheme.colorScheme.error
        null -> "•" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    ListItem(
        leadingContent = {
            Text(
                text = mark,
                color = color,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(CapabilityTokens.MarkWidth)
            )
        },
        headlineContent = { Text(item.label) },
        supportingContent = item.detail?.let { detail -> { Text(detail) } }
    )
}

private fun shareReport(context: Context, report: CameraCapabilityReport, reportFile: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", reportFile)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_SUBJECT, REPORT_JSON_NAME)
        putExtra(Intent.EXTRA_TEXT, report.toPlainText())
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(
        Intent.createChooser(intent, context.getString(R.string.capability_share))
    )
}
