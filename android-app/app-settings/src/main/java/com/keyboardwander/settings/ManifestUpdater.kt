package com.keyboardwander.settings

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Base64
import com.keyboardwander.coreffi.NativeCrypto
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.FkDictKind
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Strictly Main-App-Only (:app-settings) Verified Cloud Manifest Updater & Declarative Hotfix Loader
 * (docs/03-Operations-Admin-and-Hotfix-Architecture.md §2–§3).
 *
 * Security & Store-Compliance Invariants:
 *  - NEVER called from or linked into :ime (Gate 4B/4C1 enforced).
 *  - Fail-closed Hybrid Post-Quantum Verification: requires BOTH libsodium Ed25519 (64B)
 *    AND NIST FIPS 204 ML-DSA-65 (3309B) signatures over `payload_b64` against pinned root public keys.
 *    If root keys are unpinned or verification fails, ZERO announcements or hotfix flags are trusted/persisted.
 *  - Enforces monotonic `manifest_version` anti-rollback protection.
 *  - Enforces bounded 512 KB streaming reads BEFORE decoding JSON to prevent OOM DoS.
 *  - Declarative Hotfixes ONLY (zero executable code downloads; Apple 2.5.2 & Google Play compliant).
 */
object ManifestUpdater {

    const val DEFAULT_MANIFEST_URL =
        "https://keyboardwander.kiliancraft.com/manifest.json"
    const val OFFICIAL_WEBSITE_URL = "https://keyboardwander.kiliancraft.com"
    const val GITHUB_RELEASES_URL = "https://github.com/galaxy-luke/keyboardwander/releases"

    private const val HOTFIX_PREFS_FILE = "fk_declarative_hotfix.json"
    private const val MAX_MANIFEST_BYTES = 512 * 1024
    internal const val MAX_PIXEL_PACK_BYTES = 1_048_576L // 1 MiB, matches PixelBoardLimits.MAX_PACK_BYTES
    internal const val MAX_LANG_PACK_BYTES = 32L * 1024L * 1024L // 32 MiB, matches OverlayPackStore.MAX_OVERLAY_BYTES

    /**
     * Pinned offline maintainer root public keys (generated offline via `fk_signer keygen` on 2026-12-29).
     * Private keys (`ed25519.sk`, `mldsa65.sk`) live strictly offline outside the repository.
     */
    internal const val PINNED_ED25519_PK_B64 = "iAHgsegVb3nXxq3ZJv9+WyUaztBYIR3ROMslwNWJCn0="
    internal const val PINNED_MLDSA65_PK_B64 = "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"

    data class Announcement(
        val id: String,
        val level: String,
        val title: String,
        val body: String,
        val actionUrl: String,
    )

    data class DeclarativeHotfix(
        val hotfixId: String,
        val disableVulkanOnCurrentSoc: Boolean,
        val androidLatestVersion: String,
    )

    data class PixelPackManifestEntry(
        val packId: String,
        val version: String,
        val title: String,
        val sizeBytes: Long,
        val sha512: String,
        val blake3Hex512: String,
        val downloadUrl: String,
        val targetFlag: String,
    )

    data class LangPackManifestEntry(
        val packId: String,
        val langId: String,
        val dictKind: Int,
        val version: String,
        val title: String,
        val licenseLabel: String,
        val sizeBytes: Long,
        val sha512: String,
        val blake3Hex512: String,
        val downloadUrl: String,
    )

    data class ManifestCheckResult(
        val ok: Boolean,
        val signatureVerified: Boolean,
        val manifestVersion: Long,
        val announcements: List<Announcement>,
        val hotfix: DeclarativeHotfix?,
        val message: String,
        val pixelPacks: List<PixelPackManifestEntry> = emptyList(),
        val langPacks: List<LangPackManifestEntry> = emptyList(),
    )

    data class LocalFileAudit(
        val fileName: String,
        val sizeBytes: Long,
        val blake3Hex512: String,
        val sha512Hex: String,
        val elapsedMs: Long,
    )

    fun hasPinnedProductionKeys(): Boolean {
        if (PINNED_ED25519_PK_B64.isBlank() || PINNED_MLDSA65_PK_B64.isBlank()) return false
        return runCatching {
            val ed = Base64.decode(PINNED_ED25519_PK_B64, Base64.DEFAULT)
            val pq = Base64.decode(PINNED_MLDSA65_PK_B64, Base64.DEFAULT)
            ed.size == 32 && pq.size == 1952
        }.getOrDefault(false)
    }

