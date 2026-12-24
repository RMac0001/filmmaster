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
package com.google.jetpackcamera.core.camera.scan3d

import java.io.File
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.sqrt

/**
 * FilmMaster: Phase 8, Object mode. One photo of the object: a small copy to work with ([light] is
 * its brightness, [colors] 0xRRGGBB, both [lens] sized), where it was taken from ([pose], a
 * column-major matrix from the camera to the scan), and the full picture.
 */
internal class ObjectPhoto(
    val light: ByteArray,
    val colors: IntArray,
    val lens: Lens,
    val pose: FloatArray,
    val full: File?,
    val fullLens: Lens
) {
    val eye: FloatArray get() = pose.copyOfRange(12, 15)

    /** The same photo, taken from somewhere else. */
    fun at(pose: FloatArray) = ObjectPhoto(light, colors, lens, pose, full, fullLens)
}

/**
 * Writes the photos and where they were taken from as a COLMAP project, which COLMAP opens
 * directly and Meshroom and other free PC tools can use as plain photos.
 */
internal fun writePhotoZip(photos: List<ObjectPhoto>, out: OutputStream) {
    ZipOutputStream(out).use { zip ->
        // JPEGs don't get smaller.
        zip.setLevel(0)
        fun text(name: String, body: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(body.toByteArray())
            zip.closeEntry()
        }
        photos.forEachIndexed { i, photo ->
            val file = photo.full ?: return@forEachIndexed
            zip.putNextEntry(ZipEntry("images/${photoName(i)}"))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
        text("sparse/cameras.txt", colmapCameras(photos))
        text("sparse/images.txt", colmapImages(photos))
        text("sparse/points3D.txt", "")
        text(
            "README.txt",
            "Photos from FilmMaster's Object mode.\n" +
                "images: the photos. sparse: a COLMAP model with each photo's lens and place, " +
                "in meters.\nIn Meshroom, drop in the images folder.\n"
        )
    }
}

private fun photoName(index: Int) = String.format(Locale.US, "%03d.jpg", index + 1)

private fun numbers(vararg values: Double) =
    values.joinToString(" ") { String.format(Locale.US, "%.8f", it) }

internal fun colmapCameras(photos: List<ObjectPhoto>): String = photos.withIndex()
    .joinToString("") { (i, photo) ->
        val l = photo.fullLens
        "${i + 1} PINHOLE ${l.width} ${l.height} " +
            numbers(l.fx.toDouble(), l.fy.toDouble(), l.cx.toDouble(), l.cy.toDouble()) + "\n"
    }

/** Each photo's turn (as a quaternion) and shift from the scan to a camera with y down, z ahead. */
internal fun colmapImages(photos: List<ObjectPhoto>): String = photos.withIndex()
    .joinToString("") { (i, photo) ->
        val p = photo.pose
        val sign = doubleArrayOf(1.0, -1.0, -1.0)
        val turn = Array(3) { row -> DoubleArray(3) { p[row * 4 + it] * sign[row] } }
        val shift = DoubleArray(3) { row -> -(0..2).sumOf { turn[row][it] * p[12 + it] } }
        "${i + 1} ${numbers(*quaternion(turn))} ${numbers(*shift)} ${i + 1} ${photoName(i)}\n\n"
    }

/** w, x, y, z of a rotation. */
internal fun quaternion(m: Array<DoubleArray>): DoubleArray {
    val trace = m[0][0] + m[1][1] + m[2][2]
    if (trace > 0) {
        val s = sqrt(trace + 1) * 2
        return doubleArrayOf(
            s / 4, (m[2][1] - m[1][2]) / s, (m[0][2] - m[2][0]) / s, (m[1][0] - m[0][1]) / s
        )
    }
    // The biggest of x, y and z first, so nothing is divided by almost zero.
    val i = (0..2).maxBy { m[it][it] }
    val j = (i + 1) % 3
    val k = (i + 2) % 3
    val s = sqrt(1 + m[i][i] - m[j][j] - m[k][k]) * 2
    return DoubleArray(4).also {
        it[0] = (m[k][j] - m[j][k]) / s
        it[1 + i] = s / 4
        it[1 + j] = (m[j][i] + m[i][j]) / s
        it[1 + k] = (m[k][i] + m[i][k]) / s
    }
}
