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

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.nl.entityextraction.DateTimeEntity
import com.google.mlkit.nl.entityextraction.Entity
import com.google.mlkit.nl.entityextraction.EntityExtraction
import com.google.mlkit.nl.entityextraction.EntityExtractionParams
import com.google.mlkit.nl.entityextraction.EntityExtractorOptions
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

private const val TAG = "ScanCalendar"

private class FoundEvent(val title: String?, val starts: List<EventStart>, val place: String?)

/**
 * FilmMaster: Phase 8. Finds the event in a flyer's [text] with ML Kit on the phone and hands it to
 * the calendar app, where it can still be changed before it is saved. [lines] are the text's lines
 * with their heights.
 */
@Composable
internal fun CalendarPanel(
    text: String,
    lines: List<Pair<String, Int>>,
    onClose: () -> Unit,
    status: ScanStatus,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var event by remember(text) { mutableStateOf<FoundEvent?>(null) }
    var start by remember(text) { mutableStateOf<EventStart?>(null) }
    var failed by remember(text) { mutableStateOf(false) }

    LaunchedEffect(text) {
        try {
            val found = findEvent(text, lines)
            event = found
            start = found.starts.firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't look for an event", e)
            failed = true
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Color(0xF0202124))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Calendar",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onClose) { Text("Close", color = ScanTokens.Highlight) }
        }
        val found = event
        when {
            failed -> Note("Couldn't look for dates. The first time needs a connection.")
            found == null -> Note("Looking for dates… (a small one-time download)")
            else -> {
                Line("What", found.title ?: "Untitled")
                Line("When", start?.label() ?: "No date found")
                found.place?.let { Line("Where", it) }
                if (found.starts.size > 1) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        found.starts.filter { it != start }.forEach { other ->
                            ActionButton(other.label()) { start = other }
                        }
                    }
                }
                ActionButton("Add to Calendar") {
                    if (!addToCalendar(context, found, start, text)) {
                        status.show("No calendar app found")
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) =
    Text(text, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Line(label: String, value: String) = Row {
    Text(label, color = Color.LightGray, modifier = Modifier.weight(1f))
    Text(value, color = Color.White, modifier = Modifier.weight(4f))
}

private fun EventStart.label(): String = at.format(
    DateTimeFormatter.ofPattern(
        if (allDay) "EEE, MMM d, yyyy" else "EEE, MMM d, yyyy, h:mm a", Locale.US
    )
)

private suspend fun findEvent(text: String, lines: List<Pair<String, Int>>): FoundEvent {
    val extractor = EntityExtraction.getClient(
        EntityExtractorOptions.Builder(EntityExtractorOptions.ENGLISH).build()
    )
    val annotations = try {
        extractor.downloadModelIfNeeded().await()
        extractor.annotate(
            EntityExtractionParams.Builder(text)
                .setEntityTypesFilter(setOf(Entity.TYPE_DATE_TIME, Entity.TYPE_ADDRESS))
                .setPreferredLocale(Locale.US)
                .build()
        ).await()
    } finally {
        extractor.close()
    }
    val times = annotations.mapNotNull { annotation ->
        annotation.entities.firstNotNullOfOrNull { it.asDateTimeEntity() }?.let {
            FoundTime(
                annotation.annotatedText,
                EventFinder.localTime(it.timestampMillis),
                it.dateTimeGranularity >= DateTimeEntity.GRANULARITY_HOUR
            )
        }
    }
    return FoundEvent(
        title = EventFinder.title(lines, annotations.map { it.annotatedText }),
        starts = EventFinder.starts(times, LocalDateTime.now()),
        place = annotations.firstOrNull { annotation ->
            annotation.entities.any { it.type == Entity.TYPE_ADDRESS }
        }?.annotatedText?.replace(Regex("\\s+"), " ")
    )
}

/** Opens the calendar app's new event screen; nothing is saved until the user saves it there. */
private fun addToCalendar(
    context: Context,
    event: FoundEvent,
    start: EventStart?,
    text: String
): Boolean {
    val insert = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.DESCRIPTION, text)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    event.title?.let { insert.putExtra(CalendarContract.Events.TITLE, it) }
    event.place?.let { insert.putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
    if (start != null) {
        // Calendars keep all-day events in UTC.
        val zone = if (start.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        insert
            .putExtra(
                CalendarContract.EXTRA_EVENT_BEGIN_TIME,
                start.at.atZone(zone).toInstant().toEpochMilli()
            )
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, start.allDay)
    }
    return try {
        context.startActivity(insert)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
