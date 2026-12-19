package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus

/** EQ-H2B: the pure parts of the Language tab. */
class LanguageTabLogicTest {

    private val flash = "parakeet-110m-en"
    private val turboEn = "parakeet-tdt-v2"
    private val mini = "small-q5"
    private val turboEu = "parakeet-tdt-v3"
    private val allKeys = listOf(flash, turboEn, mini, turboEu)
    private val ramNeed = mapOf(flash to 2048L, turboEn to 6144L, mini to 4096L, turboEu to 6144L)
    private val mb = 1024L * 1024L

    private fun input(
        language: String = "de",
        stored: String = "",
        installed: Collection<String> = emptyList(),
        downloads: Map<String, ModelDownloadProgress> = emptyMap(),
        freeMb: Long = 5000L,
        soldGb: Int = 8,
        cores: Int = 0,
        mhz: Int = 0,
        active: String = flash,
        ready: String? = null,
        debug: DebugOverride? = null
    ) = LanguageTabInput(
        languageCode = language,
        storedQuality = stored,
        availableModelKeys = allKeys,
        installedKeys = installed,
        downloads = downloads,
        freeStorageBytes = freeMb * mb,
        soldMemoryGb = soldGb,
        cpuCores = cores,
        maxCpuMhz = mhz,
        ramNeedMbByKey = ramNeed,
        activeKey = active,
        readyKey = ready,
        debug = debug
    )

    private fun LanguageTabState.card(quality: DictationQuality) = cards.first { it.option.quality == quality }

    // ------------------------------------------------------------- own names

    @Test
    fun ownNamesTableCoversTheRequiredLanguages() {
        val required = mapOf(
            "en" to "English", "es" to "Español", "de" to "Deutsch", "it" to "Italiano",
            "pt" to "Português", "fr" to "Français", "nl" to "Nederlands", "pl" to "Polski",
            "ru" to "Русский", "uk" to "Українська", "sk" to "Slovenčina", "bg" to "Български",
            "hr" to "Hrvatski", "cs" to "Čeština", "fi" to "Suomi", "ro" to "Română",
            "et" to "Eesti", "hu" to "Magyar", "sv" to "Svenska", "da" to "Dansk",
            "el" to "Ελληνικά", "zh" to "中文", "ja" to "日本語", "ko" to "한국어",
            "vi" to "Tiếng Việt", "th" to "ไทย", "id" to "Bahasa Indonesia", "hi" to "हिन्दी",
            "bn" to "বাংলা", "ur" to "اردو", "ar" to "العربية", "tr" to "Türkçe",
            "mr" to "मराठी", "ta" to "தமிழ்", "te" to "తెలుగు"
        )
        assertEquals(35, required.size)
        required.forEach { (code, name) -> assertEquals(code, name, languageOwnName(code, "X")) }
    }

    @Test
    fun missingOwnNameFallsBackToTheEnglishName() {
        assertEquals("Klingon", languageOwnName("tlh", "Klingon"))
        assertEquals("Deutsch", languageOwnName(" DE ", "German"))
        assertEquals("XX", languageOwnName("xx", ""))
    }

    @Test
    fun everyVerifiedLanguageHasAnOwnName() {
        EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.forEach { code ->
            assertTrue(code, LANGUAGE_OWN_NAMES.containsKey(code))
        }
    }

    // -------------------------------------------------------- sold memory + rows

    @Test
    fun soldSizeForARequirement() {
        assertEquals(2, soldGbForRequirementMb(2048))
        assertEquals(4, soldGbForRequirementMb(4096))
        assertEquals(6, soldGbForRequirementMb(6144))
        assertEquals(4, soldGbForRequirementMb(3500))
        assertEquals(4, soldGbBelow(6))
        assertEquals(1, soldGbBelow(1))
        assertTrue(fitsSoldMemory(4, 4096))
        assertFalse(fitsSoldMemory(4, 6144))
    }

