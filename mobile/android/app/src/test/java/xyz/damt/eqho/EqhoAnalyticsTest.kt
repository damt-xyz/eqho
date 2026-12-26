package xyz.damt.eqho

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.analytics.AnalyticsConfig
import xyz.damt.eqho.analytics.AnalyticsProp
import xyz.damt.eqho.analytics.EqhoAnalyticsClient
import xyz.damt.eqho.analytics.buildCapturePayload
import xyz.damt.eqho.analytics.generateAnonymousId
import xyz.damt.eqho.analytics.parseHttpsCaptureTarget

class EqhoAnalyticsTest {

    @Test
    fun generatesDistinctValidUuidV4() {
        val a = generateAnonymousId()
        val b = generateAnonymousId()
        assertNotEquals(a, b)
        for (id in listOf(a, b)) {
            assertEquals(36, id.length)
            val parts = id.split("-")
            assertEquals(5, parts.size)
            assertEquals(8, parts[0].length)
            assertEquals(4, parts[1].length)
            assertEquals(4, parts[2].length)
            assertEquals(4, parts[3].length)
            assertEquals(12, parts[4].length)
            assertTrue("Expected v4 UUID, got $id", parts[2].startsWith("4"))
            val variant = parts[3][0]
            assertTrue("Expected RFC 4122 variant, got $id", variant in listOf('8', '9', 'a', 'b'))
        }
    }

    @Test
    fun validatesHttpsHostsAndBlocksPrivateOrHttp() {
        val euTarget = parseHttpsCaptureTarget("https://eu.i.posthog.com")
        assertNotNull(euTarget)
        assertEquals("eu.i.posthog.com", euTarget?.host)
        assertEquals(443, euTarget?.port)
        assertEquals("/capture/", euTarget?.path)

        val trailingSlash = parseHttpsCaptureTarget("https://eu.i.posthog.com/")
        assertNotNull(trailingSlash)
        assertEquals("eu.i.posthog.com", trailingSlash?.host)
        assertEquals(443, trailingSlash?.port)
        assertEquals("/capture/", trailingSlash?.path)

        val customPortPath = parseHttpsCaptureTarget("https://analytics.damt.xyz:8443/ph")
        assertNotNull(customPortPath)
        assertEquals("analytics.damt.xyz", customPortPath?.host)
        assertEquals(8443, customPortPath?.port)
        assertEquals("/ph/capture/", customPortPath?.path)

        val badTargets = listOf(
            "http://eu.i.posthog.com",
            "https://localhost",
            "https://127.0.0.1",
            "https://169.254.169.254",
            "https://10.0.0.1",
            "https://192.168.1.5",
            "https://172.16.0.1",
            "https://user:pass@eu.i.posthog.com",
            "https://eu.i.posthog.com/foo bar",
            ""
        )
        for (bad in badTargets) {
            assertNull("Expected rejection for $bad", parseHttpsCaptureTarget(bad))
        }
    }

    @Test
    fun onlyThePlayEditionHasAnAddressToSendTo() {
        val client = EqhoAnalyticsClient(AnalyticsConfig(apiKey = "phc_test", enabled = true))
        assertEquals(!BuildConfig.IS_FOSS, client.isConfigured())
        assertEquals(!BuildConfig.IS_FOSS, client.isActive())
        assertEquals(BuildConfig.IS_FOSS, BuildConfig.ANALYTICS_HOST.isEmpty())
    }

    @Test
    fun payloadIncludesPrivacyFlagsAndEscapesStrings() {
        val json = buildCapturePayload(
            apiKey = "phc_test_key",
            distinctId = "550e8400-e29b-41d4-a716-446655440000",
            event = "dictation_completed",
            props = listOf(
                "model" to AnalyticsProp.from("small-q5"),
                "threads" to AnalyticsProp.from(8),
                "gpu" to AnalyticsProp.from(true),
                "note" to AnalyticsProp.from("line1\n\"quoted\"\\end"),
                // Caller attempt to override privacy flags must be blocked:
                "\$ip" to AnalyticsProp.from("1.2.3.4"),
                "\$process_person_profile" to AnalyticsProp.from(true),
                "\$geoip_disable" to AnalyticsProp.from(false)
            )
        )

        assertTrue(json.contains("\"\$process_person_profile\":false"))
        assertTrue(json.contains("\"\$ip\":null"))
        assertTrue(json.contains("\"\$geoip_disable\":true"))
        assertFalse(json.contains("\"\$geoip_disable\":false"))
        assertFalse(json.contains("1.2.3.4"))
        assertTrue(json.contains("\"model\":\"small-q5\""))
        assertTrue(json.contains("\"threads\":8"))
        assertTrue(json.contains("\"gpu\":true"))
        assertTrue(json.contains("\"note\":\"line1\\n\\\"quoted\\\"\\\\end\""))
    }

    @Test
    fun optedOutOrUnconfiguredClientIsCompletelyInert() {
        val disabled = EqhoAnalyticsClient.disabled()
        assertFalse(disabled.isConfigured())
        assertFalse(disabled.isActive())

        val optedOut = EqhoAnalyticsClient(
            AnalyticsConfig(
                apiKey = "phc_test",
                host = "https://eu.i.posthog.com",
                appName = "eqho",
                appVersion = "0.1.0",
                edition = "direct",
                enabled = false
            )
        )
        assertTrue(optedOut.isConfigured())
        assertFalse(optedOut.isActive())
        assertEquals("", optedOut.getDistinctId())

        optedOut.setOptIn(true)
        assertTrue(optedOut.isActive())
        val id = optedOut.getDistinctId()
        assertTrue(id.isNotBlank())

        optedOut.setOptIn(false)
        assertFalse(optedOut.isActive())
        assertEquals("", optedOut.getDistinctId())
    }
}
