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
package com.google.jetpackcamera.core.camera.edit

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** FilmMaster: Eye Contact's settings: turns the eyes in a video towards the lens. */
data class EyeContact(
    /** Where the eyes read as looking when they look at [EyeAim]. */
    val from: Gaze,
    /** The head's own usual tilt, which is not a reason to hold back. */
    val headUp: Float,
    val aim: EyeAim,
    /** How much of the way to turn them. */
    val strength: Float = DEFAULT_STRENGTH,
    /** Degrees to add, up and towards the right of the picture. */
    val trim: Gaze = Gaze(if (aim == EyeAim.USUAL) SCREEN_BELOW_LENS else 0f, 0f)
) {
    /** The reading of eyes that look into the lens. */
    internal val lens get() = from + trim

    companion object {
        /** Starts gentle. */
        const val DEFAULT_STRENGTH = 0.6f

        /** A phone's screen as seen from arm's length. */
        const val SCREEN_BELOW_LENS = 8f
        const val MAX_TRIM_UP = 15f
        const val MAX_TRIM_RIGHT = 10f
    }
}

enum class EyeAim {
    /** Where the person mostly looks, taken to be the screen just below the lens. */
    USUAL,

    /** A moment picked by hand in which the person looks into the lens. */
    LENS
}

/** FilmMaster: finds out where the person in a video looks. */
object EyeContacts {
    /** By where they mostly look over all of [video]; null if too few frames show open eyes. */
    suspend fun usual(
        context: Context,
        video: Uri,
        millis: Long,
        onProgress: (Float) -> Unit
    ): EyeContact? {
        fun times(count: Int) = List(count) { millis * (2 * it + 1) / (2 * count) }
        // Key frames are quick to read, and a recording has about one a second.
        return read(context, video, times(KEY_LOOKS), EyeAim.USUAL, keyFrames = true, onProgress)
            ?: read(context, video, times(EXACT_LOOKS), EyeAim.USUAL, keyFrames = false, onProgress)
    }

    /** By the moment [at], in which they look into the lens; null if no open eyes are found. */
    suspend fun lookingAtLens(context: Context, video: Uri, at: Long): EyeContact? =
        read(context, video, listOf(at, at + 40, at + 80), EyeAim.LENS, keyFrames = false) {}

    private suspend fun read(
        context: Context,
        video: Uri,
        times: List<Long>,
        aim: EyeAim,
        keyFrames: Boolean,
        onProgress: (Float) -> Unit
    ): EyeContact? = withContext(Dispatchers.Default) {
        val reader = MediaMetadataRetriever()
        val finder = FaceFinder(context)
        try {
            reader.setDataSource(context, video)
            val found = times.mapIndexedNotNull { i, time ->
                ensureActive()
                onProgress(i.toFloat() / times.size)
                val picture = reader.getScaledFrameAtTime(
                    time * 1000,
                    if (keyFrames) {
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    } else {
                        MediaMetadataRetriever.OPTION_CLOSEST
                    },
                    LOOK_SIDE,
                    LOOK_SIDE
                ) ?: return@mapIndexedNotNull null
                finder.forget()
                val face = finder.find(BitmapFaceView(picture))
                picture.recycle()
                face?.takeIf { minOf(it.eye(0).open, it.eye(1).open) >= OPEN }
                    ?.let { mesh -> mesh.gaze?.let { it to mesh.head.up } }
            }
            if (found.size < minOf(LEAST_LOOKS, times.size)) return@withContext null
            fun middle(of: (Pair<Gaze, Float>) -> Float) = found.map(of).sorted()[found.size / 2]
            EyeContact(
                Gaze(middle { it.first.up }, middle { it.first.right }),
                middle { it.second },
                aim
            )
        } finally {
            finder.close()
            reader.release()
        }
    }

    private const val KEY_LOOKS = 16
    private const val EXACT_LOOKS = 8
    private const val LEAST_LOOKS = 3
    private const val LOOK_SIDE = 1280
    private const val OPEN = 0.18f
}
