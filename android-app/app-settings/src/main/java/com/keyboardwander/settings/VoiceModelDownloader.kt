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
import com.keyboardwander.ipc.AppI18n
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
        ZIPFORMER_CTC_ZH(
            id = "x_asr_zh_en",
            displayName = "X-ASR 中英主力",
            tierLabel = "中階 · 極速中英",
            approxMb = 168,
            engineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            licenseLabel = "Apache-2.0 · 零幻覺極速中英",
            advantageText = "優勢：中英混說準度極高、內建自動標點與英文大小寫、完全零幻覺、極速省電｜體積僅 ~168 MB，全機型優先推薦（預設）",
            destRelDir = OfflineModelRegistry.ZIPFORMER_CTC_DIR_REL,
            totalBytes = 161_744_450L + 11_309_084L + 2_581_422L + 58_806L,
            files = listOf(
                VerifiedFile(
                    name = "encoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03/resolve/main/encoder-epoch-99-avg-1.int8.onnx",
                    expectedBytes = 161_744_450L,
                    sha512Hex = "96c4f42fd7802907eb52349c08f77c827cc9717cd537e1f143ea27080832f4331e2f4a4bed63eba385bcfd30a1f5d4d4c0fa3aa74cd547c22596404cd7f147b6",
                    blake3Hex512 = "1bf908f85633819bf054fb2a62f466550ade3f5ac04824917f1e37d7f23d755eaf4d238931b512d5afd2e796c24aee095ba56bc785becc9f25802be9f6acee54",
                ),
                VerifiedFile(
                    name = "decoder-epoch-99-avg-1.onnx",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03/resolve/main/decoder-epoch-99-avg-1.onnx",
                    expectedBytes = 11_309_084L,
                    sha512Hex = "cf64d7b3514eca2c5ce9a4e84d05c9cb41922eb329d5e5791198ded8f8b939fb2a02ceefaec9f88a49e8b65adc616c69a1f5a7f61d0bb9aa6f79aa1373f9fb1d",
                    blake3Hex512 = "b6eabffb7f4b0b9ec1a980e00f8f38d908884c14c0b572dae2a9fac7c9a6bf0341ec06f7beb019685381344c9085db8d63045164f599cd79f123f8e58e1b3472",
                ),
                VerifiedFile(
                    name = "joiner-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03/resolve/main/joiner-epoch-99-avg-1.int8.onnx",
                    expectedBytes = 2_581_422L,
                    sha512Hex = "35899061e5aaae1f09731333fc2e04e411c03e18bfd336bc8a983263bd72624dc3027577ed28dd4e99129013bfde1208f42f10f730f94dfa74399a0cae6c2c24",
                    blake3Hex512 = "752eb85858dae28719366a3b3d7f9a36f55b7d367224fba04111e4544cf9ab9439fdfe486c131dda080f5957d8b2c8204817f2d986a30b90809ac7ba124c249e",
                ),
                VerifiedFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03/resolve/main/tokens.txt",
                    expectedBytes = 58_806L,
                    sha512Hex = "34477f7fdc0db246f09efb0d962f88bce797f451c12fe4b90117441768758edb580a8001bf7d492402b7e17973bd5707fd4af009c96fa0292b2adc38375d270e",
                    blake3Hex512 = "b9b29cc3cbc21971fe90651ea114b9fa1148171a8074b20bfcc7052b1e216685169d0701ee65a74f3790a416d90cec2b2fae54dc97ecab08f48b94e33f9bac87",
                ),
            ),
        ),
        FIRERED_ASR2_CTC(
            id = "qwen3_asr_06b",
            displayName = "Qwen3-ASR 旗艦多語",
            tierLabel = "旗艦 · 多語台語",
            approxMb = 941,
            engineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            licenseLabel = "Apache-2.0 · 旗艦 LLM 語音",
            advantageText = "優勢：支援中英混說、台語／粵語與多國口音、精準英文大小寫與數字格式｜建議 12 GB RAM 以上旗艦機安裝",
            destRelDir = OfflineModelRegistry.FIRERED_CTC_DIR_REL,
            totalBytes = 44_148_281L + 182_491_662L + 755_914_231L + 1_671_853L + 2_776_833L + 12_487L,
            files = listOf(
                VerifiedFile(
                    name = "conv_frontend.onnx",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/conv_frontend.onnx",
                    expectedBytes = 44_148_281L,
                    sha512Hex = "8f3149e298945a8aa8b2968c78888698a5aaa8f654c2171e3fd9f1cd2fc5819fccc5aa02227c01e9062af594d91b21fe6c246cd112af3c495b1e9a0620df65c6",
                    blake3Hex512 = "25d513614694bf2c4b68b1155a58e7a9a70b65fe2ecba5820d1e67c2ee9edb078422f83c0c89286febf21f751d68fe0eeb760271012ca78e8d6a56edc592df7b",
                ),
                VerifiedFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/encoder.int8.onnx",
                    expectedBytes = 182_491_662L,
                    sha512Hex = "7c3e56d42b7deb3023b7b9a1a30a26ece98ae589222e25a554ea6167837d4f28e900d89c6a8c68b5826880af07e96a2a09ef8cd2bc163f3d84fa3cb63210107f",
                    blake3Hex512 = "ac4e9a417c80e79bda1d74ac6b9f8f31ded88b1bc911c076f237989934e93c5f3fc62ee7d967f1a04cb6fc0733aade9bf5f6541ff7d20b3f1ff24d52684b7ad2",
                ),
                VerifiedFile(
                    name = "decoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/decoder.int8.onnx",
                    expectedBytes = 755_914_231L,
                    sha512Hex = "7d153766b9df9182970e9d26b97813b8d3c9779fc580ae497801252cbd5e8d534d7299321e0148e2d2bcbc0b7634ec32da22efca951b220d05f829528b61a9f0",
                    blake3Hex512 = "6539d11f8f63c779b278f8b5b9f48283e9902118b9eb3ed1ad78f78b4780ad8c69ab99f7f84516757ca206f3d900f924e9034e725841ba5a3f8520936c3a0123",
                ),
                VerifiedFile(
                    name = "tokenizer/merges.txt",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/tokenizer/merges.txt",
                    expectedBytes = 1_671_853L,
                    sha512Hex = "fbbe1cecbde7fd7547d19f6d4ef356cdfea2cdd776e4072d4f8168bf612a8e62b15e262d813fe0335d69ed7ac390c0c75f49c11eae903ebc8cfc98c86cc56f73",
                    blake3Hex512 = "d001c4a60d63753a91a47bc85f6469b3faf91d3c7ebf8531b0a88f465fbc63060e9f3930725701db1ce1c1e61376d9253eff15626dce5081e711568017ccea77",
                ),
                VerifiedFile(
                    name = "tokenizer/vocab.json",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/tokenizer/vocab.json",
                    expectedBytes = 2_776_833L,
                    sha512Hex = "6bde91e19d3a51bed58941265aa869021f38e1d9bbc5fb9939645f70f8c775ed881817b3c02e2ac8290c42c0ecb6a0f37a26b0d3407f702931dc4bf81ae3ad1e",
                    blake3Hex512 = "8837532945f70ff1bef751f8011ba713b2d119f4f58ff3765a6fb24001d6c5fe98ef7fa87a04d105e49bc5c8aaec2ec9e6ea98d3ca93bff1d2f8b2626b6e2410",
                ),
                VerifiedFile(
                    name = "tokenizer/tokenizer_config.json",
                    url = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/tokenizer/tokenizer_config.json",
                    expectedBytes = 12_487L,
                    sha512Hex = "05b01f459f9732b733129547f68077682a81e6d2c6fc3ff848e9f347eb60e4ae4f853afe81e5eb5d2e87ae26d023be7d0aa0593b773091badd5627ea0be75822",
                    blake3Hex512 = "ba9ba41152a34d092515b7a468ff8bcfea8fe8449e63b1bb1998657ebe5a8f89b70857a7fcb50201e606cc82f7e0a22b6765fa1f20503358670deabce3e86fd1",
                ),
            ),
        ),
        ;

        fun localizedDisplayName(): String = AppI18n.t("voice.pack.$id.name", displayName)
        fun localizedTierLabel(): String = AppI18n.t("voice.pack.$id.tier", tierLabel)
        fun localizedLicenseLabel(): String = AppI18n.t("voice.pack.$id.license", licenseLabel)
        fun localizedAdvantage(): String = AppI18n.t("voice.pack.$id.adv", advantageText)
        fun localizedShortTag(): String = when (this) {
            ZIPFORMER_CTC_ZH -> "X-ASR"
            FIRERED_ASR2_CTC -> "Qwen3-ASR"
        }
    }

    data class VerifiedFile(
        val name: String,
        val url: String,
        val expectedBytes: Long,
        val sha512Hex: String,
        val blake3Hex512: String,
        val mirrorUrls: List<String> = emptyList(),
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
    // Serializes startDownload mutual exclusion between VoiceModelDownloader and TinyAsrPackDownloader.
    internal val downloadStartGuard = Any()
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
    internal const val NOTIF_ID = 4201
    private const val TERMINAL_NOTIF_ID = 4202
    private const val RESUME_SCHEMA_VERSION = 1
    private const val RESUME_MAX_FUTURE_SKEW_MS = 24L * 60L * 60L * 1000L

    internal fun stagingDirForPack(filesDir: File, pack: Pack): File =
        File(filesDir, "models/.staging_${pack.id}")

    internal fun encodeResumeManifest(
        pack: Pack,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val filesArr = org.json.JSONArray()
        for (f in pack.files) {
            filesArr.put(
                org.json.JSONObject().apply {
                    put("name", f.name)
                    put("url", f.url)
                    put("expectedBytes", f.expectedBytes)
                    put("sha512Hex", f.sha512Hex.lowercase())
                    put("blake3Hex512", f.blake3Hex512.lowercase())
                },
            )
        }
        return org.json.JSONObject().apply {
            put("schemaVersion", RESUME_SCHEMA_VERSION)
            put("packId", pack.id)
            put("updatedAtMs", updatedAtMs)
            put("files", filesArr)
        }.toString()
    }

    internal fun isResumeStagingCompatible(
        stagingDir: File,
        pack: Pack,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!stagingDir.isDirectory) return false
        val sidecar = File(stagingDir, OfflineModelRegistry.RESUME_SIDECAR_NAME)
        if (!sidecar.isFile) return false
        return runCatching {
            val json = org.json.JSONObject(sidecar.readText(Charsets.UTF_8))
            if (json.optInt("schemaVersion", 0) != RESUME_SCHEMA_VERSION) return@runCatching false
            if (json.optString("packId", "") != pack.id) return@runCatching false
            val updatedAtMs = json.optLong("updatedAtMs", 0L)
            if (updatedAtMs <= 0L ||
                updatedAtMs > nowMs + RESUME_MAX_FUTURE_SKEW_MS ||
                (nowMs - updatedAtMs) > OfflineModelRegistry.RESUME_SIDECAR_MAX_AGE_MS
            ) {
                return@runCatching false
            }
            val arr = json.optJSONArray("files") ?: return@runCatching false
            if (arr.length() != pack.files.size) return@runCatching false
            for (i in pack.files.indices) {
                val obj = arr.optJSONObject(i) ?: return@runCatching false
                val spec = pack.files[i]
                if (obj.optString("name", "") != spec.name ||
                    obj.optString("url", "") != spec.url ||
                    obj.optLong("expectedBytes", -1L) != spec.expectedBytes ||
                    !obj.optString("sha512Hex", "").equals(spec.sha512Hex, ignoreCase = true) ||
                    !obj.optString("blake3Hex512", "").equals(spec.blake3Hex512, ignoreCase = true)
                ) {
                    return@runCatching false
                }
                val partial = File(stagingDir, spec.name)
                if (partial.exists() && (!partial.isFile || partial.length() > spec.expectedBytes)) {
                    return@runCatching false
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun writeResumeSidecarAtomic(stagingDir: File, pack: Pack, nowMs: Long) {
        val target = File(stagingDir, OfflineModelRegistry.RESUME_SIDECAR_NAME)
        val tmp = File(stagingDir, "${OfflineModelRegistry.RESUME_SIDECAR_NAME}.tmp")
        val payload = encodeResumeManifest(pack, updatedAtMs = nowMs).toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { out ->
            out.write(payload)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.writeBytes(payload)
            tmp.delete()
        }
    }

    /**
     * Reuses a fixed `.staging_<packId>` directory if and only if its `resume.json` sidecar matches
     * the exact URL, expected size, SHA-512, and BLAKE3-512 of every file in [pack].
     * Returns `true` when existing partial bytes were preserved for HTTP Range continuation.
     */
    internal fun prepareStagingDirForDownload(
        stagingDir: File,
        pack: Pack,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val resumed = isResumeStagingCompatible(stagingDir, pack, nowMs)
        if (!resumed) {
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            if (!stagingDir.mkdirs() && !stagingDir.isDirectory) {
                throw IllegalStateException(AppI18n.t("voice.dl.err_staging_dir", "無法建立暫存目錄"))
            }
        }
        writeResumeSidecarAtomic(stagingDir, pack, nowMs)
        return resumed
    }

    internal fun stagedBytesIn(stagingDir: File, pack: Pack): Long =
        pack.files.sumOf { spec ->
            val f = File(stagingDir, spec.name)
            if (f.isFile) f.length().coerceIn(0L, spec.expectedBytes) else 0L
        }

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
                AppI18n.t("voice.notif.channel_name", "離線模型下載進度"),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = AppI18n.t("voice.notif.channel_desc", "於背景下載離線語音模型包時顯示即時進度")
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

    private fun buildProgressNotification(
        ctx: Context,
        pack: Pack,
        downloadedBytes: Long,
        totalBytes: Long,
        statusLine: String,
    ): Notification {
        val pct = if (totalBytes > 0L) ((downloadedBytes * 1000L) / totalBytes).toInt().coerceIn(0, 1000) else 0
        val doneMb = downloadedBytes / (1024.0 * 1024.0)
        val totMb = totalBytes / (1024.0 * 1024.0)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(ctx, NOTIF_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(ctx)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(
                AppI18n.tf(
                    "voice.notif.downloading",
                    "正在下載 {name} ({pct}%)",
                    "name" to pack.localizedDisplayName(),
                    "pct" to (pct / 10),
                ),
            )
            .setContentText("%s · %.1f / %.1f MB".format(statusLine, doneMb, totMb))
            .setProgress(1000, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(buildSettingsPendingIntent(ctx))
            .build()
    }

    /** Builds the foreground-service notification without gating on POST_NOTIFICATIONS (Android 13+ requirement). */
    internal fun buildForegroundNotification(ctx: Context, pack: Pack): Notification {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null) ensureNotifChannel(nm)
        val snap = latestProgress?.takeIf { it.pack == pack }
        return buildProgressNotification(
            ctx = ctx,
            pack = pack,
            downloadedBytes = snap?.downloadedBytes ?: 0L,
            totalBytes = snap?.totalBytes ?: pack.totalBytes,
            statusLine = snap?.statusLine ?: AppI18n.t("voice.dl.status_connecting", "正在建立 HTTPS 加密連線…"),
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
            nm.notify(NOTIF_ID, buildProgressNotification(ctx, pack, downloadedBytes, totalBytes, statusLine))
        }
    }

    private fun postTerminalNotification(ctx: Context, title: String, text: String, cancelInstead: Boolean = false) {
        if (!notifyProgressInShade) return
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(NOTIF_ID)
            if (cancelInstead || !canPostNotifications(ctx)) {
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
            nm.notify(TERMINAL_NOTIF_ID, notif)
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
        Pack.ZIPFORMER_CTC_ZH -> OfflineModelRegistry.isValidZipformerCtcDir(dir)
        Pack.FIRERED_ASR2_CTC -> OfflineModelRegistry.isValidFireRedCtcDir(dir)
    }

    fun deletePack(context: Context, pack: Pack): Boolean {
        val internalDir = File(context.filesDir, pack.destRelDir)
        val stagingDir = stagingDirForPack(context.filesDir, pack)
        val extDir = context.getExternalFilesDir(null)?.let { File(it, pack.destRelDir) }
        var ok = true
        if (internalDir.exists()) ok = internalDir.deleteRecursively() && ok
        if (stagingDir.exists()) ok = stagingDir.deleteRecursively() && ok
        if (extDir != null && extDir.exists()) ok = extDir.deleteRecursively() && ok
        OfflineModelRegistry.invalidateCache()
        return ok
    }

    internal fun notifyForegroundFallback() {
        val status = AppI18n.t("voice.dl.status_fg_only", "已切換為前景下載，請暫留此頁至完成")
        synchronized(listenerLock) {
            val prev = latestProgress ?: return
            if (!inFlight.get()) return
            latestProgress = prev.copy(statusLine = status)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val snap: ProgressSnapshot?
            val cb: Callback?
            synchronized(listenerLock) {
                snap = if (inFlight.get()) latestProgress else null
                cb = activeCallback
            }
            if (snap != null && cb != null) {
                cb.onProgress(snap.pack, snap.downloadedBytes, snap.totalBytes, snap.statusLine)
            }
        }
    }

    fun startDownload(
        context: Context,
        pack: Pack,
        notifyBackgroundProgress: Boolean = true,
        callback: Callback? = null,
    ): Boolean {
        val acquired = synchronized(downloadStartGuard) {
            if (TinyAsrPackDownloader.isDownloading()) false else inFlight.compareAndSet(false, true)
        }
        if (!acquired) return false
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
            if (callback != null) {
                activeCallback = callback
            }
            latestProgress = ProgressSnapshot(
                pack,
                0L,
                pack.totalBytes,
                AppI18n.t("voice.dl.status_connecting", "正在建立 HTTPS 加密連線…"),
            )
        }
        val appCtx = context.applicationContext
        if (notifyBackgroundProgress) {
            // Best-effort foreground promotion; degrades cleanly to foreground download if disallowed.
            if (!VoiceModelDownloadService.startForDownload(appCtx, pack)) {
                notifyForegroundFallback()
            }
        }

        executor.execute {
            synchronized(listenerLock) {
                if (activeDownloadId == myId) {
                    activeDownloadThread = Thread.currentThread()
                }
            }
            val stagingDir = stagingDirForPack(appCtx.filesDir, pack)
            try {
                appCtx.filesDir.mkdirs()
                OfflineModelRegistry.purgeLegacyVoiceModels(appCtx)
                OfflineModelRegistry.purgeOrphanedStagingDirs(appCtx, preservePackIds = setOf(pack.id))
                prepareStagingDirForDownload(stagingDir, pack)
                val alreadyStagedBytes = stagedBytesIn(stagingDir, pack)
                val remainingBytes = (pack.totalBytes - alreadyStagedBytes).coerceAtLeast(0L)
                val neededBytes = remainingBytes + 64L * 1024L * 1024L
                if (appCtx.filesDir.usableSpace < neededBytes) {
                    val needMb = (neededBytes + 1024L * 1024L - 1L) / (1024L * 1024L)
                    throw IllegalStateException(
                        AppI18n.tf(
                            "voice.dl.err_space",
                            "儲存空間不足（此語音包至少需要約 {mb} MB 可用空間）",
                            "mb" to needMb,
                        ),
                    )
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
                        AppI18n.tf(
                            "voice.dl.status_file",
                            "HTTPS 下載中 ({idx}/{total})：{file}",
                            "idx" to (idx + 1),
                            "total" to pack.files.size,
                            "file" to spec.name,
                        ),
                    )
                    val target = File(stagingDir, spec.name)
                    target.parentFile?.mkdirs()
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
                                AppI18n.tf(
                                    "voice.dl.status_file",
                                    "HTTPS 下載中 ({idx}/{total})：{file}",
                                    "idx" to (idx + 1),
                                    "total" to pack.files.size,
                                    "file" to spec.name,
                                ),
                            )
                        }
                    }
                    cumulativeBytes += gotBytes
                }

                if (myCancel.get()) throw CancelledException()
                if (!isValidPackDir(pack, stagingDir)) {
                    throw IllegalStateException(AppI18n.t("voice.dl.err_integrity", "模型暫存檔案完整性檢查未通過"))
                }
                File(stagingDir, OfflineModelRegistry.RESUME_SIDECAR_NAME).delete()
                emitProgress(
                    appCtx,
                    pack,
                    totalBytes,
                    totalBytes,
                    AppI18n.t("voice.dl.status_promoting", "SHA-512 全檔通過，正在安全寫入本機…"),
                )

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
                        // Fallback recursive copy if rename across dirs fails (supports nested tokenizer/ subdir)
                        finalDir.mkdirs()
                        if (!stagingDir.copyRecursively(finalDir, overwrite = true)) {
                            finalDir.deleteRecursively()
                            throw IllegalStateException(AppI18n.t("voice.dl.err_move", "無法搬移模型檔案至本機安全目錄"))
                        }
                        stagingDir.deleteRecursively()
                    }
                    if (!isValidPackDir(pack, finalDir)) {
                        finalDir.deleteRecursively()
                        throw IllegalStateException(AppI18n.t("voice.dl.err_final_integrity", "模型檔案完整性檢查未通過"))
                    }
                    if (backupDir.exists()) backupDir.deleteRecursively()
                    OfflineModelRegistry.invalidateCache()
                } catch (e: Exception) {
                    if (movedToBackup && backupDir.exists()) {
                        if (finalDir.exists()) finalDir.deleteRecursively()
                        backupDir.renameTo(finalDir)
                    }
                    throw e
                }
                postTerminalNotification(
                    appCtx,
                    AppI18n.tf("voice.notif.done_title", "{name} 下載完成", "name" to pack.localizedDisplayName()),
                    AppI18n.t("voice.notif.done_body", "已通過 SHA-512 雜湊驗證，可隨時離線語音輸入。"),
                )
                VoiceModelDownloadService.stopIfRunning(appCtx)
                val cb = finishDownload(myId)
                cb?.onSuccess(pack)
                VoiceDownloadQueue.pumpNext()
            } catch (_: CancelledException) {
                stagingDir.deleteRecursively()
                postTerminalNotification(appCtx, "", "", cancelInstead = true)
                VoiceModelDownloadService.stopIfRunning(appCtx)
                val cb = finishDownload(myId)
                cb?.onCancelled(pack)
                VoiceDownloadQueue.pumpNext()
            } catch (e: SecurityException) {
                // Fail-closed: wipe staging immediately on any hash/size/HTTPS violation.
                stagingDir.deleteRecursively()
                val msg = e.message ?: AppI18n.t("voice.dl.err_network", "下載失敗，請確認網路連線")
                postTerminalNotification(
                    appCtx,
                    AppI18n.tf("voice.notif.abort_title", "{name} 下載中止", "name" to pack.localizedDisplayName()),
                    msg,
                )
                VoiceModelDownloadService.stopIfRunning(appCtx)
                val cb = finishDownload(myId)
                cb?.onError(pack, msg)
                VoiceDownloadQueue.pumpNext()
            } catch (e: Exception) {
                // Preserve compatible .staging_<packId>/ + resume.json so the next attempt resumes via HTTP Range.
                val msg = e.message ?: AppI18n.t("voice.dl.err_network", "下載失敗，請確認網路連線")
                postTerminalNotification(
                    appCtx,
                    AppI18n.tf("voice.notif.abort_title", "{name} 下載中止", "name" to pack.localizedDisplayName()),
                    msg,
                )
                VoiceModelDownloadService.stopIfRunning(appCtx)
                val cb = finishDownload(myId)
                cb?.onError(pack, msg)
                VoiceDownloadQueue.pumpNext()
            } finally {
                VoiceModelDownloadService.stopIfRunning(appCtx)
                // Clear interrupted status left by cancelActiveDownload() before executor reuses this thread.
                Thread.interrupted()
                finishDownload(myId)
                VoiceDownloadQueue.pumpNext()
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
            throw IllegalStateException(AppI18n.t("voice.dl.err_no_source", "缺少可用的模型下載來源"))
        }
        val maxAttemptsPerSource = if (candidates.size == 1) 3 else 2
        var lastErr: Exception? = null
        var previousUrl: String? = null
        for ((srcIdx, candidateUrl) in candidates.withIndex()) {
            if (!isStrictHttpsUrl(candidateUrl)) {
                lastErr = SecurityException(
                    AppI18n.tf("voice.dl.err_https_only", "拒絕非 HTTPS 不安全連線：{url}", "url" to candidateUrl),
                )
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
                        onStatus(
                            AppI18n.tf("voice.dl.status_mirror", "主來源暫時無法連線，切換鏡像備援：{file}", "file" to spec.name),
                            0L,
                        )
                    } else if (attempt > 1) {
                        val existing = if (destFile.isFile) destFile.length() else 0L
                        onStatus(
                            AppI18n.tf(
                                "voice.dl.status_retry",
                                "網路波動，自動續傳重試 ({attempt}/{max})：{file}",
                                "attempt" to attempt,
                                "max" to maxAttemptsPerSource,
                                "file" to spec.name,
                            ),
                            existing,
                        )
                        try {
                            Thread.sleep(900L * attempt)
                        } catch (_: InterruptedException) {
                            if (cancelFlag.get()) throw CancelledException()
                            throw IOException(AppI18n.t("voice.dl.err_retry_abort", "下載重試中斷"))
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
                    onStatus(
                        AppI18n.tf("voice.dl.status_sha512", "正在校驗 512-bit SHA-512：{file}", "file" to spec.name),
                        totalBytes,
                    )
                    verifyFileSha512(destFile, spec.sha512Hex)
                    onStatus(
                        AppI18n.tf("voice.dl.status_blake3", "正在校驗 512-bit BLAKE3：{file}", "file" to spec.name),
                        totalBytes,
                    )
                    verifyFileBlake3(destFile, spec.blake3Hex512)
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
        if (lastErr is SecurityException) {
            destFile.delete()
        }
        throw lastErr ?: IllegalStateException(AppI18n.t("voice.dl.err_network", "下載失敗，請確認網路連線"))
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
                if (!isAllowedVoiceDownloadUrl(u)) {
                    throw SecurityException(
                        AppI18n.tf("voice.dl.err_https_only", "拒絕非 HTTPS 不安全連線：{url}", "url" to currentUrl),
                    )
                }
                val c = (u.openConnection() as? HttpsURLConnection)
                    ?: throw SecurityException(AppI18n.t("voice.dl.err_https_conn", "無法建立 HTTPS 加密連線"))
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
                        ?: throw IllegalStateException(AppI18n.t("voice.dl.err_redirect_missing", "伺服器重導向缺少目標位址"))
                    c.disconnect()
                    if (++redirects > 6) throw IllegalStateException(AppI18n.t("voice.dl.err_redirect_limit", "重導向次數過多"))
                    val resolvedUrl = URL(u, loc)
                    if (!isAllowedVoiceDownloadUrl(resolvedUrl)) {
                        throw SecurityException(AppI18n.t("voice.dl.err_redirect_downgrade", "拒絕降級為非 HTTPS 連線"))
                    }
                    currentUrl = resolvedUrl.toString()
                    continue
                }
                if (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L) {
                    val contentRange = c.getHeaderField("Content-Range")?.trim().orEmpty()
                    if (!contentRange.startsWith("bytes $existingBytes-")) {
                        c.disconnect()
                        destFile.delete()
                        throw IOException(
                            AppI18n.tf("voice.dl.err_range_bad", "伺服器續傳範圍異常 ({range})，將重新下載", "range" to contentRange),
                        )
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
                    throw IOException(AppI18n.t("voice.dl.err_range_416", "伺服器續傳位置超出範圍 (HTTP 416)，將重新下載"))
                }
                c.disconnect()
                throw IllegalStateException(
                    AppI18n.tf("voice.dl.err_http", "伺服器回應異常 (HTTP {code})", "code" to code),
                )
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
                            throw SecurityException(AppI18n.t("voice.dl.err_oversize", "下載檔案大小超出預期，已中止並刪除！"))
                        }
                        out.write(buf, 0, n)
                        onBytesRead(totalRead)
                    }
                    out.flush()
                    out.fd.sync()
                }
            }
            if (spec.expectedBytes > 0L && totalRead < spec.expectedBytes) {
                throw IOException(
                    AppI18n.tf(
                        "voice.dl.err_truncated",
                        "連線提前中斷（{got}/{expected} bytes），自動續傳中…",
                        "got" to totalRead,
                        "expected" to spec.expectedBytes,
                    ),
                )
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

    /**
     * Strict HTTPS + host allowlist enforced on both the initial URL and every HTTP redirect target
     * so a compromised redirect can never pivot the downloader to arbitrary hosts or RFC1918 targets.
     */
    internal fun isAllowedVoiceDownloadUrl(u: URL): Boolean {
        if (!u.protocol.equals("https", ignoreCase = true)) return false
        if (u.userInfo != null) return false
        if (u.port != -1 && u.port != 443) return false
        val host = u.host.trim().lowercase()
        if (host.isEmpty()) return false
        return host == "huggingface.co" ||
            host.endsWith(".huggingface.co") ||
            host == "hf.co" ||
            host.endsWith(".hf.co") ||
            host == "keyboardwander.kiliancraft.com" ||
            host == "github.com" ||
            host.endsWith(".githubusercontent.com")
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
            throw SecurityException(AppI18n.t("voice.dl.err_sha512", "SHA-512 雜湊校驗失敗（檔案可能已損毀或遭竄改），已中止並刪除！"))
        }
    }

    private fun verifyFileBlake3(file: File, expectedBlake3Hex512: String) {
        val actualHex = NativeCrypto.blake3File512(file.absolutePath)
            ?: run {
                file.delete()
                throw SecurityException(AppI18n.t("voice.dl.err_blake3_calc", "BLAKE3 雜湊計算失敗，已中止並刪除！"))
            }
        if (!actualHex.equals(expectedBlake3Hex512, ignoreCase = true)) {
            file.delete()
            throw SecurityException(AppI18n.t("voice.dl.err_blake3", "BLAKE3 雜湊校驗失敗（檔案可能已損毀或遭竄改），已中止並刪除！"))
        }
    }
}
