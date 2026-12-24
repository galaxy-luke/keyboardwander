package com.keyboardwander.ime

import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardPanelLayoutTest {

    @Test
    fun resolveRowCardHeightsPreventsOddRowCollapse() {
        // Paired row: both cards use MATCH_PARENT for equal card heights.
        assertEquals(
            ViewGroup.LayoutParams.MATCH_PARENT to ViewGroup.LayoutParams.MATCH_PARENT,
            ClipboardPanelView.resolveRowCardHeights(hasRightCard = true),
        )
        // Single/odd trailing row: left card uses WRAP_CONTENT and spacer uses 0 so row height never collapses to 1px.
        assertEquals(
            ViewGroup.LayoutParams.WRAP_CONTENT to 0,
            ClipboardPanelView.resolveRowCardHeights(hasRightCard = false),
        )
    }

    @Test
    fun resolveRemainingTtlMsExpiresStaleSystemClips() {
        val now = 1_700_000_000_000L
        val fifteenMinMs = 15 * 60_000L
        // 5-minute-old clip with 15m TTL has 10m remaining
        assertEquals(
            10 * 60_000L,
            ArmoredClipboardManager.resolveRemainingTtlMs(now - 5 * 60_000L, now, 15),
        )
        // Exactly at or past TTL -> null (expired, must not be re-ingested)
        assertEquals(null, ArmoredClipboardManager.resolveRemainingTtlMs(now - fifteenMinMs, now, 15))
        assertEquals(null, ArmoredClipboardManager.resolveRemainingTtlMs(now - 2 * fifteenMinMs, now, 15))
        // Missing or future-skewed timestamp -> fall back to full clamped TTL
        assertEquals(fifteenMinMs, ArmoredClipboardManager.resolveRemainingTtlMs(-1L, now, 15))
        assertEquals(fifteenMinMs, ArmoredClipboardManager.resolveRemainingTtlMs(now + 5_000L, now, 15))
    }
}
