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
import android.graphics.Canvas
import android.graphics.ImageDecoder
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
import com.google.jetpackcamera.core.camera.portrait.PortraitPhoto
import com.google.jetpackcamera.core.camera.portrait.SharpOriginals
import com.google.jetpackcamera.core.camera.portrait.bindSampler
import com.google.jetpackcamera.core.camera.portrait.framebuffer
import com.google.jetpackcamera.core.camera.portrait.texture2d
import com.google.jetpackcamera.core.camera.portrait.textureParameters
import com.google.jetpackcamera.core.common.mediaFilename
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
    private val full: Bitmap,
    /** The edit the photo opens with: a Portrait photo's own blur. */
    val opening: PhotoEdit
) {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    val width: Int get() = full.width
    val height: Int get() = full.height

    // The AI models share a thread, away from this session's GL context.
    private val aiThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var eraser: Eraser? = null

    /** What the eraser made: the picture it started from, and what goes over that. */
    private class Version(val from: Int, val patches: List<Patch>)

    // Used on [thread] only.
    private var gl: Gl? = null
    private val versions = mutableListOf(Version(0, emptyList()))
    private var changed: Bitmap? = null
    private var changedTo = 0
    private val found = mutableMapOf<Int, List<PhotoSubject>>()
    private val backdrops = mutableListOf<Bitmap>()

    private class Gl(preview: Bitmap) {
        val egl = EglCore()
        val program = egl.program(EditShaders.PHOTO)
        val lut = lutTexture()
        var lutFor: FilterParams? = null
        var source = upload(preview)
        var sourceFor: Any = 0 to null

        // What is behind the subject, and what each was made for.
        var subject = 0
        var subjectFor: Any? = null
        var back = 0
        var backFor: Any? = null
    }

    /** The full-size photo at [version]. On [thread]. */
    private fun picture(version: Int): Bitmap {
        if (version == 0) return full
        val now = changed ?: full.copy(Bitmap.Config.ARGB_8888, true).also { changed = it }
        if (changedTo != version) {
            val canvas = Canvas(now)
            canvas.drawBitmap(full, 0f, 0f, null)
            generateSequence(version) { versions[it].from }.takeWhile { it != 0 }.toList()
                .reversed()
                .flatMap { versions[it].patches }
                .forEach { canvas.drawBitmap(it.pixels, it.left.toFloat(), it.top.toFloat(), null) }
            changedTo = version
        }
        return now
    }

    /** [photo], whole or small, with [edit]'s lens blur; [photo] itself without one. */
    private fun blurred(photo: Bitmap, edit: PhotoEdit): Bitmap {
        val blur = edit.blur ?: return photo
        val all = found[edit.version].orEmpty()
        val sharp = blur.sharp?.let { chosen -> all.filterIndexed { i, _ -> i in chosen } }
        // Without a choice the blur finds its subject itself, as when the photo was taken.
        val mask: ((Int, Int) -> ByteArray)? = if (sharp == null && !blur.settings.onBackground) {
            null
        } else {
            { w, h ->
                val scale = min(1f, MARKS_SIDE.toFloat() / maxOf(width, height))
                val marks = subjectsTogether(
                    sharp ?: all, (width * scale).roundToInt(), (height * scale).roundToInt()
                )
                sharpPart(Bitmap.createScaledBitmap(marks, w, h, true), blur.settings.onBackground)
            }
        }
        return try {
            PortraitPhoto.blurred(photo, blur.settings, mask) ?: photo
        } finally {
            gl?.egl?.makeCurrentOffscreen()
        }
    }

    /** The GL side, with the small picture of [edit]'s version and blur ready. */
    private fun ready(edit: PhotoEdit): Gl {
        val version = edit.version
        val now = gl ?: Gl(shrunk(full, PREVIEW_SIDE)).also { gl = it }
        if (now.sourceFor != version to edit.blur) {
            val small = blurred(shrunk(picture(version), PREVIEW_SIDE), edit)
            GLES30.glDeleteTextures(1, intArrayOf(now.source), 0)
            now.source = upload(small)
            now.sourceFor = version to edit.blur
        }
        return now
    }

    /** An empty set of marks for the eraser. */
    fun newMarks(): EraseMarks {
        val scale = min(1f, MARKS_SIDE.toFloat() / maxOf(width, height))
        return EraseMarks((width * scale).roundToInt(), (height * scale).roundToInt())
    }

    /** The people, animals and things in the photo at [version], for selecting with a tap. */
    suspend fun subjects(version: Int): List<PhotoSubject> {
        val (known, small) = withContext(thread) {
            val known = found[version]
            known to if (known == null) {
                shrunk(picture(version), MARKS_SIDE).copy(Bitmap.Config.ARGB_8888, false)
            } else {
                null
            }
        }
        if (known != null) return known
        val subjects = withContext(Dispatchers.IO) { findSubjects(small!!) }
        // Nothing found may mean the model wasn't there yet, so that is asked again.
        if (subjects.isNotEmpty()) withContext(thread) { found[version] = subjects }
        return subjects
    }

    /** Makes the photo at [uri] available as a background; returns its number. */
    suspend fun addBackdrop(context: Context, uri: Uri): Int {
        val photo = withContext(Dispatchers.IO) {
            ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(context.contentResolver, uri)
            ) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = PREVIEW_SIDE.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        }
        return withContext(thread) {
            backdrops += photo
            backdrops.lastIndex
        }
    }

    /** The subject by itself with [edit]'s colors, cut close and see-through around it, or null. */
    suspend fun cutout(edit: PhotoEdit): Bitmap? {
        subjects(edit.version).ifEmpty { return null }
        val alone = edit.copy(backdrop = Backdrop.Clear, stickers = emptyList())
        return withContext(thread) { trimmed(drawFull(alone)) }
    }

    /** Sets up what is behind the subject; [width] x [height] is what is being drawn. */
    private fun setBackdrop(now: Gl, edit: PhotoEdit, width: Int, height: Int) {
        val backdrop = edit.backdrop
        val kept = found[edit.version].orEmpty().filterIndexed { i, _ -> i !in edit.leftOut }
        fun place(name: String) = GLES30.glGetUniformLocation(now.program, name)
        if (backdrop == Backdrop.Original || kept.isEmpty()) {
            GLES30.glUniform1i(place("backdrop"), EditShaders.ORIGINAL)
            return
        }
        val key = edit.version to edit.leftOut
        val photo = picture(edit.version)
        if (now.subjectFor != key) {
            val scale = min(1f, MARKS_SIDE.toFloat() / maxOf(this.width, this.height))
            val together = subjectsTogether(
                kept, (this.width * scale).roundToInt(), (this.height * scale).roundToInt()
            )
            GLES30.glDeleteTextures(1, intArrayOf(now.subject), 0)
            now.subject = upload(together)
            now.subjectFor = key
        }
        val backKey: Any = if (backdrop is Backdrop.Blur) backdrop to key else backdrop
        if (now.backFor != backKey) {
            val behind = when (backdrop) {
                is Backdrop.Blur -> {
                    val scale = min(1f, MARKS_SIDE.toFloat() / maxOf(this.width, this.height))
                    blurredBackdrop(
                        shrunk(photo, MARKS_SIDE),
                        subjectsTogether(
                            kept,
                            (this.width * scale).roundToInt(),
                            (this.height * scale).roundToInt()
                        ),
                        backdrop.amount
                    )
                }
                is Backdrop.Photo -> backdrops[backdrop.number]
                else -> null
            }
            if (behind != null) {
                GLES30.glDeleteTextures(1, intArrayOf(now.back), 0)
                now.back = upload(behind)
                now.backFor = backKey
            }
        }
        bindSampler(now.program, "subject", 2, GLES30.GL_TEXTURE_2D, now.subject)
        bindSampler(now.program, "back", 3, GLES30.GL_TEXTURE_2D, now.back)
        val kind = when (backdrop) {
            is Backdrop.Blur -> EditShaders.BLUR
            is Backdrop.Solid -> EditShaders.SOLID
            is Backdrop.Photo -> EditShaders.PHOTO_BEHIND
            else -> EditShaders.CLEAR
        }
        GLES30.glUniform1i(place("backdrop"), kind)
        if (backdrop is Backdrop.Solid) {
            val c = backdrop.color
            GLES30.glUniform3f(
                place("backColor"),
                (c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f
            )
        }
        if (backdrop is Backdrop.Photo) {
            // As much of it as fills the picture.
            val behind = backdrops[backdrop.number]
            val shape = width.toFloat() / height / (behind.width.toFloat() / behind.height)
            GLES30.glUniform2f(place("backScale"), min(1f, shape), min(1f, 1f / shape))
        }
    }

    /** [edit] at full size. On [thread]. */
    private fun drawFull(edit: PhotoEdit): Bitmap {
        val now = ready(edit)
        val texture = upload(blurred(picture(edit.version), edit))
        return try {
            draw(now, texture, edit, Int.MAX_VALUE)
        } finally {
            GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        }
    }

    /** Takes out what [marks] marks from the photo at [version]; returns the new version. */
    suspend fun erase(context: Context, version: Int, marks: Bitmap): Int {
        val photo = withContext(thread) {
            picture(version).copy(Bitmap.Config.ARGB_8888, false)
        }
        val patches = withContext(aiThread) {
            val model = eraser ?: Eraser(context.applicationContext).also { eraser = it }
            try {
                model.erase(photo, marks)
            } finally {
                photo.recycle()
            }
        }
        return withContext(thread) {
            versions += Version(version, patches)
            versions.lastIndex
        }
    }

    /**
     * The photo with [edit], no side longer than [maxSide]. With [whole] the cut is left out, for
     * the Crop tab.
     */
    suspend fun render(edit: PhotoEdit, maxSide: Int, whole: Boolean = false): Bitmap {
        if (edit.needsSubjects) subjects(edit.version)
        return withContext(thread) {
            val now = ready(edit)
            val shown = if (whole) {
                edit.copy(geometry = edit.geometry.copy(crop = CropRect.FULL))
            } else {
                edit
            }
            draw(now, now.source, shown, maxSide)
        }
    }

    /**
     * Saves the photo with [edit] as a new JPEG, or a PNG if parts of it are see-through, and returns
     * it. Throws if it fails.
     */
    suspend fun save(context: Context, edit: PhotoEdit): Uri {
        if (edit.needsSubjects) subjects(edit.version)
        val finished = withContext(thread) { drawFull(edit) }
        if (edit.backdrop == Backdrop.Clear || full.hasAlpha()) {
            return savePng(context, finished, "edit")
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
            publish(context, mediaFilename("edit", ".jpg"), "image/jpeg", withExif)
        }
    }

    private val PhotoEdit.needsSubjects
        get() = backdrop != Backdrop.Original || blur?.sharp != null ||
            blur?.settings?.onBackground == true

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
            setEditUniforms(now.program, edit.geometry, edit.look, width, height)
            setBackdrop(now, edit, w, h)
            now.egl.draw(now.program)
            val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            val error = GLES30.glGetError()
            check(error == GLES30.GL_NO_ERROR) { "GL error $error" }
            pixels.rewind()
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                .apply {
                    copyPixelsFromBuffer(pixels)
                    drawStickers(this, edit.stickers, edit.geometry, width, height)
                }
        } finally {
            GLES30.glDeleteFramebuffers(1, intArrayOf(target), 0)
            GLES30.glDeleteTextures(1, intArrayOf(out), 0)
        }
    }

    /** [from] with no side longer than [side]; [from] itself if it already fits. */
    private fun shrunk(from: Bitmap, side: Int): Bitmap {
        val scale = side.toFloat() / maxOf(width, height)
        if (scale >= 1f) return from
        // Half first, so no pixels are skipped.
        var current = from
        while (current.width * 0.5f >= width * scale) {
            val half = Bitmap.createScaledBitmap(
                current, current.width / 2, current.height / 2, true
            )
            if (current !== from) current.recycle()
            current = half
        }
        val exact = Bitmap.createScaledBitmap(
            current, (width * scale).roundToInt(), (height * scale).roundToInt(), true
        )
        if (current !== from && current !== exact) current.recycle()
        return exact
    }

    /** Frees everything. The session can't be used afterwards. */
    fun close() {
        CoroutineScope(thread).launch {
            gl?.egl?.release()
            gl = null
            full.recycle()
            changed?.recycle()
            thread.close()
        }
        CoroutineScope(aiThread).launch {
            eraser?.close()
            eraser = null
            aiThread.close()
        }
    }

    companion object {
        /** Opens the photo at [uri]. Throws if it can't be read. */
        suspend fun open(context: Context, uri: Uri): PhotoEditSession =
            withContext(Dispatchers.IO) {
                // A Portrait photo opens as the camera saw it, with its blur on top.
                val sharp = SharpOriginals.of(context, uri)
                val bytes = sharp?.file?.readBytes()
                    ?: context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                PhotoEditSession(
                    bytes,
                    FilmMasterPhoto.uprightBitmap(
                        bytes,
                        ExifInterface(ByteArrayInputStream(bytes))
                    ),
                    PhotoEdit(
                        look = sharp?.look ?: EditLook(),
                        blur = sharp?.settings?.let { PhotoBlur(it) }
                    )
                )
            }

        private val NO_FILTER = FilterParams()
        private const val PREVIEW_SIDE = 2048
        /** The longer side of [EraseMarks] and of the picture subjects are found in. */
        const val MARKS_SIDE = 1024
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

/** How sharp each pixel stays: as [subjects] covers it, or the other way around with [turned]. */
private fun sharpPart(subjects: Bitmap, turned: Boolean): ByteArray {
    val pixels = IntArray(subjects.width * subjects.height)
    subjects.getPixels(pixels, 0, subjects.width, 0, 0, subjects.width, subjects.height)
    return ByteArray(pixels.size) {
        val sure = pixels[it] ushr 24
        (if (turned) 255 - sure else sure).toByte()
    }
}

/** Saves [picture] as a new see-through PNG in the camera folder. */
suspend fun savePng(context: Context, picture: Bitmap, kind: String): Uri =
    withContext(Dispatchers.IO) {
        val png = ByteArrayOutputStream()
            .also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            .toByteArray()
        publish(context, mediaFilename(kind, ".png"), "image/png", png)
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
