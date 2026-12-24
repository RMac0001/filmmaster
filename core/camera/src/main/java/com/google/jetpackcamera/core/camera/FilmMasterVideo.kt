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
import androidx.camera.video.Recorder
import com.google.jetpackcamera.model.DynamicRange
import com.google.jetpackcamera.model.VideoQuality

/**
 * FilmMaster: video codec and bitrate from Settings > Camera Extras. Read each time the recorder
 * is built, so a change applies from the next camera session or mode switch.
 */
object FilmMasterVideo {
    @Volatile
    var hevc: Boolean = false

    @Volatile
    var highBitrate: Boolean = false

    /** Date/time stamp drawn into standard (not HDR) video. */
    @Volatile
    var timestamp: Boolean = false

    /** Android's noise suppression on the mic (see MicRouter). */
    @Volatile
    var voiceCleanup: Boolean = false

    /** Cut low wind rumble from the sound ([WindFilter]). */
    @Volatile
    var windFilter: Boolean = false

    private const val MBPS = 1_000_000

    @SuppressLint("RestrictedApi")
    internal fun applyTo(
        builder: Recorder.Builder,
        dynamicRange: DynamicRange,
        quality: VideoQuality
    ): Recorder.Builder = builder.apply {
        if (windFilter) setAudioProcessors(listOf(WindFilter()))
        // HDR video is always HEVC; the choice only matters for standard video.
        if (hevc && dynamicRange == DynamicRange.SDR) setVideoMimeType("video/hevc")
        if (highBitrate) {
            val mbps = when (quality) {
                VideoQuality.SD -> 12
                VideoQuality.HD -> 24
                VideoQuality.FHD -> 40
                VideoQuality.UHD -> 100
                VideoQuality.UNSPECIFIED -> 40
            }
            setTargetVideoEncodingBitRate(mbps * MBPS)
        }
    }
}
