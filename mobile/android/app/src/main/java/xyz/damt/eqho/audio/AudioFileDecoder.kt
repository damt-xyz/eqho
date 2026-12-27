package xyz.damt.eqho.audio

import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.DataInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class OpenedAudioFile(
    val fileName: String,
    val formatBadge: String,
    /** The length the file gives itself. Null when it does not say. */
    val durationSeconds: Double?
)

/**
 * Reads local or shared audio files (WAV, MP3, M4A, AAC, OGG, OPUS, FLAC, AMR, 3GP, MP4/WEBM)
 * completely offline using Android's built-in MediaExtractor + MediaCodec as 16 kHz mono PCM16.
 *
 * A recording is read piece by piece, so its length does not matter for the memory.
 *
 * Copies incoming content:// URIs into an app-private seekable temp file first (deleted in finally)
 * so non-seekable FileProvider streams (such as WhatsApp/Telegram voice notes) always decode reliably.
 */
object AudioFileDecoder {

    private val CANNOT_OPEN: String get() = tr("Eqho cannot open this file. Try it with Choose file.")
    private const val KEEP_FREE_BYTES = 200L * 1024L * 1024L
    private const val STORAGE_CHECK_BYTES = 8L * 1024L * 1024L
    private const val WAV_HEAD_BYTES = 256 * 1024
    private const val CODEC_TIMEOUT_US = 10_000L

