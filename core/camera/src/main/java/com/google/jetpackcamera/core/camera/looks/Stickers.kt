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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.hypot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// FilmMaster: Phase 6, face stickers and doodles. Sticker art is drawn with vector paths in
// "face units": the origin is midway between the eyes, 1 is the distance between them, x points
// from one eye to the other and y points down the face. The nose tip is near y = 0.45, the base of the
// nose 0.6, the mouth 0.95 and the top of the head -1.45; the head is about 2.4 wide.

/** A sticker that can be worn on a face: one of [FaceSticker], or a [MySticker]. */
sealed interface LiveSticker {
    val label: String
}

/** The stickers Camera Tools offers. */
enum class FaceSticker(override val label: String) : LiveSticker {
    GLASSES("Glasses"),
    PARTY_HAT("Party Hat"),
    CROWN("Crown"),
    SANTA_HAT("Santa Hat"),
    BUNNY("Bunny"),
    CAT("Cat"),
    PUPPY("Puppy"),
    MUSTACHE("Mustache"),
    HEART_EYES("Heart Eyes")
}

/** A point; what it is measured in depends on where it's used. */
data class DoodlePoint(val x: Float, val y: Float)

/**
 * One finger stroke. [onFace] strokes are in face units and follow every face; the others are
 * fractions of the picture as the upright phone sees it (not mirrored), with [width] a fraction
 * of its width.
 */
data class DoodleStroke(
    val points: List<DoodlePoint>,
    val color: Int,
    val width: Float,
    val onFace: Boolean
)

/**
 * Where a face is: the point between the eyes, and the vector from one eye to the other as if the
 * face looked straight at the camera. [across] and [down] are how much the face is foreshortened
 * by turning and nodding, [turn] is how far it looks along the eye vector (-1 to 1), and [lean] is
 * how far the nose, and what's below it, moves that way for each step down the face.
 */
data class FaceFrame(
    val x: Float,
    val y: Float,
    val ux: Float,
    val uy: Float,
    val across: Float = 1f,
    val down: Float = 1f,
    val turn: Float = 0f,
    val lean: Float = 0f
) {
    /** The distance between the eyes. */
    val unit: Float get() = hypot(ux, uy)

    /** ([px], [py]) in face units. */
    fun toFace(px: Float, py: Float): DoodlePoint {
        val dx = px - x
        val dy = py - y
        val square = ux * ux + uy * uy
        val a = (dx * ux + dy * uy) / square
        val b = (dy * ux - dx * uy) / square
        return DoodlePoint((a - lean * b) / across, b / down)
    }

    /** The point ([fx], [fy]) in face units, back in the picture. */
    fun fromFace(fx: Float, fy: Float) = place(fx * across + lean * fy * down, fy * down)

    /** The same for things worn on the head, whose middle is behind the eyes. */
    fun fromHead(fx: Float, fy: Float) = place(fx + headShift, fy)

    /** How far the head's middle is from the eyes' along the eye vector, in face units. */
    val headShift: Float get() = -turn * HEAD_DEPTH

    private fun place(a: Float, b: Float) = DoodlePoint(x + a * ux - b * uy, y + a * uy + b * ux)

    private companion object {
        const val HEAD_DEPTH = 1.1f
    }
}

/** The stickers and doodles in use. Both start empty every time the app opens. */
object Stickers {
    private val _sticker = MutableStateFlow<LiveSticker?>(null)
    val sticker: StateFlow<LiveSticker?> = _sticker.asStateFlow()

    private val _strokes = MutableStateFlow<List<DoodleStroke>>(emptyList())
    val strokes: StateFlow<List<DoodleStroke>> = _strokes.asStateFlow()

    private val _drawing = MutableStateFlow(false)

    /** True while the drawing screen is open: faces are tracked so strokes can stick to them. */
    val drawing: StateFlow<Boolean> = _drawing.asStateFlow()

    /** The faces in the live picture, in its upright, unmirrored pixels, and that picture's size. */
    @Volatile
    internal var liveFaces: LiveFaces = LiveFaces(emptyList(), 1f, 1f)

    internal class LiveFaces(val faces: List<FaceFrame>, val width: Float, val height: Float)

    fun select(sticker: LiveSticker?) {
        _sticker.value = sticker
    }

    fun setDrawing(on: Boolean) {
        _drawing.value = on
    }

