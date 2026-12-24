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

import com.google.jetpackcamera.core.camera.looks.PhotoStickers
import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.HeifWriter
import com.google.jetpackcamera.core.camera.looks.ActiveFilter
import com.google.jetpackcamera.core.camera.looks.Framing
import com.google.jetpackcamera.core.camera.looks.PhotoLook
import com.google.jetpackcamera.core.camera.looks.SelfieFraming
import com.google.jetpackcamera.core.camera.portrait.PortraitPhoto
import com.google.jetpackcamera.core.camera.portrait.PortraitSettings
import com.google.jetpackcamera.core.camera.portrait.SharpOriginals
import com.google.jetpackcamera.core.camera.widescreen.Widescreen
import com.google.jetpackcamera.core.camera.widescreen.WidescreenFraming
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "FilmMasterPhoto"

/**
 * FilmMaster: optional changes to a saved photo, from Settings > Camera Extras: Scene Optimizer's
 * color look, a date/time stamp drawn in the corner, and saving as HEIF instead of JPEG. Photos are
 * handled one at a time after capture; if anything fails the original JPEG is kept.
 */
object FilmMasterPhoto {
    @Volatile
    var timestamp: Boolean = false

    @Volatile
    var heif: Boolean = false

    /** The look for the scene Scene Optimizer sees in Photo mode right now, or null. */
    @Volatile
    var sceneLook: SceneLook? = null

    // One photo at a time keeps memory in check during a burst.
    private val mutex = Mutex()

