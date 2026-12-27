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
        assertTrue(cards.all { it.quality == DictationQuality.HIGH })
        assertFalse(lastDownloadOwner(cards.first(), cards))
        assertTrue(lastDownloadOwner(cards.first(), listOf(cards.first())))
    }
    @Test fun migrationOnlyRegistersInstalledChoices() {
        assertTrue(migrateDownloadedCards(listOf("de"), available, emptySet()).isEmpty())
        assertEquals(setOf("de|high"), migrateDownloadedCards(listOf("de"), available, setOf(key)))
    }
    @Test fun legacyEuropeanLightCardsUpgradeCleanlyToHighQuality() {
        val playAvailable = listOf(
            SherpaOnnxCatalog.PARAKEET_110M_EN,
            SherpaOnnxCatalog.PARAKEET_TDT_V2,
            SherpaOnnxCatalog.PARAKEET_TDT_V3
        )
        val cards = resolveDownloadedCards(setOf("cs|light", "de|light", "de|high"), playAvailable)
        assertEquals(2, cards.size)
        assertEquals(DownloadedCard("cs", DictationQuality.HIGH, key), cards[0])
        assertEquals("Czech, High quality", cards[0].title)
        assertEquals(DownloadedCard("de", DictationQuality.HIGH, key), cards[1])
        assertEquals("German, High quality", cards[1].title)

        val legacySettings = xyz.damt.eqho.data.EqhoSettings(
            selectedLanguageCode = "cs",
            dictationQuality = "light",
            downloadedCards = setOf("cs|light"),
            downloadedCardsMigrated = true
        )
        assertFalse(ownedSelectionMissing(legacySettings, playAvailable, key))

        val afterRemoval = withoutDownloadedCard(setOf("cs|light", "de|light"), cards[0], playAvailable)
        assertEquals(setOf("de|light"), afterRemoval)

        // English has both Light and High quality, so en|light must stay Light.
        val enCards = resolveDownloadedCards(setOf("en|light"), playAvailable)
        assertEquals(listOf(DownloadedCard("en", DictationQuality.STANDARD, SherpaOnnxCatalog.PARAKEET_110M_EN)), enCards)
    }
    @Test fun qualityForModelClassifiesV2AndV3AsHighQuality() {
        assertEquals("High quality", qualityForModel(SherpaOnnxCatalog.PARAKEET_TDT_V2))
        assertEquals("High quality", qualityForModel(SherpaOnnxCatalog.PARAKEET_TDT_V3))
        assertEquals("Light", qualityForModel(SherpaOnnxCatalog.PARAKEET_110M_EN))
        assertEquals("Light", qualityForModel(GLOBAL_MINI_KEY))
    }
    @Test fun malformedOrUnavailableChoicesNeverBecomeCards() {
        assertTrue(resolveDownloadedCards(setOf("de|INVALID", "bad", "en|HIGH"), available).isEmpty())
    }
    @Test fun titlesUseEnglishAndApprovedQualityWords() {
        assertEquals("German, Light", DownloadedCard("de", DictationQuality.STANDARD, key).title)
        assertEquals("German, High quality", DownloadedCard("de", DictationQuality.HIGH, key).title)
        assertEquals("High quality", qualityLabel(DictationQuality.HIGH))
    }
    @Test fun missingSelectionUsesResolvedQualityAndExplicitChoiceRestoresIt() {
        val settings = xyz.damt.eqho.data.EqhoSettings(selectedLanguageCode = "de", dictationQuality = "HIGH", downloadedCardsMigrated = true)
        assertTrue(ownedSelectionMissing(settings, available, key))
        assertFalse(ownedSelectionMissing(settings.copy(downloadedCards = setOf("de|HIGH")), available, key))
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
    @Test fun nvidiaModelsLinkToNvidiaAndNameTheConverter() {
        SherpaOnnxCatalog.modelSpecs().forEach { model ->
            val source = modelSource(model)
            assertTrue(source.huggingFaceBrowseUrl, source.huggingFaceBrowseUrl.startsWith("https://huggingface.co/nvidia/parakeet-tdt"))
            assertEquals("sherpa-onnx", source.convertedBy)
        }
    }
    @Test fun pendingFailureAndCompletionFollowObservedDownloadLifecycle() {
        val pending = xyz.damt.eqho.data.EqhoSettings(downloadedCardsMigrated = true, pendingDownloadedCards = setOf("de|STANDARD"))
        val stale = reconcileDownloadedCards(pending, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.FAILED))
        assertEquals(pending.copy(pendingDownloadedCards = setOf("de|high")), stale)
        val started = reconcileDownloadedCards(stale, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.QUEUED))
        val failed = reconcileDownloadedCards(started, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.FAILED))
        assertTrue(failed.pendingDownloadedCards.isEmpty())
        assertTrue(failed.downloadedCards.isEmpty())
        val completed = reconcileDownloadedCards(started, available, mapOf(key to xyz.damt.eqho.models.ModelDownloadStatus.INSTALLED))
        assertEquals(setOf("de|high"), completed.downloadedCards)
        assertTrue(completed.pendingDownloadedCards.isEmpty())
    }

    @Test fun sharedLanguageNamesReturnSortedOtherAndAllLanguagesSharingModel() {
        val enKey = SherpaOnnxCatalog.PARAKEET_110M_EN
        val de = DownloadedCard("de", DictationQuality.HIGH, key)
        val fr = DownloadedCard("fr", DictationQuality.HIGH, key)
        val cs = DownloadedCard("cs", DictationQuality.HIGH, key)
        val en = DownloadedCard("en", DictationQuality.STANDARD, enKey)
        val owned = listOf(fr, de, en, cs)

        assertEquals(listOf("Czech", "French"), sharedLanguageNamesForCard(de, owned))
        assertEquals(listOf("Czech", "French", "German"), allSharedLanguageNamesForCard(de, owned))
        assertTrue(sharedLanguageNamesForCard(en, owned).isEmpty())
        assertEquals(listOf("English"), allSharedLanguageNamesForCard(en, owned))

        // Card not yet in ownedCards still appears in allSharedLanguageNamesForCard.
        val es = DownloadedCard("es", DictationQuality.HIGH, key)
        assertEquals(listOf("Czech", "French", "German", "Spanish"), allSharedLanguageNamesForCard(es, owned))
    }
}
