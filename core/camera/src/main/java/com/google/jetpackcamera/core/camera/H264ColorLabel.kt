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

import java.io.ByteArrayOutputStream

/**
 * FilmMaster: rewrites the colour label inside H.264 sequence parameter sets (SPS) from the
 * sRGB transfer (13) to the BT.709 transfer (1). Only the label changes, never the picture.
 */
internal object H264ColorLabel {
    private const val NAL_TYPE_SPS = 7
    private const val TRANSFER_SRGB = 13
    private const val TRANSFER_BT709 = 1
    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

    /** Returns the NAL unit type of the first NAL in Annex B [data], or -1. */
    fun firstNalType(data: ByteArray, offset: Int, length: Int): Int {
        val end = offset + length
        var i = offset
        while (i + 3 < end && data[i].toInt() == 0) i++
        return if (i > offset + 1 && i < end - 1 && data[i].toInt() == 1) {
            data[i + 1].toInt() and 0x1F
        } else {
            -1
        }
    }

    /**
     * Relabels every SPS in Annex B formatted [data]. Returns the new bytes, or null if nothing
     * needed changing (or the data was not understood, in which case it is left alone).
     */
    fun relabelAnnexB(data: ByteArray): ByteArray? {
        val nals = splitAnnexB(data) ?: return null
        var changed = false
        val out = ByteArrayOutputStream(data.size + 4)
        for (nal in nals) {
            val fixed = if (nal.isNotEmpty() && (nal[0].toInt() and 0x1F) == NAL_TYPE_SPS) {
                relabelSps(nal)
            } else {
                null
            }
            if (fixed != null) changed = true
            out.write(byteArrayOf(0, 0, 0, 1))
            out.write(fixed ?: nal)
        }
        return if (changed) out.toByteArray() else null
    }