    @Test
    fun languageRowsAreDataDrivenAndDimWhatThePhoneCannotRun() {
        val languages = EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.map {
            LanguageInfo(it, EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES.getValue(it), "")
        }
        val twoGb = buildLanguageRows(languages, allKeys, ramNeed, soldGb = 2)
        assertEquals(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES, twoGb.map { it.code })
        val english = twoGb.first { it.code == "en" }
        assertTrue(english.canRun)
        assertNull("English name equals the own name, so it is not repeated", english.englishName)
        val german = twoGb.first { it.code == "de" }
        assertFalse(german.canRun)
        assertEquals(4, german.ramNeedGb)
        assertEquals("Deutsch", german.ownName)
        assertEquals("German", german.englishName)
        // On a 4 GB phone every language runs (Global Mini is the smallest model).
        assertTrue(buildLanguageRows(languages, allKeys, ramNeed, soldGb = 4).all { it.canRun })
        // A catalog change shows up without touching the UI: drop the language, the row goes.
        val fewer = buildLanguageRows(languages.filter { it.code != "ja" }, allKeys, ramNeed, 4)
        assertFalse(fewer.any { it.code == "ja" })
        // A build without models for a language has no row for it.
        assertTrue(buildLanguageRows(languages, emptyList(), ramNeed, 8).isEmpty())
    }

    @Test
    fun languageSearchMatchesOwnNameEnglishNameAndCode() {
        val rows = buildLanguageRows(
            listOf(LanguageInfo("de", "German", ""), LanguageInfo("ja", "Japanese", "")),
            allKeys, ramNeed, 8
        )
        assertEquals(listOf("de"), filterLanguageRows(rows, "deut").map { it.code })
        assertEquals(listOf("de"), filterLanguageRows(rows, "GERM").map { it.code })
        assertEquals(listOf("ja"), filterLanguageRows(rows, "ja").map { it.code })
        assertEquals(2, filterLanguageRows(rows, "").size)
        assertTrue(filterLanguageRows(rows, "zzz").isEmpty())
    }

    // ------------------------------------------------------------ debug override

    @Test
    fun debugOverrideParsesInDebugBuilds() {
        assertEquals(DebugOverride(DebugState.NEED), parseDebugState("need", true))
        assertEquals(DebugOverride(DebugState.BUSY, 42), parseDebugState("busy:42", true))
        assertEquals(DebugOverride(DebugState.BUSY, 100), parseDebugState("busy:900", true))
        assertEquals(DebugOverride(DebugState.SPACE), parseDebugState("space", true))
        assertEquals(DebugOverride(DebugState.RAM), parseDebugState("RAM", true))
        assertEquals(DebugOverride(DebugState.STOPPED), parseDebugState("stopped", true))
        assertEquals(DebugOverride(DebugState.READY), parseDebugState("ready", true))
        assertEquals(DebugOverride(DebugState.SLOW), parseDebugState("slow", true))
        assertNull(parseDebugState("bogus", true))
        assertNull(parseDebugState(null, true))
    }

    @Test
    fun releasePathIgnoresTheDebugOverride() {
        listOf("need", "busy:42", "space", "ram", "stopped", "ready", "slow").forEach { raw ->
            assertNull(raw, parseDebugState(raw, isDebugBuild = false))
        }
    }

    @Test
    fun debugOverrideForcesTheStateOnTheChosenCard() {
        val busy = resolveLanguageTab(input(debug = DebugOverride(DebugState.BUSY, 42)))
        assertEquals(CardKind.DOWNLOADING, busy.chosen?.kind)
        assertEquals(42, busy.chosen?.progressPercent)
        assertEquals(NoticeKind.DOWNLOADING, busy.notice)
        assertEquals(42, busy.noticeData.percent)
        assertEquals(640 * 42 / 100, busy.noticeData.downloadedMb)
        val ram = resolveLanguageTab(input(debug = DebugOverride(DebugState.RAM)))
        assertEquals(NoticeKind.RAM, ram.notice)
        assertEquals(6, ram.noticeData.needGb)
        assertEquals(4, ram.noticeData.haveGb)
        assertEquals(NoticeKind.READY, resolveLanguageTab(input(debug = DebugOverride(DebugState.READY))).notice)
        assertEquals(NoticeKind.SLOW, resolveLanguageTab(input(debug = DebugOverride(DebugState.SLOW))).notice)
        assertEquals(NoticeKind.STOPPED, resolveLanguageTab(input(debug = DebugOverride(DebugState.STOPPED))).notice)
        assertEquals(NoticeKind.STORAGE, resolveLanguageTab(input(debug = DebugOverride(DebugState.SPACE))).notice)
        assertEquals(NoticeKind.NEED_DOWNLOAD, resolveLanguageTab(input(debug = DebugOverride(DebugState.NEED))).notice)
    }

