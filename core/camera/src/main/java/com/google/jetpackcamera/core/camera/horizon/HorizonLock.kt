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
package com.google.jetpackcamera.core.camera.horizon

import android.content.ContentValues
import android.content.Context
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.video.VideoRecordEvent
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.jetpackcamera.core.common.FilePathGenerator
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val TAG = "HorizonLock"

private object HorizonTokens {
    /** The most tilt that is leveled; more than this is taken as meant. */
    const val MAX_DEGREES = 10.0

    /** Tilt is smoothed over about this long (Gaussian sigma), so the level doesn't twitch. */
    const val SMOOTHING_US = 150_000.0
    const val GRID_STEP_US = 33_333L
    const val NANOS_PER_MICRO = 1_000L

    /** The zoom is set from this share of the video's tilts, so a rare jolt doesn't zoom it all. */
    const val ZOOM_PERCENTILE = 0.95
}

/**
 * FilmMaster: Horizon Lock (Video, Camera Tools). While a video records, the gravity sensor
 * reports how far the phone is tipped; after it's saved, [makeLeveled] makes a copy in which each
 * frame is turned back level and zoomed just enough to hide the corners. The original is kept.
 */
object HorizonLock {
    private val _on = MutableStateFlow(false)

    /** The Camera Tools switch. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(value: Boolean) {
        _on.value = value
    }

    private val _working = MutableStateFlow(false)

    /** True while a leveled copy is being made. */
    val working: StateFlow<Boolean> = _working.asStateFlow()

    private val lock = Any()
    private var recording = false
    private var rotationDegrees = 0
    private val clock = ArrayList<Pair<Long, Long>>()
    private val samples = ArrayList<Pair<Long, Double>>()
    private var sensors: SensorManager? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            // How far the phone is turned clockwise from upright, in degrees; then against the
            // video's own up (a landscape video's up is the phone's side).
            val tilt = Math.toDegrees(atan2(-event.values[0].toDouble(), event.values[1].toDouble()))
            val relative = ((tilt + rotationDegrees + 540.0) % 360.0) - 180.0
            val now = SystemClock.elapsedRealtimeNanos()
            synchronized(lock) {
                if (recording) samples.add(now to relative)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** A recording starts with Horizon Lock on; [targetRotation] is the video's Surface rotation. */
    internal fun begin(context: Context, targetRotation: Int) {
        synchronized(lock) {
            recording = true
            rotationDegrees = when (targetRotation) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
            clock.clear()
            samples.clear()
        }
        val manager = context.getSystemService(SensorManager::class.java)
        val gravity = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        if (gravity != null) {
            manager.registerListener(listener, gravity, SensorManager.SENSOR_DELAY_GAME)
            sensors = manager
        }
    }

    internal fun onRecordEvent(event: VideoRecordEvent) {
        val now = SystemClock.elapsedRealtimeNanos()
        synchronized(lock) {
            if (!recording || event is VideoRecordEvent.Pause) return
            clock.add(now to event.recordingStats.recordedDurationNanos)
        }
    }

    /** Ends the recording's tilt readings: (video time in µs, tilt in degrees), or null. */
    internal fun finish(): List<Pair<Long, Double>>? {
        sensors?.unregisterListener(listener)
        sensors = null
        val (pairs, tilts) = synchronized(lock) {
            recording = false
            clock.toList() to samples.toList()
        }
        if (pairs.isEmpty() || tilts.isEmpty()) return null
        return tilts.mapNotNull { (wall, tilt) ->
            val (clockWall, clockVideo) = pairs.lastOrNull { it.first <= wall } ?: pairs.first()
            val videoNanos = clockVideo + (wall - clockWall)
            if (videoNanos < 0) null else videoNanos / HorizonTokens.NANOS_PER_MICRO to tilt
        }.takeIf { it.isNotEmpty() }
    }

    internal fun setWorking(value: Boolean) {
        _working.value = value
    }
}

/**
 * The leveling turn at each moment: tilts smoothed over time and held within
 * [HorizonTokens.MAX_DEGREES], and one zoom for the whole video that hides the corners.
 */
private class LevelPlan(tilts: List<Pair<Long, Double>>, durationUs: Long) {
    private val angles: DoubleArray
    val maxDegrees: Double

