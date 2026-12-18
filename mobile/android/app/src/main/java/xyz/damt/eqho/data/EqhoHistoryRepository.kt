package xyz.damt.eqho.data

import xyz.damt.eqho.ffi.MobileFfiException
import xyz.damt.eqho.ffi.MobileHistoryEntry
import xyz.damt.eqho.ffi.eqhoCoreVersion as ffiEqhoCoreVersion
import xyz.damt.eqho.ffi.historyAppend as ffiHistoryAppend
import xyz.damt.eqho.ffi.historyDeletePermanently as ffiHistoryDeletePermanently
import xyz.damt.eqho.ffi.historyEmptyTrash as ffiHistoryEmptyTrash
import xyz.damt.eqho.ffi.historyExportTxt as ffiHistoryExportTxt
import xyz.damt.eqho.ffi.historyMoveAllToTrash as ffiHistoryMoveAllToTrash
import xyz.damt.eqho.ffi.historyMoveToTrash as ffiHistoryMoveToTrash
import xyz.damt.eqho.ffi.historyPurgeExpiredTrash as ffiHistoryPurgeExpiredTrash
import xyz.damt.eqho.ffi.historyReadAll as ffiHistoryReadAll
import xyz.damt.eqho.ffi.historyReadTrash as ffiHistoryReadTrash
import xyz.damt.eqho.ffi.historyRestoreFromTrash as ffiHistoryRestoreFromTrash
import xyz.damt.eqho.ffi.historySearch as ffiHistorySearch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryEntry(
    val ts: Double,
    val text: String,
    val durationSeconds: Double,
    val model: String,
    val lang: String,
    val pasteFailed: Boolean,
    val deletedAt: Double?,
    val formattedTime: String
) {
    companion object {
        /**
         * Stored language when Auto-detect ran and the engine result carried no detected
         * language. History and the Audio archive show no language label for it, and the
         * History language filter never offers or matches it. A wrong language (e.g. a
         * default "English") must never be stored for an auto-detected entry.
         */
        const val UNKNOWN_LANG = "unknown"

        fun isUnknownLang(code: String): Boolean =
            code.trim().lowercase(Locale.ROOT) == UNKNOWN_LANG
    }
}

/**
 * Local offline transcript history + Recently Deleted (Trash) contract backed by
 * Rust `eqho_core::history::TranscriptHistory` via UniFFI on Android devices.
 */
interface EqhoHistoryRepository {
    fun append(
        text: String,
        durationSeconds: Double,
        model: String,
        lang: String,
        pasteFailed: Boolean
    ): Result<Unit>

    fun readAll(): List<HistoryEntry>
    fun readTrash(): List<HistoryEntry>
    fun search(query: String): List<HistoryEntry>
    fun moveToTrash(ts: Double): Result<Unit>
    fun moveAllToTrash(): Result<Unit>
    fun restoreFromTrash(ts: Double): Result<Unit>
    fun emptyTrash(): Result<Unit>
    fun purgeExpiredTrash(retentionDays: Int): Result<Int>
    fun deletePermanently(ts: Double): Result<Unit>
    fun exportTxt(destPath: String): Result<Int>
}

class UniFfiHistoryRepository(
    private val historyPath: String
) : EqhoHistoryRepository {

    private fun MobileHistoryEntry.toDomain(): HistoryEntry = HistoryEntry(
        ts = ts,
        text = text,
        durationSeconds = duration,
        model = model,
        lang = lang,
        pasteFailed = pasteFailed,
        deletedAt = deletedAt,
        formattedTime = formattedTime
    )

    override fun append(
        text: String,
        durationSeconds: Double,
        model: String,
        lang: String,
        pasteFailed: Boolean
    ): Result<Unit> = runFfi {
        ffiHistoryAppend(
            historyPath = historyPath,
            text = text,
            duration = durationSeconds.coerceAtLeast(0.0),
            model = model,
            lang = lang,
            pasteFailed = pasteFailed
        )
    }

    override fun readAll(): List<HistoryEntry> =
        ffiHistoryReadAll(historyPath).map { it.toDomain() }

    override fun readTrash(): List<HistoryEntry> =
        ffiHistoryReadTrash(historyPath).map { it.toDomain() }

    override fun search(query: String): List<HistoryEntry> =
        ffiHistorySearch(historyPath, query).map { it.toDomain() }

    override fun moveToTrash(ts: Double): Result<Unit> = runFfi {
        ffiHistoryMoveToTrash(historyPath, ts)
    }

    override fun moveAllToTrash(): Result<Unit> = runFfi {
        ffiHistoryMoveAllToTrash(historyPath)
    }

    override fun restoreFromTrash(ts: Double): Result<Unit> = runFfi {
        ffiHistoryRestoreFromTrash(historyPath, ts)
    }

    override fun emptyTrash(): Result<Unit> = runFfi {
        ffiHistoryEmptyTrash(historyPath)
    }

    override fun purgeExpiredTrash(retentionDays: Int): Result<Int> = runFfi {
        ffiHistoryPurgeExpiredTrash(historyPath, retentionDays).toInt()
    }

    override fun deletePermanently(ts: Double): Result<Unit> = runFfi {
        ffiHistoryDeletePermanently(historyPath, ts)
    }

    override fun exportTxt(destPath: String): Result<Int> = runFfi {
        ffiHistoryExportTxt(historyPath, destPath).toInt()
    }

    private inline fun <T> runFfi(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: MobileFfiException) {
            Result.failure(e)
        } catch (t: Throwable) {
            Result.failure(t)
        }
}

