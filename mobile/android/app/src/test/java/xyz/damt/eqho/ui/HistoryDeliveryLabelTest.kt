package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry

/**
 * History delivery label (EQ-G5): entries transcribed from audio files show
 * "Audio file" instead of "Auto-inserted"; everything else keeps the paste
 * outcome wording.
 */
class HistoryDeliveryLabelTest {

    private fun entry(
        text: String = "Hello world",
        model: String = "small.en-q5",
        durationSeconds: Double = 6.0,
        pasteFailed: Boolean = false
    ): HistoryEntry = HistoryEntry(
        ts = 100.0,
        text = text,
        durationSeconds = durationSeconds,
        model = model,
        lang = "en",
        pasteFailed = pasteFailed,
        deletedAt = null,
        formattedTime = "Dec 17, 14:32"
    )

    private fun file(
        text: String = "Hello world",
        modelKey: String = "small.en-q5",
        durationSeconds: Double = 6.0
    ): TranscribedFileEntry = TranscribedFileEntry(
        id = "file-1",
        createdAtMs = 100_000L,
        formattedTime = "Dec 17, 14:32",
        fileName = "note.m4a",
        formatBadge = "M4A",
        durationSeconds = durationSeconds,
        modelKey = modelKey,
        languageCode = "en",
        text = text
    )

    @Test
    fun audioFileEntriesShowAudioFile() {
        val archive = listOf(file())
        assertTrue(historyEntryIsFromAudioFile(entry(), archive))
        assertEquals("Audio file", historyDeliveryLabel(entry(), isFromAudioFile = true))
    }

    @Test
    fun liveInsertionsKeepAutoInserted() {
        assertEquals("Auto-inserted", historyDeliveryLabel(entry(), isFromAudioFile = false))
    }

    @Test
    fun pasteFailuresKeepCopied() {
        assertEquals(
            "Copied",
            historyDeliveryLabel(entry(pasteFailed = true), isFromAudioFile = false)
        )
    }

    @Test
    fun audioFileLabelWinsOverThePasteOutcome() {
        // Archive matches take precedence: file transcriptions are never pasted.
        assertEquals(
            "Audio file",
            historyDeliveryLabel(entry(pasteFailed = true), isFromAudioFile = true)
        )
    }

    @Test
    fun matchingIgnoresCaseAndMinorDurationDrift() {
        val archive = listOf(file(modelKey = "Small.EN-Q5", durationSeconds = 6.3))
        assertTrue(historyEntryIsFromAudioFile(entry(durationSeconds = 6.0), archive))
    }

    @Test
    fun differentTextIsNotAnAudioFile() {
        val archive = listOf(file(text = "Completely different transcript"))
        assertFalse(historyEntryIsFromAudioFile(entry(), archive))
        assertEquals(
            "Auto-inserted",
            historyDeliveryLabel(entry(), historyEntryIsFromAudioFile(entry(), archive))
        )
    }

    @Test
    fun differentDurationIsNotAnAudioFile() {
        val archive = listOf(file(durationSeconds = 42.0))
        assertFalse(historyEntryIsFromAudioFile(entry(durationSeconds = 6.0), archive))
    }

    @Test
    fun differentModelIsNotAnAudioFile() {
        val archive = listOf(file(modelKey = "large-v3-turbo-q5"))
        assertFalse(historyEntryIsFromAudioFile(entry(model = "small.en-q5"), archive))
    }

    @Test
    fun emptyArchiveMatchesNothing() {
        assertFalse(historyEntryIsFromAudioFile(entry(), emptyList()))
    }
}
