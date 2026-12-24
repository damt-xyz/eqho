package xyz.damt.eqho.models

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import xyz.damt.eqho.data.modelsDir
import xyz.damt.eqho.data.resolvedModelFile
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.ime.EngineRuntimeManager
import java.io.File
import java.util.concurrent.TimeUnit

class ModelDownloadManager(
    private val context: Context,
    private val workManager: WorkManager = WorkManager.getInstance(context)
) {

    companion object {
        const val WORK_TAG = "eqho_model_download"
        fun uniqueWorkName(modelKey: String): String = "eqho_model_dl_$modelKey"
        const val MIN_INSTALLED_BYTES: Long = 1L * 1024L * 1024L
        fun modelTag(modelKey: String): String = "model:$modelKey"
    }

    private val refreshTrigger = MutableStateFlow(0L)

    private fun bumpRefresh() {
        refreshTrigger.value = System.currentTimeMillis()
    }

    fun enqueueDownload(model: MobileModelInfo) {
        if (isModelInstalled(model)) {
            bumpRefresh()
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val inputData = workDataOf(
            ModelDownloadWorker.KEY_MODEL_KEY to model.key,
            ModelDownloadWorker.KEY_DOWNLOAD_URL to model.downloadUrl,
            ModelDownloadWorker.KEY_GGML_FILENAME to model.ggmlFilename,
            ModelDownloadWorker.KEY_SIZE_MB to model.sizeMb
        )

        val workRequest = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .addTag(WORK_TAG)
            .addTag(modelTag(model.key))
            .setInputData(inputData)
            .build()

        // ExistingWorkPolicy.KEEP preserves active/pending work while cleanly starting
        // fresh work whenever prior unique work is finished (SUCCEEDED/FAILED/CANCELLED),
        // without blocking the calling UI thread.
        workManager.enqueueUniqueWork(uniqueWorkName(model.key), ExistingWorkPolicy.KEEP, workRequest)
        bumpRefresh()
    }

    fun cancelDownload(model: MobileModelInfo, deletePartial: Boolean = true) {
        workManager.cancelUniqueWork(uniqueWorkName(model.key))
        if (deletePartial) {
            val partFile = File(modelsDir(context), "${model.ggmlFilename}.part")
            if (partFile.exists()) {
                partFile.delete()
            }
        }
        bumpRefresh()
    }

    fun deleteModel(model: MobileModelInfo): Boolean {
        cancelDownload(model, deletePartial = true)

        val targetFile = resolvedModelFile(context, model.ggmlFilename)
        if (EngineRuntimeManager.loadedModelPath == targetFile.absolutePath) {
            EngineRuntimeManager.unloadNow()
        }

        val partFile = File(modelsDir(context), "${model.ggmlFilename}.part")
        val deletedTarget = if (targetFile.exists()) targetFile.delete() else false
        val deletedPart = if (partFile.exists()) partFile.delete() else false
        workManager.pruneWork()
        bumpRefresh()
        return deletedTarget || deletedPart || !targetFile.exists()
    }

    fun isModelInstalled(model: MobileModelInfo): Boolean {
        val file = resolvedModelFile(context, model.ggmlFilename)
        return file.exists() && file.isFile && file.length() >= MIN_INSTALLED_BYTES
    }

    fun installedModels(models: List<MobileModelInfo>): List<MobileModelInfo> {
        return models.filter { isModelInstalled(it) }
    }

    fun totalOfflineStorageBytes(): Long {
        val dir = modelsDir(context)
        if (!dir.exists() || !dir.isDirectory) return 0L
        return dir.listFiles { file -> file.isFile && file.name.endsWith(".bin") }
            ?.sumOf { it.length() } ?: 0L
    }

    fun observeDownloads(models: List<MobileModelInfo>): Flow<Map<String, ModelDownloadProgress>> {
        return combine(
            workManager.getWorkInfosByTagFlow(WORK_TAG),
            refreshTrigger
        ) { workInfos, _ ->
            val result = mutableMapOf<String, ModelDownloadProgress>()
            for (model in models) {
                val installed = isModelInstalled(model)
                val mTag = modelTag(model.key)

                val matchingInfos = workInfos.filter { info ->
                    info.tags.contains(mTag) ||
                    info.progress.getString(ModelDownloadWorker.PROGRESS_MODEL_KEY) == model.key ||
                    info.outputData.getString(ModelDownloadWorker.PROGRESS_MODEL_KEY) == model.key
                }

                val matching = matchingInfos.firstOrNull { !it.state.isFinished }
                    ?: matchingInfos.lastOrNull()

                val progress = when {
                    matching != null && matching.state == WorkInfo.State.RUNNING -> {
                        val pct = matching.progress.getInt(ModelDownloadWorker.PROGRESS_PERCENT, 0)
                        val downloaded = matching.progress.getLong(ModelDownloadWorker.PROGRESS_DOWNLOADED_BYTES, 0L)
                        val total = matching.progress.getLong(ModelDownloadWorker.PROGRESS_TOTAL_BYTES, 0L)
                        ModelDownloadProgress(
                            modelKey = model.key,
                            status = ModelDownloadStatus.DOWNLOADING,
                            progressPercent = pct,
                            downloadedBytes = downloaded,
                            totalBytes = total
                        )
                    }
                    matching != null && (matching.state == WorkInfo.State.ENQUEUED || matching.state == WorkInfo.State.BLOCKED) -> {
                        ModelDownloadProgress(
                            modelKey = model.key,
                            status = ModelDownloadStatus.QUEUED
                        )
                    }
                    installed -> {
                        val file = resolvedModelFile(context, model.ggmlFilename)
                        val size = file.length()
                        ModelDownloadProgress(
                            modelKey = model.key,
                            status = ModelDownloadStatus.INSTALLED,
                            progressPercent = 100,
                            downloadedBytes = size,
                            totalBytes = size
                        )
                    }
                    matching != null && matching.state == WorkInfo.State.FAILED -> {
                        val err = matching.outputData.getString(ModelDownloadWorker.OUTPUT_ERROR)
                        ModelDownloadProgress(
                            modelKey = model.key,
                            status = ModelDownloadStatus.FAILED,
                            errorMessage = err
                        )
                    }
                    matching != null && matching.state == WorkInfo.State.CANCELLED -> {
                        ModelDownloadProgress(
                            modelKey = model.key,
                            status = ModelDownloadStatus.CANCELLED
                        )
                    }
                    else -> {
                        ModelDownloadProgress(
                            modelKey = model.key,
                            status = ModelDownloadStatus.NOT_INSTALLED
                        )
                    }
                }
                result[model.key] = progress
            }
            result
        }
    }
}