    /**
     * Verifies a signed manifest envelope using BOTH Ed25519 AND NIST FIPS 204 ML-DSA-65.
     * Expected envelope JSON (generated by `fk_signer sign`):
     *   { "payload_b64": "...", "signature_ed25519": "...", "signature_mldsa65": "..." }
     */
    fun verifySignedEnvelope(
        envelopeJson: String,
        pinnedEdPk32: ByteArray,
        pinnedPqPk1952: ByteArray,
    ): ByteArray? {
        if (pinnedEdPk32.size != 32 || pinnedPqPk1952.size != 1952) return null
        return runCatching {
            val root = JSONObject(envelopeJson)
            val payloadBytes = Base64.decode(root.getString("payload_b64"), Base64.DEFAULT)
            val edSig = Base64.decode(root.getString("signature_ed25519"), Base64.DEFAULT)
            val pqSig = Base64.decode(root.getString("signature_mldsa65"), Base64.DEFAULT)
            val valid = NativeCrypto.verifyHybridSignature(
                message = payloadBytes,
                edSignature64 = edSig,
                edPublicKey32 = pinnedEdPk32,
                pqSignature3309 = pqSig,
                pqPublicKey1952 = pinnedPqPk1952,
            )
            if (valid) payloadBytes else null
        }.getOrNull()
    }

    /**
     * Computes both 512-bit BLAKE3 and 512-bit SHA-512 over any local package/model file
     * using streaming 64KB native buffers (zero full-file RAM buffering).
     */
    fun auditLocalFile(file: File): LocalFileAudit? {
        if (!file.isFile) return null
        val t0 = System.currentTimeMillis()
        val b3 = NativeCrypto.blake3File512(file.absolutePath) ?: return null
        val s512 = NativeCrypto.sha512File(file.absolutePath) ?: return null
        val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
        return LocalFileAudit(
            fileName = file.name,
            sizeBytes = file.length(),
            blake3Hex512 = b3,
            sha512Hex = s512,
            elapsedMs = elapsed,
        )
    }

    private val hotfixLock = Any()

    internal fun isAllowedManifestUrl(rawUrl: String): Boolean = runCatching {
        val u = URL(rawUrl)
        u.protocol.equals("https", ignoreCase = true) &&
            u.userInfo == null &&
            (u.port == -1 || u.port == 443) &&
            u.host.equals("keyboardwander.kiliancraft.com", ignoreCase = true) &&
            !u.path.contains("..") &&
            !u.path.contains("%")
    }.getOrDefault(false)

    internal fun isAllowedActionUrl(rawUrl: String): Boolean = runCatching {
        val u = URL(rawUrl)
        if (!u.protocol.equals("https", ignoreCase = true) || u.userInfo != null) return@runCatching false
        if (u.port != -1 && u.port != 443) return@runCatching false
        val host = u.host.trim().lowercase()
        host == "keyboardwander.kiliancraft.com" ||
            host == "github.com" ||
            host == "play.google.com"
    }.getOrDefault(false)

    private fun readLastTrustedVersion(context: Context): Long = synchronized(hotfixLock) {
        runCatching {
            val f = File(context.filesDir, HOTFIX_PREFS_FILE)
            if (!f.isFile) return@runCatching 0L
            JSONObject(f.readText(Charsets.UTF_8)).optLong("manifest_version", 0L)
        }.getOrDefault(0L)
    }

