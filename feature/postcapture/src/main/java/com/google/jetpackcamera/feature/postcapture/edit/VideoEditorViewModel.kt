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
package com.google.jetpackcamera.feature.postcapture.edit

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.google.jetpackcamera.core.camera.edit.CropRect
import com.google.jetpackcamera.core.camera.edit.EyeAim
import com.google.jetpackcamera.core.camera.edit.EyeContacts
import com.google.jetpackcamera.core.camera.edit.VideoEdit
import com.google.jetpackcamera.core.camera.edit.VideoEdits
import com.google.jetpackcamera.core.camera.edit.VideoFacts
import com.google.jetpackcamera.core.camera.edit.videoEditPreview
import com.google.jetpackcamera.core.camera.looks.FilterParams
import com.google.jetpackcamera.core.camera.looks.PhotoFilter
import com.google.jetpackcamera.core.camera.portrait.SharpOriginals
import com.google.jetpackcamera.settings.keep.SettingsToKeepStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "VideoEditor"
private const val STRIP_PICTURES = 8

/** The shortest a video can be cut to. */
internal const val SHORTEST_MILLIS = 500L

internal enum class VideoEditTool(val label: String) {
    TRIM("Trim"),
    SLOW("Slow Motion"),
    CROP("Crop"),
    ADJUST("Adjust"),
    FILTERS("Filters"),
    TEXTURE("Texture"),
    BLUR("Blur"),
    EYES("Eye Contact")
}

/** FilmMaster: how the video editor stands. */
internal data class VideoEditorState(
    val video: Uri,
    /** Null until the video is open. */
    val facts: VideoFacts? = null,
    val player: Player? = null,
    /** The preview's own size, once it has started. */
    val preview: IntSize? = null,
    val strip: List<Bitmap> = emptyList(),
    val edit: VideoEdit = VideoEdit(),
    /** What the edits are made on: the video, or a Cinematic Blur video before its blur. */
    val source: Uri = video,
    /** The edit it opened with: nothing, or a Cinematic Blur video's own blur. */
    val opening: VideoEdit = VideoEdit(),
    val tool: VideoEditTool = VideoEditTool.TRIM,
    val comparing: Boolean = false,
    val playing: Boolean = false,
    val position: Long = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** 0 to 1 while finding out where the person looks. */
    val finding: Float? = null,
    /** 0 to 1 while saving. */
    val saving: Float? = null,
    val message: String? = null
) {
    /** What the preview shows: the whole picture while it is being cropped. */
    val previewed: VideoEdit
        get() = when {
            comparing -> opening
            tool == VideoEditTool.CROP ->
                edit.copy(geometry = edit.geometry.copy(crop = CropRect.FULL))
            else -> edit
        }
}

