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
package com.google.jetpackcamera.model

/** FilmMaster: how Time Lapse takes its frames. */
enum class TimeLapseStyle {
    /** One frame every speed / 30 seconds at normal exposure. */
    STANDARD,

    /** Standard, steadied for walking: stabilization, and the steadiest frame of each slot. */
    HYPERLAPSE,

    /** Long exposures for dark scenes; every frame is kept. */
    NIGHT,

    /** Long exposures blended so moving stars leave trails; also saves a final still. */
    STAR_TRAILS
}
