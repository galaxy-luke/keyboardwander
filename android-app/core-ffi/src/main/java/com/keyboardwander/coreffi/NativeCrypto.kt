package com.keyboardwander.coreffi

/**
 * Native libsodium (ISC) cryptographic primitives exposed via libkeyboard_wander_jni.so:
 *  - .keyboardwanderbak zero-account backup: Argon2id (INTERACTIVE) + XChaCha20-Poly1305 AEAD
 *  - Detached Ed25519 signature verification (Stage 1C manifest/package authenticity)
 * Zero network symbols, zero external Java crypto dependencies.
 */
object NativeCrypto {
    init {
        System.loadLibrary("keyboard_wander_jni")
    }

    fun encryptBackup(plaintext: ByteArray, password: String): ByteArray? {
        if (password.isEmpty()) return null
        return nativeEncryptBackup(plaintext, password)
    }

    fun decryptBackup(blob: ByteArray, password: String): ByteArray? {
        if (password.isEmpty() || blob.size < 72) return null
        return nativeDecryptBackup(blob, password)
    }

    fun verifyEd25519(message: ByteArray, signature64: ByteArray, publicKey32: ByteArray): Boolean {
        if (signature64.size != 64 || publicKey32.size != 32) return false
        return nativeVerifyEd25519(message, signature64, publicKey32)
    }

    /** 512-bit (128 hex chars) BLAKE3 XOF hash of in-memory bytes. */
    fun blake3Hex512(data: ByteArray): String? = nativeBlake3Hex512(data)

    /** Streaming 512-bit BLAKE3 file hash (zero full-file RAM buffering, ~50ms per 200MB on ARM64 NEON). */
    fun blake3File512(path: String): String? =
        if (path.isBlank()) null else nativeBlake3File512(path)

    /** Streaming 512-bit SHA-512 file hash (64KB buffer, interoperable with sha512sum / certutil). */
    fun sha512File(path: String): String? =
        if (path.isBlank()) null else nativeSha512File(path)

    /** Hybrid Post-Quantum Dual Verification: BOTH Ed25519 (64B) AND NIST ML-DSA-65 (3309B) must pass. */
    fun verifyHybridSignature(
        message: ByteArray,
        edSignature64: ByteArray,
        edPublicKey32: ByteArray,
        pqSignature3309: ByteArray,
        pqPublicKey1952: ByteArray,
    ): Boolean {
        if (edSignature64.size != 64 || edPublicKey32.size != 32) return false
        if (pqSignature3309.size != 3309 || pqPublicKey1952.size != 1952) return false
        return nativeVerifyHybrid(message, edSignature64, edPublicKey32, pqSignature3309, pqPublicKey1952)
    }

    @JvmStatic private external fun nativeEncryptBackup(plaintext: ByteArray, password: String): ByteArray?
    @JvmStatic private external fun nativeDecryptBackup(blob: ByteArray, password: String): ByteArray?
    @JvmStatic private external fun nativeVerifyEd25519(
        message: ByteArray,
        signature64: ByteArray,
        publicKey32: ByteArray,
    ): Boolean
    @JvmStatic private external fun nativeBlake3Hex512(data: ByteArray): String?
    @JvmStatic private external fun nativeBlake3File512(path: String): String?
    @JvmStatic private external fun nativeSha512File(path: String): String?
    @JvmStatic private external fun nativeVerifyHybrid(
        message: ByteArray,
        edSig: ByteArray,
        edPk: ByteArray,
        pqSig: ByteArray,
        pqPk: ByteArray,
    ): Boolean
}
