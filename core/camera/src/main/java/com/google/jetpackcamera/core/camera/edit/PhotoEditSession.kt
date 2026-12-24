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
package com.google.jetpackcamera.core.camera.edit

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.opengl.GLES30
import android.opengl.GLUtils
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.google.jetpackcamera.core.camera.FilmMasterPhoto
import com.google.jetpackcamera.core.camera.looks.FilterParams
import com.google.jetpackcamera.core.camera.looks.lutTexture
import com.google.jetpackcamera.core.camera.looks.uploadLut
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.framebuffer
import com.google.jetpackcamera.core.camera.portrait.texture2d
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * FilmMaster: one photo open in the editor. Everything is drawn on the GPU, on a thread of its own:
 * small for the screen, full size for saving. The original file is only ever read.
 */
class PhotoEditSession private constructor(
    private val original: ByteArray,
    private val full: Bitmap
) {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    val width: Int get() = full.width
    val height: Int get() = full.height

    // Used on [thread] only.
    private var gl: Gl? = null

    private class Gl(preview: Bitmap) {
        val egl = EglCore()
        val program = egl.program(EditShaders.PHOTO)
        val lut = lutTexture()
        var lutFor: FilterParams? = null
        val source = upload(preview)
    }

    /**
     * The photo with [edit], no side longer than [maxSide]. With [whole] the cut is left out, for
     * the Crop tab.
     */
    suspend fun render(edit: PhotoEdit, maxSide: Int, whole: Boolean = false): Bitmap =
        withContext(thread) {
            val now = gl ?: Gl(scaledPreview()).also { gl = it }
            val shown = if (whole) {
                edit.copy(geometry = edit.geometry.copy(crop = CropRect.FULL))
            } else {
                edit
            }
            draw(now, now.source, shown, maxSide)
        }

    /** Saves the photo with [edit] as a new JPEG and returns it. Throws if it fails. */
    suspend fun save(context: Context, edit: PhotoEdit): Uri {
        val finished = withContext(thread) {
            val now = gl ?: Gl(scaledPreview()).also { gl = it }
            val texture = upload(full)
            try {
                draw(now, texture, edit, Int.MAX_VALUE)
            } finally {
                GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
            }
        }
        return withContext(Dispatchers.IO) {
            val jpeg = ByteArrayOutputStream()
                .also { finished.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                .toByteArray()
            val withExif = FilmMasterPhoto.copyExif(
                ExifInterface(ByteArrayInputStream(original)),
                jpeg,
                finished.width,
                finished.height,
                // It describes a Motion Photo's clip, which the copy doesn't have.
                keepXmp = false
            )
            finished.recycle()
            publish(context, "JCA-edit-${System.currentTimeMillis()}.jpg", "image/jpeg", withExif)
        }
    }

    private fun draw(now: Gl, texture: Int, edit: PhotoEdit, maxSide: Int): Bitmap {
        val (fullWidth, fullHeight) = edit.geometry.outputSize(width, height)
        val limit = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
        val scale = min(1f, min(maxSide, limit).toFloat() / maxOf(fullWidth, fullHeight))
        val w = (fullWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (fullHeight * scale).roundToInt().coerceAtLeast(1)
        val params = edit.look.filter?.params ?: NO_FILTER
        if (now.lutFor != params) {
            uploadLut(now.lut, params)
            now.lutFor = params
        }
        val out = texture2d(GLES30.GL_RGBA8, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
        val target = framebuffer(out)
        try {
            GLES30.glViewport(0, 0, w, h)
            GLES30.glUseProgram(now.program)
            bindSampler(now.program, "src", 0, GLES30.GL_TEXTURE_2D, texture)
            bindSampler(now.program, "lut", 1, GLES30.GL_TEXTURE_3D, now.lut)
            setEditUniforms(edit.geometry, edit.look, width, height) { name, v ->
                val at = GLES30.glGetUniformLocation(now.program, name)
                when (v.size) {
                    1 -> GLES30.glUniform1f(at, v[0])
                    2 -> GLES30.glUniform2f(at, v[0], v[1])
                    3 -> GLES30.glUniform3f(at, v[0], v[1], v[2])
                    else -> GLES30.glUniform4f(at, v[0], v[1], v[2], v[3])
                }
            }
            now.egl.draw(now.program)
            val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            val error = GLES30.glGetError()
            check(error == GLES30.GL_NO_ERROR) { "GL error $error" }
            pixels.rewind()
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                .apply { copyPixelsFromBuffer(pixels) }
        } finally {
            GLES30.glDeleteFramebuffers(1, intArrayOf(target), 0)
            GLES30.glDeleteTextures(1, intArrayOf(out), 0)
        }
    }

    private fun scaledPreview(): Bitmap {
        val scale = PREVIEW_SIDE.toFloat() / maxOf(width, height)
        if (scale >= 1f) return full
        // Half first, so no pixels are skipped.
        var current = full
        while (current.width * 0.5f >= width * scale) {
            val half = Bitmap.createScaledBitmap(
                current, current.width / 2, current.height / 2, true
            )
            if (current !== full) current.recycle()
            current = half
        }
        val exact = Bitmap.createScaledBitmap(
            current, (width * scale).roundToInt(), (height * scale).roundToInt(), true
        )
        if (current !== full && current !== exact) current.recycle()
        return exact
    }

    /** Frees everything. The session can't be used afterwards. */
    fun close() {
        CoroutineScope(thread).launch {
            gl?.egl?.release()
            gl = null
            full.recycle()
            thread.close()
        }
    }

    companion object {
        /** Opens the photo at [uri]. Throws if it can't be read. */
        suspend fun open(context: Context, uri: Uri): PhotoEditSession =
            withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                PhotoEditSession(
                    bytes,
                    FilmMasterPhoto.uprightBitmap(
                        bytes,
                        ExifInterface(ByteArrayInputStream(bytes))
                    )
                )
            }

        private val NO_FILTER = FilterParams()
        private const val PREVIEW_SIDE = 2048
        private const val JPEG_QUALITY = 95

        private fun upload(bitmap: Bitmap): Int {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
            textureParameters(GLES30.GL_TEXTURE_2D)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
            return ids[0]
        }
    }
}

/** Saves [bytes] as a new picture in the camera folder. */
internal fun publish(context: Context, name: String, mimeType: String, bytes: ByteArray): Uri {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
        put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("MediaStore refused the picture")
    try {
        resolver.openOutputStream(uri)!!.use { it.write(bytes) }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
            null,
            null
        )
        return uri
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
}
