package xyz.damt.eqho

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.accessibility.shouldShowFloatingBubbleForTypingContext
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.FolderModels
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.TinyAsrCatalog
import xyz.damt.eqho.theme.EqhoSeverity
import xyz.damt.eqho.ui.EqhoVerifiedCatalog
import xyz.damt.eqho.ui.LanguageQualityTier
import xyz.damt.eqho.ui.curateUltraCleanLanguages
import xyz.damt.eqho.ui.curateVerifiedMobileModels
import xyz.damt.eqho.ui.evaluateModelLanguageSuitability
import xyz.damt.eqho.ui.filterLanguagesForPicker
import xyz.damt.eqho.ui.isMultilingualRamEligible
import xyz.damt.eqho.ui.modelRuntimeNote
import xyz.damt.eqho.ui.onboardingSuitabilityNote
import xyz.damt.eqho.ui.friendlyModelNameForKey
import xyz.damt.eqho.ui.normalizeToVerifiedLanguageCode
import xyz.damt.eqho.ui.qualityTier

class EqhoV015FeaturesTest {

    private val rawMixedLanguages = listOf(
        LanguageInfo("en", "English", "Tuned"),
        LanguageInfo("de", "German", "Tuned"),
        LanguageInfo("bg", "Bulgarian", "Strong"),
        LanguageInfo("ar", "Arabic", "Tuned"),
        LanguageInfo("hr", "Croatian", "Strong"),
        LanguageInfo("mk", "Macedonian", "Experimental"),
        LanguageInfo("sr", "Serbian", "Experimental")
    )

    private val englishFlashModel = MobileModelInfo(
        key = "parakeet-110m-en",
        name = "English Flash",
        sizeMb = 130,
        ramRequirementMb = 2048,
        recommended = true,
        description = "Very fast English with punctuation.",
        englishOnly = true
    )

    private val smallMultiModel = MobileModelInfo(
        key = "small-q5",
        name = "Global Mini",
        sizeMb = 181,
        ramRequirementMb = 4096,
        recommended = true,
        description = "Fast everyday dictation across many languages.",
        englishOnly = false
    )

    @Test
    fun keyboardOnlyFloatingTrigger_waitsStrictlyForImeAndExcludesSensitiveFields() {
        assertFalse(shouldShowFloatingBubbleForTypingContext(imeWindowVisible = false, isSensitiveField = false))
        assertFalse(shouldShowFloatingBubbleForTypingContext(imeWindowVisible = false, isSensitiveField = true))
        assertFalse(shouldShowFloatingBubbleForTypingContext(imeWindowVisible = true, isSensitiveField = true))
        assertTrue(shouldShowFloatingBubbleForTypingContext(imeWindowVisible = true, isSensitiveField = false))

        // No floating button on top of Eqho's own typing keyboard: never two
        // dictation sessions at once on the same visible input method.
        assertFalse(
            shouldShowFloatingBubbleForTypingContext(
                imeWindowVisible = true, isSensitiveField = false, ownImeVisible = true
            )
        )
        assertTrue(
            shouldShowFloatingBubbleForTypingContext(
                imeWindowVisible = true, isSensitiveField = false, ownImeVisible = false
            )
        )
        assertTrue(xyz.damt.eqho.accessibility.isOwnImeWindow("xyz.damt.eqho", "xyz.damt.eqho"))
        assertFalse(xyz.damt.eqho.accessibility.isOwnImeWindow("com.google.android.inputmethod.latin", "xyz.damt.eqho"))
        assertFalse(xyz.damt.eqho.accessibility.isOwnImeWindow(null, "xyz.damt.eqho"))
        assertFalse(xyz.damt.eqho.accessibility.isOwnImeWindow("xyz.damt.eqho", null))

        // Verify phantom 0px / short nav-bar / offscreen IME frames are rejected
        assertFalse(
            xyz.damt.eqho.accessibility.isVisibleSoftKeyboardBounds(
                left = 0, top = 2350, right = 1080, bottom = 2400, screenHeightPx = 2400, density = 3f
            )
        )
        assertFalse(
            xyz.damt.eqho.accessibility.isVisibleSoftKeyboardBounds(
                left = 0, top = 2400, right = 1080, bottom = 3200, screenHeightPx = 2400, density = 3f
            )
        )
        assertTrue(
            xyz.damt.eqho.accessibility.isVisibleSoftKeyboardBounds(
                left = 0, top = 1520, right = 1080, bottom = 2400, screenHeightPx = 2400, density = 3f
            )
        )

        // OxygenOS / Gboard fullscreen transparent IME host frame (top=103 under status bar)
        // must NEVER be accepted as a keyboard top anchor, while the real keyboard edge (top=1503) is.
        assertFalse(
            xyz.damt.eqho.accessibility.isPlausibleKeyboardAnchorTopY(
                top = 103, bottom = 2400, screenHeightPx = 2400, density = 3f
            )
        )
        assertTrue(
            xyz.damt.eqho.accessibility.isPlausibleKeyboardAnchorTopY(
                top = 1503, bottom = 2400, screenHeightPx = 2400, density = 3f
            )
        )

        // Once anchored for a typing session, ignore small Gboard suggestion/popup jitter;
        // only reposition if the keyboard genuinely rises into the bubble.
        assertFalse(
            xyz.damt.eqho.accessibility.shouldRepositionAnchoredBubble(
                alreadyAnchoredInSession = true,
                currentBubbleY = 1095,
                bubbleHeightPx = 180,
                imeTopY = 1420,
                density = 3f
            )
        )
        assertTrue(
            "While the keyboard is still opening the bubble follows it",
            xyz.damt.eqho.accessibility.shouldRepositionAnchoredBubble(
                alreadyAnchoredInSession = true,
                currentBubbleY = 1095,
                bubbleHeightPx = 180,
                imeTopY = 1420,
                density = 3f,
                keyboardSettling = true
            )
        )
        assertTrue(
            xyz.damt.eqho.accessibility.shouldRepositionAnchoredBubble(
                alreadyAnchoredInSession = true,
                currentBubbleY = 1095,
                bubbleHeightPx = 180,
                imeTopY = 1260,
                density = 3f
            )
        )
    }

