package com.keyboardwander.settings

import android.content.Context
import com.keyboardwander.coreffi.NativeCrypto
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.TinyAsrCatalog
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

/**
 * Zero-R2, commit-SHA-pinned HTTPS downloader for TinyASR `.tzf.gz` packs and shared
 * Silero VAD v6 (`silero_vad.onnx.gz`).
 *
 * Strictly confined to `:app-settings` (NEVER `:ime` / `:ipc-contract` / `:offline_ai`).
 * Security invariants:
 *  - Every URL is pinned to an immutable HuggingFace commit SHA inside [TinyAsrCatalog].
 *  - Initial URL and every HTTP 30x redirect (max 5) are validated by [VoiceModelDownloader.isAllowedVoiceDownloadUrl].
 *  - Exact `expectedGzBytes` + `SHA-512` + `BLAKE3-512` are verified BEFORE Gzip decompression.
 *  - [gunzipBoundedToFile] enforces hard decompression size caps (Zip Bomb protection) + magic header check.
 *  - Atomic write (`fd.sync()` + `renameTo`) into private CE `filesDir/models/tinyasr/`.
 */
object TinyAsrPackDownloader {

    interface Callback {
        fun onProgress(pack: TinyAsrCatalog.PackSpec, downloadedBytes: Long, totalBytes: Long, statusLine: String)
        fun onSuccess(pack: TinyAsrCatalog.PackSpec)
        fun onCancelled(pack: TinyAsrCatalog.PackSpec)
        fun onError(pack: TinyAsrCatalog.PackSpec, message: String)
    }

