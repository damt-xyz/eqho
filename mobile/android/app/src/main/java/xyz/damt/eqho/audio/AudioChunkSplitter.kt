package xyz.damt.eqho.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Pure-Kotlin audio utilities mirroring Desktop `eqho-engine::wav_source`:
 * - Silence-aware chunk splitting (~18s..28s) so long recordings never cut mid-word
 * - Multi-channel downmix and linear resampling to 16 kHz mono PCM16
 * - Direct PCM16 / PCM24 / IEEE Float32 WAV decoding
 */
object AudioChunkSplitter {
    const val TARGET_SAMPLE_RATE = 16_000
    const val MAX_CHUNK_SAMPLES = TARGET_SAMPLE_RATE * 28
    const val MIN_SPLIT_SAMPLES = TARGET_SAMPLE_RATE * 18
    const val TARGET_CHUNK_SAMPLES = TARGET_SAMPLE_RATE * 25
    private const val ENERGY_WINDOW_SAMPLES = TARGET_SAMPLE_RATE / 5 // 200 ms

    /**
     * Splits 16 kHz mono PCM16 samples into ~18s..28s chunks at the quietest 200 ms pause.
     */
    fun splitIntoChunks(samples: ShortArray): List<ShortArray> {
        if (samples.isEmpty()) return emptyList()
        if (samples.size <= MAX_CHUNK_SAMPLES) return listOf(samples)

        val chunks = mutableListOf<ShortArray>()
        var start = 0
        while (start < samples.size) {
            val remaining = samples.size - start
            if (remaining <= MAX_CHUNK_SAMPLES) {
                chunks += samples.copyOfRange(start, samples.size)
                break
            }

            val searchLo = start + MIN_SPLIT_SAMPLES
            val searchHi = minOf(start + MAX_CHUNK_SAMPLES, samples.size) - ENERGY_WINDOW_SAMPLES
            var bestPos = minOf(start + TARGET_CHUNK_SAMPLES, samples.size)
            var bestEnergy = Double.POSITIVE_INFINITY

            var pos = searchLo
            val step = ENERGY_WINDOW_SAMPLES / 2
            while (pos + ENERGY_WINDOW_SAMPLES <= searchHi) {
                var energy = 0.0
                val end = pos + ENERGY_WINDOW_SAMPLES
                for (i in pos until end) {
                    val norm = samples[i] / 32768.0
                    energy += norm * norm
                }
                if (energy < bestEnergy) {
                    bestEnergy = energy
                    bestPos = pos + step
                }
                pos += step
            }

            if (bestPos <= start) {
                bestPos = minOf(start + TARGET_CHUNK_SAMPLES, samples.size)
            }
            chunks += samples.copyOfRange(start, bestPos)
            start = bestPos
        }
        return chunks
    }
}

