package com.keyboardwander.offlineai

import java.io.File

/**
 * Thread-safe single-slot native `tinyasr` model + session lifecycle manager in `:offline_ai`.
 *
 * Ownership invariant: NEVER exposes raw `modelPtr` or `sessionPtr` outside [lock], and ALWAYS
 * frees `activeSessionPtr` before `modelPtr` (`CSession` holds an uncounted `&'static Models`).
 * Mutually exclusive with [VoiceModelStore] (`sherpa-onnx`).
 */
internal class TinyAsrModelStore {

    private val lock = Any()
    private var modelPtr: Long = 0L
    private var activeSessionPtr: Long = 0L
    private var activeSessionNonce: Long = 0L
    private var loadedPackId: String? = null
    private var loadedAsrPath: String? = null
    private var loadedVadPath: String? = null

    @Volatile var lastTtftMs: Long = 0L
        private set

    @Volatile var lastRtfX100: Int = 0
        private set

    fun updateMetrics(ttftMs: Long, rtfX100: Int) {
        if (ttftMs >= 0L) lastTtftMs = ttftMs
        if (rtfX100 >= 0) lastRtfX100 = rtfX100
    }

    fun isLoadedFor(packId: String): Boolean = synchronized(lock) {
        modelPtr != 0L && loadedPackId == packId
    }

    /**
     * Loads [asrFile]+[vadFile] (if not already resident) and creates a new native session bound to
     * [sessionNonce]. Returns `null` on success, `"cancelled"` if cancelled, or an error string.
     */
    fun openSession(
        sessionNonce: Long,
        packId: String,
        asrFile: File,
        vadFile: File,
        langCode: String,
        beam: Int = 4,
        lowCpu: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): String? {
        val asrPath = asrFile.absolutePath
        val vadPath = vadFile.absolutePath
        synchronized(lock) {
            closeSessionLocked()
            if (isCancelled()) return "cancelled"
            if (modelPtr == 0L ||
                loadedPackId != packId ||
                loadedAsrPath != asrPath ||
                loadedVadPath != vadPath
            ) {
                releaseModelLocked()
                if (isCancelled()) return "cancelled"
                val errOut = arrayOfNulls<String>(1)
                val bigCores = TinyAsrNative.pinCurrentThreadToBigCores()
                val threads = if (bigCores > 0) bigCores.coerceIn(1, 3) else 2
                val ptr = TinyAsrNative.loadModel(asrPath, vadPath, threads, errOut)
                if (ptr == 0L) {
                    return errOut[0] ?: "tinyasr_load_file failed"
                }
                modelPtr = ptr
                loadedPackId = packId
                loadedAsrPath = asrPath
                loadedVadPath = vadPath
            }
            if (isCancelled()) {
                return "cancelled"
            }
            val sErr = arrayOfNulls<String>(1)
            val sPtr = TinyAsrNative.sessionNew(modelPtr, langCode, beam, lowCpu, sErr)
            if (sPtr == 0L) {
                return sErr[0] ?: "tinyasr_session_new failed"
            }
            activeSessionPtr = sPtr
            activeSessionNonce = sessionNonce
            return null
        }
    }

    /**
     * Closes the current session for [sessionNonce] and opens a fresh session on the resident model.
     * Returns `null` on success or an error string.
     */
    fun recreateSession(
        sessionNonce: Long,
        langCode: String,
        beam: Int = 4,
        lowCpu: Boolean = false,
    ): String? = synchronized(lock) {
        if (activeSessionPtr != 0L && activeSessionNonce != sessionNonce) {
            return "stale session"
        }
        closeSessionLocked()
        if (modelPtr == 0L) {
            return "model unloaded"
        }
        val errOut = arrayOfNulls<String>(1)
        val sPtr = TinyAsrNative.sessionNew(modelPtr, langCode, beam, lowCpu, errOut)
        if (sPtr == 0L) {
            return errOut[0] ?: "tinyasr_session_new failed"
        }
        activeSessionPtr = sPtr
        activeSessionNonce = sessionNonce
        return null
    }

    fun pushSession(sessionNonce: Long, pcm: FloatArray, count: Int): ByteArray? = synchronized(lock) {
        if (activeSessionPtr == 0L || activeSessionNonce != sessionNonce) return null
        TinyAsrNative.sessionPushBytes(activeSessionPtr, pcm, count)
    }

    fun finishAndCloseSession(sessionNonce: Long): ByteArray? = synchronized(lock) {
        if (activeSessionPtr == 0L || activeSessionNonce != sessionNonce) return null
        val out = TinyAsrNative.sessionFinishBytes(activeSessionPtr)
        closeSessionLocked()
        out
    }

    fun closeSession(sessionNonce: Long) {
        synchronized(lock) {
            if (sessionNonce == 0L || activeSessionNonce == sessionNonce) {
                closeSessionLocked()
            }
        }
    }

    fun release() {
        val released = synchronized(lock) {
            val had = (activeSessionPtr != 0L || modelPtr != 0L)
            closeSessionLocked()
            releaseModelLocked()
            had
        }
        if (released) {
            NativePcmWipe.purgeAllocator()
        }
    }

    private fun closeSessionLocked() {
        val sPtr = activeSessionPtr
        activeSessionPtr = 0L
        activeSessionNonce = 0L
        if (sPtr != 0L) {
            TinyAsrNative.sessionFree(sPtr)
        }
    }

    private fun releaseModelLocked() {
        val mPtr = modelPtr
        modelPtr = 0L
        loadedPackId = null
        loadedAsrPath = null
        loadedVadPath = null
        if (mPtr != 0L) {
            TinyAsrNative.freeModel(mPtr)
        }
    }
}
