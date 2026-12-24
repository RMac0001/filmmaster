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
package com.google.jetpackcamera.core.camera.portrait

import com.google.jetpackcamera.core.camera.rewrite
import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.jetpackcamera.core.camera.FilmMasterVideo
import com.google.jetpackcamera.core.camera.edit.VideoEdit
import com.google.jetpackcamera.core.camera.edit.VideoEdits
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "CinematicBlur"

/**
 * FilmMaster: Cinematic Blur's last step (Phase 8). The viewfinder shows the blur, but the video
 * is recorded sharp; once saved, the blur is worked into it and the sharp one is kept aside, so
 * the editor can change the blur. With the date stamp on, which has to stay sharp, the blur is
 * recorded into the video as before.
 */
object CinematicBlur {
    /** Whether the recording now running gets its blur afterwards. */
    @Volatile
    internal var recordsClean = false
        private set

    private val _working = MutableStateFlow(false)

    /** True while the blur is worked into a video. */
    val working: StateFlow<Boolean> = _working.asStateFlow()

    internal fun begin() {
        recordsClean = !FilmMasterVideo.timestamp
    }

    /** Works the blur into the gallery's [video], in place. If it fails the video stays sharp. */
    internal suspend fun finish(context: Context, video: Uri, settings: PortraitSettings) {
        val resolver = context.contentResolver
        _working.value = true
        val scratch = File.createTempFile("blur", ".mp4", context.cacheDir)
        try {
            val sharp = SharpOriginals.keep(resolver, video, settings) { file ->
                resolver.openInputStream(video)!!.use { from ->
                    file.outputStream().use { from.copyTo(it) }
                }
            } ?: return
            VideoEdits.render(context, Uri.fromFile(sharp), VideoEdit(blur = settings), scratch) {}
            check(scratch.length() > 0) { "Nothing was made" }
            resolver.rewrite(video, { sharp.inputStream() }) { out ->
                scratch.inputStream().use { it.copyTo(out) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't blur the video; it stays sharp", e)
        } finally {
            scratch.delete()
            _working.value = false
        }
    }
}
