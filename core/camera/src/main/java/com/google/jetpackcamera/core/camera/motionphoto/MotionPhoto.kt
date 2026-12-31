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
package com.google.jetpackcamera.core.camera.motionphoto

import androidx.media3.common.util.UnstableApi
import androidx.annotation.OptIn
import com.google.jetpackcamera.core.camera.rewrite
import com.google.jetpackcamera.core.camera.writeNew
import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.Image
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.media3.muxer.MuxerUtil
import com.google.jetpackcamera.core.camera.looks.Upright
import com.google.jetpackcamera.core.camera.timelapse.TimeLapseEncoder
import com.google.jetpackcamera.core.common.mediaFilename
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.ArrayDeque
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * FilmMaster: Motion Photos and Top Shot (Phase 5).
 *
 * While Photo mode is open with the switch on, the camera screen hands viewfinder frames to
 * [offer]; the last [BEFORE_NS] of them are kept as JPEGs. A photo taken then marks its shutter
 * time ([shutter]); once [AFTER_NS] more has been kept, the frames around it are encoded to a
 * short MP4 and joined to the photo as a Google motion photo (Media3's muxer writes the XMP that
 * Google Photos reads). Top Shot looks at the same frames: if someone blinked in the photo and a
 * frame has every face with open eyes, that frame is saved as an extra photo.
 */
object MotionPhoto {
    private const val TAG = "MotionPhoto"
    private const val BEFORE_NS = 1_500_000_000L
    private const val AFTER_NS = 1_500_000_000L
    private const val FRAME_QUALITY = 88
    private const val EXTRA_QUALITY = 95
    private const val VIDEO_BITRATE = 8_000_000
    private const val MIN_FRAMES = 6
    private const val STALE_NS = 15_000_000_000L
    private const val MIN_FPS = 5
    private const val MAX_FPS = 30

    private class Frame(val timeNs: Long, val jpeg: ByteArray)

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FilmMasterMotionPhoto").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val scope = CoroutineScope(SupervisorJob() + worker.asCoroutineDispatcher())

    // Touched only on the worker thread.
    private val frames = ArrayDeque<Frame>()
    private var keepFromNs = Long.MAX_VALUE

    /** True while the camera screen is feeding frames. */
    @Volatile
    var feeding: Boolean = false
        set(value) {
            field = value
            if (!value) worker.execute { if (keepFromNs == Long.MAX_VALUE) frames.clear() }
        }

    /** A photo's shutter that is still collecting its after-frames, or 0. */
    @Volatile
    private var pendingShutterNs = 0L

    /** How the pending photo's viewfinder frames must be flipped and turned to stand upright. */
    @Volatile
    private var pendingTurn = Turn()

    /** Mirror first, then turn clockwise by [degrees]. */
    internal data class Turn(val mirror: Boolean = false, val degrees: Int = 0)

    /**
     * The viewfinder stays in portrait however the phone is held, and always mirrors the front
     * camera; the photo does neither.
     */
    private fun currentTurn(): Turn {
        val turn = Upright.shotRotation() - Upright.viewRotation
        val mirroredPhoto = Upright.viewMirrored && Upright.videoMirrored
        return Turn(
            mirror = Upright.viewMirrored && !mirroredPhoto,
            degrees = (((if (mirroredPhoto) -turn else turn) % 360) + 360) % 360
        )
    }

    /** Keeps one viewfinder frame; the bitmap is recycled. Call from any thread. */
    fun offer(frame: Bitmap) {
        val now = SystemClock.elapsedRealtimeNanos()
        worker.execute {
            val bytes = ByteArrayOutputStream(frame.byteCount / 10)
            frame.compress(Bitmap.CompressFormat.JPEG, FRAME_QUALITY, bytes)
            frame.recycle()
            frames.addLast(Frame(now, bytes.toByteArray()))
            // A photo that failed never lets go of its frames, so they are kept only so long.
            val kept = if (now - keepFromNs > STALE_NS) Long.MAX_VALUE else keepFromNs
            val oldest = minOf(now - BEFORE_NS, kept)
            while (frames.isNotEmpty() && frames.first().timeNs < oldest) frames.removeFirst()
        }
    }

    /**
     * Marks a photo's shutter press. Returns its time, or null when no motion is wanted: the
     * switch is off or another photo is still collecting (later burst shots, for instance).
     */
    internal fun shutter(): Long? {
        val now = SystemClock.elapsedRealtimeNanos()
        // A photo that failed without cancel() lets go after a while.
        if (pendingShutterNs != 0L && now - pendingShutterNs > STALE_NS) pendingShutterNs = 0L
        if (!feeding || pendingShutterNs != 0L) return null
        pendingTurn = currentTurn()
        pendingShutterNs = now
        worker.execute { keepFromNs = now - BEFORE_NS }
        return now
    }

    /** Lets go of a shutter mark whose photo failed. */
    internal fun cancel(shutterNs: Long) {
        if (pendingShutterNs != shutterNs) return
        pendingShutterNs = 0L
        worker.execute { keepFromNs = Long.MAX_VALUE }
    }

