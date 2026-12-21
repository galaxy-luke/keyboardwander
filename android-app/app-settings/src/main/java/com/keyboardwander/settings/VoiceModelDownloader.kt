package com.keyboardwander.settings

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.keyboardwander.coreffi.NativeCrypto
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.SettingsIntentExtras
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection

/**
 * HTTPS-only, SHA-512-verified offline voice model downloader.
 * Lives STRICTLY in :app-settings (NEVER in :ime / :core-ffi / :ipc-contract).
 *
 * Security invariants:
 *  - Official open-source HuggingFace k2-fsa / sherpa-onnx endpoints (MIT / Apache-2.0).
 *  - Rejects any non-HTTPS URL or HTTP redirect downgrade.
 *  - Computes streaming 512-bit SHA-512 over every downloaded file and aborts + wipes staging
 *    immediately if even 1 bit differs from the pinned digest.
 *  - Atomically promotes validated files into internal private storage (filesDir/models/<pack>).
 */
object VoiceModelDownloader {

    enum class Pack(
        val id: String,
        val displayName: String,
        val tierLabel: String,
        val approxMb: Int,
        val engineMode: Int,
        val licenseLabel: String,
        val advantageText: String,
        val destRelDir: String,
        val totalBytes: Long,
        val files: List<VerifiedFile>,
    ) {
        STREAMING_ZIPFORMER_ZH(
            id = "streaming_zh",
            displayName = "Streaming Zipformer 串流即時中文",
            tierLabel = "串流 · 逐字即時",
            approxMb = 25,
            engineMode = KeyboardWanderPrefs.VOICE_STREAMING_ZH,
            licenseLabel = "Apache-2.0 · 逐字串流超省電",
            advantageText = "優勢：真正邊講邊逐字出字、僅約 25 MB 超省 RAM 與電力（純中文）",
            destRelDir = OfflineModelRegistry.STREAMING_ZH_DIR_REL,
            totalBytes = 21_621_684L + 1_888_682L + 1_795_562L + 48_697L,
            files = listOf(
                VerifiedFile(
                    name = "encoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/main/encoder-epoch-99-avg-1.int8.onnx",
                    expectedBytes = 21_621_684L,
                    sha512Hex = "fa4badf3bb390977ea8cf2aa51902bf71e9e0285d2b2528428c26eae863a8ed7601bd0854a75deffb6574cd0449712fcb0aae3072b1b908ac30a4e497e604d50",
                ),
                VerifiedFile(
                    name = "decoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/main/decoder-epoch-99-avg-1.int8.onnx",
                    expectedBytes = 1_888_682L,
                    sha512Hex = "59a10b86ad1bb3b1af24f692c3f6c3d6d4e416190deb6aaf690f69bc3fb0a52aeff542d35a843a9763db57e05a2b2fcff6cac229b712ca6059d9995cc303b024",
                ),
                VerifiedFile(
                    name = "joiner-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/main/joiner-epoch-99-avg-1.int8.onnx",
                    expectedBytes = 1_795_562L,
                    sha512Hex = "59060fb1540c54e6f2f965f5c4a144e068f85b52ff4db28ef2a3fa000dfde86b9e3a0ec4ac2fb54b754f91ea50b6e7d1e82abb45163bf946d030ef16e6058611",
                ),
                VerifiedFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/main/tokens.txt",
                    expectedBytes = 48_697L,
                    sha512Hex = "14ff1bd0ec80f442c85d6de70f5676b6c229b2d4bc4298ea178209b3575c218fb5d03bfdee0150cf390406b6f3d08fbc25ee19543c08c3af628cd0fc91fc0ce2",
                ),
            ),
        ),
        ZIPFORMER_CTC_ZH(
            id = "zipformer_ctc",
            displayName = "Zipformer-CTC 極速中文",
            tierLabel = "第 1 階 · 極速中文",
            approxMb = 350,
            engineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            licenseLabel = "Apache-2.0 · 零幻覺極速",
            advantageText = "優勢：純中文準度極高、完全零幻覺、CPU 推論最快最省電",
            destRelDir = OfflineModelRegistry.ZIPFORMER_CTC_DIR_REL,
            totalBytes = 367_074_356L + 13_366L,
            files = listOf(
                VerifiedFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-zipformer-ctc-zh-int8-2025-07-03/resolve/main/model.int8.onnx",
                    expectedBytes = 367_074_356L,
                    sha512Hex = "87ea836a79be78b67e3873ab24ef9abfec71f5daad85fa3d8c3b1c5e30b2a4e3c58f418404f1a5fcd5ffd090d70470ede51e2d183e58b7ea9cd113e1acbc583d",
                ),
                VerifiedFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-zipformer-ctc-zh-int8-2025-07-03/resolve/main/tokens.txt",
                    expectedBytes = 13_366L,
                    sha512Hex = "b5edf75bccedecb7c52d03016ad830de7c9e911fce21e066b97d6063247c9ddc5632cf2bd9864927953811754b4968e9e82b35b0ee4c823547c76d03490db38d",
                ),
            ),
        ),
        WHISPER_SMALL_INT8(
            id = "whisper_small",
            displayName = "Whisper-small 標點多語",
            tierLabel = "第 2 階 · 標點多語",
            approxMb = 358,
            engineMode = KeyboardWanderPrefs.VOICE_WHISPER_SMALL,
            licenseLabel = "MIT 開源 · 自動標點",
            advantageText = "優勢：自動加標點符號、支援多國語言與口語斷句",
            destRelDir = OfflineModelRegistry.WHISPER_SMALL_DIR_REL,
            totalBytes = 112_442_483L + 262_226_114L + 816_730L,
            files = listOf(
                VerifiedFile(
                    name = "small-encoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-encoder.int8.onnx",
                    expectedBytes = 112_442_483L,
                    sha512Hex = "623a10548211011f534b913571e75647d5d364a561f6c1eae44a8ec85862d191b3b34a9db4dcb65419274c1272a7e3db435d7f7467030cf335752199d342e292",
                ),
                VerifiedFile(
                    name = "small-decoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-decoder.int8.onnx",
                    expectedBytes = 262_226_114L,
                    sha512Hex = "7eb77b94236f1c9e99f2595bbfda451d0724d418d7ea1547ed1834afaeed5ae940f79b5fbdf72e40088b0d2cff72cd64ed9d05b3d65495e3e415058a64136085",
                ),
                VerifiedFile(
                    name = "small-tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-tokens.txt",
                    expectedBytes = 816_730L,
                    sha512Hex = "45d974f47530631b42aa2bae0bd58369d8f6ab8cee5344f8baa8562581c6871cae32cb43e071f58396f9f80d7bf25bab67545e3f12db8a503a2465eaa654e38e",
                ),
            ),
        ),
        FIRERED_ASR2_CTC(
            id = "firered_ctc",
            displayName = "FireRedASR2-CTC 旗艦中英",
            tierLabel = "第 3 階 · 旗艦中英",
            approxMb = 740,
            engineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            licenseLabel = "Apache-2.0 · 旗艦高精度",
            advantageText = "優勢：中英夾雜與抗口音準度最強、工業級零幻覺",
            destRelDir = OfflineModelRegistry.FIRERED_CTC_DIR_REL,
            totalBytes = 775_861_420L + 79_172L,
            files = listOf(
                VerifiedFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25/resolve/main/model.int8.onnx",
                    expectedBytes = 775_861_420L,
                    sha512Hex = "3c53334476493476aa68158c2585b3208b2c7453ef39922e2a6eaebf24a34d0e8d46563472b7a30f14717c9c0ccfcb427a5aae7de982360d74d85fb63761ccc9",
                ),
                VerifiedFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25/resolve/main/tokens.txt",
                    expectedBytes = 79_172L,
                    sha512Hex = "539a8632e0f089242546b9621c5bec519ef33db37356255cc3cb2371aa53c4fbacb58a2d2d0b40e087f8938a291fc848eb78816f6eb72bdf017e81464e87a099",
                ),
            ),
        ),
    }

    data class VerifiedFile(
        val name: String,
        val url: String,
        val expectedBytes: Long,
        val sha512Hex: String,
        val mirrorUrls: List<String> = emptyList(),
        val blake3Hex512: String? = null,
    )

    internal fun resolveCandidateUrls(spec: VerifiedFile): List<String> =
        buildList {
            if (spec.url.isNotBlank()) add(spec.url.trim())
            spec.mirrorUrls.forEach { m ->
                val trimmed = m.trim()
                if (trimmed.isNotEmpty() && !contains(trimmed)) add(trimmed)
            }
        }

    internal fun isStrictHttpsUrl(url: String): Boolean =
        runCatching { URL(url).protocol.equals("https", ignoreCase = true) }.getOrDefault(false)

    data class ProgressSnapshot(
        val pack: Pack,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val statusLine: String,
    )

    interface Callback {
        fun onProgress(pack: Pack, downloadedBytes: Long, totalBytes: Long, statusLine: String)
        fun onSuccess(pack: Pack)
        fun onCancelled(pack: Pack)
        fun onError(pack: Pack, message: String)
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val inFlight = AtomicBoolean(false)
    private val downloadIdGen = AtomicLong(0L)
    private val listenerLock = Any()
    @Volatile private var activeDownloadId: Long = 0L
    @Volatile private var activeCancelFlag: AtomicBoolean? = null
    @Volatile private var activeConnection: HttpsURLConnection? = null
    @Volatile private var activeDownloadThread: Thread? = null
    @Volatile private var activePack: Pack? = null
    @Volatile private var activeCallback: Callback? = null
    @Volatile private var latestProgress: ProgressSnapshot? = null
    @Volatile private var notifyProgressInShade: Boolean = false
    @Volatile private var lastNotifUpdateMs: Long = 0L

    private const val NOTIF_CHANNEL_ID = "fk_model_download"
    private const val NOTIF_ID = 4201

    fun isDownloading(): Boolean = inFlight.get()
    fun isCancelling(): Boolean = inFlight.get() && (activeCancelFlag?.get() == true)
    fun activeDownloadPack(): Pack? = if (inFlight.get()) activePack else null
    fun currentProgress(): ProgressSnapshot? = if (inFlight.get()) latestProgress else null

    fun setListener(callback: Callback?) {
        val snap: ProgressSnapshot?
        synchronized(listenerLock) {
            activeCallback = callback
            snap = if (inFlight.get()) latestProgress else null
        }
        if (callback != null && snap != null) {
            callback.onProgress(snap.pack, snap.downloadedBytes, snap.totalBytes, snap.statusLine)
        }
    }

    fun clearListener(callback: Callback) {
        synchronized(listenerLock) {
            if (activeCallback === callback) {
                activeCallback = null
            }
        }
    }

    private fun emitProgress(
        appCtx: Context,
        pack: Pack,
        downloadedBytes: Long,
        totalBytes: Long,
        statusLine: String,
    ) {
        val snap = ProgressSnapshot(pack, downloadedBytes, totalBytes, statusLine)
        val cb: Callback?
        synchronized(listenerLock) {
            latestProgress = snap
            cb = activeCallback
        }
        cb?.onProgress(pack, downloadedBytes, totalBytes, statusLine)
        if (notifyProgressInShade) {
            val now = System.currentTimeMillis()
            if (now - lastNotifUpdateMs >= 450L || downloadedBytes == 0L || downloadedBytes >= totalBytes) {
                lastNotifUpdateMs = now
                postProgressNotification(appCtx, pack, downloadedBytes, totalBytes, statusLine)
            }
        }
    }

    private fun ensureNotifChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(NOTIF_CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                NOTIF_CHANNEL_ID,
                "離線模型下載進度",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "於背景下載離線語音模型包時顯示即時進度"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun canPostNotifications(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun buildSettingsPendingIntent(ctx: Context): PendingIntent {
        val intent = Intent().apply {
            setClassName(ctx.packageName, "com.keyboardwander.settings.SettingsActivity")
            putExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            ctx,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun postProgressNotification(
        ctx: Context,
        pack: Pack,
        downloadedBytes: Long,
        totalBytes: Long,
        statusLine: String,
    ) {
        if (!canPostNotifications(ctx)) return
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            ensureNotifChannel(nm)
            val pct = if (totalBytes > 0L) ((downloadedBytes * 1000L) / totalBytes).toInt().coerceIn(0, 1000) else 0
            val doneMb = downloadedBytes / (1024.0 * 1024.0)
            val totMb = totalBytes / (1024.0 * 1024.0)
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(ctx, NOTIF_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(ctx)
            }
            val notif = builder
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("正在下載 ${pack.displayName} (${pct / 10}%)")
                .setContentText("%s · %.1f / %.1f MB".format(statusLine, doneMb, totMb))
                .setProgress(1000, pct, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(buildSettingsPendingIntent(ctx))
                .build()
            nm.notify(NOTIF_ID, notif)
        }
    }

    private fun postTerminalNotification(ctx: Context, title: String, text: String, cancelInstead: Boolean = false) {
        if (!notifyProgressInShade) return
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (cancelInstead || !canPostNotifications(ctx)) {
                nm.cancel(NOTIF_ID)
                return
            }
            ensureNotifChannel(nm)
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(ctx, NOTIF_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(ctx)
            }
            val notif = builder
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setOngoing(false)
                .setContentIntent(buildSettingsPendingIntent(ctx))
                .build()
            nm.notify(NOTIF_ID, notif)
        }
    }

    fun cancelActiveDownload() {
        val conn: HttpsURLConnection?
        val thread: Thread?
        synchronized(listenerLock) {
            activeCancelFlag?.set(true)
            conn = activeConnection
            thread = activeDownloadThread
        }
        // Always disconnect off the calling thread so NetworkOnMainThreadException never swallows cancellation.
        if (conn != null) {
            Thread({ runCatching { conn.disconnect() } }, "fk-dl-abort").apply { isDaemon = true }.start()
        }
        thread?.interrupt()
    }

    private fun finishDownload(myId: Long): Callback? = synchronized(listenerLock) {
        if (activeDownloadId != myId) return@synchronized null
        val cb = activeCallback
        activeDownloadId = 0L
        activeCancelFlag = null
        activeConnection = null
        activeDownloadThread = null
        activePack = null
        latestProgress = null
        notifyProgressInShade = false
        activeCallback = null
        inFlight.set(false)
        cb
    }

    private fun isValidPackDir(pack: Pack, dir: File): Boolean = when (pack) {
        Pack.STREAMING_ZIPFORMER_ZH -> OfflineModelRegistry.isValidStreamingZhDir(dir)
        Pack.ZIPFORMER_CTC_ZH -> OfflineModelRegistry.isValidZipformerCtcDir(dir)
        Pack.WHISPER_SMALL_INT8 -> OfflineModelRegistry.isValidWhisperSmallDir(dir)
        Pack.FIRERED_ASR2_CTC -> OfflineModelRegistry.isValidFireRedCtcDir(dir)
    }

    fun deletePack(context: Context, pack: Pack): Boolean {
        val internalDir = File(context.filesDir, pack.destRelDir)
        val extDir = context.getExternalFilesDir(null)?.let { File(it, pack.destRelDir) }
        var ok = true
        if (internalDir.exists()) ok = internalDir.deleteRecursively() && ok
        if (extDir != null && extDir.exists()) ok = extDir.deleteRecursively() && ok
        OfflineModelRegistry.invalidateCache()
        return ok
    }

    fun startDownload(
        context: Context,
        pack: Pack,
        notifyBackgroundProgress: Boolean = true,
        callback: Callback,
    ): Boolean {
        if (!inFlight.compareAndSet(false, true)) return false
        val myId = downloadIdGen.incrementAndGet()
        val myCancel = AtomicBoolean(false)
        synchronized(listenerLock) {
            activeDownloadId = myId
            activeCancelFlag = myCancel
            activeConnection = null
            activeDownloadThread = null
            activePack = pack
            notifyProgressInShade = notifyBackgroundProgress
            lastNotifUpdateMs = 0L
            activeCallback = callback
            latestProgress = ProgressSnapshot(pack, 0L, pack.totalBytes, "正在建立 HTTPS 加密連線…")
        }
        val appCtx = context.applicationContext

        executor.execute {
            synchronized(listenerLock) {
                if (activeDownloadId == myId) {
                    activeDownloadThread = Thread.currentThread()
                }
            }
            val stagingDir = File(appCtx.filesDir, "models/.staging_${pack.id}_${System.nanoTime()}")
            try {
                appCtx.filesDir.mkdirs()
                OfflineModelRegistry.purgeLegacyVoiceModels(appCtx)
                OfflineModelRegistry.purgeOrphanedStagingDirs(appCtx)
                val neededBytes = pack.totalBytes + 64L * 1024L * 1024L
                if (appCtx.filesDir.usableSpace < neededBytes) {
                    val needMb = (neededBytes + 1024L * 1024L - 1L) / (1024L * 1024L)
                    throw IllegalStateException("儲存空間不足（此語音包至少需要約 $needMb MB 可用空間）")
                }
                if (!stagingDir.mkdirs()) {
                    throw IllegalStateException("無法建立暫存目錄")
                }
                var cumulativeBytes = 0L
                val totalBytes = pack.totalBytes
                var lastReportMs = 0L

                pack.files.forEachIndexed { idx, spec ->
                    if (myCancel.get()) throw CancelledException()
                    emitProgress(
                        appCtx,
                        pack,
                        cumulativeBytes,
                        totalBytes,
                        "HTTPS 下載中 (${idx + 1}/${pack.files.size})：${spec.name}",
                    )
                    val target = File(stagingDir, spec.name)
                    val gotBytes = downloadWithRetryAndVerifySha512(
                        myId = myId,
                        spec = spec,
                        destFile = target,
                        cancelFlag = myCancel,
                        onStatus = { msg, fileRead ->
                            emitProgress(
                                appCtx,
                                pack,
                                (cumulativeBytes + fileRead).coerceAtMost(totalBytes),
                                totalBytes,
                                msg,
                            )
                        },
                    ) { fileRead ->
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 160L) {
                            lastReportMs = now
                            emitProgress(
                                appCtx,
                                pack,
                                (cumulativeBytes + fileRead).coerceAtMost(totalBytes),
                                totalBytes,
                                "HTTPS 下載中 (${idx + 1}/${pack.files.size})：${spec.name}",
                            )
                        }
                    }
                    cumulativeBytes += gotBytes
                }

                if (myCancel.get()) throw CancelledException()
                if (!isValidPackDir(pack, stagingDir)) {
                    throw IllegalStateException("模型暫存檔案完整性檢查未通過")
                }
                emitProgress(appCtx, pack, totalBytes, totalBytes, "SHA-512 全檔通過，正在安全寫入本機…")

                val finalDir = File(appCtx.filesDir, pack.destRelDir)
                val backupDir = File(appCtx.filesDir, "${pack.destRelDir}.old_${System.nanoTime()}")
                finalDir.parentFile?.mkdirs()
                val hadOld = finalDir.exists()
                val movedToBackup = hadOld && finalDir.renameTo(backupDir)
                if (hadOld && !movedToBackup) {
                    finalDir.deleteRecursively()
                }
                try {
                    if (!stagingDir.renameTo(finalDir)) {
                        // Fallback copy if rename across dirs fails
                        finalDir.mkdirs()
                        stagingDir.listFiles().orEmpty().forEach { f ->
                            f.copyTo(File(finalDir, f.name), overwrite = true)
                        }
                        stagingDir.deleteRecursively()
                    }
                    if (!isValidPackDir(pack, finalDir)) {
                        finalDir.deleteRecursively()
                        throw IllegalStateException("模型檔案完整性檢查未通過")
                    }
                    if (backupDir.exists()) backupDir.deleteRecursively()
                    OfflineModelRegistry.invalidateCache()
                } catch (e: Exception) {
                    if (movedToBackup && backupDir.exists() && !finalDir.exists()) {
                        backupDir.renameTo(finalDir)
                    }
                    throw e
                }
                postTerminalNotification(
                    appCtx,
                    "${pack.displayName} 下載完成",
                    "已通過 SHA-512 雜湊驗證，可隨時離線語音輸入。",
                )
                val cb = finishDownload(myId)
                cb?.onSuccess(pack)
            } catch (_: CancelledException) {
                stagingDir.deleteRecursively()
                postTerminalNotification(appCtx, "", "", cancelInstead = true)
                val cb = finishDownload(myId)
                cb?.onCancelled(pack)
            } catch (e: Exception) {
                stagingDir.deleteRecursively()
                val msg = e.message ?: "下載失敗，請確認網路連線"
                postTerminalNotification(appCtx, "${pack.displayName} 下載中止", msg)
                val cb = finishDownload(myId)
                cb?.onError(pack, msg)
            } finally {
                // Clear interrupted status left by cancelActiveDownload() before executor reuses this thread.
                Thread.interrupted()
                finishDownload(myId)
            }
        }
        return true
    }

    private class CancelledException : Exception()

    private fun downloadWithRetryAndVerifySha512(
        myId: Long,
        spec: VerifiedFile,
        destFile: File,
        cancelFlag: AtomicBoolean,
        onStatus: (String, Long) -> Unit,
        onBytesRead: (Long) -> Unit,
    ): Long {
        val candidates = resolveCandidateUrls(spec)
        if (candidates.isEmpty()) {
            throw IllegalStateException("缺少可用的模型下載來源")
        }
        val maxAttemptsPerSource = if (candidates.size == 1) 3 else 2
        var lastErr: Exception? = null
        var previousUrl: String? = null
        for ((srcIdx, candidateUrl) in candidates.withIndex()) {
            if (!isStrictHttpsUrl(candidateUrl)) {
                lastErr = SecurityException("拒絕非 HTTPS 不安全連線：$candidateUrl")
                continue
            }
            if (previousUrl != null && previousUrl != candidateUrl && destFile.exists()) {
                // Never concatenate partial bytes across different origins/mirrors.
                destFile.delete()
            }
            previousUrl = candidateUrl
            for (attempt in 1..maxAttemptsPerSource) {
                if (cancelFlag.get()) throw CancelledException()
                try {
                    if (srcIdx > 0 && attempt == 1) {
                        onStatus("主來源暫時無法連線，切換鏡像備援：${spec.name}", 0L)
                    } else if (attempt > 1) {
                        val existing = if (destFile.isFile) destFile.length() else 0L
                        onStatus("網路波動，自動續傳重試 ($attempt/$maxAttemptsPerSource)：${spec.name}", existing)
                        try {
                            Thread.sleep(900L * attempt)
                        } catch (_: InterruptedException) {
                            if (cancelFlag.get()) throw CancelledException()
                            throw IOException("下載重試中斷")
                        }
                    }
                    val totalBytes = downloadSingleAttemptResumable(
                        myId = myId,
                        spec = spec,
                        initialUrl = candidateUrl,
                        destFile = destFile,
                        cancelFlag = cancelFlag,
                        onBytesRead = onBytesRead,
                    )
                    onStatus("正在校驗 512-bit SHA-512：${spec.name}", totalBytes)
                    verifyFileSha512(destFile, spec.sha512Hex)
                    val expectedBlake3 = spec.blake3Hex512
                    if (!expectedBlake3.isNullOrBlank()) {
                        onStatus("正在校驗 512-bit BLAKE3：${spec.name}", totalBytes)
                        verifyFileBlake3(destFile, expectedBlake3)
                    }
                    return totalBytes
                } catch (ce: CancelledException) {
                    throw ce
                } catch (se: SecurityException) {
                    destFile.delete()
                    throw se
                } catch (e: Exception) {
                    if (cancelFlag.get()) throw CancelledException()
                    lastErr = e
                }
            }
        }
        destFile.delete()
        throw lastErr ?: IllegalStateException("下載失敗，請確認網路連線")
    }

    private fun downloadSingleAttemptResumable(
        myId: Long,
        spec: VerifiedFile,
        initialUrl: String,
        destFile: File,
        cancelFlag: AtomicBoolean,
        onBytesRead: (Long) -> Unit,
    ): Long {
        var existingBytes = if (destFile.isFile) destFile.length() else 0L
        if (existingBytes > spec.expectedBytes) {
            destFile.delete()
            existingBytes = 0L
        }
        if (existingBytes == spec.expectedBytes && spec.expectedBytes > 0L) {
            return existingBytes
        }

        var currentUrl = initialUrl
        var conn: HttpsURLConnection? = null
        try {
            var redirects = 0
            var appendMode = false
            while (true) {
                if (cancelFlag.get()) throw CancelledException()
                val u = URL(currentUrl)
                if (!u.protocol.equals("https", ignoreCase = true)) {
                    throw SecurityException("拒絕非 HTTPS 不安全連線：$currentUrl")
                }
                val c = (u.openConnection() as? HttpsURLConnection)
                    ?: throw SecurityException("無法建立 HTTPS 加密連線")
                c.instanceFollowRedirects = false
                c.connectTimeout = 25_000
                c.readTimeout = 45_000
                c.setRequestProperty("User-Agent", "Keyboard-Wander-OfflineInstaller/1.0")
                if (existingBytes > 0L) {
                    c.setRequestProperty("Range", "bytes=$existingBytes-")
                }
                synchronized(listenerLock) {
                    if (activeDownloadId == myId) activeConnection = c
                }
                c.connect()
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location")
                        ?: throw IllegalStateException("伺服器重導向缺少目標位址")
                    c.disconnect()
                    if (++redirects > 6) throw IllegalStateException("重導向次數過多")
                    val resolved = URL(u, loc).toString()
                    if (!resolved.startsWith("https://", ignoreCase = true)) {
                        throw SecurityException("拒絕降級為非 HTTPS 連線")
                    }
                    currentUrl = resolved
                    continue
                }
                if (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L) {
                    val contentRange = c.getHeaderField("Content-Range")?.trim().orEmpty()
                    if (!contentRange.startsWith("bytes $existingBytes-")) {
                        c.disconnect()
                        destFile.delete()
                        throw IOException("伺服器續傳範圍異常 ($contentRange)，將重新下載")
                    }
                    appendMode = true
                    conn = c
                    break
                }
                if (code == HttpURLConnection.HTTP_OK) {
                    appendMode = false
                    existingBytes = 0L
                    conn = c
                    break
                }
                if (code == 416 && existingBytes > 0L) {
                    c.disconnect()
                    destFile.delete()
                    throw IOException("伺服器續傳位置超出範圍 (HTTP 416)，將重新下載")
                }
                c.disconnect()
                throw IllegalStateException("伺服器回應異常 (HTTP $code)")
            }

            val buf = ByteArray(64 * 1024)
            var totalRead = if (appendMode) existingBytes else 0L
            conn!!.inputStream.use { input ->
                FileOutputStream(destFile, appendMode).use { out ->
                    while (true) {
                        if (cancelFlag.get()) throw CancelledException()
                        val n = input.read(buf)
                        if (n <= 0) break
                        totalRead += n
                        if (spec.expectedBytes > 0L && totalRead > spec.expectedBytes) {
                            throw SecurityException("下載檔案大小超出預期，已中止並刪除！")
                        }
                        out.write(buf, 0, n)
                        onBytesRead(totalRead)
                    }
                    out.flush()
                    out.fd.sync()
                }
            }
            if (spec.expectedBytes > 0L && totalRead < spec.expectedBytes) {
                throw IOException("連線提前中斷（$totalRead/${spec.expectedBytes} bytes），自動續傳中…")
            }
            return totalRead
        } finally {
            synchronized(listenerLock) {
                if (activeDownloadId == myId && activeConnection === conn) {
                    activeConnection = null
                }
            }
            conn?.disconnect()
        }
    }

    private fun verifyFileSha512(file: File, expectedSha512Hex: String) {
        val digest = MessageDigest.getInstance("SHA-512")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actualHex.equals(expectedSha512Hex, ignoreCase = true)) {
            file.delete()
            throw SecurityException("SHA-512 雜湊校驗失敗（檔案可能已損毀或遭竄改），已中止並刪除！")
        }
    }

    private fun verifyFileBlake3(file: File, expectedBlake3Hex512: String) {
        val actualHex = NativeCrypto.blake3File512(file.absolutePath)
            ?: run {
                file.delete()
                throw SecurityException("BLAKE3 雜湊計算失敗，已中止並刪除！")
            }
        if (!actualHex.equals(expectedBlake3Hex512, ignoreCase = true)) {
            file.delete()
            throw SecurityException("BLAKE3 雜湊校驗失敗（檔案可能已損毀或遭竄改），已中止並刪除！")
        }
    }
}
