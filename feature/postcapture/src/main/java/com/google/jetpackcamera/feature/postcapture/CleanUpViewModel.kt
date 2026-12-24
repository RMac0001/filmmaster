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
package com.google.jetpackcamera.feature.postcapture

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.core.camera.cleanup.CleanUpChoices
import com.google.jetpackcamera.core.camera.cleanup.SoundLevels
import com.google.jetpackcamera.core.camera.cleanup.SplitSound
import com.google.jetpackcamera.core.camera.cleanup.VideoCleanUp
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "CleanUp"

/** FilmMaster: how the Clean Up panel stands. */
internal data class CleanUpState(
    val video: Uri,
    val choices: CleanUpChoices = CleanUpChoices(levels = SoundLevels(1f, 0.25f)),
    val sound: Sound = Sound.Splitting(0f),
    val listening: Boolean = false,
    /** 0 to 1 while saving. */
    val saving: Float? = null,
    val failed: Boolean = false
) {
    sealed interface Sound {
        data class Splitting(val progress: Float) : Sound
        data object Ready : Sound

        /** No sound, or it couldn't be split. */
        data object None : Sound
    }
}

/** FilmMaster: the viewer's Clean Up panel, for videos. */
@HiltViewModel
internal class CleanUpViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val _state = MutableStateFlow<CleanUpState?>(null)

    /** Null while the panel is closed. */
    val state: StateFlow<CleanUpState?> = _state.asStateFlow()

    private var split: SplitSound? = null
    private var splitting: Job? = null
    private var playing: Job? = null
    private var saving: Job? = null

    fun open(video: Uri) {
        close()
        _state.value = CleanUpState(video)
        splitting = viewModelScope.launch {
            val found = try {
                SplitSound.of(context, video) { progress ->
                    setSound(CleanUpState.Sound.Splitting(progress))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't split the sound", e)
                null
            }
            split = found
            setSound(
                if (found != null) CleanUpState.Sound.Ready else CleanUpState.Sound.None
            )
        }
    }

    private fun setSound(sound: CleanUpState.Sound) = _state.update { it?.copy(sound = sound) }

    fun choose(choices: CleanUpChoices) =
        _state.update { it?.copy(choices = choices, failed = false) }

    fun listen(on: Boolean) {
        playing?.cancel()
        val sound = split
        _state.update { it?.copy(listening = on && sound != null) }
        if (!on || sound == null) return
        playing = viewModelScope.launch {
            sound.play { _state.value?.choices?.levels ?: SoundLevels() }
        }
    }

    fun save(onSaved: (Uri) -> Unit) {
        val now = _state.value ?: return
        if (now.saving != null) return
        listen(false)
        _state.update { it?.copy(saving = 0f, failed = false) }
        saving = viewModelScope.launch {
            try {
                val copy = VideoCleanUp.save(context, now.video, now.choices, split) { progress ->
                    _state.update { it?.copy(saving = progress) }
                }
                close()
                onSaved(copy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't save the copy", e)
                _state.update { it?.copy(saving = null, failed = true) }
            }
        }
    }

    /** Closes the panel and stops whatever it was doing. */
    fun close() {
        val old = listOfNotNull(splitting, playing, saving.takeIf { _state.value?.saving != null })
        old.forEach { it.cancel() }
        val files = split
        split = null
        _state.value = null
        files?.close()
    }

    override fun onCleared() = close()
}
