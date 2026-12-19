package xyz.damt.eqho.models

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import xyz.damt.eqho.engine.ModelFileSpec
import java.io.File
import java.net.URI

/**
 * One single-host download attempt of a [ModelFileSpec] through the resumable
 * downloader: the pinned size and SHA-256 are always enforced (the hash is
 * verified on the `.part` file before any rename), regardless of the host.
 */
fun interface SingleHostFileDownload {
    suspend fun download(
        url: String,
        targetDir: File,
        file: ModelFileSpec,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean
    ): DownloadOutcome
}

/**
 * Production single-host download: [ResumableModelDownloader] with the pinned size and
 * SHA-256 mandatory. [allowInsecureHttp] is injectable only so tests can use a local
 * HTTP server; production always uses the default `false`.
 */
class ResumableSingleHostDownload(
    private val allowInsecureHttp: Boolean = false
) : SingleHostFileDownload {
    override suspend fun download(
        url: String,
        targetDir: File,
        file: ModelFileSpec,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean
    ): DownloadOutcome =
        ResumableModelDownloader(allowInsecureHttp = allowInsecureHttp).download(
            url = url,
            targetDir = targetDir,
            ggmlFilename = file.filename,
            expectedTotalBytes = file.bytes,
            minExpectedBytes = 0L,
            expectedSha256 = file.sha256,
            onProgress = onProgress,
            isCancelled = isCancelled
        )
}

/**
 * Host-ordered fallback download for one [ModelFileSpec]: our GitHub release first
 * (github.com/damt-xyz/eqho-models), Hugging Face second. A file from either host is
 * used only after it matches the pinned size and SHA-256 (enforced by the single-host
 * downloader, never bypassed here).
 *
 * - A [DownloadOutcome.RetryableFailure] (network drop, HTTP 5xx, 416 reset) retries the
 *   SAME host up to [MAX_ATTEMPTS_PER_HOST] times in total with a short backoff, resuming
 *   the existing `.part` file each time.
 * - Only when the retries are exhausted, or on a permanent/integrity failure, the next
 *   host is tried from byte 0 and the `.part` is deleted.
 * - Bytes written by one host are never reused for another: a `<filename>.part.host`
 *   sidecar names the host that wrote the `.part`; a missing or different sidecar makes
 *   the `.part` be discarded at the start of every attempt (also across worker attempts).
 */
class OrderedHostFileDownloader(
    private val singleHost: SingleHostFileDownload = ResumableSingleHostDownload(),
    private val sleeper: suspend (millis: Long) -> Unit = { delay(it) }
) {

    companion object {
        const val MAX_ATTEMPTS_PER_HOST = 3
        /** Wait before retry n (1-based): 2 s, then 5 s. */
        val BACKOFF_MS = longArrayOf(2_000L, 5_000L)
        private const val SLEEP_SLICE_MS = 250L
        const val HOST_SIDECAR_SUFFIX = ".part.host"
    }

    suspend fun download(
        file: ModelFileSpec,
        targetDir: File,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false }
    ): DownloadOutcome {
        val urls = file.orderedUrls
        if (urls.isEmpty()) {
            return DownloadOutcome.PermanentFailure("No download URL for ${file.filename}")
        }
        val partFile = File(targetDir, "${file.filename}.part")
        val sidecar = File(targetDir, "${file.filename}$HOST_SIDECAR_SUFFIX")
        var lastFailure: DownloadOutcome = DownloadOutcome.PermanentFailure("No download URL for ${file.filename}")

        for ((index, url) in urls.withIndex()) {
            val host = hostOf(url)
            var attempt = 0
            hostLoop@ while (true) {
                if (isCancelled()) return DownloadOutcome.Cancelled
                attempt++
                prepareForHost(partFile, sidecar, host, targetDir)

                val outcome = singleHost.download(url, targetDir, file, onProgress, isCancelled)
                when (outcome) {
                    is DownloadOutcome.Success -> {
                        sidecar.delete()
                        return outcome
                    }
                    DownloadOutcome.Cancelled -> return outcome
                    is DownloadOutcome.RetryableFailure -> {
                        lastFailure = outcome
                        if (attempt < MAX_ATTEMPTS_PER_HOST) {
                            if (!waitBeforeRetry(BACKOFF_MS[(attempt - 1).coerceAtMost(BACKOFF_MS.lastIndex)], isCancelled)) {
                                return DownloadOutcome.Cancelled
                            }
                            continue@hostLoop
                        }
                    }
                    is DownloadOutcome.PermanentFailure -> lastFailure = outcome
                }
                break@hostLoop
            }
            // Retries exhausted, or a permanent / integrity failure on this host.
            if (index < urls.lastIndex) {
                // Never carry bytes from a failed host into the next attempt.
                partFile.delete()
                sidecar.delete()
            } else if (!partFile.exists()) {
                sidecar.delete()
            }
        }
        return lastFailure
    }

    /** Discards a `.part` that was not written by [host]; records [host] as its writer. */
    private fun prepareForHost(partFile: File, sidecar: File, host: String, targetDir: File) {
        if (partFile.exists()) {
            val writer = runCatching { if (sidecar.exists()) sidecar.readText().trim() else null }.getOrNull()
            if (writer == null || writer != host) {
                partFile.delete()
                sidecar.delete()
            }
        } else {
            sidecar.delete()
        }
        if (!targetDir.exists()) targetDir.mkdirs()
        runCatching { sidecar.writeText(host) }
    }

    /** Returns false when cancelled while waiting. */
    private suspend fun waitBeforeRetry(totalMs: Long, isCancelled: () -> Boolean): Boolean {
        var remaining = totalMs
        try {
            while (remaining > 0L) {
                if (isCancelled()) return false
                val slice = minOf(SLEEP_SLICE_MS, remaining)
                sleeper(slice)
                remaining -= slice
            }
        } catch (e: CancellationException) {
            return false
        }
        return !isCancelled()
    }

    private fun hostOf(url: String): String =
        runCatching { URI(url).host?.lowercase() }.getOrNull() ?: url
}
