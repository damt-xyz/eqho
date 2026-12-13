package xyz.damt.eqho.models

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import xyz.damt.eqho.data.modelsDir

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_MODEL_KEY = "KEY_MODEL_KEY"
        const val KEY_DOWNLOAD_URL = "KEY_DOWNLOAD_URL"
        const val KEY_GGML_FILENAME = "KEY_GGML_FILENAME"
        const val KEY_SIZE_MB = "KEY_SIZE_MB"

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
            is DownloadOutcome.Cancelled -> {
                Result.failure(workDataOf(OUTPUT_ERROR to "Cancelled"))
            }
        }
    }
}
