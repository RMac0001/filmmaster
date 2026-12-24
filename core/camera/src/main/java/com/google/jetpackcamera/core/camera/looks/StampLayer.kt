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

import kotlin.math.sign
import kotlin.math.abs
import android.graphics.Bitmap
import android.graphics.Canvas
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Size
import com.google.jetpackcamera.core.camera.FilmMasterVideo
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import com.google.jetpackcamera.core.camera.stampPaint
import com.google.jetpackcamera.core.camera.stampText
import java.util.Date
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * FilmMaster: the date/time stamp, drawn by the camera effects that draw the video. An effect
 * for both the viewfinder and the video gets one shared stream, as the sensor sees it, which
 * CameraX only later turns and mirrors; a video-only effect draws frames already turned. So the
 * stamp is placed by where the sensor's picture lies in the frame. It is drawn only while
 * recording, because a shared stream shows it in the viewfinder too.
 */
internal class StampLayer {
    private var program = 0
    private var texture = 0
    private var text = ""
    private var shortSide = 0
    private var size = Size(1, 1)

    /**
     * Draws the stamp over the frame just drawn, if the switch is on. [frame] is the matrix the
     * camera picture was drawn with (CameraX's SurfaceOutput matrix).
     */
    fun draw(core: EglCore, output: Size, frame: FloatArray) {
        if (!FilmMasterVideo.timestamp || !recording) return
        if (program == 0) program = core.program(LookShaders.LAYER)
        val now = stampText(Date())
        val side = minOf(output.width, output.height)
        if (now != text || side != shortSide) {
            text = now
            shortSide = side
            upload(side * TEXT_FRACTION)
        }
        // Where the upright video's right and down directions point in this frame (y down).
        val degrees = Upright.shotRotation()
        val mirrored = Upright.videoMirrored
        val right = toFrame(Upright.toBuffer(1f, 0f, degrees, mirrored), frame)
        val down = toFrame(Upright.toBuffer(0f, 1f, degrees, mirrored), frame)
        val turned = right.first == 0
        val margin = (side * TEXT_FRACTION).toInt()
        // The stamp's center from the middle of the upright video, then in this frame.
        val uprightWidth = if (turned) output.height else output.width
        val uprightHeight = if (turned) output.width else output.height
        val across = (uprightWidth - size.width) / 2 - margin
        val below = (uprightHeight - size.height) / 2 - margin / 2
        val x = right.first * across + down.first * below
        val y = right.second * across + down.second * below
        val w = if (turned) size.height else size.width
        val h = if (turned) size.width else size.height
        GLES30.glViewport(
            output.width / 2 + x - w / 2, output.height / 2 - y - h / 2, w, h
        )
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(program)
        bindSampler(program, "layer", 0, GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform4f(
            GLES30.glGetUniformLocation(program, "axes"),
            right.first.toFloat(),
            right.second.toFloat(),
            down.first.toFloat(),
            down.second.toFloat()
        )
        core.draw(program)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun upload(textSize: Float) {
        val paint = stampPaint(textSize)
        val metrics = paint.fontMetrics
        val pad = textSize * SHADOW_ROOM
        val bitmap = Bitmap.createBitmap(
            ceil(paint.measureText(text) + 2 * pad).toInt(),
            ceil(metrics.descent - metrics.ascent + 2 * pad).toInt(),
            Bitmap.Config.ARGB_8888
        )
        Canvas(bitmap).drawText(text, pad, pad - metrics.ascent, paint)
        if (texture == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            texture = ids[0]
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        textureParameters(GLES30.GL_TEXTURE_2D)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        size = Size(bitmap.width, bitmap.height)
        bitmap.recycle()
    }

    companion object {
        private const val TEXT_FRACTION = 0.035f
        private const val SHADOW_ROOM = 0.25f

        /** True from the start of a recording to its end. */
        @Volatile
        var recording = false

        /**
         * The unit direction [d] of the sensor's picture, in a frame drawn with [matrix], which
         * takes the frame's coordinates (y up) to the sensor's (y down).
         */
        internal fun toFrame(d: DoodlePoint, matrix: FloatArray): Pair<Int, Int> {
            fun unit(v: Float) = if (abs(v) < 0.1f) 0 else sign(v).toInt()
            val x = d.x.roundToInt()
            val y = d.y.roundToInt()
            return (unit(matrix[0]) * x + unit(matrix[1]) * y) to
                -(unit(matrix[4]) * x + unit(matrix[5]) * y)
        }
    }
}
