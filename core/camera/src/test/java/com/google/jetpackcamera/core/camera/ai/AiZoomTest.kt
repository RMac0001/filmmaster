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
package com.google.jetpackcamera.core.camera.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AiZoomTest {
    @Test
    fun stretchCountsFromTheLensInUse() {
        assertThat(AiZoom.stretch(1f, front = false)).isEqualTo(1f)
        assertThat(AiZoom.stretch(4f, front = false)).isEqualTo(2f)
        assertThat(AiZoom.stretch(5f, front = false)).isEqualTo(1f)
        assertThat(AiZoom.stretch(30f, front = false)).isEqualTo(6f)
        assertThat(AiZoom.stretch(3f, front = true)).isEqualTo(3f)
    }

    @Test
    fun sourceIsWhatTheSensorSawWithinLimits() {
        assertThat(AiZoom.sourceSide(4080, 4f)).isEqualTo(1020)
        assertThat(AiZoom.sourceSide(4080, 2f)).isEqualTo(1632)
        assertThat(AiZoom.sourceSide(4080, 20f)).isEqualTo(640)
    }
}