/**
 * Pure-JVM fallback repository used for unit tests and Compose previews when
 * native `.so` libraries are not loaded. Mirrors `eqho-core::history` semantics.
 */
class InMemoryHistoryRepository(
    private val clockSeconds: () -> Double = { System.currentTimeMillis() / 1000.0 }
) : EqhoHistoryRepository {

    private val entries = mutableListOf<HistoryEntry>()
    private var lastTs = 0.0

    @Synchronized
    private fun nextTimestamp(): Double {
        val now = clockSeconds()
        val unique = if (now <= lastTs) lastTs + 0.001 else now
        lastTs = unique
        return unique
    }

    private fun formatTs(ts: Double): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return formatter.format(Date((ts * 1000.0).toLong()))
    }

    @Synchronized
    override fun append(
        text: String,
        durationSeconds: Double,
        model: String,
        lang: String,
        pasteFailed: Boolean
    ): Result<Unit> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.success(Unit)
        val ts = nextTimestamp()
        entries.add(
            HistoryEntry(
                ts = ts,
                text = trimmed,
                durationSeconds = durationSeconds.coerceAtLeast(0.0),
                model = model,
                lang = lang,
                pasteFailed = pasteFailed,
                deletedAt = null,
                formattedTime = formatTs(ts)
            )
        )
        return Result.success(Unit)
    }

    @Synchronized
    override fun readAll(): List<HistoryEntry> =
        entries.filter { it.deletedAt == null }.sortedByDescending { it.ts }

    @Synchronized
    override fun readTrash(): List<HistoryEntry> =
        entries.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt ?: 0.0 }

    @Synchronized
    override fun search(query: String): List<HistoryEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return readAll()
        val needle = trimmed.lowercase(Locale.ROOT)
        return readAll().filter { it.text.lowercase(Locale.ROOT).contains(needle) }
    }

    @Synchronized
    override fun moveToTrash(ts: Double): Result<Unit> {
        val now = clockSeconds()
        for (i in entries.indices) {
            val e = entries[i]
            if (e.ts == ts && e.deletedAt == null) {
                entries[i] = e.copy(deletedAt = now)
            }
        }
        return Result.success(Unit)
    }

    @Synchronized
    override fun moveAllToTrash(): Result<Unit> {
        val now = clockSeconds()
        for (i in entries.indices) {
            val e = entries[i]
            if (e.deletedAt == null) {
                entries[i] = e.copy(deletedAt = now)
            }
        }
        return Result.success(Unit)
    }

    @Synchronized
    override fun restoreFromTrash(ts: Double): Result<Unit> {
        for (i in entries.indices) {
            val e = entries[i]
            if (e.ts == ts && e.deletedAt != null) {
                entries[i] = e.copy(deletedAt = null)
            }
        }
        return Result.success(Unit)
    }

    @Synchronized
    override fun emptyTrash(): Result<Unit> {
        entries.removeAll { it.deletedAt != null }
        return Result.success(Unit)
    }

    @Synchronized
    override fun purgeExpiredTrash(retentionDays: Int): Result<Int> {
        if (retentionDays <= 0) return Result.success(0)
        val cutoff = clockSeconds() - retentionDays * 86_400.0
        val before = entries.size
        entries.removeAll { e -> e.deletedAt != null && e.deletedAt <= cutoff }
        return Result.success(before - entries.size)
    }

    @Synchronized
    override fun deletePermanently(ts: Double): Result<Unit> {
        entries.removeAll { it.ts == ts }
        return Result.success(Unit)
    }

    @Synchronized
    override fun exportTxt(destPath: String): Result<Int> = runCatching {
        val active = readAll()
        val dest = File(destPath)
        dest.parentFile?.mkdirs()
        val body = active.joinToString("\n") { "[${it.formattedTime}] ${it.text}" }
        dest.writeText(if (body.isEmpty()) "" else "$body\n")
        active.size
    }
}

object EqhoHistoryRepositoryFactory {
    fun create(historyPath: String): EqhoHistoryRepository {
        return try {
            ffiEqhoCoreVersion()
            UniFfiHistoryRepository(historyPath)
        } catch (_: UnsatisfiedLinkError) {
            InMemoryHistoryRepository()
        } catch (_: NoClassDefFoundError) {
            InMemoryHistoryRepository()
        }
    }
}
