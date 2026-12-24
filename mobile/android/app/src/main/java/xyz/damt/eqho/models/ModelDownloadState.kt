package xyz.damt.eqho.models

enum class ModelDownloadStatus {
    NOT_INSTALLED,
    QUEUED,
    DOWNLOADING,
    INSTALLED,
    FAILED,
    CANCELLED
}

data class ModelDownloadProgress(
    val modelKey: String,
    val status: ModelDownloadStatus,
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String? = null
)