    // ------------------------------------------------------------ card resolver

    @Test
    fun englishReadyShowsInUseAndNoBox() {
        val state = resolveLanguageTab(
            input(language = "en", installed = listOf(flash), active = flash)
        )
        assertEquals(2, state.cards.size)
        assertEquals(CardKind.ACTIVE_READY, state.card(DictationQuality.STANDARD).kind)
        assertTrue(state.card(DictationQuality.STANDARD).chosen)
        assertEquals(CardKind.IDLE, state.card(DictationQuality.HIGH).kind)
        assertNull(state.notice)
    }

    @Test
    fun chosenCardThatNeedsADownloadOpensTheBoxAndNothingSaysInUse() {
        val state = resolveLanguageTab(input(language = "de", installed = listOf(flash), active = flash))
        assertEquals(DictationQuality.HIGH, state.chosen?.option?.quality)
        assertEquals(CardKind.CHOSEN_NEEDS_DOWNLOAD, state.chosen?.kind)
        assertEquals(NoticeKind.NEED_DOWNLOAD, state.notice)
        assertTrue(state.cards.none { it.kind == CardKind.ACTIVE_READY })
        assertEquals(CardKind.IDLE, state.card(DictationQuality.STANDARD).kind)
    }

    @Test
    fun anotherCardThatIsInstalledSaysDownloaded() {
        val state = resolveLanguageTab(input(language = "de", installed = listOf(mini), stored = "HIGH"))
        assertEquals(CardKind.IDLE_DOWNLOADED, state.card(DictationQuality.STANDARD).kind)
        assertEquals(CardKind.CHOSEN_NEEDS_DOWNLOAD, state.card(DictationQuality.HIGH).kind)
    }

    @Test
    fun downloadingRingUsesTheRealPercentAndRotatesBeforeTheFirstByte() {
        fun busy(status: ModelDownloadStatus, percent: Int, done: Long) = mapOf(
            turboEu to ModelDownloadProgress(turboEu, status, percent, done * mb, 640L * mb)
        )
        val mid = resolveLanguageTab(input(downloads = busy(ModelDownloadStatus.DOWNLOADING, 42, 270)))
        assertEquals(CardKind.DOWNLOADING, mid.chosen?.kind)
        assertEquals(42, mid.chosen?.progressPercent)
        assertFalse(mid.chosen?.indeterminate == true)
        assertEquals(NoticeKind.DOWNLOADING, mid.notice)
        assertEquals(270, mid.noticeData.downloadedMb)
        assertEquals(640, mid.noticeData.totalMb)
        assertEquals(42, mid.noticeData.percent)

        val connecting = resolveLanguageTab(input(downloads = busy(ModelDownloadStatus.DOWNLOADING, 0, 0)))
        assertTrue(connecting.chosen?.indeterminate == true)
        val queued = resolveLanguageTab(input(downloads = busy(ModelDownloadStatus.QUEUED, 0, 0)))
        assertEquals(CardKind.DOWNLOADING, queued.chosen?.kind)
        assertTrue(queued.chosen?.indeterminate == true)
    }

