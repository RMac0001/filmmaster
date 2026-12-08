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
package com.google.jetpackcamera.ui.components.capture

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.SystemClock
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

private const val TAG = "QrCodeScanner"

/** How often the viewfinder is checked for a code. */
private const val SCAN_INTERVAL_MS = 350L

/** How long the chip stays up after the code leaves the frame. */
private const val KEEP_RESULT_MS = 2500L

/** Longest side of the copied viewfinder frame, in pixels. */
private const val SCAN_MAX_SIDE = 1024

private enum class QrKind(val title: String) {
    URL("Website"),
    WIFI("Wi-Fi network"),
    PHONE("Phone number"),
    EMAIL("Email"),
    SMS("Text message"),
    GEO("Location"),
    CONTACT("Contact"),
    TEXT("Text")
}

/** What a scanned QR code says, in a form the chip can act on. */
private data class QrResult(
    val raw: String,
    val kind: QrKind,
    /** One line shown on the chip. */
    val display: String,
    val url: String? = null,
    val wifiSsid: String? = null,
    val wifiPassword: String? = null,
    val wifiEncryption: Int = Barcode.WiFi.TYPE_OPEN,
    val phone: String? = null,
    val email: String? = null,
    val message: String? = null,
    val name: String? = null,
    val lat: Double? = null,
    val lng: Double? = null
)

/**
 * FilmMaster: Pixel-style QR code reader for Photo mode.
 *
 * Point the camera at a QR code and a chip appears at the bottom of the viewfinder with what
 * the code holds and one tap to act on it (open the link, join the Wi-Fi network, call, add
 * the contact, and so on). Nothing happens without that tap.
 *
 * It reads frames straight from the viewfinder (Photo mode draws it with a TextureView for
 * this) instead of binding a fourth camera stream, so the camera setup, photos and video are untouched. Uses
 * ML Kit's on-device scanner, which works offline.
 */
@Composable
internal fun QrCodeScanner(enabled: Boolean, modifier: Modifier = Modifier) {
    val view = LocalView.current
    var result by remember { mutableStateOf<QrResult?>(null) }
    // The last code found; keeps the chip filled in while it fades out.
    var lastResult by remember { mutableStateOf<QrResult?>(null) }
    // A code the user closed stays hidden until it leaves the frame.
    var dismissedRaw by remember { mutableStateOf<String?>(null) }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
        )
    }
    DisposableEffect(scanner) { onDispose { scanner.close() } }

    LaunchedEffect(enabled) {
        result = null
        dismissedRaw = null
        if (!enabled) return@LaunchedEffect
        var lastSeen = 0L
        while (true) {
            delay(SCAN_INTERVAL_MS)
            val viewfinder = findViewfinder(view) ?: continue
            val frame = copyFrame(viewfinder) ?: continue
            // Not recycled if this is cancelled mid-scan: ML Kit may still be reading it.
            val barcode = decode(frame) { image -> scanner.process(image) }
            frame.recycle()
            val now = SystemClock.elapsedRealtime()
            val found = barcode?.toQrResult()
            if (found != null) {
                lastSeen = now
                if (found.raw != dismissedRaw) {
                    result = found
                    lastResult = found
                }
            } else if (now - lastSeen > KEEP_RESULT_MS) {
                result = null
                dismissedRaw = null
            }
        }
    }

    AnimatedVisibility(
        visible = result != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        lastResult?.let { qr ->
            QrResultChip(
                qr = qr,
                onDismiss = {
                    dismissedRaw = qr.raw
                    result = null
                }
            )
        }
    }
}

