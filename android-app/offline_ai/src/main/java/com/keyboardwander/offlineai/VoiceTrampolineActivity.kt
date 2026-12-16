package com.keyboardwander.offlineai

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Zero-flicker 1px translucent trampoline Activity in :offline_ai.
 * Uses startService() (NOT startForegroundService()) while TOP so if the session was cancelled
 * or FGS promotion is rejected, Android never kills :offline_ai with ForegroundServiceDidNotStartInTimeException.
 */
class VoiceTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val nonce = intent.getLongExtra(OfflineVoiceService.EXTRA_NONCE, 0L)
        if (nonce > 0L) {
            val svcIntent = Intent(this, OfflineVoiceService::class.java).apply {
                action = OfflineVoiceService.ACTION_START_FGS_FROM_TRAMPOLINE
                putExtra(OfflineVoiceService.EXTRA_NONCE, nonce)
            }
            runCatching { startService(svcIntent) }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
