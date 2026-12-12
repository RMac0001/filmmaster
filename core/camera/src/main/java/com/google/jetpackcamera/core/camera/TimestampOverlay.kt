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
package com.google.jetpackcamera.core.camera

import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.camera.core.CameraEffect
import androidx.camera.effects.OverlayEffect
import java.util.Date

private const val TAG = "TimestampOverlay"

/**
 * FilmMaster: draws the date/time stamp into recorded video frames (not the viewfinder). One
 * effect per camera session; the previous one is closed shortly after a new one is made.
 */
internal object TimestampOverlay {
    private val thread by lazy { HandlerThread("FilmMasterStamp").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private var current: OverlayEffect? = null

    @Synchronized
    fun create(): OverlayEffect {
        current?.let { old -> handler.postDelayed({ old.close() }, CLOSE_DELAY_MILLIS) }
        val effect = OverlayEffect(
            CameraEffect.VIDEO_CAPTURE,
            0,
            handler
        ) { error -> Log.w(TAG, "Video stamp error", error) }
        effect.setOnDrawListener { frame ->
            val canvas = frame.overlayCanvas
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val crop = frame.cropRect
            val rotation = frame.rotationDegrees
            val sideways = rotation % 180 != 0
            val uprightWidth = if (sideways) crop.height() else crop.width()
            val uprightHeight = if (sideways) crop.width() else crop.height()
            val text = stampText(Date())
            val size = minOf(uprightWidth, uprightHeight) * STAMP_TEXT_FRACTION
            val paint = stampPaint(size)
            canvas.save()
            // Draw in upright video coordinates, mapped back onto the sensor-oriented buffer.
            canvas.translate(crop.exactCenterX(), crop.exactCenterY())
            if (frame.isMirroring) canvas.scale(-1f, 1f)
            canvas.rotate(-rotation.toFloat())
            canvas.translate(-uprightWidth / 2f, -uprightHeight / 2f)
            canvas.drawText(
                text,
                uprightWidth - size - paint.measureText(text),
                uprightHeight - size,
                paint
            )
            canvas.restore()
            true
        }
        current = effect
        return effect
    }

    private const val CLOSE_DELAY_MILLIS = 2_000L
    private const val STAMP_TEXT_FRACTION = 0.035f
}