@Composable
private fun QrResultChip(qr: QrResult, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(20.dp))
            .padding(start = 16.dp, top = 10.dp, end = 4.dp, bottom = 2.dp)
    ) {
        Text(
            text = "QR code · ${qr.kind.title}",
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.labelMedium
        )
        Text(
            text = qr.display,
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 12.dp)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.End)
        ) {
            TextButton(onClick = onDismiss) { Text("Close", color = Color.White) }
            val copyLabel = if (qr.kind == QrKind.WIFI) "Copy password" else "Copy"
            if (qr.kind != QrKind.TEXT && (qr.kind != QrKind.WIFI || !qr.wifiPassword.isNullOrEmpty())) {
                TextButton(onClick = { copyToClipboard(context, qr) }) {
                    Text(copyLabel, color = Color.White)
                }
            }
            TextButton(onClick = { runPrimaryAction(context, qr) }) {
                Text(
                    primaryActionLabel(qr.kind),
                    color = Color(0xFF8AB4F8),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

private fun primaryActionLabel(kind: QrKind) = when (kind) {
    QrKind.URL -> "Open link"
    QrKind.WIFI -> "Join network"
    QrKind.PHONE -> "Call"
    QrKind.EMAIL -> "Send email"
    QrKind.SMS -> "Send text"
    QrKind.GEO -> "Open map"
    QrKind.CONTACT -> "Add contact"
    QrKind.TEXT -> "Copy text"
}

private fun runPrimaryAction(context: Context, qr: QrResult) {
    val intent: Intent? = when (qr.kind) {
        QrKind.URL -> Intent(Intent.ACTION_VIEW, Uri.parse(withScheme(qr.url ?: qr.raw)))
        QrKind.WIFI -> wifiIntent(context, qr)
        QrKind.PHONE -> Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(qr.phone)}"))
        QrKind.EMAIL -> Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${qr.email}"))
        QrKind.SMS -> Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(qr.phone)}"))
            .putExtra("sms_body", qr.message.orEmpty())
        QrKind.GEO -> Intent(
            Intent.ACTION_VIEW,
            Uri.parse("geo:${qr.lat},${qr.lng}?q=${qr.lat},${qr.lng}")
        )
        QrKind.CONTACT -> Intent(ContactsContract.Intents.Insert.ACTION)
            .setType(ContactsContract.RawContacts.CONTENT_TYPE)
            .apply {
                qr.name?.let { putExtra(ContactsContract.Intents.Insert.NAME, it) }
                qr.phone?.let { putExtra(ContactsContract.Intents.Insert.PHONE, it) }
                qr.email?.let { putExtra(ContactsContract.Intents.Insert.EMAIL, it) }
            }
        QrKind.TEXT -> {
            copyToClipboard(context, qr)
            null
        }
    }
    if (intent == null) return
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No app can handle ${qr.kind}", e)
        Toast.makeText(context, "No app on this phone can open that", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Android 11+ shows its own "Save this network?" sheet for a network suggestion. Older
 * versions, WEP networks and odd passwords fall back to Wi-Fi settings, with the password
 * copied so it can be pasted.
 */
private fun wifiIntent(context: Context, qr: QrResult): Intent {
    val ssid = qr.wifiSsid.orEmpty()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ssid.isNotEmpty()) {
        try {
            val builder = WifiNetworkSuggestion.Builder().setSsid(ssid)
            val usable = when (qr.wifiEncryption) {
                Barcode.WiFi.TYPE_OPEN -> true
                Barcode.WiFi.TYPE_WPA -> {
                    builder.setWpa2Passphrase(qr.wifiPassword.orEmpty())
                    true
                }
                else -> false
            }
            if (usable) {
                return Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(
                    Settings.EXTRA_WIFI_NETWORK_LIST,
                    arrayListOf(builder.build())
                )
            }
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Wi-Fi details not accepted; opening Wi-Fi settings", e)
        }
    }
    if (!qr.wifiPassword.isNullOrEmpty()) copyToClipboard(context, qr)
    return Intent(Settings.ACTION_WIFI_SETTINGS)
}

private fun copyToClipboard(context: Context, qr: QrResult) {
    val text = when (qr.kind) {
        QrKind.WIFI -> qr.wifiPassword.orEmpty()
        QrKind.URL -> qr.url ?: qr.raw
        else -> qr.raw
    }
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("QR code", text))
    // Android 13 and newer confirm copies on their own.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }
}

private fun withScheme(url: String): String =
    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(url)) url else "https://$url"

