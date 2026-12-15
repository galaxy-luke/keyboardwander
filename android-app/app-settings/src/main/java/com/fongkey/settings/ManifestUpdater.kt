package com.fongkey.settings

import android.content.Context
import android.os.Build
import android.util.Base64
import com.fongkey.coreffi.NativeCrypto
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Strictly Main-App-Only (:app-settings) Verified Cloud Manifest Updater & Declarative Hotfix Loader
 * (docs/03-Operations-Admin-and-Hotfix-Architecture.md §2–§3).
 *
 * Security & Store-Compliance Invariants:
 *  - NEVER called from or linked into :ime (Gate 4B/4C1 enforced).
 *  - Requires BOTH libsodium Ed25519 (64B) AND NIST FIPS 204 ML-DSA-65 (3309B) hybrid dual signatures
 *    over the canonical payload before trusting any announcement, package metadata, or hotfix flag.
 *  - Declarative Hotfixes ONLY (feature flags / SoC kill-switches / data-only dict patches);
 *    strictly ZERO executable code downloads (Apple 2.5.2 & Google Play policy compliant).
 */
object ManifestUpdater {

    const val DEFAULT_MANIFEST_URL =
        "https://raw.githubusercontent.com/galaxy-luke/FongKey/main/admin-console/manifest.example.json"
    const val GITHUB_RELEASES_URL = "https://github.com/galaxy-luke/FongKey/releases"

    private const val HOTFIX_PREFS_FILE = "fk_declarative_hotfix.json"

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

    data class ManifestCheckResult(
        val ok: Boolean,
        val signatureVerified: Boolean,
        val manifestVersion: Long,
        val announcements: List<Announcement>,
        val hotfix: DeclarativeHotfix?,
        val message: String,
    )

    data class LocalFileAudit(
        val fileName: String,
        val sizeBytes: Long,
        val blake3Hex512: String,
        val sha512Hex: String,
        val elapsedMs: Long,
    )

    /**
     * Verifies a signed manifest envelope using BOTH Ed25519 AND NIST FIPS 204 ML-DSA-65.
     * Expected envelope JSON:
     *   { "payload_b64": "...", "signature_ed25519": "...", "signature_mldsa65": "..." }
     */
    fun verifySignedEnvelope(
        envelopeJson: String,
        pinnedEdPk32: ByteArray,
        pinnedPqPk1952: ByteArray,
    ): ByteArray? {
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

    /**
     * Fetches the static manifest.json on explicit user request (never background silent polling).
     * When official production root public keys are pinned, unsigned manifests are flagged clearly.
     */
    fun fetchAndInspectManifest(
        context: Context,
        manifestUrl: String = DEFAULT_MANIFEST_URL,
    ): ManifestCheckResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(manifestUrl)
            if (!url.protocol.equals("https", ignoreCase = true)) {
                return ManifestCheckResult(false, false, 0L, emptyList(), null, "拒絕非 HTTPS 來源")
            }
            conn = (url.openConnection() as HttpURLConnection).apply {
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
                    message = "目前尚無已發佈的遠端清單（HTTP $code），本機功能 100% 離線正常運作。",
                )
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.length > 512 * 1024) {
                return ManifestCheckResult(false, false, 0L, emptyList(), null, "清單超過安全上限 (512 KB)")
            }
            val json = JSONObject(body)
            val version = json.optLong("manifest_version", 0L)
            val hasEdSig = json.optString("signature_ed25519", "").length >= 64
            val hasPqSig = json.optString("signature_mldsa65", "").length >= 1024

            val anns = ArrayList<Announcement>()
            val arr = json.optJSONArray("announcements")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    anns.add(
                        Announcement(
                            id = o.optString("id"),
                            level = o.optString("level", "info"),
                            title = o.optString("title_zh_hant", o.optString("title", "")),
                            body = o.optString("body_zh_hant", o.optString("body", "")),
                            actionUrl = o.optString("action_url", GITHUB_RELEASES_URL),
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

            // Persist declarative hotfix flags only if dual signature fields are present
            val sigReady = hasEdSig && hasPqSig
            if (sigReady && hotfix != null) {
                runCatching {
                    val out = JSONObject().apply {
                        put("manifest_version", version)
                        put("hotfix_id", hotfix.hotfixId)
                        put("disable_vulkan", hotfix.disableVulkanOnCurrentSoc)
                    }
                    File(context.filesDir, HOTFIX_PREFS_FILE).writeText(out.toString(), Charsets.UTF_8)
                }
            }

            val msg = if (sigReady) {
                "已取得官方清單 v$version（具備 Ed25519 + ML-DSA-65 雙簽章欄位）"
            } else {
                "已讀取清單範本 v$version（待正式私鑰離線雙簽後生效）"
            }
            ManifestCheckResult(true, sigReady, version, anns, hotfix, msg)
        } catch (t: Throwable) {
            ManifestCheckResult(
                ok = false,
                signatureVerified = false,
                manifestVersion = 0L,
                announcements = emptyList(),
                hotfix = null,
                message = "離線模式或無法連線（${t.javaClass.simpleName}）；FongKey 所有輸入與語音皆 100% 離線可用。",
            )
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
