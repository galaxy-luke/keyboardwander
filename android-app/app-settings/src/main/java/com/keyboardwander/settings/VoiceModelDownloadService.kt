package com.keyboardwander.settings

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Main-process foreground service (dataSync) keeping opt-in offline voice model downloads alive
 * while the user leaves SettingsActivity.
 *
 * Strictly confined to :app-settings (Main App process). Never runs in :ime or :offline_ai so
 * WorkManager remains pinned to :offline_ai and Gate 4A/4B/4C1 stay clean.
 */
class VoiceModelDownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val packId = intent?.getStringExtra(EXTRA_PACK_ID)
        val pack = VoiceModelDownloader.Pack.entries.firstOrNull { it.id == packId }
            ?: VoiceModelDownloader.activeDownloadPack()
            ?: VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH

        // Always promote to foreground promptly on API 26+ before stopping so Android never throws
        // ForegroundServiceDidNotStartInTimeException when a short download races ahead of onStartCommand.
        val notification = VoiceModelDownloader.buildForegroundNotification(this, pack)
        val promoted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    VoiceModelDownloader.NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(VoiceModelDownloader.NOTIF_ID, notification)
            }
            true
        }.getOrDefault(false)

        if (!promoted || intent?.action == ACTION_STOP || !VoiceModelDownloader.isDownloading()) {
            stopForegroundSafe()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        VoiceModelDownloader.notifyForegroundFallback()
        stopForegroundSafe()
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopForegroundSafe()
        super.onDestroy()
    }

    private fun stopForegroundSafe() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    companion object {
        const val ACTION_START = "com.keyboardwander.settings.action.VOICE_DOWNLOAD_START"
        const val ACTION_STOP = "com.keyboardwander.settings.action.VOICE_DOWNLOAD_STOP"
        const val EXTRA_PACK_ID = "pack_id"

        fun startForDownload(context: Context, pack: VoiceModelDownloader.Pack): Boolean {
            val intent = Intent(context, VoiceModelDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PACK_ID, pack.id)
            }
            return runCatching {
                context.startForegroundService(intent)
                true
            }.getOrDefault(false)
        }

        fun stopIfRunning(context: Context) {
            runCatching {
                context.stopService(Intent(context, VoiceModelDownloadService::class.java))
            }
        }
    }
}
