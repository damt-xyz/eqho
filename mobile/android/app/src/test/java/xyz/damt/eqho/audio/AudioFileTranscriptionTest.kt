package xyz.damt.eqho.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.TranscribedFileStore
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class AudioFileTranscriptionTest {

    @Test
    fun shortAudioReturnsSingleUntouchedChunk() {
        val samples = ShortArray(AudioChunkSplitter.TARGET_SAMPLE_RATE * 10) { 1000 }
        val chunks = cut(samples, samples.size)
        assertEquals(1, chunks.size)
        assertEquals(samples.size, chunks[0].size)
    }

    @Test
    fun longAudioSplitsAtQuietestPauseAndPreservesEverySample() {
        val sr = AudioChunkSplitter.TARGET_SAMPLE_RATE
        // 60 seconds of steady speech, with deliberate 1-second silence pauses around 21s and 45s
        val samples = ShortArray(sr * 60) { i ->
            val sec = i / sr
            if (sec == 21 || sec == 45) 0 else 8000
        }

        val chunks = cut(samples, samples.size)
        assertEquals(3, chunks.size)
        assertEquals(samples.size, chunks.sumOf { it.size })

        // First split should land cleanly inside the 21s silence window (21.0s .. 22.0s)
        val firstSplitSec = chunks[0].size.toDouble() / sr.toDouble()
        assertTrue("Expected split inside 21s pause, got $firstSplitSec", firstSplitSec in 20.9..22.1)
    }

    @Test
    fun cutsAreTheSameHoweverTheRecordingIsReadAndMemoryStaysSmall() {
        val sr = AudioChunkSplitter.TARGET_SAMPLE_RATE
        val random = Random(7)
        val samples = ShortArray(sr * 200) { i -> (random.nextInt(-9000, 9000) * (1.1 + sin(i / 9000.0))).toInt().toShort() }

        val whole = cut(samples, samples.size)
        for (block in listOf(371, 4096, sr)) {
            val pieces = cut(samples, block)
            assertEquals(whole.map { it.size }, pieces.map { it.size })
            assertArrayEquals(samples, pieces.reduce { a, b -> a + b })
        }
        assertTrue(whole.dropLast(1).all { it.size in AudioChunkSplitter.MIN_SPLIT_SAMPLES..AudioChunkSplitter.MAX_CHUNK_SAMPLES })

        val short = cut(samples, sr, short = true)
        assertArrayEquals(samples, short.reduce { a, b -> a + b })
        assertTrue(short.dropLast(1).all { it.size in AudioChunkSplitter.MIN_SHORT_SAMPLES..AudioChunkSplitter.MAX_SHORT_SAMPLES })
    }

    @Test
    fun onlyTheEnglishModelsGetShortPieces() {
        val short = SherpaOnnxCatalog.SHERPA_MODEL_KEYS.filter(SherpaOnnxCatalog::needsShortPieces)
        assertEquals(setOf(SherpaOnnxCatalog.PARAKEET_110M_EN, SherpaOnnxCatalog.PARAKEET_TDT_V2), short.toSet())
    }

    @Test
    fun progressIsShownAsTime() {
        assertEquals("Transcribing audio (3:20 / 1:10:00)…", AudioFileTranscriber.progressText(200.0, 4200.0, null))
        assertEquals("Detected Thai · transcribing (1:10:00 / 1:10:00)…", AudioFileTranscriber.progressText(4205.0, 4200.0, "Thai"))
    }

    private fun cut(samples: ShortArray, block: Int, short: Boolean = false): List<ShortArray> {
        val cutter = AudioChunkSplitter.Cutter(short)
        val pieces = (samples.indices step block).flatMap { from ->
            cutter.add(samples.copyOfRange(from, minOf(from + block, samples.size)))
        }
        return pieces + listOfNotNull(cutter.finish())
    }

    @Test
    fun resamplerDownmixesStereoAndResamples48kAnd8kTo16kMono() {
        // Stereo 8 kHz (2 frames -> 4 samples at 16 kHz)
        val stereo8k = shortArrayOf(16000, -16000, 8000, 8000)
        val out16k = AudioPcmResampler.toMono16k(stereo8k, sampleRate = 8_000, channelCount = 2)
        assertEquals(4, out16k.size)
        assertEquals(0, out16k[0].toInt()) // (16000 + -16000) / 2 == 0

        // Mono 48 kHz (480 samples = 10ms) -> 16 kHz (160 samples = 10ms)
        val mono48k = ShortArray(480) { 12_000 }
        val downsampled = AudioPcmResampler.toMono16k(mono48k, sampleRate = 48_000, channelCount = 1)
        assertEquals(160, downsampled.size)
        assertTrue(abs(downsampled[80] - 12_000) <= 2)
    }

    @Test
    fun wavDecoderSupportsPcm16Pcm24AndFloat32() {
        // PCM16 mono 16 kHz
        val pcm16Bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(10_000).putShort(-5_000).array()
        val wav16 = buildWav(formatTag = 1, channels = 1, sampleRate = 16_000, bits = 16, data = pcm16Bytes)
        val dec16 = samplesOf(wav16)!!
        assertEquals(2, dec16.size)
        assertEquals(10_000, dec16[0].toInt())
        assertEquals(-5_000, dec16[1].toInt())

        // PCM24 mono 16 kHz (+0.5 = 0x400000 -> 16384 in PCM16)
        val wav24 = buildWav(formatTag = 1, channels = 1, sampleRate = 16_000, bits = 24, data = byteArrayOf(0x00, 0x00, 0x40))
        val dec24 = samplesOf(wav24)!!
        assertEquals(1, dec24.size)
        assertEquals(16384, dec24[0].toInt())

        // IEEE Float32 mono 16 kHz (-0.25f)
        val f32Bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(-0.25f).array()
        val wav32 = buildWav(formatTag = 3, channels = 1, sampleRate = 16_000, bits = 32, data = f32Bytes)
        val dec32 = samplesOf(wav32)!!
        assertEquals(1, dec32.size)
        assertTrue(abs(dec32[0] - (-8192)) <= 2)

        // Non-WAV returns null for MediaCodec fallback
        assertNull(samplesOf(byteArrayOf(0, 1, 2, 3)))
        assertNull(samplesOf(buildWav(formatTag = 6, channels = 1, sampleRate = 8_000, bits = 8, data = ByteArray(8))))
    }

    @Test
    fun wavLayoutKnowsTheLengthFromTheBeginningOfAHugeFile() {
        val threeHours = 3L * 3600 * 44_100 * 4
        val head = buildWav(formatTag = 1, channels = 2, sampleRate = 44_100, bits = 16, data = ByteArray(64))
        ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).putInt(40, threeHours.toInt())
        val wav = WavLayout.parse(head, fileBytes = 44 + threeHours)!!
        assertEquals(10_800.0, wav.durationSeconds, 0.001)
        assertEquals(44L, wav.dataOffset)
    }

    private fun samplesOf(wav: ByteArray): ShortArray? = WavLayout.parse(wav, wav.size.toLong())?.let {
        it.samples(wav.copyOfRange(it.dataOffset.toInt(), (it.dataOffset + it.dataBytes).toInt()))
    }

    @Test
    fun formatHelperInfersBadgesAndFormatsDurations() {
        assertEquals("OPUS", AudioFormatHelper.inferFormatBadge("PTT-20261214-WA0001.opus", "audio/ogg"))
        assertEquals("M4A", AudioFormatHelper.inferFormatBadge("voice_memo.m4a", null))
        assertEquals("OPUS", AudioFormatHelper.inferFormatBadge("shared_note", "audio/opus"))
        assertEquals("MP3", AudioFormatHelper.inferFormatBadge("clip", "audio/mpeg"))

        assertEquals("42s", AudioFormatHelper.formatDurationLabel(42.2))
        assertEquals("2m 5s", AudioFormatHelper.formatDurationLabel(125.0))
        assertEquals("1h 2m", AudioFormatHelper.formatDurationLabel(3725.0))
    }

    @Test
    fun transcribedFileStorePersistsSearchesSortsAndDeletesCleanly() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "eqho_tf_test_${System.nanoTime()}")
        tmpDir.mkdirs()
        try {
            val store = TranscribedFileStore(File(tmpDir, "transcribed_files.json"))
            assertTrue(store.readAll().isEmpty())

            val e1 = store.append(
                fileName = "meeting_notes.m4a",
                formatBadge = "M4A",
                durationSeconds = 95.0,
                modelKey = "small-q5",
                languageCode = "en",
                text = "Ship Eqho Android this week.",
                nowMs = 1_760_000_000_000L
            )
            val e2 = store.append(
                fileName = "PTT-WA0012.opus",
                formatBadge = "OPUS",
                durationSeconds = 18.0,
                modelKey = "parakeet-tdt-v3",
                languageCode = "sk",
                text = "Ahoj, stretneme sa o piatej.",
                nowMs = 1_760_000_060_000L
            )

            val reloaded = store.readAll()
            assertEquals(2, reloaded.size)
            assertEquals(e2.id, reloaded[0].id) // newest first by default

            val oldest = store.filter(reloaded, query = "", oldestFirst = true)
            assertEquals(e1.id, oldest[0].id)

            val searchHit = store.filter(reloaded, query = "whatsapp".take(0) + "opus", oldestFirst = false)
            assertEquals(1, searchHit.size)
            assertEquals(e2.id, searchHit[0].id)

            val afterDelete = store.delete(e1.id)
            assertEquals(1, afterDelete.size)
            assertEquals(e2.id, afterDelete[0].id)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun buildWav(formatTag: Int, channels: Int, sampleRate: Int, bits: Int, data: ByteArray): ByteArray {
        val blockAlign = channels * (bits / 8)
        val byteRate = sampleRate * blockAlign
        val riffLen = 36 + data.size
        val buf = ByteBuffer.allocate(44 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(riffLen)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(formatTag.toShort())
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bits.toShort())
        buf.put("data".toByteArray())
        buf.putInt(data.size)
        buf.put(data)
        return buf.array()
    }
}