private fun Barcode.toQrResult(): QrResult? {
    val raw = rawValue ?: return null
    return when (valueType) {
        Barcode.TYPE_URL -> {
            val link = url?.url ?: raw
            QrResult(raw, QrKind.URL, link, url = link)
        }
        Barcode.TYPE_WIFI -> {
            val ssid = wifi?.ssid.orEmpty()
            QrResult(
                raw,
                QrKind.WIFI,
                ssid.ifEmpty { "Wi-Fi network" },
                wifiSsid = ssid,
                wifiPassword = wifi?.password,
                wifiEncryption = wifi?.encryptionType ?: Barcode.WiFi.TYPE_OPEN
            )
        }
        Barcode.TYPE_PHONE -> phone?.number?.let { QrResult(raw, QrKind.PHONE, it, phone = it) }
        Barcode.TYPE_EMAIL -> email?.address?.let { QrResult(raw, QrKind.EMAIL, it, email = it) }
        Barcode.TYPE_SMS -> sms?.phoneNumber?.let {
            QrResult(raw, QrKind.SMS, it, phone = it, message = sms?.message)
        }
        Barcode.TYPE_GEO -> geoPoint?.let {
            QrResult(raw, QrKind.GEO, "${it.lat}, ${it.lng}", lat = it.lat, lng = it.lng)
        }
        Barcode.TYPE_CONTACT_INFO -> contactInfo?.let { info ->
            val name = info.name?.formattedName
            val phone = info.phones.firstOrNull()?.number
            val email = info.emails.firstOrNull()?.address
            QrResult(
                raw,
                QrKind.CONTACT,
                listOfNotNull(name, phone, email).firstOrNull() ?: "Contact card",
                name = name,
                phone = phone,
                email = email
            )
        }
        else -> null
    } ?: if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
        QrResult(raw, QrKind.URL, raw, url = raw)
    } else {
        QrResult(raw, QrKind.TEXT, raw)
    }
}

/** The camera viewfinder's TextureView: the largest ready one in this window. */
private fun findViewfinder(root: View): TextureView? {
    var best: TextureView? = null
    fun visit(v: View) {
        if (v is TextureView) {
            if (v.isShown && v.isAvailable && v.width > 0 && v.height > 0 &&
                v.width * v.height > (best?.let { it.width * it.height } ?: 0)
            ) {
                best = v
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) visit(v.getChildAt(i))
        }
    }
    visit(root.rootView)
    return best
}

/** Copies the current viewfinder picture, shrunk so its long side is at most 1024 px. */
private fun copyFrame(textureView: TextureView): Bitmap? {
    val scale = minOf(1f, SCAN_MAX_SIDE.toFloat() / maxOf(textureView.width, textureView.height))
    return try {
        textureView.getBitmap(
            (textureView.width * scale).toInt().coerceAtLeast(1),
            (textureView.height * scale).toInt().coerceAtLeast(1)
        )
    } catch (e: RuntimeException) {
        // The surface went away (camera switching, app closing).
        null
    }
}

private suspend fun decode(
    frame: Bitmap,
    process: (InputImage) -> com.google.android.gms.tasks.Task<List<Barcode>>
): Barcode? = suspendCancellableCoroutine { cont ->
    process(InputImage.fromBitmap(frame, 0))
        .addOnSuccessListener { codes ->
            if (cont.isActive) cont.resume(codes.firstOrNull { it.rawValue != null })
        }
        .addOnFailureListener { e ->
            Log.w(TAG, "QR scan failed", e)
            if (cont.isActive) cont.resume(null)
        }
        .addOnCanceledListener { if (cont.isActive) cont.resume(null) }
}
