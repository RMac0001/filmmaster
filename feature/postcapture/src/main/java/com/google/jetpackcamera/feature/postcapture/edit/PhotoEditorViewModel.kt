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
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.jetpackcamera.core.camera.edit.Backdrop
import com.google.jetpackcamera.core.camera.edit.EraseMarks
import com.google.jetpackcamera.core.camera.edit.PhotoBlur
import com.google.jetpackcamera.core.camera.edit.PhotoEdit
import com.google.jetpackcamera.core.camera.portrait.PortraitLight
import com.google.jetpackcamera.core.camera.portrait.PortraitSettings
import com.google.jetpackcamera.core.camera.edit.PhotoEditSession
import com.google.jetpackcamera.core.camera.edit.PhotoSubject
import com.google.jetpackcamera.core.camera.edit.savePng
import com.google.jetpackcamera.core.camera.looks.FilterParams
import com.google.jetpackcamera.core.camera.looks.MyStickers
import com.google.jetpackcamera.core.camera.looks.PhotoFilter
import com.google.jetpackcamera.settings.keep.SettingsToKeepStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "PhotoEditor"
private const val SCREEN_SIDE = 1800
private val SUBJECT_TOOLS = setOf(EditTool.ERASE, EditTool.BLUR, EditTool.BACKGROUND)
private const val NO_SUBJECT = "No clear subject found in this photo"

/** FilmMaster: the editor's tabs. */
internal enum class EditTool(val label: String) {
    CROP("Crop"),
    ADJUST("Adjust"),
    FILTERS("Filters"),
    TEXTURE("Texture"),
    ERASE("Erase"),
    BLUR("Blur"),
    BACKGROUND("Background"),
    STICKERS("Stickers")
}

/** FilmMaster: how the photo editor stands. */
internal data class PhotoEditorState(
    val photo: Uri,
    /** Null until the photo is open. */
    val shown: Bitmap? = null,
    /** The photo's size, once open. */
    val width: Int = 1,
    val height: Int = 1,
    val edit: PhotoEdit = PhotoEdit(),
    /** The edit it opened with: nothing, or a Portrait photo's own blur. */
    val opening: PhotoEdit = PhotoEdit(),
    val tool: EditTool = EditTool.ADJUST,
    /** While the picture is held: the photo as it was. */
    val comparing: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** What is marked for the eraser, and a number that moves on when it changes. */
    val marks: EraseMarks? = null,
    val marksChange: Int = 0,
    val busy: String? = null,
    val message: String? = null
)

