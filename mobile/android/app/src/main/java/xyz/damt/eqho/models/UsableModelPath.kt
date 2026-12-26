package xyz.damt.eqho.models

import xyz.damt.eqho.engine.FolderModels
import java.io.File

/**
 * The ONE shared rule for "is this resolved model path usable by the engine?".
 *
 * - Whisper ggml models resolve to a single file: usable when that file exists.
 * - sherpa-onnx models and TinyASR packs resolve to a directory (`filesDir/models/onnx/<key>/`):
 *   usable only when it passes the SAME installed/verified rule the download
 *   manager uses — every file of the set present with the exact expected size
 *   AND the `.verified` marker written after full SHA-256 verification.
 *
 * Every caller that gates on a resolved model path (dictation keyboard,
 * floating button, scratchpad, audio-file transcription, diagnostics, prewarm)
 * must use this instead of `File(path).isFile`, which silently rejects every
 * sherpa model directory.
 */
object UsableModelPath {

    fun isUsable(modelPath: String): Boolean {
        if (modelPath.isBlank()) return false
        val target = File(modelPath)
        if (target.isFile) return true
        if (!target.isDirectory) return false
        val files = FolderModels.filesForKey(target.name) ?: return false
        return SherpaModelFiles.isComplete(target, files) &&
            SherpaModelFiles.isVerified(target)
    }
}
