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
package com.google.jetpackcamera.core.camera.capability

/**
 * What this phone's cameras open to FilmMaster, as found by [CameraCapabilityChecker].
 *
 * @property device The phone model and Android version the report was made on.
 * @property sections The report, in the order it is shown: the FilmMaster checklist first,
 * then one section per camera.
 * @property json Every Camera2 characteristic of every camera, for sharing as a file.
 */
data class CameraCapabilityReport(
    val device: String,
    val sections: List<CapabilitySection>,
    val json: String
) {
    /** The report as plain text, one line per item. */
    fun toPlainText(): String = buildString {
        appendLine(device)
        for (section in sections) {
            appendLine()
            appendLine("== ${section.title} ==")
            for (item in section.items) {
                val mark = when (item.supported) {
                    true -> "[yes]"
                    false -> "[no] "
                    null -> "     "
                }
                append("$mark ${item.label}")
                if (item.detail != null) append(": ${item.detail}")
                appendLine()
            }
        }
    }
}

/** A titled group of [CapabilityItem]s. */
data class CapabilitySection(val title: String, val items: List<CapabilityItem>)

/**
 * One line of the report.
 *
 * @property supported Whether the phone offers it, or null for plain information.
 * @property detail The values behind the answer, such as an ISO range.
 */
data class CapabilityItem(val label: String, val supported: Boolean?, val detail: String? = null)
