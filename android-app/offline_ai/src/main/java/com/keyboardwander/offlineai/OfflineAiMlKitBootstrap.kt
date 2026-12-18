package com.keyboardwander.offlineai

import android.content.Context
import android.util.Log
import androidx.work.Configuration
import androidx.work.WorkManager
import com.google.mlkit.common.sdkinternal.MlKitContext

/**
 * Process-wide singleton bootstrap for WorkManager + ML Kit inside `:offline_ai`.
 *
 * Both [OfflineHandwritingService] and [OfflineTranslateService] run inside the same `:offline_ai`
 * OS process and are often bound simultaneously by SettingsActivity. Sharing a single lock here
 * prevents concurrent [WorkManager.initialize] races and surfaces concise non-PII error causes.
 */
internal object OfflineAiMlKitBootstrap {
    private const val TAG = "KeyboardWanderMLKit"
    private val lock = Any()

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    var lastErrorReason: String? = null
        private set

    fun ensureInitialized(context: Context): Boolean {
        if (initialized) return true
        synchronized(lock) {
            if (initialized) return true
            val appCtx = context.applicationContext
            return try {
                ensureWorkManagerLocked(appCtx)
                MlKitContext.initializeIfNeeded(appCtx)
                lastErrorReason = null
                initialized = true
                Log.i(TAG, "WorkManager + MlKitContext initialized in :offline_ai")
                true
            } catch (t: Throwable) {
                val root = rootCause(t)
                val reason = root.javaClass.simpleName.ifEmpty { "InitError" }
                lastErrorReason = reason
                Log.e(TAG, "ML Kit bootstrap failed ($reason): ${root.message}", t)
                false
            }
        }
    }

    private fun ensureWorkManagerLocked(appCtx: Context) {
        try {
            WorkManager.getInstance(appCtx)
            return
        } catch (_: IllegalStateException) {
            // Not yet initialized in :offline_ai
        }
        try {
            WorkManager.initialize(
                appCtx,
                Configuration.Builder()
                    .setDefaultProcessName("${appCtx.packageName}:offline_ai")
                    .build(),
            )
        } catch (alreadyInit: IllegalStateException) {
            // Re-check in case another component initialized WorkManager concurrently
            try {
                WorkManager.getInstance(appCtx)
            } catch (_: Throwable) {
                throw alreadyInit
            }
        }
    }

    private fun rootCause(t: Throwable): Throwable {
        var cur = t
        var depth = 0
        while (cur.cause != null && cur.cause !== cur && depth < 8) {
            cur = cur.cause!!
            depth++
        }
        return cur
    }
}