    /**
     * Adds a stroke drawn on the viewfinder; [points] and [width] are fractions of it. It sticks
     * to the nearest face when it starts on or near one, else it stays put in the picture.
     */
    fun addStroke(points: List<DoodlePoint>, width: Float, color: Int) {
        if (points.isEmpty()) return
        val mirrored = Upright.viewMirrored
        val upright = points.map { if (mirrored) DoodlePoint(1f - it.x, it.y) else it }
        val live = liveFaces
        // Plain distance from the eyes, so a face turned to the side is as easy to hit.
        fun reach(face: FaceFrame) = hypot(
            upright[0].x * live.width - face.x,
            upright[0].y * live.height - face.y
        ) / face.unit
        val face = live.faces.minByOrNull(::reach)?.takeIf { reach(it) < FACE_REACH }
        val stroke = if (face == null) {
            DoodleStroke(upright, color, width, onFace = false)
        } else {
            DoodleStroke(
                upright.map { face.toFace(it.x * live.width, it.y * live.height) },
                color,
                width * live.width / face.unit,
                onFace = true
            )
        }
        _strokes.update { it + stroke }
    }

    fun undo() = _strokes.update { it.dropLast(1) }

    fun clearDoodle() {
        _strokes.value = emptyList()
    }

    /** A stroke starting this many eye distances from the eyes, or closer, sticks to the face. */
    private const val FACE_REACH = 3f
}

/** Draws stickers and strokes on a canvas already set to the units they are in. */
internal object StickerArt {
    /** Whether [sticker] has a part worn on the head: a hat or ears. */
    fun hasHeadPart(sticker: LiveSticker?) = when (sticker) {
        FaceSticker.PARTY_HAT, FaceSticker.CROWN, FaceSticker.SANTA_HAT,
        FaceSticker.BUNNY, FaceSticker.CAT, FaceSticker.PUPPY -> true
        else -> false
    }

    /** Hats and ears, placed by [FaceFrame.fromHead]. */
    fun drawHead(canvas: Canvas, sticker: LiveSticker?) {
        when (sticker) {
            FaceSticker.PARTY_HAT -> lowered(canvas, 0.25f) { partyHat(canvas) }
            FaceSticker.CROWN -> lowered(canvas, 0.3f) { crown(canvas) }
            FaceSticker.SANTA_HAT -> lowered(canvas, 0.35f) { santaHat(canvas) }
            FaceSticker.BUNNY -> lowered(canvas, 0.15f) { bunnyEars(canvas) }
            FaceSticker.CAT -> lowered(canvas, 0.15f) { catEars(canvas) }
            FaceSticker.PUPPY -> lowered(canvas, 0.2f) { puppyEars(canvas) }
            else -> {}
        }
    }

    /** What is on the face itself, placed by [FaceFrame.fromFace]. */
    fun drawFace(canvas: Canvas, sticker: LiveSticker?, strokes: List<DoodleStroke>) {
        when (sticker) {
            is MySticker -> cutout(canvas, sticker.picture, oval(0f, -0.1f, 1.6f, 2f))
            FaceSticker.GLASSES -> glasses(canvas)
            FaceSticker.MUSTACHE -> lowered(canvas, -0.08f) { mustache(canvas) }
            FaceSticker.HEART_EYES -> heartEyes(canvas)
            FaceSticker.BUNNY -> lowered(canvas, -0.08f) { bunnyFace(canvas) }
            FaceSticker.CAT -> lowered(canvas, -0.08f) { catFace(canvas) }
            FaceSticker.PUPPY -> lowered(canvas, -0.08f) { puppyFace(canvas) }
            else -> {}
        }
        strokes.forEach { stroke(canvas, it.points, it.color, it.width) }
    }

