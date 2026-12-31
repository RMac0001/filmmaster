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
package com.google.jetpackcamera.core.common

import com.google.common.truth.Truth.assertThat
import java.util.TimeZone
import org.junit.Test

class MediaFilenameTest {
    private val halifax = TimeZone.getTimeZone("America/Halifax")
    private val utc = TimeZone.getTimeZone("UTC")

    /** Dec 31, 2026, 11:01:47.027 AM in Halifax (UTC-4). */
    private val morning = 1_798_729_307_027L

    @Test
    fun sameInstant_isNamedInEachZonesLocalTime() {
        assertThat(mediaFilename(extension = ".jpg", timeMillis = morning, timeZone = halifax))
            .isEqualTo("PXL_20261231_110147027.jpg")
        assertThat(mediaFilename(extension = ".jpg", timeMillis = morning, timeZone = utc))
            .isEqualTo("PXL_20261231_150147027.jpg")
    }

    @Test
    fun eveningShot_keepsTheLocalDate() {
        // 9:30 PM on Dec 31 in Halifax is already Jan 1 in UTC.
        val evening = 1_798_767_000_000L

        assertThat(mediaFilename(timeMillis = evening, timeZone = halifax))
            .isEqualTo("PXL_20261231_213000000")
        assertThat(mediaFilename(timeMillis = evening, timeZone = utc))
            .isEqualTo("PXL_20270101_013000000")
    }

    @Test
    fun milliseconds_arePaddedToThreeDigits() {
        val name = mediaFilename(timeMillis = morning - 20, timeZone = halifax)

        assertThat(name).isEqualTo("PXL_20261231_110147007")
    }

    @Test
    fun label_goesBetweenTheDateAndTheExtension() {
        val name = mediaFilename("SlowMotion", ".mp4", timeMillis = morning, timeZone = halifax)

        assertThat(name).isEqualTo("PXL_20261231_110147027.SlowMotion.mp4")
    }

    @Test
    fun emptyPrefix_leavesOutTheUnderscore() {
        val name = mediaFilename(prefix = "", timeMillis = morning, timeZone = halifax)

        assertThat(name).isEqualTo("20261231_110147027")
    }
}
