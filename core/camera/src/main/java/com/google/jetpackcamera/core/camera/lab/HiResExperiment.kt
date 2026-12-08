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
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import androidx.annotation.RequiresApi
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.pow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val LOGICAL_ID = "0"
private const val MAIN_PHYSICAL_ID = "2"
private const val BINNING_MODE_SUFFIX = "SensorBinningMode"
private const val APP_1P_SUFFIX = "IsCameraApp1P"
private const val BINNING_FACTOR_SUFFIX = "sensorBinningFactor"
private val DEFAULT_SIZE = Size(4080, 3072)
private val MAX_RES_SIZE = Size(8160, 6144)
private const val WARMUP_MS = 1200L
private const val STEP_TIMEOUT_MS = 8000L
private const val PREVIEW_WIDTH = 1020
private const val PREVIEW_PERCENTILE = 0.99
private const val PREVIEW_GAMMA = 1 / 2.2
private const val JPEG_QUALITY = 85

/**
 * FilmMaster Phase 0b: tries Google's vendor request keys to get unbinned 50 MP from the main
 * sensor. Debug-only lab code, separate from every normal capture path. Each trial opens the
 * camera with plain Camera2, captures one frame, records what happened and saves a small
 * grayscale preview of the frame for comparing fields of view.
 */
class HiResExperiment(context: Context) {
    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(CameraManager::class.java)
    val outputDir = File(appContext.cacheDir, "hires").apply { mkdirs() }

    /**
     * One capture setup.
     *
     * @property binningMode value for the `SensorBinningMode` vendor key, or null to leave it out.
     * @property app1p value for the `IsCameraApp1P` vendor key, or null to leave it out.
     * @property maxResolution whether to ask for an 8160×6144 RAW stream in maximum-resolution
     * pixel mode instead of the normal 4080×3072 RAW + YUV streams.
     */
    data class Trial(
        val name: String,
        val binningMode: Byte? = null,
        val app1p: Byte? = null,
        val maxResolution: Boolean = false
    )

    data class TrialResult(val trial: Trial, val outcome: String, val lines: List<String>)

    data class Report(val header: List<String>, val results: List<TrialResult>) {
        fun toJson(): String = JSONObject().apply {
            put("header", JSONArray(header))
            put(
                "results",
                JSONArray(
                    results.map {
                        JSONObject()
                            .put("trial", it.trial.name)
                            .put("outcome", it.outcome)
                            .put("lines", JSONArray(it.lines))
                    }
                )
            )
        }.toString(2)

        fun toPlainText(): String = buildString {
            header.forEach { appendLine(it) }
            results.forEach { result ->
                appendLine()
                appendLine("== ${result.trial.name}: ${result.outcome} ==")
                result.lines.forEach { appendLine("  $it") }
            }
        }
    }

