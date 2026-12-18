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
 * one file per line, fields joined by `|`: `filename|bytes|sha256|url`
 * plus an optional fifth field with the comma-joined fallback URLs:
 * `filename|bytes|sha256|url|fallback1,fallback2`.
 */
object SherpaModelFiles {

    private const val FIELD_SEPARATOR = '|'
    private const val LINE_SEPARATOR = '\n'
    private const val FALLBACK_URL_SEPARATOR = ','

    /**
     * Marker file written into a model directory only after every file of the set passed
     * full SHA-256 verification. "Installed" and engine loading both require it, so a
     * partially downloaded or tampered file set is never treated as usable.
     */
    const val VERIFIED_MARKER = ".verified"

    fun encode(files: List<ModelFileSpec>): String =
        files.joinToString(LINE_SEPARATOR.toString()) { f ->
            listOf(f.filename, f.bytes.toString(), f.sha256, f.url)
                .joinToString(FIELD_SEPARATOR.toString()) +
                if (f.fallbackUrls.isEmpty()) {
                    ""
                } else {
                    FIELD_SEPARATOR + f.fallbackUrls.joinToString(FALLBACK_URL_SEPARATOR.toString())
                }
        }

    fun decode(encoded: String): List<ModelFileSpec>? {
        if (encoded.isBlank()) return null
        val parsed = mutableListOf<ModelFileSpec>()
        for (line in encoded.lines()) {
            if (line.isBlank()) return null
            val fields = line.split(FIELD_SEPARATOR)
            if (fields.size !in 4..5) return null
            val (filename, bytesStr, sha256, url) = fields
            val fallbackUrls = if (fields.size == 5) {
                fields[4].split(FALLBACK_URL_SEPARATOR)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
            } else {
                emptyList()
            }
            val bytes = bytesStr.toLongOrNull() ?: return null
            if (filename.isBlank() || sha256.isBlank() || url.isBlank()) return null
            if (filename.contains('/') || filename.contains('\\') || filename.contains("..")) return null
            parsed.add(
                ModelFileSpec(
                    filename = filename,
                    bytes = bytes,
                    sha256 = sha256,
                    url = url,
                    fallbackUrls = fallbackUrls
                )
            )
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

    /** True when the model directory carries the [.verified] marker. */
    fun isVerified(modelDir: File): Boolean = File(modelDir, VERIFIED_MARKER).isFile

    /** Write the [.verified] marker after the whole file set passed verification. */
    fun markVerified(modelDir: File): Boolean {
        if (!modelDir.isDirectory) return false
        return runCatching {
            File(modelDir, VERIFIED_MARKER).writeText(
                "verified at ${System.currentTimeMillis()}\n"
            )
        }.isSuccess
    }

    /** Drop the [.verified] marker (files changed or may be corrupt; require re-verification). */
    fun clearVerified(modelDir: File) {
        val marker = File(modelDir, VERIFIED_MARKER)
        if (marker.isFile) {
            runCatching { marker.delete() }
        }
    }

    /**
     * Files of the set that are already present, size-matched AND SHA-256 verified, so a
     * resumed multi-file download skips them. A same-size file whose hash does not match is
     * corrupt: it is deleted (the download re-fetches it on this or the next attempt) and
     * the `.verified` marker is cleared.
     */
    fun verifiedCompletedFiles(modelDir: File, files: List<ModelFileSpec>): Set<ModelFileSpec> {
        if (files.isEmpty()) return emptySet()
        val completed = mutableSetOf<ModelFileSpec>()
        for (spec in files) {
            val file = File(modelDir, spec.filename)
            if (!file.isFile || file.length() != spec.bytes) continue
            val actualSha = runCatching { sha256Of(file) }.getOrNull()
            when {
                actualSha == spec.sha256 -> completed.add(spec)
                // Hash computed and wrong: corrupt, delete so the download repairs it.
                actualSha != null -> {
                    file.delete()
                    clearVerified(modelDir)
                }
                // Hashing failed (I/O error): treat as not done, keep the file.
            }
        }
        return completed
    }

    /** Bytes of a fully downloaded (non-`.part`) file set, excluding the marker file. */
    fun installedBytes(modelDir: File): Long {
        if (!modelDir.isDirectory) return 0L
        return modelDir.listFiles { f ->
            f.isFile && !f.name.endsWith(".part") && f.name != VERIFIED_MARKER
        }
            ?.sumOf { it.length() } ?: 0L
    }

    /** Delete partial `.part` files but keep already-verified files (downloads resume). */
    fun deletePartialFiles(modelDir: File) {
        if (!modelDir.isDirectory) return
        modelDir.listFiles { f -> f.isFile && f.name.endsWith(".part") }
            ?.forEach { it.delete() }
    }
}
