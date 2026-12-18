package xyz.damt.eqho.models

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import xyz.damt.eqho.data.modelsDir
import xyz.damt.eqho.data.onnxModelDir

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_MODEL_KEY = "KEY_MODEL_KEY"
        const val KEY_DOWNLOAD_URL = "KEY_DOWNLOAD_URL"
        const val KEY_GGML_FILENAME = "KEY_GGML_FILENAME"
        const val KEY_SIZE_MB = "KEY_SIZE_MB"

        /**
         * Multi-file (sherpa-onnx) mode: encoded file set, one `filename|bytes|sha256|url`
         * per line (see [SherpaModelFiles.encode]). When present, the worker downloads every
         * file into `filesDir/models/onnx/<key>/` and reports one aggregate progress bar.
         */
        const val KEY_FILE_SETS = "KEY_FILE_SETS"

        const val PROGRESS_MODEL_KEY = "PROGRESS_MODEL_KEY"
        const val PROGRESS_PERCENT = "PROGRESS_PERCENT"
        const val PROGRESS_DOWNLOADED_BYTES = "PROGRESS_DOWNLOADED_BYTES"
        const val PROGRESS_TOTAL_BYTES = "PROGRESS_TOTAL_BYTES"

        const val OUTPUT_ERROR = "OUTPUT_ERROR"
    }

    override suspend fun doWork(): Result {
        val modelKey = inputData.getString(KEY_MODEL_KEY)
            ?: inputData.getString("model_key")
            ?: return Result.failure(workDataOf(OUTPUT_ERROR to "Missing modelKey"))

        val fileSetsEncoded = inputData.getString(KEY_FILE_SETS)
        if (!fileSetsEncoded.isNullOrBlank()) {
            return downloadFileSet(modelKey, fileSetsEncoded)
        }

        val downloadUrl = inputData.getString(KEY_DOWNLOAD_URL)
            ?: inputData.getString("download_url")
            ?: return Result.failure(workDataOf(OUTPUT_ERROR to "Missing downloadUrl"))

        val ggmlFilename = inputData.getString(KEY_GGML_FILENAME)
            ?: inputData.getString("ggml_filename")
            ?: return Result.failure(workDataOf(OUTPUT_ERROR to "Missing ggmlFilename"))

        val sizeMb = if (inputData.keyValueMap.containsKey(KEY_SIZE_MB)) {
            inputData.getLong(KEY_SIZE_MB, 0L)
        } else {
            inputData.getLong("size_mb", 0L)
        }

        // Validate downloadUrl starts with https://huggingface.co/
        if (!downloadUrl.startsWith("https://huggingface.co/")) {
            return Result.failure(
                workDataOf(OUTPUT_ERROR to "Untrusted download URL: must start with https://huggingface.co/")
            )
        }

        // Guard against HTML error pages: at least 50% nominal MB, min 1 MB
        val minExpectedBytes = maxOf(1L * 1024L * 1024L, (sizeMb * 1024L * 1024L) / 2L)

        val targetDir = modelsDir(applicationContext)
        val downloader = ResumableModelDownloader(allowInsecureHttp = false)

        val outcome = downloader.download(
            url = downloadUrl,
            targetDir = targetDir,
            ggmlFilename = ggmlFilename,
            expectedTotalBytes = -1L,
            minExpectedBytes = minExpectedBytes,
            onProgress = { downloadedBytes, totalBytes ->
                val pct = if (totalBytes > 0L) {
                    ((downloadedBytes.toDouble() / totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                setProgress(
                    workDataOf(
                        PROGRESS_MODEL_KEY to modelKey,
                        PROGRESS_PERCENT to pct,
                        PROGRESS_DOWNLOADED_BYTES to downloadedBytes,
                        PROGRESS_TOTAL_BYTES to totalBytes
                    )
                )
            },
            isCancelled = { isStopped }
        )

        return when (outcome) {
            is DownloadOutcome.Success -> {
                Result.success(
                    workDataOf(
                        PROGRESS_MODEL_KEY to modelKey,
                        PROGRESS_PERCENT to 100
                    )
                )
            }
            is DownloadOutcome.RetryableFailure -> {
                if (runAttemptCount < 3) {
                    Result.retry()
                } else {
                    Result.failure(workDataOf(OUTPUT_ERROR to outcome.reason))
                }
            }
            is DownloadOutcome.PermanentFailure -> {
                Result.failure(workDataOf(OUTPUT_ERROR to outcome.reason))
            }
            DownloadOutcome.Cancelled -> {
                Result.failure(workDataOf(OUTPUT_ERROR to "Cancelled"))
            }
        }
    }

    /**
     * Multi-file mode: one model = a set of files with exact sizes + SHA-256, downloaded
     * resumably into `filesDir/models/onnx/<key>/`, verified per file, reported as one
     * aggregate progress bar. Success only when every file is verified.
     */
    private suspend fun downloadFileSet(modelKey: String, fileSetsEncoded: String): Result {
        val files = SherpaModelFiles.decode(fileSetsEncoded)
        if (files.isNullOrEmpty()) {
            return Result.failure(workDataOf(OUTPUT_ERROR to "Invalid or empty file set for $modelKey"))
        }
        for (file in files) {
            // Host-ordered download: our GitHub releases first, Hugging Face second. The
            // pinned SHA-256 is enforced on every host; an unlisted host is rejected.
            for (url in file.orderedUrls) {
                val trusted = url.startsWith("https://github.com/damt-xyz/eqho-models/") ||
                    url.startsWith("https://huggingface.co/")
                if (!trusted) {
                    return Result.failure(
                        workDataOf(OUTPUT_ERROR to "Untrusted download URL: must start with https://github.com/damt-xyz/eqho-models/ or https://huggingface.co/")
                    )
                }
            }
        }

        val modelDir = onnxModelDir(applicationContext, modelKey)
        if (!modelDir.exists()) {
            modelDir.mkdirs()
        }
        val downloader = OrderedHostFileDownloader()
        val totalBytes = SherpaModelFiles.totalBytes(files)
        // Existing files count as done only when their SHA-256 verifies; a same-size
        // file with a wrong hash is corrupt, gets deleted, and is re-downloaded below.
        val completed = SherpaModelFiles.verifiedCompletedFiles(modelDir, files)
        // The set is not complete (or a corrupt file was just deleted): any stale
        // `.verified` marker no longer reflects the files on disk.
        if (completed.size < files.size) {
            SherpaModelFiles.clearVerified(modelDir)
        }

        var doneBytes = completed.sumOf { it.bytes }

        suspend fun reportProgress(fileDownloaded: Long) {
            val downloaded = (doneBytes + fileDownloaded).coerceAtMost(totalBytes)
            val pct = if (totalBytes > 0L) {
                ((downloaded.toDouble() / totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
            } else {
                0
            }
            setProgress(
                workDataOf(
                    PROGRESS_MODEL_KEY to modelKey,
                    PROGRESS_PERCENT to pct,
                    PROGRESS_DOWNLOADED_BYTES to downloaded,
                    PROGRESS_TOTAL_BYTES to totalBytes
                )
            )
        }

        reportProgress(0L)

        for (file in files) {
            if (isStopped) {
                return Result.failure(workDataOf(OUTPUT_ERROR to "Cancelled"))
            }
            if (file in completed) {
                continue
            }
            val outcome = downloader.download(
                file = file,
                targetDir = modelDir,
                onProgress = { fileDownloaded, _ -> reportProgress(fileDownloaded) },
                isCancelled = { isStopped }
            )
            when (outcome) {
                is DownloadOutcome.Success -> doneBytes += file.bytes
                is DownloadOutcome.RetryableFailure -> {
                    return if (runAttemptCount < 3) Result.retry()
                    else Result.failure(workDataOf(OUTPUT_ERROR to outcome.reason))
                }
                is DownloadOutcome.PermanentFailure ->
                    return Result.failure(workDataOf(OUTPUT_ERROR to outcome.reason))
                DownloadOutcome.Cancelled ->
                    return Result.failure(workDataOf(OUTPUT_ERROR to "Cancelled"))
            }
        }

        // "Installed" only when every file of the set verified; the `.verified` marker
        // written here is required for the installed state and for engine loading.
        return if (SherpaModelFiles.verifyAll(modelDir, files)) {
            SherpaModelFiles.markVerified(modelDir)
            Result.success(
                workDataOf(
                    PROGRESS_MODEL_KEY to modelKey,
                    PROGRESS_PERCENT to 100
                )
            )
        } else {
            Result.failure(workDataOf(OUTPUT_ERROR to "Model file set verification failed for $modelKey"))
        }
    }
}
