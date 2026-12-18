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
package com.google.jetpackcamera.core.camera.timelapse

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import com.google.jetpackcamera.model.TimeLapseStyle
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

private const val TAG = "TimeLapse"

/** A Night or Star Trails exposure: shutter time and ISO, fixed for the whole recording. */
internal data class NightExposure(val exposureNanos: Long, val iso: Int) {
    val shutterMillis: Int get() = (exposureNanos / NANOS_PER_MILLI).toInt()
}

/** What [TimeLapseRecorder.stop] leaves: whether the video was written, and any trails still. */
internal class TimeLapseResult(val videoOk: Boolean, val starTrails: StarTrails?)

/**
 * Time Lapse's frame source: an [ImageAnalysis] stream in place of the video stream.
 *
 * - [TimeLapseStyle.STANDARD]: 1080p; one frame every `speed / 30` seconds goes to the encoder.
 * - [TimeLapseStyle.HYPERLAPSE]: as Standard, but of the frames in each slot it keeps the one
 *   where the phone sat closest to its smoothed path ([GyroPath]); the session also turns on the
 *   camera's preview stabilization, which steadies this stream too.
 * - [TimeLapseStyle.NIGHT]: 4K; while recording, the camera runs a fixed long exposure
 *   ([NightExposure]) and every frame is kept.
 * - [TimeLapseStyle.STAR_TRAILS]: as Night, with focus at infinity, and each frame is blended into
 *   [StarTrails] so the video shows the trails growing.
 */
