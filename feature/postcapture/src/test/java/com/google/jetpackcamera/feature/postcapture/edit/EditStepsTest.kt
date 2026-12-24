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

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EditStepsTest {
    @Test
    fun undoRedoAndANewStepAfterUndo() {
        val steps = EditSteps("a")
        steps.add("a")
        assertThat(steps.canUndo).isFalse()
        steps.add("b")
        steps.add("c")
        steps.undo()
        assertThat(steps.now).isEqualTo("b")
        steps.redo()
        assertThat(steps.now).isEqualTo("c")
        steps.undo()
        steps.add("d")
        assertThat(steps.canRedo).isFalse()
        steps.undo()
        assertThat(steps.now).isEqualTo("b")
    }

    @Test
    fun trimKeepsHalfASecond() {
        assertThat(trimmed(1000, 5000, 0, 5000, 5000)).isEqualTo(1000L to 5000L)
        assertThat(trimmed(4900, 5000, 0, 5000, 5000)).isEqualTo(4500L to 5000L)
        assertThat(trimmed(1000, 1100, 1000, 5000, 5000)).isEqualTo(1000L to 1500L)
        assertThat(trimmed(300, 300, 0, 300, 300)).isEqualTo(0L to 300L)
    }
}