/** FilmMaster: Phase 7, the photo editor over the viewer. */
@HiltViewModel
internal class PhotoEditorViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    settings: SettingsToKeepStore
) : ViewModel() {
    private val _state = MutableStateFlow<PhotoEditorState?>(null)

    /** Null while the editor is closed. */
    val state: StateFlow<PhotoEditorState?> = _state.asStateFlow()

    val myFilters: StateFlow<List<PhotoFilter>> = settings.myFilters.map { saved ->
        saved.mapNotNull { (name, numbers) ->
            FilterParams.decode(numbers)?.let { PhotoFilter(name, it, custom = true) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var session: PhotoEditSession? = null
    private var work: Job? = null
    private var finding: Job? = null
    private var subjects: Pair<Int, List<PhotoSubject>>? = null

    private var steps = EditSteps(PhotoEdit())

    fun open(photo: Uri) {
        close()
        _state.value = PhotoEditorState(photo)
        work = viewModelScope.launch {
            val opened = try {
                PhotoEditSession.open(context, photo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't open the photo", e)
                _state.update { it?.copy(message = "Couldn't open this photo") }
                return@launch
            }
            session = opened
            steps = EditSteps(opened.opening)
            _state.update {
                it?.copy(
                    width = opened.width,
                    height = opened.height,
                    edit = opened.opening,
                    opening = opened.opening
                )
            }
            // A StateFlow drops what it has no time for, so a moving slider never falls behind.
            _state.filterNotNull()
                .map { (if (it.comparing) null else it.edit) to (it.tool == EditTool.CROP) }
                .distinctUntilChanged()
                .collect { (edit, whole) ->
                    val picture = opened.render(edit ?: opened.opening, SCREEN_SIDE, whole && edit != null)
                    _state.update { it?.copy(shown = picture) }
                }
        }
    }

    fun choose(tool: EditTool) {
        val marks = if (tool == EditTool.ERASE) session?.newMarks() else null
        _state.update { it?.copy(tool = tool, message = null, marks = marks) }
        if (tool in SUBJECT_TOOLS) findSubjects()
    }

    /** The subjects a tap can select; ready a moment after the Erase tab opens. */
    private fun findSubjects() {
        val open = session ?: return
        val version = _state.value?.edit?.version ?: return
        if (subjects?.first == version) return
        finding?.cancel()
        finding = viewModelScope.launch { subjects = version to open.subjects(version) }
    }

    /** Brush strokes and taps on the marks, all in the marks' own pixels. */
    fun mark(change: (EraseMarks) -> Unit) {
        change(_state.value?.marks ?: return)
        _state.update { it?.copy(marksChange = it.marksChange + 1, message = null) }
    }

    /** Selects what is at ([x], [y]); without anything there, marks a dot [radius] wide. */
    fun markAt(x: Float, y: Float, radius: Float) = mark { marks ->
        val found = subjects?.takeIf { it.first == _state.value?.edit?.version }?.second
            ?.firstOrNull { it.covers(x, y) }
        if (found != null) marks.add(found) else marks.brush(x, y, x, y, radius)
    }

    /** Puts [backdrop] behind the subject, if there is one. */
    fun setBackdrop(finished: Boolean, backdrop: Backdrop) {
        val open = session ?: return
        val version = _state.value?.edit?.version ?: return
        if (backdrop == Backdrop.Original || !finished) {
            edit(finished) { it.copy(backdrop = backdrop) }
            return
        }
        busy("Finding the subject…", "Couldn't change the background") {
            if (open.subjects(version).isEmpty()) {
                _state.update { it?.copy(message = NO_SUBJECT) }
            } else {
                edit { it.copy(backdrop = backdrop) }
            }
        }
    }

    fun setBackdropPhoto(photo: Uri) {
        val open = session ?: return
        val version = _state.value?.edit?.version ?: return
        busy("Opening the photo…", "Couldn't use that photo") {
            if (open.subjects(version).isEmpty()) {
                _state.update { it?.copy(message = NO_SUBJECT) }
            } else {
                val number = open.addBackdrop(context, photo)
                edit { it.copy(backdrop = Backdrop.Photo(number)) }
            }
        }
    }

    /** Changes the lens blur; it needs a subject to tell what is behind it. */
    fun setBlur(settings: PortraitSettings?) {
        val now = _state.value ?: return
        val open = session ?: return
        // Turning the focus around starts again with every subject.
        val sharp = now.edit.blur?.sharp?.takeIf { settings?.onBackground == false }
        val blur = settings?.let { PhotoBlur(it, sharp) }
        // A Portrait photo already has one, found by a second model if this one sees none.
        if (blur == null || now.edit.blur != null && !blur.settings.onBackground) {
            edit { it.copy(blur = blur) }
            return
        }
        busy("Finding the subject…", "Couldn't blur the photo") {
            if (open.subjects(now.edit.version).isEmpty()) {
                _state.update { it?.copy(message = NO_SUBJECT) }
            } else {
                edit { it.copy(blur = blur) }
            }
        }
    }

    /** Focuses on what is at ([x], [y]), fractions of the untouched photo. */
    fun focusAt(x: Float, y: Float) {
        val now = _state.value ?: return
        val blur = now.edit.blur ?: return
        val (version, all) = subjects ?: return
        if (version != now.edit.version || all.isEmpty()) return
        val scale = minOf(1f, PhotoEditSession.MARKS_SIDE.toFloat() / maxOf(now.width, now.height))
        val hit = all.indexOfFirst { it.covers(x * now.width * scale, y * now.height * scale) }
        val focused = if (hit < 0) {
            PhotoBlur(blur.settings.copy(onBackground = true, light = PortraitLight.NATURAL))
        } else {
            PhotoBlur(blur.settings.copy(onBackground = false), setOf(hit))
        }
        edit { it.copy(blur = focused) }
    }

    /** Leaves out the subject at ([x], [y]), fractions of the untouched photo, or puts it back. */
    fun switchSubject(x: Float, y: Float) {
        val now = _state.value ?: return
        val (version, all) = subjects ?: return
        if (version != now.edit.version || now.edit.backdrop == Backdrop.Original) return
        val scale = minOf(1f, PhotoEditSession.MARKS_SIDE.toFloat() / maxOf(now.width, now.height))
        val hit = all.indexOfFirst { it.covers(x * now.width * scale, y * now.height * scale) }
        if (hit < 0) return
        val leftOut = now.edit.leftOut.let { if (hit in it) it - hit else it + hit }
        // Something has to stay.
        if (leftOut.size < all.size) edit { it.copy(leftOut = leftOut) }
    }

    fun useCutout(use: CutoutUse, onShare: (Uri) -> Unit) {
        val open = session ?: return
        val now = _state.value?.edit ?: return
        busy("Cutting out the subject…", "Couldn't cut out the subject") {
            val cutout = open.cutout(now)
            val message = when {
                cutout == null -> NO_SUBJECT
                use == CutoutUse.SAVE -> {
                    savePng(context, cutout, "cutout")
                    "Saved to your photos"
                }
                use == CutoutUse.STICKER ->
                    "Added as ${MyStickers.add(context, cutout).label}"
                else -> {
                    onShare(shareable(cutout))
                    null
                }
            }
            _state.update { it?.copy(message = message) }
        }
    }

    private suspend fun shareable(cutout: Bitmap): Uri = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "cutout.png")
        file.outputStream().use { cutout.compress(Bitmap.CompressFormat.PNG, 100, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /** Runs [work] with [label] over the screen, and [failure] below the picture if it fails. */
    private fun busy(label: String, failure: String, work: suspend () -> Unit) {
        if (_state.value?.busy != null) return
        _state.update { it?.copy(busy = label, message = null) }
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, failure, e)
                _state.update { it?.copy(message = failure) }
            } finally {
                _state.update { it?.copy(busy = null) }
            }
        }
    }

    fun erase() {
        val now = _state.value ?: return
        val open = session ?: return
        val marks = now.marks ?: return
        if (now.busy != null || marks.isEmpty) return
        _state.update { it?.copy(busy = "Erasing…", message = null) }
        viewModelScope.launch {
            try {
                val version = open.erase(context, now.edit.version, marks.bitmap)
                marks.clear()
                _state.update { it?.copy(busy = null, marksChange = it.marksChange + 1) }
                edit { it.copy(version = version) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't erase", e)
                _state.update { it?.copy(busy = null, message = "Couldn't erase that") }
            }
        }
    }

    fun compare(on: Boolean) = _state.update { it?.copy(comparing = on) }

    /** Shows [change]; it becomes a step for Undo when [finished]. */
    fun edit(finished: Boolean = true, change: (PhotoEdit) -> PhotoEdit) {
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

    private fun showStep() {
        _state.update {
            it?.copy(edit = steps.now, canUndo = steps.canUndo, canRedo = steps.canRedo)
        }
        val tool = _state.value?.tool
        if (tool in SUBJECT_TOOLS) findSubjects()
    }

    fun save(onSaved: (Uri) -> Unit) {
        val now = _state.value ?: return
        val open = session ?: return
        if (now.busy != null) return
        _state.update { it?.copy(busy = "Saving a copy…", message = null) }
        viewModelScope.launch {
            try {
                val copy = open.save(context, now.edit)
                close()
                onSaved(copy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't save the copy", e)
                _state.update { it?.copy(busy = null, message = "Couldn't save the copy") }
            }
        }
    }

    fun close() {
        work?.cancel()
        work = null
        finding?.cancel()
        subjects = null
        session?.close()
        session = null
        steps = EditSteps(PhotoEdit())
        _state.value = null
    }

    override fun onCleared() = close()
}
