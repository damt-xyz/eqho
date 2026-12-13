package xyz.damt.eqho.ime

import android.view.inputmethod.EditorInfo

/**
 * Pure helper defining Eqho's privacy suppression policy for input fields.
 * Suppresses history persistence and analytics for incognito sessions and password fields.
 */
object ImePrivacyPolicy {

    /**
     * Returns true when dictation transcripts should NOT be saved to history
     * and NOT tracked in opt-in analytics.
     */
    fun shouldSuppressHistoryPersistence(inputType: Int, imeOptions: Int): Boolean {
        // Flag for incognito / private browsing / sensitive input fields
        if ((imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) {
            return true
        }

        val inputClass = inputType and EditorInfo.TYPE_MASK_CLASS
        val variation = inputType and EditorInfo.TYPE_MASK_VARIATION

        if (inputClass == EditorInfo.TYPE_CLASS_TEXT) {
            if (variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            ) {
                return true
            }
        }

        if (inputClass == EditorInfo.TYPE_CLASS_NUMBER) {
            if (variation == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD) {
                return true
            }
        }

        return false
    }

    /**
     * Convenience overload accepting nullable [EditorInfo].
     */
    fun shouldSuppressHistoryPersistence(editorInfo: EditorInfo?): Boolean {
        if (editorInfo == null) return false
        return shouldSuppressHistoryPersistence(editorInfo.inputType, editorInfo.imeOptions)
    }
}