    @Test
    fun ultraCleanCatalog_prunesToExact18LanguagesAndEnforcesSub4GbEnglishOnly() {
        val curated = curateUltraCleanLanguages(rawMixedLanguages)
        // The 18 Global Mini languages, the 3 European Turbo only ones (cs, hr, ro) and 6 with a small pack only.
        assertEquals(36, curated.size)
        assertEquals(EqhoVerifiedCatalog.OFFERED_LANGUAGE_CODES, curated.map { it.code })
        assertEquals(18, EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.size)

        // Pruned languages (ar, he, ms) must never appear and must migrate cleanly to English
        assertFalse(curated.any { it.code in setOf("ar", "he", "ms") })
        assertEquals("hr", normalizeToVerifiedLanguageCode("hr"))
        for (code in EqhoVerifiedCatalog.TINY_ONLY_LANGUAGE_CODES) assertEquals(code, normalizeToVerifiedLanguageCode(code))
        assertEquals("en", normalizeToVerifiedLanguageCode("ar"))
        assertEquals("en", normalizeToVerifiedLanguageCode("he"))
        assertEquals("en", normalizeToVerifiedLanguageCode("ms"))
        assertEquals("bg", normalizeToVerifiedLanguageCode("bg"))

        // Sub-4 GB phones filter the picker strictly to English; 4 GB+ (and unknown-RAM)
        // phones get all 18 verified languages.
        assertFalse(isMultilingualRamEligible(3000L))
        assertTrue(isMultilingualRamEligible(4096L))
        assertTrue(isMultilingualRamEligible(5000L))
        assertTrue(isMultilingualRamEligible(6144L))
        assertTrue(isMultilingualRamEligible(12288L))
        assertTrue(isMultilingualRamEligible(0L))

        val sub4Gb = filterLanguagesForPicker(rawMixedLanguages, query = "", deviceRamMb = 3000L)
        assertEquals(listOf("en"), sub4Gb.map { it.code })

        val fourGb = filterLanguagesForPicker(rawMixedLanguages, query = "", deviceRamMb = 4096L)
        assertEquals(18, fourGb.size)

        val flagship = filterLanguagesForPicker(rawMixedLanguages, query = "", deviceRamMb = 12288L)
        assertEquals(18, flagship.size)

        val bgSearch = filterLanguagesForPicker(rawMixedLanguages, query = "bulg", deviceRamMb = 12288L)
        assertEquals(listOf("bg"), bgSearch.map { it.code })
        assertEquals(LanguageQualityTier.TURBO_RECOMMENDED, bgSearch.first().qualityTier())
    }

