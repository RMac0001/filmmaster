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
package com.google.jetpackcamera.core.camera.lab

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * FilmMaster Phase 5 lab: can the back camera stream several of its lenses at once? Director's
 * View needs a live picture from each lens. For each set of physical lenses this opens logical
 * camera 0 with one small YUV stream per lens and counts the frames each delivers in 3 s.
 * Debug builds only; nothing here changes normal capture.
 */
class MultiLensExperiment(private val context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)

    suspend fun run(onProgress: (String) -> Unit): List<String> = withContext(Dispatchers.IO) {
        val lines = ArrayList<String>()
        val logical = manager.getCameraCharacteristics(LOGICAL_ID)
        val physical = logical.physicalCameraIds.toList()
        lines += "Logical $LOGICAL_ID lenses: ${physical.joinToString()}"
        physical.forEach { id ->
            val c = manager.getCameraCharacteristics(id)
            val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            lines += "  $id: ${"%.2f".format(focal ?: 0f)} mm"
        }
        // Pairs first (main + each other lens), then with the logical stream added, then three.
        // A null entry is the logical camera's own stream. The first run showed lens-only
        // streams for main + ultrawide + telephoto abort the camera driver, which restarts.
        val main = physical[0]
        val sets: List<List<String?>> = buildList {
            for (i in 1 until physical.size) add(listOf(main, physical[i]))
            for (i in 1 until physical.size) add(listOf(null, main, physical[i]))
            add(listOf(null) + physical.take(3))
        }
        val thread = HandlerThread("MultiLens").apply { start() }
        val handler = Handler(thread.looper)
        try {
            for (set in sets) {
                onProgress(label(set))
                waitForCamera()
                lines += trial(set, handler)
            }
        } finally {
            thread.quitSafely()
        }
        lines.forEach { Log.d(TAG, it) }
        lines
    }

    private fun label(set: List<String?>) = set.joinToString(" + ") { it ?: "logical" }

    /** After a driver restart the camera is gone for a few seconds; wait until it's back. */
    private suspend fun waitForCamera() {
        repeat(WAIT_TRIES) {
            if (runCatching { manager.getCameraCharacteristics(LOGICAL_ID) }.isSuccess &&
                LOGICAL_ID in manager.cameraIdList
            ) {
                return
            }
            delay(WAIT_MS)
        }
    }

    private suspend fun trial(set: List<String?>, handler: Handler): String {
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        val readers = set.map { ImageReader.newInstance(WIDTH, HEIGHT, ImageFormat.YUV_420_888, 4) }
        val counts = set.map { AtomicInteger() }
        return try {
            readers.forEachIndexed { i, reader ->
                reader.setOnImageAvailableListener({ r ->
                    r.acquireLatestImage()?.close()
                    counts[i].incrementAndGet()
                }, handler)
            }
            val cam = open(handler).also { device = it }
            val outputs = readers.mapIndexed { i, reader ->
                OutputConfiguration(reader.surface).apply { set[i]?.let { setPhysicalCameraId(it) } }
            }
            val s = configure(cam, outputs, handler).also { session = it }
            val request = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                readers.forEach { addTarget(it.surface) }
            }.build()
            s.setRepeatingRequest(request, null, handler)
            delay(RUN_MS)
            s.stopRepeating()
            "${label(set)}: " + set.indices.joinToString { i ->
                "${set[i] ?: "logical"}=${counts[i].get() * 1000 / RUN_MS} fps"
            }
        } catch (e: Exception) {
            "${label(set)}: FAILED ${e.javaClass.simpleName}: ${e.message}"
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            readers.forEach { it.close() }
            delay(CLOSE_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun open(handler: Handler): CameraDevice = withTimeout(STEP_MS) {
        suspendCancellableCoroutine { cont ->
            manager.openCamera(
                LOGICAL_ID,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (cont.isActive) cont.resume(camera) else camera.close()
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cont.isActive) cont.resumeWith(Result.failure(IllegalStateException("disconnected")))
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cont.isActive) cont.resumeWith(Result.failure(IllegalStateException("camera error $error")))
                    }
                },
                handler
            )
        }
    }

    private suspend fun configure(
        device: CameraDevice,
        outputs: List<OutputConfiguration>,
        handler: Handler
    ): CameraCaptureSession = withTimeout(STEP_MS) {
        suspendCancellableCoroutine { cont ->
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                { handler.post(it) },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cont.isActive) cont.resume(session) else session.close()
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (cont.isActive) {
                            cont.resumeWith(Result.failure(IllegalStateException("session configuration failed")))
                        }
                    }
                }
            )
            device.createCaptureSession(config)
        }
    }

    private companion object {
        const val TAG = "MultiLens"
        const val LOGICAL_ID = "0"
        const val WIDTH = 640
        const val HEIGHT = 480
        const val RUN_MS = 3_000L
        const val STEP_MS = 5_000L
        const val CLOSE_MS = 400L
        const val WAIT_MS = 1_000L
        const val WAIT_TRIES = 20
    }
}