    /** [sticker] by itself, about 1 wide with its middle at the origin, for putting on a photo. */
    fun drawOnce(canvas: Canvas, sticker: LiveSticker) {
        if (sticker is MySticker) {
            cutout(canvas, sticker.picture, oval(0f, 0f, 0.5f, 0.5f))
            return
        }
        val box = when (sticker) {
            FaceSticker.PARTY_HAT -> RectF(-1f, -3.7f, 1f, -1f)
            FaceSticker.CROWN -> RectF(-1.45f, -2.95f, 1.45f, -1f)
            FaceSticker.SANTA_HAT -> RectF(-1.45f, -3.2f, 2.2f, -0.95f)
            FaceSticker.BUNNY -> RectF(-1.5f, -3.7f, 1.5f, 1.4f)
            FaceSticker.CAT, FaceSticker.PUPPY -> RectF(-1.7f, -2.4f, 1.7f, 1.4f)
            FaceSticker.MUSTACHE -> RectF(-0.9f, 0.4f, 0.9f, 1.2f)
            else -> RectF(-1.25f, -0.7f, 1.25f, 0.7f)
        }
        canvas.save()
        canvas.scale(1f / box.width(), 1f / box.width())
        canvas.translate(-box.centerX(), -box.centerY())
        drawHead(canvas, sticker)
        drawFace(canvas, sticker, emptyList())
        canvas.restore()
    }

    /** [picture] as large as fits in [box], in its middle. */
    private fun cutout(canvas: Canvas, picture: Bitmap, box: RectF) {
        val scale = minOf(box.width() / picture.width, box.height() / picture.height)
        canvas.drawBitmap(
            picture,
            null,
            oval(
                box.centerX(), box.centerY(), picture.width * scale / 2, picture.height * scale / 2
            ),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        )
    }

    private inline fun lowered(canvas: Canvas, by: Float, draw: () -> Unit) {
        canvas.save()
        canvas.translate(0f, by)
        draw()
        canvas.restore()
    }