    @Test
    fun curatedModels_areExactlyTheVerifiedModels() {
        val curated = curateVerifiedMobileModels(emptyList(), deviceRamMb = 12288L, includeSherpaModels = true)
        // Global Mini (Whisper), the three sherpa Parakeet models and the TinyASR packs.
        val whisperModels = curated.filter { !FolderModels.isFolderModelKey(it.key) }
        assertEquals(listOf("small-q5"), whisperModels.map { it.key })
        assertEquals(listOf("Global Mini"), whisperModels.map { it.name })
        assertEquals(listOf(181L), whisperModels.map { it.sizeMb })
        assertEquals(
            setOf(
                SherpaOnnxCatalog.PARAKEET_110M_EN,
                SherpaOnnxCatalog.PARAKEET_TDT_V2,
                SherpaOnnxCatalog.PARAKEET_TDT_V3
            ),
            curated.filter { SherpaOnnxCatalog.isSherpaModelKey(it.key) }.map { it.key }.toSet()
        )
        assertEquals(TinyAsrCatalog.PACKS.map { it.key }, curated.map { it.key }.filter(TinyAsrCatalog::isTinyModelKey))
        assertEquals(4 + TinyAsrCatalog.PACKS.size, curated.size)
        // The default-recommended flag follows the sold memory (EQ-H7): on this 12 GB phone English
        // Turbo carries it, English Flash and Global Mini do not.
        assertTrue(curated.first { it.key == SherpaOnnxCatalog.PARAKEET_TDT_V2 }.recommended)
        assertFalse(curated.first { it.key == SherpaOnnxCatalog.PARAKEET_110M_EN }.recommended)
        assertFalse(curated.first { it.key == "small-q5" }.recommended)

        // Without the sherpa native library (--no-sherpa builds) the sherpa
        // models are hidden and only Global Mini remains.
        val gated = curateVerifiedMobileModels(emptyList(), deviceRamMb = 12288L, includeSherpaModels = false)
        assertEquals(listOf("small-q5"), gated.map { it.key })
    }

    @Test
    fun onboardingSuitabilityNote_usesQualityName() {
        val de = LanguageInfo("de", "German", "Verified")
        val en = LanguageInfo("en", "English", "Verified")
        val playKeys = listOf("parakeet-110m-en", "parakeet-tdt-v2", "parakeet-tdt-v3")
        assertEquals(
            "High quality gives cleaner results for German.",
            onboardingSuitabilityNote(de, englishFlashModel, playKeys)
        )
        // A fitting pair, or no language or model, gives no note.
        assertNull(onboardingSuitabilityNote(en, englishFlashModel, playKeys))
        assertNull(onboardingSuitabilityNote(null, englishFlashModel, playKeys))
        assertNull(onboardingSuitabilityNote(de, null, playKeys))
    }

    @Test
    fun modelLanguageSuitability_matchesPerLanguageRules() {
        val en = LanguageInfo("en", "English", "Verified")
        val de = LanguageInfo("de", "German", "Verified")
        val nl = LanguageInfo("nl", "Dutch", "Turbo best")
        val zh = LanguageInfo("zh", "Mandarin", "Verified")

        // Clean pairs -> no warning
        assertNull(evaluateModelLanguageSuitability(en, englishFlashModel))
        assertNull(evaluateModelLanguageSuitability(de, smallMultiModel))
        assertNull(evaluateModelLanguageSuitability(zh, smallMultiModel))
        assertNull(evaluateModelLanguageSuitability(en, smallMultiModel))

        // English-only model + German -> WARNING
        val enMismatch = evaluateModelLanguageSuitability(de, englishFlashModel)
        assertNotNull(enMismatch)
        assertEquals(EqhoSeverity.WARNING, enMismatch!!.severity)
        assertTrue(enMismatch.suggestSwitchModel)

        // Small Multilingual + Dutch (a harder European language) -> WARNING recommending European Turbo
        val smallNlWarn = evaluateModelLanguageSuitability(nl, smallMultiModel)
        assertNotNull(smallNlWarn)
        assertEquals(EqhoSeverity.WARNING, smallNlWarn!!.severity)
        assertTrue(smallNlWarn.suggestSwitchModel)

        assertNotNull(modelRuntimeNote("small-q5"))
        assertNull(modelRuntimeNote("parakeet-110m-en"))
    }

