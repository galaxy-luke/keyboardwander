package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RerankContractTest {

    @Test
    fun clampPrecedingContext_keepsTrailing64CharsOnly() {
        val longText = "0123456789".repeat(10) // 100 chars
        val clamped = RerankContract.clampPrecedingContext(longText)
        assertEquals(RerankContract.MAX_PRECEDING_CHARS, clamped.length)
        assertEquals(longText.takeLast(64), clamped)
        assertEquals("", RerankContract.clampPrecedingContext(null))
        assertEquals("你好", RerankContract.clampPrecedingContext("你好"))
    }

    @Test
    fun isValidPermutation_rejectsDuplicatesMissingOrOutOfRange() {
        assertTrue(RerankContract.isValidPermutation(intArrayOf(2, 0, 1), 3))
        assertFalse(RerankContract.isValidPermutation(intArrayOf(0, 0, 1), 3))
        assertFalse(RerankContract.isValidPermutation(intArrayOf(0, 1), 3))
        assertFalse(RerankContract.isValidPermutation(intArrayOf(0, 1, 3), 3))
        assertFalse(RerankContract.isValidPermutation(intArrayOf(-1, 0, 1), 3))
        assertFalse(RerankContract.isValidPermutation(null, 3))
        assertFalse(RerankContract.isValidPermutation(intArrayOf(), 0))
    }

    @Test
    fun shouldAcceptResult_enforcesMonotonicNonceAndHardTimeout() {
        assertTrue(RerankContract.shouldAcceptResult(requestNonce = 5L, latestNonce = 5L, elapsedMs = 42L))
        assertTrue(RerankContract.shouldAcceptResult(requestNonce = 5L, latestNonce = 5L, elapsedMs = 100L))
        assertFalse(RerankContract.shouldAcceptResult(requestNonce = 4L, latestNonce = 5L, elapsedMs = 10L))
        assertFalse(RerankContract.shouldAcceptResult(requestNonce = 5L, latestNonce = 5L, elapsedMs = 101L))
        assertFalse(RerankContract.shouldAcceptResult(requestNonce = 0L, latestNonce = 0L, elapsedMs = 10L))
        assertFalse(RerankContract.shouldAcceptResult(requestNonce = 5L, latestNonce = 5L, elapsedMs = -1L))
    }
}
