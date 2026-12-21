package com.keyboardwander.ipc;

oneway interface IRerankCallback {
    /**
     * Delivers a validated permutation over the input candidates (never fabricates new strings).
     */
    void onReranked(long nonce, in int[] orderIndices, long latencyMs);

    /**
     * Signals deterministic fallback to C++ statistical Top-1 (e.g. model absent, timeout, cancelled).
     */
    void onSkipped(long nonce, String reason);
}
