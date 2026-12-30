package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.coreffi.NativeCrypto
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.ipc.FkDictKind
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService

/**
 * Pure View-based settings section for opt-in external / Asian multilingual keyboards
 * and the optional BSD-3-Clause Google Mozc offline Japanese Kanji dictionary (`kind = 7`).
 * Strictly gated at mount time by `KwFeatureFlags.MULTILINGUAL`.
 */
internal class ExtLanguagesSection(
    private val activity: Activity,
    initialPrefs: KeyboardWanderPrefs,
    private val ioExecutor: ExecutorService,
    private val networkExecutor: ExecutorService,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
) {
    companion object {
        const val REQ_IMPORT_LANG_PACK = 4203
    }

    private val switches = LinkedHashMap<String, KeyboardWanderToggleSwitch>()
    private var suppressCallbacks: Boolean = false
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs
    private var capsuleChipsContainer: LinearLayout? = null
    private var capsuleCountTv: TextView? = null
    private var lastCapsuleSignature: String = ""
    private var latestPalette: ImeThemePalette? = null
    private var jaPackStatusTv: TextView? = null
    private var jaCloudBtn: TextView? = null
    private var jaImportBtn: TextView? = null
    private var jaRollbackBtn: TextView? = null
    private var jaRemoveBtn: TextView? = null
    private var packOpBusy: Boolean = false

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(activity, v)

    private fun isAlive(): Boolean = !activity.isFinishing && !activity.isDestroyed

    private fun postUi(block: () -> Unit) {
        activity.runOnUiThread {
            if (isAlive()) block()
        }
    }

    fun buildInto(parent: LinearLayout) {
        val tipCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4f)
                bottomMargin = dp(8f)
            }
        }
        val tipTv = TextView(activity).apply {
            text = AppI18n.t("ext.tip", "預設全不勾選時，鍵盤維持 100% 原生中英體驗（短按 [中/En] 切換中英、長按直接繁↔簡切換）。勾選任一外部語系（第 3 語系起）：\n• 左下切換鍵即時顯示「目前／下一個」順序（例如 繁/En → En/日 → 日/韓）\n• 長按展開上方完整語系列（繁中與簡中獨立分離）\n• 長按未放開前可直接在鍵盤上滑選「快選膠囊」（最多 5 個語系，預設繁中／簡中／En）\n• 全部語言均為純本機零聯網演算法，密碼框與未解鎖前維持安全防護。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        tipCard.addView(tipTv)
        themeAppliers.add { p ->
            latestPalette = p
            (tipCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
            tipTv.setTextColor(p.candPrimaryText)
        }
        parent.addView(tipCard)

        buildQuickCapsuleCard(parent)

        val enabledSet = ExtLanguageCatalog.parseEnabledIds(currentPrefs.enabledExtLangsCsv).toSet()
        fun addRegionHeader(label: String, topMarginDp: Float) {
            val hdr = TextView(activity).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(topMarginDp), 0, dp(4f))
            }
            themeAppliers.add { p -> hdr.setTextColor(p.candPrimaryText) }
            parent.addView(hdr)
        }
        fun addRegionSwitches(region: ExtLanguageCatalog.Region) {
            for (entry in ExtLanguageCatalog.SUPPORTED) {
                if (entry.region != region) continue
                val sw = AdvancedSectionUi.addHairlineSwitchRow(
                    context = activity,
                    parent = parent,
                    title = ExtLanguageCatalog.localizedDisplayName(entry),
                    subtitle = ExtLanguageCatalog.localizedScriptSummary(entry),
                    initial = entry.id in enabledSet,
                    themeAppliers = themeAppliers,
                    onChange = { checked ->
                        if (suppressCallbacks) return@addHairlineSwitchRow
                        toggleLanguage(entry.id, checked)
                    },
                )
                switches[entry.id] = sw
            }
        }
        addRegionHeader(AppI18n.t("ext.hdr.asia", "亞洲語系（9 國 · 12 種在地版面）"), 4f)
        addRegionSwitches(ExtLanguageCatalog.Region.ASIA)
        addRegionHeader(AppI18n.t("ext.hdr.europe", "歐洲大國語系（6 國 · 原生鍵位零負擔）"), 12f)
        addRegionSwitches(ExtLanguageCatalog.Region.EUROPE)

        buildJaKanjiPackCard(parent)

        val hintFooter = TextView(activity).apply {
            text = AppI18n.t("ext.footer", "說明：日文羅馬字與 12 鍵五十音滑動共用同一套離線 Google Mozc 漢字詞庫並支援長句自動轉換。12 鍵日文／韓文天地人／泰文／緬甸文／高棉文／寮文固定 4 排不疊加數字列；越南文 VNI 常駐 1–0 數字修飾列。歐洲 6 國均為零組字器原生鍵位，預設關閉零記憶體負擔。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT
            gravity = Gravity.START
            setPadding(0, dp(8f), 0, dp(2f))
        }
        themeAppliers.add { p -> hintFooter.setTextColor(p.appTextSecondary) }
        parent.addView(hintFooter)

        refreshPackStatus()
    }

    private fun buildJaKanjiPackCard(parent: LinearLayout) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10f) }
        }
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("ext.mozc.title", "日文離線漢字詞庫（Google Mozc · BSD-3-Clause）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val statusTv = TextView(activity).apply {
            text = AppI18n.t("common.loading_status", "狀態讀取中…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4f), 0, dp(8f))
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        jaPackStatusTv = statusTv

        fun makeActionBtn(label: String, isPrimary: Boolean, onClick: () -> Unit): TextView =
            TextView(activity).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
                background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                setOnClickListener { onClick() }
                themeAppliers.add { p ->
                    setTextColor(if (isPrimary) p.accentText else p.appTextPrimary)
                    (background as? GradientDrawable)?.apply {
                        setColor(if (isPrimary) p.accentBg else p.appSurface)
                        if (!isPrimary) setStroke(dp(1f), p.appBorder)
                    }
                }
            }

        val cloudBtn = makeActionBtn(AppI18n.t("ext.mozc.btn_cloud", "檢查雲端日文漢字詞庫 (~4 MB · BSD-3-Clause)"), true) {
            checkAndDownloadJaPack()
        }
        jaCloudBtn = cloudBtn

        val importBtn = makeActionBtn(AppI18n.t("ext.mozc.btn_import", "本機匯入 .fkdict"), false) {
            if (!packOpBusy) launchLocalImportPicker()
        }
        jaImportBtn = importBtn

        val rollbackBtn = makeActionBtn(AppI18n.t("ext.mozc.btn_rollback", "還原上一版"), false) {
            rollbackJaPack()
        }.apply { visibility = android.view.View.GONE }
        jaRollbackBtn = rollbackBtn

        val removeBtn = makeActionBtn(AppI18n.t("ext.mozc.btn_remove", "移除詞庫"), false) {
            confirmRemoveJaPack()
        }.apply { visibility = android.view.View.GONE }
        jaRemoveBtn = removeBtn

        val rowLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(6f) }
        val manageRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                rollbackBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) },
            )
            addView(removeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

        card.addView(titleTv)
        card.addView(statusTv)
        card.addView(cloudBtn, rowLp)
        card.addView(importBtn, rowLp)
        card.addView(manageRow)

        themeAppliers.add { p ->
            (card.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            titleTv.setTextColor(p.appTextPrimary)
            statusTv.setTextColor(p.appTextSecondary)
        }
        parent.addView(card)
    }

    private fun setPackActionsEnabled(enabled: Boolean) {
        jaCloudBtn?.isEnabled = enabled
        jaImportBtn?.isEnabled = enabled
        jaRollbackBtn?.isEnabled = enabled
        jaRemoveBtn?.isEnabled = enabled
    }

    private fun rollbackJaPack() {
        if (packOpBusy) return
        packOpBusy = true
        setPackActionsEnabled(false)
        ioExecutor.execute {
            try {
                val ok = OverlayPackStore.rollbackPack(activity.filesDir, OverlayPackStore.LANG_JA_KANJI_NAME)
                postUi {
                    SettingsFeedbackGuard.showToast(
                        activity,
                        if (ok) {
                            AppI18n.t("ext.mozc.rollback_ok", "已還原上一版日文漢字詞庫")
                        } else {
                            AppI18n.t("ext.mozc.rollback_none", "尚無可還原的舊版詞庫")
                        },
                        Toast.LENGTH_SHORT,
                    )
                    refreshPackStatus()
                }
            } finally {
                postUi {
                    packOpBusy = false
                    setPackActionsEnabled(true)
                }
            }
        }
    }

    private fun confirmRemoveJaPack() {
        if (packOpBusy || !isAlive()) return
        SettingsFeedbackGuard.showDialog(activity) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("ext.mozc.rm_title", "移除日文漢字詞庫"))
                .setMessage(AppI18n.t("ext.mozc.rm_msg", "確定要移除已下載的 Google Mozc 日文漢字詞庫嗎？移除後將自動退回純平／片假名模式（可隨時重新下載）。"))
                .setPositiveButton(AppI18n.t("ext.mozc.rm_pos", "移除")) { _, _ ->
                    if (packOpBusy) return@setPositiveButton
                    packOpBusy = true
                    setPackActionsEnabled(false)
                    ioExecutor.execute {
                        try {
                            val ok = OverlayPackStore.removePack(activity.filesDir, OverlayPackStore.LANG_JA_KANJI_NAME)
                            postUi {
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    if (ok) {
                                        AppI18n.t("ext.mozc.rm_ok", "已移除日文漢字詞庫（自動退回純假名模式）")
                                    } else {
                                        AppI18n.t("ext.mozc.rm_fail", "移除失敗")
                                    },
                                    Toast.LENGTH_SHORT,
                                )
                                refreshPackStatus()
                            }
                        } finally {
                            postUi {
                                packOpBusy = false
                                setPackActionsEnabled(true)
                            }
                        }
                    }
                }
                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                .create()
        }
    }

    private fun checkAndDownloadJaPack() {
        if (packOpBusy) return
        packOpBusy = true
        setPackActionsEnabled(false)
        jaPackStatusTv?.text = AppI18n.t("ext.mozc.checking", "正在核驗 Ed25519 + ML-DSA-65 官方清單…")
        networkExecutor.execute {
            try {
                val res = ManifestUpdater.fetchAndInspectManifest(
                    context = activity,
                    includeLangPacks = true,
                )
                if (!res.ok || !res.signatureVerified) {
                    postUi {
                        jaPackStatusTv?.text = res.message
                        SettingsFeedbackGuard.showToast(activity, res.message, Toast.LENGTH_LONG)
                    }
                    return@execute
                }
                val entry = res.langPacks.firstOrNull {
                    it.langId == "ja_romaji" && it.dictKind == FkDictKind.JA_KANJI
                }
                if (entry == null) {
                    val msg = AppI18n.t("ext.mozc.not_pub", "官方清單目前尚未發布日文漢字詞庫，可先使用純假名或本機匯入 .fkdict。")
                    postUi {
                        jaPackStatusTv?.text = msg
                        SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                    }
                    return@execute
                }
                postUi {
                    jaPackStatusTv?.text = AppI18n.t("ext.mozc.verifying", "正在下載並執行 SHA-512 + BLAKE3-512 雙雜湊驗證…")
                }
                val tmp = ManifestUpdater.downloadAndVerifyLangPack(activity, entry)
                if (tmp == null) {
                    val msg = AppI18n.t("ext.mozc.dl_fail", "日文漢字詞庫下載或雙雜湊校驗失敗，已自動捨棄暫存檔。")
                    postUi {
                        jaPackStatusTv?.text = msg
                        SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                    }
                    return@execute
                }
                try {
                    val outcome = OverlayPackStore.installPackFromFile(
                        filesDir = activity.filesDir,
                        sourceFile = tmp,
                        sourceUrl = entry.downloadUrl,
                        licenseLabel = entry.licenseLabel,
                        blake3Hex512 = entry.blake3Hex512,
                        sha512Hex = entry.sha512,
                    )
                    postUi {
                        SettingsFeedbackGuard.showToast(activity, outcome.message, Toast.LENGTH_LONG)
                        refreshPackStatus()
                    }
                } finally {
                    runCatching { tmp.delete() }
                }
            } finally {
                postUi {
                    packOpBusy = false
                    setPackActionsEnabled(true)
                }
            }
        }
    }

    private fun launchLocalImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching { activity.startActivityForResult(intent, REQ_IMPORT_LANG_PACK) }
            .onFailure {
                SettingsFeedbackGuard.showToast(
                    activity,
                    AppI18n.t("ext.import.picker_failed", "無法開啟檔案選擇器"),
                    Toast.LENGTH_SHORT,
                )
            }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_IMPORT_LANG_PACK || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        importFromUri(uri)
    }

    private fun importFromUri(uri: Uri) {
        if (packOpBusy) return
        packOpBusy = true
        setPackActionsEnabled(false)
        ioExecutor.execute {
            val tmpFile = File(activity.cacheDir, "import_lang_${System.nanoTime()}.fkdict")
            try {
                val input = activity.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException(AppI18n.t("ext.import.read_failed", "無法讀取選取檔案"))
                input.use { src ->
                    FileOutputStream(tmpFile).use { dst ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = src.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > OverlayPackStore.MAX_OVERLAY_BYTES) {
                                throw IllegalStateException(AppI18n.t("ext.import.size_limit", "檔案超過安全上限 (32 MB)"))
                            }
                            dst.write(buf, 0, n)
                        }
                        dst.flush()
                    }
                }
                val inspected = OverlayPackStore.inspectFkDict(tmpFile)
                val info = when (inspected) {
                    is OverlayPackStore.InspectResult.Invalid -> {
                        postUi {
                            SettingsFeedbackGuard.showToast(activity, inspected.reason, Toast.LENGTH_LONG)
                        }
                        return@execute
                    }
                    is OverlayPackStore.InspectResult.Valid -> inspected.info
                }
                if (info.kind != FkDictKind.JA_KANJI) {
                    postUi {
                        SettingsFeedbackGuard.showToast(
                            activity,
                            AppI18n.tf(
                                "ext.import.wrong_kind",
                                "此檔案為 kind={actual}，非日文漢字詞庫（kind={expected}）",
                                "actual" to info.kind,
                                "expected" to FkDictKind.JA_KANJI,
                            ),
                            Toast.LENGTH_LONG,
                        )
                    }
                    return@execute
                }
                val blake3 = NativeCrypto.blake3File512(tmpFile.absolutePath).orEmpty()
                val sha512 = NativeCrypto.sha512File(tmpFile.absolutePath).orEmpty()
                val outcome = OverlayPackStore.installPackFromFile(
                    filesDir = activity.filesDir,
                    sourceFile = tmpFile,
                    sourceUrl = "local-import",
                    licenseLabel = AppI18n.t("ext.ja.local_import_license", "Google Mozc / BSD-3-Clause（本機匯入）"),
                    blake3Hex512 = blake3,
                    sha512Hex = sha512,
                    preInspected = info,
                )
                postUi {
                    SettingsFeedbackGuard.showToast(activity, outcome.message, Toast.LENGTH_LONG)
                    refreshPackStatus()
                }
            } catch (t: Throwable) {
                postUi {
                    SettingsFeedbackGuard.showToast(
                        activity,
                        AppI18n.tf(
                            "ext.import.failed",
                            "匯入失敗：{msg}",
                            "msg" to (t.message ?: t.javaClass.simpleName),
                        ),
                        Toast.LENGTH_LONG,
                    )
                }
            } finally {
                runCatching { tmpFile.delete() }
                postUi {
                    packOpBusy = false
                    setPackActionsEnabled(true)
                }
            }
        }
    }

    fun refreshPackStatus() {
        if (jaPackStatusTv == null) return
        ioExecutor.execute {
            val jaPack = OverlayPackStore.listInstalledPacks(activity.filesDir)
                .firstOrNull { it.targetName == OverlayPackStore.LANG_JA_KANJI_NAME }
            postUi {
                if (jaPack == null) {
                    jaPackStatusTv?.text = AppI18n.t("ext.mozc.not_installed", "尚未安裝，日文（羅馬字與 12 鍵滑動）目前以純平／片假名運作。")
                    jaRollbackBtn?.visibility = android.view.View.GONE
                    jaRemoveBtn?.visibility = android.view.View.GONE
                } else {
                    val mb = jaPack.sizeBytes / (1024.0 * 1024.0)
                    val mbText = "%.2f".format(mb)
                    jaPackStatusTv?.text = AppI18n.tf(
                        "ext.mozc.installed",
                        "已安裝（{entries} 筆讀音 · {mb} MB · {lic}）",
                        "entries" to jaPack.entryCount,
                        "mb" to mbText,
                        "lic" to jaPack.licenseLabel,
                    )
                    jaRollbackBtn?.visibility = if (jaPack.hasPrevious) android.view.View.VISIBLE else android.view.View.GONE
                    jaRemoveBtn?.visibility = android.view.View.VISIBLE
                }
            }
        }
    }

    private fun buildQuickCapsuleCard(parent: LinearLayout) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(2f)
                bottomMargin = dp(8f)
            }
        }
        val hdrRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("ext.cap.title", "長按未放開快選膠囊（最多 5 個語系）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val countTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        capsuleCountTv = countTv
        hdrRow.addView(titleTv)
        hdrRow.addView(countTv)
        val descTv = TextView(activity).apply {
            text = AppI18n.t("ext.cap.desc", "勾選第 3 語系後生效；預設為繁中、簡中、En，可自行加入最多 5 個常駐快選。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(3f), 0, dp(6f))
        }
        val chipsContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        capsuleChipsContainer = chipsContainer
        card.addView(hdrRow)
        card.addView(descTv)
        card.addView(chipsContainer)
        themeAppliers.add { p ->
            latestPalette = p
            (card.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            titleTv.setTextColor(p.appTextPrimary)
            countTv.setTextColor(p.candPrimaryText)
            descTv.setTextColor(p.appTextSecondary)
            lastCapsuleSignature = ""
            rebuildQuickCapsuleChips(currentPrefs)
        }
        parent.addView(card)
        rebuildQuickCapsuleChips(currentPrefs)
    }

    private fun rebuildQuickCapsuleChips(prefs: KeyboardWanderPrefs) {
        val container = capsuleChipsContainer ?: return
        val enabledIds = ExtLanguageCatalog.parseEnabledIds(prefs.enabledExtLangsCsv)
        val availableIds = ExtLanguageCatalog.availableQuickCapsuleIds(enabledIds)
        val selectedIds = ExtLanguageCatalog.parseQuickCapsuleIds(prefs.quickLangCapsuleCsv, enabledIds)
        capsuleCountTv?.text = AppI18n.tf(
            "ext.cap.count",
            "已選 {count} / {max}",
            "count" to selectedIds.size,
            "max" to ExtLanguageCatalog.MAX_QUICK_CAPSULE_ITEMS,
        )
        val palette = latestPalette
        val sig = "$availableIds|$selectedIds|${palette?.accentBg ?: 0}"
        if (sig == lastCapsuleSignature) return
        lastCapsuleSignature = sig

        container.removeAllViews()
        val selectedSet = selectedIds.toSet()
        val chunks = availableIds.chunked(4)
        for ((rowIdx, chunk) in chunks.withIndex()) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (rowIdx > 0) topMargin = dp(6f) }
            }
            for ((colIdx, id) in chunk.withIndex()) {
                val label = ExtLanguageCatalog.localizedQuickCapsuleLabel(id) ?: id
                val chipSelected = id in selectedSet
                val chip = TextView(activity).apply {
                    text = if (chipSelected) "✓ $label" else label
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    minimumHeight = dp(44f)
                    isSelected = chipSelected
                    contentDescription = AppI18n.tf(
                        "ext.capsule.chip_cd",
                        "{label}，{state}",
                        "label" to label,
                        "state" to if (chipSelected) {
                            AppI18n.t("ext.capsule.added", "已加入快選膠囊")
                        } else {
                            AppI18n.t("ext.capsule.not_added", "未加入快選膠囊")
                        },
                    )
                    setPadding(dp(4f), dp(7f), dp(4f), dp(7f))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(999f).toFloat()
                        if (palette != null) {
                            setColor(if (chipSelected) palette.accentBg else palette.candPrimaryBg)
                            setStroke(dp(1f), if (chipSelected) palette.accentBg else palette.appBorder)
                        }
                    }
                    if (palette != null) {
                        setTextColor(if (chipSelected) palette.accentText else palette.appTextPrimary)
                    }
                    setOnClickListener { toggleQuickCapsuleLang(id) }
                }
                row.addView(
                    chip,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx < chunk.lastIndex) marginEnd = dp(6f)
                    },
                )
            }
            for (pad in chunk.size until 4) {
                row.addView(
                    android.view.View(activity),
                    LinearLayout.LayoutParams(0, 1, 1f).apply {
                        if (pad < 3) marginEnd = dp(6f)
                    },
                )
            }
            container.addView(row)
        }
    }

    private fun toggleQuickCapsuleLang(id: String) {
        val enabledIds = ExtLanguageCatalog.parseEnabledIds(currentPrefs.enabledExtLangsCsv)
        val currentSelected = ExtLanguageCatalog.parseQuickCapsuleIds(currentPrefs.quickLangCapsuleCsv, enabledIds)
        if (id in currentSelected) {
            if (currentSelected.size <= 1) {
                SettingsFeedbackGuard.showToast(activity, AppI18n.t("ext.cap.min_one", "至少保留 1 個快選語系"), Toast.LENGTH_SHORT)
                return
            }
        } else if (currentSelected.size >= ExtLanguageCatalog.MAX_QUICK_CAPSULE_ITEMS) {
            SettingsFeedbackGuard.showToast(
                activity,
                AppI18n.tf(
                    "ext.cap.max_err",
                    "長按快選膠囊最多選擇 {max} 個語系",
                    "max" to ExtLanguageCatalog.MAX_QUICK_CAPSULE_ITEMS,
                ),
                Toast.LENGTH_SHORT,
            )
            return
        }
        onMutatePrefs { cur ->
            val curEnabled = ExtLanguageCatalog.parseEnabledIds(cur.enabledExtLangsCsv)
            val list = ExtLanguageCatalog.parseQuickCapsuleIds(cur.quickLangCapsuleCsv, curEnabled).toMutableList()
            if (id in list) {
                if (list.size > 1) list.remove(id)
            } else if (list.size < ExtLanguageCatalog.MAX_QUICK_CAPSULE_ITEMS) {
                list.add(id)
            }
            cur.copy(quickLangCapsuleCsv = ExtLanguageCatalog.sanitizeQuickCapsuleCsv(list.joinToString(","), curEnabled))
        }
    }

    private fun toggleLanguage(langId: String, enabled: Boolean) {
        onMutatePrefs { cur ->
            val currentSet = ExtLanguageCatalog.parseEnabledIds(cur.enabledExtLangsCsv).toMutableSet()
            if (enabled) currentSet.add(langId) else currentSet.remove(langId)
            val ordered = ExtLanguageCatalog.SUPPORTED_IDS.filter { it in currentSet }
            val nextCsv = ordered.joinToString(",")
            val nextActive = ExtLanguageCatalog.sanitizeActiveId(cur.activeExtLang, ordered)
            val nextCapsule = ExtLanguageCatalog.sanitizeQuickCapsuleCsv(cur.quickLangCapsuleCsv, ordered)
            cur.copy(
                enabledExtLangsCsv = nextCsv,
                activeExtLang = nextActive,
                quickLangCapsuleCsv = nextCapsule,
            )
        }
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        val enabledSet = ExtLanguageCatalog.parseEnabledIds(prefs.enabledExtLangsCsv).toSet()
        suppressCallbacks = true
        try {
            for ((id, sw) in switches) {
                val want = id in enabledSet
                if (sw.isChecked != want) {
                    sw.isChecked = want
                }
            }
        } finally {
            suppressCallbacks = false
        }
        rebuildQuickCapsuleChips(prefs)
    }
}
