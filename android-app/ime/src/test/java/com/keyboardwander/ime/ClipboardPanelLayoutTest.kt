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
}
