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

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaDetailsTest {
    @Test
    fun shutter_isAFractionOrSeconds() {
        assertThat(MediaDetailsReader.shutterText(0.008)).isEqualTo("1/125 s")
        assertThat(MediaDetailsReader.shutterText(4.0)).isEqualTo("4 s")
        assertThat(MediaDetailsReader.shutterText(0.5)).isEqualTo("0.5 s")
    }

    @Test
    fun length_showsHoursOnlyWhenNeeded() {
        assertThat(MediaDetailsReader.lengthText(65_000)).isEqualTo("1:05")
        assertThat(MediaDetailsReader.lengthText(3_725_000)).isEqualTo("1:02:05")
    }
}
