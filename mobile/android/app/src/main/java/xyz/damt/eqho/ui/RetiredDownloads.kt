package xyz.damt.eqho.ui

import java.io.File
import java.nio.file.Files

/** Only completed, direct children of the two private storage roots are candidates. */
data class RetiredDownload(val file: File, val bytes: Long)

private fun safeTree(file: File): Boolean = !Files.isSymbolicLink(file.toPath()) &&
    (!file.isDirectory || file.listFiles()?.all { safeTree(it) } == true)

fun retiredDownloads(root: File, currentWhisperFiles: Set<String>, currentOnnxKeys: Set<String>): List<RetiredDownload> {
    val whisper = File(root, "whispercpp")
    val onnx = File(root, "onnx")
    fun children(parent: File): List<File> = if (safeTreeParent(parent, root)) parent.listFiles().orEmpty().toList() else emptyList()
    return (children(whisper).filter { it.isFile && it.name.startsWith("ggml-") && it.name.endsWith(".bin") && it.length() > 0 && it.name !in currentWhisperFiles } +
        children(onnx).filter { it.isDirectory && File(it, ".verified").isFile && it.name !in currentOnnxKeys })
        .filter { safeTree(it) }.map { file -> RetiredDownload(file, if (file.isFile) file.length() else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }) }
}

private fun safeTreeParent(parent: File, root: File): Boolean =
    !Files.isSymbolicLink(root.toPath()) && !Files.isSymbolicLink(parent.toPath()) && parent.canonicalFile.parentFile == root.canonicalFile

fun removeRetiredDownload(root: File, candidate: RetiredDownload, currentWhisperFiles: Set<String>, currentOnnxKeys: Set<String>): Boolean {
    val fresh = retiredDownloads(root, currentWhisperFiles, currentOnnxKeys).firstOrNull { it.file.absolutePath == candidate.file.absolutePath } ?: return false
    return fresh.file.deleteRecursively()
}
