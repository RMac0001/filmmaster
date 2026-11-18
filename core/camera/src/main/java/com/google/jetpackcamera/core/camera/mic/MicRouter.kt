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
package com.google.jetpackcamera.core.camera.mic

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRouting
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "MicRouter"
private const val PREFS_NAME = "filmmaster_mic"
private const val KEY_MANUAL = "manual_mic"

/** Kinds of microphone, in FilmMaster's automatic priority order. */
enum class MicKind { WIRED, BLUETOOTH, PHONE }

/** A microphone the user can record from. [key] stays the same across reconnects. */
data class MicOption(
    val key: String,
    val kind: MicKind,
    val label: String,
    internal val device: AudioDeviceInfo?
)

/** What the mic badge shows. */
data class MicStatus(
    val label: String,
    val kind: MicKind,
    val isRecording: Boolean,
    /** Recording is using the phone's mic even though another mic was chosen. */
    val isFallback: Boolean,
    val isManual: Boolean
)

/**
 * FilmMaster: chooses which microphone video recordings use.
 *
 * Automatic order: plugged-in mic (USB-C or wired), then Bluetooth mic, then the phone's own
 * mic. The user can also pick one manually; if that mic is unplugged, automatic order applies
 * until it comes back.
 *
 * Lives for the whole app process (registered on the application context), so it keeps working
 * while a recording continues in the background. The recording's AudioRecord is attached only
 * while it records, and detached when it stops.
 */
object MicRouter {
    val PHONE_MIC = MicOption("phone", MicKind.PHONE, "Phone mic", null)

    private val lock = Any()
    private var audioManager: AudioManager? = null
    private var appContext: Context? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _options = MutableStateFlow(listOf(PHONE_MIC))

    /** Microphones connected right now, in automatic priority order. */
    val options: StateFlow<List<MicOption>> = _options.asStateFlow()

    private val _manualKey = MutableStateFlow<String?>(null)

    /** The user's manual choice, or null for automatic. */
    val manualKey: StateFlow<String?> = _manualKey.asStateFlow()

    private val _status = MutableStateFlow(MicStatus("Phone mic", MicKind.PHONE, false, false, false))
    val status: StateFlow<MicStatus> = _status.asStateFlow()

    private var record: AudioRecord? = null
    private var communicationDeviceSet = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refreshDevices()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) =
            refreshDevices()
    }

    private val routingListener = AudioRouting.OnRoutingChangedListener { updateStatus() }

    /** Safe to call many times; only the first call does anything. */
    fun init(context: Context) {
        synchronized(lock) {
            if (audioManager != null) return
            val app = context.applicationContext
            appContext = app
            val manager = app.getSystemService(AudioManager::class.java)
            audioManager = manager
            _manualKey.value = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_MANUAL, null)
            // Also reports the mics that were already connected before the app started.
            manager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        }
        refreshDevices()
    }

    /** Choose a mic manually, or pass null to go back to automatic. */
    fun setManual(key: String?) {
        _manualKey.value = key
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()
            ?.apply { if (key == null) remove(KEY_MANUAL) else putString(KEY_MANUAL, key) }
            ?.apply()
        applyRouting()
    }

    /** Called by the recording's audio stream just before it starts recording. */
    fun attach(audioRecord: AudioRecord) {
        synchronized(lock) {
            record?.removeOnRoutingChangedListener(routingListener)
            record = audioRecord
            audioRecord.addOnRoutingChangedListener(routingListener, mainHandler)
        }
        applyRouting()
    }

    /** Called when the recording's audio stream stops. */
    fun detach(audioRecord: AudioRecord) {
        synchronized(lock) {
            if (record !== audioRecord) return
            audioRecord.removeOnRoutingChangedListener(routingListener)
            record = null
            clearCommunicationDevice()
        }
        updateStatus()
    }

    /** The mic recordings should use right now. */
    fun target(): MicOption {
        val all = _options.value
        val manual = _manualKey.value?.let { key -> all.firstOrNull { it.key == key } }
        return manual
            ?: all.firstOrNull { it.kind == MicKind.WIRED }
            ?: all.firstOrNull { it.kind == MicKind.BLUETOOTH }
            ?: PHONE_MIC
    }

    private fun refreshDevices() {
        val manager = audioManager ?: return
        val found = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .mapNotNull { optionFor(it) }
            .filter { it.kind != MicKind.PHONE }
            .distinctBy { it.key }
            .sortedBy { it.kind.ordinal }
        _options.value = found + PHONE_MIC
        Log.d(TAG, "Mics: ${_options.value.joinToString { it.label }}")
        applyRouting()
    }

    private fun applyRouting() {
        val target = target()
        synchronized(lock) {
            val activeRecord = record
            if (activeRecord != null) {
                if (target.kind == MicKind.BLUETOOTH) {
                    // A Bluetooth headset mic only works once its call-audio link is open.
                    setCommunicationDevice(target.device)
                } else {
                    clearCommunicationDevice()
                }
                val ok = activeRecord.setPreferredDevice(target.device)
                Log.d(TAG, "Routing recording to ${target.label} (accepted=$ok)")
            }
        }
        updateStatus()
    }

    private fun updateStatus() {
        val target = target()
        val activeRecord = record
        val routed = activeRecord?.routedDevice?.let { optionFor(it) ?: PHONE_MIC }
        val shown = routed ?: target
        val fallback = routed != null && target.kind != MicKind.PHONE && routed.kind == MicKind.PHONE
        if (activeRecord != null && routed != null) {
            Log.d(TAG, "Recording from ${routed.label} (chosen: ${target.label})")
        }
        _status.value = MicStatus(
            label = shown.label,
            kind = shown.kind,
            isRecording = activeRecord != null,
            isFallback = fallback,
            isManual = _manualKey.value != null && _manualKey.value == target.key
        )
    }

    private fun setCommunicationDevice(input: AudioDeviceInfo?) {
        val manager = audioManager ?: return
        if (input == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        // The communication device is the headset's output side with the same address.
        val output = manager.availableCommunicationDevices.firstOrNull {
            it.address == input.address &&
                (
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    )
        } ?: return
        try {
            communicationDeviceSet = manager.setCommunicationDevice(output)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not open the Bluetooth mic link", e)
        }
    }

    private fun clearCommunicationDevice() {
        if (!communicationDeviceSet || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        audioManager?.clearCommunicationDevice()
        communicationDeviceSet = false
    }

    private fun optionFor(device: AudioDeviceInfo): MicOption? {
        val kind = when (device.type) {
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_DOCK -> MicKind.WIRED

            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET -> MicKind.BLUETOOTH

            AudioDeviceInfo.TYPE_BUILTIN_MIC -> return PHONE_MIC
            else -> return null
        }
        val name = device.productName?.toString()?.trim().orEmpty()
        val label = when {
            name.isNotEmpty() && name != Build.MODEL -> name
            kind == MicKind.WIRED -> "Wired mic"
            else -> "Bluetooth mic"
        }
        return MicOption("${kind.name}:$label", kind, label, device)
    }
}
