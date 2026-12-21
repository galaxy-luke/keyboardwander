package com.keyboardwander.ipc;

import com.keyboardwander.ipc.IRerankCallback;

/**
 * Phase 4 optional semantic rerank IPC contract strictly between :ime and :offline_ai.
 *
 * Security & latency invariants:
 *  - :ime never links ONNX Runtime; all inference stays isolated in :offline_ai.
 *  - Caller MUST pass empty preceding context and skip calls in password/OTP/armor/BFU fields.
 *  - Every request carries a monotonically increasing nonce; stale or late (>100 ms) responses
 *    are discarded immediately in favor of C++ statistical Top-1.
 */
interface IRerankService {
    int getProtocolVersion();
    boolean isModelReady();
    oneway void rerank(long nonce, String precedingUtf8, in String[] candidates, IRerankCallback cb);
    oneway void cancelPending(long maxNonce);
    oneway void releaseModel();
}
