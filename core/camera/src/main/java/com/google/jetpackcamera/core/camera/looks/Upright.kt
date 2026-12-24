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
package com.google.jetpackcamera.core.camera.looks

/**
 * FilmMaster: how the sensor's picture sits in the shots of the open camera, set each time the
 * camera is bound. Turns are clockwise degrees that make the sensor's picture upright.
 */
internal object Upright {
    /** For the saved video or photo, following how the phone is held. */
    @Volatile
    var shotRotation: () -> Int = { 0 }

    /** Whether the saved video is mirrored (the front camera's Mirror setting). */
    @Volatile
    var videoMirrored = false

    /** For the viewfinder, which stays in portrait. */
    @Volatile
    var viewRotation = 0

    /** Whether the viewfinder is mirrored (the front camera's always is). */
    @Volatile
    var viewMirrored = false

    /**
     * A point measured from the middle of the upright picture, in the sensor's picture: undo the
     * mirror, then turn back by [degrees]. Both have y pointing down.
     */
    fun toBuffer(x: Float, y: Float, degrees: Int, mirrored: Boolean = false): DoodlePoint {
        val mx = if (mirrored) -x else x
        return when (((degrees % 360) + 360) % 360) {
            90 -> DoodlePoint(y, -mx)
            180 -> DoodlePoint(-mx, -y)
            270 -> DoodlePoint(-y, mx)
            else -> DoodlePoint(mx, y)
        }
    }
}
