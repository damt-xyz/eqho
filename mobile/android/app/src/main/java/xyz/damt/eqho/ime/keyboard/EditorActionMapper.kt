package xyz.damt.eqho.ime.keyboard

import android.view.inputmethod.EditorInfo

/** What pressing the Enter key should do in the current field. */
enum class EnterBehavior {
    /** Run the editor action requested by the field (go/search/send/next/done...). */
    PERFORM_EDITOR_ACTION,

    /**
     * Send a raw enter key event. Multi-line fields turn it into a newline
     * (see [EditorActionMapper.isMultiLine]); single-line fields apply their
     * own default enter behavior (e.g. focus advance) instead of a forced
     * editor action.
     */
    INSERT_NEWLINE
}

/** The mapped Enter key behavior plus the editor action id to perform, if any. */
data class EnterKeyAction(
    val behavior: EnterBehavior,
    val editorActionId: Int = 0
)

/**
 * Pure mapping from an editor's `imeOptions` to the Enter key behavior.
 *
 * This is the only file in the keyboard package that touches [EditorInfo],
 * so the rest of the controller stays Android-free.
 *
 * Rules (matching the IME's existing enter behavior):
 * - `IME_FLAG_NO_ENTER_ACTION` set -> insert a newline, even when the field
 *   requested an action.
 * - An explicit action (GO/SEARCH/SEND/NEXT/DONE/PREVIOUS) -> perform it.
 * - `IME_ACTION_NONE` or `IME_ACTION_UNSPECIFIED` -> insert a newline; the raw
 *   key event is what honors multi-line fields (they insert '\n').
 */
object EditorActionMapper {

    fun mapEnterKey(imeOptions: Int): EnterKeyAction {
        val actionId = imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val explicitAction = actionId != EditorInfo.IME_ACTION_NONE &&
            actionId != EditorInfo.IME_ACTION_UNSPECIFIED

        return when {
            noEnterAction -> EnterKeyAction(EnterBehavior.INSERT_NEWLINE)
            explicitAction -> EnterKeyAction(EnterBehavior.PERFORM_EDITOR_ACTION, actionId)
            else -> EnterKeyAction(EnterBehavior.INSERT_NEWLINE)
        }
    }

    /** True when the field is a multi-line text field (enter should be able to insert '\n'). */
    fun isMultiLine(inputType: Int): Boolean {
        val inputClass = inputType and EditorInfo.TYPE_MASK_CLASS
        return inputClass == EditorInfo.TYPE_CLASS_TEXT &&
            (inputType and EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE) != 0
    }

    /**
     * True when the field expects sentence-style text, so the keyboard should
     * auto-capitalize at the start. Passwords, URIs, e-mail and filter
     * (search) fields never auto-capitalize.
     */
    fun shouldAutoCapitalize(inputType: Int): Boolean {
        val inputClass = inputType and EditorInfo.TYPE_MASK_CLASS
        if (inputClass != EditorInfo.TYPE_CLASS_TEXT) return false

        val variation = inputType and EditorInfo.TYPE_MASK_VARIATION
        return variation != EditorInfo.TYPE_TEXT_VARIATION_URI &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_FILTER
    }
}