object AudioPcmResampler {
    /**
     * Downmixes interleaved PCM16 frames to mono and linearly resamples to 16 kHz.
     */
    fun toMono16k(
        interleavedPcm16: ShortArray,
        sampleRate: Int,
        channelCount: Int
    ): ShortArray {
        if (interleavedPcm16.isEmpty() || sampleRate <= 0 || channelCount <= 0) {
            return ShortArray(0)
        }
        val channels = channelCount.coerceAtLeast(1)
        val frameCount = interleavedPcm16.size / channels
        if (frameCount <= 0) return ShortArray(0)

        val mono = if (channels == 1) {
            interleavedPcm16
        } else {
            ShortArray(frameCount) { frameIdx ->
                var acc = 0L
                val base = frameIdx * channels
                for (ch in 0 until channels) {
                    acc += interleavedPcm16[base + ch].toLong()
                }
                (acc / channels).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        if (sampleRate == AudioChunkSplitter.TARGET_SAMPLE_RATE) {
            return mono
        }

        val ratio = sampleRate.toDouble() / AudioChunkSplitter.TARGET_SAMPLE_RATE.toDouble()
        val outLen = maxOf(1, (mono.size / ratio).roundToInt())
        return ShortArray(outLen) { outIdx ->
            val srcPos = outIdx * ratio
            val i0 = floor(srcPos).toInt().coerceIn(0, mono.size - 1)
            val i1 = (i0 + 1).coerceAtMost(mono.size - 1)
            val frac = srcPos - i0
            val interpolated = mono[i0] * (1.0 - frac) + mono[i1] * frac
            interpolated.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /**
     * Fast pure-Kotlin RIFF/WAVE decoder supporting PCM16, PCM24, and IEEE Float32.
     * Returns null if [bytes] is not a standard uncompressed WAV file (allowing MediaCodec fallback).
     */
    fun tryDecodeWavTo16kMono(bytes: ByteArray): ShortArray? {
        if (bytes.size < 44) return null
        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte() ||
            bytes[8] != 'W'.code.toByte() || bytes[9] != 'A'.code.toByte() ||
            bytes[10] != 'V'.code.toByte() || bytes[11] != 'E'.code.toByte()
        ) {
            return null
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var formatTag = -1
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val id0 = bytes[offset].toInt().toChar()
            val id1 = bytes[offset + 1].toInt().toChar()
            val id2 = bytes[offset + 2].toInt().toChar()
            val id3 = bytes[offset + 3].toInt().toChar()
            val chunkSize = buf.getInt(offset + 4).coerceAtLeast(0)
            val chunkDataStart = offset + 8
            if (chunkDataStart > bytes.size) break

            if (id0 == 'f' && id1 == 'm' && id2 == 't' && id3 == ' ' && chunkSize >= 16 &&
                chunkDataStart + 16 <= bytes.size
            ) {
                formatTag = buf.getShort(chunkDataStart).toInt() and 0xFFFF
                channels = buf.getShort(chunkDataStart + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(chunkDataStart + 4)
                bitsPerSample = buf.getShort(chunkDataStart + 14).toInt() and 0xFFFF
            } else if (id0 == 'd' && id1 == 'a' && id2 == 't' && id3 == 'a') {
                dataOffset = chunkDataStart
                dataSize = minOf(chunkSize, bytes.size - chunkDataStart)
                break
            }

            val paddedSize = chunkSize + (chunkSize and 1)
            val next = chunkDataStart + paddedSize
            if (next <= offset) break
            offset = next
        }

        if (dataOffset < 0 || dataSize <= 0 || channels <= 0 || sampleRate <= 0) return null

        val interleaved: ShortArray = when {
            formatTag == 1 && bitsPerSample == 16 -> {
                val count = dataSize / 2
                ShortArray(count) { i -> buf.getShort(dataOffset + i * 2) }
            }
            formatTag == 1 && bitsPerSample == 24 -> {
                val count = dataSize / 3
                ShortArray(count) { i ->
                    val p = dataOffset + i * 3
                    val b0 = bytes[p].toInt() and 0xFF
                    val b1 = bytes[p + 1].toInt() and 0xFF
                    val b2 = bytes[p + 2].toInt() // signed high byte
                    val sample24 = (b2 shl 16) or (b1 shl 8) or b0
                    (sample24 shr 8).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
            formatTag == 3 && bitsPerSample == 32 -> {
                val count = dataSize / 4
                ShortArray(count) { i ->
                    val f = buf.getFloat(dataOffset + i * 4).coerceIn(-1f, 1f)
                    (f * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
            else -> return null
        }

        return toMono16k(interleaved, sampleRate = sampleRate, channelCount = channels)
    }
}

object AudioFormatHelper {
    fun inferFormatBadge(fileName: String, mimeType: String? = null): String {
        val ext = fileName.substringAfterLast('.', "").trim().uppercase()
        if (ext.isNotEmpty() && ext.length <= 5 && ext.all { it.isLetterOrDigit() }) {
            return ext
        }
        val mime = mimeType.orEmpty().lowercase()
        return when {
            "opus" in mime -> "OPUS"
            "ogg" in mime -> "OGG"
            "mpeg" in mime || "mp3" in mime -> "MP3"
            "mp4" in mime || "m4a" in mime || "aac" in mime -> "M4A"
            "flac" in mime -> "FLAC"
            "wav" in mime || "wave" in mime -> "WAV"
            "amr" in mime -> "AMR"
            "3gp" in mime -> "3GP"
            "webm" in mime -> "WEBM"
            else -> "AUDIO"
        }
    }

    fun formatDurationLabel(durationSeconds: Double): String {
        val totalSec = durationSeconds.roundToInt().coerceAtLeast(1)
        val hours = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val secs = totalSec % 60
        return when {
            hours > 0 -> "${hours}h ${mins}m"
            mins > 0 -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }
}