    fun queryDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)?.trim()
                        if (!name.isNullOrEmpty()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
            ?: tr("Audio recording")
    }

    /**
     * The recording in pieces of up to 28 seconds, or [short] ones of up to 8. [onOpened] runs once
     * before the first piece and may refuse the file by throwing. The next pieces are read while one
     * is written down.
     */
    fun pieces(
        context: Context,
        uri: Uri,
        short: Boolean,
        onOpened: (OpenedAudioFile) -> Unit
    ): Flow<ShortArray> = flow {
        val fileName = queryDisplayName(context, uri)
        val mimeHint = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val tempFile = File(context.cacheDir, "eqho_audio_${System.nanoTime()}.tmp")
        try {
            copyUriToTempFile(context, uri, tempFile)
            val formatBadge = detectFormatBadge(tempFile, fileName, mimeHint)
            val cutter = AudioChunkSplitter.Cutter(short)
            val opened = { seconds: Double? -> onOpened(OpenedAudioFile(fileName, formatBadge, seconds)) }
            val take: suspend (ShortArray) -> Unit = { samples -> cutter.add(samples).forEach { emit(it) } }

            // Lossless WAV path (handles PCM16/PCM24/Float32 regardless of file extension)
            val wav = if (formatBadge == "WAV") wavLayout(tempFile) else null
            if (wav != null) {
                opened(wav.durationSeconds)
                readWav(tempFile, wav, take)
            } else {
                readWithMediaCodec(tempFile, fileName, formatBadge, opened, take)
            }
            cutter.finish()?.let { emit(it) }
        } finally {
            runCatching { tempFile.delete() }
        }
    }.buffer(2).flowOn(Dispatchers.IO)

    private fun wavLayout(file: File): WavLayout? = file.inputStream().use { input ->
        val head = ByteArray(minOf(WAV_HEAD_BYTES.toLong(), file.length()).toInt())
        DataInputStream(input).readFully(head)
        WavLayout.parse(head, file.length())
    }

    private suspend fun readWav(file: File, wav: WavLayout, take: suspend (ShortArray) -> Unit) {
        RandomAccessFile(file, "r").use { input ->
            input.seek(wav.dataOffset)
            // One second at a time, which is a whole number of samples at 16 kHz.
            val block = ByteArray(wav.frameBytes * wav.sampleRate)
            var left = wav.dataBytes
            while (left >= wav.frameBytes) {
                currentCoroutineContext().ensureActive()
                val bytes = minOf(left, block.size.toLong()).toInt() / wav.frameBytes * wav.frameBytes
                input.readFully(block, 0, bytes)
                take(AudioPcmResampler.toMono16k(wav.samples(block, bytes), wav.sampleRate, wav.channels))
                left -= bytes
            }
        }
    }

    private suspend fun copyUriToTempFile(context: Context, uri: Uri, dest: File) {
        val inputStream = when (uri.scheme?.lowercase()) {
            "file" -> {
                val path = uri.path ?: throw IllegalArgumentException("Invalid file URI.")
                File(path).inputStream()
            }
            else -> try {
                context.contentResolver.openInputStream(uri)
            } catch (e: SecurityException) {
                throw IllegalArgumentException(CANNOT_OPEN, e)
            } catch (e: FileNotFoundException) {
                throw IllegalArgumentException(CANNOT_OPEN, e)
            } ?: throw IllegalArgumentException(CANNOT_OPEN)
        }

        inputStream.use { input ->
            FileOutputStream(dest).use { output ->
                val buf = ByteArray(32_768)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buf)
                    if (read <= 0) break
                    if (total / STORAGE_CHECK_BYTES != (total + read) / STORAGE_CHECK_BYTES &&
                        dest.usableSpace < KEEP_FREE_BYTES
                    ) {
                        throw IllegalArgumentException(tr("There is not enough free storage for this file."))
                    }
                    total += read
                    output.write(buf, 0, read)
                }
                if (total == 0L) {
                    throw IllegalArgumentException("Audio file is empty.")
                }
            }
        }
    }

    private fun detectFormatBadge(file: File, fileName: String, mimeHint: String?): String {
        val header = ByteArray(16)
        val read = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(0)
        if (read >= 12) {
            if (header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() &&
                header[10] == 'V'.code.toByte() && header[11] == 'E'.code.toByte()
            ) {
                return "WAV"
            }
            if (header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
            ) {
                return "FLAC"
            }
            if (header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
            ) {
                val fromName = AudioFormatHelper.inferFormatBadge(fileName, mimeHint)
                return if (fromName == "OPUS") "OPUS" else "OGG"
            }
            if (header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
            ) {
                val fromName = AudioFormatHelper.inferFormatBadge(fileName, mimeHint)
                return if (fromName in setOf("M4A", "MP4", "3GP")) fromName else "M4A"
            }
        }
        return AudioFormatHelper.inferFormatBadge(fileName, mimeHint)
    }

    /** Goes through the whole file without decoding it. */
    private suspend fun countedSeconds(file: File, track: Int): Double? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            extractor.selectTrack(track)
            var lastUs = 0L
            var frames = 0
            while (extractor.sampleTime >= 0L) {
                lastUs = extractor.sampleTime
                if (++frames % 1_000 == 0) currentCoroutineContext().ensureActive()
                if (!extractor.advance()) break
            }
            return (lastUs / 1_000_000.0).takeIf { it > 0.0 }
        } finally {
            extractor.release()
        }
    }

    private suspend fun readWithMediaCodec(
        file: File,
        fileName: String,
        formatBadge: String,
        opened: (Double?) -> Unit,
        take: suspend (ShortArray) -> Unit
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var audioTrackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    trackFormat = fmt
                    break
                }
            }

            if (audioTrackIndex < 0 || trackFormat == null) {
                throw IllegalArgumentException("No audio track found in $fileName.")
            }

            val mime = trackFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("Unsupported audio format in $fileName.")
            var sampleRate = trackFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, AudioChunkSplitter.TARGET_SAMPLE_RATE)
            var channelCount = trackFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var pcmEncoding = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                trackFormat.getIntegerOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }

            val stated = runCatching { trackFormat.getLong(MediaFormat.KEY_DURATION) }.getOrNull()
                ?.takeIf { it > 0 }?.let { it / 1_000_000.0 }
            // These have no length inside: Android guesses it from the first moment, and can be off by half.
            val guessed = mime == MediaFormat.MIMETYPE_AUDIO_MPEG || formatBadge == "AAC"
            opened(if (guessed) countedSeconds(file, audioTrackIndex) ?: stated else stated)

            extractor.selectTrack(audioTrackIndex)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(trackFormat, null, null, 0)
                start()
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false

            while (!outputEos) {
                currentCoroutineContext().ensureActive()

                // Hand over everything the decoder has room for, then wait for what comes out.
                while (!inputEos) {
                    val inIndex = codec.dequeueInputBuffer(0L)
                    if (inIndex < 0) break
                    val inputBuffer = codec.getInputBuffer(inIndex)
                    val sampleSize = inputBuffer?.let { extractor.readSampleData(it, 0) } ?: -1
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEos = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime.coerceAtLeast(0L), 0)
                        extractor.advance()
                    }
                }

                when (val outIndex = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        sampleRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                        channelCount = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            pcmEncoding = outFmt.getIntegerOrDefault(MediaFormat.KEY_PCM_ENCODING, pcmEncoding)
                        }
                    }

                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit

                    else -> if (outIndex >= 0) {
                        var mono16k = ShortArray(0)
                        val outBuf = codec.getOutputBuffer(outIndex)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val rawPcm16 = extractPcm16FromBuffer(outBuf, bufferInfo.size, pcmEncoding)
                            mono16k = AudioPcmResampler.toMono16k(rawPcm16, sampleRate, channelCount)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                        if (mono16k.isNotEmpty()) take(mono16k)
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun extractPcm16FromBuffer(
        buffer: java.nio.ByteBuffer,
        sizeBytes: Int,
        pcmEncoding: Int
    ): ShortArray {
        val dup = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        return when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val count = sizeBytes / 4
                val fb = dup.asFloatBuffer()
                ShortArray(count) { i ->
                    (fb.get(i).coerceIn(-1f, 1f) * 32767f)
                        .roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        .toShort()
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val count = sizeBytes
                ShortArray(count) { i ->
                    val unsigned = dup.get(i).toInt() and 0xFF
                    ((unsigned - 128) shl 8).toShort()
                }
            }
            else -> {
                val count = sizeBytes / 2
                val sb = dup.asShortBuffer()
                ShortArray(count) { i -> sb.get(i) }
            }
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, fallback: Int): Int {
        return if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(fallback) else fallback
    }
}