    @Test
    fun downloadingBeatsTheStorageCheck() {
        // Free space shrinks while the file is written; that must not flip a running download to an error.
        val state = resolveLanguageTab(
            input(
                freeMb = 10,
                downloads = mapOf(turboEu to ModelDownloadProgress(turboEu, ModelDownloadStatus.DOWNLOADING, 50, 300L * mb, 640L * mb))
            )
        )
        assertEquals(NoticeKind.DOWNLOADING, state.notice)
    }

    @Test
    fun notEnoughStorageShowsTheStorageBox() {
        val state = resolveLanguageTab(input(freeMb = 310))
        assertEquals(CardKind.ERROR, state.chosen?.kind)
        assertEquals(CardError.STORAGE, state.chosen?.error)
        assertEquals(NoticeKind.STORAGE, state.notice)
        assertEquals(640, state.noticeData.needMb)
        assertEquals(310, state.noticeData.freeMb)
    }

    @Test
    fun aFourGbPhoneKeepsTheHighCardInTheErrorStateWhenChosen() {
        val standardDefault = resolveLanguageTab(input(soldGb = 4, installed = listOf(mini), active = mini))
        // The default quality on 4 GB is Standard; the High card is still there, unavailable.
        assertEquals(2, standardDefault.cards.size)
        assertEquals(CardKind.ACTIVE_READY, standardDefault.card(DictationQuality.STANDARD).kind)
        assertEquals(CardKind.UNAVAILABLE, standardDefault.card(DictationQuality.HIGH).kind)
        assertEquals(6, standardDefault.card(DictationQuality.HIGH).ramNeedGb)

        val chosenHigh = resolveLanguageTab(input(soldGb = 4, stored = "HIGH", installed = listOf(mini), active = mini))
        assertEquals(CardKind.ERROR, chosenHigh.chosen?.kind)
        assertEquals(CardError.RAM, chosenHigh.chosen?.error)
        assertEquals(NoticeKind.RAM, chosenHigh.notice)
        assertEquals(6, chosenHigh.noticeData.needGb)
        assertEquals(4, chosenHigh.noticeData.haveGb)
    }

    @Test
    fun downloadFailureShowsStoppedAndCancelledIsJustNeedsADownload() {
        val failed = resolveLanguageTab(
            input(downloads = mapOf(turboEu to ModelDownloadProgress(turboEu, ModelDownloadStatus.FAILED, errorMessage = "x")))
        )
        assertEquals(CardError.STOPPED, failed.chosen?.error)
        assertEquals(NoticeKind.STOPPED, failed.notice)
        val cancelled = resolveLanguageTab(
            input(downloads = mapOf(turboEu to ModelDownloadProgress(turboEu, ModelDownloadStatus.CANCELLED)))
        )
        assertEquals(CardKind.CHOSEN_NEEDS_DOWNLOAD, cancelled.chosen?.kind)
        assertEquals(NoticeKind.NEED_DOWNLOAD, cancelled.notice)
    }

    @Test
    fun readyBoxIsShownOnceForTheJustInstalledModel() {
        val ready = resolveLanguageTab(input(installed = listOf(turboEu), active = turboEu, ready = turboEu))
        assertEquals(CardKind.ACTIVE_READY, ready.chosen?.kind)
        assertEquals(NoticeKind.READY, ready.notice)
        val later = resolveLanguageTab(input(installed = listOf(turboEu), active = turboEu, ready = null))
        assertNull(later.notice)
    }

    // ------------------------------------------------ phone speed (spec based)

    @Test
    fun speedRequirementsLiveInOneTableWithTheInitialValues() {
        assertEquals(ModelSpeedRequirement(0, 0), MODEL_SPEED_REQUIREMENTS[flash])
        assertEquals(ModelSpeedRequirement(0, 0), MODEL_SPEED_REQUIREMENTS[mini])
        assertEquals(ModelSpeedRequirement(6, 1800), MODEL_SPEED_REQUIREMENTS[turboEn])
        assertEquals(ModelSpeedRequirement(6, 1800), MODEL_SPEED_REQUIREMENTS[turboEu])
    }

