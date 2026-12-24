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
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Center of the Dual mode picture-in-picture inset, in normalized composition coordinates:
 * x runs -1 (left) to 1 (right), y runs -1 (bottom) to 1 (top).
 */
data class DualInsetOffset(val x: Float, val y: Float)

/**
 * FilmMaster: where the second camera's inset sits in Dual mode. The user drags it before
 * recording; the position is remembered between launches.
 */
object DualCameraPlacement {
    /** Inset size as a fraction of the full frame. */
    const val INSET_SCALE = 1f / 3f

    /** Original JCA placement: bottom-right corner. */
    val DEFAULT = DualInsetOffset(2 / 3f - 0.1f, -2 / 3f + 0.1f)

    private const val LIMIT = 1f - INSET_SCALE
    private const val PREFS_NAME = "filmmaster_dual_camera"
    private const val KEY_X = "inset_x"
    private const val KEY_Y = "inset_y"

    private val _offset = MutableStateFlow(DEFAULT)
    val offset: StateFlow<DualInsetOffset> = _offset.asStateFlow()

    private val _isEditable = MutableStateFlow(false)

    /** True while Dual mode is running and not recording, so the inset can be moved. */
    val isEditable: StateFlow<Boolean> = _isEditable.asStateFlow()

    @Volatile
    private var loaded = false

    fun setEditable(editable: Boolean) {
        _isEditable.value = editable
    }

    /** Loads the saved position once per process. */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_X) && prefs.contains(KEY_Y)) {
            _offset.value = clamp(prefs.getFloat(KEY_X, DEFAULT.x), prefs.getFloat(KEY_Y, DEFAULT.y))
        }
    }

    /** Moves the inset and remembers the new position. */
    fun save(context: Context, x: Float, y: Float) {
        val newOffset = clamp(x, y)
        _offset.value = newOffset
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_X, newOffset.x)
            .putFloat(KEY_Y, newOffset.y)
            .apply()
    }

    /** Forgets the saved position, for Reset to Factory Settings. Waits for the disk. */
    @SuppressLint("ApplySharedPref")
    fun forget(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun clamp(x: Float, y: Float) =
        DualInsetOffset(x.coerceIn(-LIMIT, LIMIT), y.coerceIn(-LIMIT, LIMIT))
}
