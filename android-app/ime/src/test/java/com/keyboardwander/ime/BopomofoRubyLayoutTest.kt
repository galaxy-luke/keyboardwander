package com.keyboardwander.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BopomofoRubyLayoutTest {

    @Test
    fun parse_handlesAllTonesAndNeutralForms() {
        val firstTone = BopomofoRubyLayout.parse("ㄊㄠ")
        assertNotNull(firstTone)
        assertEquals(listOf('ㄊ', 'ㄠ'), firstTone!!.symbols)
        assertFalse(firstTone.neutralTone)
        assertNull(firstTone.sideTone)

        val fourthTone = BopomofoRubyLayout.parse("ㄐㄧㄢˋ")
        assertNotNull(fourthTone)
        assertEquals(listOf('ㄐ', 'ㄧ', 'ㄢ'), fourthTone!!.symbols)
        assertFalse(fourthTone.neutralTone)
        assertEquals('ˋ', fourthTone.sideTone)

        val thirdTone = BopomofoRubyLayout.parse("ㄏㄠˇ")
        assertEquals('ˇ', thirdTone!!.sideTone)

        val secondTone = BopomofoRubyLayout.parse("ㄦˊ")
        assertEquals(listOf('ㄦ'), secondTone!!.symbols)
        assertEquals('ˊ', secondTone.sideTone)

        // Both leading neutral tone (Taiwan MoE display) and trailing neutral tone (McBopomofo data.txt)
        val neutralLead = BopomofoRubyLayout.parse("˙ㄉㄜ")
        val neutralTrail = BopomofoRubyLayout.parse("ㄉㄜ˙")
        assertEquals(neutralLead, neutralTrail)
        assertEquals(listOf('ㄉ', 'ㄜ'), neutralLead!!.symbols)
        assertTrue(neutralLead.neutralTone)
        assertNull(neutralLead.sideTone)
    }

    @Test
    fun parse_rejectsPinyinAndNonBopomofoStrings() {
        assertNull(BopomofoRubyLayout.parse(""))
        assertNull(BopomofoRubyLayout.parse("   "))
        assertNull(BopomofoRubyLayout.parse("jian4"))
        assertNull(BopomofoRubyLayout.parse("hǎo"))
        assertNull(BopomofoRubyLayout.parse("ˋ"))
        assertFalse(BopomofoRubyLayout.isBopomofoReading("zhōng"))
    }

    @Test
    fun recommendedBarHeightPx_neverClipsVerticalRubyOrPinyinAcrossFontScales() {
        val density = 3f
        for (fontScale in listOf(1.0f, 1.15f, 1.30f)) {
            val scaledDensity = density * fontScale
            for (candSp in listOf(14, 18, 20, 24, 32)) {
                val rubyBarH = BopomofoRubyLayout.recommendedBarHeightPx(
                    candidateFontSp = candSp,
                    twoRowMode = false,
                    hasVerticalRuby = true,
                    hasBottomSubLabel = false,
                    density = density,
                    scaledDensity = scaledDensity,
                )
                val rubySp = BopomofoRubyLayout.rubySymbolSpFor(candSp)
                val rubyPx = rubySp * density * fontScale.coerceAtMost(1.30f)
                // Worst-case 3-symbol + neutral-tone stack height + bar/card vertical padding (8dp)
                val worstRubyStackPx = rubyPx * (3f * 1.02f + 0.52f) + 8f * density
                assertTrue(
                    "Vertical ruby clipped for sp=$candSp scale=$fontScale: bar=$rubyBarH < stack=$worstRubyStackPx",
                    rubyBarH >= worstRubyStackPx,
                )

                val pinyinBarH = BopomofoRubyLayout.recommendedBarHeightPx(
                    candidateFontSp = candSp,
                    twoRowMode = false,
                    hasVerticalRuby = false,
                    hasBottomSubLabel = true,
                    density = density,
                    scaledDensity = scaledDensity,
                )
                val mainSubPx = (candSp * 0.86f).coerceAtLeast(14f) * scaledDensity
                val subPx = (candSp * 0.46f).coerceIn(9.5f, 12.5f) * scaledDensity
                val worstPinyinPx = mainSubPx * 1.25f + subPx * 1.30f + 10f * density
                assertTrue(
                    "Bottom Pinyin clipped for sp=$candSp scale=$fontScale: bar=$pinyinBarH < need=$worstPinyinPx",
                    pinyinBarH >= worstPinyinPx,
                )
            }
        }
    }
}
