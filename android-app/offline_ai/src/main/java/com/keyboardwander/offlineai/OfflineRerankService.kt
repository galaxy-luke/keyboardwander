package com.keyboardwander.offlineai

import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.os.UserManager
import com.keyboardwander.ipc.IRerankCallback
import com.keyboardwander.ipc.IRerankService
import com.keyboardwander.ipc.RerankContract
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Isolated Phase 4 optional semantic rerank service running strictly in `:offline_ai`.
 *
 * Security & Compliance invariants:
 *  - NEVER exported, NEVER directBootAware, zero networking.
 *  - Does NOT bundle any non-permissive weights; when `filesDir/models/rerank-int8/` is absent,
 *    cleanly reports `isModelReady() == false` and replies `onSkipped(nonce, "model_not_installed")`
 *    with 0 MB allocated so :ime keeps deterministic C++ statistical Top-1.
 *  - Enforces monotonic nonce cancellation & releases model state on memory pressure.
 */
class OfflineRerankService : Service() {

    private val cancelledUpToNonce = AtomicLong(0L)
    @Volatile private var modelLoaded = false

    private fun isDeviceUnlocked(): Boolean {
        val um = getSystemService(UserManager::class.java) ?: return false
        return runCatching { um.isUserUnlocked }.getOrDefault(false)
    }

    private fun hasVerifiedModelFiles(): Boolean {
        if (!isDeviceUnlocked()) return false
        val dir = File(filesDir, RerankContract.MODEL_DIR_REL)
        val model = File(dir, "model.int8.onnx")
        return model.isFile && model.length() > 1024L
    }

    private fun assertSameUid() {
        val callerUid = Binder.getCallingUid()
        if (callerUid != Process.myUid()) {
            throw SecurityException("Cross-UID IPC rejected for OfflineRerankService: $callerUid")
        }
    }

    private val binder = object : IRerankService.Stub() {
        override fun getProtocolVersion(): Int {
            assertSameUid()
            return RerankContract.PROTOCOL_VERSION
        }

        override fun isModelReady(): Boolean {
            assertSameUid()
            return hasVerifiedModelFiles()
        }

        override fun rerank(
            nonce: Long,
            precedingUtf8: String?,
            candidates: Array<String>?,
            cb: IRerankCallback?,
        ) {
            assertSameUid()
            if (cb == null) return
            if (nonce <= cancelledUpToNonce.get()) {
                runCatching { cb.onSkipped(nonce, "cancelled") }
                return
            }
            if (!isDeviceUnlocked()) {
                runCatching { cb.onSkipped(nonce, "device_locked") }
                return
            }
            if (candidates == null || candidates.size < 2 || candidates.size > RerankContract.MAX_CANDIDATES) {
                runCatching { cb.onSkipped(nonce, "invalid_candidates") }
                return
            }
            // Clamp defensively even though :ime enforces the same bound before IPC.
            @Suppress("UNUSED_VARIABLE")
            val safeContext = RerankContract.clampPrecedingContext(precedingUtf8)
            if (!hasVerifiedModelFiles()) {
                runCatching { cb.onSkipped(nonce, "model_not_installed") }
                return
            }
            // Reserved hook for future permissive int8 ORT rerank session (reusing libonnxruntime.so).
            runCatching { cb.onSkipped(nonce, "engine_not_enabled") }
        }

        override fun cancelPending(maxNonce: Long) {
            assertSameUid()
            cancelledUpToNonce.accumulateAndGet(maxNonce) { cur, incoming -> maxOf(cur, incoming) }
        }

        override fun releaseModel() {
            assertSameUid()
            modelLoaded = false
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            modelLoaded = false
        }
    }

    override fun onDestroy() {
        modelLoaded = false
        super.onDestroy()
    }
}