    /** A smooth line through [points]; one point makes a dot. */
    fun stroke(canvas: Canvas, points: List<DoodlePoint>, color: Int, width: Float) {
        val paint = line(color, width)
        if (points.size == 1) {
            canvas.drawCircle(points[0].x, points[0].y, width / 2f, fill(color))
            return
        }
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) {
                val a = points[i - 1]
                val b = points[i]
                quadTo(a.x, a.y, (a.x + b.x) / 2f, (a.y + b.y) / 2f)
            }
            lineTo(points.last().x, points.last().y)
        }
        canvas.drawPath(path, paint)
    }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun line(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun shade(x0: Float, y0: Float, x1: Float, y1: Float, from: Int, to: Int) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(x0, y0, x1, y1, from, to, Shader.TileMode.CLAMP)
        }

    /** Draws [side] for the right half, then mirrored for the left. */
    private inline fun bothSides(canvas: Canvas, side: () -> Unit) {
        side()
        canvas.save()
        canvas.scale(-1f, 1f)
        side()
        canvas.restore()
    }

    private fun oval(cx: Float, cy: Float, rx: Float, ry: Float) =
        RectF(cx - rx, cy - ry, cx + rx, cy + ry)

    private fun glasses(canvas: Canvas) {
        val frame = line(Color.rgb(20, 20, 22), 0.09f)
        bothSides(canvas) {
            val lens = RectF(0.1f, -0.3f, 0.95f, 0.42f)
            canvas.drawRoundRect(
                lens, 0.28f, 0.28f,
                shade(0f, -0.3f, 0f, 0.42f, Color.argb(235, 18, 20, 34), Color.argb(190, 70, 60, 95))
            )
            canvas.drawRoundRect(lens, 0.28f, 0.28f, frame)
            canvas.drawLine(0.95f, -0.08f, 1.25f, -0.14f, frame)
            canvas.drawLine(0.28f, 0.02f, 0.45f, -0.16f, line(Color.argb(150, 255, 255, 255), 0.06f))
        }
        canvas.drawLine(-0.12f, -0.04f, 0.12f, -0.04f, frame)
    }

    private fun partyHat(canvas: Canvas) {
        val cone = Path().apply {
            moveTo(-0.85f, -1.3f)
            quadTo(0f, -1.05f, 0.85f, -1.3f)
            lineTo(0f, -3.4f)
            close()
        }
        canvas.drawPath(
            cone, shade(-0.8f, 0f, 0.8f, 0f, Color.rgb(255, 64, 129), Color.rgb(170, 60, 230))
        )
        canvas.save()
        canvas.clipPath(cone)
        val stripe = line(Color.rgb(255, 214, 0), 0.16f)
        for (i in 0..3) {
            val y = -1.45f - i * 0.55f
            canvas.drawLine(-1f, y, 1f, y - 0.45f, stripe)
        }
        canvas.restore()
        for (i in 0 until 9) {
            val t = -1f + i * 0.25f
            canvas.drawCircle(t * 0.85f, -1.18f - 0.12f * t * t, 0.13f, fill(Color.WHITE))
        }
        canvas.drawCircle(0f, -3.4f, 0.27f, fill(Color.rgb(255, 214, 0)))
        canvas.drawCircle(-0.08f, -3.48f, 0.09f, fill(Color.argb(170, 255, 255, 255)))
    }

    private fun crown(canvas: Canvas) {
        val shape = Path().apply {
            moveTo(-1.1f, -1.2f)
            quadTo(0f, -0.98f, 1.1f, -1.2f)
            lineTo(1.3f, -2.4f)
            lineTo(0.65f, -1.85f)
            lineTo(0f, -2.75f)
            lineTo(-0.65f, -1.85f)
            lineTo(-1.3f, -2.4f)
            close()
        }
        canvas.drawPath(
            shape, shade(0f, -2.7f, 0f, -1.1f, Color.rgb(255, 224, 90), Color.rgb(222, 150, 20))
        )
        canvas.drawPath(shape, line(Color.rgb(160, 100, 10), 0.05f))
        bothSides(canvas) {
            canvas.drawCircle(1.3f, -2.45f, 0.13f, fill(Color.rgb(255, 236, 150)))
            canvas.drawCircle(0.65f, -1.38f, 0.13f, fill(Color.rgb(40, 120, 235)))
        }
        canvas.drawCircle(0f, -2.8f, 0.15f, fill(Color.rgb(255, 236, 150)))
        canvas.drawOval(oval(0f, -1.42f, 0.17f, 0.21f), fill(Color.rgb(220, 25, 60)))
        canvas.drawCircle(-0.05f, -1.5f, 0.05f, fill(Color.argb(190, 255, 255, 255)))
    }

    private fun santaHat(canvas: Canvas) {
        val hat = Path().apply {
            moveTo(-1.15f, -1.3f)
            cubicTo(-1.05f, -2.7f, -0.2f, -3.3f, 0.7f, -2.95f)
            cubicTo(1.35f, -2.7f, 1.75f, -2.2f, 1.85f, -1.45f)
            cubicTo(1.5f, -1.95f, 1.25f, -2.05f, 1.02f, -2.05f)
            quadTo(1.18f, -1.7f, 1.15f, -1.3f)
            close()
        }
        canvas.drawPath(
            hat, shade(-1f, -3.2f, 1f, -1.2f, Color.rgb(238, 40, 48), Color.rgb(165, 12, 24))
        )
        val fur = fill(Color.rgb(250, 250, 252))
        for (i in 0 until 11) {
            val t = -1f + i * 0.2f
            canvas.drawCircle(t * 1.2f, -1.2f - 0.1f * t * t, 0.24f, fur)
        }
        canvas.drawCircle(1.88f, -1.3f, 0.3f, fur)
    }

    private fun bunnyEars(canvas: Canvas) {
        bothSides(canvas) {
            canvas.save()
            canvas.rotate(9f, 0.55f, -1.4f)
            canvas.drawOval(oval(0.55f, -2.5f, 0.36f, 1.2f), fill(Color.rgb(250, 248, 250)))
            canvas.drawOval(oval(0.55f, -2.4f, 0.19f, 0.92f), fill(Color.rgb(255, 170, 195)))
            canvas.restore()
        }
    }

    private fun bunnyFace(canvas: Canvas) {
        whiskers(canvas, Color.argb(220, 255, 255, 255))
        nose(canvas, Color.rgb(255, 130, 165), 0.17f)
        val tooth = fill(Color.WHITE)
        bothSides(canvas) {
            canvas.drawRoundRect(RectF(0.01f, 1.06f, 0.18f, 1.36f), 0.05f, 0.05f, tooth)
        }
    }

    private fun catEars(canvas: Canvas) {
        bothSides(canvas) {
            canvas.drawPath(triangle(0.35f, -1.45f, 1.35f, -1.0f, 1.2f, -2.4f), fill(Color.rgb(45, 42, 50)))
            canvas.drawPath(triangle(0.6f, -1.45f, 1.18f, -1.18f, 1.1f, -2.05f), fill(Color.rgb(255, 160, 185)))
        }
    }

    private fun catFace(canvas: Canvas) {
        whiskers(canvas, Color.argb(230, 35, 32, 40))
        nose(canvas, Color.rgb(255, 120, 150), 0.16f)
    }

    private fun puppyEars(canvas: Canvas) {
        canvas.save()
        canvas.scale(0.88f, 0.9f)
        bothSides(canvas) {
            val ear = Path().apply {
                moveTo(0.7f, -1.5f)
                cubicTo(1.5f, -2.0f, 2.0f, -1.2f, 1.75f, 0.1f)
                cubicTo(1.65f, 0.55f, 1.25f, 0.4f, 1.25f, -0.1f)
                cubicTo(1.25f, -0.7f, 1.1f, -1.1f, 0.7f, -1.5f)
                close()
            }
            canvas.drawPath(
                ear, shade(0f, -1.8f, 0f, 0.4f, Color.rgb(150, 95, 55), Color.rgb(95, 55, 30))
            )
        }
        canvas.restore()
    }

    private fun puppyFace(canvas: Canvas) {
        bothSides(canvas) {
            canvas.drawCircle(0.42f, 0.95f, 0.035f, fill(Color.rgb(60, 40, 30)))
            canvas.drawCircle(0.55f, 0.85f, 0.035f, fill(Color.rgb(60, 40, 30)))
        }
        val tongue = RectF(-0.24f, 1.15f, 0.24f, 1.95f)
        canvas.drawRoundRect(tongue, 0.24f, 0.24f, fill(Color.rgb(245, 100, 130)))
        canvas.drawLine(0f, 1.2f, 0f, 1.65f, line(Color.rgb(205, 65, 100), 0.05f))
        nose(canvas, Color.rgb(28, 24, 26), 0.27f)
        canvas.drawOval(oval(-0.09f, 0.55f, 0.08f, 0.045f), fill(Color.argb(170, 255, 255, 255)))
    }

    private fun mustache(canvas: Canvas) {
        val paint = fill(Color.rgb(50, 32, 22))
        bothSides(canvas) {
            val half = Path().apply {
                moveTo(0f, 0.84f)
                cubicTo(0.2f, 0.7f, 0.5f, 0.78f, 0.68f, 0.92f)
                cubicTo(0.82f, 1.02f, 0.98f, 0.98f, 1.04f, 0.8f)
                cubicTo(1.12f, 1.12f, 0.82f, 1.3f, 0.52f, 1.2f)
                cubicTo(0.3f, 1.14f, 0.12f, 1.06f, 0f, 0.98f)
                close()
            }
            canvas.drawPath(half, paint)
        }
    }

    private fun heartEyes(canvas: Canvas) = bothSides(canvas) {
        canvas.save()
        canvas.translate(0.5f, 0f)
        canvas.scale(0.46f, 0.46f)
        val heart = Path().apply {
            moveTo(0f, 0.95f)
            cubicTo(-1.5f, -0.1f, -0.9f, -1.15f, 0f, -0.45f)
            cubicTo(0.9f, -1.15f, 1.5f, -0.1f, 0f, 0.95f)
            close()
        }
        canvas.drawPath(heart, shade(0f, -1f, 0f, 1f, Color.rgb(255, 70, 95), Color.rgb(205, 10, 50)))
        canvas.drawOval(oval(-0.5f, -0.4f, 0.17f, 0.12f), fill(Color.argb(170, 255, 255, 255)))
        canvas.restore()
    }

    private fun triangle(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) =
        Path().apply {
            moveTo(ax, ay)
            lineTo(bx, by)
            lineTo(cx, cy)
            close()
        }

    private fun nose(canvas: Canvas, color: Int, size: Float) {
        val path = Path().apply {
            moveTo(0f, 0.66f + size * 0.8f)
            cubicTo(-size * 1.7f, 0.66f, -size, 0.66f - size, 0f, 0.66f - size * 0.75f)
            cubicTo(size, 0.66f - size, size * 1.7f, 0.66f, 0f, 0.66f + size * 0.8f)
            close()
        }
        canvas.drawPath(path, fill(color))
    }

    private fun whiskers(canvas: Canvas, color: Int) {
        val paint = line(color, 0.035f)
        bothSides(canvas) {
            canvas.drawLine(0.45f, 0.78f, 1.4f, 0.58f, paint)
            canvas.drawLine(0.45f, 0.88f, 1.45f, 0.88f, paint)
            canvas.drawLine(0.45f, 0.98f, 1.4f, 1.18f, paint)
        }
    }
}
