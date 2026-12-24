package com.keyboardwander.offlineai

import java.nio.ByteBuffer

/**
 * Compiler-barrier volatile PCM zeroization (prevents ART JIT / C++ dead-store elimination
 * from eliding audio buffer wiping when voice buffers go out of scope).
 */
object NativePcmWipe {
    private val loaded: Boolean = runCatching {
        System.loadLibrary("keyboard_wander_pcm_wipe")
        true
    }.getOrDefault(false)

    fun scrub(directBuffer: ByteBuffer, bytesUsed: Int) {
        if (loaded && directBuffer.isDirect && bytesUsed > 0) {
            nativeScrubDirectBuffer(directBuffer, bytesUsed)
        }
    }

    fun scrub(shorts: ShortArray, count: Int = shorts.size) {
        if (count <= 0) return
        val n = count.coerceAtMost(shorts.size)
        val ok = loaded && runCatching { nativeScrubShortArray(shorts, n) }.getOrDefault(false)
        if (!ok) {
            shorts.fill(0, 0, n)
        }
    }

    fun scrub(floats: FloatArray, count: Int = floats.size) {
        if (count <= 0) return
        val n = count.coerceAtMost(floats.size)
        val ok = loaded && runCatching { nativeScrubFloatArray(floats, n) }.getOrDefault(false)
        if (!ok) {
            floats.fill(0f, 0, n)
        }
    }

    /**
     * Requests Android's native Scudo/jemalloc allocator (`mallopt(M_PURGE_ALL/M_PURGE)`) to return
     * freed ONNX Runtime pages back to the Linux kernel immediately after model unload.
     */
    fun purgeAllocator(): Boolean =
        if (loaded) runCatching { nativePurgeAllocator() }.getOrDefault(false) else false

    @JvmStatic
    private external fun nativeScrubDirectBuffer(directBuf: ByteBuffer, byteCount: Int)

    @JvmStatic
    private external fun nativeScrubShortArray(arr: ShortArray, count: Int): Boolean

    @JvmStatic
    private external fun nativeScrubFloatArray(arr: FloatArray, count: Int): Boolean

    @JvmStatic
    private external fun nativePurgeAllocator(): Boolean
}
