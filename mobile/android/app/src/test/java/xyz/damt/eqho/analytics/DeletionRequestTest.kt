package xyz.damt.eqho.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletionRequestTest {

    @Test
    fun blankIdYieldsNullUri() {
        assertNull(DeletionRequest.mailtoUri(""))
        assertNull(DeletionRequest.mailtoUri("   "))
    }

    @Test
    fun normalUuidProducesWellFormedMailtoUri() {
        val id = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"
        val uri = DeletionRequest.mailtoUri(id)
        assertNotNull(uri)
        uri!!
        assertTrue(uri.startsWith("mailto:support@damt.xyz?subject="))
        assertTrue(uri.contains(id))
        assertTrue("URI must not contain a raw space", !uri.contains(" "))
        assertTrue("URI must not contain a raw newline", !uri.contains("\n"))
        assertTrue(uri.contains("Eqho%20Android%3A%20delete%20my%20analytics%20data"))
        assertTrue(uri.contains("%0A"))
    }

    @Test
    fun spaceIsEncodedAsPercent20NotPlus() {
        val uri = DeletionRequest.mailtoUri("abc def")
        assertNotNull(uri)
        assertTrue(uri!!.contains("%20"))
        assertTrue("Plus must not survive encoding", !uri.contains("+"))
    }

    @Test
    fun specialCharactersAreEncoded() {
        val id = "id&?=100%/#\n\t"
        val uri = DeletionRequest.mailtoUri(id)
        assertNotNull(uri)
        assertTrue(uri!!.startsWith("mailto:support@damt.xyz?subject="))
        assertEquals(
            "mailto:support@damt.xyz" +
                "?subject=Eqho%20Android%3A%20delete%20my%20analytics%20data" +
                "&body=Please%20delete%20the%20anonymous%20analytics%20events%20for%20this%20ID%3A%0A" +
                "id%26%3F%3D100%25%2F%23%0A%09%0A",
            uri
        )
    }

    @Test
    fun subjectAndBodyHaveExactWording() {
        assertEquals("Eqho Android: delete my analytics data", DeletionRequest.subject())
        assertEquals(
            "Please delete the anonymous analytics events for this ID:\nabc\n",
            DeletionRequest.body("abc")
        )
    }
}
