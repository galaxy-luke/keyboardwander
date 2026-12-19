package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialLinksTest {

    @Test
    fun officialUrlsPointToExpectedHttpsEndpoints() {
        val base = "https://keyboardwander.kiliancraft.com"
        assertEquals(base, ManifestUpdater.OFFICIAL_WEBSITE_URL)
        assertEquals("$base/#contact", ManifestUpdater.OFFICIAL_CONTACT_URL)
        assertEquals("$base/privacy.html", ManifestUpdater.OFFICIAL_PRIVACY_URL)
        assertEquals("$base/terms.html", ManifestUpdater.OFFICIAL_TERMS_URL)

        listOf(
            ManifestUpdater.OFFICIAL_WEBSITE_URL,
            ManifestUpdater.OFFICIAL_CONTACT_URL,
            ManifestUpdater.OFFICIAL_PRIVACY_URL,
            ManifestUpdater.OFFICIAL_TERMS_URL,
        ).forEach { url ->
            assertTrue("Expected HTTPS official URL, got $url", url.startsWith("$base"))
        }
    }
}
