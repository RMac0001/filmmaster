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
package com.google.jetpackcamera.ui.components.capture.scan

import com.google.common.truth.Truth.assertThat
import java.time.LocalDateTime
import org.junit.Test

class EventFinderTest {
    private val now = LocalDateTime.of(2026, 12, 24, 15, 0)

    private fun found(text: String, at: String, timed: Boolean) =
        FoundTime(text, LocalDateTime.parse(at), timed)

    @Test
    fun aTimeOnItsOwn_goesWithTheDate() {
        val starts = EventFinder.starts(
            listOf(
                found("Saturday, January 16", "2027-01-16T00:00", timed = false),
                found("7 PM", "2026-12-24T19:00", timed = true)
            ),
            now
        )
        assertThat(starts).containsExactly(
            EventStart(LocalDateTime.of(2027, 1, 16, 19, 0), allDay = false)
        )
    }

    @Test
    fun aWeekdayFoundApartFromItsDate_isNoSecondDate() {
        val starts = EventFinder.starts(
            listOf(
                found("Saturday", "2026-12-26T00:00", timed = false),
                found("January 16", "2027-01-16T00:00", timed = false),
                found("7:30 PM", "2026-12-24T19:30", timed = true)
            ),
            now
        )
        assertThat(starts.single().at).isEqualTo(LocalDateTime.of(2027, 1, 16, 19, 30))
    }

    @Test
    fun aPassedDateWithoutAYear_isTheNextOne() {
        val starts = EventFinder.starts(
            listOf(found("March 5 at 6:30 PM", "2026-03-05T18:30", timed = true)),
            now
        )
        assertThat(starts.single().at).isEqualTo(LocalDateTime.of(2027, 3, 5, 18, 30))
    }

    @Test
    fun aPassedDateWithAYear_stays() {
        val starts = EventFinder.starts(
            listOf(found("March 5, 2026", "2026-03-05T00:00", timed = false)),
            now
        )
        assertThat(starts.single())
            .isEqualTo(EventStart(LocalDateTime.of(2026, 3, 5, 0, 0), allDay = true))
    }

    @Test
    fun eachDate_getsItsOwnTime() {
        val starts = EventFinder.starts(
            listOf(
                found("Friday, January 8", "2027-01-08T00:00", timed = false),
                found("8 PM", "2026-12-24T20:00", timed = true),
                found("Sunday, January 10", "2027-01-10T00:00", timed = false),
                found("2 PM", "2026-12-25T14:00", timed = true)
            ),
            now
        )
        assertThat(starts.map { it.at }).containsExactly(
            LocalDateTime.of(2027, 1, 8, 20, 0),
            LocalDateTime.of(2027, 1, 10, 14, 0)
        ).inOrder()
    }

    @Test
    fun theTitle_isTheBiggestLineThatIsNoDate() {
        val lines = listOf("SAT JAN 16" to 90, "Winter Jazz Night" to 70, "Tickets at the door" to 20)
        assertThat(EventFinder.title(lines, listOf("SAT JAN 16"))).isEqualTo("Winter Jazz Night")
    }
}