    init {
        val end = maxOf(durationUs, tilts.last().first)
        val steps = (end / HorizonTokens.GRID_STEP_US).toInt() + 1
        val sigma2 = 2.0 * HorizonTokens.SMOOTHING_US * HorizonTokens.SMOOTHING_US
        angles = DoubleArray(steps) { i ->
            val t = i * HorizonTokens.GRID_STEP_US
            var sumW = 0.0
            var sum = 0.0
            for ((time, tilt) in tilts) {
                val d = (time - t).toDouble()
                if (abs(d) > 3 * HorizonTokens.SMOOTHING_US) continue
                val w = exp(-d * d / sigma2)
                sumW += w
                sum += w * tilt
            }
            val a = if (sumW > 0) sum / sumW else tilts.minBy { abs(it.first - t) }.second
            a.coerceIn(-HorizonTokens.MAX_DEGREES, HorizonTokens.MAX_DEGREES)
        }
        val sorted = angles.map { abs(it) }.sorted()
        maxDegrees = sorted[((sorted.size - 1) * HorizonTokens.ZOOM_PERCENTILE).toInt()]
    }

    fun degreesAt(timeUs: Long): Double =
        angles[(timeUs / HorizonTokens.GRID_STEP_US).toInt().coerceIn(0, angles.size - 1)]
            .coerceIn(-maxDegrees, maxDegrees)
}

/**
 * FilmMaster: makes Horizon Lock's leveled copy of [source] from [tilts]. Returns the new video,
 * or null if anything fails (the original is always kept).
 */
@OptIn(UnstableApi::class)
internal suspend fun makeLeveled(
    context: Context,
    filePathGenerator: FilePathGenerator,
    source: Uri,
    tilts: List<Pair<Long, Double>>
): Uri? {
    val scratch = File(context.cacheDir, "horizonlock.mp4")
    val resolver = context.contentResolver
    var target: Uri? = null
    return try {
        val durationUs = android.media.MediaMetadataRetriever().run {
            try {
                setDataSource(context, source)
                (extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLong() ?: 0L) * 1_000L
            } finally {
                release()
            }
        }
        val plan = LevelPlan(tilts, durationUs)
        Log.d(TAG, "Leveling up to ${"%.1f".format(plan.maxDegrees)}° over ${tilts.size} readings")
        val level = object : MatrixTransformation {
            private val matrix = Matrix()
            private var aspect = 1f
            private var zoom = 1f

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                aspect = inputWidth.toFloat() / inputHeight
                val long = maxOf(aspect, 1f / aspect)
                val r = Math.toRadians(plan.maxDegrees)
                zoom = (cos(r) + long * sin(r)).toFloat()
                return Size(inputWidth, inputHeight)
            }

            override fun getMatrix(presentationTimeUs: Long): Matrix {
                // The phone tipped clockwise turns the scene counterclockwise in the frame;
                // turn it back clockwise (negative in Matrix's y-up NDC space). Rotation runs in
                // square pixel space: stretch x by the aspect, turn, then shrink it back.
                val degrees = plan.degreesAt(presentationTimeUs).toFloat()
                matrix.setScale(aspect, 1f)
                matrix.postRotate(-degrees)
                matrix.postScale(1f / aspect, 1f)
                matrix.postScale(zoom, zoom)
                return matrix
            }
        }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(source))
            .setEffects(Effects(emptyList(), listOf(level)))
            .build()
        scratch.delete()
        export(context, item, scratch)
        val values = ContentValues().apply {
            put(
                MediaStore.Video.Media.DISPLAY_NAME,
                filePathGenerator.generateVideoFilename(suffixText = "HorizonLock")
            )
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, filePathGenerator.relativeVideoOutputPath)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val newUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the leveled video")
        target = newUri
        resolver.openOutputStream(newUri)?.use { out ->
            scratch.inputStream().use { it.copyTo(out) }
        } ?: error("Could not open $newUri")
        resolver.update(
            newUri,
            ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
            null,
            null
        )
        newUri
    } catch (e: Exception) {
        Log.e(TAG, "Failed to level the video; the original is kept", e)
        target?.let { runCatching { resolver.delete(it, null, null) } }
        null
    } finally {
        scratch.delete()
    }
}

@OptIn(UnstableApi::class)
private suspend fun export(context: Context, item: EditedMediaItem, output: File) =
    withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            val transformer = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        continuation.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        result: ExportResult,
                        exception: ExportException
                    ) {
                        continuation.resumeWithException(exception)
                    }
                })
                .build()
            transformer.start(item, output.absolutePath)
            continuation.invokeOnCancellation { transformer.cancel() }
        }
    }
