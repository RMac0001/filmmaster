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
package com.google.jetpackcamera.core.camera.portrait

import com.google.common.truth.Truth.assertThat
import com.google.jetpackcamera.core.camera.edit.EditLook
import com.google.jetpackcamera.core.camera.looks.ActiveFilter
import com.google.jetpackcamera.core.camera.looks.Filters
import com.google.jetpackcamera.core.camera.edit.FrameBlur.Companion.turnedAround
import java.util.Properties
import org.junit.Test

class SharpOriginalsTest {
    @Test
    fun settings_comeBackAsTheyWere() {
        val settings = PortraitSettings(
            light = PortraitLight.STUDIO,
            fNumber = 1.4f,
            retouch = false,
            style = BlurStyle.SWIRLY,
            onBackground = true
        )
        assertThat(SharpOriginals.decode(SharpOriginals.encode(settings))).isEqualTo(settings)
    }

    @Test
    fun unknownSettings_fallBack() {
        val settings = SharpOriginals.decode(Properties().apply { setProperty("style", "NEW") })
        assertThat(settings!!.style).isEqualTo(BlurStyle.ROUND)
        assertThat(settings.fNumber).isEqualTo(DEFAULT_F_NUMBER)
    }

    @Test
    fun filterOnly_comesBackWithoutBlur() {
        val film = Filters.BUILT_IN.first { it.name == "Night Film" }
        val saved = SharpOriginals.encode(null, ActiveFilter(film.params, 0.5f, 0.3f, film.name))
        assertThat(SharpOriginals.decode(saved)).isNull()
        assertThat(SharpOriginals.decodeLook(saved))
            .isEqualTo(EditLook(filter = film, strength = 0.5f, grain = 0.3f))
    }

    @Test
    fun focusTurnsAround_unlessAllIsSharp() {
        assertThat(byteArrayOf(-1, 0).turnedAround()).isEqualTo(byteArrayOf(0, -1))
        assertThat(byteArrayOf(-1, -1).turnedAround()).isEqualTo(byteArrayOf(-1, -1))
    }
}
