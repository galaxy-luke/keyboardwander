package com.keyboardwander.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode

/**
 * Multi-process Application shell.
 * Enables debug-only StrictMode (network-on-main-thread detection) in :ime to catch any
 * accidental air-gap or main-thread stalls during development.
 */
class KeyboardWanderApplication : Application() {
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
}
