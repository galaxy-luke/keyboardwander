package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabPaginationTest {

    @Test
    fun totalPagesFor_uses20PerPageAnd200DefaultWindow() {
        assertEquals(20, VocabPagination.PAGE_SIZE)
        assertEquals(10, VocabPagination.DEFAULT_WINDOW_PAGES)
        assertEquals(200, VocabPagination.DEFAULT_WINDOW_ITEMS)

        assertEquals(1, VocabPagination.totalPagesFor(0))
        assertEquals(1, VocabPagination.totalPagesFor(1))
        assertEquals(1, VocabPagination.totalPagesFor(20))
        assertEquals(2, VocabPagination.totalPagesFor(21))
        assertEquals(10, VocabPagination.totalPagesFor(200))
        assertEquals(11, VocabPagination.totalPagesFor(201))
        assertEquals(15, VocabPagination.totalPagesFor(300))
        assertEquals(308, VocabPagination.totalPagesFor(6144))
    }

    @Test
    fun pageInfo_computesRanksOffsetsAndOverflowFlag() {
        val empty = VocabPagination.pageInfo(0, 0)
        assertEquals(0, empty.startRank)
        assertEquals(0, empty.endRank)
        assertEquals(1, empty.totalPages)
        assertFalse(empty.isBeyondDefault200)

        val p10 = VocabPagination.pageInfo(9, 235) // 10th page = 181..200
        assertEquals(9, p10.pageIndex)
        assertEquals(12, p10.totalPages)
        assertEquals(181, p10.startRank)
        assertEquals(200, p10.endRank)
        assertEquals(180, p10.offset)
        assertFalse(p10.isBeyondDefault200)
        assertTrue(VocabPagination.formatPageSummary(p10).contains("20×10"))

        val p11 = VocabPagination.pageInfo(10, 235) // 11th page = 201..220
        assertEquals(201, p11.startRank)
        assertEquals(220, p11.endRank)
        assertEquals(200, p11.offset)
        assertTrue(p11.isBeyondDefault200)
        assertTrue(VocabPagination.formatPageSummary(p11).contains("剩餘延伸頁"))

        val p12 = VocabPagination.pageInfo(11, 235) // last partial page = 221..235
        assertEquals(221, p12.startRank)
        assertEquals(235, p12.endRank)
    }

    @Test
    fun clampPage_recoversCleanlyWhenLastItemOnFinalPageIsForgotten() {
        assertEquals(9, VocabPagination.clampPage(10, 200))
        assertEquals(0, VocabPagination.clampPage(3, 0))
        assertEquals(0, VocabPagination.clampPage(-2, 50))
    }
}
