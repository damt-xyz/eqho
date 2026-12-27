package xyz.damt.eqho.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Pure-Kotlin audio utilities mirroring Desktop `eqho-engine::wav_source`:
 * - Silence-aware chunk splitting (~18s..28s) so long recordings never cut mid-word
 * - Multi-channel downmix and linear resampling to 16 kHz mono PCM16
 * - Direct PCM16 / PCM24 / IEEE Float32 WAV reading
 */
object AudioChunkSplitter {
    const val TARGET_SAMPLE_RATE = 16_000
    const val MAX_CHUNK_SAMPLES = TARGET_SAMPLE_RATE * 28
    const val MIN_SPLIT_SAMPLES = TARGET_SAMPLE_RATE * 18
    const val MAX_SHORT_SAMPLES = TARGET_SAMPLE_RATE * 8
    const val MIN_SHORT_SAMPLES = TARGET_SAMPLE_RATE * 4
    private const val ENERGY_WINDOW_SAMPLES = TARGET_SAMPLE_RATE / 5 // 200 ms

    /**
     * Cuts 16 kHz mono speech into pieces of about 18 to 28 seconds, at the quietest 200 ms,
     * while the recording is still being read. Never holds more than one piece.
     *
     * [short] pieces of 4 to 8 seconds are for a model that leaves out sentences when several
     * people speak in one piece, as in a meeting.
     */
    class Cutter(short: Boolean = false) {
        private val least = if (short) MIN_SHORT_SAMPLES else MIN_SPLIT_SAMPLES
        private val most = if (short) MAX_SHORT_SAMPLES else MAX_CHUNK_SAMPLES
        private var held = ShortArray(most * 2)
        private var size = 0

        /** Takes in what was read and hands back the pieces that are complete now. */
        fun add(samples: ShortArray): List<ShortArray> {
            if (size + samples.size > held.size) held = held.copyOf(size + samples.size)
            samples.copyInto(held, destinationOffset = size)
            size += samples.size
            if (size <= most) return emptyList()

            val pieces = mutableListOf<ShortArray>()
            var start = 0
            while (size - start > most) {
                val cut = quietestCut(held, start + least, start + most)
                pieces += held.copyOfRange(start, cut)
                start = cut
            }
            held.copyInto(held, destinationOffset = 0, startIndex = start, endIndex = size)
            size -= start
            return pieces
        }

        /** What is left at the end of the recording. */
        fun finish(): ShortArray? = held.copyOf(size).takeIf { it.isNotEmpty() }.also { size = 0 }
    }

    private fun quietestCut(samples: ShortArray, from: Int, until: Int): Int {
        val searchHi = until - ENERGY_WINDOW_SAMPLES
        val step = ENERGY_WINDOW_SAMPLES / 2
        var bestPos = from
        var bestEnergy = Double.POSITIVE_INFINITY
        var pos = from
        while (pos + ENERGY_WINDOW_SAMPLES <= searchHi) {
            var energy = 0.0
            for (i in pos until pos + ENERGY_WINDOW_SAMPLES) {
                val norm = samples[i] / 32768.0
                energy += norm * norm
            }
            if (energy < bestEnergy) {
                bestEnergy = energy
                bestPos = pos + step
            }
            pos += step
        }
        return bestPos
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
}

/**
 * Uncompressed WAV files (PCM16, PCM24 and IEEE Float32), read in blocks.
 * [parse] returns null for anything else, so Android's own decoder can try.
 */
data class WavLayout(
    val formatTag: Int,
    val bitsPerSample: Int,
    val channels: Int,
    val sampleRate: Int,
    val dataOffset: Long,
    val dataBytes: Long
) {
    val frameBytes: Int get() = bitsPerSample / 8 * channels
    val durationSeconds: Double get() = dataBytes / frameBytes / sampleRate.toDouble()

    /** The samples of all channels in the first [length] bytes of [bytes]. */
    fun samples(bytes: ByteArray, length: Int = bytes.size): ShortArray {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return when (bitsPerSample) {
            16 -> ShortArray(length / 2) { i -> buf.getShort(i * 2) }
            // The upper two bytes of the 24-bit sample
            24 -> ShortArray(length / 3) { i -> buf.getShort(i * 3 + 1) }
            else -> ShortArray(length / 4) { i ->
                (buf.getFloat(i * 4).coerceIn(-1f, 1f) * 32767f).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    companion object {
        /** [head] is the beginning of the file, long enough to reach the start of the sound. */
        fun parse(head: ByteArray, fileBytes: Long): WavLayout? {
            fun tag(at: Int) = String(head, at, 4, Charsets.ISO_8859_1)
            if (head.size < 44 || tag(0) != "RIFF" || tag(8) != "WAVE") return null
            val buf = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            var formatTag = -1
            var channels = 0
            var sampleRate = 0
            var bits = 0
            var offset = 12L
            while (offset + 8 <= head.size) {
                val at = offset.toInt()
                val size = buf.getInt(at + 4).toLong() and 0xFFFFFFFFL
                val body = offset + 8
                if (tag(at) == "fmt " && size >= 16 && body + 16 <= head.size) {
                    formatTag = buf.getShort(at + 8).toInt() and 0xFFFF
                    channels = buf.getShort(at + 10).toInt() and 0xFFFF
                    sampleRate = buf.getInt(at + 12)
                    bits = buf.getShort(at + 22).toInt() and 0xFFFF
                } else if (tag(at) == "data") {
                    val dataBytes = minOf(size, fileBytes - body)
                    val known = formatTag == 1 && (bits == 16 || bits == 24) || formatTag == 3 && bits == 32
                    if (!known || dataBytes <= 0 || channels <= 0 || sampleRate <= 0) return null
                    return WavLayout(formatTag, bits, channels, sampleRate, body, dataBytes)
                }
                offset = body + size + (size and 1)
            }
            return null
        }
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
