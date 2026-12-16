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
        if (loaded) {
            nativeScrubShortArray(shorts, count.coerceAtMost(shorts.size))
        } else {
            shorts.fill(0, 0, count.coerceAtMost(shorts.size))
        }
    }

    fun scrub(floats: FloatArray, count: Int = floats.size) {
        if (count <= 0) return
        if (loaded) {
            nativeScrubFloatArray(floats, count.coerceAtMost(floats.size))
        } else {
            floats.fill(0f, 0, count.coerceAtMost(floats.size))
        }
    }

    @JvmStatic
    private external fun nativeScrubDirectBuffer(directBuf: ByteBuffer, byteCount: Int)

    @JvmStatic
    private external fun nativeScrubShortArray(arr: ShortArray, count: Int)

    @JvmStatic
    private external fun nativeScrubFloatArray(arr: FloatArray, count: Int)
}
