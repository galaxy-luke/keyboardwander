package com.keyboardwander.ipc

/**
 * Shared constants & pure safety guards for the Phase 4 optional :offline_ai semantic reranker.
 * Lives in :ipc-contract so both :ime and :offline_ai enforce identical nonce, timeout, and
 * permutation invariants without adding any ML/network dependency to :ime.
 */
object RerankContract {
    const val PROTOCOL_VERSION = 1
    const val HARD_TIMEOUT_MS = 100L
    const val MAX_CANDIDATES = 8
    const val MAX_PRECEDING_CHARS = 64
    const val MODEL_DIR_REL = "models/rerank-int8"

    /** Truncates preceding context strictly to the trailing [MAX_PRECEDING_CHARS] characters. */
    fun clampPrecedingContext(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return if (raw.length <= MAX_PRECEDING_CHARS) raw
        else raw.substring(raw.length - MAX_PRECEDING_CHARS)
    }

    /**
     * Ensures a returned index array is a strict bijection over `0 until candidateCount`,
     * guaranteeing the reranker can NEVER fabricate, duplicate, or drop candidate text.
     */
    fun isValidPermutation(order: IntArray?, candidateCount: Int): Boolean {
        if (order == null || candidateCount <= 0 || order.size != candidateCount) return false
        val seen = BooleanArray(candidateCount)
        for (idx in order) {
            if (idx < 0 || idx >= candidateCount || seen[idx]) return false
            seen[idx] = true
        }
        return true
    }

    /** Accepts a callback strictly if nonce matches the latest active request and stayed within budget. */
    fun shouldAcceptResult(
        requestNonce: Long,
        latestNonce: Long,
        elapsedMs: Long,
        timeoutMs: Long = HARD_TIMEOUT_MS,
    ): Boolean = requestNonce > 0L && requestNonce == latestNonce && elapsedMs in 0L..timeoutMs
}
