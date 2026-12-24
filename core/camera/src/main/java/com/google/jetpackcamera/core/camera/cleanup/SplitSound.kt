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
package com.google.jetpackcamera.core.camera.cleanup

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.google.jetpackcamera.core.camera.ai.VoiceIsolator
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** How loud the two halves of a video's sound are, 1 = as recorded. */
data class SoundLevels(val voice: Float = 1f, val background: Float = 1f)

/**
 * FilmMaster: a video's sound split into voice and everything else, kept in cache files so the
 * levels can be tried and changed without splitting again.
 */
class SplitSound private constructor(
    private val original: File,
    private val voice: File,
    private val channels: Int
) : AutoCloseable {
    private val frames = original.length() / (channels * 2)

    /** Plays the mix from the start, over and over, at whatever [levels] says at each moment. */
    suspend fun play(levels: () -> SoundLevels) = withContext(Dispatchers.IO) {
        val mask = if (channels == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(mask)
                    .build()
            )
            .setBufferSizeInBytes(PLAY_FRAMES * channels * 2 * 2)
            .build()
        try {
            track.play()
            while (isActive && frames > 0) {
                mix(PLAY_FRAMES, levels) { bytes, count ->
                    ensureActive()
                    track.write(bytes, 0, count)
                }
            }
        } finally {
            track.pause()
            track.release()
        }
    }

    /** Writes the mix as a WAV file. */
    fun writeWav(output: File, levels: SoundLevels) {
        BufferedOutputStream(output.outputStream()).use { out ->
            out.write(wavHeader(frames * channels * 2, channels, RATE))
            mix(COPY_FRAMES, { levels }) { bytes, count -> out.write(bytes, 0, count) }
        }
    }

    private inline fun mix(
        chunk: Int,
        levels: () -> SoundLevels,
        use: (ByteArray, Int) -> Unit
    ) {
        original.inputStream().buffered(BUFFER).use { all ->
            voice.inputStream().buffered(BUFFER).use { spoken ->
                val whole = ByteArray(chunk * channels * 2)
                val mono = ByteArray(chunk * 2)
                val wholeShorts = ByteBuffer.wrap(whole).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val monoShorts = ByteBuffer.wrap(mono).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (true) {
                    val count = all.readFully(whole) / (channels * 2)
                    if (count == 0) break
                    mono.fill(0)
                    spoken.readFully(mono)
                    val now = levels()
                    for (i in 0 until count) {
                        val v = monoShorts.get(i).toFloat()
                        for (c in 0 until channels) {
                            val at = i * channels + c
                            wholeShorts.put(at, mixSample(wholeShorts.get(at), v, now))
                        }
                    }
                    use(whole, count * channels * 2)
                }
            }
        }
    }

    override fun close() {
        original.delete()
        voice.delete()
    }

    companion object {
        internal const val RATE = VoiceIsolator.SAMPLE_RATE
        private const val PLAY_FRAMES = RATE / 20
        private const val COPY_FRAMES = RATE
        private const val BUFFER = 1 shl 16

        /** The recording is split in pieces this long, worked on side by side. */
        private const val PIECE = RATE * 10

        /** Each piece hears this much of the one before, to settle in. */
        private const val WARM_UP = RATE

        /** Neighboring pieces are blended over this long. */
        private const val FADE = RATE / 50
        private const val WORKERS = 4

        /**
         * Splits the sound of the video at [source]. Null if it has no sound. [onProgress] gets
         * 0 to 1.
         */
        suspend fun of(context: Context, source: Uri, onProgress: (Float) -> Unit): SplitSound? =
            withContext(Dispatchers.Default) {
                val original = File.createTempFile("cleanup_all", ".pcm", context.cacheDir)
                val voice = File.createTempFile("cleanup_voice", ".pcm", context.cacheDir)
                try {
                    val channels = decode(context, source, original)
                    if (channels == 0 || original.length() == 0L) {
                        original.delete()
                        voice.delete()
                        return@withContext null
                    }
                    findVoice(context, original, channels, voice, onProgress)
                    SplitSound(original, voice, channels)
                } catch (e: Throwable) {
                    original.delete()
                    voice.delete()
                    throw e
                }
            }

        private suspend fun findVoice(
            context: Context,
            original: File,
            channels: Int,
            voice: File,
            onProgress: (Float) -> Unit
        ) = coroutineScope {
            val frames = original.length() / (channels * 2)
            val pieces = ((frames + PIECE - 1) / PIECE).toInt()
            BufferedOutputStream(voice.outputStream(), BUFFER).use { out ->
                // The end of the piece before, still to be blended with the next one's start.
                var tail = FloatArray(0)
                var done = 0
                for (batch in (0 until pieces).chunked(WORKERS)) {
                    val found = batch.map { piece ->
                        async(Dispatchers.Default) {
                            val from = piece.toLong() * PIECE
                            val warm = minOf(from, WARM_UP.toLong()).toInt()
                            val to = minOf(frames, from + PIECE + FADE)
                            val sound = readMono(original, channels, from - warm, to)
                            VoiceIsolator(context).use { it.push(sound) + it.finish() }
                                .let { it.copyOfRange(warm, it.size) }
                        }
                    }.awaitAll()
                    for (piece in found) {
                        for (i in tail.indices) {
                            val mix = i / FADE.toFloat()
                            if (i < piece.size) piece[i] = tail[i] * (1 - mix) + piece[i] * mix
                        }
                        val keep = minOf(piece.size, PIECE)
                        out.writeShorts(piece, keep)
                        tail = piece.copyOfRange(keep, piece.size)
                        done++
                    }
                    onProgress(done / pieces.toFloat())
                }
            }
        }

        private fun readMono(file: File, channels: Int, from: Long, to: Long): FloatArray {
            val bytes = ByteArray(((to - from) * channels * 2).toInt())
            RandomAccessFile(file, "r").use {
                it.seek(from * channels * 2)
                it.readFully(bytes)
            }
            val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return FloatArray((to - from).toInt()) { i ->
                var sum = 0f
                for (c in 0 until channels) sum += shorts.get(i * channels + c)
                sum / channels / Short.MAX_VALUE
            }
        }

        /** Decodes the sound to 48 kHz 16-bit PCM and returns its channels, 0 for no sound. */
        private fun decode(context: Context, source: Uri, output: File): Int {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(context, source, null)
                val index = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)
                        ?.startsWith("audio/") == true
                } ?: return 0
                extractor.selectTrack(index)
                val format = extractor.getTrackFormat(index)
                val decoder = MediaCodec.createDecoderByType(
                    format.getString(MediaFormat.KEY_MIME)!!
                )
                codec = decoder
                decoder.configure(format, null, null, 0)
                decoder.start()
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var resampler = Resampler(channels, rate, RATE)
                val info = MediaCodec.BufferInfo()
                var fed = false
                var first = true
                BufferedOutputStream(output.outputStream(), BUFFER).use { out ->
                    while (true) {
                        if (!fed) {
                            val slot = decoder.dequeueInputBuffer(TIMEOUT_US)
                            if (slot >= 0) {
                                val size = extractor.readSampleData(
                                    decoder.getInputBuffer(slot)!!,
                                    0
                                )
                                if (size < 0) {
                                    fed = true
                                    decoder.queueInputBuffer(
                                        slot,
                                        0,
                                        0,
                                        0,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                } else {
                                    decoder.queueInputBuffer(
                                        slot,
                                        0,
                                        size,
                                        extractor.sampleTime,
                                        0
                                    )
                                    extractor.advance()
                                }
                            }
                        }
                        val slot = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                        if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            channels = decoder.outputFormat
                                .getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            resampler = Resampler(channels, rate, RATE)
                        } else if (slot >= 0) {
                            val pcm = ShortArray(info.size / 2)
                            decoder.getOutputBuffer(slot)!!.apply {
                                position(info.offset)
                                order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
                            }
                            // Sound that starts after the picture keeps its place.
                            if (first && pcm.isNotEmpty()) {
                                first = false
                                val gap = (info.presentationTimeUs.coerceIn(0, MAX_GAP_US) *
                                    RATE / 1_000_000).toInt()
                                out.write(ByteArray(gap * channels * 2))
                            }
                            out.writeShorts(resampler.next(pcm))
                            decoder.releaseOutputBuffer(slot, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
                return if (channels <= 2) channels else 0
            } finally {
                codec?.release()
                extractor.release()
            }
        }

        private const val TIMEOUT_US = 5_000L
        private const val MAX_GAP_US = 5_000_000L
    }
}

/** Voice and background at their levels: whatever isn't voice is background. */
internal fun mixSample(all: Short, voice: Float, levels: SoundLevels): Short =
    (voice * levels.voice + (all - voice) * levels.background).roundToInt()
        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

/** Changes the sample rate of interleaved sound handed over in pieces, by straight lines. */
internal class Resampler(private val channels: Int, from: Int, to: Int) {
    private val step = from.toDouble() / to
    private var last = ShortArray(channels)

    /** Where the next output sample falls, counted from [last]. */
    private var position = 1.0

    fun next(input: ShortArray): ShortArray {
        if (step == 1.0) return input
        val frames = input.size / channels
        if (frames == 0) return input
        val out = ShortArray((frames / step).toInt() * channels + 2 * channels)
        var count = 0
        while (position <= frames && count + channels <= out.size) {
            val i = position.toInt()
            val part = position - i
            for (c in 0 until channels) {
                val a = if (i == 0) last[c] else input[(i - 1) * channels + c]
                val b = if (i < frames) input[i * channels + c] else a
                out[count++] = (a + (b - a) * part).roundToInt().toShort()
            }
            position += step
        }
        position -= frames
        for (c in 0 until channels) last[c] = input[(frames - 1) * channels + c]
        return out.copyOf(count)
    }
}

internal fun wavHeader(dataBytes: Long, channels: Int, rate: Int): ByteArray =
    ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt((dataBytes + 36).toInt())
        put("WAVEfmt ".toByteArray())
        putInt(16)
        putShort(1)
        putShort(channels.toShort())
        putInt(rate)
        putInt(rate * channels * 2)
        putShort((channels * 2).toShort())
        putShort(16)
        put("data".toByteArray())
        putInt(dataBytes.toInt())
    }.array()

private fun OutputStream.writeShorts(values: ShortArray) {
    val bytes = ByteArray(values.size * 2)
    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(values)
    write(bytes)
}

private fun OutputStream.writeShorts(values: FloatArray, count: Int) =
    writeShorts(
        ShortArray(count) {
            (values[it] * Short.MAX_VALUE).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    )

/** Fills [into] as far as the stream goes and returns how much that was. */
private fun java.io.InputStream.readFully(into: ByteArray): Int {
    var count = 0
    while (count < into.size) {
        val read = read(into, count, into.size - count)
        if (read < 0) break
        count += read
    }
    return count
}
