package xyz.damt.eqho.models

import xyz.damt.eqho.engine.ModelFileSpec
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Multi-file (sherpa-onnx) model download support: WorkManager-safe serialization of file
 * sets and SHA-256/size verification used to decide "installed".
 *
 * Serialization format (WorkManager Data only carries primitives):
 * one file per line, fields joined by `|`: `filename|bytes|sha256|url`.
 */
object SherpaModelFiles {

    private const val FIELD_SEPARATOR = '|'
    private const val LINE_SEPARATOR = '\n'

    fun encode(files: List<ModelFileSpec>): String =
        files.joinToString(LINE_SEPARATOR.toString()) { f ->
            listOf(f.filename, f.bytes.toString(), f.sha256, f.url)
                .joinToString(FIELD_SEPARATOR.toString())
        }

    fun decode(encoded: String): List<ModelFileSpec>? {
        if (encoded.isBlank()) return null
        val parsed = mutableListOf<ModelFileSpec>()
        for (line in encoded.lines()) {
            if (line.isBlank()) return null
            val fields = line.split(FIELD_SEPARATOR)
            if (fields.size != 4) return null
            val (filename, bytesStr, sha256, url) = fields
            val bytes = bytesStr.toLongOrNull() ?: return null
            if (filename.isBlank() || sha256.isBlank() || url.isBlank()) return null
            if (filename.contains('/') || filename.contains('\\') || filename.contains("..")) return null
            parsed.add(ModelFileSpec(filename = filename, bytes = bytes, sha256 = sha256, url = url))
        }
        return parsed
    }

    fun totalBytes(files: List<ModelFileSpec>): Long = files.sumOf { it.bytes }

    fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Fast installed check: every file of the set exists with the exact expected size. */
    fun isComplete(modelDir: File, files: List<ModelFileSpec>): Boolean {
        if (files.isEmpty()) return false
        return files.all { spec ->
            val file = File(modelDir, spec.filename)
            file.isFile && file.length() == spec.bytes
        }
    }

    /**
     * Full verification: every file exists with the exact size AND matching SHA-256.
     * Used by the download worker before reporting success ("installed" only when every
     * file is verified).
     */
    fun verifyAll(modelDir: File, files: List<ModelFileSpec>): Boolean {
        if (files.isEmpty()) return false
        return files.all { spec ->
            val file = File(modelDir, spec.filename)
            file.isFile && file.length() == spec.bytes && sha256Of(file) == spec.sha256
        }
    }

    /** Bytes of a fully downloaded (non-`.part`) file set. */
    fun installedBytes(modelDir: File): Long {
        if (!modelDir.isDirectory) return 0L
        return modelDir.listFiles { f -> f.isFile && !f.name.endsWith(".part") }
            ?.sumOf { it.length() } ?: 0L
    }

    /** Delete partial `.part` files but keep already-verified files (downloads resume). */
    fun deletePartialFiles(modelDir: File) {
        if (!modelDir.isDirectory) return
        modelDir.listFiles { f -> f.isFile && f.name.endsWith(".part") }
            ?.forEach { it.delete() }
    }
}
