package xyz.damt.eqho.analytics

import java.net.URLEncoder

/**
 * Builds the mailto intent data for a user-requested deletion of their anonymous analytics events.
 * Pure JVM logic only: no android.* imports, so plain unit tests can run it.
 */
object DeletionRequest {
    const val SUPPORT_EMAIL = "support@damt.xyz"

    fun subject(): String = "Eqho Android: delete my analytics data"

    fun body(distinctId: String): String =
        "Please delete the anonymous analytics events for this ID:\n$distinctId\n"

    fun mailtoUri(distinctId: String): String? {
        if (distinctId.isBlank()) return null
        return "mailto:$SUPPORT_EMAIL" +
            "?subject=${encode(subject())}" +
            "&body=${encode(body(distinctId))}"
    }

    private fun encode(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
