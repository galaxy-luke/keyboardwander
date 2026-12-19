package com.keyboardwander.offlineai

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager

/**
 * Zero-flicker 1px translucent trampoline Activity in :offline_ai.
 * Uses startService() (NOT startForegroundService()) while TOP so if the session was cancelled
 * or FGS promotion is rejected, Android never kills :offline_ai with ForegroundServiceDidNotStartInTimeException.
 */
class VoiceTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.apply {
            addFlags(
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            )
            setLayout(1, 1)
        }
        val nonce = intent.getLongExtra(OfflineVoiceService.EXTRA_NONCE, 0L)
        if (nonce > 0L) {
            val svcIntent = Intent(this, OfflineVoiceService::class.java).apply {
                action = OfflineVoiceService.ACTION_START_FGS_FROM_TRAMPOLINE
                putExtra(OfflineVoiceService.EXTRA_NONCE, nonce)
            }
            runCatching { startService(svcIntent) }
        }
        // Keep the 1px translucent Activity TOP briefly so startService()/onStartCommand() completes
        // microphone FGS promotion on Android 14-16 before this Activity exits.
        window?.decorView?.postDelayed({
            if (!isFinishing) {
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }, 80L)
    }
}
