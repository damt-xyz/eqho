package xyz.damt.eqho.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.os.Process
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Adaptive software Automatic Gain Control (AGC) + soft limiter for 16 kHz PCM16 frames.
 *
 * Many Android OEMs (e.g., OnePlus / Qualcomm under AudioSource.VOICE_RECOGNITION) capture raw
 * speech at -28 dBFS (3-5% peak amplitude), causing unstressed short words ("the", "a", "is")
 * to sink near the VAD noise floor. This normalizer gently lifts quiet speech up to ~40-60% peak
 * (capped at +18 dB / 8x) while leaving dead silence unboosted and soft-limiting loud transients
 * with zero hard clipping.
 */
class Pcm16AutoGain(
    private val targetRms: Float = 0.11f,
    private val noiseGateRms: Float = 0.0022f,
    private val minGain: Float = 1.0f,
    private val maxGain: Float = 8.0f
) {
    private var currentGain: Float = 1.0f

    fun reset() {
        currentGain = 1.0f
    }

    fun processInPlace(samples: ShortArray, count: Int = samples.size) {
        val n = count.coerceIn(0, samples.size)
        if (n == 0) return

        var sumSq = 0.0
        var peakAbs = 0
        for (i in 0 until n) {
            val s = samples[i].toInt()
            val a = abs(s)
            if (a > peakAbs) peakAbs = a
            val f = s / 32768.0
            sumSq += f * f
        }

        val frameRms = sqrt(sumSq / n.toDouble()).toFloat()
        val peakNorm = peakAbs / 32768f

        if (frameRms >= noiseGateRms) {
            var desiredGain = (targetRms / frameRms).coerceIn(minGain, maxGain)
            // Respect headroom so peaks stay comfortably below full scale
            if (peakNorm > 0f && peakNorm * desiredGain > 0.85f) {
                desiredGain = (0.85f / peakNorm).coerceIn(minGain, maxGain)
            }
            // Fast attack (drop immediately on loud peaks), smooth rise (no background pumping)
            val alpha = if (desiredGain < currentGain) 0.65f else 0.25f
            currentGain = (currentGain + alpha * (desiredGain - currentGain)).coerceIn(minGain, maxGain)
        } else if (currentGain > 1.0f) {
            // Very gentle release during pauses so soft opening syllables stay boosted
            currentGain = (currentGain * 0.985f).coerceAtLeast(minGain)
        }

        val gain = currentGain
        if (gain <= 1.001f) return

        for (i in 0 until n) {
            val scaled = (samples[i].toFloat() / 32768f) * gain
            // Smooth soft-limiter knee above 0.88 full scale to guarantee 0% hard clipping
            val limited = softLimit(scaled)
            samples[i] = (limited * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun softLimit(x: Float): Float {
        val ax = abs(x)
        if (ax <= 0.88f) return x
        val excess = ax - 0.88f
        val compressed = 0.88f + (0.115f * excess) / (excess + 0.115f)
        return if (x >= 0f) compressed else -compressed
    }
}

/**
 * Pack 16-bit PCM samples into little-endian bytes without per-sample boxing.
 */
fun shortArrayToPcm16Le(samples: ShortArray, count: Int = samples.size): ByteArray {
    val n = count.coerceIn(0, samples.size)
    val bytes = ByteArray(n * 2)
    for (i in 0 until n) {
        val s = samples[i].toInt()
        val outIdx = i * 2
        bytes[outIdx] = (s and 0xFF).toByte()
        bytes[outIdx + 1] = ((s ushr 8) and 0xFF).toByte()
    }
    return bytes
}

interface EqhoAudioCapture {
    fun start(onChunk: (ShortArray) -> Unit, onError: (String) -> Unit): Boolean
    fun stop(): ShortArray
    fun cancel()
    val isRecording: Boolean
}

class AndroidPcm16AudioRecorder(
    private val context: Context
) : EqhoAudioCapture {

    companion object {
        const val SAMPLE_RATE_HZ = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        const val AUDIO_SOURCE = MediaRecorder.AudioSource.VOICE_RECOGNITION

        // 50 ms capture read chunks (800 samples = 1600 bytes) for 20 Hz waveform + streaming VAD
        const val CHUNK_SAMPLES = SAMPLE_RATE_HZ / 20
        private const val INITIAL_BUFFER_CAPACITY = SAMPLE_RATE_HZ * 10

        // 120 seconds maximum at 16 kHz mono 16-bit PCM = 1,920,000 samples (~3.84 MB RAM)
        const val MAX_RECORDING_SECONDS = 120
        const val MAX_SAMPLES = SAMPLE_RATE_HZ * MAX_RECORDING_SECONDS
    }

    private val lock = Any()

    @Volatile
    private var _isRecording = false
    override val isRecording: Boolean
        get() = _isRecording

    private var activeRecord: AudioRecord? = null
    private var hardwareAgc: AutomaticGainControl? = null
    private val softwareAutoGain = Pcm16AutoGain()
    private var captureThread: Thread? = null
    private var activeSessionId: Long = 0L
    private var sampleBuffer = ShortArray(INITIAL_BUFFER_CAPACITY)
    private var sampleCount = 0

    @SuppressLint("MissingPermission")
    override fun start(onChunk: (ShortArray) -> Unit, onError: (String) -> Unit): Boolean {
        synchronized(lock) {
            if (_isRecording) {
                stopInternal()
            }

            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasPermission) {
                onError("Microphone permission (RECORD_AUDIO) not granted")
                return false
            }

            val minBufferSize = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                CHANNEL_CONFIG,
                AUDIO_FORMAT
            )

            if (minBufferSize <= 0) {
                onError("Invalid minimum audio buffer size: $minBufferSize")
                return false
            }

            // Keep internal AudioRecord ring buffer >= 200ms (16000 / 5 * 2 = 6400 bytes) to prevent overruns
            val bufferSizeBytes = maxOf(minBufferSize, SAMPLE_RATE_HZ / 5 * 2)

            val record = try {
                AudioRecord(
                    AUDIO_SOURCE,
                    SAMPLE_RATE_HZ,
                    CHANNEL_CONFIG,
                    AUDIO_FORMAT,
                    bufferSizeBytes
                )
            } catch (e: Exception) {
                onError("Failed to create AudioRecord: ${e.message}")
                return false
            }

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                onError("AudioRecord failed to initialize")
                return false
            }

            // Attach hardware AutomaticGainControl when the device HAL supports it
            hardwareAgc = runCatching {
                if (AutomaticGainControl.isAvailable()) {
                    AutomaticGainControl.create(record.audioSessionId)?.apply {
                        enabled = true
                    }
                } else {
                    null
                }
            }.getOrNull()
            softwareAutoGain.reset()

            try {
                record.startRecording()
            } catch (e: Exception) {
                runCatching { hardwareAgc?.release() }
                hardwareAgc = null
                record.release()
                onError("AudioRecord failed to start recording: ${e.message}")
                return false
            }

            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { hardwareAgc?.release() }
                hardwareAgc = null
                record.release()
                onError("AudioRecord state is not RECORDSTATE_RECORDING")
                return false
            }

            val mySessionId = ++activeSessionId
            activeRecord = record
            _isRecording = true
            sampleCount = 0

            captureThread = thread(name = "EqhoAudioCaptureThread") {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                val chunk = ShortArray(CHUNK_SAMPLES)
                try {
                    while (_isRecording) {
                        val currentRecord = synchronized(lock) {
                            if (activeSessionId != mySessionId) null else activeRecord
                        } ?: break
                        val readCount = currentRecord.read(chunk, 0, chunk.size)

                        if (readCount > 0) {
                            val chunkData = if (readCount == chunk.size) chunk.clone() else chunk.copyOf(readCount)
                            softwareAutoGain.processInPlace(chunkData)

                            val stillOwned = synchronized(lock) {
                                if (activeSessionId == mySessionId && _isRecording) {
                                    appendSamplesLocked(chunkData)
                                    true
                                } else {
                                    false
                                }
                            }

                            if (stillOwned) {
                                onChunk(chunkData)
                            }
                        } else if (readCount < 0) {
                            val stillOwned = synchronized(lock) {
                                activeSessionId == mySessionId && _isRecording
                            }
                            if (stillOwned) {
                                onError("AudioRecord read failed with code: $readCount")
                            }
                            break
                        }
                    }
                } catch (t: Throwable) {
                    val stillOwned = synchronized(lock) {
                        activeSessionId == mySessionId && _isRecording
                    }
                    if (stillOwned) {
                        onError("AudioRecord thread encountered exception: ${t.message}")
                    }
                } finally {
                    synchronized(lock) {
                        releaseRecordLocked(expectedSessionId = mySessionId)
                    }
                }
            }

            return true
        }
    }

    override fun stop(): ShortArray {
        synchronized(lock) {
            _isRecording = false
            activeSessionId++
            releaseRecordLocked()
            val result = sampleBuffer.copyOf(sampleCount)
            resetBufferLocked()
            return result
        }
    }

    override fun cancel() {
        synchronized(lock) {
            _isRecording = false
            activeSessionId++
            releaseRecordLocked()
            resetBufferLocked()
        }
    }

    private fun stopInternal() {
        _isRecording = false
        activeSessionId++
        releaseRecordLocked()
        resetBufferLocked()
    }

    private fun appendSamplesLocked(chunkData: ShortArray) {
        if (sampleCount >= MAX_SAMPLES) return
        val toTake = minOf(chunkData.size, MAX_SAMPLES - sampleCount)
        val needed = sampleCount + toTake
        if (needed > sampleBuffer.size) {
            var newCapacity = sampleBuffer.size
            while (newCapacity < needed) {
                newCapacity = minOf(newCapacity * 2, MAX_SAMPLES)
            }
            sampleBuffer = sampleBuffer.copyOf(newCapacity)
        }
        chunkData.copyInto(
            destination = sampleBuffer,
            destinationOffset = sampleCount,
            startIndex = 0,
            endIndex = toTake
        )
        sampleCount += toTake
    }

    private fun resetBufferLocked() {
        sampleCount = 0
        if (sampleBuffer.size > INITIAL_BUFFER_CAPACITY) {
            sampleBuffer = ShortArray(INITIAL_BUFFER_CAPACITY)
        }
    }

    /**
     * CRITICAL: stops and releases AudioRecord immediately so Android's green mic indicator turns off.
     * Guards against stale captureThread cleanup releasing a newly started session's recorder.
     */
    private fun releaseRecordLocked(expectedSessionId: Long? = null) {
        if (expectedSessionId != null && activeSessionId != expectedSessionId) {
            return
        }
        val agc = hardwareAgc
        hardwareAgc = null
        if (agc != null) {
            runCatching { agc.release() }
        }
        val record = activeRecord
        activeRecord = null
        if (record != null) {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            } catch (_: Exception) {
            } finally {
                try {
                    record.release()
                } catch (_: Exception) {
                }
            }
        }
    }
}