    data class ProgressSnapshot(
        val pack: TinyAsrCatalog.PackSpec,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val statusLine: String,
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val inFlight = AtomicBoolean(false)
    private val downloadIdGen = AtomicLong(0L)
    private val lock = Any()

    @Volatile private var activeDownloadId: Long = 0L
    @Volatile private var activeCancelFlag: AtomicBoolean? = null
    @Volatile private var activeConnection: HttpsURLConnection? = null
    @Volatile private var activeDownloadThread: Thread? = null
    @Volatile private var activePack: TinyAsrCatalog.PackSpec? = null
    @Volatile private var activeCallback: Callback? = null
    @Volatile private var latestProgress: ProgressSnapshot? = null

    fun isDownloading(): Boolean = inFlight.get()
    fun isCancelling(): Boolean = inFlight.get() && (activeCancelFlag?.get() == true)
    fun activeDownloadPack(): TinyAsrCatalog.PackSpec? = if (inFlight.get()) activePack else null
    fun currentProgress(): ProgressSnapshot? = if (inFlight.get()) latestProgress else null

    fun setListener(callback: Callback?) {
        val snap: ProgressSnapshot?
        synchronized(lock) {
            activeCallback = callback
            snap = if (inFlight.get()) latestProgress else null
        }
        if (callback != null && snap != null) {
            callback.onProgress(snap.pack, snap.downloadedBytes, snap.totalBytes, snap.statusLine)
        }
    }

    fun clearListener(callback: Callback) {
        synchronized(lock) {
            if (activeCallback === callback) {
                activeCallback = null
            }
        }
    }

    fun cancelActiveDownload() {
        val conn: HttpsURLConnection?
        val thread: Thread?
        synchronized(lock) {
            activeCancelFlag?.set(true)
            conn = activeConnection
            thread = activeDownloadThread
        }
        if (conn != null) {
            Thread({ runCatching { conn.disconnect() } }, "fk-tinyasr-dl-abort").apply { isDaemon = true }.start()
        }
        thread?.interrupt()
    }

    fun deletePack(context: Context, pack: TinyAsrCatalog.PackSpec): Boolean {
        if (inFlight.get()) return false
        val dir = OfflineModelRegistry.tinyAsrInternalDir(context)
        val modelFile = File(dir, pack.asset.fileName)
        var ok = true
        if (modelFile.exists()) ok = modelFile.delete() && ok
        val staging = File(context.filesDir, "models/.staging_tinyasr_${pack.id}")
        if (staging.exists()) staging.deleteRecursively()
        val anyRemaining = TinyAsrCatalog.PACKS.any { p ->
            OfflineModelRegistry.isValidTinyAsrTzfFile(File(dir, p.asset.fileName))
        }
        if (!anyRemaining) {
            val vadFile = File(dir, TinyAsrCatalog.VAD_FILE_NAME)
            if (vadFile.exists()) vadFile.delete()
        }
        OfflineModelRegistry.invalidateCache()
        return ok
    }

    fun startDownload(
        context: Context,
        pack: TinyAsrCatalog.PackSpec,
        callback: Callback? = null,
    ): Boolean {
        val acquired = synchronized(VoiceModelDownloader.downloadStartGuard) {
            if (VoiceModelDownloader.isDownloading()) false else inFlight.compareAndSet(false, true)
        }
        if (!acquired) return false
        val myId = downloadIdGen.incrementAndGet()
        val myCancel = AtomicBoolean(false)
        val appCtx = context.applicationContext
        val finalDir = OfflineModelRegistry.tinyAsrInternalDir(appCtx)
        val needVad = !OfflineModelRegistry.isValidTinyAsrVadFile(File(finalDir, TinyAsrCatalog.VAD_FILE_NAME))
        val totalBytes = pack.asset.expectedGzBytes + if (needVad) TinyAsrCatalog.SHARED_VAD.expectedGzBytes else 0L

        synchronized(lock) {
            activeDownloadId = myId
            activeCancelFlag = myCancel
            activeConnection = null
            activeDownloadThread = null
            activePack = pack
            if (callback != null) {
                activeCallback = callback
            }
            latestProgress = ProgressSnapshot(
                pack,
                0L,
                totalBytes,
                AppI18n.t("voice.dl.status_connecting", "正在建立 HTTPS 加密連線…"),
            )
        }

        executor.execute {
            synchronized(lock) {
                if (activeDownloadId == myId) {
                    activeDownloadThread = Thread.currentThread()
                }
            }
            val stagingDir = File(appCtx.filesDir, "models/.staging_tinyasr_${pack.id}")
            try {
                val requiredSpace = pack.asset.expectedGzBytes * 4L + 64L * 1024L * 1024L
                appCtx.filesDir.mkdirs()
                if (appCtx.filesDir.usableSpace < requiredSpace) {
                    val needMb = (requiredSpace + 1024L * 1024L - 1L) / (1024L * 1024L)
                    throw IllegalStateException(
                        AppI18n.tf(
                            "voice.dl.err_space",
                            "儲存空間不足（此語音包至少需要約 {mb} MB 可用空間）",
                            "mb" to needMb,
                        ),
                    )
                }
                if (stagingDir.exists()) stagingDir.deleteRecursively()
                if (!stagingDir.mkdirs() && !stagingDir.isDirectory) {
                    throw IllegalStateException(AppI18n.t("voice.dl.err_staging_dir", "無法建立暫存目錄"))
                }
                if (!finalDir.exists() && !finalDir.mkdirs() && !finalDir.isDirectory) {
                    throw IllegalStateException(AppI18n.t("voice.dl.err_staging_dir", "無法建立暫存目錄"))
                }

                var doneBase = 0L
                if (needVad) {
                    val vadGz = File(stagingDir, TinyAsrCatalog.SHARED_VAD.gzFileName)
                    val vadTmp = File(stagingDir, "${TinyAsrCatalog.SHARED_VAD.fileName}.tmp")
                    val vadDest = File(finalDir, TinyAsrCatalog.VAD_FILE_NAME)
                    downloadAssetAndVerify(myId, pack, TinyAsrCatalog.SHARED_VAD, vadGz, doneBase, totalBytes, myCancel)
                    if (myCancel.get()) throw CancelledException()
                    emitProgress(
                        pack,
                        doneBase + TinyAsrCatalog.SHARED_VAD.expectedGzBytes,
                        totalBytes,
                        AppI18n.t("ai.tinyasr.status_decompress_vad", "校驗通過，正在安全解壓 Silero VAD v6…"),
                    )
                    gunzipBoundedToFile(
                        gzFile = vadGz,
                        destFile = vadTmp,
                        maxUncompressedBytes = TinyAsrCatalog.SHARED_VAD.maxUncompressedBytes,
                        expectedMagic = null,
                        isCancelled = { myCancel.get() },
                    )
                    vadGz.delete()
                    if (myCancel.get()) {
                        vadTmp.delete()
                        throw CancelledException()
                    }
                    promoteAtomically(vadTmp, vadDest)
                    if (!OfflineModelRegistry.isValidTinyAsrVadFile(vadDest)) {
                        vadDest.delete()
                        throw SecurityException(AppI18n.t("voice.dl.err_integrity", "模型暫存檔案完整性檢查未通過"))
                    }
                    doneBase += TinyAsrCatalog.SHARED_VAD.expectedGzBytes
                }

                if (myCancel.get()) throw CancelledException()
                val modelGz = File(stagingDir, pack.asset.gzFileName)
                val modelTmp = File(stagingDir, "${pack.asset.fileName}.tmp")
                val modelDest = File(finalDir, pack.asset.fileName)
                downloadAssetAndVerify(myId, pack, pack.asset, modelGz, doneBase, totalBytes, myCancel)
                if (myCancel.get()) throw CancelledException()
                emitProgress(
                    pack,
                    totalBytes,
                    totalBytes,
                    AppI18n.t("ai.tinyasr.status_decompress_model", "雙雜湊通過，正在安全解壓模型…"),
                )
                gunzipBoundedToFile(
                    gzFile = modelGz,
                    destFile = modelTmp,
                    maxUncompressedBytes = pack.asset.maxUncompressedBytes,
                    expectedMagic = byteArrayOf('T'.code.toByte(), 'Z'.code.toByte(), 'F'.code.toByte()),
                    isCancelled = { myCancel.get() },
                )
                modelGz.delete()
                if (myCancel.get()) {
                    modelTmp.delete()
                    throw CancelledException()
                }
                promoteAtomically(modelTmp, modelDest)
                if (!OfflineModelRegistry.isValidTinyAsrTzfFile(modelDest)) {
                    modelDest.delete()
                    throw SecurityException(AppI18n.t("voice.dl.err_final_integrity", "模型檔案完整性檢查未通過"))
                }
                OfflineModelRegistry.invalidateCache()
                val cb = finish(myId)
                cb?.onSuccess(pack)
                VoiceDownloadQueue.pumpNext()
            } catch (_: CancelledException) {
                val cb = finish(myId)
                cb?.onCancelled(pack)
                VoiceDownloadQueue.pumpNext()
            } catch (e: Exception) {
                val msg = e.message ?: AppI18n.t("voice.dl.err_network", "下載失敗，請確認網路連線")
                val cb = finish(myId)
                cb?.onError(pack, msg)
                VoiceDownloadQueue.pumpNext()
            } finally {
                stagingDir.deleteRecursively()
                Thread.interrupted()
                finish(myId)
                VoiceDownloadQueue.pumpNext()
            }
        }
        return true
    }

    private class CancelledException : Exception()

    private fun finish(myId: Long): Callback? = synchronized(lock) {
        if (activeDownloadId != myId) return@synchronized null
        val cb = activeCallback
        activeDownloadId = 0L
        activeCancelFlag = null
        activeConnection = null
        activeDownloadThread = null
        activePack = null
        latestProgress = null
        activeCallback = null
        inFlight.set(false)
        cb
    }

    private fun emitProgress(
        pack: TinyAsrCatalog.PackSpec,
        downloadedBytes: Long,
        totalBytes: Long,
        statusLine: String,
    ) {
        val snap = ProgressSnapshot(pack, downloadedBytes, totalBytes, statusLine)
        val cb: Callback?
        synchronized(lock) {
            latestProgress = snap
            cb = activeCallback
        }
        cb?.onProgress(pack, downloadedBytes, totalBytes, statusLine)
    }

    private fun downloadAssetAndVerify(
        myId: Long,
        pack: TinyAsrCatalog.PackSpec,
        asset: TinyAsrCatalog.VerifiedGzAsset,
        destFile: File,
        baseBytes: Long,
        totalBytes: Long,
        cancelFlag: AtomicBoolean,
    ) {
        var lastErr: Exception? = null
        for (attempt in 1..2) {
            if (cancelFlag.get()) throw CancelledException()
            try {
                if (destFile.exists()) destFile.delete()
                if (attempt > 1) {
                    emitProgress(
                        pack,
                        baseBytes,
                        totalBytes,
                        AppI18n.tf(
                            "voice.dl.status_retry",
                            "網路波動，自動續傳重試 ({attempt}/{max})：{file}",
                            "attempt" to attempt,
                            "max" to 2,
                            "file" to asset.gzFileName,
                        ),
                    )
                    Thread.sleep(900L * attempt)
                }
                val got = downloadOnce(myId, pack, asset, destFile, baseBytes, totalBytes, cancelFlag)
                if (got != asset.expectedGzBytes) {
                    throw IOException(
                        AppI18n.tf(
                            "voice.dl.err_truncated",
                            "連線提前中斷（{got}/{expected} bytes），自動續傳中…",
                            "got" to got,
                            "expected" to asset.expectedGzBytes,
                        ),
                    )
                }
                verifySha512AndBlake3(destFile, asset.sha512Hex, asset.blake3Hex512)
                return
            } catch (e: CancelledException) {
                throw e
            } catch (e: SecurityException) {
                destFile.delete()
                throw e
            } catch (e: InterruptedException) {
                destFile.delete()
                if (cancelFlag.get()) throw CancelledException()
                lastErr = e
            } catch (e: Exception) {
                destFile.delete()
                if (cancelFlag.get()) throw CancelledException()
                lastErr = e
            }
        }
        throw lastErr ?: IllegalStateException(AppI18n.t("voice.dl.err_network", "下載失敗，請確認網路連線"))
    }

    private fun downloadOnce(
        myId: Long,
        pack: TinyAsrCatalog.PackSpec,
        asset: TinyAsrCatalog.VerifiedGzAsset,
        destFile: File,
        baseBytes: Long,
        totalBytes: Long,
        cancelFlag: AtomicBoolean,
    ): Long {
        var currentUrl = asset.url
        var redirects = 0
        var conn: HttpsURLConnection? = null
        try {
            while (true) {
                if (cancelFlag.get()) throw CancelledException()
                val u = URL(currentUrl)
                if (!VoiceModelDownloader.isAllowedVoiceDownloadUrl(u)) {
                    throw SecurityException(
                        AppI18n.tf("voice.dl.err_https_only", "拒絕非 HTTPS 不安全連線：{url}", "url" to currentUrl),
                    )
                }
                val c = (u.openConnection() as? HttpsURLConnection)
                    ?: throw SecurityException(AppI18n.t("voice.dl.err_https_conn", "無法建立 HTTPS 加密連線"))
                conn = c
                c.instanceFollowRedirects = false
                c.connectTimeout = 25_000
                c.readTimeout = 45_000
                c.setRequestProperty("User-Agent", "Keyboard-Wander-OfflineInstaller/1.0")
                synchronized(lock) {
                    if (activeDownloadId == myId) activeConnection = c
                }
                c.connect()
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location")
                        ?: throw IllegalStateException(AppI18n.t("voice.dl.err_redirect_missing", "伺服器重導向缺少目標位址"))
                    c.disconnect()
                    conn = null
                    if (++redirects > 5) {
                        throw IllegalStateException(AppI18n.t("voice.dl.err_redirect_limit", "重導向次數過多"))
                    }
                    val resolved = URL(u, loc)
                    if (!VoiceModelDownloader.isAllowedVoiceDownloadUrl(resolved)) {
                        throw SecurityException(AppI18n.t("voice.dl.err_redirect_downgrade", "拒絕降級為非 HTTPS 連線"))
                    }
                    currentUrl = resolved.toString()
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    c.disconnect()
                    conn = null
                    throw IllegalStateException(
                        AppI18n.tf("voice.dl.err_http", "伺服器回應異常 (HTTP {code})", "code" to code),
                    )
                }
                break
            }

            val buf = ByteArray(64 * 1024)
            var totalRead = 0L
            var lastEmitMs = 0L
            conn!!.inputStream.use { input ->
                FileOutputStream(destFile, false).use { out ->
                    while (true) {
                        if (cancelFlag.get()) throw CancelledException()
                        val n = input.read(buf)
                        if (n <= 0) break
                        totalRead += n
                        if (totalRead > asset.expectedGzBytes) {
                            throw SecurityException(AppI18n.t("voice.dl.err_oversize", "下載檔案大小超出預期，已中止並刪除！"))
                        }
                        out.write(buf, 0, n)
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 160L) {
                            lastEmitMs = now
                            emitProgress(
                                pack,
                                (baseBytes + totalRead).coerceAtMost(totalBytes),
                                totalBytes,
                                AppI18n.tf(
                                    "ai.tinyasr.status_dl_file",
                                    "HTTPS 下載中：{file}",
                                    "file" to asset.gzFileName,
                                ),
                            )
                        }
                    }
                    out.flush()
                    out.fd.sync()
                }
            }
            return totalRead
        } finally {
            synchronized(lock) {
                if (activeDownloadId == myId && activeConnection === conn) {
                    activeConnection = null
                }
            }
            conn?.disconnect()
        }
    }

    private fun verifySha512AndBlake3(file: File, expectedSha512Hex: String, expectedBlake3Hex512: String) {
        val digest = MessageDigest.getInstance("SHA-512")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
        if (!shaHex.equals(expectedSha512Hex, ignoreCase = true)) {
            file.delete()
            throw SecurityException(AppI18n.t("voice.dl.err_sha512", "SHA-512 雜湊校驗失敗（檔案可能已損毀或遭竄改），已中止並刪除！"))
        }
        val b3Hex = NativeCrypto.blake3File512(file.absolutePath)
            ?: run {
                file.delete()
                throw SecurityException(AppI18n.t("voice.dl.err_blake3_calc", "BLAKE3 雜湊計算失敗，已中止並刪除！"))
            }
        if (!b3Hex.equals(expectedBlake3Hex512, ignoreCase = true)) {
            file.delete()
            throw SecurityException(AppI18n.t("voice.dl.err_blake3_mismatch", "BLAKE3-512 雜湊校驗失敗，已中止並刪除！"))
        }
    }

    /**
     * Streams a Gzip archive into [destFile] with a hard byte ceiling against Zip Bombs and
     * optional magic-prefix verification (e.g. `"TZF"` for TinyASR model files).
     * Always deletes [destFile] on any violation.
     */
    internal fun gunzipBoundedToFile(
        gzFile: File,
        destFile: File,
        maxUncompressedBytes: Long,
        expectedMagic: ByteArray? = null,
        isCancelled: () -> Boolean = { false },
    ): Long {
        if (maxUncompressedBytes <= 0L) {
            throw SecurityException("Invalid maxUncompressedBytes: $maxUncompressedBytes")
        }
        destFile.parentFile?.mkdirs()
        var total = 0L
        val magicLen = expectedMagic?.size ?: 0
        val headBuf = if (magicLen > 0) ByteArray(magicLen) else null
        var headRead = 0
        val buf = ByteArray(64 * 1024)
        try {
            GZIPInputStream(FileInputStream(gzFile)).use { gzip ->
                FileOutputStream(destFile, false).use { out ->
                    while (true) {
                        if (isCancelled()) throw CancelledException()
                        val n = gzip.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxUncompressedBytes) {
                            throw SecurityException("Decompressed stream exceeds safety cap ($maxUncompressedBytes bytes)")
                        }
                        if (headBuf != null && headRead < magicLen) {
                            val copy = minOf(n, magicLen - headRead)
                            System.arraycopy(buf, 0, headBuf, headRead, copy)
                            headRead += copy
                        }
                        out.write(buf, 0, n)
                    }
                    out.flush()
                    out.fd.sync()
                }
            }
            if (total <= 0L) {
                throw SecurityException("Decompressed file is empty")
            }
            if (expectedMagic != null && headBuf != null) {
                if (headRead < magicLen || !headBuf.contentEquals(expectedMagic)) {
                    throw SecurityException("Decompressed file magic header mismatch")
                }
            }
            return total
        } catch (e: Exception) {
            destFile.delete()
            throw e
        }
    }

    private fun promoteAtomically(tmp: File, dest: File) {
        dest.parentFile?.mkdirs()
        val oldBackup = if (dest.exists()) File(dest.parentFile, "${dest.name}.old_${System.nanoTime()}") else null
        val movedOld = oldBackup != null && dest.renameTo(oldBackup)
        if (oldBackup != null && !movedOld) {
            dest.delete()
        }
        try {
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            oldBackup?.delete()
        } catch (e: Exception) {
            if (movedOld && oldBackup.exists()) {
                dest.delete()
                oldBackup.renameTo(dest)
            }
            throw e
        }
    }
}