    @Test
    fun tooSlowIsDecidedByCoresAndClock() {
        fun slow(key: String, cores: Int, mhz: Int) = isModelTooSlowForPhone(key, PhoneProfile(8, cores, mhz))
        assertFalse(slow(turboEu, 8, 2800))
        assertFalse(slow(turboEu, 6, 1800))
        assertTrue(slow(turboEu, 4, 2800))
        assertTrue(slow(turboEu, 8, 1700))
        assertTrue(slow(turboEn, 4, 1500))
        // Flash and Global Mini have no requirement.
        assertFalse(slow(flash, 2, 900))
        assertFalse(slow(mini, 2, 900))
        // An unknown model key has no requirement either.
        assertFalse(slow("something-else", 2, 900))
        // Unknown readings (0) are allowed, each on its own.
        assertFalse(slow(turboEu, 0, 0))
        assertFalse(slow(turboEu, 0, 2800))
        assertFalse(slow(turboEu, 8, 0))
        assertTrue(slow(turboEu, 4, 0))
        assertTrue(slow(turboEu, 0, 1000))
    }

    @Test
    fun maxCpuMhzTakesTheLargestReadableValue() {
        assertEquals(2841, maxCpuMhzFromKhz(listOf("1785600\n", "2841600", " 2400000 ")))
        assertEquals(1800, maxCpuMhzFromKhz(listOf("1800000")))
        assertEquals(0, maxCpuMhzFromKhz(emptyList()))
        assertEquals(0, maxCpuMhzFromKhz(listOf("", "abc", "-5")))
        assertEquals(1000, maxCpuMhzFromKhz(listOf("garbage", "1000000")))
    }

    @Test
    fun blockedReasonChecksMemoryBeforeSpeed() {
        assertEquals(CardError.RAM, modelBlockedReason(turboEu, 6144, PhoneProfile(4, 4, 1000)))
        assertEquals(CardError.SLOW, modelBlockedReason(turboEu, 6144, PhoneProfile(8, 4, 1000)))
        assertNull(modelBlockedReason(turboEu, 6144, PhoneProfile(8, 8, 2800)))
        assertNull(modelBlockedReason(flash, 2048, PhoneProfile(2, 2, 900)))
    }

    @Test
    fun aSlowPhoneBlocksTheHighCardAndShowsTheSlowBox() {
        val state = resolveLanguageTab(
            input(stored = "HIGH", cores = 4, mhz = 2000, installed = listOf(turboEu, mini), active = mini)
        )
        assertEquals(CardKind.ERROR, state.chosen?.kind)
        assertEquals(CardError.SLOW, state.chosen?.error)
        assertEquals(NoticeKind.SLOW, state.notice)
        assertTrue("Standard exists for German", state.noticeData.standardAvailable)
        // Blocked even though the model is installed: it is never "In use".
        assertTrue(state.cards.none { it.kind == CardKind.ACTIVE_READY })
        assertEquals(CardKind.IDLE_DOWNLOADED, state.card(DictationQuality.STANDARD).kind)
    }

    @Test
    fun aSlowPhoneNeverOffersADownloadOfTheBlockedModel() {
        val state = resolveLanguageTab(input(stored = "HIGH", cores = 4, mhz = 2000))
        assertEquals(CardKind.ERROR, state.chosen?.kind)
        assertTrue(state.cards.none { it.kind == CardKind.CHOSEN_NEEDS_DOWNLOAD })
        assertNull(state.notice.takeIf { it == NoticeKind.NEED_DOWNLOAD })
    }

    @Test
    fun ramIsReportedBeforeSpeed() {
        val state = resolveLanguageTab(input(soldGb = 4, stored = "HIGH", cores = 4, mhz = 1000, installed = listOf(mini), active = mini))
        assertEquals(NoticeKind.RAM, state.notice)
        assertEquals(CardError.RAM, state.chosen?.error)
    }