internal class TimeLapseRecorder(val style: TimeLapseStyle, context: Context) {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "TimeLapse") }
    private val dispatcher = executor.asCoroutineDispatcher()

    val analysis: ImageAnalysis = ImageAnalysis.Builder()
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        if (style.isNight) {
                            Tokens.NIGHT_SIZE
                        } else {
                            Tokens.STANDARD_SIZE
                        },
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()
        )
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
        .also { it.setAnalyzer(executor, ::onFrame) }

    @Volatile
    private var camera: Camera? = null

    @Volatile
    private var captureResults: StateFlow<TotalCaptureResult?>? = null

    // Used only on the executor.
    private var encoder: TimeLapseEncoder? = null
    private var nextFrameNs = 0L
    private var starTrails: StarTrails? = null
    private var nightExposureNs = 0L
    private val gyro = if (style == TimeLapseStyle.HYPERLAPSE) GyroPath(context) else null
    private val held = YuvFrame()
    private var hasHeld = false
    private var heldShake = 0f

    /** The speed in use now (Standard); Auto changes it while recording. */
    @Volatile
    var speed: Int = TIME_LAPSE_AUTO

    @Volatile
    var paused: Boolean = false

    /** Frames written in the current recording. */
    @Volatile
    var frames: Long = 0
        private set

    /** The camera this stream is bound to now, and its live capture results for metering. */
    fun attach(boundCamera: Camera, results: StateFlow<TotalCaptureResult?>) {
        camera = boundCamera
        captureResults = results
    }

    private fun onFrame(image: ImageProxy) {
        image.use {
            val enc = encoder ?: return
            if (paused) return
            val timestamp = image.imageInfo.timestamp
            if (nightExposureNs > 0) {
                // Skip frames from before the long exposure took over: a long frame arrives at
                // least most of its exposure time after it started.
                val age = SystemClock.elapsedRealtimeNanos() - timestamp
                if (age < nightExposureNs * Tokens.LONG_FRAME_MIN_AGE_PERCENT / 100) return
            } else if (gyro != null) {
                pickSteadiest(enc, image)
                return
            } else {
                if (nextFrameNs != 0L && timestamp < nextFrameNs) return
                val intervalNs = speed * NANOS_PER_SECOND / TIME_LAPSE_OUTPUT_FPS
                nextFrameNs = if (nextFrameNs == 0L || timestamp - nextFrameNs > intervalNs) {
                    timestamp + intervalNs
                } else {
                    nextFrameNs + intervalNs
                }
            }
            try {
                val trails = starTrails
                if (trails != null) {
                    trails.add(image)
                    enc.encode(trails.width, trails.height, trails.rotationDegrees, trails::writeTo)
                } else {
                    enc.encode(image)
                }
                frames = enc.frames
            } catch (e: Exception) {
                Log.e(TAG, "Failed to encode a time lapse frame", e)
            }
        }
    }

    /**
     * Hyperlapse: [nextFrameNs] is the end of the current slot. Holds the steadiest frame seen in
     * it, and writes that frame when the next slot starts.
     */
    private fun pickSteadiest(enc: TimeLapseEncoder, image: ImageProxy) {
        val timestamp = image.imageInfo.timestamp
        val intervalNs = speed * NANOS_PER_SECOND / TIME_LAPSE_OUTPUT_FPS
        if (nextFrameNs == 0L) nextFrameNs = timestamp + intervalNs
        if (timestamp >= nextFrameNs) {
            writeHeld(enc)
            nextFrameNs = if (timestamp - nextFrameNs > intervalNs) {
                timestamp + intervalNs
            } else {
                nextFrameNs + intervalNs
            }
        }
        // Without a sensor reading every frame scores 0, so the first of each slot is kept.
        val shake = gyro?.shakeAt(timestamp) ?: 0f
        if (!hasHeld || shake < heldShake) {
            held.copyFrom(image)
            heldShake = shake
            hasHeld = true
        }
    }

    private fun writeHeld(enc: TimeLapseEncoder) {
        if (!hasHeld) return
        hasHeld = false
        try {
            enc.encode(held.width, held.height, held.rotationDegrees, held::writeTo)
            frames = enc.frames
        } catch (e: Exception) {
            Log.e(TAG, "Failed to encode a hyperlapse frame", e)
        }
    }

    /**
     * The long exposure for Night or Star Trails: [chosenMillis], or for Auto, one worked out from
     * what the camera's auto exposure is using now, one stop brighter.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun meterNight(chosenMillis: Int): NightExposure {
        val result = captureResults?.value
        val info = camera?.cameraInfo?.let { Camera2CameraInfo.from(it) }
        val isoRange =
            info?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exposureRange =
            info?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val maxExposureNs = exposureRange?.upper ?: Tokens.MAX_EXPOSURE_NS
        val meteredNs = result?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: Tokens.FALLBACK_METER_NS
        val meteredIso = result?.get(CaptureResult.SENSOR_SENSITIVITY) ?: Tokens.FALLBACK_METER_ISO
        // Light gathered, in ISO-seconds, plus one stop: night scenes look better a bit bright.
        val isoSeconds = meteredNs.toDouble() / NANOS_PER_SECOND * meteredIso * Tokens.NIGHT_BOOST
        val shutterNs = if (chosenMillis == TIME_LAPSE_AUTO) {
            val minAutoNs = if (style == TimeLapseStyle.STAR_TRAILS) {
                Tokens.STAR_MIN_AUTO_NS
            } else {
                Tokens.NIGHT_MIN_AUTO_NS
            }
            (isoSeconds / Tokens.AUTO_ISO * NANOS_PER_SECOND).toLong()
                .coerceIn(minAutoNs, maxExposureNs)
        } else {
            (chosenMillis * NANOS_PER_MILLI).coerceAtMost(maxExposureNs)
        }
        val maxIso = minOf(isoRange?.upper ?: Tokens.MAX_ISO, Tokens.MAX_ISO)
        val minIso = isoRange?.lower ?: Tokens.MIN_ISO
        val iso = (isoSeconds * NANOS_PER_SECOND / shutterNs).roundToInt().coerceIn(minIso, maxIso)
        Log.d(TAG, "Metered ${meteredNs / NANOS_PER_MILLI} ms ISO $meteredIso -> " +
            "${shutterNs / NANOS_PER_MILLI} ms ISO $iso")
        return NightExposure(shutterNs, iso)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyNightExposure(exposure: NightExposure?) {
        val control = camera?.cameraControl?.let { Camera2CameraControl.from(it) } ?: return
        if (exposure == null) {
            // Back to auto: Time Lapse has no other Camera2 options of its own.
            control.clearCaptureRequestOptions()
            return
        }
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_OFF
            )
            .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, exposure.iso)
            .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure.exposureNanos)
            .setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, exposure.exposureNanos)
        if (style == TimeLapseStyle.STAR_TRAILS) {
            options
                .setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CameraMetadata.CONTROL_AF_MODE_OFF
                )
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
        }
        control.setCaptureRequestOptions(options.build())
    }

    suspend fun start(
        newEncoder: TimeLapseEncoder,
        startSpeed: Int,
        night: NightExposure?
    ) = withContext(dispatcher) {
        speed = startSpeed
        paused = false
        frames = 0
        nextFrameNs = 0L
        nightExposureNs = night?.exposureNanos ?: 0L
        starTrails = if (style == TimeLapseStyle.STAR_TRAILS) StarTrails() else null
        hasHeld = false
        gyro?.start()
        applyNightExposure(night)
        encoder = newEncoder
    }

    /** Ends the recording and puts the camera back on auto exposure. */
    suspend fun stop(): TimeLapseResult = withContext(dispatcher) {
        val enc = encoder
        encoder = null
        gyro?.stop()
        enc?.let { writeHeld(it) }
        if (nightExposureNs > 0) applyNightExposure(null)
        nightExposureNs = 0L
        val trails = starTrails?.takeIf { it.frames > 0 }
        starTrails = null
        TimeLapseResult(videoOk = enc?.finish() ?: false, starTrails = trails)
    }

    fun release() {
        analysis.clearAnalyzer()
        gyro?.stop()
        executor.execute {
            encoder?.release()
            encoder = null
        }
        executor.shutdown()
    }

    private object Tokens {
        val STANDARD_SIZE = Size(1920, 1080)
        val NIGHT_SIZE = Size(3840, 2160)
        const val LONG_FRAME_MIN_AGE_PERCENT = 70
        const val MAX_EXPOSURE_NS = 16_000_000_000L
        const val NIGHT_MIN_AUTO_NS = 500_000_000L
        const val STAR_MIN_AUTO_NS = 4_000_000_000L
        const val FALLBACK_METER_NS = 66_000_000L
        const val FALLBACK_METER_ISO = 3200
        const val NIGHT_BOOST = 2.0
        const val AUTO_ISO = 400.0
        const val MIN_ISO = 50
        const val MAX_ISO = 3200
    }
}

internal const val NANOS_PER_SECOND = 1_000_000_000L
internal const val NANOS_PER_MILLI = 1_000_000L
