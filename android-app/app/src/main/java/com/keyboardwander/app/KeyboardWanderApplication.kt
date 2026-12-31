package com.keyboardwander.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import android.util.Log
import androidx.work.Configuration
import com.keyboardwander.ipc.AppI18n

/**
 * Multi-process Application shell.
 *
 * - Enables debug-only StrictMode (network-on-main-thread detection) in `:ime` to catch any
 *   accidental air-gap or main-thread stalls during development.
 * - Implements [Configuration.Provider] lazily so WorkManager (whose components are all pinned
 *   strictly to `:offline_ai` in AndroidManifest.xml) always initializes with
 *   `setDefaultProcessName("$packageName:offline_ai")` even when `:offline_ai` is cold-started
 *   by JobScheduler (`SystemJobService`). Never eagerly touches WorkManager in `:ime` or main.
 */
class KeyboardWanderApplication : Application(), Configuration.Provider {

    override val workManagerConfiguration: Configuration
        get() {
            val proc = getProcessName()
            if (!proc.endsWith(":offline_ai")) {
                Log.e("KeyboardWanderApp", "Unexpected WorkManager init in process=$proc (expected :offline_ai)")
                if (proc.endsWith(":ime")) {
                    throw IllegalStateException("WorkManager is forbidden in air-gapped :ime process")
                }
            }
            return Configuration.Builder()
                .setDefaultProcessName("$packageName:offline_ai")
                .setMinimumLoggingLevel(Log.WARN)
                .build()
        }

    override fun onCreate() {
        super.onCreate()
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable && getProcessName().endsWith(":ime")) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            AppI18n.trimCacheExceptActive()
        }
    }
}
