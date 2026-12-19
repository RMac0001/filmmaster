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
package com.google.jetpackcamera.core.camera.panorama

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import com.google.jetpackcamera.core.common.FilePathGenerator
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private const val TAG = "Panorama"

/** What Panorama mode is doing, for the guide on the viewfinder. */
data class PanoramaStatus(
    val capturing: Boolean = false,
    val processing: Boolean = false,
    /** How far the phone has turned since the sweep started. */
    val degrees: Float = 0f,
    val frames: Int = 0,
    /** Turning faster than frames can be kept. */
    val tooFast: Boolean = false,
    /** Tilt up (+) or down (-) since the start, in degrees. */
    val tiltDegrees: Float = 0f
)

/**
 * FilmMaster: Panorama mode. A tap starts a sweep ([takePhoto]); as the phone turns, the
 * gyroscope picks a frame every [PanoramaTokens.STEP_SHARE] of the view, which is wrapped onto a
 * cylinder right away and kept as a JPEG strip. The sweep ends with Done ([finish]), at
 * [PanoramaTokens.MAX_DEGREES], or when the phone is held still; then [PanoramaStitcher] joins
 * the strips.
 */
object Panorama {
    private val _status = MutableStateFlow<PanoramaStatus?>(null)

    /** Null outside Panorama mode. */
    val status: StateFlow<PanoramaStatus?> = _status.asStateFlow()

    @Volatile
    private var recorder: PanoramaRecorder? = null

    internal fun attach(r: PanoramaRecorder) {
        recorder = r
        _status.value = PanoramaStatus()
    }

    internal fun detach(r: PanoramaRecorder) {
        if (recorder === r) {
            recorder = null
            _status.value = null
        }
    }

    internal fun setStatus(status: PanoramaStatus) {
        if (recorder != null) _status.value = status
    }

    /** Ends the sweep in progress; what was swept so far is stitched. */
    fun finish() {
        recorder?.finish()
    }

    internal suspend fun takePhoto(
        resolver: ContentResolver,
        filePathGenerator: FilePathGenerator,
        onCaptureStarted: () -> Unit
    ): Uri {
        val active = recorder ?: error("Panorama mode isn't ready")
        onCaptureStarted()
        try {
            val strips = active.sweep()
            if (strips.size < 2) error("Turn the phone to make a panorama")
            setStatus(PanoramaStatus(processing = true, frames = strips.size))
            return withContext(Dispatchers.Default) {
                val bitmap = PanoramaStitcher.stitch(strips)
                try {
                    save(resolver, filePathGenerator) { out ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 93, out)
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            setStatus(PanoramaStatus())
        }
    }

    private fun save(
        resolver: ContentResolver,
        filePathGenerator: FilePathGenerator,
        write: (java.io.OutputStream) -> Unit
    ): Uri {
        val values = ContentValues().apply {
            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                filePathGenerator.generateImageFilename(suffixText = "Panorama")
            )
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, filePathGenerator.relativeImageOutputPath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the panorama")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("Could not open $uri")
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                null,
                null
            )
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}

internal object PanoramaTokens {
    /** Horizontal view of the main lens with the phone upright (6.9 mm over 7.37 mm). */
    const val VIEW_DEGREES = 56f

    /** A new frame each time the phone turns this share of the view. */
    const val STEP_SHARE = 0.4f
    const val MAX_DEGREES = 200f
    const val TOO_FAST_DEG_PER_S = 40f
    const val STILL_DEG_PER_S = 3f
    const val STILL_MS = 2_000L
    const val MIN_FRAMES_FOR_STILL_STOP = 3
    const val JPEG_QUALITY = 92
    val FRAME_SIZE = Size(1920, 1440)
}

/** One kept frame, wrapped onto the cylinder. [theta] is where its center points, in radians. */
internal class Strip(val jpeg: ByteArray, val width: Int, val height: Int, val theta: Float)

/** Panorama's frame stream and gyroscope. */
internal class PanoramaRecorder(context: Context) : SensorEventListener {
    val analysis: ImageAnalysis = ImageAnalysis.Builder()
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        PanoramaTokens.FRAME_SIZE,
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()
        )
        .build()

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val executor = Executors.newSingleThreadExecutor()

    private class Sweep {
        val done = CompletableDeferred<List<Strip>>()
        val strips = mutableListOf<Strip>()
        var lastKeptTheta = Float.NaN
        var stillSinceMs = 0L
        @Volatile var finishing = false
    }

    @Volatile private var sweep: Sweep? = null

    // Gyroscope state, written on the sensor thread.
    @Volatile private var theta = 0f
    @Volatile private var tilt = 0f
    @Volatile private var speedDegPerS = 0f
    private var lastSensorNs = 0L

    init {
        analysis.setAnalyzer(executor) { image -> image.use(::onFrame) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (lastSensorNs != 0L) {
            val dt = (event.timestamp - lastSensorNs) / 1e9f
            // Upright phone: turning right is a negative turn about the screen's up (y) axis.
            theta -= event.values[1] * dt
            tilt += event.values[0] * dt
            speedDegPerS = Math.toDegrees(abs(event.values[1]).toDouble()).toFloat()
        }
        lastSensorNs = event.timestamp
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun onFrame(image: ImageProxy) {
        val current = sweep ?: return
        try {
            val step = Math.toRadians(
                (PanoramaTokens.VIEW_DEGREES * PanoramaTokens.STEP_SHARE).toDouble()
            ).toFloat()
            val now = theta
            val swept = Math.toDegrees(
                (if (current.strips.isEmpty()) 0f else abs(now - current.strips.first().theta))
                    .toDouble()
            ).toFloat()
            val keep = current.lastKeptTheta.isNaN() || abs(now - current.lastKeptTheta) >= step
            if (keep && !current.finishing) {
                current.strips += PanoramaStitcher.toStrip(image, now)
                current.lastKeptTheta = now
            }
            val clock = android.os.SystemClock.uptimeMillis()
            if (speedDegPerS > PanoramaTokens.STILL_DEG_PER_S) current.stillSinceMs = clock
            val heldStill = current.strips.size >= PanoramaTokens.MIN_FRAMES_FOR_STILL_STOP &&
                clock - current.stillSinceMs > PanoramaTokens.STILL_MS
            Panorama.setStatus(
                PanoramaStatus(
                    capturing = true,
                    degrees = swept,
                    frames = current.strips.size,
                    tooFast = speedDegPerS > PanoramaTokens.TOO_FAST_DEG_PER_S,
                    tiltDegrees = Math.toDegrees(tilt.toDouble()).toFloat()
                )
            )
            if (current.finishing || heldStill || swept >= PanoramaTokens.MAX_DEGREES) {
                end(current)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Panorama frame failed", e)
            sweep = null
            stopSensor()
            current.done.completeExceptionally(e)
        }
    }

    private fun end(current: Sweep) {
        sweep = null
        stopSensor()
        current.done.complete(current.strips.toList())
    }

    /** Runs one sweep and returns its strips. */
    suspend fun sweep(): List<Strip> {
        val next = Sweep().apply { stillSinceMs = android.os.SystemClock.uptimeMillis() }
        theta = 0f
        tilt = 0f
        lastSensorNs = 0L
        sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        sweep = next
        Panorama.setStatus(PanoramaStatus(capturing = true))
        return next.done.await()
    }

    fun finish() {
        sweep?.finishing = true
    }

    private fun stopSensor() {
        sensors?.unregisterListener(this)
    }

    fun release() {
        sweep?.let { it.done.complete(it.strips.toList()) }
        sweep = null
        stopSensor()
        analysis.clearAnalyzer()
        executor.shutdown()
    }
}
