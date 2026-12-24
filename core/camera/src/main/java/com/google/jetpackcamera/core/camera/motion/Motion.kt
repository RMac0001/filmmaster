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
package com.google.jetpackcamera.core.camera.motion

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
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
import com.google.jetpackcamera.core.common.FilePathGenerator
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "Motion"

/** Motion mode's kinds of photo. */
enum class MotionStyle(
    internal val durationNanos: Long,
    internal val fileSuffix: String,
    /** The name in Camera Tools and on the badge. */
    val label: String,
    /** What to do, on the badge before the press. */
    val hint: String,
    /** Output size against the frames: above 1, frames are stacked onto a finer grid. */
    internal val scale: Float = 1f
) {
    /** Everything moving blurs; still things stay sharp. 3 s of frames. */
    LONG_EXPOSURE(3_000_000_000L, "LongExposure", "Long Exposure", "Hold still for 3 s"),

    /** FilmMaster: a virtual ND filter; 8 s of frames for silky water and empty streets. */
    ND_FILTER(8_000_000_000L, "NdFilter", "ND Filter", "Hold still or use a stand for 8 s"),

    /** The subject stays sharp; the background streaks. 1 s of frames. */
    ACTION_PAN(1_000_000_000L, "ActionPan", "Action Pan", "Follow a moving subject"),

    /**
     * FilmMaster: about 24 MP from half a second of 12 MP frames. Each frame lands on a 1.42x
     * grid at its own sub-pixel shift (hand shake supplies the shifts), which recovers some
     * detail and averages away noise.
     */
    HIGH_RES(600_000_000L, "HighRes", "High Res", "Hold still · 24 MP", 1.42f),

    /**
     * FilmMaster: Astro. About a minute of 4 s exposures, focused at infinity, lined up and
     * averaged: stars and the Milky Way without the noise of one long, high-ISO shot.
     */
    ASTRO(60_000_000_000L, "Astro", "Astro", "Use a tripod or prop the phone · about 1 min")
}

/** What Motion mode is doing, for the badge on the viewfinder. */
data class MotionStatus(
    val capturing: Boolean = false,
    val processing: Boolean = false,
    val secondsLeft: Int = 0
)

/**
 * Shared Motion mode state: the session's frame stream while Motion mode is open, and its status.
 * A photo taken in Motion mode comes here instead of the photo stream ([takeLongExposure]).
 */
object Motion {
    private val _status = MutableStateFlow<MotionStatus?>(null)

    /** Null outside Motion mode. */
    val status: StateFlow<MotionStatus?> = _status.asStateFlow()

    private val _style = MutableStateFlow(MotionStyle.LONG_EXPOSURE)

    /** The chosen style; starts on Long Exposure each time the app opens. */
    val style: StateFlow<MotionStyle> = _style.asStateFlow()

    fun selectStyle(style: MotionStyle) {
        _style.value = style
    }

    @Volatile
    private var recorder: MotionRecorder? = null

    internal fun attach(motionRecorder: MotionRecorder) {
        recorder = motionRecorder
        _status.value = MotionStatus()
    }

    internal fun detach(motionRecorder: MotionRecorder) {
        if (recorder === motionRecorder) {
            recorder = null
            _status.value = null
        }
    }

    internal fun setStatus(status: MotionStatus) {
        if (recorder != null) _status.value = status
    }

