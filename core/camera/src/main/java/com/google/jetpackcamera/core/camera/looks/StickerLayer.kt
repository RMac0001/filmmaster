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
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import android.util.Size
import com.google.android.gms.tasks.Tasks
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.framebuffer
import com.google.jetpackcamera.core.camera.portrait.texture2d
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

private const val TAG = "StickerLayer"

/** The stickers and doodles a photo gets, and how the phone was turned from portrait. */
internal data class PhotoStickers(
    val sticker: LiveSticker?,
    val strokes: List<DoodleStroke>,
    val turn: Int
) {
    /** Draws them on the finished, upright photo; [flipped] when it was saved mirrored. */
    fun drawOn(photo: Bitmap, flipped: Boolean) {
        val canvas = Canvas(photo)
        val faceStrokes = strokes.filter { it.onFace }
        if (sticker != null || faceStrokes.isNotEmpty()) {
            for (face in facesIn(photo)) {
                canvas.save()
                canvas.translate(face.x, face.y)
                canvas.rotate(Math.toDegrees(kotlin.math.atan2(face.uy, face.ux).toDouble()).toFloat())
                canvas.scale(face.unit, face.unit)
                val side = if (flipped) -1f else 1f
                canvas.save()
                canvas.translate(face.headShift, 0f)
                canvas.scale(side, 1f)
                StickerArt.drawHead(canvas, sticker)
                canvas.restore()
                canvas.concat(
                    android.graphics.Matrix().apply {
                        setValues(
                            floatArrayOf(
                                side * face.across, face.lean * face.down, 0f,
                                0f, face.down, 0f,
                                0f, 0f, 1f
                            )
                        )
                    }
                )
                StickerArt.drawFace(canvas, sticker, faceStrokes)
                canvas.restore()
            }
        }
        val w = photo.width.toFloat()
        val h = photo.height.toFloat()
        val sideways = turn % 180 != 0
        val portraitWidth = if (sideways) h else w
        val portraitHeight = if (sideways) w else h
        for (stroke in strokes.filterNot { it.onFace }) {
            val points = stroke.points.map {
                // Portrait viewfinder to the photo, which is turned with the phone.
                val p = Upright.toBuffer(
                    (it.x - 0.5f) * portraitWidth, (it.y - 0.5f) * portraitHeight, -turn
                )
                DoodlePoint(w / 2f + if (flipped) -p.x else p.x, h / 2f + p.y)
            }
            StickerArt.stroke(canvas, points, stroke.color, stroke.width * portraitWidth)
        }
    }

    private fun facesIn(photo: Bitmap): List<FaceFrame> {
        val scale = min(1f, PHOTO_ANALYSIS_SIDE.toFloat() / max(photo.width, photo.height))
        val small = Bitmap.createScaledBitmap(
            photo, (photo.width * scale).roundToInt(), (photo.height * scale).roundToInt(), true
        )
        val detector = detector(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
        return try {
            Tasks.await(detector.process(InputImage.fromBitmap(small, 0))).map {
                val f = it.frame()
                f.copy(x = f.x / scale, y = f.y / scale, ux = f.ux / scale, uy = f.uy / scale)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't find faces in the photo", e)
            emptyList()
        } finally {
            detector.close()
            if (small !== photo) small.recycle()
        }
    }

    private companion object {
        const val PHOTO_ANALYSIS_SIDE = 1280
    }
}

private fun detector(mode: Int): FaceDetector = FaceDetection.getClient(
    FaceDetectorOptions.Builder()
        .setPerformanceMode(mode)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
        .setMinFaceSize(MIN_FACE)
        .apply { if (mode == FaceDetectorOptions.PERFORMANCE_MODE_FAST) enableTracking() }
        .build()
)

private const val MIN_FACE = 0.08f

/** The distance between the eyes as a share of the face box, for a face turned to the side. */
private const val EYES_TO_BOX = 0.3f

/** How far down the face box the eyes are. */
private const val EYE_LINE = 0.4f

internal fun Face.frame(): FaceFrame {
    val eyes = getLandmark(FaceLandmark.LEFT_EYE)?.position to
        getLandmark(FaceLandmark.RIGHT_EYE)?.position
    val box = boundingBox
    val size = min(box.width(), box.height()) * EYES_TO_BOX
    val a = eyes.first
    val b = eyes.second
    if (a == null || b == null) {
        return FaceFrame(box.exactCenterX(), box.top + box.height() * EYE_LINE, size, 0f)
    }
    val x = (a.x + b.x) / 2f
    val y = (a.y + b.y) / 2f
    var dx = b.x - a.x
    var dy = b.y - a.y
    // Which eye is called left doesn't matter: the nose is always below them.
    val nose = getLandmark(FaceLandmark.NOSE_BASE)?.position
    val upsideDown = if (nose != null) dx * (nose.y - y) - dy * (nose.x - x) < 0f else dx < 0f
    if (upsideDown) {
        dx = -dx
        dy = -dy
    }
    val length = hypot(dx, dy).coerceAtLeast(1e-3f)
    val yaw = Math.toRadians(headEulerAngleY.toDouble()).toFloat()
    val across = cos(yaw).coerceIn(MIN_ACROSS, 1f)
    // The eyes look closer together on a turned face; the box keeps a side view from exploding.
    val unit = (length / across).coerceIn(size * 0.8f, size * 1.5f)
    val ex = dx / length
    val ey = dy / length
    val noseAcross = if (nose == null) 0f else (nose.x - x) * ex + (nose.y - y) * ey
    val noseDown = if (nose == null) NOSE_LINE else ((nose.y - y) * ex - (nose.x - x) * ey) / unit
    return FaceFrame(
        x, y, ex * unit, ey * unit,
        across = across,
        down = (noseDown / NOSE_LINE).coerceIn(0.7f, 1.35f),
        turn = abs(sin(yaw)) * sign(noseAcross),
        lean = (noseAcross / unit / noseDown.coerceAtLeast(0.2f)).coerceIn(-1f, 1f)
    )
}

/** Where ML Kit puts the nose in face units, on a face looking straight ahead. */
private const val NOSE_LINE = 0.45f
private const val MIN_ACROSS = 0.4f

/**
 * FilmMaster: finds faces in the live picture and draws the sticker and doodles over it. Faces
 * are kept in the sensor's pixels, so one tracker serves the viewfinder and the video whichever
 * way they are turned. Everything runs on the effect's GL thread.
 */
internal class StickerLayer(private val executor: Executor) {
    private class Tracked(val id: Int?, val frame: FaceFrame)

    private val finder = detector(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
    private var finding = false
    private var closed = false
    private var frameCount = 0L
    private var missed = 0
    private var faces: List<Tracked> = emptyList()

    private var analysisProgram = 0
    private var analysisTexture = 0
    private var analysisFramebuffer = 0
    private var analysisSize = Size(0, 0)
    private var pixels: ByteBuffer? = null

    private var layerProgram = 0
    private var headTexture = 0
    private var headContent: LiveSticker? = null
    private var faceTexture = 0
    private var faceContent: Pair<LiveSticker?, List<DoodleStroke>>? = null
    private var pictureTexture = 0
    private var pictureContent: List<DoodleStroke>? = null
    private val corners: FloatBuffer = ByteBuffer.allocateDirect(CORNER_FLOATS * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val inverse = FloatArray(16)

    private val active: Boolean
        get() = Stickers.sticker.value != null || Stickers.strokes.value.isNotEmpty()

    /** Looks for faces in the frame now in [cameraTexture], when the last search is done. */
    fun track(core: EglCore, cameraTexture: Int, buffer: Size, framing: Boolean = false) {
        val needed = framing || Stickers.sticker.value != null || Stickers.drawing.value ||
            Stickers.strokes.value.any { it.onFace }
        if (!needed) {
            faces = emptyList()
            return
        }
        if (finding || frameCount++ % ANALYSIS_EVERY != 0L) return
        val degrees = Upright.shotRotation()
        val sideways = degrees % 180 != 0
        val scale = ANALYSIS_SIDE.toFloat() / max(buffer.width, buffer.height)
        val w = ((if (sideways) buffer.height else buffer.width) * scale).roundToInt()
        val h = ((if (sideways) buffer.width else buffer.height) * scale).roundToInt()
        prepareAnalysis(core, Size(w, h))

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, analysisFramebuffer)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(analysisProgram)
        bindSampler(analysisProgram, "cam", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        val right = Upright.toBuffer(1f, 0f, degrees)
        val down = Upright.toBuffer(0f, 1f, degrees)
        GLES30.glUniform4f(
            GLES30.glGetUniformLocation(analysisProgram, "axes"), right.x, right.y, down.x, down.y
        )
        core.draw(analysisProgram)
        val bytes = pixels!!
        bytes.rewind()
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        bytes.rewind()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(bytes)

        finding = true
        finder.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener(executor) { found ->
                if (!closed) update(found, w, h, scale, degrees, buffer)
            }
            .addOnCompleteListener(executor) {
                finding = false
                bitmap.recycle()
            }
    }

    private fun update(found: List<Face>, w: Int, h: Int, scale: Float, degrees: Int, buffer: Size) {
        // A face can drop out for a reading or two; hold the sticker still meanwhile.
        if (found.isEmpty() && faces.isNotEmpty() && ++missed < HOLD_READINGS) return
        missed = 0
        faces = found.map { face ->
            val f = face.frame()
            val center = Upright.toBuffer(
                (f.x - w / 2f) / scale, (f.y - h / 2f) / scale, degrees
            )
            val across = Upright.toBuffer(f.ux / scale, f.uy / scale, degrees)
            val now = f.copy(
                x = center.x + buffer.width / 2f,
                y = center.y + buffer.height / 2f,
                ux = across.x,
                uy = across.y
            )
            val before = faces.firstOrNull { it.id != null && it.id == face.trackingId }?.frame
            Tracked(face.trackingId, if (before == null) now else ease(before, now))
        }
        publish(buffer)
    }

    /** Steadies small jitter but follows real movement at once. */
    private fun ease(before: FaceFrame, now: FaceFrame): FaceFrame {
        val moved = hypot(now.x - before.x, now.y - before.y) / now.unit
        val t = (MIN_EASE + moved * EASE_GAIN).coerceAtMost(1f)
        fun mix(a: Float, b: Float) = a + (b - a) * t
        return FaceFrame(
            mix(before.x, now.x), mix(before.y, now.y),
            mix(before.ux, now.ux), mix(before.uy, now.uy),
            mix(before.across, now.across), mix(before.down, now.down), mix(before.turn, now.turn),
            mix(before.lean, now.lean)
        )
    }

    /** The faces in the sensor's pixels, for Selfie Framing. */
    fun frames(): List<FaceFrame> = faces.map { it.frame }

    /** Tells the drawing screen where the faces are in the portrait viewfinder, unmirrored. */
    private fun publish(buffer: Size) {
        val degrees = Upright.viewRotation
        val sideways = degrees % 180 != 0
        val w = (if (sideways) buffer.height else buffer.width).toFloat()
        val h = (if (sideways) buffer.width else buffer.height).toFloat()
        Stickers.liveFaces = Stickers.LiveFaces(
            faces.map { it.frame }.map {
                // Turning forward by the angle is turning back by its negative.
                val c = Upright.toBuffer(it.x - buffer.width / 2f, it.y - buffer.height / 2f, -degrees)
                val u = Upright.toBuffer(it.ux, it.uy, -degrees)
                it.copy(x = c.x + w / 2f, y = c.y + h / 2f, ux = u.x, uy = u.y)
            },
            w,
            h
        )
    }

    /**
     * Draws over the frame just drawn; [matrix] is the one it was drawn with and [whole] the one
     * without Selfie Framing's crop, for doodles that stay put on the screen.
     */
    fun draw(
        core: EglCore,
        output: Size,
        matrix: FloatArray,
        buffer: Size,
        whole: FloatArray = matrix
    ) {
        if (!active) return
        if (layerProgram == 0) layerProgram = core.program(QUAD_VERTEX, QUAD_FRAGMENT)
        Matrix.invertM(inverse, 0, matrix, 0)
        GLES30.glViewport(0, 0, output.width, output.height)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(layerProgram)

        val strokes = Stickers.strokes.value
        val sticker = Stickers.sticker.value
        if (faces.isNotEmpty() && StickerArt.hasHeadPart(sticker)) {
            if (sticker != headContent) {
                headContent = sticker
                headTexture = uploadFace(headTexture) { StickerArt.drawHead(it, sticker) }
            }
            bindSampler(layerProgram, "layer", 0, GLES30.GL_TEXTURE_2D, headTexture)
            for (face in faces) faceQuad(buffer) { x, y -> face.frame.fromHead(x, y) }
        }
        val onFace = sticker to strokes.filter { it.onFace }
        if (faces.isNotEmpty() && (sticker != null || onFace.second.isNotEmpty())) {
            if (onFace != faceContent) {
                faceContent = onFace
                faceTexture = uploadFace(faceTexture) {
                    StickerArt.drawFace(it, onFace.first, onFace.second)
                }
            }
            bindSampler(layerProgram, "layer", 0, GLES30.GL_TEXTURE_2D, faceTexture)
            for (face in faces) faceQuad(buffer) { x, y -> face.frame.fromFace(x, y) }
        }

        val onPicture = strokes.filterNot { it.onFace }
        if (onPicture.isNotEmpty()) {
            val sideways = Upright.viewRotation % 180 != 0
            val w = PICTURE_WIDTH
            val h = if (sideways) w * buffer.width / buffer.height else w * buffer.height / buffer.width
            if (onPicture != pictureContent) {
                pictureContent = onPicture
                pictureTexture = upload(pictureTexture, w, h) { canvas ->
                    onPicture.forEach { stroke ->
                        val points = stroke.points.map { DoodlePoint(it.x * w, it.y * h) }
                        StickerArt.stroke(canvas, points, stroke.color, stroke.width * w)
                    }
                }
            }
            bindSampler(layerProgram, "layer", 0, GLES30.GL_TEXTURE_2D, pictureTexture)
            Matrix.invertM(inverse, 0, whole, 0)
            quad { u, v ->
                Upright.toBuffer(u - 0.5f, v - 0.5f, Upright.viewRotation)
                    .let { DoodlePoint(it.x + 0.5f, it.y + 0.5f) }
            }
        }
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private inline fun uploadFace(texture: Int, draw: (Canvas) -> Unit): Int =
        upload(texture, FACE_WIDTH, FACE_HEIGHT) { canvas ->
            canvas.scale(FACE_SCALE, FACE_SCALE)
            canvas.translate(FACE_SIDE, FACE_UP)
            draw(canvas)
        }

    /** Draws a layer made by [uploadFace]; [at] turns face units into the sensor's pixels. */
    private inline fun faceQuad(buffer: Size, at: (Float, Float) -> DoodlePoint) = quad { u, v ->
        at(-FACE_SIDE + u * 2 * FACE_SIDE, -FACE_UP + v * (FACE_UP + FACE_DOWN))
            .let { DoodlePoint(it.x / buffer.width, it.y / buffer.height) }
    }

    /** Draws the bound layer with its corner (u, v) at [place], a fraction of the sensor's picture. */
    private inline fun quad(place: (Float, Float) -> DoodlePoint) {
        corners.rewind()
        for (v in 0..1) for (u in 0..1) {
            val p = place(u.toFloat(), v.toFloat())
            val x = inverse[0] * p.x + inverse[4] * p.y + inverse[12]
            val y = inverse[1] * p.x + inverse[5] * p.y + inverse[13]
            corners.put(x * 2f - 1f).put(y * 2f - 1f).put(u.toFloat()).put(v.toFloat())
        }
        val pos = GLES30.glGetAttribLocation(layerProgram, "pos")
        val tex = GLES30.glGetAttribLocation(layerProgram, "tex")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glEnableVertexAttribArray(pos)
        GLES30.glEnableVertexAttribArray(tex)
        corners.position(0)
        GLES30.glVertexAttribPointer(pos, 2, GLES30.GL_FLOAT, false, STRIDE, corners)
        corners.position(2)
        GLES30.glVertexAttribPointer(tex, 2, GLES30.GL_FLOAT, false, STRIDE, corners)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(pos)
        GLES30.glDisableVertexAttribArray(tex)
    }

    private inline fun upload(texture: Int, w: Int, h: Int, draw: (Canvas) -> Unit): Int {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        val id = if (texture != 0) {
            texture
        } else {
            IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        textureParameters(GLES30.GL_TEXTURE_2D)
        // Mipmaps keep the art's edges smooth on a small face.
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR
        )
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bitmap.recycle()
        return id
    }

    private fun prepareAnalysis(core: EglCore, size: Size) {
        if (analysisProgram == 0) analysisProgram = core.program(ANALYSIS)
        if (size == analysisSize) return
        if (analysisTexture != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(analysisFramebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(analysisTexture), 0)
        }
        analysisTexture = texture2d(
            GLES30.GL_RGBA8, size.width, size.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
        )
        analysisFramebuffer = framebuffer(analysisTexture)
        analysisSize = size
        pixels = ByteBuffer.allocateDirect(size.width * size.height * 4)
            .order(ByteOrder.nativeOrder())
    }

    /** Closes the face finder. The GL objects go with their context. */
    fun close() {
        closed = true
        finder.close()
        Stickers.liveFaces = Stickers.LiveFaces(emptyList(), 1f, 1f)
    }

    private companion object {
        const val ANALYSIS_EVERY = 1L
        const val ANALYSIS_SIDE = 480
        const val HOLD_READINGS = 5
        const val MIN_EASE = 0.35f
        const val EASE_GAIN = 6f

        // The face layer's reach in face units, and its pixels per unit.
        const val FACE_SIDE = 4f
        const val FACE_UP = 5f
        const val FACE_DOWN = 4f
        const val FACE_SCALE = 128f
        const val FACE_WIDTH = (FACE_SIDE * 2 * FACE_SCALE).toInt()
        const val FACE_HEIGHT = ((FACE_UP + FACE_DOWN) * FACE_SCALE).toInt()
        const val PICTURE_WIDTH = 1080

        const val CORNER_FLOATS = 16
        const val STRIDE = 4 * Float.SIZE_BYTES

        const val ANALYSIS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
uniform samplerExternalOES cam;
uniform vec4 axes;
out vec4 color;
void main() {
    vec2 p = uv - 0.5;
    color = vec4(texture(cam, 0.5 + p.x * axes.xy + p.y * axes.zw).rgb, 1.0);
}
"""
        const val QUAD_VERTEX = """#version 300 es
in vec2 pos;
in vec2 tex;
out vec2 uv;
void main() {
    uv = tex;
    gl_Position = vec4(pos, 0.0, 1.0);
}
"""
        const val QUAD_FRAGMENT = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D layer;
out vec4 color;
void main() {
    color = texture(layer, uv);
}
"""
    }
}
