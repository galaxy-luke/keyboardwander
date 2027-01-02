package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.EncryptedUserDb
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.TinyAsrCatalog
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stage 1C Modular Settings Section:
 *  1. 512-bit BLAKE3 + SHA-512 & Ed25519 + NIST ML-DSA-65 Hybrid Post-Quantum Verification Center
 *  2. Verified Manifest & Declarative Hotfix Checker (strictly opt-in, zero silent polling)
 *  3. 100% Transparent User-Inspected Zero-PII Diagnostic Report (physically zero user text/audio)
 */
class ZeroPiiDebugSection(
    private val activity: Activity,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val initialPerfMonitorEnabled: Boolean = false,
    private val onTogglePerfMonitor: (Boolean) -> Unit = {},
) {
    private val auditExecutor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private val perfRefreshBusy = AtomicBoolean(false)
    private lateinit var statusTv: TextView
    private lateinit var hashOutputTv: TextView
    private var perfMonitorSwitch: KeyboardWanderToggleSwitch? = null
    private var perfPanelCard: LinearLayout? = null
    private var perfMetricsTv: TextView? = null
    private var perfMonitorEnabled: Boolean = initialPerfMonitorEnabled
    private var syncingPrefs: Boolean = false

    fun shutdown() {
        runCatching { auditExecutor.shutdownNow() }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        val infoCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("debug.title", "抗量子雙簽章核驗 ＆ 透明零個資診斷")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        statusTv = TextView(activity).apply {
            text = AppI18n.t("debug.status_idle", "核驗核心已就緒：BLAKE3-512 (NEON) ＋ SHA-512 ＋ Ed25519 ＋ NIST ML-DSA-65 (FIPS 204)。僅在您手動點擊時檢查更新或產生診斷報告。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, 0)
        }
        hashOutputTv = TextView(activity).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6f), 0, 0)
            visibility = android.view.View.GONE
        }
        infoCard.addView(titleTv)
        infoCard.addView(statusTv)
        infoCard.addView(hashOutputTv)
        themeAppliers.add { p ->
            titleTv.setTextColor(p.candPrimaryText)
            statusTv.setTextColor(p.appTextPrimary)
            hashOutputTv.setTextColor(p.appTextSecondary)
            (infoCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            infoCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8f) },
        )

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val checkBtn = makePillBtn(AppI18n.t("debug.btn_check", "檢查公告與熱修清單"), accent = true) { runManifestCheck() }
        val auditBtn = makePillBtn(AppI18n.t("debug.btn_audit", "實測本機 512-bit 雜湊"), accent = false) { runLocalModelAudit() }
        btnRow.addView(checkBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        btnRow.addView(auditBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(
            btnRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        val reportBtn = makePillBtn(AppI18n.t("debug.btn_report", "檢視並回報零個資診斷 JSON（送出前先由您親眼過目）"), accent = false) {
            showInspectableDebugReportDialog()
        }
        parent.addView(
            reportBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        perfMonitorSwitch = AdvancedSectionUi.addHairlineSwitchRow(
            context = activity,
            parent = parent,
            title = AppI18n.t("debug.perf.switch_title", "效能偵測開關（即時數值檢視）"),
            subtitle = AppI18n.t("debug.perf.switch_sub", "開啟後於鍵盤最上方顯示即時 RAM / CPU / 語音監測列，並於下方展開核心延遲與語音推論數值（純數字、零個資）"),
            initial = perfMonitorEnabled,
            themeAppliers = themeAppliers,
        ) { on ->
            if (syncingPrefs) return@addHairlineSwitchRow
            perfMonitorEnabled = on
            perfPanelCard?.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            onTogglePerfMonitor(on)
            if (on) {
                refreshPerfMetricsAsync()
            }
        }

        val pCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            visibility = if (perfMonitorEnabled) android.view.View.VISIBLE else android.view.View.GONE
        }
        val pHeaderRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pTitleTv = TextView(activity).apply {
            text = AppI18n.t("debug.perf.panel_title", "即時效能數值（純數字・零打字紀錄）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val pCopyJsonBtn = TextView(activity).apply {
            text = AppI18n.t("debug.perf.btn_copy_json", "複製 JSON")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                if (!busy.compareAndSet(false, true)) return@setOnClickListener
                runCatching {
                    auditExecutor.execute {
                        val jsonText = try {
                            buildZeroPiiJson()
                        } catch (_: Throwable) {
                            ""
                        } finally {
                            busy.set(false)
                        }
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (jsonText.isNotEmpty() && copyText("Keyboard-Wander Zero-PII Debug", jsonText)) {
                                SettingsFeedbackGuard.showToast(activity, AppI18n.t("debug.perf.toast_copied", "已複製完整零個資診斷 JSON"), Toast.LENGTH_SHORT)
                            } else {
                                SettingsFeedbackGuard.showToast(activity, AppI18n.t("debug.perf.toast_copy_fail", "複製失敗，請點上方檢視按鈕長按手動複製"), Toast.LENGTH_LONG)
                            }
                        }
                    }
                }.onFailure { busy.set(false) }
            }
        }
        val pRefreshBtn = TextView(activity).apply {
            text = AppI18n.t("debug.perf.btn_refresh", "重新整理")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener { refreshPerfMetricsAsync() }
        }
        pHeaderRow.addView(pTitleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pHeaderRow.addView(
            pCopyJsonBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            },
        )
        pHeaderRow.addView(
            pRefreshBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        val pMetricsTv = TextView(activity).apply {
            text = AppI18n.t("debug.perf.loading", "載入最新效能數值中…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(8f), 0, dp(4f))
            setTextIsSelectable(true)
        }
        val pHintTv = TextView(activity).apply {
            text = AppI18n.t(
                "debug.perf.hint",
                "指標說明：Dirty = 行程獨佔不可回收 RAM（最關鍵，越低越省電）；Gfx = 鍵盤畫面 GPU 顯存；PSS = 含系統共享庫總記憶體；CPU% = 過去 3 秒平均負載；:ai 的 ms / × = 首字延遲與即時倍速（<1.0× 代表比人說話還快）。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setLineSpacing(dp(1.5f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, 0)
        }
        pCard.addView(pHeaderRow)
        pCard.addView(pMetricsTv)
        pCard.addView(pHintTv)
        perfPanelCard = pCard
        perfMetricsTv = pMetricsTv
        themeAppliers.add { p ->
            pTitleTv.setTextColor(p.candPrimaryText)
            pMetricsTv.setTextColor(p.appTextPrimary)
            pHintTv.setTextColor(p.appTextSecondary)
            pCopyJsonBtn.setTextColor(p.accentText)
            (pCopyJsonBtn.background as? GradientDrawable)?.setColor(p.accentBg)
            pRefreshBtn.setTextColor(p.appTextPrimary)
            (pRefreshBtn.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            (pCard.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            pCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4f)
                bottomMargin = dp(6f)
            },
        )
        if (perfMonitorEnabled) {
            refreshPerfMetricsAsync()
        }
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        val enabled = prefs.debugPerfHudEnabled
        val turnedOnNow = enabled && !perfMonitorEnabled
        perfMonitorEnabled = enabled
        syncingPrefs = true
        try {
            if (perfMonitorSwitch?.isChecked != enabled) {
                perfMonitorSwitch?.isChecked = enabled
            }
        } finally {
            syncingPrefs = false
        }
        perfPanelCard?.visibility = if (enabled) android.view.View.VISIBLE else android.view.View.GONE
        // Only query SQLCipher status when toggled ON (never on every unrelated slider/switch edit!)
        if (turnedOnNow) {
            refreshPerfMetricsAsync()
        }
    }

    fun refreshPerfMetricsIfEnabled() {
        if (perfMonitorEnabled) {
            refreshPerfMetricsAsync()
        }
    }

    private fun refreshPerfMetricsAsync() {
        if (!perfRefreshBusy.compareAndSet(false, true)) return
        runCatching {
            auditExecutor.execute {
                try {
                    val imeRaw = KeyboardWanderPrefs.readImeMetricsSnapshot(activity)
                    val imeRuntimeRaw = KeyboardWanderPrefs.readImeRuntimeDiagSnapshot(activity)
                    val voiceRaw = KeyboardWanderPrefs.readVoiceDiagSnapshot(activity)
                    val pixelRaw = KeyboardWanderPrefs.readPixelDiagSnapshot(activity)
                    val vaultStatus = EncryptedUserDb.getStatus(activity)
                    val ime = parseImePerfSnapshot(imeRaw)
                    val imeRuntime = parseImeRuntimeDiagSnapshot(imeRuntimeRaw)
                    val voice = parseVoiceDiagSnapshot(voiceRaw)
                    val pixel = parsePixelDiagSnapshot(pixelRaw)
                    val summary = PerfMetricsFormatter.formatSummary(
                        ime = ime,
                        voice = voice,
                        vaultMounted = vaultStatus.mounted,
                        vaultHwTier = vaultStatus.hardwareTier,
                        imeRuntime = imeRuntime,
                        pixel = pixel,
                    )
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        perfMetricsTv?.text = summary
                    }
                } finally {
                    perfRefreshBusy.set(false)
                }
            }
        }.onFailure { perfRefreshBusy.set(false) }
    }

    private fun parseImePerfSnapshot(raw: String): ImePerfSnapshot? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (obj.length() == 0) return null
        return ImePerfSnapshot(
            abi = obj.optInt("abi", 0),
            coldStartUs = obj.optLong("cold_start_us", 0L),
            keystrokes = obj.optLong("keystrokes", 0L),
            p50Us = obj.optLong("p50_us", 0L),
            p95Us = obj.optLong("p95_us", 0L),
            p99Us = obj.optLong("p99_us", 0L),
            mappedBytes = obj.optLong("mapped_bytes", 0L),
            arenaPeak = obj.optLong("arena_peak", 0L),
            openccLoaded = obj.optInt("opencc_loaded", 0) != 0,
            armorActive = obj.optInt("armor_active", 0) != 0,
            userDbMode = obj.optInt("user_db_mode", 0),
            errors = obj.optLong("errors", 0L),
            activePacks = obj.optInt("active_packs", 0),
            dictPatchLoaded = obj.optInt("dictpatch_loaded", 0) != 0,
            ngramLoaded = obj.optInt("ngram_loaded", 0) != 0,
            styleProfile = obj.optInt("style_profile", 0),
            ngramHitRatePermille = obj.optInt("ngram_hit_rate_permille", 0),
        )
    }

    private fun parseImeRuntimeDiagSnapshot(raw: String): ImeRuntimeDiagSnapshot? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (obj.length() == 0) return null
        return ImeRuntimeDiagSnapshot(
            dirtyMbX10 = obj.optInt("dirty_mb_x10", 0),
            peakDirtyMbX10 = obj.optInt("peak_dirty_mb_x10", 0),
            javaMbX10 = obj.optInt("java_mb_x10", 0),
            nativeMbX10 = obj.optInt("native_mb_x10", 0),
            gfxMbX10 = obj.optInt("gfx_mb_x10", 0),
            pssMbX10 = obj.optInt("pss_mb_x10", 0),
            peakPssMbX10 = obj.optInt("peak_pss_mb_x10", 0),
            cpuPctX10 = obj.optInt("cpu_pct_x10", 0),
            peakCpuPctX10 = obj.optInt("peak_cpu_pct_x10", 0),
        )
    }

    private fun parsePixelDiagSnapshot(raw: String): PixelDiagSnapshot? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (obj.length() == 0) return null
        return PixelDiagSnapshot(
            enabled = obj.optBoolean("enabled", false),
            devUnlocked = obj.optBoolean("dev_unlocked", false),
            durationMs = obj.optInt("duration_ms", 0),
            state = obj.optString("state", "idle"),
            loaded = obj.optBoolean("loaded", false),
            hasCustomPack = obj.optBoolean("has_custom_pack", false),
            itemCount = obj.optInt("item_count", 0),
            enVariantCount = obj.optInt("en_variant_count", 0),
            totalFrames = obj.optInt("total_frames", 0),
            packBytes = obj.optLong("pack_bytes", 0L),
            triggerCount = obj.optLong("trigger_count", 0L),
            frameDraws = obj.optLong("frame_draws", 0L),
            lastDrawUs = obj.optLong("last_draw_us", 0L),
            avgDrawUs = obj.optLong("avg_draw_us", 0L),
            maxDrawUs = obj.optLong("max_draw_us", 0L),
        )
    }

    private fun parseVoiceDiagSnapshot(raw: String): VoiceDiagSnapshot? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (obj.length() == 0) return null
        return VoiceDiagSnapshot(
            engineMode = obj.optInt("engine_mode", 0),
            errorCode = obj.optString("error_code", ""),
            diag = obj.optString("diag", ""),
            errors = obj.optLong("errors", 0L),
            ttftMs = obj.optLong("ttft_ms", 0L),
            rtfX100 = obj.optInt("rtf_x100", 0),
            memPssKb = obj.optInt("mem_pss_kb", 0),
            memDirtyKb = obj.optInt("mem_dirty_kb", 0),
        )
    }

    private fun makePillBtn(label: String, accent: Boolean, onClick: () -> Unit): TextView {
        val tv = TextView(activity).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener { onClick() }
        }
        themeAppliers.add { p ->
            tv.setTextColor(if (accent) p.accentText else p.appTextPrimary)
            (tv.background as? GradientDrawable)?.apply {
                setColor(if (accent) p.accentBg else p.appSurface)
                setStroke(if (accent) 0 else dp(1f), p.appBorder)
            }
        }
        return tv
    }

    private fun runManifestCheck() {
        if (!busy.compareAndSet(false, true)) return
        statusTv.text = AppI18n.t("debug.status_checking", "正在透過 HTTPS 檢查官方簽章清單與宣告式熱修…")
        runCatching {
            auditExecutor.execute {
                try {
                    val res = ManifestUpdater.fetchAndInspectManifest(activity)
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        val sb = StringBuilder(res.message)
                        if (res.signatureVerified && res.hotfix != null) {
                            sb.append('\n').append(AppI18n.tf("debug.hotfix_id", "宣告式熱修 ID：{id}", "id" to res.hotfix.hotfixId))
                            if (res.hotfix.androidLatestVersion.isNotEmpty()) {
                                sb.append(" · ").append(AppI18n.tf("debug.latest_ver", "最新版本：{ver}", "ver" to res.hotfix.androidLatestVersion))
                            }
                        }
                        if (res.signatureVerified && res.announcements.isNotEmpty()) {
                            sb.append('\n').append(AppI18n.tf("debug.latest_ann", "最新公告：{title}", "title" to res.announcements.first().title))
                        }
                        statusTv.text = sb.toString()
                    }
                } finally {
                    busy.set(false)
                }
            }
        }.onFailure { busy.set(false) }
    }

    private fun runLocalModelAudit() {
        if (!busy.compareAndSet(false, true)) return
        statusTv.text = AppI18n.t("debug.status_auditing", "正在使用原生 BLAKE3-512 (ARM64 NEON) 與 SHA-512 掃描本機已下載離線模型…")
        runCatching {
            auditExecutor.execute {
                try {
                    val targets = ArrayList<Pair<String, File>>()
                    OfflineModelRegistry.resolveZipformerCtcDir(activity)?.let { dir ->
                        VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH.files.forEach { spec ->
                            File(dir, spec.name).takeIf { it.isFile }?.let {
                                targets.add("${dir.name}/${spec.name}" to it)
                            }
                        }
                    }
                    OfflineModelRegistry.resolveFireRedCtcDir(activity)?.let { dir ->
                        VoiceModelDownloader.Pack.FIRERED_ASR2_CTC.files.forEach { spec ->
                            File(dir, spec.name).takeIf { it.isFile }?.let {
                                targets.add("${dir.name}/${spec.name}" to it)
                            }
                        }
                    }
                    OfflineModelRegistry.resolveTinyAsrDir(activity)?.let { dir ->
                        File(dir, TinyAsrCatalog.VAD_FILE_NAME).takeIf { it.isFile }?.let {
                            targets.add("${dir.name}/${TinyAsrCatalog.VAD_FILE_NAME}" to it)
                        }
                        TinyAsrCatalog.PACKS.forEach { pack ->
                            File(dir, pack.asset.fileName).takeIf { it.isFile }?.let {
                                targets.add("${dir.name}/${pack.asset.fileName}" to it)
                            }
                        }
                    }

                    if (targets.isEmpty()) {
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            statusTv.text = AppI18n.t("debug.audit_no_models", "尚未下載離線語音模型包（X-ASR 中英主力包 / Qwen3-ASR 旗艦多語包），可於「本機離線 AI 模型（語音 ＆ 手寫 ＆ 翻譯）」下載後執行 512-bit 完整性核驗。")
                            hashOutputTv.visibility = android.view.View.GONE
                        }
                        return@execute
                    }

                    val audits = targets.mapNotNull { (relLabel, file) ->
                        ManifestUpdater.auditLocalFile(file)?.let { relLabel to it }
                    }
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        if (audits.isEmpty()) {
                            statusTv.text = AppI18n.t("debug.audit_fail", "本機雜湊運算失敗。")
                            return@runOnUiThread
                        }
                        val summary = audits.joinToString("\n\n") { (relLabel, a) ->
                            val mb = String.format(Locale.US, "%.1f MB", a.sizeBytes / (1024.0 * 1024.0))
                            AppI18n.tf(
                                "debug.audit_item",
                                "檔案：{file} ({mb} · 雙核驗耗時 {ms} ms)\nBLAKE3-512: {b3}\nSHA-512:    {s512}",
                                "file" to relLabel,
                                "mb" to mb,
                                "ms" to a.elapsedMs,
                                "b3" to a.blake3Hex512,
                                "s512" to a.sha512Hex,
                            )
                        }
                        statusTv.text = AppI18n.tf(
                            "debug.audit_done",
                            "已完成 {count} 個本機模型檔的完整 512-bit 雙雜湊實測（零全檔載入記憶體）：",
                            "count" to audits.size,
                        )
                        hashOutputTv.text = summary
                        hashOutputTv.setTextIsSelectable(true)
                        hashOutputTv.visibility = android.view.View.VISIBLE
                    }
                } finally {
                    busy.set(false)
                }
            }
        }.onFailure { busy.set(false) }
    }

    private fun buildZeroPiiJson(): String {
        val pkgInfo = runCatching { activity.packageManager.getPackageInfo(activity.packageName, 0) }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "unknown"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 0).toLong()
        }
        val prefs = KeyboardWanderPrefs.load(activity)
        val imeMetricsRaw = KeyboardWanderPrefs.readImeMetricsSnapshot(activity)
        val imeMetricsObj = runCatching { JSONObject(imeMetricsRaw) }.getOrElse { JSONObject() }
        val imeRuntimeRaw = KeyboardWanderPrefs.readImeRuntimeDiagSnapshot(activity)
        val imeRuntimeObj = runCatching { JSONObject(imeRuntimeRaw) }.getOrElse { JSONObject() }
        val voiceDiagRaw = KeyboardWanderPrefs.readVoiceDiagSnapshot(activity)
        val voiceDiagObj = runCatching { JSONObject(voiceDiagRaw) }.getOrElse { JSONObject() }
        val pixelDiagRaw = KeyboardWanderPrefs.readPixelDiagSnapshot(activity)
        val pixelDiagObj = runCatching { JSONObject(pixelDiagRaw) }.getOrElse { JSONObject() }
        val vaultStatus = EncryptedUserDb.getStatus(activity)

        val root = JSONObject().apply {
            put("report_schema", "keyboardwander-zero-pii-v1")
            put("privacy_guarantee", "ZERO keystrokes, ZERO user text, ZERO audio, ZERO IP, ZERO device ID")
            put("app_version", versionName)
            put("app_version_code", versionCode)
            put("android_sdk", Build.VERSION.SDK_INT)
            put("device_manufacturer", Build.MANUFACTURER)
            put("device_model", Build.MODEL)
            put("supported_abis", Build.SUPPORTED_ABIS.joinToString(","))
            put("prefs_schema_version", KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION)
            put("zhuyin_shorthand_enabled", prefs.zhuyinShorthandEnabled)
            put("zhuyin_mixed_english", prefs.zhuyinMixedEnglish)
            put("hide_zhuyin_period_key", prefs.hideZhuyinPeriodKey)
            put("candidate_auto_collapse", prefs.candidateAutoCollapse)
            put("show_top_toolbar", prefs.showTopToolbar)
            put("toolbar_auto_collapse", prefs.toolbarAutoCollapse)
            put("clipboard_history_enabled", prefs.clipboardHistoryEnabled)
            put("zhuyin_order_tolerance", prefs.zhuyinOrderTolerance)
            put("zhuyin_segment_edit", prefs.zhuyinSegmentEditEnabled)
            put("zhuyin_first_symbol_context_assoc", prefs.zhuyinFirstSymbolContextAssoc)
            put("zhuyin_neighbor_repair_level", prefs.zhuyinNeighborRepairLevel)
            put("zhuyin_invalid_alert_haptic", prefs.zhuyinInvalidAlertHaptic)
            put("zhuyin_invalid_alert_flash", prefs.zhuyinInvalidAlertFlash)
            put("zhuyin_invalid_alert_sound", prefs.zhuyinInvalidAlertSound)
            put("perf_hud_enabled", prefs.debugPerfHudEnabled)
            put("pixel_board_enabled", prefs.pixelBoardEnabled)
            put("pixel_board_push_enabled", prefs.pixelBoardPushEnabled)
            put("pixel_board_duration_ms", prefs.pixelBoardDurationMs)
            put(
                "touch_bias_half_dp",
                "${prefs.touchBiasLeftXHalfDp},${prefs.touchBiasLeftYHalfDp},${prefs.touchBiasRightXHalfDp},${prefs.touchBiasRightYHalfDp}",
            )
            put("touch_bias_grid_active", prefs.touchBiasGridHalfDp.isNotEmpty())
            put("haptic_enabled", prefs.hapticEnabled)
            put("haptic_waveform_mode", prefs.hapticWaveformMode)
            put("key_sound_enabled", prefs.keySoundEnabled)
            put("key_sound_profile", prefs.keySoundProfile)
            put("voice_spoken_punct_enabled", prefs.voiceSpokenPunctuationEnabled)
            put("auto_learn_dict_enabled", prefs.autoLearnDictEnabled)
            put("voice_noise_filter_level", prefs.voiceNoiseFilterLevel)
            put("voice_capsule_color", prefs.voiceCapsuleColor)
            put("zipformer_ctc_installed", OfflineModelRegistry.isZipformerCtcReady(activity))
            put("firered_ctc_installed", OfflineModelRegistry.isFireRedCtcReady(activity))
            val tinyPackIds = OfflineModelRegistry.installedTinyAsrPackIds(activity)
            put("tinyasr_installed", tinyPackIds.isNotEmpty() && OfflineModelRegistry.isTinyAsrReady(activity))
            put("tinyasr_pack_count", tinyPackIds.size)
            put("vault_mounted", vaultStatus.mounted)
            put("vault_hw_tier", vaultStatus.hardwareTier)
            put("ime_numeric_metrics", imeMetricsObj)
            put("ime_runtime_diag", imeRuntimeObj)
            put("voice_diag", voiceDiagObj)
            put("pixel_board_diag", pixelDiagObj)
        }
        return root.toString(2)
    }

    private fun showInspectableDebugReportDialog() {
        if (!busy.compareAndSet(false, true)) return
        runCatching {
            auditExecutor.execute {
                val jsonText = try {
                    buildZeroPiiJson()
                } catch (_: Throwable) {
                    busy.set(false)
                    return@execute
                }
                val posted = runCatching {
                    activity.runOnUiThread {
                        try {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            val container = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                setPadding(dp(18f), dp(8f), dp(18f), dp(4f))
                            }
                            val maxScrollPx = (activity.resources.displayMetrics.heightPixels * 0.42f)
                                .toInt()
                                .coerceIn(dp(180f), dp(360f))
                            val sv = object : ScrollView(activity) {
                                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                                    val cappedHeightSpec = MeasureSpec.makeMeasureSpec(maxScrollPx, MeasureSpec.AT_MOST)
                                    super.onMeasure(widthMeasureSpec, cappedHeightSpec)
                                }
                            }
                            val tv = TextView(activity).apply {
                                text = jsonText
                                typeface = Typeface.MONOSPACE
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setTextIsSelectable(true)
                            }
                            sv.addView(tv)
                            val githubLink = TextView(activity).apply {
                                text = AppI18n.t("debug.dlg.github_link", "進階：複製並改用 GitHub Issues 回報 ↗")
                                gravity = Gravity.CENTER_HORIZONTAL
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                typeface = Typeface.DEFAULT_BOLD
                                setPadding(dp(4f), dp(10f), dp(4f), dp(4f))
                            }
                            container.addView(
                                sv,
                                LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                ),
                            )
                            container.addView(
                                githubLink,
                                LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                ),
                            )

                            var createdDialog: AlertDialog? = null
                            githubLink.setOnClickListener {
                                copyText("Keyboard-Wander Zero-PII Debug", jsonText)
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    AppI18n.t("debug.dlg.toast_gh_copied", "已複製零個資診斷 JSON，可直接貼入 GitHub Issue"),
                                    Toast.LENGTH_LONG,
                                )
                                createdDialog?.dismiss()
                                val issueUrl = "https://github.com/galaxy-luke/keyboardwander/issues/new?title=" +
                                    Uri.encode("[Bug Report] Keyboard-Wander Diagnostic") +
                                    "&body=" + Uri.encode("```json\n$jsonText\n```\n\nSteps to reproduce:")
                                openExternalBrowserUrl(activity, issueUrl, fallbackLabel = "GitHub Issues")
                            }
                            createdDialog = SettingsFeedbackGuard.showDialog(activity) {
                                AlertDialog.Builder(activity)
                                    .setTitle(AppI18n.t("debug.dlg.title", "零個資診斷報告（請先親眼確認）"))
                                    .setMessage(AppI18n.t("debug.dlg.msg", "以下即為完整技術資料，絕無任何打字內容、個人字典、剪貼簿或帳號資訊："))
                                    .setView(container)
                                    .setPositiveButton(AppI18n.t("debug.dlg.btn_web", "複製並開官網回報")) { _, _ ->
                                        val ok = copyText("Keyboard-Wander Zero-PII Debug", jsonText)
                                        SettingsFeedbackGuard.showToast(
                                            activity,
                                            if (ok) {
                                                AppI18n.t("debug.dlg.toast_web_copied", "已複製零個資診斷 JSON，可直接貼入官網「聯絡我們」表單")
                                            } else {
                                                AppI18n.t("debug.dlg.toast_manual_copy", "自動複製失敗，請長按 JSON 文字手動複製")
                                            },
                                            Toast.LENGTH_LONG,
                                        )
                                        openExternalBrowserUrl(activity, OfficialLinks.localizedContactUrl())
                                    }
                                    .setNeutralButton(AppI18n.t("debug.dlg.btn_copy_only", "僅複製 JSON")) { _, _ ->
                                        val ok = copyText("Keyboard-Wander Zero-PII Debug", jsonText)
                                        SettingsFeedbackGuard.showToast(
                                            activity,
                                            if (ok) {
                                                AppI18n.t("debug.dlg.toast_copied_short", "已複製診斷 JSON")
                                            } else {
                                                AppI18n.t("debug.dlg.toast_manual_copy", "自動複製失敗，請長按 JSON 文字手動複製")
                                            },
                                            if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
                                        )
                                    }
                                    .setNegativeButton(AppI18n.t("common.close", "關閉"), null)
                                    .create()
                            }
                        } finally {
                            busy.set(false)
                        }
                    }
                    true
                }.getOrDefault(false)
                if (!posted) {
                    busy.set(false)
                }
            }
        }.onFailure { busy.set(false) }
    }

    private fun copyText(label: String, text: String): Boolean {
        val cm = (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?: (activity.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?: return false
        return runCatching {
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        }.getOrDefault(false)
    }
}
