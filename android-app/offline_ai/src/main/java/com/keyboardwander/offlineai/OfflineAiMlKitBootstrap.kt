package com.keyboardwander.offlineai

import android.content.Context
import android.util.Log
import com.keyboardwander.ipc.AppI18n
import androidx.work.Configuration
import androidx.work.WorkManager
import com.google.mlkit.common.sdkinternal.MlKitContext

/**
 * Process-wide singleton bootstrap for ML Kit and WorkManager inside `:offline_ai`.
 *
 * - [ensureMlKitContext] initializes ONLY [MlKitContext] (sufficient for [OfflineTranslateService],
 *   which uses system DownloadManager and must NEVER be blocked by WorkManager).
 * - [ensureMlKitAndWorkManager] initializes [MlKitContext] AND [WorkManager] with
 *   `setDefaultProcessName("$packageName:offline_ai")` so `ProcessUtils.isDefaultProcess()`
 *   returns `true` inside `:offline_ai` and `GreedyScheduler` executes Digital Ink downloads
 *   immediately (matches `KeyboardWanderApplication.workManagerConfiguration`).
 */
internal object OfflineAiMlKitBootstrap {
    private const val TAG = "KeyboardWanderMLKit"
    private val mlKitLock = Any()
    private val workManagerLock = Any()

    @Volatile
    private var mlKitReady: Boolean = false

    @Volatile
    private var workManagerReady: Boolean = false

    @Volatile
    var lastMlKitError: String? = null
        private set

    @Volatile
    var lastWorkManagerError: String? = null
        private set

    fun ensureMlKitContext(context: Context): Boolean {
        if (mlKitReady) return true
        synchronized(mlKitLock) {
            if (mlKitReady) return true
            val appCtx = context.applicationContext
            return try {
                MlKitContext.initializeIfNeeded(appCtx)
                lastMlKitError = null
                mlKitReady = true
                Log.i(TAG, "MlKitContext ready in :offline_ai")
                true
            } catch (t: Throwable) {
                val summary = formatErrorSummary(t)
                lastMlKitError = summary
                Log.e(TAG, "MlKitContext init failed ($summary)", t)
                false
            }
        }
    }

    fun ensureWorkManager(context: Context): Boolean {
        if (workManagerReady) return true
        synchronized(workManagerLock) {
            if (workManagerReady) return true
            val appCtx = context.applicationContext
            return try {
                try {
                    // Uses KeyboardWanderApplication.workManagerConfiguration automatically when present
                    WorkManager.getInstance(appCtx)
                } catch (_: IllegalStateException) {
                    try {
                        WorkManager.initialize(
                            appCtx,
                            Configuration.Builder()
                                .setDefaultProcessName("${appCtx.packageName}:offline_ai")
                                .setMinimumLoggingLevel(Log.WARN)
                                .build(),
                        )
                    } catch (_: IllegalStateException) {
                        WorkManager.getInstance(appCtx)
                    }
                }
                lastWorkManagerError = null
                workManagerReady = true
                Log.i(TAG, "WorkManager ready in :offline_ai")
                true
            } catch (t: Throwable) {
                val summary = formatErrorSummary(t)
                lastWorkManagerError = summary
                Log.e(TAG, "WorkManager init failed ($summary)", t)
                false
            }
        }
    }

    fun ensureMlKitAndWorkManager(context: Context): Boolean {
        if (!ensureMlKitContext(context)) return false
        return ensureWorkManager(context)
    }

    fun initErrorMessage(
        prefix: String = AppI18n.t("ai.mlkit.init_failed", "ML Kit 初始化失敗"),
        includeWorkManager: Boolean = false,
    ): String {
        val reason = if (includeWorkManager) (lastMlKitError ?: lastWorkManagerError) else lastMlKitError
        return if (reason.isNullOrBlank()) prefix else "$prefix ($reason)"
    }

    fun formatErrorSummary(t: Throwable): String {
        val root = rootCause(t)
        val cls = root.javaClass.simpleName.ifEmpty { "Error" }
        val msg = root.message
            ?.replace('\n', ' ')
            ?.replace('\r', ' ')
            ?.trim()
            ?.take(80)
        return if (msg.isNullOrEmpty()) cls else "$cls: $msg"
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
