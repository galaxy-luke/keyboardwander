package com.keyboardwander.offlineai

/**
 * Lazy JNI wrapper for `libkeyboard_wander_tinyasr.so` (pure Rust zero-dep tinyasr static library).
 * Strictly confined to `:offline_ai`. Never loads at class initialization so users who stay on
 * X-ASR / Qwen3-ASR / Google System Speech pay zero native library load or memory cost.
 */
internal object TinyAsrNative {

    private val loadLock = Any()

    @Volatile
    private var loaded: Boolean = false

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(loadLock) {
            if (loaded) return true
            return runCatching {
                System.loadLibrary("keyboard_wander_tinyasr")
                loaded = true
                true
            }.getOrDefault(false)
        }
    }

    fun version(): Int {
        if (!ensureLoaded()) return 0
        return runCatching { nativeVersion() }.getOrDefault(0)
    }

    fun pinCurrentThreadToBigCores(): Int {
        if (!ensureLoaded()) return 0
        return runCatching { nativePinCurrentThreadToBigCores() }.getOrDefault(0)
    }

    fun loadModel(asrPath: String, vadPath: String, threads: Int, errOut: Array<String?>): Long {
        if (!ensureLoaded()) {
            if (errOut.isNotEmpty()) errOut[0] = "libkeyboard_wander_tinyasr.so load failed"
            return 0L
        }
        return nativeLoadModel(asrPath, vadPath, threads, errOut)
    }

    fun freeModel(modelPtr: Long) {
        if (modelPtr != 0L && loaded) {
            nativeFreeModel(modelPtr)
        }
    }

    fun sessionNew(
        modelPtr: Long,
        langCode: String,
        beam: Int,
        lowCpu: Boolean,
        errOut: Array<String?>,
    ): Long {
        if (modelPtr == 0L || !loaded) return 0L
        return nativeSessionNew(modelPtr, langCode, beam, lowCpu, errOut)
    }

    fun sessionPushBytes(sessionPtr: Long, pcm: FloatArray, count: Int): ByteArray? {
        if (sessionPtr == 0L || !loaded || count <= 0) return null
        return nativeSessionPush(sessionPtr, pcm, count)
    }

    fun sessionFinishBytes(sessionPtr: Long): ByteArray? {
        if (sessionPtr == 0L || !loaded) return null
        return nativeSessionFinish(sessionPtr)
    }

    fun sessionFree(sessionPtr: Long) {
        if (sessionPtr != 0L && loaded) {
            nativeSessionFree(sessionPtr)
        }
    }

    @JvmStatic
    private external fun nativeVersion(): Int

    @JvmStatic
    private external fun nativePinCurrentThreadToBigCores(): Int

    @JvmStatic
    private external fun nativeLoadModel(
        asrPath: String,
        vadPath: String,
        threads: Int,
        errOut: Array<String?>,
    ): Long

    @JvmStatic
    private external fun nativeFreeModel(modelPtr: Long)

    @JvmStatic
    private external fun nativeSessionNew(
        modelPtr: Long,
        langCode: String,
        beam: Int,
        lowCpu: Boolean,
        errOut: Array<String?>,
    ): Long

    @JvmStatic
    private external fun nativeSessionPush(sessionPtr: Long, pcm: FloatArray, count: Int): ByteArray?

    @JvmStatic
    private external fun nativeSessionFinish(sessionPtr: Long): ByteArray?

    @JvmStatic
    private external fun nativeSessionFree(sessionPtr: Long)
}
