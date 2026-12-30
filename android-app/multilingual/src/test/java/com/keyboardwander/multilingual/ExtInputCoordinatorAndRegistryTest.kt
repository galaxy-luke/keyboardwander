package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtInputCoordinatorAndRegistryTest {

    @Test
    fun registry_idsAndOrdinalsAreUniqueAndOrderStable() {
        assertEquals(
            listOf(
                ExtLanguageId.JA_ROMAJI,
                ExtLanguageId.KO_2SET,
                ExtLanguageId.VI_TELEX,
                ExtLanguageId.TH_KEDMANEE,
                ExtLanguageId.ID_MS,
                ExtLanguageId.TL_PH,
                ExtLanguageId.MY_MM,
                ExtLanguageId.KM_KH,
                ExtLanguageId.LO_LA,
            ),
            LanguageRegistry.allIds,
        )
        val ordinals = LanguageRegistry.PROFILES.map { it.ordinalIndex }
        assertEquals(ordinals.size, ordinals.toSet().size)
        for (p in LanguageRegistry.PROFILES) {
            assertFalse("RTL profile needs dedicated test suite", p.isRtl)
            assertNotNull(LanguageRegistry.profileOf(p.id))
        }
        assertNull(LanguageRegistry.profileOf("unknown"))
    }

    @Test
    fun switchingLanguage_flushesPreviousComposer() {
        val coord = ExtInputCoordinator()
        coord.selectLanguage(ExtLanguageId.KO_2SET)
        coord.onChar('ㅎ'.code)
        coord.onChar('ㅏ'.code)
        assertTrue(coord.hasComposing)

        val flushed = coord.selectLanguage(ExtLanguageId.JA_ROMAJI)
        assertEquals("하", flushed)
        assertFalse(coord.hasComposing)
    }

    @Test
    fun selectingSameLanguage_preservesComposing() {
        val coord = ExtInputCoordinator()
        coord.selectLanguage(ExtLanguageId.JA_ROMAJI)
        coord.onChar('k'.code)
        coord.onChar('a'.code)
        assertEquals("", coord.selectLanguage(ExtLanguageId.JA_ROMAJI))
        assertTrue(coord.hasComposing)
    }

    @Test
    fun numberRowPolicy_matchesPerLanguageSpec() {
        val coord = ExtInputCoordinator()
        for (id in listOf(
            ExtLanguageId.JA_ROMAJI,
            ExtLanguageId.KO_2SET,
            ExtLanguageId.VI_TELEX,
            ExtLanguageId.ID_MS,
            ExtLanguageId.TL_PH,
        )) {
            coord.selectLanguage(id)
            assertTrue(coord.effectiveHasNumberRow(numberRowEnglish = true))
            assertFalse(coord.effectiveHasNumberRow(numberRowEnglish = false))
        }
        for (id in listOf(
            ExtLanguageId.TH_KEDMANEE,
            ExtLanguageId.MY_MM,
            ExtLanguageId.KM_KH,
            ExtLanguageId.LO_LA,
        )) {
            coord.selectLanguage(id)
            assertFalse(coord.effectiveHasNumberRow(numberRowEnglish = true))
            assertFalse(coord.effectiveHasNumberRow(numberRowEnglish = false))
        }
    }

    @Test
    fun jaKanjiDictKindMatchesCanonicalId() {
        val ja = LanguageRegistry.profileOf(ExtLanguageId.JA_ROMAJI)!!
        assertEquals(7, ja.dictKind)
        for (id in listOf(
            ExtLanguageId.KO_2SET,
            ExtLanguageId.VI_TELEX,
            ExtLanguageId.TH_KEDMANEE,
            ExtLanguageId.ID_MS,
            ExtLanguageId.TL_PH,
            ExtLanguageId.MY_MM,
            ExtLanguageId.KM_KH,
            ExtLanguageId.LO_LA,
        )) {
            assertNull("Expected null dictKind for $id", LanguageRegistry.profileOf(id)!!.dictKind)
        }
    }

    @Test
    fun unknownLanguageSelect_flushesAndKeepsCurrent() {
        val coord = ExtInputCoordinator()
        coord.selectLanguage(ExtLanguageId.VI_TELEX)
        coord.onChar('a'.code)
        coord.onChar('s'.code)
        val flushed = coord.selectLanguage("nonexistent")
        assertEquals("á", flushed)
        assertFalse(coord.hasComposing)
    }
}