    /**
     * Takes a photo in the chosen [style] and saves it to the gallery. Returns its URI.
     * [onCaptureStarted] runs as the frames start.
     */
    internal suspend fun takePhoto(
        contentResolver: ContentResolver,
        filePathGenerator: FilePathGenerator,
        onCaptureStarted: () -> Unit
    ): Uri {
        val active = recorder ?: error("Motion mode isn't ready")
        val chosen = _style.value
        onCaptureStarted()
        try {
            val timeoutMillis = chosen.durationNanos / NANOS_PER_MILLI + Tokens.SLACK_MILLIS +
                if (chosen == MotionStyle.ASTRO) Tokens.ASTRO_SLACK_MILLIS else 0L
            val result = withTimeout(timeoutMillis) {
                active.collect(
                    chosen.durationNanos,
                    chosen == MotionStyle.ACTION_PAN,
                    chosen.scale,
                    astro = chosen == MotionStyle.ASTRO
                )
            }
            Log.d(TAG, "${chosen.fileSuffix} from ${result.frames} frames")
            return withContext(Dispatchers.Default) {
                val upright = if (result.rotationDegrees == 0) {
                    result.bitmap
                } else {
                    Bitmap.createBitmap(
                        result.bitmap, 0, 0, result.bitmap.width, result.bitmap.height,
                        Matrix().apply { postRotate(result.rotationDegrees.toFloat()) },
                        true
                    ).also { result.bitmap.recycle() }
                }
                try {
                    save(contentResolver, filePathGenerator, chosen.fileSuffix) { out ->
                        upright.compress(Bitmap.CompressFormat.JPEG, Tokens.JPEG_QUALITY, out)
                    }
                } finally {
                    upright.recycle()
                }
            }
        } finally {
            active.cancel()
            setStatus(MotionStatus())
        }
    }

    private fun save(
        resolver: ContentResolver,
        filePathGenerator: FilePathGenerator,
        suffix: String,
        write: (java.io.OutputStream) -> Unit
    ): Uri {
        val values = ContentValues().apply {
            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                filePathGenerator.generateImageFilename(suffixText = suffix)
            )
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, filePathGenerator.relativeImageOutputPath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the Motion photo")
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

    private object Tokens {
        const val SLACK_MILLIS = 5_000L
        const val ASTRO_SLACK_MILLIS = 15_000L
        const val JPEG_QUALITY = 95
    }
}

private const val NANOS_PER_MILLI = 1_000_000L
private const val NANOS_PER_SECOND = 1_000_000_000L

/** A finished Long Exposure, sideways as the sensor sees it. */
internal class LongExposureResult(val bitmap: Bitmap, val rotationDegrees: Int, val frames: Int)

/**
 * Motion mode's frame stream (12 MP YUV) and the stack being filled from it. Frames are added on
 * one thread, which also owns the GPU context the stacking runs in.
 */
internal class MotionRecorder {
    val analysis: ImageAnalysis = ImageAnalysis.Builder()
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        FRAME_SIZE,
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()
        )
        .build()

    private val executor = Executors.newSingleThreadExecutor()

    // Touched only on [executor], apart from being set and cleared.
    @Volatile
    private var job: Job? = null

    // Used only on [executor]: the GPU context, made when first needed, and the capture whose
    // stack holds GPU memory.
    private var gl: Gl? = null
    private var live: Job? = null

    private class Job(
        val durationNanos: Long,
        val actionPan: Boolean,
        val scale: Float,
        val astro: Boolean
    ) {
        val done = CompletableDeferred<LongExposureResult>()
        // Astro: frames still exposed the old way, before the long exposure took hold.
        var skip = if (astro) ASTRO_SKIP_FRAMES else 0
        var startNanos = 0L
        var stack: LongExposure? = null
    }

    init {
        analysis.setAnalyzer(executor) { image -> image.use(::onFrame) }
    }

