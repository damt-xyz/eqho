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
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.theme.EqhoSeverity
import xyz.damt.eqho.ui.EqhoVerifiedCatalog
import xyz.damt.eqho.ui.LanguageQualityTier
import xyz.damt.eqho.ui.curateUltraCleanLanguages
import xyz.damt.eqho.ui.curateVerifiedMobileModels
import xyz.damt.eqho.ui.evaluateModelLanguageSuitability
import xyz.damt.eqho.ui.filterLanguagesForPicker
import xyz.damt.eqho.ui.isMultilingualRamEligible
import xyz.damt.eqho.ui.modelRuntimeNote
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

    private val smallEnModel = MobileModelInfo(
        key = "small.en-q5",
        name = "English Mini",
        sizeMb = 181,
        ramRequirementMb = 3584,
        recommended = false,
        description = "Fast everyday English",
        englishOnly = true
    )

    private val smallMultiModel = MobileModelInfo(
        key = "small-q5",
        name = "Global Mini",
        sizeMb = 181,
        ramRequirementMb = 4096,
        recommended = true,
        description = "Fast multilingual",
        englishOnly = false
    )

    private val turboMultiModel = MobileModelInfo(
        key = "large-v3-turbo-q5",
        name = "Global Balanced",
        sizeMb = 547,
        ramRequirementMb = 6144,
        recommended = false,
        description = "21 verified languages",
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
    fun ultraCleanCatalog_prunesToExact21LanguagesAndEnforcesSub6GbEnglishOnly() {
        val curated = curateUltraCleanLanguages(rawMixedLanguages)
        assertEquals(21, curated.size)
        assertEquals(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES, curated.map { it.code })

        // Pruned languages (hr, mk, sr) must never appear and must migrate cleanly to English
        assertFalse(curated.any { it.code == "hr" || it.code == "mk" || it.code == "sr" })
        assertEquals("en", normalizeToVerifiedLanguageCode("hr"))
        assertEquals("en", normalizeToVerifiedLanguageCode("mk"))
        assertEquals("bg", normalizeToVerifiedLanguageCode("bg"))

        // Sub-6 GB phones filter picker strictly to English; 6 GB+ phones get all 21 verified languages
        assertFalse(isMultilingualRamEligible(4096L))
        assertTrue(isMultilingualRamEligible(6144L))
        assertTrue(isMultilingualRamEligible(12288L))

        val sub6Gb = filterLanguagesForPicker(rawMixedLanguages, query = "", deviceRamMb = 4096L)
        assertEquals(listOf("en"), sub6Gb.map { it.code })

        val flagship = filterLanguagesForPicker(rawMixedLanguages, query = "", deviceRamMb = 12288L)
        assertEquals(21, flagship.size)

        val bgSearch = filterLanguagesForPicker(rawMixedLanguages, query = "bulg", deviceRamMb = 12288L)
        assertEquals(listOf("bg"), bgSearch.map { it.code })
        assertEquals(LanguageQualityTier.TURBO_RECOMMENDED, bgSearch.first().qualityTier())
    }

    @Test
    fun curatedModels_prunesTinyAndBaseMultilingualWithExactVerifiedSizes() {
        val curated = curateVerifiedMobileModels(emptyList(), deviceRamMb = 12288L, includeSherpaModels = true)
        // The Whisper catalog stays exactly as before (pruned, exact verified sizes);
        // the sherpa-onnx models are offered NEXT TO them, after the Whisper entries.
        val whisperModels = curated.filter { !SherpaOnnxCatalog.isSherpaModelKey(it.key) }
        assertEquals(listOf("small.en-q5", "base.en-q5", "small-q5", "large-v3-turbo-q5"), whisperModels.map { it.key })
        assertEquals(listOf("English Mini", "English Tiny", "Global Mini", "Global Balanced"), whisperModels.map { it.name })
        assertEquals(181L, curated.first { it.key == "small.en-q5" }.sizeMb)
        assertEquals(56L, curated.first { it.key == "base.en-q5" }.sizeMb)
        assertEquals(181L, curated.first { it.key == "small-q5" }.sizeMb)
        assertEquals(547L, curated.first { it.key == "large-v3-turbo-q5" }.sizeMb)
        assertEquals(SherpaOnnxCatalog.SHERPA_MODEL_KEYS.size, curated.count { SherpaOnnxCatalog.isSherpaModelKey(it.key) })

        // Without the sherpa native library (--no-sherpa F-Droid builds) the sherpa
        // models are hidden and the Whisper catalog is untouched.
        val gated = curateVerifiedMobileModels(emptyList(), deviceRamMb = 12288L, includeSherpaModels = false)
        assertEquals(listOf("small.en-q5", "base.en-q5", "small-q5", "large-v3-turbo-q5"), gated.map { it.key })
    }

    @Test
    fun modelLanguageSuitability_matchesDesktopPerLanguageRules() {
        val en = LanguageInfo("en", "English", "Verified")
        val de = LanguageInfo("de", "German", "Verified")
        val bg = LanguageInfo("bg", "Bulgarian", "Turbo best")
        val ar = LanguageInfo("ar", "Arabic", "Turbo best")

        // Clean pairs -> no warning
        assertNull(evaluateModelLanguageSuitability(en, smallEnModel))
        assertNull(evaluateModelLanguageSuitability(de, smallMultiModel))
        assertNull(evaluateModelLanguageSuitability(bg, turboMultiModel))
        assertNull(evaluateModelLanguageSuitability(ar, turboMultiModel))

        // English-only model + German -> WARNING
        val enMismatch = evaluateModelLanguageSuitability(de, smallEnModel)
        assertNotNull(enMismatch)
        assertEquals(EqhoSeverity.WARNING, enMismatch!!.severity)
        assertTrue(enMismatch.suggestSwitchModel)

        // Small Multilingual + Bulgarian / Arabic -> WARNING recommending Large v3 Turbo
        val smallBgWarn = evaluateModelLanguageSuitability(bg, smallMultiModel)
        assertNotNull(smallBgWarn)
        assertEquals(EqhoSeverity.WARNING, smallBgWarn!!.severity)
        assertTrue(smallBgWarn.suggestSwitchModel)

        val smallArWarn = evaluateModelLanguageSuitability(ar, smallMultiModel)
        assertNotNull(smallArWarn)
        assertEquals(EqhoSeverity.WARNING, smallArWarn!!.severity)

        assertNotNull(modelRuntimeNote("large-v3-turbo-q5"))
        assertNotNull(modelRuntimeNote("small-q5"))
        assertNotNull(modelRuntimeNote("small.en-q5"))
        assertNull(modelRuntimeNote("base.en-q5"))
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
        // Compact inline model language chips match v0.1.12 title-row format
        assertEquals("EN", xyz.damt.eqho.ui.modelCompactLanguageLabel("small.en-q5"))
        assertEquals("EN", xyz.damt.eqho.ui.modelCompactLanguageLabel("base.en-q5"))
        assertEquals("11 lang", xyz.damt.eqho.ui.modelCompactLanguageLabel("small-q5"))
        assertEquals("21 lang", xyz.damt.eqho.ui.modelCompactLanguageLabel("large-v3-turbo-q5"))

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