    private fun writeAtomicHotfixLocked(context: Context, payload: JSONObject) {
        val target = File(context.filesDir, HOTFIX_PREFS_FILE)
        val tmp = File(context.filesDir, "$HOTFIX_PREFS_FILE.${Process.myPid()}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(payload.toString().toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
            }
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
        }
    }

    private fun writeAtomicHotfix(context: Context, payload: JSONObject) = synchronized(hotfixLock) {
        writeAtomicHotfixLocked(context, payload)
    }

    private fun readBoundedBody(conn: HttpURLConnection): String? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        conn.inputStream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_MANIFEST_BYTES) return null
                out.write(buf, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /**
     * Fetches and cryptographically verifies the signed remote manifest envelope on explicit user request.
     * Strictly fail-closed: refuses to surface announcements or persist hotfix flags unless BOTH
     * Ed25519 and NIST ML-DSA-65 signatures pass and manifest_version is monotonically non-decreasing.
     */
    fun fetchAndInspectManifest(
        context: Context,
        manifestUrl: String = DEFAULT_MANIFEST_URL,
        includePixelPacks: Boolean = false,
        includeLangPacks: Boolean = false,
    ): ManifestCheckResult {
        if (!hasPinnedProductionKeys()) {
            return ManifestCheckResult(
                ok = true,
                signatureVerified = false,
                manifestVersion = 0L,
                announcements = emptyList(),
                hotfix = null,
                message = AppI18n.t("manifest.unpinned", "抗量子雙簽核驗引擎（Ed25519 + NIST ML-DSA-65）已啟用並處於 Fail-Closed 鎖定態；尚未釘選正式發行根公鑰前，本機拒絕採信任何遠端清單或熱修，所有功能 100% 離線運作。"),
            )
        }

        val pinnedEdPk = Base64.decode(PINNED_ED25519_PK_B64, Base64.DEFAULT)
        val pinnedPqPk = Base64.decode(PINNED_MLDSA65_PK_B64, Base64.DEFAULT)

        var conn: HttpURLConnection? = null
        return try {
            if (!isAllowedManifestUrl(manifestUrl)) {
                return ManifestCheckResult(false, false, 0L, emptyList(), null, AppI18n.t("manifest.err_https", "拒絕非 HTTPS 來源"))
            }
            val url = URL(manifestUrl)
            conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 12_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return ManifestCheckResult(
                    ok = false,
                    signatureVerified = false,
                    manifestVersion = 0L,
                    announcements = emptyList(),
                    hotfix = null,
                    message = AppI18n.tf("manifest.err_http", "目前尚無已發布的遠端清單（HTTP {code}），本機功能 100% 離線正常運作。", "code" to code),
                )
            }
            val body = readBoundedBody(conn)
                ?: return ManifestCheckResult(false, false, 0L, emptyList(), null, AppI18n.t("manifest.err_size", "清單超過安全上限 (512 KB)"))

            // Strict fail-closed hybrid Ed25519 + ML-DSA-65 verification BEFORE parsing untrusted JSON!
            val verifiedBytes = verifySignedEnvelope(body, pinnedEdPk, pinnedPqPk)
                ?: return ManifestCheckResult(
                    ok = false,
                    signatureVerified = false,
                    manifestVersion = 0L,
                    announcements = emptyList(),
                    hotfix = null,
                    message = AppI18n.t("manifest.err_sig", "安全警告：遠端清單未通過 Ed25519 + NIST ML-DSA-65 抗量子雙簽章核驗，已全面拒收！"),
                )

            val json = JSONObject(String(verifiedBytes, Charsets.UTF_8))
            val version = json.optLong("manifest_version", 0L)
            val lastTrusted = readLastTrustedVersion(context)
            if (version <= 0L || version < lastTrusted) {
                return ManifestCheckResult(
                    ok = false,
                    signatureVerified = false,
                    manifestVersion = version,
                    announcements = emptyList(),
                    hotfix = null,
                    message = AppI18n.tf("manifest.err_rollback", "安全警告：偵測到清單版本回滾（v{got} < 本地 v{local}），已拒收！", "got" to version, "local" to lastTrusted),
                )
            }

            val anns = ArrayList<Announcement>()
            val arr = json.optJSONArray("announcements")
            if (arr != null) {
                for (i in 0 until minOf(arr.length(), 10)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val rawActionUrl = o.optString("action_url", GITHUB_RELEASES_URL).trim()
                    val safeActionUrl = if (isAllowedActionUrl(rawActionUrl)) {
                        rawActionUrl
                    } else {
                        GITHUB_RELEASES_URL
                    }
                    anns.add(
                        Announcement(
                            id = o.optString("id"),
                            level = o.optString("level", "info"),
                            title = o.optString("title_zh_hant", o.optString("title", "")),
                            body = o.optString("body_zh_hant", o.optString("body", "")),
                            actionUrl = safeActionUrl,
                        ),
                    )
                }
            }

            val hfObj = json.optJSONObject("hotfix_config")
            val appRel = json.optJSONObject("app_release")
            val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
            var disableVulkan = false
            val socArr = hfObj?.optJSONArray("disable_vulkan_on_android_socs")
            if (socArr != null) {
                for (i in 0 until socArr.length()) {
                    if (socArr.optString(i).equals(soc, ignoreCase = true)) {
                        disableVulkan = true
                        break
                    }
                }
            }
            val hotfix = if (hfObj != null || appRel != null) {
                DeclarativeHotfix(
                    hotfixId = hfObj?.optString("hotfix_id", "none") ?: "none",
                    disableVulkanOnCurrentSoc = disableVulkan,
                    androidLatestVersion = appRel?.optString("android_latest", "") ?: "",
                )
            } else {
                null
            }

            // Always persist monotonic manifest_version on every signature-verified manifest (including
            // announcements-only / pixel-packs-only manifests) so anti-rollback cannot be bypassed.
            synchronized(hotfixLock) {
                val prevState = runCatching {
                    val f = File(context.filesDir, HOTFIX_PREFS_FILE)
                    if (f.isFile) JSONObject(f.readText(Charsets.UTF_8)) else null
                }.getOrNull()
                val out = JSONObject().apply {
                    put("manifest_version", version)
                    put("hotfix_id", hotfix?.hotfixId ?: prevState?.optString("hotfix_id", "none") ?: "none")
                    put(
                        "disable_vulkan",
                        hotfix?.disableVulkanOnCurrentSoc ?: prevState?.optBoolean("disable_vulkan", false) ?: false,
                    )
                }
                writeAtomicHotfixLocked(context, out)
            }

            val pixelPacks = ArrayList<PixelPackManifestEntry>()
            val langPacks = ArrayList<LangPackManifestEntry>()
            if (includePixelPacks || includeLangPacks) {
                val pkgs = json.optJSONArray("packages")
                if (pkgs != null) {
                    for (i in 0 until minOf(pkgs.length(), 40)) {
                        val pObj = pkgs.optJSONObject(i) ?: continue
                        if (includePixelPacks) {
                            parsePixelPackEntry(
                                category = pObj.optString("category"),
                                targetFlag = pObj.optString("target_flag", ""),
                                downloadUrl = pObj.optString("download_url", ""),
                                sizeBytes = pObj.optLong("size_bytes", -1L),
                                sha512 = pObj.optString("sha512", ""),
                                blake3Hex512 = pObj.optString("blake3_512", ""),
                                packId = pObj.optString("pack_id", ""),
                                version = pObj.optString("version", "1.0.0"),
                                title = pObj.optString("title", ""),
                            )?.let { pixelPacks.add(it) }
                        }
                        if (includeLangPacks) {
                            parseLangPackEntry(
                                category = pObj.optString("category"),
                                langId = pObj.optString("lang_id", ""),
                                dictKind = pObj.optInt("dict_kind", 0),
                                downloadUrl = pObj.optString("download_url", ""),
                                sizeBytes = pObj.optLong("size_bytes", -1L),
                                sha512 = pObj.optString("sha512", ""),
                                blake3Hex512 = pObj.optString("blake3_512", ""),
                                packId = pObj.optString("pack_id", ""),
                                version = pObj.optString("version", "1.0.0"),
                                title = pObj.optString("title", ""),
                                licenseLabel = pObj.optString("license", ""),
                            )?.let { langPacks.add(it) }
                        }
                    }
                }
            }

            ManifestCheckResult(
                ok = true,
                signatureVerified = true,
                manifestVersion = version,
                announcements = anns,
                hotfix = hotfix,
                message = AppI18n.tf("manifest.ok", "已通過 Ed25519 + NIST ML-DSA-65 抗量子雙簽章核驗（官方清單 v{ver}）", "ver" to version),
                pixelPacks = pixelPacks,
                langPacks = langPacks,
            )
        } catch (t: Throwable) {
            ManifestCheckResult(
                ok = false,
                signatureVerified = false,
                manifestVersion = 0L,
                announcements = emptyList(),
                hotfix = null,
                message = AppI18n.tf("manifest.err_offline", "離線模式或無法連線（{err}）；Keyboard-Wander 所有輸入與語音皆 100% 離線可用。", "err" to t.javaClass.simpleName),
            )
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private val HEX_128_REGEX = Regex("^[0-9a-f]{128}$")

    private fun normalizedHex128(raw: String): String? {
        val normalized = raw.trim().lowercase()
        return normalized.takeIf { HEX_128_REGEX.matches(it) }
    }

    internal fun hasValidDualHashes(entry: PixelPackManifestEntry): Boolean =
        normalizedHex128(entry.sha512) != null && normalizedHex128(entry.blake3Hex512) != null

    internal fun parsePixelPackEntry(
        category: String,
        targetFlag: String,
        downloadUrl: String,
        sizeBytes: Long,
        sha512: String,
        blake3Hex512: String,
        packId: String,
        version: String = "1.0.0",
        title: String = "",
    ): PixelPackManifestEntry? {
        if (category != "pixel_pack") return null
        val normTarget = targetFlag.trim()
        if (normTarget.isNotEmpty() && normTarget != "pixel_board_dev") return null
        val normUrl = downloadUrl.trim()
        if (!isAllowedPixelPackUrl(normUrl)) return null
        if (sizeBytes !in 1L..MAX_PIXEL_PACK_BYTES) return null
        val normSha = normalizedHex128(sha512) ?: return null
        val normB3 = normalizedHex128(blake3Hex512) ?: return null
        val normPackId = packId.trim().take(48)
        if (normPackId.isEmpty()) return null
        val normVersion = version.trim().ifEmpty { "1.0.0" }.take(16)
        val normTitle = title.trim().ifEmpty { normPackId }.take(64)
        return PixelPackManifestEntry(
            packId = normPackId,
            version = normVersion,
            title = normTitle,
            sizeBytes = sizeBytes,
            sha512 = normSha,
            blake3Hex512 = normB3,
            downloadUrl = normUrl,
            targetFlag = normTarget,
        )
    }

    private val SAFE_PACK_PATH_REGEX = Regex("^/packs/(pixel|lang)/[A-Za-z0-9._-]+$")

    private fun isAllowedPackUrl(rawUrl: String, pathPrefix: String, pathSuffix: String): Boolean {
        return runCatching {
            val u = URL(rawUrl)
            u.protocol.equals("https", ignoreCase = true) &&
                u.userInfo == null &&
                u.host.equals("keyboardwander.kiliancraft.com", ignoreCase = true) &&
                (u.port == -1 || u.port == 443) &&
                u.query == null &&
                u.ref == null &&
                SAFE_PACK_PATH_REGEX.matches(u.path) &&
                u.path.startsWith(pathPrefix) &&
                u.path.endsWith(pathSuffix) &&
                !u.path.contains("..")
        }.getOrDefault(false)
    }

    private fun downloadAndVerifyBoundedFile(
        context: Context,
        url: String,
        minBytes: Long,
        maxBytes: Long,
        expectedSizeBytes: Long,
        expectedSha512: String,
        expectedBlake3_512: String,
        tempPrefix: String,
        tempSuffix: String,
        readTimeoutMs: Int,
        bufSize: Int,
    ): File? {
        if (expectedSizeBytes !in minBytes..maxBytes) return null
        val normSha = normalizedHex128(expectedSha512) ?: return null
        val normB3 = normalizedHex128(expectedBlake3_512) ?: return null
        val tmp = File(context.cacheDir, "${tempPrefix}${Process.myPid()}_${System.nanoTime()}$tempSuffix")
        var conn: HttpURLConnection? = null
        var keepTmp = false
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = readTimeoutMs
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) {
                return null
            }
            var total = 0L
            val buf = ByteArray(bufSize)
            var overflowed = false
            FileOutputStream(tmp).use { fos ->
                conn.inputStream.use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes || total > expectedSizeBytes) {
                            overflowed = true
                            break
                        }
                        fos.write(buf, 0, n)
                    }
                }
                if (!overflowed) fos.flush()
            }
            if (overflowed || total != expectedSizeBytes) {
                return null
            }
            val actualSha = NativeCrypto.sha512File(tmp.absolutePath)?.lowercase()
            val actualB3 = NativeCrypto.blake3File512(tmp.absolutePath)?.lowercase()
            if (actualSha != normSha || actualB3 != normB3) {
                return null
            }
            keepTmp = true
            tmp
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
            if (!keepTmp) runCatching { tmp.delete() }
        }
    }

    internal fun isAllowedPixelPackUrl(rawUrl: String): Boolean =
        isAllowedPackUrl(rawUrl, pathPrefix = "/packs/pixel/", pathSuffix = ".kwpixel.json")

    /**
     * Downloads a verified manifest `pixel_pack` entry into a bounded temp file,
     * checks exact `size_bytes`, `SHA-512`, and mandatory `BLAKE3-512` before returning UTF-8 JSON.
     */
    fun downloadAndVerifyPixelPack(
        context: Context,
        entry: PixelPackManifestEntry,
    ): String? {
        if (!isAllowedPixelPackUrl(entry.downloadUrl)) return null
        val tmp = downloadAndVerifyBoundedFile(
            context = context,
            url = entry.downloadUrl,
            minBytes = 1L,
            maxBytes = MAX_PIXEL_PACK_BYTES,
            expectedSizeBytes = entry.sizeBytes,
            expectedSha512 = entry.sha512,
            expectedBlake3_512 = entry.blake3Hex512,
            tempPrefix = "kw_pixel_dl_",
            tempSuffix = ".tmp",
            readTimeoutMs = 12_000,
            bufSize = 8192,
        ) ?: return null
        return try {
            tmp.readText(Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tmp.delete() }
        }
    }

    internal fun isAllowedLangPackUrl(rawUrl: String): Boolean =
        isAllowedPackUrl(rawUrl, pathPrefix = "/packs/lang/", pathSuffix = ".fkdict")

    internal fun parseLangPackEntry(
        category: String,
        langId: String,
        dictKind: Int,
        downloadUrl: String,
        sizeBytes: Long,
        sha512: String,
        blake3Hex512: String,
        packId: String,
        version: String = "1.0.0",
        title: String = "",
        licenseLabel: String = "",
    ): LangPackManifestEntry? {
        if (category != "lang_pack") return null
        val normLang = langId.trim()
        val catalogEntry = com.keyboardwander.ipc.ExtLanguageCatalog.entryOf(normLang) ?: return null
        if (catalogEntry.dictKind == null || catalogEntry.dictKind != dictKind) return null
        val normUrl = downloadUrl.trim()
        if (!isAllowedLangPackUrl(normUrl)) return null
        if (sizeBytes !in 64L..MAX_LANG_PACK_BYTES) return null
        val normSha = normalizedHex128(sha512) ?: return null
        val normB3 = normalizedHex128(blake3Hex512) ?: return null
        val normPackId = packId.trim().take(48)
        if (normPackId.isEmpty()) return null
        return LangPackManifestEntry(
            packId = normPackId,
            langId = normLang,
            dictKind = dictKind,
            version = version.trim().ifEmpty { "1.0.0" }.take(16),
            title = title.trim().ifEmpty { normPackId }.take(64),
            licenseLabel = licenseLabel.trim().ifEmpty { AppI18n.t("overlay.license.unknown", "未標註") }.take(64),
            sizeBytes = sizeBytes,
            sha512 = normSha,
            blake3Hex512 = normB3,
            downloadUrl = normUrl,
        )
    }

    /**
     * Downloads a verified manifest `lang_pack` entry into a temp file, enforcing exact `size_bytes`,
     * `SHA-512`, and mandatory `BLAKE3-512`. Caller owns deleting the returned temp file after install.
     */
    fun downloadAndVerifyLangPack(
        context: Context,
        entry: LangPackManifestEntry,
    ): File? {
        if (!isAllowedLangPackUrl(entry.downloadUrl)) return null
        return downloadAndVerifyBoundedFile(
            context = context,
            url = entry.downloadUrl,
            minBytes = 64L,
            maxBytes = MAX_LANG_PACK_BYTES,
            expectedSizeBytes = entry.sizeBytes,
            expectedSha512 = entry.sha512,
            expectedBlake3_512 = entry.blake3Hex512,
            tempPrefix = "kw_lang_dl_",
            tempSuffix = ".fkdict",
            readTimeoutMs = 25_000,
            bufSize = 64 * 1024,
        )
    }
}
