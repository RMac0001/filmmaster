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

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import com.google.jetpackcamera.core.camera.AudioStreamState
import com.google.jetpackcamera.core.camera.CameraSessionContext
import com.google.jetpackcamera.core.camera.FilmMasterVideo
import com.google.jetpackcamera.core.camera.InternalCameraApi
import com.google.jetpackcamera.core.camera.InitialRecordingSettings
import com.google.jetpackcamera.core.camera.OnVideoRecordEvent
import com.google.jetpackcamera.core.camera.VideoCaptureControlEvent
import com.google.jetpackcamera.core.camera.VideoRecordingState
import com.google.jetpackcamera.core.common.FilePathGenerator
import com.google.jetpackcamera.model.TimeLapseStyle
import com.google.jetpackcamera.model.SaveLocation
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

private const val TAG = "TimeLapse"

/** Runs Time Lapse recordings for the session's video events, in place of CameraX's Recorder. */
context(CameraSessionContext)
@InternalCameraApi
internal suspend fun processTimeLapseControlEvents(recorder: TimeLapseRecorder): Unit =
    coroutineScope {
        TimeLapse.setStatus(TimeLapse.idleStatus(recorder.style))
        try {
            for (event in videoCaptureControlEvents) {
                if (event is VideoCaptureControlEvent.StartRecordingEvent) {
                    runTimeLapseRecording(recorder, event)
                }
            }
        } finally {
            TimeLapse.setStatus(null)
            recorder.release()
        }
    }

context(CameraSessionContext)
@InternalCameraApi
private suspend fun runTimeLapseRecording(
    recorder: TimeLapseRecorder,
    event: VideoCaptureControlEvent.StartRecordingEvent
): Unit = coroutineScope {
    val settings = transientSettings.filterNotNull().first()
    currentCameraState.update { old ->
        old.copy(
            videoRecordingState = VideoRecordingState.Starting(
                InitialRecordingSettings(
                    isAudioEnabled = false,
                    lensFacing = settings.primaryLensFacing,
                    zoomRatios = settings.zoomRatios
                )
            )
        )
    }
    val output = try {
        TimeLapseOutput.open(context, filePathGenerator, event.saveLocation)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to open the time lapse file", e)
        currentCameraState.update { old ->
            old.copy(videoRecordingState = VideoRecordingState.Inactive())
        }
        event.onVideoRecord(OnVideoRecordEvent.OnVideoRecordError(e))
        return@coroutineScope
    }

    val style = recorder.style
    val chosenSpeed = TimeLapse.speed
    val night = if (style == TimeLapseStyle.STANDARD) {
        null
    } else {
        recorder.meterNight(TimeLapse.shutterMillis)
    }
    recorder.start(
        TimeLapseEncoder(
            output = output.fileDescriptor,
            location = event.location,
            hevc = FilmMasterVideo.hevc,
            highBitrate = FilmMasterVideo.highBitrate
        ),
        TimeLapse.speedAt(chosenSpeed, 0),
        night
    )
    val startNs = SystemClock.elapsedRealtimeNanos()
    var pausedTotalNs = 0L
    var pausedAtNs: Long? = null
    fun elapsedNs(): Long =
        (pausedAtNs ?: SystemClock.elapsedRealtimeNanos()) - startNs - pausedTotalNs

    val durationLimitReached = CompletableDeferred<Unit>()
    val ticker = launch {
        while (isActive) {
            val elapsedNs = elapsedNs()
            val elapsedMillis = elapsedNs / NANOS_PER_MILLI
            val speedNow = TimeLapse.speedAt(chosenSpeed, elapsedMillis)
            recorder.speed = speedNow
            val state = if (pausedAtNs != null) {
                VideoRecordingState.Active.Paused(
                    maxDurationMillis = event.maxVideoDuration,
                    audioStreamState = AudioStreamState.Disabled,
                    elapsedTimeNanos = elapsedNs
                )
            } else {
                VideoRecordingState.Active.Recording(
                    maxDurationMillis = event.maxVideoDuration,
                    audioStreamState = AudioStreamState.Disabled,
                    elapsedTimeNanos = elapsedNs
                )
            }
            currentCameraState.update { old -> old.copy(videoRecordingState = state) }
            TimeLapse.setStatus(
                TimeLapseStatus(
                    style = style,
                    speed = chosenSpeed,
                    shutterMillis = TimeLapse.shutterMillis,
                    recording = true,
                    currentSpeed = speedNow,
                    currentShutterMillis = night?.shutterMillis ?: 0,
                    currentIso = night?.iso ?: 0,
                    recordedMillis = elapsedMillis,
                    clipMillis = recorder.frames * MILLIS_PER_SECOND / TIME_LAPSE_OUTPUT_FPS
                )
            )
            if (event.maxVideoDuration > 0 && elapsedMillis >= event.maxVideoDuration) {
                durationLimitReached.complete(Unit)
            }
            delay(STATUS_INTERVAL_MS)
        }
    }

    try {
        while (true) {
            val next = select {
                videoCaptureControlEvents.onReceive { it }
                durationLimitReached.onAwait { VideoCaptureControlEvent.StopRecordingEvent }
            }
            when (next) {
                VideoCaptureControlEvent.StopRecordingEvent -> break
                VideoCaptureControlEvent.PauseRecordingEvent -> if (pausedAtNs == null) {
                    pausedAtNs = SystemClock.elapsedRealtimeNanos()
                    recorder.paused = true
                }

                VideoCaptureControlEvent.ResumeRecordingEvent -> pausedAtNs?.let { pausedAt ->
                    pausedTotalNs += SystemClock.elapsedRealtimeNanos() - pausedAt
                    pausedAtNs = null
                    recorder.paused = false
                }

                is VideoCaptureControlEvent.StartRecordingEvent ->
                    Log.w(TAG, "A time lapse is already recording; extra start ignored")
            }
        }
    } finally {
        ticker.cancel()
        withContext(NonCancellable) {
            val result = recorder.stop()
            val ok = result.videoOk
            output.finish(context, ok)
            result.starTrails?.let { trails ->
                try {
                    saveStarTrailsStill(context, filePathGenerator, trails)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to save the star trails still", e)
                }
            }
            val finalNs = elapsedNs()
            currentCameraState.update { old ->
                old.copy(videoRecordingState = VideoRecordingState.Inactive(finalNs))
            }
            TimeLapse.setStatus(TimeLapse.idleStatus(style))
            Log.d(TAG, "Time lapse ended: ok=$ok, ${recorder.frames} frames")
            event.onVideoRecord(
                if (ok) {
                    OnVideoRecordEvent.OnVideoRecorded(output.uri)
                } else {
                    OnVideoRecordEvent.OnVideoRecordError(
                        RuntimeException("The time lapse could not be saved")
                    )
                }
            )
        }
    }
}

