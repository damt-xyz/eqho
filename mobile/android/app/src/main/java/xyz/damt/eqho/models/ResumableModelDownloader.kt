package xyz.damt.eqho.models

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import xyz.damt.eqho.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed class DownloadOutcome {
    data class Success(val file: File, val bytes: Long) : DownloadOutcome()
    data class RetryableFailure(val reason: String) : DownloadOutcome()
    data class PermanentFailure(val reason: String) : DownloadOutcome()
    data object Cancelled : DownloadOutcome()
}

object ModelDownloadError {
    const val IntegrityFailed = "IntegrityFailed"
}

class ResumableModelDownloader(
    val allowInsecureHttp: Boolean = false,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000
) {

    suspend fun download(
        url: String,
        targetDir: File,
        ggmlFilename: String,
        expectedTotalBytes: Long = -1L,
        minExpectedBytes: Long = 0L,
        expectedSha256: String = "",
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false }
    ): DownloadOutcome {
        if (ggmlFilename.contains('/') || ggmlFilename.contains('\\') || ggmlFilename.contains("..")) {
            return DownloadOutcome.PermanentFailure("Safe filename check failed: $ggmlFilename")
        }
        if (!allowInsecureHttp && !url.startsWith("https://", ignoreCase = true)) {
            return DownloadOutcome.PermanentFailure("Insecure HTTP not allowed: $url")
        }
        if (isCancelled()) return DownloadOutcome.Cancelled

        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }

        val partFile = File(targetDir, "$ggmlFilename.part")
        val finalFile = File(targetDir, ggmlFilename)

        var currentUrl = url
        var redirects = 0
        val maxRedirects = 5

        try {
            while (true) {
                if (isCancelled()) return DownloadOutcome.Cancelled
                currentCoroutineContext().ensureActive()

                if (!allowInsecureHttp && !currentUrl.startsWith("https://", ignoreCase = true)) {
                    return DownloadOutcome.PermanentFailure("Insecure HTTP redirect not allowed: $currentUrl")
                }

                val existingBytes = if (partFile.exists()) partFile.length() else 0L

                val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "Eqho-Android/${BuildConfig.VERSION_NAME}")
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }

                val responseCode = try {
                    connection.responseCode
                } catch (e: Exception) {
                    connection.disconnect()
                    throw e
                }

                // Check redirects (301, 302, 303, 307, 308)
                if (responseCode in listOf(
                        HttpURLConnection.HTTP_MOVED_PERM,
                        HttpURLConnection.HTTP_MOVED_TEMP,
                        HttpURLConnection.HTTP_SEE_OTHER,
                        307,
                        308
                    )
                ) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (location.isNullOrBlank()) {
                        return DownloadOutcome.PermanentFailure("Redirect without Location header")
                    }
                    redirects++
                    if (redirects > maxRedirects) {
                        return DownloadOutcome.PermanentFailure("Too many redirects ($redirects)")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }

                when (responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        return handleStream(
                            connection = connection,
                            partFile = partFile,
                            finalFile = finalFile,
                            append = false,
                            existingBytes = 0L,
                            expectedTotalBytes = expectedTotalBytes,
                            minExpectedBytes = minExpectedBytes,
                            expectedSha256 = expectedSha256,
                            onProgress = onProgress,
                            isCancelled = isCancelled
                        )
                    }
                    HttpURLConnection.HTTP_PARTIAL -> {
                        return handleStream(
                            connection = connection,
                            partFile = partFile,
                            finalFile = finalFile,
                            append = true,
                            existingBytes = existingBytes,
                            expectedTotalBytes = expectedTotalBytes,
                            minExpectedBytes = minExpectedBytes,
                            expectedSha256 = expectedSha256,
                            onProgress = onProgress,
                            isCancelled = isCancelled
                        )
                    }
                    416 -> { // 416 Range Not Satisfiable
                        connection.disconnect()
                        if (partFile.exists()) {
                            partFile.delete()
                        }
                        return DownloadOutcome.RetryableFailure("HTTP 416 Range Not Satisfiable: partial file reset")
                    }
                    HttpURLConnection.HTTP_UNAUTHORIZED,
                    HttpURLConnection.HTTP_FORBIDDEN,
                    HttpURLConnection.HTTP_NOT_FOUND,
                    HttpURLConnection.HTTP_BAD_METHOD,
                    HttpURLConnection.HTTP_GONE -> {
                        val msg = connection.responseMessage
                        connection.disconnect()
                        return DownloadOutcome.PermanentFailure("HTTP $responseCode: $msg")
                    }
                    else -> {
                        val msg = connection.responseMessage
                        connection.disconnect()
                        return if (responseCode in 400..499) {
                            DownloadOutcome.PermanentFailure("HTTP $responseCode: $msg")
                        } else {
                            DownloadOutcome.RetryableFailure("HTTP $responseCode: $msg")
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            return DownloadOutcome.Cancelled
        } catch (e: IOException) {
            return DownloadOutcome.RetryableFailure("Network error: ${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            return DownloadOutcome.PermanentFailure("Unexpected error: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun handleStream(
        connection: HttpURLConnection,
        partFile: File,
        finalFile: File,
        append: Boolean,
        existingBytes: Long,
        expectedTotalBytes: Long,
        minExpectedBytes: Long,
        expectedSha256: String,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean
    ): DownloadOutcome {
        var totalBytes = -1L
        if (append) {
            val contentRange = connection.getHeaderField("Content-Range")
            if (!contentRange.isNullOrBlank()) {
                val slash = contentRange.lastIndexOf('/')
                if (slash != -1 && slash + 1 < contentRange.length) {
                    val totalStr = contentRange.substring(slash + 1).trim()
                    if (totalStr != "*") {
                        totalBytes = totalStr.toLongOrNull() ?: -1L
                    }
                }
            }
            if (totalBytes <= 0L) {
                val cl = connection.contentLengthLong
                if (cl >= 0L) {
                    totalBytes = existingBytes + cl
                }
            }
        } else {
            totalBytes = connection.contentLengthLong
        }

        if (totalBytes <= 0L && expectedTotalBytes > 0L) {
            totalBytes = expectedTotalBytes
        }

        var downloadedBytes = existingBytes
        val buffer = ByteArray(64 * 1024)
        var lastProgressTime = System.currentTimeMillis()
        var lastProgressBytes = downloadedBytes
        val progressThrottleMs = 200L
        val progressThrottleBytes = 256 * 1024L

        onProgress(downloadedBytes, totalBytes)

        try {
            connection.inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    while (true) {
                        if (isCancelled()) {
                            return DownloadOutcome.Cancelled
                        }
                        currentCoroutineContext().ensureActive()

                        val read = input.read(buffer)
                        if (read == -1) break

                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = System.currentTimeMillis()
                        val bytesDelta = downloadedBytes - lastProgressBytes
                        val timeDelta = now - lastProgressTime
                        if (bytesDelta >= progressThrottleBytes || timeDelta >= progressThrottleMs) {
                            onProgress(downloadedBytes, totalBytes)
                            lastProgressTime = now
                            lastProgressBytes = downloadedBytes
                        }

                        if (isCancelled()) {
                            return DownloadOutcome.Cancelled
                        }
                        currentCoroutineContext().ensureActive()
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }

        if (isCancelled()) {
            return DownloadOutcome.Cancelled
        }
        currentCoroutineContext().ensureActive()

        onProgress(downloadedBytes, totalBytes)

        val partSize = partFile.length()

        // Integrity guard: reject responses smaller than minExpectedBytes and delete corrupt .part
        if (minExpectedBytes > 0L && partSize < minExpectedBytes) {
            partFile.delete()
            return DownloadOutcome.PermanentFailure(
                "${ModelDownloadError.IntegrityFailed}: downloaded $partSize bytes, minimum expected $minExpectedBytes"
            )
        }

        // Integrity check: if server supplied a known expectedTotalBytes > 0 and final size != expectedTotalBytes
        val requiredTotal = if (expectedTotalBytes > 0L) expectedTotalBytes else totalBytes
        if (requiredTotal > 0L && partSize != requiredTotal) {
            return DownloadOutcome.RetryableFailure(
                "Incomplete download: expected $requiredTotal bytes, got $partSize"
            )
        }

        // SHA-256 integrity check (multi-file model sets), BEFORE the atomic promotion: the
        // `.part` file must verify before it is renamed into place, so an unverified file is
        // never treated as done. A mismatch is permanent, not retryable, so the worker does
        // not loop on a corrupt source; the corrupt `.part` is deleted so the next attempt
        // re-downloads it from scratch. Single-file Whisper downloads pass no hash and are
        // unaffected.
        if (expectedSha256.isNotBlank()) {
            val actualSha = runCatching { SherpaModelFiles.sha256Of(partFile) }.getOrNull()
            if (actualSha != expectedSha256) {
                partFile.delete()
                return DownloadOutcome.PermanentFailure(
                    "${ModelDownloadError.IntegrityFailed}: SHA-256 mismatch for ${finalFile.name}"
                )
            }
        }

        // Atomic promotion
        if (finalFile.exists()) {
            finalFile.delete()
        }
        val promoted = partFile.renameTo(finalFile)
        if (!promoted) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }

        return DownloadOutcome.Success(finalFile, finalFile.length())
    }
}
