package xyz.damt.eqho.models

import xyz.damt.eqho.engine.ModelFileSpec
import java.io.File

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

/** Production single-host download: [ResumableModelDownloader] with the pinned hash mandatory. */
object ResumableSingleHostDownload : SingleHostFileDownload {
    override suspend fun download(
        url: String,
        targetDir: File,
        file: ModelFileSpec,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean
    ): DownloadOutcome =
        ResumableModelDownloader(allowInsecureHttp = false).download(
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
 * (github.com/damt-xyz/eqho-models), Hugging Face second. Any failure on one host —
 * HTTP error, network error, SHA-256 mismatch, or a stalled/short transfer — deletes
 * the failed partial file and tries the next host; a file from either host is used
 * only after it matches the pinned hash. Cancellation and the resumable `.part`
 * behaviour of the underlying downloader are preserved: an interrupted download
 * resumes on the next worker attempt.
 */
class OrderedHostFileDownloader(
    private val singleHost: SingleHostFileDownload = ResumableSingleHostDownload
) {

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
        var lastFailure: DownloadOutcome = DownloadOutcome.PermanentFailure("No download URL for ${file.filename}")
        for ((index, url) in urls.withIndex()) {
            if (isCancelled()) return DownloadOutcome.Cancelled
            val outcome = singleHost.download(url, targetDir, file, onProgress, isCancelled)
            when (outcome) {
                is DownloadOutcome.Success,
                DownloadOutcome.Cancelled -> return outcome
                else -> {
                    lastFailure = outcome
                    val hasFallbackHost = index < urls.lastIndex
                    if (hasFallbackHost) {
                        // Never carry bytes from a failed host into the next attempt.
                        val partFile = File(targetDir, "${file.filename}.part")
                        if (partFile.exists()) {
                            partFile.delete()
                        }
                    }
                }
            }
        }
        return lastFailure
    }
}