    @Test
    fun anotherSlowCardThatIsNotChosenIsUnavailableNotHidden() {
        val state = resolveLanguageTab(input(stored = "STANDARD", cores = 4, mhz = 2000, installed = listOf(mini), active = mini))
        assertEquals(2, state.cards.size)
        assertEquals(CardKind.ACTIVE_READY, state.card(DictationQuality.STANDARD).kind)
        assertEquals(CardKind.UNAVAILABLE, state.card(DictationQuality.HIGH).kind)
        assertEquals(CardError.SLOW, state.card(DictationQuality.HIGH).error)
        assertNull(state.notice)
    }

    @Test
    fun unknownPhoneSpeedIsAllowed() {
        val state = resolveLanguageTab(input(stored = "HIGH", cores = 0, mhz = 0, installed = listOf(turboEu), active = turboEu))
        assertEquals(CardKind.ACTIVE_READY, state.chosen?.kind)
    }

    @Test
    fun slowBoxOnEnglishOffersStandardAsTheSecondLine() {
        val state = resolveLanguageTab(input(language = "en", stored = "HIGH", cores = 4, mhz = 2000))
        assertEquals(NoticeKind.SLOW, state.notice)
        assertTrue(state.noticeData.standardAvailable)
    }

    @Test
    fun theDefaultQualityAvoidsACardTheSlowPhoneMustNotUse() {
        val phone = PhoneProfile(8, 4, 2000)
        // German defaults to High on 8 GB, but this phone is too slow for it: Standard.
        assertEquals(turboEu, chosenOptionFor("de", "", 8192L, allKeys, ramNeed, PhoneProfile(8, 8, 2800))?.modelKey)
        assertEquals(mini, chosenOptionFor("de", "", 8192L, allKeys, ramNeed, phone)?.modelKey)
        // An explicit choice is honoured (and then blocked in the card).
        assertEquals(turboEu, chosenOptionFor("de", "HIGH", 8192L, allKeys, ramNeed, phone)?.modelKey)
    }

    @Test
    fun aLanguageWithOneQualityGetsOneCard() {
        val state = resolveLanguageTab(input(language = "ja", installed = listOf(mini), active = mini))
        assertEquals(1, state.cards.size)
        assertEquals(DictationQuality.STANDARD, state.cards.single().option.quality)
        assertEquals(CardKind.ACTIVE_READY, state.cards.single().kind)
    }

    @Test
    fun unknownLanguageOrNoModelsGivesNoCards() {
        assertTrue(resolveLanguageTab(input(language = "xx")).cards.isEmpty())
        assertNull(resolveLanguageTab(input(language = "xx")).notice)
    }

    @Test
    fun chosenOptionUsesTheStoredQualityElseTheDefault() {
        assertEquals(turboEu, chosenOptionFor("de", "", 8192L, allKeys)?.modelKey)
        assertEquals(mini, chosenOptionFor("de", "", 4096L, allKeys)?.modelKey)
        assertEquals(mini, chosenOptionFor("de", "standard", 8192L, allKeys)?.modelKey)
        assertEquals(turboEu, chosenOptionFor("de", "HIGH", 4096L, allKeys)?.modelKey)
        // A stored quality the language does not offer falls back to what it has.
        assertEquals(mini, chosenOptionFor("ja", "HIGH", 8192L, allKeys)?.modelKey)
        assertNull(chosenOptionFor("xx", "", 8192L, allKeys))
    }

    // ------------------------------------------------------------------ handover

    @Test
    fun handoverSwitchesOnlyForTheModelTheChoiceResolvesTo() {
        val done = handoverAfterInstall(listOf(turboEu), resolvedKey = turboEu, activeKey = flash)
        assertEquals(turboEu, done.switchTo)
        assertTrue(done.showReady)
        // An abandoned download of another model never takes over.
        val abandoned = handoverAfterInstall(listOf(turboEu), resolvedKey = mini, activeKey = flash)
        assertNull(abandoned.switchTo)
        assertFalse(abandoned.showReady)
        // Already active: no switch, the ready box still shows once.
        val already = handoverAfterInstall(listOf(turboEu), resolvedKey = turboEu, activeKey = turboEu)
        assertNull(already.switchTo)
        assertTrue(already.showReady)
        assertNull(handoverAfterInstall(emptyList(), turboEu, flash).switchTo)
        assertNull(handoverAfterInstall(listOf(turboEu), null, flash).switchTo)
    }