private const val STATUS_INTERVAL_MS = 200L
private const val MILLIS_PER_SECOND = 1_000L

/** Saves the final Star Trails blend as a JPEG next to the photos. */
private fun saveStarTrailsStill(
    context: Context,
    filePathGenerator: FilePathGenerator,
    trails: StarTrails
) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(
            MediaStore.Images.Media.DISPLAY_NAME,
            filePathGenerator.generateImageFilename(suffixText = "StarTrails")
        )
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, filePathGenerator.relativeImageOutputPath)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("MediaStore refused the star trails still")
    try {
        resolver.openOutputStream(uri)?.use { trails.writeJpeg(it) }
            ?: error("Could not open $uri")
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
            null,
            null
        )
        Log.d(TAG, "Star trails still saved from ${trails.frames} frames")
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
}

/** Where a time lapse is written: a pending MediaStore video, an app-given URI or a cache file. */
private class TimeLapseOutput(
    val uri: Uri,
    private val pfd: ParcelFileDescriptor,
    private val kind: Kind
) {
    enum class Kind { MEDIA_STORE, EXPLICIT, FILE }

    val fileDescriptor get() = pfd.fileDescriptor

    fun finish(context: Context, ok: Boolean) {
        try {
            pfd.close()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to close the time lapse file", e)
        }
        when (kind) {
            Kind.MEDIA_STORE -> if (ok) {
                context.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                    null,
                    null
                )
            } else {
                context.contentResolver.delete(uri, null, null)
            }

            Kind.FILE -> if (!ok) uri.path?.let { File(it).delete() }
            Kind.EXPLICIT -> {}
        }
    }

    companion object {
        fun open(
            context: Context,
            filePathGenerator: FilePathGenerator,
            saveLocation: SaveLocation
        ): TimeLapseOutput = when (saveLocation) {
            is SaveLocation.Default -> {
                val values = ContentValues().apply {
                    put(
                        MediaStore.Video.Media.DISPLAY_NAME,
                        filePathGenerator.generateVideoFilename(suffixText = "TimeLapse")
                    )
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        filePathGenerator.relativeVideoOutputPath
                    )
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore refused the time lapse file")
                val pfd = resolver.openFileDescriptor(uri, "rw")
                    ?: error("Could not open $uri")
                TimeLapseOutput(uri, pfd, Kind.MEDIA_STORE)
            }

            is SaveLocation.Explicit -> {
                val pfd = context.contentResolver.openFileDescriptor(saveLocation.locationUri, "rw")
                    ?: error("Could not open ${saveLocation.locationUri}")
                TimeLapseOutput(saveLocation.locationUri, pfd, Kind.EXPLICIT)
            }

            is SaveLocation.Cache -> {
                val dir = saveLocation.cacheDir?.path?.let(::File) ?: context.cacheDir
                val file = File.createTempFile("JCA_VID_CAPTURE_TEMP_", ".mp4", dir)
                val pfd = ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                )
                TimeLapseOutput(Uri.fromFile(file), pfd, Kind.FILE)
            }
        }
    }
}