    /** Applies the chosen changes to the photo at [uri] and returns where the photo now is. */
    internal suspend fun process(
        resolver: ContentResolver,
        uri: Uri,
        portrait: PortraitSettings? = null,
        filter: ActiveFilter? = null,
        stickers: PhotoStickers? = null,
        widescreen: WidescreenFraming? = null,
        framing: Framing? = null
    ): Uri {
        val stamp = timestamp
        val toHeif = heif && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        val look = sceneLook
        if (!stamp && !toHeif && look == null && portrait == null && filter == null &&
            stickers == null && widescreen == null && framing == null
        ) {
            return uri
        }
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    processLocked(
                        resolver, uri, stamp, toHeif, look, portrait, filter, stickers, widescreen,
                        framing
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't finish the photo; keeping the JPEG", e)
                    uri
                }
            }
        }
    }

    private fun processLocked(
        resolver: ContentResolver,
        uri: Uri,
        stamp: Boolean,
        toHeif: Boolean,
        look: SceneLook?,
        portrait: PortraitSettings?,
        filter: ActiveFilter?,
        stickers: PhotoStickers?,
        widescreen: WidescreenFraming?,
        framing: Framing?
    ): Uri {
        val jpeg = resolver.openInputStream(uri)!!.use { it.readBytes() }
        val exif = ExifInterface(ByteArrayInputStream(jpeg))
        // FilmMaster: the sharp photo is kept, for changing the blur later (Phase 8).
        // One with stickers or doodles isn't: they would be missing from it.
        if (portrait != null && stickers == null) {
            SharpOriginals.keep(resolver, uri, portrait, filter) { it.writeBytes(jpeg) }
        }
        val bitmap = uprightBitmap(jpeg, exif)
            // FilmMaster: Selfie Framing's crop (Phase 8).
            .let { if (framing != null) SelfieFraming.crop(it, framing, exif.isFlipped) else it }
            // FilmMaster: Widescreen's 65:24 strip (Phase 8).
            .let { if (widescreen != null) Widescreen.crop(it, widescreen) else it }
            // FilmMaster: Portrait mode's background blur and light (Phase 5).
            .let { if (portrait != null) PortraitPhoto.render(it, portrait) else it }
            .let { look?.applyTo(it) ?: it }
            .also {
                if (filter != null && portrait == null && stickers == null) {
                    keepUnfiltered(resolver, uri, it, exif, stamp, filter)
                }
            }
            .let { if (filter != null) PhotoLook.render(it, filter) else it }
        stickers?.drawOn(bitmap, exif.isFlipped)
        if (stamp) drawStamp(bitmap, captureDate(exif))
        if (widescreen != null) Widescreen.develop(bitmap, exif.rotationDegrees, exif.isFlipped)

        // The pixels are now upright, so the copied EXIF says so too.
        val encoded = ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
        }.toByteArray()
        val withExif = copyExif(exif, encoded, bitmap.width, bitmap.height)

        if (!toHeif) {
            resolver.rewrite(uri, { ByteArrayInputStream(jpeg) }) { it.write(withExif) }
            bitmap.recycle()
            return uri
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return uri
        val heifUri = writeHeif(resolver, uri, bitmap, exifSegment(withExif))
        bitmap.recycle()
        resolver.delete(uri, null, null)
        return heifUri
    }

    /** FilmMaster: keeps [picture] from before its filter, so the editor can change it (Phase 8). */
    private fun keepUnfiltered(
        resolver: ContentResolver,
        uri: Uri,
        picture: Bitmap,
        exif: ExifInterface,
        stamp: Boolean,
        filter: ActiveFilter
    ) {
        val plain = if (stamp) {
            picture.copy(Bitmap.Config.ARGB_8888, true).also { drawStamp(it, captureDate(exif)) }
        } else {
            picture
        }
        val jpeg = ByteArrayOutputStream().also {
            plain.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
        }.toByteArray()
        if (plain !== picture) plain.recycle()
        val withExif = copyExif(exif, jpeg, picture.width, picture.height)
        SharpOriginals.keep(resolver, uri, null, filter) { it.writeBytes(withExif) }
    }

    internal fun uprightBitmap(jpeg: ByteArray, exif: ExifInterface): Bitmap {
        val decoded = BitmapFactory.decodeByteArray(
            jpeg,
            0,
            jpeg.size,
            BitmapFactory.Options().apply { inMutable = true }
        )
        val rotation = exif.rotationDegrees
        val flipped = exif.isFlipped
        if (rotation == 0 && !flipped) return decoded
        val matrix = Matrix().apply {
            if (flipped) postScale(-1f, 1f)
            postRotate(rotation.toFloat())
        }
        val upright = Bitmap.createBitmap(
            decoded,
            0,
            0,
            decoded.width,
            decoded.height,
            matrix,
            true
        )
        decoded.recycle()
        return if (upright.isMutable) upright else upright.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun captureDate(exif: ExifInterface): Date =
        exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
            runCatching { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it) }
                .getOrNull()
        } ?: Date()

    private fun drawStamp(bitmap: Bitmap, date: Date) {
        val text = stampText(date)
        val size = minOf(bitmap.width, bitmap.height) * STAMP_TEXT_FRACTION
        val paint = stampPaint(size)
        val margin = size
        Canvas(bitmap).drawText(
            text,
            bitmap.width - margin - paint.measureText(text),
            bitmap.height - margin,
            paint
        )
    }

    /** Copies the original photo's EXIF onto [encoded], marked upright at the new size. */
    internal fun copyExif(
        source: ExifInterface,
        encoded: ByteArray,
        width: Int,
        height: Int,
        keepXmp: Boolean = true
    ): ByteArray {
        val temp = File.createTempFile("filmmaster_", ".jpg")
        try {
            temp.writeBytes(encoded)
            val target = ExifInterface(temp)
            for (tag in copyableTags) {
                if (!keepXmp && tag == ExifInterface.TAG_XMP) continue
                source.getAttribute(tag)?.let { target.setAttribute(tag, it) }
            }
            target.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString()
            )
            target.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            target.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
            target.saveAttributes()
            return temp.readBytes()
        } finally {
            temp.delete()
        }
    }

    /** The JPEG's EXIF block, starting with "Exif\0\0", as HEIF stores it. */
    private fun exifSegment(jpeg: ByteArray): ByteArray? {
        var i = 2
        while (i + 4 <= jpeg.size && jpeg[i] == 0xFF.toByte()) {
            val marker = jpeg[i + 1].toInt() and 0xFF
            val length = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
            if (marker == 0xE1 && i + 10 <= jpeg.size &&
                String(jpeg, i + 4, 4, Charsets.US_ASCII) == "Exif"
            ) {
                return jpeg.copyOfRange(i + 4, i + 2 + length)
            }
            if (marker == 0xDA) break
            i += 2 + length
        }
        return null
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun writeHeif(
        resolver: ContentResolver,
        jpegUri: Uri,
        bitmap: Bitmap,
        exifBlock: ByteArray?
    ): Uri {
        var name = "IMG"
        var relativePath: String? = null
        resolver.query(
            jpegUri,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
            null,
            null,
            null
        )?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0)?.substringBeforeLast('.') ?: name
                relativePath = c.getString(1)
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.heic")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/heic")
            relativePath?.let { put(MediaStore.MediaColumns.RELATIVE_PATH, it) }
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val heifUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the HEIF entry")
        try {
            resolver.openFileDescriptor(heifUri, "rw")!!.use { pfd ->
                HeifWriter.Builder(
                    pfd.fileDescriptor,
                    bitmap.width,
                    bitmap.height,
                    HeifWriter.INPUT_MODE_BITMAP
                )
                    .setQuality(HEIF_QUALITY)
                    .setMaxImages(1)
                    .build()
                    .use { writer ->
                        writer.start()
                        writer.addBitmap(bitmap)
                        exifBlock?.let { writer.addExifData(0, it, 0, it.size) }
                        writer.stop(HEIF_TIMEOUT_MILLIS)
                    }
            }
            resolver.update(
                heifUri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )
            return heifUri
        } catch (e: Exception) {
            resolver.delete(heifUri, null, null)
            throw e
        }
    }

    // Every EXIF tag except the ones that describe the old pixel layout or thumbnail.
    private val copyableTags: List<String> by lazy {
        val skip = setOf(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.TAG_IMAGE_WIDTH,
            ExifInterface.TAG_IMAGE_LENGTH,
            ExifInterface.TAG_PIXEL_X_DIMENSION,
            ExifInterface.TAG_PIXEL_Y_DIMENSION,
            ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT,
            ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH,
            ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH,
            ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
            ExifInterface.TAG_STRIP_OFFSETS,
            ExifInterface.TAG_STRIP_BYTE_COUNTS,
            ExifInterface.TAG_COMPRESSION
        )
        ExifInterface::class.java.fields
            .filter { it.name.startsWith("TAG_") && it.type == String::class.java }
            .mapNotNull { it.get(null) as? String }
            .filter { it !in skip }
            .distinct()
    }

    private const val JPEG_QUALITY = 95
    private const val HEIF_QUALITY = 90
    private const val HEIF_TIMEOUT_MILLIS = 10_000L
    private const val STAMP_TEXT_FRACTION = 0.035f
}

/** The date/time stamp text, American style: "Dec 11, 2026  10:05:31 PM". */
internal fun stampText(date: Date): String =
    SimpleDateFormat("MMM d, yyyy  h:mm:ss a", Locale.US).format(date)

/** Orange, like an old film camera's date stamp, with a dark shadow so it reads on white. */
internal fun stampPaint(textSize: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Color.rgb(255, 154, 31)
    this.textSize = textSize
    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    setShadowLayer(textSize * 0.12f, 0f, 0f, Color.argb(200, 0, 0, 0))
}
