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
package com.google.jetpackcamera.core.common

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewMediaFileTest {
    private val resolver get() = RuntimeEnvironment.getApplication().contentResolver
    private lateinit var gallery: FakeGallery

    @Before
    fun setUp() {
        gallery = Robolectric.buildContentProvider(FakeGallery::class.java)
            .create(MediaStore.AUTHORITY).get()
    }

    @Test
    fun savedPhoto_isWrittenThenShown() {
        resolver.saveNewFile("a.jpg", "image/jpeg") { it.write(byteArrayOf(1, 2, 3)) }

        assertThat(gallery.collection.toString()).contains("images")
        assertThat(gallery.row!!.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
            .isEqualTo(DefaultFilePathGenerator.DEFAULT_RELATIVE_OUTPUT_PATH)
        assertThat(gallery.pendingAtOpen).isEqualTo(1)
        assertThat(gallery.row!!.getAsInteger(MediaStore.MediaColumns.IS_PENDING)).isEqualTo(0)
        assertThat(gallery.file.readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
    }

    @Test
    fun failedWrite_removesTheFileAndThrows() {
        assertThrows(IOException::class.java) {
            resolver.saveNewFile("a.mp4", "video/mp4") { throw IOException("full") }
        }

        assertThat(gallery.collection.toString()).contains("video")
        assertThat(gallery.row).isNull()
    }
}

class FakeGallery : ContentProvider() {
    val file: File = File.createTempFile("gallery", null)
    var collection: Uri? = null
    var row: ContentValues? = null
    var pendingAtOpen: Int? = null

    override fun onCreate() = true

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        collection = uri
        row = ContentValues(values)
        return Uri.withAppendedPath(uri, "1")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        row!!.putAll(values)
        return 1
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        row = null
        return 1
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        pendingAtOpen = row!!.getAsInteger(MediaStore.MediaColumns.IS_PENDING)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
}
