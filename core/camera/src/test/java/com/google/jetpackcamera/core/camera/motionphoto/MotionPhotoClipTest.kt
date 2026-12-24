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
package com.google.jetpackcamera.core.camera.motionphoto

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class MotionPhotoClipTest {
    private fun length(xmp: String) = MotionPhotoClip.clipLength(xmp.toByteArray())

    @Test
    fun containerItem_givesTheVideosLength() {
        val xmp = """GCamera:MotionPhoto="1"
            <Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0"/>
            <Container:Item
                Item:Mime="video/mp4"
                Item:Semantic="MotionPhoto"
                Item:Length="3176241"
                Item:Padding="0"/>"""
        assertThat(length(xmp)).isEqualTo(3176241L)
    }

    @Test
    fun oldMicroVideo_givesItsOffset() {
        assertThat(length("""GCamera:MicroVideo="1" GCamera:MicroVideoOffset="42"""")).isEqualTo(42L)
    }

    @Test
    fun ordinaryPhoto_hasNoClip() {
        assertThat(length("""<Container:Item Item:Semantic="GainMap" Item:Length="9"/>""")).isNull()
        assertThat(length("""GCamera:MotionPhoto="0"""")).isNull()
    }
}
