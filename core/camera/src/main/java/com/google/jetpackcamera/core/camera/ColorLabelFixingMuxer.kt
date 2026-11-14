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
package com.google.jetpackcamera.core.camera

import android.annotation.SuppressLint
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import androidx.camera.video.internal.muxer.Media3MuxerImpl
import androidx.camera.video.internal.muxer.MediaMuxerImpl
import androidx.camera.video.internal.muxer.Muxer
import androidx.camera.video.internal.muxer.MuxerFactory
import java.nio.ByteBuffer

private const val TAG = "ColorLabelFixingMuxer"

/** Hidden MediaFormat value for the sRGB transfer function. */
private const val COLOR_TRANSFER_SRGB = 2

/**
 * FilmMaster: writes standard (non-HDR) video with a BT.709 colour label.
 *
 * On some Pixels the camera hands the encoder frames labelled with the sRGB transfer function,
 * and the encoder copies that label into the video. This wraps CameraX's own muxer and corrects
 * the label as the file is written: in the track's format (the MP4 colour box) and in the H.264
 * stream header. HDR video and anything not labelled sRGB passes through untouched.
 */
@SuppressLint("RestrictedApi")
internal class ColorLabelFixingMuxer(private val delegate: Muxer) : Muxer by delegate {
    private var avcTrackToFix = -1

    override fun addTrack(format: MediaFormat): Int {
        var isAvcToFix = false
        try {
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("video/") &&
                format.containsKey(MediaFormat.KEY_COLOR_TRANSFER) &&
                format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) == COLOR_TRANSFER_SRGB
            ) {
                format.setInteger(
                    MediaFormat.KEY_COLOR_TRANSFER,
                    MediaFormat.COLOR_TRANSFER_SDR_VIDEO
                )
                if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                    isAvcToFix = true
                    format.getByteBuffer("csd-0")?.let { csd ->
                        val bytes = ByteArray(csd.remaining())
                        csd.duplicate().get(bytes)
                        H264ColorLabel.relabelAnnexB(bytes)?.let { fixed ->
                            format.setByteBuffer("csd-0", ByteBuffer.wrap(fixed))
                        }
                    }
                }
                Log.d(TAG, "Relabelled $mime track from sRGB to BT.709")
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not relabel video track; leaving it as recorded", e)
        }
        return delegate.addTrack(format).also { if (isAvcToFix) avcTrackToFix = it }
    }

    override fun writeSampleData(
        trackIndex: Int,
        byteBuffer: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo
    ) {
        if (trackIndex == avcTrackToFix &&
            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
        ) {
            val fixed = relabelKeyFrame(byteBuffer, bufferInfo)
            if (fixed != null) {
                val info = MediaCodec.BufferInfo().apply {
                    set(0, fixed.size, bufferInfo.presentationTimeUs, bufferInfo.flags)
                }
                delegate.writeSampleData(trackIndex, ByteBuffer.wrap(fixed), info)
                return
            }
        }
        delegate.writeSampleData(trackIndex, byteBuffer, bufferInfo)
    }

    /** Only key frames that carry their own copy of the stream header need rewriting. */
    private fun relabelKeyFrame(buffer: ByteBuffer, info: MediaCodec.BufferInfo): ByteArray? =
        try {
            val head = ByteArray(minOf(info.size, 8))
            val view = buffer.duplicate()
            view.position(info.offset)
            view.get(head)
            val firstType = H264ColorLabel.firstNalType(head, 0, head.size)
            if (firstType != 7 && firstType != 9) {
                null
            } else {
                val bytes = ByteArray(info.size)
                val all = buffer.duplicate()
                all.position(info.offset)
                all.get(bytes)
                H264ColorLabel.relabelAnnexB(bytes)
            }
        } catch (e: RuntimeException) {
            null
        }

    companion object {
        /** Same choice of muxer as CameraX's default, wrapped with the colour label fix. */
        val FACTORY = MuxerFactory { outputFormat ->
            val muxer: Muxer = if (outputFormat == Muxer.MUXER_FORMAT_WEBM) {
                MediaMuxerImpl()
            } else {
                Media3MuxerImpl()
            }
            ColorLabelFixingMuxer(muxer)
        }
    }
}