    private fun onFrame(image: ImageProxy) {
        val current = job
        // A cancelled capture leaves its GPU memory behind; free it.
        live?.takeIf { it !== current }?.let(::drop)
        if (current == null) return
        live = current
        if (current.skip > 0) {
            current.skip--
            return
        }
        try {
            val timestamp = image.imageInfo.timestamp
            val frames = current.stack
                ?: LongExposure(gl ?: Gl().also { gl = it }, current.actionPan, current.scale)
                    .also { current.stack = it }
            if (current.startNanos == 0L) current.startNanos = timestamp
            frames.add(image)
            // Finding Action Pan's subject takes a moment; the time starts after it.
            if (current.actionPan && frames.frames == 1) {
                current.startNanos = 0L
                return
            }
            val elapsed = timestamp - current.startNanos
            if (elapsed < current.durationNanos) {
                val left =
                    (current.durationNanos - elapsed + NANOS_PER_SECOND - 1) / NANOS_PER_SECOND
                Motion.setStatus(MotionStatus(capturing = true, secondsLeft = left.toInt()))
                return
            }
            job = null
            current.stack = null
            live = null
            if (current.astro) clearExposure()
            Motion.setStatus(MotionStatus(processing = true))
            val bitmap = frames.finish()
            current.done.complete(
                LongExposureResult(bitmap, frames.rotationDegrees, frames.frames)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Long exposure failed", e)
            if (current.astro) clearExposure()
            job = null
            drop(current)
            current.done.completeExceptionally(e)
        }
    }

    private fun drop(capture: Job) {
        capture.stack?.release()
        capture.stack = null
        if (live === capture) live = null
    }

    /** Stacks [durationNanos] of frames, lined up on the subject for [actionPan]. */
    suspend fun collect(
        durationNanos: Long,
        actionPan: Boolean,
        scale: Float = 1f,
        astro: Boolean = false
    ): LongExposureResult {
        val next = Job(durationNanos, actionPan, scale, astro)
        if (astro) applyAstroExposure()
        job = next
        Motion.setStatus(
            MotionStatus(capturing = true, secondsLeft = (durationNanos / NANOS_PER_SECOND).toInt())
        )
        return next.done.await()
    }

    fun cancel() {
        if (job?.astro == true) clearExposure()
        job = null
    }

    // FilmMaster: Astro sets its long exposure on the camera this stream is bound to.
    private var camera: Camera? = null
    private var captureResults: StateFlow<TotalCaptureResult?>? = null

    fun attach(boundCamera: Camera, results: StateFlow<TotalCaptureResult?>) {
        camera = boundCamera
        captureResults = results
    }

    /**
     * 4 s (or the sensor's longest) at an ISO worked out from what auto exposure uses now, two
     * stops brighter, kept between [ASTRO_MIN_ISO] and [ASTRO_MAX_ISO]; focus at infinity.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyAstroExposure() {
        val cam = camera ?: return
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val maxNs = info.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE
        )?.upper ?: ASTRO_EXPOSURE_NS
        val shutterNs = minOf(ASTRO_EXPOSURE_NS, maxNs)
        val isoRange = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val result = captureResults?.value
        val meteredNs = result?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: ASTRO_FALLBACK_NS
        val meteredIso = result?.get(CaptureResult.SENSOR_SENSITIVITY) ?: ASTRO_MAX_ISO
        val isoSeconds = meteredNs.toDouble() / NANOS_PER_SECOND * meteredIso * ASTRO_BOOST
        val iso = (isoSeconds * NANOS_PER_SECOND / shutterNs).toInt()
            .coerceIn(
                maxOf(ASTRO_MIN_ISO, isoRange?.lower ?: 0),
                minOf(ASTRO_MAX_ISO, isoRange?.upper ?: ASTRO_MAX_ISO)
            )
        Log.d(TAG, "Astro: ${shutterNs / NANOS_PER_MILLI} ms ISO $iso")
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shutterNs)
            .setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, shutterNs)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
            .build()
        Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(options)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun clearExposure() {
        val cam = camera ?: return
        // Motion mode has no other Camera2 options of its own.
        Camera2CameraControl.from(cam.cameraControl).clearCaptureRequestOptions()
    }

    fun release() {
        job = null
        analysis.clearAnalyzer()
        executor.execute {
            live?.let(::drop)
            gl?.release()
            gl = null
        }
        executor.shutdown()
    }

    private companion object {
        val FRAME_SIZE = Size(4032, 3024)
        const val ASTRO_SKIP_FRAMES = 2
        const val ASTRO_EXPOSURE_NS = 4_000_000_000L
        const val ASTRO_FALLBACK_NS = 66_000_000L
        const val ASTRO_BOOST = 4.0
        const val ASTRO_MIN_ISO = 400
        const val ASTRO_MAX_ISO = 3200
    }
}