/** FilmMaster: Phase 7, the video editor over the viewer. */
@OptIn(UnstableApi::class)
@HiltViewModel
internal class VideoEditorViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    settings: SettingsToKeepStore
) : ViewModel() {
    private val _state = MutableStateFlow<VideoEditorState?>(null)

    /** Null while the editor is closed. */
    val state: StateFlow<VideoEditorState?> = _state.asStateFlow()

    val myFilters: StateFlow<List<PhotoFilter>> = settings.myFilters.map { saved ->
        saved.mapNotNull { (name, numbers) ->
            FilterParams.decode(numbers)?.let { PhotoFilter(name, it, custom = true) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Read by the effect on the player's GL thread.
    @Volatile
    private var previewed = VideoEdit()
    private var player: ExoPlayer? = null
    private var work: Job? = null
    private var saving: Job? = null
    private var finding: Job? = null
    private var steps = EditSteps(VideoEdit())

    fun open(video: Uri) {
        close()
        _state.value = VideoEditorState(video)
        work = viewModelScope.launch {
            val sharp = withContext(Dispatchers.IO) { SharpOriginals.of(context, video) }
            val source = sharp?.let { Uri.fromFile(it.file) } ?: video
            val opening = VideoEdit(blur = sharp?.settings)
            val facts = try {
                VideoEdits.facts(context, source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't open the video", e)
                _state.update { it?.copy(message = "Couldn't open this video") }
                return@launch
            }
            val opened = ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                setSeekParameters(SeekParameters.EXACT)
                setMediaItem(MediaItem.fromUri(source))
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        _state.update { it?.copy(playing = playing) }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        Log.e(TAG, "The preview failed", error)
                        _state.update { it?.copy(message = "Couldn't show this video") }
                    }
                })
            }
            player = opened
            previewed = opening
            steps = EditSteps(opening)
            _state.update {
                it?.copy(
                    facts = facts,
                    player = opened,
                    source = source,
                    opening = opening,
                    edit = opening
                )
            }
            launch {
                VideoEdits.strip(context, source, facts.millis, STRIP_PICTURES) { picture ->
                    _state.update { it?.copy(strip = it.strip + picture) }
                }
            }
            follow(opened)
        }
    }

    /** Keeps the preview up to date and inside the trimmed part. */
    private suspend fun follow(player: ExoPlayer) {
        var nudge = -1L
        while (viewModelScope.isActive) {
            val now = _state.value ?: return
            val position = player.currentPosition
            val end = now.edit.endMillis
            if (now.saving != null || now.finding != null) {
                player.pause()
            } else if (player.isPlaying && !now.comparing &&
                (position < now.edit.startMillis - 50 || (end != null && position >= end))
            ) {
                player.seekTo(now.edit.startMillis)
            }
            val speed = now.previewed.slow?.speedAt(position) ?: 1f
            if (player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)
            if (previewed != now.previewed) {
                previewed = now.previewed
                // A still frame is only drawn again after a seek, and only to another millisecond.
                if (!player.isPlaying) {
                    nudge = -nudge
                    player.seekTo((position + nudge).coerceAtLeast(if (nudge > 0) 1 else 0))
                }
            }
            if (now.position != position) _state.update { it?.copy(position = position) }
            delay(if (player.isPlaying) 33 else 80)
        }
    }

    /**
     * Starts the preview, made to fill a [box] on the screen. Its size then stays: the player stalls
     * when its effects are swapped, so a box that changes a little just scales it.
     */
    fun startPreview(box: IntSize) {
        val player = player ?: return
        if (_state.value?.preview != null || box.width < 2 || box.height < 2) return
        val size = IntSize(box.width / 2 * 2, box.height / 2 * 2)
        _state.update { it?.copy(preview = size) }
        player.setVideoEffects(listOf(videoEditPreview(size.width, size.height) { previewed }))
        player.prepare()
    }

    fun choose(tool: VideoEditTool) = _state.update { it?.copy(tool = tool, message = null) }

    fun compare(on: Boolean) = _state.update { it?.copy(comparing = on) }

    fun playOrPause() {
        val player = player ?: return
        if (player.isPlaying) player.pause() else player.play()
    }

    fun seek(millis: Long) {
        player?.seekTo(millis)
    }

    /** Shows [change]; it becomes a step for Undo when [finished]. */
    fun edit(finished: Boolean = true, change: (VideoEdit) -> VideoEdit) {
        _state.update { it?.copy(edit = change(it.edit)) }
        if (finished) finishStep()
    }

    fun finishStep() {
        steps.add(_state.value?.edit ?: return)
        showStep()
    }

    fun undo() {
        steps.undo()
        showStep()
    }

    fun redo() {
        steps.redo()
        showStep()
    }

    private fun showStep() = _state.update {
        it?.copy(edit = steps.now, canUndo = steps.canUndo, canRedo = steps.canRedo)
    }

    /** Turns Eye Contact on, by where the person looks, or off for null. */
    fun aimEyes(aim: EyeAim?) {
        val now = _state.value ?: return
        val facts = now.facts ?: return
        if (now.finding != null) return
        if (aim == null) {
            edit { it.copy(eyes = null) }
            return
        }
        val at = player?.currentPosition ?: 0
        _state.update { it?.copy(finding = 0f, message = null) }
        finding = viewModelScope.launch {
            val found = try {
                when (aim) {
                    EyeAim.USUAL -> EyeContacts.usual(context, now.source, facts.millis) { progress ->
                        _state.update { it?.copy(finding = progress) }
                    }
                    EyeAim.LENS -> EyeContacts.lookingAtLens(context, now.source, at)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't look for the eyes", e)
                null
            }
            _state.update { it?.copy(finding = null) }
            if (found == null) {
                _state.update { it?.copy(message = "Couldn't find a face with open eyes") }
            } else {
                // The strength already chosen stays.
                edit { it.copy(eyes = found.copy(strength = it.eyes?.strength ?: found.strength)) }
            }
        }
    }

    fun save(onSaved: (Uri) -> Unit) {
        val now = _state.value ?: return
        if (now.saving != null) return
        _state.update { it?.copy(saving = 0f, message = null) }
        saving = viewModelScope.launch {
            try {
                val copy = VideoEdits.save(context, now.source, now.edit) { progress ->
                    _state.update { it?.copy(saving = progress) }
                }
                close()
                onSaved(copy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't save the copy", e)
                _state.update { it?.copy(saving = null, message = "Couldn't save the copy") }
            }
        }
    }

    /** Stops saving or looking for the eyes. */
    fun cancelBusy() {
        saving?.cancel()
        finding?.cancel()
        _state.update { it?.copy(saving = null, finding = null) }
    }

    fun close() {
        work?.cancel()
        finding?.cancel()
        val unfinished = _state.value?.saving != null
        if (unfinished) saving?.cancel()
        _state.value = null
        player?.release()
        player = null
        steps = EditSteps(VideoEdit())
    }

    override fun onCleared() = close()
}
