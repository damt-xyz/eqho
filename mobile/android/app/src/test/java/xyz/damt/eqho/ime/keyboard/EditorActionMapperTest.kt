package xyz.damt.eqho.ime.keyboard

import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorActionMapperTest {

    @Test
    fun explicitActionsPerformTheEditorAction() {
        val actions = mapOf(
            "go" to EditorInfo.IME_ACTION_GO,
            "search" to EditorInfo.IME_ACTION_SEARCH,
            "send" to EditorInfo.IME_ACTION_SEND,
            "next" to EditorInfo.IME_ACTION_NEXT,
            "done" to EditorInfo.IME_ACTION_DONE,
            "previous" to EditorInfo.IME_ACTION_PREVIOUS
        )
        actions.forEach { (name, actionId) ->
            val mapped = EditorActionMapper.mapEnterKey(actionId)
            assertEquals("behavior for $name", EnterBehavior.PERFORM_EDITOR_ACTION, mapped.behavior)
            assertEquals("action id for $name", actionId, mapped.editorActionId)
        }
    }

    @Test
    fun noneInsertsNewline() {
        val mapped = EditorActionMapper.mapEnterKey(EditorInfo.IME_ACTION_NONE)
        assertEquals(EnterBehavior.INSERT_NEWLINE, mapped.behavior)
    }

    @Test
    fun unspecifiedInsertsNewline() {
        val mapped = EditorActionMapper.mapEnterKey(EditorInfo.IME_ACTION_UNSPECIFIED)
        assertEquals(EnterBehavior.INSERT_NEWLINE, mapped.behavior)
    }

    @Test
    fun nullImeOptionsInsertNewline() {
        val mapped = EditorActionMapper.mapEnterKey(EditorInfo.IME_NULL)
        assertEquals(EnterBehavior.INSERT_NEWLINE, mapped.behavior)
    }

    @Test
    fun noEnterActionFlagOverridesExplicitAction() {
        val done = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        val mapped = EditorActionMapper.mapEnterKey(done)
        assertEquals(EnterBehavior.INSERT_NEWLINE, mapped.behavior)
    }

    @Test
    fun noEnterActionFlagOverridesUnspecified() {
        val opts = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        val mapped = EditorActionMapper.mapEnterKey(opts)
        assertEquals(EnterBehavior.INSERT_NEWLINE, mapped.behavior)
    }

    @Test
    fun maskExtractionIgnoresUnrelatedFlags() {
        // IME_FLAG_NO_FULLSCREEN etc. must not corrupt the extracted action id.
        val done = EditorInfo.IME_ACTION_DONE or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        val mapped = EditorActionMapper.mapEnterKey(done)
        assertEquals(EnterBehavior.PERFORM_EDITOR_ACTION, mapped.behavior)
        assertEquals(EditorInfo.IME_ACTION_DONE, mapped.editorActionId)
    }

    @Test
    fun multiLineDetection() {
        val multiLine = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
        val singleLine = EditorInfo.TYPE_CLASS_TEXT
        val numberField = EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE

        assertTrue(EditorActionMapper.isMultiLine(multiLine))
        assertFalse(EditorActionMapper.isMultiLine(singleLine))
        assertFalse(EditorActionMapper.isMultiLine(numberField))
        assertFalse(EditorActionMapper.isMultiLine(0))
    }

    @Test
    fun autoCapitalizeAllowedForNormalAndMessageFields() {
        val normal = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_NORMAL
        val message = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE

        assertTrue(EditorActionMapper.shouldAutoCapitalize(normal))
        assertTrue(EditorActionMapper.shouldAutoCapitalize(message))
    }

    @Test
    fun autoCapitalizeDeniedForSpecialFields() {
        val denied = listOf(
            EditorInfo.TYPE_TEXT_VARIATION_URI,
            EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            EditorInfo.TYPE_TEXT_VARIATION_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_FILTER
        )
        denied.forEach { variation ->
            val inputType = EditorInfo.TYPE_CLASS_TEXT or variation
            assertFalse("should not capitalize variation $variation",
                EditorActionMapper.shouldAutoCapitalize(inputType))
        }
    }

    @Test
    fun autoCapitalizeDeniedForNonTextClasses() {
        assertFalse(EditorActionMapper.shouldAutoCapitalize(EditorInfo.TYPE_CLASS_NUMBER))
        assertFalse(EditorActionMapper.shouldAutoCapitalize(EditorInfo.TYPE_CLASS_PHONE))
        assertFalse(EditorActionMapper.shouldAutoCapitalize(0))
    }
}
