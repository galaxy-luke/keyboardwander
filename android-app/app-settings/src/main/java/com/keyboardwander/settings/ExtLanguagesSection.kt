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
            text = "預設全不勾選時，鍵盤與 [中/En] 行為維持 100% 不變、零額外記憶體佔用。勾選任一語言後：\n• 短按 [中/En] 依序輪換中文、英文與已啟用語言\n• 長按 [中/En] 展開直選膠囊列（同時保留繁↔簡切換）\n• 全部語言均為純本機零聯網演算法，密碼框與未解鎖前維持安全防護。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        tipCard.addView(tipTv)
        themeAppliers.add { p ->
            (tipCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
            tipTv.setTextColor(p.candPrimaryText)
        }
        parent.addView(tipCard)

        val enabledSet = ExtLanguageCatalog.parseEnabledIds(currentPrefs.enabledExtLangsCsv).toSet()
        for (entry in ExtLanguageCatalog.SUPPORTED) {
            val sw = AdvancedSectionUi.addHairlineSwitchRow(
                context = activity,
                parent = parent,
                title = entry.displayName,
                subtitle = entry.scriptSummary,
                initial = entry.id in enabledSet,
                themeAppliers = themeAppliers,
                onChange = { checked ->
                    if (suppressCallbacks) return@addHairlineSwitchRow
                    toggleLanguage(entry.id, checked)
                },
            )
            switches[entry.id] = sw
        }

        buildJaKanjiPackCard(parent)

        val hintFooter = TextView(activity).apply {
            text = "說明：日文首版支援平假名／片假名／羅馬字即時切換（ra-men → らーめん / ラーメン）；長音 ー 可由 。 鍵上滑／長按、P 鍵長按或符號頁長按 — 直打。泰文／緬甸文／高棉文／寮文版面固定 4 排不疊加數字列。"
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
            text = "日文離線漢字詞庫（Google Mozc · BSD-3-Clause）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val statusTv = TextView(activity).apply {
            text = "狀態讀取中…"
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

        val cloudBtn = makeActionBtn("檢查雲端日文漢字詞庫 (~4 MB · BSD-3-Clause)", true) {
            checkAndDownloadJaPack()
        }
        jaCloudBtn = cloudBtn

        val importBtn = makeActionBtn("本機匯入 .fkdict", false) {
            if (!packOpBusy) launchLocalImportPicker()
        }
        jaImportBtn = importBtn

        val rollbackBtn = makeActionBtn("還原上一版", false) {
            rollbackJaPack()
        }.apply { visibility = android.view.View.GONE }
        jaRollbackBtn = rollbackBtn

        val removeBtn = makeActionBtn("移除詞庫", false) {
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
                        if (ok) "已還原上一版日文漢字詞庫" else "尚無可還原的舊版詞庫",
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
                .setTitle("移除日文漢字詞庫")
                .setMessage("確定要移除已下載的 Google Mozc 日文漢字詞庫嗎？移除後將自動退回純平／片假名模式（可隨時重新下載）。")
                .setPositiveButton("移除") { _, _ ->
                    if (packOpBusy) return@setPositiveButton
                    packOpBusy = true
                    setPackActionsEnabled(false)
                    ioExecutor.execute {
                        try {
                            val ok = OverlayPackStore.removePack(activity.filesDir, OverlayPackStore.LANG_JA_KANJI_NAME)
                            postUi {
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    if (ok) "已移除日文漢字詞庫（自動退回純假名模式）" else "移除失敗",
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
                .setNegativeButton("取消", null)
                .create()
        }
    }

    private fun checkAndDownloadJaPack() {
        if (packOpBusy) return
        packOpBusy = true
        setPackActionsEnabled(false)
        jaPackStatusTv?.text = "正在核驗 Ed25519 + ML-DSA-65 官方清單…"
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
                    val msg = "官方清單目前尚未發布日文漢字詞庫，可先使用純假名或本機匯入 .fkdict。"
                    postUi {
                        jaPackStatusTv?.text = msg
                        SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                    }
                    return@execute
                }
                postUi {
                    jaPackStatusTv?.text = "正在下載並執行 SHA-512 + BLAKE3-512 雙雜湊驗證…"
                }
                val tmp = ManifestUpdater.downloadAndVerifyLangPack(activity, entry)
                if (tmp == null) {
                    val msg = "日文漢字詞庫下載或雙雜湊校驗失敗，已自動捨棄暫存檔。"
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
                SettingsFeedbackGuard.showToast(activity, "無法開啟檔案選擇器", Toast.LENGTH_SHORT)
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
                    ?: throw IllegalStateException("無法讀取選取檔案")
                input.use { src ->
                    FileOutputStream(tmpFile).use { dst ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = src.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > OverlayPackStore.MAX_OVERLAY_BYTES) {
                                throw IllegalStateException("檔案超過安全上限 (32 MB)")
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
                            "此檔案為 kind=${info.kind}，非日文漢字詞庫（kind=${FkDictKind.JA_KANJI}）",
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
                    licenseLabel = "Google Mozc / BSD-3-Clause（本機匯入）",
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
                        "匯入失敗：${t.message ?: t.javaClass.simpleName}",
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
                    jaPackStatusTv?.text = "尚未安裝，日文目前以純平／片假名運作。"
                    jaRollbackBtn?.visibility = android.view.View.GONE
                    jaRemoveBtn?.visibility = android.view.View.GONE
                } else {
                    val mb = jaPack.sizeBytes / (1024.0 * 1024.0)
                    val mbText = "%.2f".format(mb)
                    jaPackStatusTv?.text = "已安裝（${jaPack.entryCount} 筆讀音 · $mbText MB · ${jaPack.licenseLabel}）"
                    jaRollbackBtn?.visibility = if (jaPack.hasPrevious) android.view.View.VISIBLE else android.view.View.GONE
                    jaRemoveBtn?.visibility = android.view.View.VISIBLE
                }
            }
        }
    }

    private fun toggleLanguage(langId: String, enabled: Boolean) {
        onMutatePrefs { cur ->
            val currentSet = ExtLanguageCatalog.parseEnabledIds(cur.enabledExtLangsCsv).toMutableSet()
            if (enabled) currentSet.add(langId) else currentSet.remove(langId)
            val ordered = ExtLanguageCatalog.SUPPORTED_IDS.filter { it in currentSet }
            val nextCsv = ordered.joinToString(",")
            val nextActive = ExtLanguageCatalog.sanitizeActiveId(cur.activeExtLang, ordered)
            cur.copy(
                enabledExtLangsCsv = nextCsv,
                activeExtLang = nextActive,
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
    }
}