    /**
     * Once the after-frames are in, joins the clip to the JPEG at [uri] and runs Top Shot.
     * Returns at once; the work happens in the background. HEIF photos get no clip.
     */
    internal fun finishLater(resolver: ContentResolver, uri: Uri, shutterNs: Long) {
        val turn = pendingTurn
        scope.launch {
            val wait = shutterNs + AFTER_NS - SystemClock.elapsedRealtimeNanos()
            if (wait > 0) delay(wait / 1_000_000L)
            val clip = frames.filter { it.timeNs >= shutterNs - BEFORE_NS }
                .filter { it.timeNs <= shutterNs + AFTER_NS }
            pendingShutterNs = 0L
            keepFromNs = Long.MAX_VALUE
            if (clip.size < MIN_FRAMES) {
                Log.w(TAG, "Only ${clip.size} frames; no motion photo")
                return@launch
            }
            // The heavy part runs off the worker, so new frames keep being compressed.
            withContext(Dispatchers.IO) { finish(resolver, uri, clip, shutterNs, turn) }
        }
    }

    private suspend fun finish(
        resolver: ContentResolver,
        uri: Uri,
        clip: List<Frame>,
        shutterNs: Long,
        turn: Turn
    ) {
        try {
            if (resolver.getType(uri) == "image/jpeg") {
                writeMotionPhoto(resolver, uri, clip, shutterNs, turn)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Motion photo failed; the photo is kept as it was", e)
        }
        try {
            TopShot.check(
                resolver, uri, clip.map { it.jpeg }, shutterIndex(clip, shutterNs), turn
            )
        } catch (e: Exception) {
            Log.e(TAG, "Top Shot failed", e)
        }
    }

    private fun shutterIndex(clip: List<Frame>, shutterNs: Long): Int =
        clip.indices.minBy { kotlin.math.abs(clip[it].timeNs - shutterNs) }

    @OptIn(UnstableApi::class)
    private fun writeMotionPhoto(
        resolver: ContentResolver,
        uri: Uri,
        clip: List<Frame>,
        shutterNs: Long,
        turn: Turn
    ) {
        val dir = File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")
        val video = File.createTempFile("motion", ".mp4", dir)
        val still = File.createTempFile("still", ".jpg", dir)
        val joined = File.createTempFile("joined", ".jpg", dir)
        try {
            val span = (clip.last().timeNs - clip.first().timeNs).coerceAtLeast(1L)
            val fps = ((clip.size - 1) * 1e9 / span).roundToInt().coerceIn(MIN_FPS, MAX_FPS)
            RandomAccessFile(video, "rw").use { file ->
                val encoder = TimeLapseEncoder(
                    file.fd,
                    location = null,
                    hevc = false,
                    highBitrate = false,
                    outputFps = fps,
                    bitrateOverride = VIDEO_BITRATE
                )
                try {
                    for (frame in clip) {
                        val bitmap = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size)
                            ?: continue
                        encoder.encode(bitmap.width, bitmap.height, turn.degrees) {
                            fillYuv(bitmap, it, turn.mirror)
                        }
                        bitmap.recycle()
                    }
                    if (!encoder.finish()) error("Clip encoder wrote nothing")
                } finally {
                    encoder.release()
                }
            }
            resolver.openInputStream(uri)!!.use { input ->
                FileOutputStream(still).use { input.copyTo(it) }
            }
            val stillUs = (shutterNs - clip.first().timeNs) / 1_000L
            FileInputStream(still).use { image ->
                FileInputStream(video).use { clipIn ->
                    FileOutputStream(joined).use { out ->
                        MuxerUtil.createMotionPhotoFromJpegImageAndBmffVideo(
                            image, stillUs, clipIn, "video/mp4", out.channel
                        )
                    }
                }
            }
            resolver.rewrite(uri, { FileInputStream(still) }) { out ->
                FileInputStream(joined).use { it.copyTo(out) }
            }
            Log.d(TAG, "Motion photo: ${clip.size} frames at $fps fps, ${video.length()} bytes")
        } finally {
            video.delete()
            still.delete()
            joined.delete()
        }
    }

    /** Saves [photo] as a new photo in the camera folder, for Top Shot. */
    internal fun saveExtraPhoto(resolver: ContentResolver, photo: Bitmap): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, mediaFilename("topshot", ".jpg"))
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        resolver.writeNew(uri) {
            photo.compress(Bitmap.CompressFormat.JPEG, EXTRA_QUALITY, it)
        }
        return uri
    }
}

/** Writes an ARGB bitmap into an encoder's YUV 4:2:0 input image (BT.601, limited range). */
private fun fillYuv(bitmap: Bitmap, image: Image, mirror: Boolean) {
    val width = minOf(bitmap.width, image.width) and 1.inv()
    val height = minOf(bitmap.height, image.height) and 1.inv()
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val yPlane = image.planes[0]
    val uPlane = image.planes[1]
    val vPlane = image.planes[2]
    val yBuf = yPlane.buffer
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer
    val yRow = yPlane.rowStride
    val yPix = yPlane.pixelStride
    val uRow = uPlane.rowStride
    val uPix = uPlane.pixelStride
    val vRow = vPlane.rowStride
    val vPix = vPlane.pixelStride
    for (y in 0 until height) {
        val rowStart = y * bitmap.width
        for (x in 0 until width) {
            val c = pixels[rowStart + if (mirror) width - 1 - x else x]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            yBuf.put(y * yRow + x * yPix, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
            if (y and 1 == 0 && x and 1 == 0) {
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                uBuf.put((y / 2) * uRow + (x / 2) * uPix, u.coerceIn(0, 255).toByte())
                vBuf.put((y / 2) * vRow + (x / 2) * vPix, v.coerceIn(0, 255).toByte())
            }
        }
    }
}
