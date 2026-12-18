package xyz.damt.eqho.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.InMemoryHistoryRepository

/**
 * EQ-H5: the language stored on History / Transcribe-file entries. Auto-detect
 * without an engine-detected language stores [HistoryEntry.UNKNOWN_LANG] — never
 * the dictation-language setting (the wrong-"English" bug). Explicit languages
 * and engine-detected languages are kept verbatim.
 */
class AudioFileTranscriberLanguageTest {

    @Test
    fun explicitLanguageIsKeptVerbatim() {
        assertEquals(
            "de",
            AudioFileTranscriber.storedTranscriptionLanguage(
                lockedLang = "de",
                autoMode = false,
                requestedLang = "de"
            )
        )
    }

    @Test
    fun englishOnlyModelLocksEnAndStoresIt() {
        assertEquals(
            "en",
            AudioFileTranscriber.storedTranscriptionLanguage(
                lockedLang = "en",
                autoMode = false,
                requestedLang = "auto"
            )
        )
    }

    @Test
    fun autoDetectWithEngineDetectedLanguageKeepsIt() {
        // The Kotlin engine contract allows a detected language in TranscriptResult;
        // when one arrives it is locked and stored.
        assertEquals(
            "de",
            AudioFileTranscriber.storedTranscriptionLanguage(
                lockedLang = "de",
                autoMode = true,
                requestedLang = "auto"
            )
        )
    }

    @Test
    fun autoDetectWithoutDetectedLanguageStoresUnknownNeverEnglish() {
        assertEquals(
            HistoryEntry.UNKNOWN_LANG,
            AudioFileTranscriber.storedTranscriptionLanguage(
                lockedLang = null,
                autoMode = true,
                requestedLang = "auto"
            )
        )
    }

    @Test
    fun unknownLangEntriesRoundTripUntouchedThroughHistory() {
        // "unknown" is a stored value, not a migration trigger: old entries and new
        // ones keep exactly what was written.
        val repo = InMemoryHistoryRepository(clockSeconds = { 1_760_000_000.0 })
        repo.append(
            text = "Guten Tag",
            durationSeconds = 11.0,
            model = "small-q5",
            lang = "unknown",
            pasteFailed = false
        )
        val all = repo.readAll()
        assertEquals(1, all.size)
        assertEquals("unknown", all[0].lang)
        assertTrue(HistoryEntry.isUnknownLang(all[0].lang))
    }
}
