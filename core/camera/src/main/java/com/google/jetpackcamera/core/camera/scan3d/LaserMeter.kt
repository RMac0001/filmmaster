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
package com.google.jetpackcamera.core.camera.scan3d

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.google.jetpackcamera.core.camera.lab.LabCamera
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "LaserMeter"

/**
 * FilmMaster: Phase 8, Measure's Laser. Reads the laser autofocus sensor with Google's
 * undocumented keys (docs/filmmaster/depth-sensors.md). An update can take them away, so
 * [Reading.Unavailable] is a normal answer.
 */
class LaserMeter(context: Context) {
    sealed interface Reading {
        data object Starting : Reading

        /** The laser is on but has no distance: too far, or a surface that sends nothing back. */
        data object Nothing : Reading
        data class Distance(val meters: Float) : Reading
        data object Unavailable : Reading
    }

    private val manager = context.applicationContext.getSystemService(CameraManager::class.java)
    private val _reading = MutableStateFlow<Reading>(Reading.Starting)
    val reading: StateFlow<Reading> = _reading.asStateFlow()

    /** Shows the camera in [texture] and reads the laser until canceled. */
    suspend fun run(texture: SurfaceTexture) {
        val known = runCatching {
            manager.getCameraCharacteristics(CAMERA).availableSessionKeys.orEmpty()
                .any { it.name == ON.name }
        }.getOrDefault(false)
        if (!known) {
            _reading.value = Reading.Unavailable
            return
        }
        val thread = HandlerThread("FilmMasterLaser").apply { start() }
        val handler = Handler(thread.looper)
        texture.setDefaultBufferSize(WIDTH, HEIGHT)
        val surface = Surface(texture)
        var device: CameraDevice? = null
        try {
            val camera = open(handler).also { device = it }
            fun request() = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                .apply { set(ON, 1) }
            // The laser only answers when the key is also set for the whole session.
            val session = LabCamera.configure(
                camera, listOf(OutputConfiguration(surface)), handler, request().build()
            )
            session.setRepeatingRequest(
                request().apply { addTarget(surface) }.build(), Listener(), handler
            )
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "The laser couldn't start", e)
            _reading.value = Reading.Unavailable
        } finally {
            runCatching { device?.close() }
            surface.release()
            thread.quitSafely()
        }
    }

    /** The camera may still be closing in the screen before this one. */
    private suspend fun open(handler: Handler): CameraDevice {
        repeat(OPEN_TRIES) {
            try {
                return LabCamera.open(manager, CAMERA, handler)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Camera still busy: ${e.message}")
                delay(RETRY_MS)
            }
        }
        return LabCamera.open(manager, CAMERA, handler)
    }

    private inner class Listener : CameraCaptureSession.CaptureCallback() {
        private val recent = ArrayDeque<Float>()
        private var frames = 0

        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val millimeters = runCatching { result.get(DISTANCE) }.getOrNull() ?: 0f
            frames++
            recent.addLast(millimeters)
            if (recent.size > KEPT) recent.removeFirst()
            _reading.value = steady(recent)?.let { Reading.Distance(it) }
                ?: if (frames < KEPT) Reading.Starting else Reading.Nothing
        }
    }

    internal companion object {
        private const val CAMERA = "0"
        const val WIDTH = 1440
        const val HEIGHT = 1080
        private const val OPEN_TRIES = 20
        private const val RETRY_MS = 250L
        private const val KEPT = 15
        private const val FARTHEST_MM = 12_000f
        private const val PREFIX = "com.google.pixel.experimental2023."
        private val ON: CaptureRequest.Key<Byte> =
            CaptureRequest.Key(PREFIX + "rangingDistanceEnabled", Byte::class.javaObjectType)
        private val DISTANCE: CaptureResult.Key<Float> =
            CaptureResult.Key(PREFIX + "rangingDistance", Float::class.javaObjectType)

        /** The middle of the last readings in meters, or null when most of them are empty. */
        fun steady(millimeters: Collection<Float>): Float? {
            val good = millimeters.filter { it > 0f && it < FARTHEST_MM }.sorted()
            if (good.isEmpty() || good.size < KEPT / 3) return null
            return good[good.size / 2] / 1000f
        }
    }
}