    @Test
    fun aBlockedStandardCardNeverGetsTheStandardWorksWellLine() {
        // English Standard (2 GB) on a phone that is too slow for it: the notice is the slow box,
        // but it must not offer Standard as the way out.
        val phone = PhoneProfile(2, 2, 900)
        val standardOnly = resolveLanguageTab(
            input(language = "en", stored = "STANDARD", soldGb = 2, cores = 2, mhz = 900)
        )
        if (modelBlockedReason(flash, ramNeed.getValue(flash), phone) == CardError.SLOW) {
            assertEquals(NoticeKind.SLOW, standardOnly.notice)
        }
        assertFalse(standardOnly.noticeData.standardAvailable)
        val forced = resolveLanguageTab(
            input(language = "en", stored = "STANDARD", debug = DebugOverride(DebugState.SLOW))
        )
        assertEquals(NoticeKind.SLOW, forced.notice)
        assertEquals(DictationQuality.STANDARD, forced.chosen?.option?.quality)
        assertFalse(forced.noticeData.standardAvailable)
        // The High card keeps the line.
        val high = resolveLanguageTab(
            input(language = "en", stored = "HIGH", debug = DebugOverride(DebugState.SLOW))
        )
        assertTrue(high.noticeData.standardAvailable)
    }

    @Test
    fun autoActivateSwitchesToAnInstalledResolvedModelThatIsNotActive() {
        assertEquals(mini, autoActivateKey(mini, flash, listOf(flash, mini), emptyList(), listOf(mini, turboEu)))
        // Already active: nothing to do.
        assertNull(autoActivateKey(mini, mini, listOf(mini), emptyList(), listOf(mini, turboEu)))
    }

    @Test
    fun autoActivateNeverSwitchesToAModelThatIsNotInstalled() {
        assertNull(autoActivateKey(turboEu, flash, listOf(flash), emptyList(), listOf(mini, turboEu)))
        assertNull(autoActivateKey(null, flash, listOf(flash), emptyList(), listOf(mini, turboEu)))
        assertNull(autoActivateKey(mini, flash, emptyList(), emptyList(), listOf(mini)))
    }

    @Test
    fun autoActivateWaitsWhileAnotherLanguagesModelIsDownloading() {
        // German models: mini, turboEu. English flash is still downloading: no switch yet.
        assertNull(autoActivateKey(mini, turboEu, listOf(mini, turboEu), listOf(flash), listOf(mini, turboEu)))
        // A download of the same language's other model does not hold it back.
        assertEquals(mini, autoActivateKey(mini, flash, listOf(mini, flash), listOf(turboEu), listOf(mini, turboEu)))
    }

    @Test
    fun autoActivateNeverSwitchesToABlockedModelAndIgnoresKeyCase() {
        assertNull(autoActivateKey(turboEu, flash, listOf(turboEu, flash), emptyList(), listOf(turboEu), blocked = true))
        assertEquals("small-q5", autoActivateKey(" Small-Q5 ", flash, listOf("small-q5"), emptyList(), listOf("SMALL-Q5")))
    }

    // ----------------------------------------------------------------- text bits

    @Test
    fun titleTemplateSplitsAroundTheCardName() {
        assertEquals("" to " needs a download", splitTitleTemplate("%1\$s needs a download"))
        assertEquals("Downloading " to "", splitTitleTemplate("Downloading %1\$s"))
        assertEquals("plain" to "", splitTitleTemplate("plain"))
    }

    @Test
    fun animationsOffAtScaleZero() {
        assertFalse(animationsEnabledFor(0f))
        assertTrue(animationsEnabledFor(1f))
        assertTrue(animationsEnabledFor(0.5f))
    }
}
