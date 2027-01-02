package com.keyboardwander.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArmoredClipboardHeuristicsTest {

    // ---- E-mail addresses are copied constantly (customer-service workflows) and must never be dropped ----

    @Test
    fun emailAddressIsNeverTreatedAsPasswordToken() {
        val emails = listOf(
            "service@kiliancraft.com",
            "Wang.Xiao.Ming+tag@Kiliancraft.com",
            "Service2026@Kiliancraft.com",
            "a1B2.c3_D4%e5+g6@sub.domain-name.co",
            "mailto:Service2026@kiliancraft.com",
            "Service2026@kiliancraft.com>",
            "<Service2026@kiliancraft.com>",
        )
        for (e in emails) {
            assertFalse("'$e' must not be filtered as a secret", ArmoredClipboardManager.looksLikePasswordToken(e))
        }
    }

    @Test
    fun passwordLikeTokensAreStillFiltered() {
        val secrets = listOf(
            "Hello2026", // 3 character classes, no whitespace
            "A1b2C3d4",
            "MyBankPass2026",
            "sk-live-ABCDEFGHIJKLMNOPQRSTUVWXYZ",
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk",
            "0123456789abcdef0123456789abcdef",
        )
        for (s in secrets) {
            assertTrue("'$s' must be filtered as a secret", ArmoredClipboardManager.looksLikePasswordToken(s))
        }
    }

    @Test
    fun ordinaryTextUrlsAndShortOtpAreNotPasswordTokens() {
        assertFalse(ArmoredClipboardManager.looksLikePasswordToken("Hello world"))
        assertFalse(ArmoredClipboardManager.looksLikePasswordToken("123456"))
        assertFalse(ArmoredClipboardManager.looksLikePasswordToken("https://kiliancraft.com/path"))
    }

    @Test
    fun looksLikeEmailAddressRequiresDottedDomain() {
        assertTrue(ArmoredClipboardManager.looksLikeEmailAddress("a@b.co"))
        assertTrue(ArmoredClipboardManager.looksLikeEmailAddress("mailto:a@b.co"))
        assertFalse(ArmoredClipboardManager.looksLikeEmailAddress("P@ssw0rd.2026"))
        assertFalse(ArmoredClipboardManager.looksLikeEmailAddress("user@localhost"))
    }

    // ---- Quick-paste pill re-arm decision table (keyboard re-open vs identical re-copy) ----

    @Test
    fun rearmOnKeyboardReopenOnlyWhileAliveInHistoryAndNotConsumed() {
        val now = 1_000_000L
        val twoMin = 120_000L
        // Alive in history (10 min left), not pasted yet -> fresh 120s pill
        assertEquals(twoMin, ArmoredClipboardManager.resolveRearmTtlMs(false, false, false, now + 600_000L, now))
        // History nearly expired -> capped to the remaining history TTL
        assertEquals(30_000L, ArmoredClipboardManager.resolveRearmTtlMs(false, false, false, now + 30_000L, now))
        // Already pasted by the user -> stays hidden on re-open (no nagging)
        assertEquals(null, ArmoredClipboardManager.resolveRearmTtlMs(false, false, true, now + 600_000L, now))
        // Gone from history -> never re-ingested
        assertEquals(null, ArmoredClipboardManager.resolveRearmTtlMs(false, false, false, now - 1L, now))
        assertEquals(null, ArmoredClipboardManager.resolveRearmTtlMs(false, false, false, null, now))
    }

    @Test
    fun rearmOnIdenticalReCopyAlwaysRefreshesPill() {
        val now = 1_000_000L
        // Same text copied again -> pill comes back even though the previous one was already pasted
        assertEquals(120_000L, ArmoredClipboardManager.resolveRearmTtlMs(false, true, true, now + 600_000L, now))
        // OTP: 60s single-use counted from the copy; re-opening the keyboard never revives it
        assertEquals(60_000L, ArmoredClipboardManager.resolveRearmTtlMs(true, true, true, null, now))
        assertEquals(null, ArmoredClipboardManager.resolveRearmTtlMs(true, false, false, null, now))
    }
}
