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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** FilmMaster: a sticker cut out of one of Roger's own photos. */
class MySticker internal constructor(
    override val label: String,
    internal val file: File,
    internal val picture: Bitmap
) : LiveSticker

/** FilmMaster: Phase 7, the stickers made in the photo editor, kept in the app's own files. */
object MyStickers {
    private val lock = Mutex()
    private var loaded = false
    private val _all = MutableStateFlow<List<MySticker>>(emptyList())
    val all: StateFlow<List<MySticker>> = _all.asStateFlow()

    /** Reads them from the phone, the first time. */
    suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock { loadOnce(context) }
    }

    /** Keeps [cutout] as a new sticker. */
    suspend fun add(context: Context, cutout: Bitmap): MySticker = withContext(Dispatchers.IO) {
        lock.withLock {
            loadOnce(context)
            val number = (1..Int.MAX_VALUE).first { n -> _all.value.none { it.number == n } }
            val scale = minOf(1f, MAX_SIDE / maxOf(cutout.width, cutout.height).toFloat())
            val small = Bitmap.createScaledBitmap(
                cutout,
                (cutout.width * scale).roundToInt().coerceAtLeast(1),
                (cutout.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            val file = File(folder(context), "$number.png")
            file.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
            MySticker("My Sticker $number", file, small).also { _all.value += it }
        }
    }

    suspend fun delete(sticker: MySticker) = withContext(Dispatchers.IO) {
        lock.withLock {
            sticker.file.delete()
            _all.value -= sticker
            if (Stickers.sticker.value == sticker) Stickers.select(null)
        }
    }

    suspend fun deleteAll(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            folder(context).listFiles().orEmpty().forEach { it.delete() }
            _all.value = emptyList()
            loaded = true
        }
    }

    private val MySticker.number get() = file.nameWithoutExtension.toIntOrNull() ?: 0

    private fun loadOnce(context: Context) {
        if (loaded) return
        _all.value = folder(context).listFiles().orEmpty()
            .mapNotNull { file ->
                val number = file.nameWithoutExtension.toIntOrNull() ?: return@mapNotNull null
                val picture = BitmapFactory.decodeFile(file.path) ?: return@mapNotNull null
                MySticker("My Sticker $number", file, picture)
            }
            .sortedBy { it.number }
        loaded = true
    }

    private fun folder(context: Context) = File(context.filesDir, "stickers").apply { mkdirs() }

    private const val MAX_SIDE = 768f
}
