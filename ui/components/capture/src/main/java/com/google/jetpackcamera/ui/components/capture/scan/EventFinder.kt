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

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** A date, a time or both, found in a flyer's text. */
internal data class FoundTime(
    val text: String,
    val at: LocalDateTime,
    /** Whether [at]'s time of day was given. */
    val timed: Boolean
)

/** When an event starts; [allDay] when the flyer gives no time. */
internal data class EventStart(val at: LocalDateTime, val allDay: Boolean)

/** FilmMaster: Phase 8, flyer to calendar: makes sense of the dates and times ML Kit found. */
internal object EventFinder {
    private val YEAR = Regex("""\b(19|20)\d{2}\b""")
    private val DAY_WORDS = Regex(
        """\b(mon|tue|wed|thu|fri|sat|sun|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|today|""" +
            """tonight|tomorrow|next|this)|\d\s*[/.-]\s*\d|\b\d{1,2}(st|nd|rd|th)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * The starts to choose from, earliest first. A time on its own ("Doors 7 PM") goes with the
     * date before it, or the first date after it; a date without a year is the next one to come.
     */
    fun starts(found: List<FoundTime>, now: LocalDateTime): List<EventStart> {
        val allDates = found.withIndex().filter { (_, it) -> DAY_WORDS.containsMatchIn(it.text) }
        // The "Saturday" of "Saturday, January 16" may be found on its own; it is no other date.
        val exact = allDates.filter { (_, it) -> it.text.any(Char::isDigit) }
            .map { (_, it) -> comingDay(it, now.toLocalDate()).dayOfWeek }
        val dates = allDates.filterNot { (_, it) ->
            !it.timed && it.text.none(Char::isDigit) && it.at.dayOfWeek in exact
        }
        val times = found.withIndex().filter { (_, it) ->
            it.timed && !DAY_WORDS.containsMatchIn(it.text)
        }
        if (dates.isEmpty()) {
            return times.map { (_, it) -> EventStart(it.at, allDay = false) }.distinct().sortedBy { it.at }
        }
        return dates.map { (index, it) ->
            val day = comingDay(it, now.toLocalDate())
            val nextDate = dates.firstOrNull { other -> other.index > index }?.index ?: found.size
            val time = if (it.timed) {
                it
            } else {
                times.firstOrNull { (i, _) -> i in index until nextDate }?.value
                    ?: times.firstOrNull { (i, _) -> i < dates.first().index }?.value
            }?.at?.toLocalTime()
            EventStart(day.atTime(time ?: LocalTime.MIDNIGHT), allDay = time == null)
        }.distinct().sortedBy { it.at }
    }

    private fun comingDay(found: FoundTime, today: LocalDate): LocalDate {
        var day = found.at.toLocalDate()
        if (!YEAR.containsMatchIn(found.text) && day < today) {
            // "Friday" comes back within a week, "March 5" within a year.
            val weekly = ChronoUnit.DAYS.between(day, today) < 7 && found.text.none(Char::isDigit)
            while (day < today) day = if (weekly) day.plusWeeks(1) else day.plusYears(1)
        }
        return day
    }

    /** The biggest line that is neither one of [taken] nor part of one: a flyer's headline. */
    fun title(lines: List<Pair<String, Int>>, taken: List<String>): String? = lines
        .filter { (text, _) ->
            text.count(Char::isLetter) >= 3 && taken.none {
                it.contains(text, ignoreCase = true) || text.contains(it, ignoreCase = true)
            }
        }
        .maxByOrNull { (_, height) -> height }
        ?.first

    fun localTime(millis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()
}
