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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.core.camera.looks.PhotoFilter
import com.google.jetpackcamera.core.camera.looks.savedFilters
import com.google.jetpackcamera.settings.keep.SettingsToKeepStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** FilmMaster: what an editor shows: the edit [E] so far, among whatever else it needs. */
internal interface EditorState<E, S> {
    val edit: E

    /** This state showing [edit]. */
    fun showing(edit: E): S

    /** This state showing [edit], a finished step. */
    fun atStep(edit: E, canUndo: Boolean, canRedo: Boolean): S
}

/** FilmMaster: what the photo and video editors share: the edit's steps, and My Filters. */
internal abstract class EditorViewModel<E, S : EditorState<E, S>>(
    settings: SettingsToKeepStore,
    untouched: E
) : ViewModel() {
    protected val _state = MutableStateFlow<S?>(null)

    /** Null while the editor is closed. */
    val state: StateFlow<S?> = _state.asStateFlow()

    val myFilters: StateFlow<List<PhotoFilter>> = settings.myFilters.map(::savedFilters)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    protected var steps = EditSteps(untouched)

    /** Shows [change]; it becomes a step for Undo when [finished]. */
    fun edit(finished: Boolean = true, change: (E) -> E) {
        _state.update { it?.showing(change(it.edit)) }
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

    protected open fun showStep() =
        _state.update { it?.atStep(steps.now, steps.canUndo, steps.canRedo) }

    abstract fun close()

    override fun onCleared() = close()
}