    val trials: List<Trial> = buildList {
        add(Trial("1a baseline (no vendor keys)"))
        for (mode in 0..2) add(Trial("1b SensorBinningMode=$mode", binningMode = mode.toByte()))
        add(Trial("2a IsCameraApp1P=1", app1p = 1))
        for (mode in 0..2) {
            add(
                Trial(
                    "2b SensorBinningMode=$mode + IsCameraApp1P=1",
                    binningMode = mode.toByte(),
                    app1p = 1
                )
            )
        }
        add(Trial("3a max-res RAW, no vendor keys", maxResolution = true))
        add(Trial("3b max-res RAW + IsCameraApp1P=1", app1p = 1, maxResolution = true))
        for (mode in 0..2) {
            add(
                Trial(
                    "3c max-res RAW + SensorBinningMode=$mode + IsCameraApp1P=1",
                    binningMode = mode.toByte(),
                    app1p = 1,
                    maxResolution = true
                )
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    suspend fun run(onProgress: (String) -> Unit): Report = withContext(Dispatchers.IO) {
        outputDir.listFiles()?.forEach { it.delete() }
        val chars = cameraManager.getCameraCharacteristics(LOGICAL_ID)
        val requestKeys = chars.availableCaptureRequestKeys
        val sessionKeys = chars.availableSessionKeys.orEmpty()
        val binningKey = requestKeys.firstOrNull { it.name.endsWith(BINNING_MODE_SUFFIX) }
            ?.let { CaptureRequest.Key(it.name, Byte::class.javaObjectType) }
        val app1pKey = requestKeys.firstOrNull { it.name.endsWith(APP_1P_SUFFIX) }
            ?.let { CaptureRequest.Key(it.name, Byte::class.javaObjectType) }
        val factorKey = chars.availableCaptureResultKeys
            .firstOrNull { it.name.endsWith(BINNING_FACTOR_SUFFIX) }
            ?.let { CaptureResult.Key(it.name, Byte::class.javaObjectType) }
        val keys = VendorKeys(binningKey, app1pKey, factorKey)

        val header = listOf(
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, build ${Build.ID}",
            "Logical camera $LOGICAL_ID, physical $MAIN_PHYSICAL_ID",
            "Binning request key: ${binningKey?.name ?: "NOT FOUND"} " +
                "(session key: ${sessionKeys.any { it.name == binningKey?.name }})",
            "1P request key: ${app1pKey?.name ?: "NOT FOUND"} " +
                "(session key: ${sessionKeys.any { it.name == app1pKey?.name }})",
            "Binning result key: ${factorKey?.name ?: "NOT FOUND"}"
        )

        val thread = HandlerThread("HiResExperiment").apply { start() }
        val handler = Handler(thread.looper)
        val results = try {
            trials.map { trial ->
                onProgress(trial.name)
                runTrial(trial, keys, handler)
            }
        } finally {
            thread.quitSafely()
        }
        val report = Report(header, results)
        File(outputDir, "results.json").writeText(report.toJson())
        File(outputDir, "results.txt").writeText(report.toPlainText())
        report
    }

    private class VendorKeys(
        val binning: CaptureRequest.Key<Byte>?,
        val app1p: CaptureRequest.Key<Byte>?,
        val factor: CaptureResult.Key<Byte>?
    )

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun runTrial(trial: Trial, keys: VendorKeys, handler: Handler): TrialResult {
        val lines = mutableListOf<String>()
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        val readers = mutableListOf<ImageReader>()
        val outcome = try {
            device = openCamera(handler)
            val executor = Executor { handler.post(it) }

            val rawSize = if (trial.maxResolution) MAX_RES_SIZE else DEFAULT_SIZE
            val raw = ImageReader.newInstance(
                rawSize.width,
                rawSize.height,
                ImageFormat.RAW_SENSOR,
                2
            )
            readers += raw
            val yuv = if (trial.maxResolution) {
                null
            } else {
                ImageReader.newInstance(
                    DEFAULT_SIZE.width,
                    DEFAULT_SIZE.height,
                    ImageFormat.YUV_420_888,
                    2
                ).also { readers += it }
            }

            val outputs = readers.map { reader ->
                OutputConfiguration(reader.surface).apply {
                    setPhysicalCameraId(MAIN_PHYSICAL_ID)
                    if (trial.maxResolution && reader === raw) {
                        addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                    }
                }
            }

            fun requestBuilder(template: Int) = device.createCaptureRequest(template).apply {
                trial.binningMode?.let { value -> keys.binning?.let { set(it, value) } }
                trial.app1p?.let { value -> keys.app1p?.let { set(it, value) } }
                if (trial.maxResolution) {
                    set(
                        CaptureRequest.SENSOR_PIXEL_MODE,
                        CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
                    )
                }
            }

            val sessionParams = requestBuilder(CameraDevice.TEMPLATE_STILL_CAPTURE).build()
            session = createSession(device, outputs, sessionParams, executor)
            lines += "session configured"

            // Let auto exposure settle on a repeating stream, discarding the frames.
            val warmupTarget = yuv ?: raw
            readers.forEach { reader ->
                reader.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.close() }, handler)
            }
            val warmup = requestBuilder(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(warmupTarget.surface)
            }.build()
            session.setRepeatingRequest(warmup, null, handler)
            delay(WARMUP_MS)
            session.stopRepeating()
            delay(200)
            readers.forEach { reader ->
                while (true) reader.acquireNextImage()?.close() ?: break
            }

            // Capture one still into every stream.
            val images = readers.associateWith { CompletableDeferred<Image>() }
            readers.forEach { reader ->
                reader.setOnImageAvailableListener({ r ->
                    r.acquireNextImage()?.let { image ->
                        if (!images.getValue(r).complete(image)) image.close()
                    }
                }, handler)
            }
            val still = requestBuilder(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                readers.forEach { addTarget(it.surface) }
            }.build()
            val result = capture(session, still, handler)
            describeResult(result, keys, lines)

            withTimeout(STEP_TIMEOUT_MS) {
                for ((reader, deferred) in images) {
                    val image = deferred.await()
                    try {
                        val kind = if (reader === raw) "raw" else "yuv"
                        lines += "$kind image ${image.width}×${image.height}"
                        val file = File(outputDir, "${fileStem(trial)}_$kind.jpg")
                        savePreview(image, file)
                        lines += "preview saved: ${file.name}"
                    } finally {
                        image.close()
                    }
                }
            }
            "captured"
        } catch (e: Exception) {
            lines += "error: ${e.javaClass.simpleName}: ${e.message}"
            "failed"
        } finally {
            try {
                session?.close()
            } catch (_: Exception) {
            }
            device?.close()
            readers.forEach { it.close() }
            // Give the camera service a moment before the next trial reopens the camera.
            delay(300)
        }
        return TrialResult(trial, outcome, lines)
    }

    private fun describeResult(result: TotalCaptureResult, keys: VendorKeys, lines: MutableList<String>) {
        fun factor(r: CaptureResult): String = keys.factor?.let {
            try {
                r.get(it)?.toString() ?: "absent"
            } catch (e: Exception) {
                "error ${e.message}"
            }
        } ?: "key not found"

        lines += "sensorBinningFactor (logical result): ${factor(result)}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for ((id, physical) in result.physicalCameraTotalResults) {
                lines += "sensorBinningFactor (physical $id result): ${factor(physical)}"
            }
        }
        lines += "active physical id: " +
            (result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) ?: "?")
        lines += "exposure ${result.get(CaptureResult.SENSOR_EXPOSURE_TIME)} ns, " +
            "ISO ${result.get(CaptureResult.SENSOR_SENSITIVITY)}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lines += "sensor pixel mode: ${result.get(CaptureResult.SENSOR_PIXEL_MODE)}"
            lines += "raw binning used: ${result.get(CaptureResult.SENSOR_RAW_BINNING_FACTOR_USED)}"
        }
        lines += "crop region: ${result.get(CaptureResult.SCALER_CROP_REGION)}"
    }

    // ---------------------------------------------------------------------------------------
    // Camera2 plumbing
    // ---------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private suspend fun openCamera(handler: Handler): CameraDevice = withTimeout(STEP_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            cameraManager.openCamera(
                LOGICAL_ID,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (cont.isActive) cont.resume(camera) else camera.close()
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cont.isActive) {
                            cont.resumeWith(Result.failure(IllegalStateException("disconnected")))
                        }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cont.isActive) {
                            cont.resumeWith(
                                Result.failure(IllegalStateException("camera error $error"))
                            )
                        }
                    }
                },
                handler
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private suspend fun createSession(
        device: CameraDevice,
        outputs: List<OutputConfiguration>,
        sessionParams: CaptureRequest,
        executor: Executor
    ): CameraCaptureSession = withTimeout(STEP_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cont.isActive) cont.resume(session) else session.close()
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (cont.isActive) {
                            cont.resumeWith(
                                Result.failure(
                                    IllegalStateException("session configuration failed")
                                )
                            )
                        }
                    }
                }
            )
            config.sessionParameters = sessionParams
            device.createCaptureSession(config)
        }
    }

    private suspend fun capture(
        session: CameraCaptureSession,
        request: CaptureRequest,
        handler: Handler
    ): TotalCaptureResult = withTimeout(STEP_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            session.capture(
                request,
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        if (cont.isActive) cont.resume(result)
                    }

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure
                    ) {
                        if (cont.isActive) {
                            cont.resumeWith(
                                Result.failure(
                                    IllegalStateException(
                                        "capture failed, reason ${failure.reason}"
                                    )
                                )
                            )
                        }
                    }
                },
                handler
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // Previews
    // ---------------------------------------------------------------------------------------

    /**
     * Saves a small grayscale JPEG of [image]: the Y plane for YUV, one Bayer channel for RAW.
     * Both are sampled to about [PREVIEW_WIDTH] pixels wide, so fields of view can be compared.
     */
    private fun savePreview(image: Image, file: File) {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val isRaw = image.format == ImageFormat.RAW_SENSOR
        // Even steps keep RAW samples on one Bayer channel.
        val step = max(2, (image.width / PREVIEW_WIDTH) / 2 * 2)
        val width = image.width / step
        val height = image.height / step
        val samples = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val offset = (y * step) * plane.rowStride + (x * step) * plane.pixelStride
                samples[y * width + x] = if (isRaw) {
                    (buffer.get(offset).toInt() and 0xFF) or
                        ((buffer.get(offset + 1).toInt() and 0xFF) shl 8)
                } else {
                    buffer.get(offset).toInt() and 0xFF
                }
            }
        }
        val sorted = samples.sortedArray()
        val low = sorted[0].toDouble()
        val high = max(sorted[((sorted.size - 1) * PREVIEW_PERCENTILE).toInt()].toDouble(), low + 1)
        val pixels = IntArray(samples.size) { i ->
            val normalized = ((samples[i] - low) / (high - low)).coerceIn(0.0, 1.0)
            val v = (normalized.pow(if (isRaw) PREVIEW_GAMMA else 1.0) * 255).toInt()
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        bitmap.recycle()
    }

    private fun fileStem(trial: Trial) =
        trial.name.substringBefore(' ').replace(Regex("[^A-Za-z0-9]"), "_") + "_" +
            (trial.binningMode?.toString() ?: "x") + (trial.app1p?.let { "_1p" } ?: "")
}
