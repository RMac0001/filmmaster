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

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Names a saved photo or video the way Pixel Camera does:
 * `[<prefix>_]<yyyyMMdd>_<HHmmssSSS>[.<label>][<extension>]`.
 *
 * The time is the phone's local time, on purpose; Pixel Camera uses UTC.
 *
 * @param label what kind of shot it is, such as `Panorama`.
 * @param extension the file's extension, with its dot.
 */
fun mediaFilename(
    label: String? = null,
    extension: String? = null,
    prefix: String = DefaultFilePathGenerator.DEFAULT_PREFIX,
    timeMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault()
): String {
    // Made anew each time: it isn't thread-safe, and a kept one would miss a time zone change.
    val format = SimpleDateFormat("yyyyMMdd_HHmmssSSS", Locale.US)
    format.timeZone = timeZone
    return buildString {
        if (prefix.isNotEmpty()) append(prefix).append('_')
        append(format.format(Date(timeMillis)))
        label?.let { append('.').append(it) }
        extension?.let { append(it) }
    }
}

/** The local date and time in the names of document and 3D scans. */
fun scanStamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
