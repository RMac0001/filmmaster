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

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** FilmMaster: Phase 8, the files a 3D scan can be saved as. All are in meters with y up. */
enum class MeshFormat(val extension: String, val write: (ScanMesh, OutputStream) -> Unit) {
    GLB("glb", ::writeGlb),
    OBJ("obj", ::writeObj),
    PLY("ply", ::writePly)
}

private fun littleEndian(bytes: Int) = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)

private fun writePly(mesh: ScanMesh, out: OutputStream) {
    val faces = mesh.triangles.size / 3
    out.write(
        """ply
format binary_little_endian 1.0
comment FilmMaster 3D scan, meters, y up
element vertex ${mesh.points}
property float x
property float y
property float z
property float nx
property float ny
property float nz
property uchar red
property uchar green
property uchar blue
element face $faces
property list uchar int vertex_indices
end_header
""".toByteArray()
    )
    val points = littleEndian(mesh.points * 27)
    for (i in 0 until mesh.points) {
        for (axis in 0..2) points.putFloat(mesh.positions[i * 3 + axis])
        for (axis in 0..2) points.putFloat(mesh.normals[i * 3 + axis])
        for (bits in intArrayOf(16, 8, 0)) points.put((mesh.colors[i] shr bits).toByte())
    }
    out.write(points.array())
    val indices = littleEndian(faces * 13)
    for (i in mesh.triangles.indices step 3) {
        indices.put(3)
        for (corner in 0..2) indices.putInt(mesh.triangles[i + corner])
    }
    out.write(indices.array())
}

/** Colors follow each point's position, which Blender, MeshLab and most viewers read. */
private fun writeObj(mesh: ScanMesh, out: OutputStream) {
    val text = out.bufferedWriter()
    text.write("# FilmMaster 3D scan, meters, y up\n")
    fun number(value: Float) = String.format(Locale.US, "%.5f", value)
    for (i in 0 until mesh.points) {
        text.write("v")
        for (axis in 0..2) text.write(" " + number(mesh.positions[i * 3 + axis]))
        for (bits in intArrayOf(16, 8, 0)) {
            text.write(" " + number((mesh.colors[i] shr bits and 255) / 255f))
        }
        text.write("\n")
    }
    for (i in 0 until mesh.points) {
        text.write("vn")
        for (axis in 0..2) text.write(" " + number(mesh.normals[i * 3 + axis]))
        text.write("\n")
    }
    for (i in mesh.triangles.indices step 3) {
        text.write("f")
        for (corner in 0..2) {
            val point = mesh.triangles[i + corner] + 1
            text.write(" $point//$point")
        }
        text.write("\n")
    }
    text.flush()
}

private const val GLB_MAGIC = 0x46546C67
private const val CHUNK_JSON = 0x4E4F534A
private const val CHUNK_BINARY = 0x004E4942
private const val GL_FLOAT = 5126
private const val GL_UNSIGNED_SHORT = 5123
private const val GL_UNSIGNED_INT = 5125
private const val GL_ARRAY_BUFFER = 34962
private const val GL_ELEMENT_ARRAY_BUFFER = 34963

/** glTF keeps colors as light, not as screen values. */
private val AS_LIGHT = ShortArray(256) {
    val c = it / 255.0
    val light = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    (light * 65535).roundToInt().toShort()
}

private fun writeGlb(mesh: ScanMesh, out: OutputStream) {
    val points = mesh.points
    val sizes = intArrayOf(points * 12, points * 12, points * 8, mesh.triangles.size * 4)
    val data = littleEndian(sizes.sum())
    mesh.positions.forEach(data::putFloat)
    mesh.normals.forEach(data::putFloat)
    for (color in mesh.colors) {
        for (bits in intArrayOf(16, 8, 0)) data.putShort(AS_LIGHT[color shr bits and 255])
        data.putShort(-1)
    }
    mesh.triangles.forEach(data::putInt)

    val (low, high) = mesh.bounds()
    fun numbers(values: FloatArray) = JSONArray().apply { values.forEach { put(it.toDouble()) } }
    fun accessor(view: Int, type: Int, count: Int, shape: String) = JSONObject()
        .put("bufferView", view).put("componentType", type).put("count", count).put("type", shape)
    val views = JSONArray()
    var offset = 0
    sizes.forEachIndexed { i, size ->
        views.put(
            JSONObject().put("buffer", 0).put("byteOffset", offset).put("byteLength", size)
                .put("target", if (i == 3) GL_ELEMENT_ARRAY_BUFFER else GL_ARRAY_BUFFER)
        )
        offset += size
    }
    fun list(item: Any) = JSONArray().put(item)
    val json = JSONObject()
        .put("asset", JSONObject().put("version", "2.0").put("generator", "FilmMaster"))
        // The colors already have the room's light in them.
        .put("extensionsUsed", list("KHR_materials_unlit"))
        .put("scene", 0)
        .put("scenes", list(JSONObject().put("nodes", list(0))))
        .put("nodes", list(JSONObject().put("mesh", 0).put("name", "3D Scan")))
        .put(
            "meshes",
            list(
                JSONObject().put(
                    "primitives",
                    list(
                        JSONObject()
                            .put(
                                "attributes",
                                JSONObject().put("POSITION", 0).put("NORMAL", 1).put("COLOR_0", 2)
                            )
                            .put("indices", 3).put("material", 0)
                    )
                )
            )
        )
        .put(
            "materials",
            list(
                JSONObject().put("doubleSided", true)
                    .put(
                        "pbrMetallicRoughness",
                        JSONObject().put("metallicFactor", 0).put("roughnessFactor", 1)
                    )
                    .put(
                        "extensions", JSONObject().put("KHR_materials_unlit", JSONObject())
                    )
            )
        )
        .put("buffers", list(JSONObject().put("byteLength", offset)))
        .put("bufferViews", views)
        .put(
            "accessors",
            JSONArray()
                .put(
                    accessor(0, GL_FLOAT, points, "VEC3")
                        .put("min", numbers(low)).put("max", numbers(high))
                )
                .put(accessor(1, GL_FLOAT, points, "VEC3"))
                .put(accessor(2, GL_UNSIGNED_SHORT, points, "VEC4").put("normalized", true))
                .put(accessor(3, GL_UNSIGNED_INT, mesh.triangles.size, "SCALAR"))
        )
    var text = json.toString().toByteArray()
    text += ByteArray((4 - text.size % 4) % 4) { ' '.code.toByte() }
    out.write(
        littleEndian(20).putInt(GLB_MAGIC).putInt(2).putInt(12 + 8 + text.size + 8 + offset)
            .putInt(text.size).putInt(CHUNK_JSON).array()
    )
    out.write(text)
    out.write(littleEndian(8).putInt(offset).putInt(CHUNK_BINARY).array())
    out.write(data.array())
}