    private fun splitAnnexB(data: ByteArray): List<ByteArray>? {
        val starts = ArrayList<Int>()
        val codeStarts = ArrayList<Int>()
        var i = 0
        while (i + 2 < data.size) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                codeStarts.add(if (i > 0 && data[i - 1].toInt() == 0) i - 1 else i)
                starts.add(i + 3)
                i += 3
            } else {
                i++
            }
        }
        if (starts.isEmpty() || codeStarts[0] != 0) return null
        return starts.indices.map { n ->
            val end = if (n + 1 < starts.size) codeStarts[n + 1] else data.size
            data.copyOfRange(starts[n], end)
        }
    }

    /** [nal] is one SPS NAL unit including its header byte. Returns null if left unchanged. */
    fun relabelSps(nal: ByteArray): ByteArray? = try {
        val rbsp = unescape(nal, 1)
        val bitPos = findTransferBitPosition(rbsp)
        if (bitPos < 0 || readBits(rbsp, bitPos, 8) != TRANSFER_SRGB) {
            null
        } else {
            writeBits(rbsp, bitPos, 8, TRANSFER_BT709)
            val out = ByteArrayOutputStream(nal.size + 2)
            out.write(nal[0].toInt())
            escapeTo(rbsp, out)
            out.toByteArray()
        }
    } catch (e: RuntimeException) {
        null
    }

    /** Bit offset of transfer_characteristics in the SPS payload, or -1 if not present. */
    private fun findTransferBitPosition(rbsp: ByteArray): Int {
        val r = BitReader(rbsp)
        val profileIdc = r.bits(8)
        r.skip(16) // constraint flags + level_idc
        r.ue() // seq_parameter_set_id
        if (profileIdc in HIGH_PROFILES) {
            val chromaFormatIdc = r.ue()
            if (chromaFormatIdc == 3) r.skip(1)
            r.ue() // bit_depth_luma_minus8
            r.ue() // bit_depth_chroma_minus8
            r.skip(1) // qpprime_y_zero_transform_bypass_flag
            if (r.bits(1) == 1) { // seq_scaling_matrix_present_flag
                val lists = if (chromaFormatIdc != 3) 8 else 12
                for (i in 0 until lists) {
                    if (r.bits(1) == 1) skipScalingList(r, if (i < 6) 16 else 64)
                }
            }
        }
        r.ue() // log2_max_frame_num_minus4
        when (r.ue()) { // pic_order_cnt_type
            0 -> r.ue()
            1 -> {
                r.skip(1)
                r.se()
                r.se()
                repeat(r.ue()) { r.se() }
            }
        }
        r.ue() // max_num_ref_frames
        r.skip(1) // gaps_in_frame_num_value_allowed_flag
        r.ue() // pic_width_in_mbs_minus1
        r.ue() // pic_height_in_map_units_minus1
        if (r.bits(1) == 0) r.skip(1) // frame_mbs_only_flag, mb_adaptive_frame_field_flag
        r.skip(1) // direct_8x8_inference_flag
        if (r.bits(1) == 1) repeat(4) { r.ue() } // frame cropping
        if (r.bits(1) == 0) return -1 // vui_parameters_present_flag
        if (r.bits(1) == 1) { // aspect_ratio_info_present_flag
            if (r.bits(8) == 255) r.skip(32)
        }
        if (r.bits(1) == 1) r.skip(1) // overscan
        if (r.bits(1) == 0) return -1 // video_signal_type_present_flag
        r.skip(4) // video_format, video_full_range_flag
        if (r.bits(1) == 0) return -1 // colour_description_present_flag
        r.skip(8) // colour_primaries
        return r.position
    }

    private fun skipScalingList(r: BitReader, size: Int) {
        var last = 8
        var next = 8
        repeat(size) {
            if (next != 0) next = (last + r.se() + 256) % 256
            if (next != 0) last = next
        }
    }

    private fun unescape(data: ByteArray, from: Int): ByteArray {
        val out = ByteArrayOutputStream(data.size)
        var zeros = 0
        for (i in from until data.size) {
            val b = data[i].toInt() and 0xFF
            if (zeros >= 2 && b == 3) {
                zeros = 0
                continue
            }
            out.write(b)
            zeros = if (b == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private fun escapeTo(rbsp: ByteArray, out: ByteArrayOutputStream) {
        var zeros = 0
        for (byte in rbsp) {
            val b = byte.toInt() and 0xFF
            if (zeros >= 2 && b <= 3) {
                out.write(3)
                zeros = 0
            }
            out.write(b)
            zeros = if (b == 0) zeros + 1 else 0
        }
    }

    private fun readBits(data: ByteArray, bitPos: Int, count: Int): Int {
        var value = 0
        for (i in 0 until count) {
            val p = bitPos + i
            value = (value shl 1) or ((data[p shr 3].toInt() shr (7 - (p and 7))) and 1)
        }
        return value
    }

    private fun writeBits(data: ByteArray, bitPos: Int, count: Int, value: Int) {
        for (i in 0 until count) {
            val p = bitPos + i
            val mask = 1 shl (7 - (p and 7))
            val bit = (value shr (count - 1 - i)) and 1
            val old = data[p shr 3].toInt()
            data[p shr 3] = (if (bit == 1) old or mask else old and mask.inv()).toByte()
        }
    }

    private class BitReader(private val data: ByteArray) {
        var position = 0
            private set

        fun bits(count: Int): Int {
            if (position + count > data.size * 8) throw IndexOutOfBoundsException()
            val v = readBits(data, position, count)
            position += count
            return v
        }

        fun skip(count: Int) {
            if (position + count > data.size * 8) throw IndexOutOfBoundsException()
            position += count
        }

        fun ue(): Int {
            var zeros = 0
            while (bits(1) == 0) {
                if (++zeros > 31) throw IllegalStateException("bad exp-golomb")
            }
            return if (zeros == 0) 0 else (1 shl zeros) - 1 + bits(zeros)
        }

        fun se(): Int {
            val k = ue()
            return if (k % 2 == 0) -(k / 2) else (k + 1) / 2
        }
    }
}