    @Test
    fun spliceTextAtSelection_preservesForcedLeadingSpaceForLiveStreamedClauses() {
        val firstClause = xyz.damt.eqho.accessibility.spliceTextAtSelection(
            existingText = "",
            isShowingHint = false,
            selectionStart = 0,
            selectionEnd = 0,
            insertText = "Move the meeting",
            forceLeadingSpace = false
        )
        assertEquals("Move the meeting", firstClause.text)

        // WebView / Google Docs may report empty existing text on subsequent live chunks
        val secondClauseEmptyNode = xyz.damt.eqho.accessibility.spliceTextAtSelection(
            existingText = "",
            isShowingHint = false,
            selectionStart = 0,
            selectionEnd = 0,
            insertText = "to Thursday afternoon.",
            forceLeadingSpace = true
        )
        assertEquals(" to Thursday afternoon.", secondClauseEmptyNode.text)

        // Native EditText with trailing space must NOT double-space even when forceLeadingSpace=true
        val secondClauseTrailingSpace = xyz.damt.eqho.accessibility.spliceTextAtSelection(
            existingText = "Move the meeting ",
            isShowingHint = false,
            selectionStart = 17,
            selectionEnd = 17,
            insertText = "to Thursday afternoon.",
            forceLeadingSpace = true
        )
        assertEquals("Move the meeting to Thursday afternoon.", secondClauseTrailingSpace.text)
    }

    @Test
    fun whatsappCustomComposerPlaceholderHint_isIgnoredWithoutWipingRealTypedText() {
        // WhatsApp custom MentionableEntry exposes "Message" in node.text while reporting isShowingHintText=false
        assertTrue(
            xyz.damt.eqho.accessibility.isEffectivePlaceholderHint(
                existingText = "Message",
                isShowingHint = false,
                hintText = "Message",
                contentDescription = null,
                selectionStart = -1,
                selectionEnd = -1
            )
        )
        assertTrue(
            xyz.damt.eqho.accessibility.isEffectivePlaceholderHint(
                existingText = "Message",
                isShowingHint = false,
                hintText = null,
                contentDescription = "Message",
                selectionStart = 0,
                selectionEnd = 0
            )
        )
        // Real user-typed "Message" has cursor at index 7 -> must NEVER be treated as placeholder
        assertFalse(
            xyz.damt.eqho.accessibility.isEffectivePlaceholderHint(
                existingText = "Message",
                isShowingHint = false,
                hintText = "Message",
                contentDescription = "Message",
                selectionStart = 7,
                selectionEnd = 7
            )
        )
        // Compact inline model language chips match the catalog format
        assertEquals("EN", xyz.damt.eqho.ui.modelCompactLanguageLabel(SherpaOnnxCatalog.PARAKEET_110M_EN))
        assertEquals("EN", xyz.damt.eqho.ui.modelCompactLanguageLabel(SherpaOnnxCatalog.PARAKEET_TDT_V2))
        assertEquals("18 lang", xyz.damt.eqho.ui.modelCompactLanguageLabel("small-q5"))
        assertEquals("16 lang", xyz.damt.eqho.ui.modelCompactLanguageLabel(SherpaOnnxCatalog.PARAKEET_TDT_V3))

        // WhatsApp custom composer with hintText=null and isShowingHint=false MUST route via ACTION_PASTE
        // with NO leading space on the initial dictation, so localized "Message" is never prepended!
        assertTrue(
            xyz.damt.eqho.accessibility.shouldPreferPasteOverSetText(
                existingText = "Message",
                isEffectiveHint = false,
                selectionStart = -1,
                selectionEnd = -1,
                hintText = null,
                packageName = "com.whatsapp"
            )
        )
        assertTrue(
            xyz.damt.eqho.accessibility.shouldPreferPasteOverSetText(
                existingText = "Nachricht",
                isEffectiveHint = false,
                selectionStart = 0,
                selectionEnd = 0,
                hintText = null,
                packageName = "com.whatsapp"
            )
        )
        assertFalse(
            xyz.damt.eqho.accessibility.shouldPrependSpaceForPaste(
                existingText = "Message",
                isEffectiveHint = false,
                selectionStart = -1,
                selectionEnd = -1,
                forceLeadingSpace = false
            )
        )
        assertTrue(
            xyz.damt.eqho.accessibility.shouldPrependSpaceForPaste(
                existingText = "Hello",
                isEffectiveHint = false,
                selectionStart = 5,
                selectionEnd = 5,
                forceLeadingSpace = false
            )
        )
        // Clean empty or hint-flagged standard EditText stays on zero-clipboard ACTION_SET_TEXT
        assertFalse(
            xyz.damt.eqho.accessibility.shouldPreferPasteOverSetText(
                existingText = "",
                isEffectiveHint = false,
                selectionStart = 0,
                selectionEnd = 0,
                hintText = "Message",
                packageName = "com.whatsapp"
            )
        )
    }
}
