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

/** FilmMaster: the finished steps of an edit, for Undo and Redo, starting with [first]. */
internal class EditSteps<T>(first: T) {
    private val steps = mutableListOf(first)
    private var at = 0

    val now: T get() = steps[at]
    val canUndo get() = at > 0
    val canRedo get() = at < steps.lastIndex

    /** Adds [step] unless nothing changed; what was undone before is gone. */
    fun add(step: T) {
        if (step == now) return
        while (steps.size > at + 1) steps.removeAt(steps.lastIndex)
        steps += step
        at = steps.lastIndex
    }

    fun undo() {
        if (canUndo) at--
    }

    fun redo() {
        if (canRedo) at++
    }
}
