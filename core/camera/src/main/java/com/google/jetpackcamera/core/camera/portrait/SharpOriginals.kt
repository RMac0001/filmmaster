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
package com.google.jetpackcamera.core.camera.portrait

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.util.Properties

private const val TAG = "SharpOriginals"

/** A picture from before its blur, and the blur it was given. */
class SharpOriginal(val file: File, val settings: PortraitSettings)

/**
 * FilmMaster: Phase 8. Portrait photos and Cinematic Blur videos keep what the camera saw, in the
 * app's own storage under the gallery file's name, so the editor can change the blur and the
 * focus. One is dropped once its photo or video is gone from the gallery and its trash.
 */
object SharpOriginals {
    private const val FOLDER = "sharp_originals"

    @Volatile
    private var folder: File? = null

    internal fun setUp(context: Context) {
        folder = File(context.filesDir, FOLDER)
    }

    /** Keeps an original for the gallery's [uri], written by [write]; null if it couldn't be kept. */
    internal fun keep(
        resolver: ContentResolver,
        uri: Uri,
        settings: PortraitSettings,
        write: (File) -> Unit
    ): File? {
        val home = folder ?: return null
        val name = nameOf(resolver, uri) ?: return null
        val file = File(home, "$name.original")
        return try {
            home.mkdirs()
            prune(resolver, home)
            write(file)
            File(home, "$name.blur").outputStream().use { encode(settings).store(it, null) }
            file
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't keep the sharp original", e)
            forget(home, name)
            null
        }
    }

    /** The original of the gallery's [uri], or null. */
    fun of(context: Context, uri: Uri): SharpOriginal? = try {
        val home = File(context.filesDir, FOLDER)
        val name = nameOf(context.contentResolver, uri)
        val file = File(home, "$name.original")
        val blur = File(home, "$name.blur")
        if (file.exists() && blur.exists()) {
            SharpOriginal(
                file, decode(Properties().apply { blur.inputStream().use { load(it) } })
            )
        } else {
            null
        }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the sharp original", e)
        null
    }

    internal fun encode(settings: PortraitSettings) = Properties().apply {
        setProperty("light", settings.light.name)
        setProperty("fNumber", settings.fNumber.toString())
        setProperty("retouch", settings.retouch.toString())
        setProperty("style", settings.style.name)
        setProperty("onBackground", settings.onBackground.toString())
    }

    internal fun decode(from: Properties) = PortraitSettings(
        light = PortraitLight.entries.firstOrNull { it.name == from["light"] }
            ?: PortraitLight.NATURAL,
        fNumber = from.getProperty("fNumber")?.toFloatOrNull() ?: DEFAULT_F_NUMBER,
        retouch = from["retouch"] == "true",
        style = BlurStyle.entries.firstOrNull { it.name == from["style"] } ?: BlurStyle.ROUND,
        onBackground = from["onBackground"] == "true"
    )

    private fun forget(home: File, name: String) {
        File(home, "$name.original").delete()
        File(home, "$name.blur").delete()
    }

    private fun prune(resolver: ContentResolver, home: File) {
        val names = home.list()?.map { it.substringBeforeLast('.') }?.distinct().orEmpty()
        if (names.isEmpty()) return
        val inGallery = mutableSetOf<String>()
        val everything = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        // If the gallery can't be read, nothing is dropped.
        val rows = resolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            everything,
            null
        ) ?: return
        rows.use { while (it.moveToNext()) inGallery += it.getString(0).orEmpty().stem() }
        if (inGallery.isEmpty()) return
        names.filterNot { it in inGallery }.forEach { forget(home, it) }
    }

    private fun nameOf(resolver: ContentResolver, uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.stem() else null }

    /** A HEIF copy and a renamed duplicate ("name (1).jpg") aside, the name without its type. */
    private fun String.stem() = substringBeforeLast('.')
}
