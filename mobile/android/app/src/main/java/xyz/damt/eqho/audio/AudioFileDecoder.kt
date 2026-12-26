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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class DecodedAudioFile(
    val fileName: String,
    val formatBadge: String,
    val samples16kMono: ShortArray,
    val durationSeconds: Double
)

/**
 * Decodes local or shared audio files (WAV, MP3, M4A, AAC, OGG, OPUS, FLAC, AMR, 3GP, MP4/WEBM)
 * completely offline using Android's built-in MediaExtractor + MediaCodec into 16 kHz mono PCM16.
 *
 * Copies incoming content:// URIs into an app-private seekable temp file first (deleted in finally)
 * so non-seekable FileProvider streams (such as WhatsApp/Telegram voice notes) always decode reliably.
 */
object AudioFileDecoder {

    private const val MAX_DURATION_SECONDS = 60 * 60 // 60 min ceiling for mobile RAM safety
    private const val MAX_OUTPUT_SAMPLES = AudioChunkSplitter.TARGET_SAMPLE_RATE * MAX_DURATION_SECONDS
    private val CANNOT_OPEN: String get() = tr("Eqho cannot open this file. Try it with Choose file.")
    private const val MAX_INPUT_FILE_BYTES = 120L * 1024L * 1024L
    private const val MAX_FAST_WAV_BYTES = 48L * 1024L * 1024L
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

    suspend fun decodeTo16kMono(context: Context, uri: Uri): DecodedAudioFile {
        val resolver = context.contentResolver
        val fileName = queryDisplayName(context, uri)
        val mimeHint = runCatching { resolver.getType(uri) }.getOrNull()

        val tempFile = File(context.cacheDir, "eqho_audio_${System.nanoTime()}.tmp")
        try {
            copyUriToTempFile(context, uri, tempFile)
            val formatBadge = detectFormatBadge(tempFile, fileName, mimeHint)

            // Fast lossless WAV path (handles PCM16/PCM24/Float32 regardless of file extension)
            if (formatBadge == "WAV" && tempFile.length() <= MAX_FAST_WAV_BYTES) {
                val wavBytes = tempFile.readBytes()
                val fastDecoded = AudioPcmResampler.tryDecodeWavTo16kMono(wavBytes)
                if (fastDecoded != null && fastDecoded.isNotEmpty()) {
                    val trimmed = if (fastDecoded.size > MAX_OUTPUT_SAMPLES) {
                        fastDecoded.copyOf(MAX_OUTPUT_SAMPLES)
                    } else {
                        fastDecoded
                    }
                    return DecodedAudioFile(
                        fileName = fileName,
                        formatBadge = "WAV",
                        samples16kMono = trimmed,
                        durationSeconds = trimmed.size.toDouble() / AudioChunkSplitter.TARGET_SAMPLE_RATE
                    )
                }
            }

            return decodeWithMediaCodec(
                file = tempFile,
                fileName = fileName,
                formatBadge = formatBadge
            )
        } finally {
            runCatching { tempFile.delete() }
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
                    total += read
                    if (total > MAX_INPUT_FILE_BYTES) {
                        throw IllegalArgumentException("Audio file exceeds the 120 MB limit.")
                    }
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

    private suspend fun decodeWithMediaCodec(
        file: File,
        fileName: String,
        formatBadge: String
    ): DecodedAudioFile {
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

            extractor.selectTrack(audioTrackIndex)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(trackFormat, null, null, 0)
                start()
            }

            val resampledChunks = ArrayList<ShortArray>()
            var totalOutSamples = 0
            val bufferInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false

            while (!outputEos) {
                currentCoroutineContext().ensureActive()

                if (!inputEos) {
                    val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inIndex)
                        if (inputBuffer != null) {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputEos = true
                            } else {
                                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIndex, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                            }
                        }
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
                        val outBuf = codec.getOutputBuffer(outIndex)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val rawPcm16 = extractPcm16FromBuffer(outBuf, bufferInfo.size, pcmEncoding)
                            val mono16k = AudioPcmResampler.toMono16k(rawPcm16, sampleRate, channelCount)
                            if (mono16k.isNotEmpty()) {
                                val remainingBudget = MAX_OUTPUT_SAMPLES - totalOutSamples
                                if (remainingBudget <= 0) {
                                    outputEos = true
                                } else if (mono16k.size > remainingBudget) {
                                    resampledChunks += mono16k.copyOf(remainingBudget)
                                    totalOutSamples += remainingBudget
                                    outputEos = true
                                } else {
                                    resampledChunks += mono16k
                                    totalOutSamples += mono16k.size
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                    }
                }
            }

            if (totalOutSamples == 0) {
                throw IllegalArgumentException("Could not decode any audio samples from $fileName.")
            }

            val merged = ShortArray(totalOutSamples)
            var cursor = 0
            for (part in resampledChunks) {
                part.copyInto(merged, destinationOffset = cursor)
                cursor += part.size
            }

            return DecodedAudioFile(
                fileName = fileName,
                formatBadge = formatBadge,
                samples16kMono = merged,
                durationSeconds = merged.size.toDouble() / AudioChunkSplitter.TARGET_SAMPLE_RATE
            )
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
