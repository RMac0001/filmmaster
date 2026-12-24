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
package com.google.jetpackcamera.core.camera.widescreen

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WidescreenTest {
    @Test
    fun strip_followsTheLongSide() {
        assertThat(Widescreen.stripSize(4080, 3072, WidescreenFraming.WIDE)).isEqualTo(4080 to 1506)
        assertThat(Widescreen.stripSize(3072, 4080, WidescreenFraming.WIDE)).isEqualTo(1506 to 4080)
        assertThat(Widescreen.stripSize(4080, 3072, WidescreenFraming.TIGHT))
            .isEqualTo(2720 to 1004)
    }

    @Test
    fun displayTurn_isNoneForPortraitPhotos() {
        assertThat(Widescreen.displayTurn(90, false)).isEqualTo(0)
        assertThat(Widescreen.displayTurn(0, false)).isEqualTo(90)
        assertThat(Widescreen.displayTurn(180, false)).isEqualTo(270)
        assertThat(Widescreen.displayTurn(270, true)).isEqualTo(0)
    }
}
