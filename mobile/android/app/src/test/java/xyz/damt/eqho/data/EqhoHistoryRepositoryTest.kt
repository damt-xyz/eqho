package xyz.damt.eqho.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EqhoHistoryRepositoryTest {

    @Test
    fun crudSearchTrashRestoreAndRetentionPurgeWorkCleanly() {
        var nowSec = 10_000_000.0
        val repo = InMemoryHistoryRepository(clockSeconds = { nowSec })

        // Empty text is ignored cleanly
        assertTrue(repo.append("   ", 1.0, "base-q5", "en", false).isSuccess)
        assertTrue(repo.readAll().isEmpty())

        assertTrue(repo.append("Offline dictation note", 1.5, "base-q5", "en", false).isSuccess)
        nowSec += 10.0
        assertTrue(repo.append("Clipboard fallback entry", 2.1, "small-q5", "bg", true).isSuccess)

        val active = repo.readAll()
        assertEquals(2, active.size)
        assertEquals("Clipboard fallback entry", active[0].text)
        assertTrue(active[0].pasteFailed)

        val hits = repo.search("CLIPBOARD")
        assertEquals(1, hits.size)
        assertEquals("Clipboard fallback entry", hits[0].text)

        // Move newest item to trash, then advance 40 days and purge 30-day retention
        val trashedTs = active[0].ts
        assertTrue(repo.moveToTrash(trashedTs).isSuccess)
        assertEquals(1, repo.readAll().size)
        assertEquals(1, repo.readTrash().size)

        // Restore works before expiry
        assertTrue(repo.restoreFromTrash(trashedTs).isSuccess)
        assertEquals(2, repo.readAll().size)
        assertTrue(repo.readTrash().isEmpty())

        // Re-trash and expire
        assertTrue(repo.moveToTrash(trashedTs).isSuccess)
        nowSec += 40.0 * 86_400.0
        assertEquals(0, repo.purgeExpiredTrash(0).getOrThrow())
        assertEquals(1, repo.purgeExpiredTrash(30).getOrThrow())
        assertTrue(repo.readTrash().isEmpty())

        // Export active entries to .txt
        val outFile = File.createTempFile("eqho-hist-export-", ".txt")
        try {
            assertEquals(1, repo.exportTxt(outFile.absolutePath).getOrThrow())
            assertTrue(outFile.readText().contains("Offline dictation note"))
        } finally {
            outFile.delete()
        }
    }
}
