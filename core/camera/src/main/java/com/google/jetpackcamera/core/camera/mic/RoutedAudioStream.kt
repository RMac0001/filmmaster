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
package com.google.jetpackcamera.core.camera.mic

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioRecord
import android.util.Log
import androidx.camera.video.internal.audio.AudioStream
import androidx.camera.video.internal.audio.AudioStreamImpl

/**
 * FilmMaster: CameraX's own microphone stream, with [MicRouter] choosing which mic it records
 * from. The mic is chosen before recording starts, and can change while it records.
 */
@SuppressLint("RestrictedApi")
class RoutedAudioStream(
    private val delegate: AudioStreamImpl,
    context: Context
) : AudioStream by delegate {
    private var attached: AudioRecord? = null

    init {
        MicRouter.init(context)
    }

    override fun start() {
        // CameraX creates its AudioRecord before start(), and again after each stop().
        currentRecord()?.let {
            attached = it
            MicRouter.attach(it)
        }
        delegate.start()
    }

    override fun stop() {
        detach()
        delegate.stop()
    }

    override fun release() {
        detach()
        delegate.release()
    }

    private fun detach() {
        attached?.let { MicRouter.detach(it) }
        attached = null
    }

    private fun currentRecord(): AudioRecord? = try {
        RECORD_FIELD?.get(delegate) as? AudioRecord
    } catch (e: Exception) {
        Log.w(TAG, "Could not reach the recording's microphone; using the default mic", e)
        null
    }

    private companion object {
        const val TAG = "RoutedAudioStream"
        val RECORD_FIELD = try {
            AudioStreamImpl::class.java.getDeclaredField("mAudioRecord").apply {
                isAccessible = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "CameraX audio stream layout changed; mic choice disabled", e)
            null
        }
    }
}
