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

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import androidx.annotation.RequiresApi
import java.io.File
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * FilmMaster Phase 8: what a third-party app can get from the phone's distance hardware, for 3D
 * Scan and Measure. Debug builds only. Tries the laser autofocus sensor's undocumented keys, then
 * the lenses' phase-detect depth streams, and keeps the first depth frame of each in the cache.
 */
class DepthSensorExperiment(context: Context) {
    private val manager = context.applicationContext.getSystemService(CameraManager::class.java)
    private val outputDir = File(context.applicationContext.cacheDir, "depthlab").apply { mkdirs() }

    /** [zone], [rate] and [time] are values for the laser's keys, or null to leave them out. */
    private data class LaserTrial(
        val name: String,
        val on: Boolean = true,
        val inSession: Boolean = false,
        val zone: Int? = null,
        val rate: Int? = null,
        val time: Int? = null
    )

    private data class DepthTrial(val lens: String, val size: Size)

    @RequiresApi(Build.VERSION_CODES.P)
    suspend fun run(onProgress: (String) -> Unit): List<String> = withContext(Dispatchers.IO) {
        outputDir.listFiles()?.forEach { it.delete() }
        val lines = mutableListOf<String>()
        val thread = HandlerThread("DepthLab").apply { start() }
        val handler = Handler(thread.looper)
        val laser = listOf(
            LaserTrial("Laser: keys left out", on = false),
            LaserTrial("Laser: on"),
            LaserTrial("Laser: on, also for the session", inSession = true),
            LaserTrial("Laser: zones 1", inSession = true, zone = 1),
            LaserTrial("Laser: zones 2", inSession = true, zone = 2),
            LaserTrial("Laser: rate 30", inSession = true, rate = 30),
            LaserTrial("Laser: time 33", inSession = true, time = 33)
        )
        // Always beside a picture stream: alone, a depth stream aborts the camera driver.
        val depth = listOf(
            DepthTrial("2", Size(4080, 768)),
            DepthTrial("5", Size(2032, 384)),
            DepthTrial("4", Size(4032, 756))
        )
        try {
            for (trial in laser) {
                onProgress(trial.name)
                lines += attempt(trial.name) { laserTrial(trial, handler) }
            }
            for (trial in depth) {
                val name = "Depth: lens ${trial.lens}, ${trial.size}"
                onProgress(name)
                lines += attempt(name) { depthTrial(trial, handler) }
            }
        } finally {
            thread.quitSafely()
        }
        File(outputDir, "results.txt").writeText(lines.joinToString("\n"))
        lines.forEach { Log.d(TAG, it) }
        lines
    }

    private suspend fun attempt(name: String, trial: suspend () -> String): String {
        LabCamera.waitFor(manager, LOGICAL_ID)
        return try {
            "$name: ${trial()}"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "$name: FAILED ${e.javaClass.simpleName}: ${e.message}"
        }.also { delay(CLOSE_MS) }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private suspend fun laserTrial(trial: LaserTrial, handler: Handler): String {
        val picture = pictureReader(handler)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        val laser = Collections.synchronizedList(mutableListOf<Float?>())
        val focus = Collections.synchronizedList(mutableListOf<Float>())
        try {
            val camera = LabCamera.open(manager, LOGICAL_ID, handler).also { device = it }
            fun request() = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                if (trial.on) set(RANGING_ON, 1)
                trial.zone?.let { set(ZONES, it) }
                trial.rate?.let { set(RATE, it) }
                trial.time?.let { set(TIME, it) }
            }
            val s = LabCamera.configure(
                camera,
                listOf(OutputConfiguration(picture.surface)),
                handler,
                if (trial.inSession) request().build() else null
            ).also { session = it }
            s.setRepeatingRequest(
                request().apply { addTarget(picture.surface) }.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        laser += runCatching { result.get(RANGING) }.getOrNull()
                        result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { focus += it }
                    }
                },
                handler
            )
            delay(RUN_MS)
            s.stopRepeating()
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            picture.close()
        }
        val seen = laser.toList()
        val values = seen.filterNotNull()
        val sample = values.takeLast(SAMPLES).joinToString { String.format(Locale.US, "%.3f", it) }
        val diopters = focus.toList().lastOrNull() ?: 0f
        return "${values.size} of ${seen.size} frames have a distance, " +
            "${values.distinct().size} different; last $sample; autofocus says " +
            if (diopters > 0f) String.format(Locale.US, "%.2f m", 1 / diopters) else "far away"
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private suspend fun depthTrial(trial: DepthTrial, handler: Handler): String {
        val depth = ImageReader.newInstance(
            trial.size.width, trial.size.height, RAW_DEPTH10, READER_IMAGES
        )
        val picture = pictureReader(handler)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var frames = 0
        var about = "no frames"
        depth.setOnImageAvailableListener({ reader ->
            reader.acquireLatestImage()?.use { image ->
                // Autofocus and exposure have settled by then.
                if (++frames == KEPT_FRAME) {
                    about = keep(image, "lens${trial.lens}_${trial.size}.raw10")
                }
            }
        }, handler)
        try {
            val camera = LabCamera.open(manager, LOGICAL_ID, handler).also { device = it }
            val outputs = listOf(
                OutputConfiguration(depth.surface).apply { setPhysicalCameraId(trial.lens) },
                OutputConfiguration(picture.surface)
            )
            val s = LabCamera.configure(camera, outputs, handler).also { session = it }
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(depth.surface)
                addTarget(picture.surface)
            }.build()
            s.setRepeatingRequest(request, null, handler)
            delay(RUN_MS)
            s.stopRepeating()
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            depth.close()
            picture.close()
        }
        return "${frames * 1000 / RUN_MS} fps, $about"
    }

    private fun keep(image: Image, name: String): String {
        val plane = image.planes[0]
        val bytes = ByteArray(plane.buffer.remaining())
        plane.buffer.get(bytes)
        File(outputDir, name).writeBytes(bytes)
        return "${image.width}x${image.height}, row ${plane.rowStride} bytes, kept as $name"
    }

    private fun pictureReader(handler: Handler) =
        ImageReader.newInstance(WIDTH, HEIGHT, ImageFormat.YUV_420_888, READER_IMAGES).apply {
            setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, handler)
        }

    private companion object {
        const val TAG = "DepthLab"
        const val LOGICAL_ID = "0"
        const val WIDTH = 1280
        const val HEIGHT = 960
        const val READER_IMAGES = 4
        const val RUN_MS = 2_500L
        const val CLOSE_MS = 400L
        const val SAMPLES = 5
        const val KEPT_FRAME = 20

        /** `ImageFormat.RAW_DEPTH10`, which Android hides from apps. */
        const val RAW_DEPTH10 = 0x1003
        const val PREFIX = "com.google.pixel.experimental2023."
        val RANGING_ON: CaptureRequest.Key<Byte> =
            CaptureRequest.Key(PREFIX + "rangingDistanceEnabled", Byte::class.javaObjectType)
        val ZONES: CaptureRequest.Key<Int> =
            CaptureRequest.Key(PREFIX + "tofZoneMode", Int::class.javaObjectType)
        val RATE: CaptureRequest.Key<Int> =
            CaptureRequest.Key(PREFIX + "tofSampleRate", Int::class.javaObjectType)
        val TIME: CaptureRequest.Key<Int> =
            CaptureRequest.Key(PREFIX + "tofIntegrationTime", Int::class.javaObjectType)
        val RANGING: CaptureResult.Key<Float> =
            CaptureResult.Key(PREFIX + "rangingDistance", Float::class.javaObjectType)
    }
}
