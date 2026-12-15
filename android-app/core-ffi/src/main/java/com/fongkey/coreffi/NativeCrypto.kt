package com.fongkey.coreffi

/**
 * Native libsodium (ISC) cryptographic primitives exposed via libfongkey_jni.so:
 *  - .fongkeybak zero-account backup: Argon2id (INTERACTIVE) + XChaCha20-Poly1305 AEAD
 *  - Detached Ed25519 signature verification (Stage 1C manifest/package authenticity)
 * Zero network symbols, zero external Java crypto dependencies.
 */
object NativeCrypto {
    init {
        System.loadLibrary("fongkey_jni")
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

    @JvmStatic private external fun nativeEncryptBackup(plaintext: ByteArray, password: String): ByteArray?
    @JvmStatic private external fun nativeDecryptBackup(blob: ByteArray, password: String): ByteArray?
    @JvmStatic private external fun nativeVerifyEd25519(
        message: ByteArray,
        signature64: ByteArray,
        publicKey32: ByteArray,
    ): Boolean
}
