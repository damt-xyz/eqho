package xyz.damt.eqho.ui

import org.junit.Assert.*
import org.junit.Test
import xyz.damt.eqho.engine.SherpaOnnxCatalog

class DownloadedCardsTest {
    private val key = SherpaOnnxCatalog.PARAKEET_TDT_V3
    private val available = listOf(key)
    @Test fun sharedRemovalKeepsFilesUntilLastOwner() {
        val cards = resolveDownloadedCards(setOf("de|STANDARD", "fr|STANDARD"), available)
        assertEquals(2, cards.size)
        assertFalse(lastDownloadOwner(cards.first(), cards))
        assertTrue(lastDownloadOwner(cards.first(), listOf(cards.first())))
    }
    @Test fun migrationOnlyRegistersInstalledChoices() {
        assertTrue(migrateDownloadedCards(listOf("de"), available, emptySet()).isEmpty())
        assertEquals(setOf("de|light"), migrateDownloadedCards(listOf("de"), available, setOf(key)))
    }
    @Test fun malformedOrUnavailableChoicesNeverBecomeCards() {
        assertTrue(resolveDownloadedCards(setOf("de|INVALID", "bad", "en|HIGH"), available).isEmpty())
    }
    @Test fun titlesUseEnglishAndApprovedQualityWords() {
        assertEquals("German, Light", DownloadedCard("de", DictationQuality.STANDARD, key).title)
        assertEquals("High quality", qualityLabel(DictationQuality.HIGH))
    }
    @Test fun missingSelectionUsesResolvedQualityAndExplicitChoiceRestoresIt() {
        val settings = xyz.damt.eqho.data.EqhoSettings(selectedLanguageCode = "de", dictationQuality = "HIGH", downloadedCardsMigrated = true)
        assertTrue(ownedSelectionMissing(settings, available, key))
        assertFalse(ownedSelectionMissing(settings.copy(downloadedCards = setOf("de|STANDARD")), available, key))
    }
    @Test fun visibleQualityLabelsHaveNoModelOrFamilyNames() {
        val forbidden = Regex("Turbo|Flash|Mini|Global|European")
        val labels = DictationQuality.entries.map(::qualityLabel) + listOf(qualityForModel(key), modelLanguageCountLabel(key))
        assertTrue(labels.none { forbidden.containsMatchIn(it) })
    }
    @Test fun creditRetainsNameSourceAndLicence() {
        val model = xyz.damt.eqho.engine.MobileModelInfo(key, "Light", 640, 4096, false, "")
        val source = modelSource(model)
        assertEquals("CC-BY-4.0", source.licence)
        assertTrue(source.realModelName.startsWith("NVIDIA Parakeet"))
        assertTrue(source.huggingFaceBrowseUrl.startsWith("https://huggingface.co/"))
    }
    @Test fun pendingFailureAndCompletionFollowObservedDownloadLifecycle() {
        val pending = xyz.damt.eqho.data.EqhoSettings(downloadedCardsMigrated = true, pendingDownloadedCards = setOf("de|STANDARD"))
        val stale = reconcileDownloadedCards(pending, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.FAILED))
        assertEquals(pending.copy(pendingDownloadedCards = setOf("de|light")), stale)
        val started = reconcileDownloadedCards(stale, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.QUEUED))
        val failed = reconcileDownloadedCards(started, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.FAILED))
        assertTrue(failed.pendingDownloadedCards.isEmpty())
        assertTrue(failed.downloadedCards.isEmpty())
        val completed = reconcileDownloadedCards(started, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.INSTALLED))
        assertEquals(setOf("de|light"), completed.downloadedCards)
        assertTrue(completed.pendingDownloadedCards.isEmpty())
    }
}
