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

import android.location.Location
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import androidx.camera.core.ImageProxy
import java.io.FileDescriptor
import java.nio.ByteBuffer

private const val TAG = "TimeLapse"

/**
 * Writes YUV camera frames to an MP4 at [TIME_LAPSE_OUTPUT_FPS], one frame per call to [encode],
 * with no sound. The encoder is made at the first frame, sized to it. Not thread safe: call
 * everything from one thread.
 */
internal class TimeLapseEncoder(
    private val output: FileDescriptor,
    private val location: Location?,
    private val hevc: Boolean,
    private val highBitrate: Boolean,
    // FilmMaster: Motion Photos writes its short clip at its own rate.
    private val outputFps: Int = TIME_LAPSE_OUTPUT_FPS,
    private val bitrateOverride: Int? = null
) {
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var track = -1
    private var muxerStarted = false
    private val info = MediaCodec.BufferInfo()

    /** Frames handed to the encoder so far. */
    var frames: Long = 0
        private set

    fun encode(image: ImageProxy) =
        encode(image.width, image.height, image.imageInfo.rotationDegrees) { copyYuv(image, it) }

    /** Encodes one frame that [fill] writes into the encoder's YUV input image. */
    fun encode(width: Int, height: Int, rotationDegrees: Int, fill: (Image) -> Unit) {
        val c = codec ?: start(width, height, rotationDegrees)
        val index = c.dequeueInputBuffer(Tokens.INPUT_TIMEOUT_US)
        if (index < 0) {
            Log.w(TAG, "Encoder busy; frame dropped")
            drain(endOfStream = false)
            return
        }
        val size = c.getInputBuffer(index)?.capacity() ?: 0
        val input = c.getInputImage(index)
        if (input == null) {
            c.queueInputBuffer(index, 0, 0, ptsUs(), 0)
            return
        }
        fill(input)
        c.queueInputBuffer(index, 0, size, ptsUs(), 0)
        frames++
        drain(endOfStream = false)
    }

    /** Ends the file. Returns false if no frame was written or the file couldn't be finished. */
    fun finish(): Boolean {
        val c = codec ?: return false
        var ok = frames > 0
        try {
            val index = c.dequeueInputBuffer(Tokens.EOS_TIMEOUT_US)
            if (index >= 0) {
                c.queueInputBuffer(index, 0, 0, ptsUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(endOfStream = true)
            } else {
                Log.w(TAG, "No input buffer for end of stream")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to end the time lapse", e)
            ok = false
        }
        ok = ok && muxerStarted
        release()
        return ok
    }

    fun release() {
        try {
            codec?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Encoder stop failed", e)
        }
        codec?.release()
        codec = null
        try {
            if (muxerStarted) muxer?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Muxer stop failed", e)
        }
        muxerStarted = false
        muxer?.release()
        muxer = null
    }

    private fun ptsUs(): Long = frames * 1_000_000L / outputFps

    private fun start(frameWidth: Int, frameHeight: Int, rotation: Int): MediaCodec {
        // Encoders want even sizes.
        val width = frameWidth and 1.inv()
        val height = frameHeight and 1.inv()
        // Scaled from the 1080p rate by frame size, so 4K gets about four times as much.
        val pixels = width.toLong() * height
        val baseRate = if (highBitrate) Tokens.HIGH_BITRATE else Tokens.BITRATE
        val bitrate = bitrateOverride ?: (baseRate * pixels / Tokens.PIXELS_1080P)
            .coerceIn(baseRate.toLong(), Tokens.MAX_BITRATE).toInt()
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, outputFps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val c = MediaCodec.createEncoderByType(mime)
        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()
        muxer = MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
            setOrientationHint(rotation)
            location?.let { setLocation(it.latitude.toFloat(), it.longitude.toFloat()) }
        }
        codec = c
        Log.d(TAG, "Encoding $mime ${width}x$height at $bitrate b/s, rotation $rotation")
        return c
    }

    private fun drain(endOfStream: Boolean) {
        val c = codec ?: return
        val m = muxer ?: return
        val deadline = System.nanoTime() + Tokens.EOS_DRAIN_TIMEOUT_NS
        while (true) {
            val index = c.dequeueOutputBuffer(
                info,
                if (endOfStream) Tokens.OUTPUT_TIMEOUT_US else 0
            )
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || System.nanoTime() > deadline) return
                }

                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = m.addTrack(c.outputFormat)
                    m.start()
                    muxerStarted = true
                }

                index >= 0 -> {
                    val data = c.getOutputBuffer(index)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (data != null && info.size > 0 && !isConfig && muxerStarted) {
                        data.position(info.offset)
                        data.limit(info.offset + info.size)
                        m.writeSampleData(track, data, info)
                    }
                    c.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private object Tokens {
        const val INPUT_TIMEOUT_US = 20_000L
        const val EOS_TIMEOUT_US = 200_000L
        const val OUTPUT_TIMEOUT_US = 50_000L
        const val EOS_DRAIN_TIMEOUT_NS = 3_000_000_000L
        const val BITRATE = 20_000_000
        const val HIGH_BITRATE = 40_000_000
        const val MAX_BITRATE = 120_000_000L
        const val PIXELS_1080P = 1920L * 1080
    }
}

/** Copies a YUV_420_888 frame into an encoder's input image, whatever the plane layouts. */
private fun copyYuv(src: ImageProxy, dst: Image) {
    val width = minOf(src.width, dst.width)
    val height = minOf(src.height, dst.height)
    for (plane in 0..2) {
        val s = src.planes[plane]
        val d = dst.planes[plane]
        copyPlane(
            src = s.buffer,
            srcRowStride = s.rowStride,
            srcPixelStride = s.pixelStride,
            dst = d.buffer,
            dstRowStride = d.rowStride,
            dstPixelStride = d.pixelStride,
            width = if (plane == 0) width else width / 2,
            height = if (plane == 0) height else height / 2
        )
    }
}

internal fun copyPlane(
    src: ByteBuffer,
    srcRowStride: Int,
    srcPixelStride: Int,
    dst: ByteBuffer,
    dstRowStride: Int,
    dstPixelStride: Int,
    width: Int,
    height: Int
) {
    if (srcPixelStride == 1 && dstPixelStride == 1) {
        val row = ByteArray(width)
        for (y in 0 until height) {
            src.position(y * srcRowStride)
            src.get(row, 0, width)
            dst.position(y * dstRowStride)
            dst.put(row, 0, width)
        }
        return
    }
    for (y in 0 until height) {
        val srcRow = y * srcRowStride
        val dstRow = y * dstRowStride
        for (x in 0 until width) {
            dst.put(dstRow + x * dstPixelStride, src.get(srcRow + x * srcPixelStride))
        }
    }
}
