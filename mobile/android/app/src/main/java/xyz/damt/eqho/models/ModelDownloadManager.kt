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
import xyz.damt.eqho.data.onnxModelDir
import xyz.damt.eqho.data.onnxModelsRootDir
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

        // Multi-file (sherpa-onnx) models download a verified file set into
        // filesDir/models/onnx/<key>/; Whisper models keep their single-file flow.
        val inputData = if (model.isOnnxModel) {
            workDataOf(
                ModelDownloadWorker.KEY_MODEL_KEY to model.key,
                ModelDownloadWorker.KEY_FILE_SETS to SherpaModelFiles.encode(model.onnxFiles)
            )
        } else {
            workDataOf(
                ModelDownloadWorker.KEY_MODEL_KEY to model.key,
                ModelDownloadWorker.KEY_DOWNLOAD_URL to model.downloadUrl,
                ModelDownloadWorker.KEY_GGML_FILENAME to model.ggmlFilename,
                ModelDownloadWorker.KEY_SIZE_MB to model.sizeMb
            )
        }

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
            if (model.isOnnxModel) {
                // Keep verified files so the multi-file download resumes; drop stale .part data.
                SherpaModelFiles.deletePartialFiles(onnxModelDir(context, model.key))
            } else {
                val partFile = File(modelsDir(context), "${model.ggmlFilename}.part")
                if (partFile.exists()) {
                    partFile.delete()
                }
            }
        }
        bumpRefresh()
    }

    fun deleteModel(model: MobileModelInfo): Boolean {
        cancelDownload(model, deletePartial = true)

        if (model.isOnnxModel) {
            // One sherpa model = one folder: deleting removes the whole folder.
            val modelDir = onnxModelDir(context, model.key)
            if (EngineRuntimeManager.loadedModelPath == modelDir.absolutePath) {
                EngineRuntimeManager.unloadNow()
            }
            val deleted = !modelDir.exists() || modelDir.deleteRecursively()
            workManager.pruneWork()
            bumpRefresh()
            return deleted
        }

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
        if (model.isOnnxModel) {
            // Installed only when every file of the set is present with the exact size
            // AND the worker wrote the `.verified` marker after full SHA-256 verification.
            val dir = onnxModelDir(context, model.key)
            return SherpaModelFiles.isComplete(dir, model.onnxFiles) &&
                SherpaModelFiles.isVerified(dir)
        }
        val file = resolvedModelFile(context, model.ggmlFilename)
        return file.exists() && file.isFile && file.length() >= MIN_INSTALLED_BYTES
    }

    fun installedModels(models: List<MobileModelInfo>): List<MobileModelInfo> {
        return models.filter { isModelInstalled(it) }
    }

    /** The installed models by key, straight from disk: known before [observeDownloads] answers. */
    fun installedStates(models: List<MobileModelInfo>): Map<String, ModelDownloadProgress> =
        installedModels(models).associate { it.key to installedState(it) }

    private fun installedState(model: MobileModelInfo): ModelDownloadProgress {
        // Never resolve onnx models through the empty ggmlFilename.
        val size = if (model.isOnnxModel) {
            SherpaModelFiles.installedBytes(onnxModelDir(context, model.key))
        } else {
            resolvedModelFile(context, model.ggmlFilename).length()
        }
        return ModelDownloadProgress(
            modelKey = model.key,
            status = ModelDownloadStatus.INSTALLED,
            progressPercent = 100,
            downloadedBytes = size,
            totalBytes = size
        )
    }

    fun totalOfflineStorageBytes(): Long {
        val dir = modelsDir(context)
        val whisperBytes = if (!dir.exists() || !dir.isDirectory) 0L
        else dir.listFiles { file -> file.isFile && file.name.endsWith(".bin") }
            ?.sumOf { it.length() } ?: 0L

        val onnxRoot = onnxModelsRootDir(context)
        val onnxBytes = if (!onnxRoot.exists() || !onnxRoot.isDirectory) 0L
        else onnxRoot.listFiles { file -> file.isDirectory }
            ?.sumOf { SherpaModelFiles.installedBytes(it) } ?: 0L

        return whisperBytes + onnxBytes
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
                    installed -> installedState(model)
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
