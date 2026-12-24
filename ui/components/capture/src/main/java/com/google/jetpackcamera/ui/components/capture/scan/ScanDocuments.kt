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
package com.google.jetpackcamera.ui.components.capture.scan

import android.app.Activity
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ScanDocuments"
private const val STATUS_SHOW_MS = 6_000L
private const val PAGE_LIMIT = 30

/** A short message for the Scan screens, with an optional action ("Open"). */
@Stable
internal class ScanStatus {
    var message by mutableStateOf<String?>(null)
        private set
    var actionLabel by mutableStateOf<String?>(null)
        private set
    var action: (() -> Unit)? = null
        private set
    var serial by mutableIntStateOf(0)
        private set

    fun show(text: String, label: String? = null, onAction: (() -> Unit)? = null) {
        message = text
        actionLabel = label
        action = onAction
        serial++
    }

    fun clear() {
        message = null
        actionLabel = null
        action = null
    }
}

@Composable
internal fun rememberScanStatus(): ScanStatus = remember { ScanStatus() }

/** Shows [status] for a few seconds. */
@Composable
internal fun ScanStatusPill(status: ScanStatus, modifier: Modifier = Modifier) {
    LaunchedEffect(status.serial) {
        if (status.message != null) {
            delay(STATUS_SHOW_MS)
            status.clear()
        }
    }
    AnimatedVisibility(
        visible = status.message != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .clip(ScanTokens.PillShape)
                .background(Color.Black.copy(alpha = 0.75f))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Text(
                text = status.message.orEmpty(),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
            status.actionLabel?.let { label ->
                Text(
                    text = label,
                    color = ScanTokens.Highlight,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable {
                        status.action?.invoke()
                        status.clear()
                    }
                )
            }
        }
    }
}

/**
 * Returns a function that opens ML Kit's document scanner (Google Play services: edge finding,
 * flattening, cleanup, free and on the phone). Pages are saved as JPEGs with the photos, and a
 * PDF of them in Documents/FilmMaster.
 */
@Composable
internal fun rememberDocumentScanner(status: ScanStatus): () -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            ?: return@rememberLauncherForActivityResult
        scope.launch {
            val saved = runCatching {
                withContext(Dispatchers.IO) { saveScan(context.contentResolver, scan) }
            }
            saved.onSuccess { (pages, pdf) ->
                val text = when {
                    pdf != null && pages == 1 -> "Saved the page and a PDF"
                    pdf != null -> "Saved $pages pages and a PDF"
                    pages == 1 -> "Saved the page"
                    else -> "Saved $pages pages"
                }
                if (pdf != null) {
                    status.show(text, "Open PDF") { openPdf(context, pdf) }
                } else {
                    status.show(text)
                }
            }.onFailure { e ->
                Log.e(TAG, "Saving the scan failed", e)
                status.show("Couldn't save the scan")
            }
        }
    }
    return remember(activity) {
        {
            if (activity == null) {
                status.show("The document scanner can't open here")
            } else {
                val options = GmsDocumentScannerOptions.Builder()
                    .setGalleryImportAllowed(true)
                    .setPageLimit(PAGE_LIMIT)
                    .setResultFormats(
                        GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                        GmsDocumentScannerOptions.RESULT_FORMAT_PDF
                    )
                    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                    .build()
                GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
                    .addOnSuccessListener { sender ->
                        launcher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "Document scanner unavailable", e)
                        status.show("The document scanner isn't available")
                    }
            }
        }
    }
}

/** Copies the scanner's pages and PDF out of its cache. Returns the page count and PDF uri. */
private fun saveScan(resolver: ContentResolver, scan: GmsDocumentScanningResult): Pair<Int, Uri?> {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val pages = scan.pages.orEmpty()
    pages.forEachIndexed { index, page ->
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Scan-$stamp-${index + 1}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_DCIM}${File.separator}Camera"
            )
        }
        copyInto(resolver, page.imageUri, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    }
    val pdf = scan.pdf?.let { result ->
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Scan-$stamp.pdf")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOCUMENTS}${File.separator}FilmMaster"
            )
        }
        copyInto(resolver, result.uri, MediaStore.Files.getContentUri("external"), values)
    }
    return pages.size to pdf
}

private fun copyInto(
    resolver: ContentResolver,
    source: Uri,
    collection: Uri,
    values: ContentValues
): Uri {
    values.put(MediaStore.MediaColumns.IS_PENDING, 1)
    val target = resolver.insert(collection, values) ?: error("MediaStore refused $source")
    try {
        resolver.openInputStream(source).use { input ->
            requireNotNull(input) { "Can't read $source" }
            resolver.openOutputStream(target).use { output ->
                requireNotNull(output) { "Can't write $target" }
                input.copyTo(output)
            }
        }
        resolver.update(
            target,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null,
            null
        )
        return target
    } catch (e: Exception) {
        resolver.delete(target, null, null)
        throw e
    }
}

private fun openPdf(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/pdf")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: android.content.ActivityNotFoundException) {
        Log.w(TAG, "No PDF viewer", e)
    }
}
