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
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.SettingsIntentExtras
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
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
        val licenseLabel: String,
        val destRelDir: String,
        val totalBytes: Long,
        val files: List<VerifiedFile>,
    ) {
        WHISPER_BASE_INT8(
            id = "whisper",
            displayName = "Whisper-base int8",
            licenseLabel = "MIT 開源 · 高精準標點",
            destRelDir = OfflineModelRegistry.WHISPER_DIR_REL,
            totalBytes = 29_120_534L + 130_672_026L + 816_730L,
            files = listOf(
                VerifiedFile(
                    name = "base-encoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-encoder.int8.onnx",
                    expectedBytes = 29_120_534L,
                    sha512Hex = "61bdd20b2d8550055a90ec5beb4ee9b13b1359fb67251a469a8f01c9903424f8f306d650aedf16f665911d57285e54c098666acff79cfcda1d847e1f5679a390",
                ),
                VerifiedFile(
                    name = "base-decoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-decoder.int8.onnx",
                    expectedBytes = 130_672_026L,
                    sha512Hex = "d922ffd3b35c5e8aebd9a1e6b09bed711d38d144ea0f573f70d8041323453b3c5216ed36d1761af388b4940c2e231708af3439e2240363c882525d79bc534744",
                ),
                VerifiedFile(
                    name = "base-tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-tokens.txt",
                    expectedBytes = 816_730L,
                    sha512Hex = "45d974f47530631b42aa2bae0bd58369d8f6ab8cee5344f8baa8562581c6871cae32cb43e071f58396f9f80d7bf25bab67545e3f12db8a503a2465eaa654e38e",
                ),
            ),
        ),
        ZIPFORMER_SMALL_ZH_EN(
            id = "zipformer",
            displayName = "Zipformer-small 流式語音",
            licenseLabel = "Apache-2.0 · 極速即時跳字",
            destRelDir = OfflineModelRegistry.ZIPFORMER_DIR_REL,
            totalBytes = 181_895_032L + 13_876_452L + 3_228_404L + 56_317L,
            files = listOf(
                VerifiedFile(
                    name = "encoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/resolve/main/encoder-epoch-99-avg-1.int8.onnx",
                    expectedBytes = 181_895_032L,
                    sha512Hex = "caafc21c55b685fd1a768df02c9ef0a516f08b3c1312d39c4c22a012f6302b4af217aed0df09493c3da0f82cc682af1bd0ea8e8e304fa7912c0ebd539df66218",
                ),
                VerifiedFile(
                    name = "decoder-epoch-99-avg-1.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/resolve/main/decoder-epoch-99-avg-1.onnx",
                    expectedBytes = 13_876_452L,
                    sha512Hex = "1c3bdabf8c744cab73997564d5128381cc7c568d74737b8e2e759aa959b4a4f85d067f1c212a8572e515ff5d899c6e4a69c1ce34fe4d50383db31108af72970a",
                ),
                VerifiedFile(
                    name = "joiner-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/resolve/main/joiner-epoch-99-avg-1.int8.onnx",
                    expectedBytes = 3_228_404L,
                    sha512Hex = "bca9eecf4767f6005f5ee9b2e1bd555f06d88fc21459d25628e8673ba28185bbae20c4b7abb8108113eb595eeeed049c1b18e4b704f094cf6e5f5a0b6d41033b",
                ),
                VerifiedFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/resolve/main/tokens.txt",
                    expectedBytes = 56_317L,
                    sha512Hex = "1194747261882c53c53a66043fb193fa6ff88a6557027881d36a719e5e569b17c90bfb2a6b18ded35b6a80715ec26ea251643150923dbd7e32c95d0170970f7b",
                ),
            ),
        ),
    }

    data class VerifiedFile(
        val name: String,
        val url: String,
        val expectedBytes: Long,
        val sha512Hex: String,
    )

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
    private val cancelFlag = AtomicBoolean(false)
    private val listenerLock = Any()
    @Volatile private var activePack: Pack? = null
    @Volatile private var activeCallback: Callback? = null
    @Volatile private var latestProgress: ProgressSnapshot? = null
    @Volatile private var notifyProgressInShade: Boolean = false
    @Volatile private var lastNotifUpdateMs: Long = 0L

    private const val NOTIF_CHANNEL_ID = "fk_model_download"
    private const val NOTIF_ID = 4201

    fun isDownloading(): Boolean = inFlight.get()
    fun isCancelling(): Boolean = inFlight.get() && cancelFlag.get()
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
        cancelFlag.set(true)
    }

    fun deletePack(context: Context, pack: Pack): Boolean {
        val internalDir = File(context.filesDir, pack.destRelDir)
        val extDir = context.getExternalFilesDir(null)?.let { File(it, pack.destRelDir) }
        var ok = true
        if (internalDir.exists()) ok = internalDir.deleteRecursively() && ok
        if (extDir != null && extDir.exists()) ok = extDir.deleteRecursively() && ok
        return ok
    }

    fun startDownload(
        context: Context,
        pack: Pack,
        notifyBackgroundProgress: Boolean = true,
        callback: Callback,
    ): Boolean {
        if (!inFlight.compareAndSet(false, true)) return false
        cancelFlag.set(false)
        activePack = pack
        notifyProgressInShade = notifyBackgroundProgress
        lastNotifUpdateMs = 0L
        synchronized(listenerLock) {
            activeCallback = callback
            latestProgress = ProgressSnapshot(pack, 0L, pack.totalBytes, "正在建立 HTTPS 加密連線…")
        }
        val appCtx = context.applicationContext

        executor.execute {
            val stagingDir = File(appCtx.filesDir, "models/.staging_${pack.id}_${System.nanoTime()}")
            try {
                if (!stagingDir.mkdirs()) {
                    throw IllegalStateException("無法建立暫存目錄")
                }
                var cumulativeBytes = 0L
                val totalBytes = pack.totalBytes
                var lastReportMs = 0L

                pack.files.forEachIndexed { idx, spec ->
                    if (cancelFlag.get()) throw CancelledException()
                    emitProgress(
                        appCtx,
                        pack,
                        cumulativeBytes,
                        totalBytes,
                        "HTTPS 下載中 (${idx + 1}/${pack.files.size})：${spec.name}",
                    )
                    val target = File(stagingDir, spec.name)
                    val gotBytes = downloadWithRetryAndVerifySha512(
                        spec = spec,
                        destFile = target,
                        cancelFlag = cancelFlag,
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

                if (cancelFlag.get()) throw CancelledException()
                emitProgress(appCtx, pack, totalBytes, totalBytes, "SHA-512 全檔通過，正在安全寫入本機…")

                val finalDir = File(appCtx.filesDir, pack.destRelDir)
                val backupDir = File(appCtx.filesDir, "${pack.destRelDir}.old_${System.nanoTime()}")
                finalDir.parentFile?.mkdirs()
                val hadOld = finalDir.exists()
                if (hadOld && !finalDir.renameTo(backupDir)) {
                    finalDir.deleteRecursively()
                }
                if (!stagingDir.renameTo(finalDir)) {
                    // Fallback copy if rename across dirs fails
                    finalDir.mkdirs()
                    stagingDir.listFiles().orEmpty().forEach { f ->
                        f.copyTo(File(finalDir, f.name), overwrite = true)
                    }
                    stagingDir.deleteRecursively()
                }
                if (backupDir.exists()) backupDir.deleteRecursively()

                val verified = when (pack) {
                    Pack.WHISPER_BASE_INT8 -> OfflineModelRegistry.isValidWhisperDir(finalDir)
                    Pack.ZIPFORMER_SMALL_ZH_EN -> OfflineModelRegistry.isValidZipformerDir(finalDir)
                }
                if (!verified) {
                    finalDir.deleteRecursively()
                    throw IllegalStateException("模型檔案完整性檢查未通過")
                }
                postTerminalNotification(
                    appCtx,
                    "${pack.displayName} 下載完成",
                    "已通過 SHA-512 雜湊驗證，可隨時離線語音輸入。",
                )
                val cb: Callback?
                synchronized(listenerLock) {
                    activePack = null
                    latestProgress = null
                    notifyProgressInShade = false
                    inFlight.set(false)
                    cb = activeCallback
                    activeCallback = null
                }
                cb?.onSuccess(pack)
            } catch (_: CancelledException) {
                stagingDir.deleteRecursively()
                postTerminalNotification(appCtx, "", "", cancelInstead = true)
                val cb: Callback?
                synchronized(listenerLock) {
                    activePack = null
                    latestProgress = null
                    notifyProgressInShade = false
                    inFlight.set(false)
                    cb = activeCallback
                    activeCallback = null
                }
                cb?.onCancelled(pack)
            } catch (e: Exception) {
                stagingDir.deleteRecursively()
                val msg = e.message ?: "下載失敗，請確認網路連線"
                postTerminalNotification(appCtx, "${pack.displayName} 下載中止", msg)
                val cb: Callback?
                synchronized(listenerLock) {
                    activePack = null
                    latestProgress = null
                    notifyProgressInShade = false
                    inFlight.set(false)
                    cb = activeCallback
                    activeCallback = null
                }
                cb?.onError(pack, msg)
            } finally {
                if (inFlight.get()) {
                    synchronized(listenerLock) {
                        activePack = null
                        latestProgress = null
                        notifyProgressInShade = false
                        inFlight.set(false)
                        activeCallback = null
                    }
                }
            }
        }
        return true
    }

    private class CancelledException : Exception()

    private fun downloadWithRetryAndVerifySha512(
        spec: VerifiedFile,
        destFile: File,
        cancelFlag: AtomicBoolean,
        onStatus: (String, Long) -> Unit,
        onBytesRead: (Long) -> Unit,
    ): Long {
        val maxAttempts = 3
        var lastErr: Exception? = null
        for (attempt in 1..maxAttempts) {
            if (cancelFlag.get()) throw CancelledException()
            try {
                if (attempt > 1) {
                    val existing = if (destFile.isFile) destFile.length() else 0L
                    onStatus("網路波動，自動續傳重試 ($attempt/$maxAttempts)：${spec.name}", existing)
                    Thread.sleep(900L * attempt)
                }
                val totalBytes = downloadSingleAttemptResumable(spec, destFile, cancelFlag, onBytesRead)
                onStatus("正在校驗 512-bit SHA-512：${spec.name}", totalBytes)
                verifyFileSha512(destFile, spec.sha512Hex)
                return totalBytes
            } catch (ce: CancelledException) {
                throw ce
            } catch (se: SecurityException) {
                destFile.delete()
                throw se
            } catch (e: Exception) {
                lastErr = e
                if (attempt == maxAttempts) break
            }
        }
        destFile.delete()
        throw lastErr ?: IllegalStateException("下載失敗，請確認網路連線")
    }

    private fun downloadSingleAttemptResumable(
        spec: VerifiedFile,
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

        var currentUrl = spec.url
        var conn: HttpsURLConnection? = null
        try {
            var redirects = 0
            var appendMode = false
            while (true) {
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
                        out.write(buf, 0, n)
                        totalRead += n
                        onBytesRead(totalRead)
                    }
                    out.flush()
                    out.fd.sync()
                }
            }
            return totalRead
        } finally {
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
}
