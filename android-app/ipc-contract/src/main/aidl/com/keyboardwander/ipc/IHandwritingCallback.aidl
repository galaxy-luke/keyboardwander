package com.keyboardwander.ipc;

/**
 * Local same-UID async (oneway) IPC callback for isolated :offline_ai ML Kit Digital Ink handwriting.
 */
oneway interface IHandwritingCallback {
    void onCandidates(long requestId, in String[] candidates);
    void onModelStatus(boolean downloaded, String detail);
    void onError(long requestId, int errorCode, String detail);
}
