package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialLinksTest {

    @Test
    fun officialUrlsPointToExpectedHttpsEndpoints() {
        val base = "https://keyboardwander.kiliancraft.com"
        assertEquals(base, OfficialLinks.WEBSITE_URL)
        assertEquals("$base/#contact", OfficialLinks.CONTACT_URL)
        assertEquals("$base/privacy", OfficialLinks.PRIVACY_URL)
        assertEquals("$base/terms", OfficialLinks.TERMS_URL)
        assertEquals("https://github.com/galaxy-luke/keyboardwander/issues", OfficialLinks.GITHUB_ISSUES_URL)
        assertEquals("keyboardwander@kiliancraft.com", OfficialLinks.SUPPORT_EMAIL)
        assertEquals(base, ManifestUpdater.OFFICIAL_WEBSITE_URL)

        listOf(
            OfficialLinks.WEBSITE_URL,
            OfficialLinks.CONTACT_URL,
            OfficialLinks.PRIVACY_URL,
            OfficialLinks.TERMS_URL,
        ).forEach { url ->
            assertTrue("Expected HTTPS official URL, got $url", url.startsWith(base))
            assertTrue("Expected canonical clean URL without .html, got $url", !url.endsWith(".html"))
        }
    }
}
