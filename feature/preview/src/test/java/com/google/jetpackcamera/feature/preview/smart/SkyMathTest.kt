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
package com.google.jetpackcamera.feature.preview.smart

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** FilmMaster: Sky Guide's sky math against known values. */
class SkyMathTest {
    // 2000-01-01 12:00 UT, the J2000 epoch.
    private val j2000Millis = 946_728_000_000L

    @Test
    fun siderealTimeAtJ2000() {
        assertThat(SkyMath.siderealDegrees(j2000Millis, 0.0)).isWithin(0.01).of(280.4606)
        assertThat(SkyMath.siderealDegrees(j2000Millis, -75.0)).isWithin(0.01).of(205.4606)
    }

    @Test
    fun polarisSitsAtTheLatitudeDueNorth() {
        val polaris = SkyCatalog.stars.getValue("Polaris")
        for (hour in 0 until 24 step 3) {
            val lst = SkyMath.siderealDegrees(j2000Millis + hour * 3_600_000L, -80.0)
            val (alt, az) = SkyMath.altAz(polaris.raHours, polaris.decDegrees, 43.0, lst)
            assertThat(Math.toDegrees(alt)).isWithin(0.8).of(43.0)
            val azDeg = (Math.toDegrees(az) + 360) % 360
            assertThat(minOf(azDeg, 360 - azDeg)).isLessThan(1.1)
        }
    }

    @Test
    fun aStarOnTheMeridianIsDueSouthAtTheRightHeight() {
        // Sirius crosses the meridian when local sidereal time equals its right ascension.
        val sirius = SkyCatalog.stars.getValue("Sirius")
        val (alt, az) = SkyMath.altAz(sirius.raHours, sirius.decDegrees, 43.0, sirius.raHours * 15)
        assertThat(Math.toDegrees(alt)).isWithin(0.01).of(90 - 43.0 + sirius.decDegrees)
        assertThat((Math.toDegrees(az) + 360) % 360).isWithin(0.01).of(180.0)
    }

    @Test
    fun everyLineNamesKnownStars() {
        SkyCatalog.constellations.forEach { c ->
            c.lines.forEach { (a, b) ->
                assertThat(SkyCatalog.stars).containsKey(a)
                assertThat(SkyCatalog.stars).containsKey(b)
            }
        }
    }
}
