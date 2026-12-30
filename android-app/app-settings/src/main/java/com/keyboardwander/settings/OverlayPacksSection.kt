package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.coreffi.NativeCrypto
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService

/**
 * Modular Settings section for inspecting, locally importing (SAF), rolling back (1-click `.prev`),
 * and removing declarative `.fkdict` overlay packs (`TopicPack` / `DictPatch` / `NgramTable`).
 *
 * Security invariants:
 *  - Lives strictly inside `:app-settings` (zero download/write capability inside `:ime`).
 *  - Rejects tampered/truncated/ABI-mismatched files via `OverlayPackStore.inspectFkDict`
 *    (`FKDICT01` + bounds + `payload_sha256[8]`) and displays 512-bit `BLAKE3` / `SHA-512` audit prefixes.
 *  - Zero executable code; `:ime` mounts packs read-only (`mmap(PROT_READ)`) only after device unlock.
 */
class OverlayPacksSection(
    private val activity: Activity,
    private val ioExecutor: ExecutorService,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val paletteProvider: () -> ImeThemePalette,
) {
    companion object {
        const val REQ_IMPORT_FKDICT = 4201
    }

    private lateinit var packListContainer: LinearLayout
    private val rollingBackPacks = HashSet<String>()

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        val descCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("overlay.title", "宣告式擴充詞包與錯詞熱修 (.fkdict)")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val descTv = TextView(activity).apply {
            text = AppI18n.t(
                "overlay.desc",
                "僅接受純資料型 FKDICT01（TopicPack / DictPatch / NgramTable，不含可執行程式碼）。匯入前強制校驗 payload_sha256 與 ABI，並計算顯示 BLAKE3/SHA-512 稽核指紋；鍵盤僅於解鎖後唯讀 mmap 掛載（0 KB 私有髒頁），且保留上一版供一鍵回滾。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, 0)
        }
        descCard.addView(titleTv)
        descCard.addView(descTv)
        themeAppliers.add { p ->
            titleTv.setTextColor(p.candPrimaryText)
            descTv.setTextColor(p.appTextPrimary)
            (descCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            descCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        val importBtn = TextView(activity).apply {
            text = AppI18n.t("overlay.btn.import", "從本機匯入並驗證 .fkdict 擴充包")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener { launchImportPicker() }
        }
        themeAppliers.add { p ->
            importBtn.setTextColor(p.accentText)
            (importBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        }
        parent.addView(
            importBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        packListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (packListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            packListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        ioExecutor.execute {
            runCatching {
                activity.cacheDir.listFiles()
                    ?.filter { it.isFile && it.name.startsWith("import_") && it.name.endsWith(".fkdict") }
                    ?.forEach { it.delete() }
            }
        }
        refresh()
    }

    fun refresh() {
        if (!::packListContainer.isInitialized) return
        ioExecutor.execute {
            val packs = OverlayPackStore.listInstalledPacks(activity.filesDir)
                .filterNot {
                    it.kind == OverlayPackStore.KIND_JA_KANJI ||
                        it.targetName.startsWith("lang_")
                }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                renderPacks(packs)
            }
        }
    }

    private fun renderPacks(packs: List<OverlayPackStore.InstalledPack>) {
        packListContainer.removeAllViews()
        val p = paletteProvider()
        if (packs.isEmpty()) {
            packListContainer.addView(
                TextView(activity).apply {
                    text = AppI18n.t("overlay.empty", "目前尚未掛載任何外部擴充詞包，鍵盤維持內建零拷貝靜態詞庫運作。")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                },
            )
            return
        }

        for (pack in packs) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
            val headerTv = TextView(activity).apply {
                text = "[${pack.localizedKindLabel()}] ${pack.targetName}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextPrimary)
            }
            val sizeKb = (pack.sizeBytes + 1023L) / 1024L
            val metaLines = buildString {
                append(sizeKb).append(" KB")
                if (pack.entryCount > 0) append(" · ").append(AppI18n.tf("overlay.meta.entries", "{count} 筆", "count" to pack.entryCount))
                if (pack.minAbiVersion > 0) append(" · ABI >= v").append(pack.minAbiVersion)
                if (pack.sha256PrefixHex.isNotEmpty()) append("\nSHA-256: ").append(pack.sha256PrefixHex).append("…")
                if (pack.blake3PrefixHex.isNotEmpty()) append(" · BLAKE3: ").append(pack.blake3PrefixHex).append("…")
                if (pack.sha512PrefixHex.isNotEmpty()) append("\nSHA-512: ").append(pack.sha512PrefixHex).append("…")
                if (pack.sourceUrl.isNotEmpty()) append('\n').append(AppI18n.tf("overlay.meta.source", "來源：{url}", "url" to pack.sourceUrl))
                append('\n').append(AppI18n.tf("overlay.meta.license", "授權：{lic}", "lic" to pack.licenseLabel))
            }
            val metaTv = TextView(activity).apply {
                text = metaLines
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                setLineSpacing(dp(1.5f).toFloat(), 1f)
                setTextColor(p.appTextSecondary)
                setPadding(0, dp(3f), 0, dp(6f))
            }
            val btnRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            if (pack.hasPrevious) {
                val rbBtn = TextView(activity).apply {
                    text = AppI18n.t("overlay.btn.rollback", "回滾上一版")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(p.accentBg)
                    setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(999f).toFloat()
                        setColor(p.candPrimaryBg)
                        setStroke(dp(1f), p.accentBg)
                    }
                    setOnClickListener {
                        if (!rollingBackPacks.add(pack.targetName)) return@setOnClickListener
                        ioExecutor.execute {
                            val ok = OverlayPackStore.rollbackPack(activity.filesDir, pack.targetName)
                            activity.runOnUiThread {
                                rollingBackPacks.remove(pack.targetName)
                                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    if (ok) {
                                        AppI18n.tf("overlay.toast.rolled_back", "已回滾 {name}，下次喚出鍵盤自動套用", "name" to pack.targetName)
                                    } else {
                                        AppI18n.t("overlay.toast.rollback_failed", "回滾失敗")
                                    },
                                )
                                refresh()
                            }
                        }
                    }
                }
                btnRow.addView(
                    rbBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8f)
                    },
                )
            }
            val rmBtn = TextView(activity).apply {
                text = AppI18n.t("overlay.btn.remove", "移除")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextSecondary)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(p.appSurface)
                    setStroke(dp(1f), p.appBorder)
                }
                setOnClickListener { confirmRemove(pack) }
            }
            btnRow.addView(rmBtn)
            card.addView(headerTv)
            card.addView(metaTv)
            card.addView(btnRow)
            packListContainer.addView(
                card,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                },
            )
        }
    }

    private fun confirmRemove(pack: OverlayPackStore.InstalledPack) {
        SettingsFeedbackGuard.showDialog(activity) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("overlay.dlg.rm_title", "移除擴充包"))
                .setMessage(
                    AppI18n.tf(
                        "overlay.dlg.rm_msg",
                        "確定要移除 {name}（含上一版回滾備份）嗎？下次喚出鍵盤時即會自動卸載。",
                        "name" to pack.targetName,
                    ),
                )
                .setPositiveButton(AppI18n.t("overlay.btn.remove", "移除")) { _, _ ->
                    ioExecutor.execute {
                        val ok = OverlayPackStore.removePack(activity.filesDir, pack.targetName)
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            SettingsFeedbackGuard.showToast(
                                activity,
                                if (ok) {
                                    AppI18n.tf("overlay.toast.removed", "已移除 {name}", "name" to pack.targetName)
                                } else {
                                    AppI18n.t("overlay.toast.remove_failed", "移除失敗")
                                },
                            )
                            refresh()
                        }
                    }
                }
                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                .create()
        }
    }

    private fun launchImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching { activity.startActivityForResult(intent, REQ_IMPORT_FKDICT) }
            .onFailure {
                SettingsFeedbackGuard.showToast(activity, AppI18n.t("overlay.err.no_picker", "無法開啟檔案選擇器"), Toast.LENGTH_SHORT)
            }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_IMPORT_FKDICT || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        inspectAndConfirmImport(uri)
    }

    private fun inspectAndConfirmImport(uri: Uri) {
        ioExecutor.execute {
            val tmpFile = File(activity.cacheDir, "import_${System.nanoTime()}.fkdict")
            try {
                val input = activity.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException(AppI18n.t("overlay.err.read_failed", "無法讀取選取檔案"))
                input.use { src ->
                    FileOutputStream(tmpFile).use { dst ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = src.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > OverlayPackStore.MAX_OVERLAY_BYTES) {
                                throw IllegalStateException(AppI18n.t("overlay.err.too_large", "檔案超過安全上限 (32 MB)"))
                            }
                            dst.write(buf, 0, n)
                        }
                        dst.flush()
                    }
                }
                val inspected = OverlayPackStore.inspectFkDict(tmpFile)
                if (inspected is OverlayPackStore.InspectResult.Invalid) {
                    tmpFile.delete()
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            SettingsFeedbackGuard.showToast(
                                activity,
                                AppI18n.tf("overlay.err.rejected", "拒收：{reason}", "reason" to inspected.reason),
                                Toast.LENGTH_LONG,
                            )
                        }
                    }
                    return@execute
                }
                val info = (inspected as OverlayPackStore.InspectResult.Valid).info
                if (info.kind == OverlayPackStore.KIND_JA_KANJI) {
                    tmpFile.delete()
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            SettingsFeedbackGuard.showToast(
                                activity,
                                AppI18n.t("overlay.err.ja_kanji_elsewhere", "日文漢字詞庫請至「多國語言鍵盤」分類管理"),
                                Toast.LENGTH_LONG,
                            )
                        }
                    }
                    return@execute
                }
                val blake3Hex = runCatching { NativeCrypto.blake3File512(tmpFile.absolutePath).orEmpty() }.getOrDefault("")
                val sha512Hex = runCatching { NativeCrypto.sha512File(tmpFile.absolutePath).orEmpty() }.getOrDefault("")
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) {
                        tmpFile.delete()
                        return@runOnUiThread
                    }
                    showInstallConfirmDialog(tmpFile, info, blake3Hex, sha512Hex)
                }
            } catch (t: Throwable) {
                tmpFile.delete()
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        SettingsFeedbackGuard.showToast(
                            activity,
                            AppI18n.tf("overlay.err.import_failed", "匯入失敗：{msg}", "msg" to (t.message ?: t.javaClass.simpleName)),
                            Toast.LENGTH_LONG,
                        )
                    }
                }
            }
        }
    }

    private fun showInstallConfirmDialog(
        tmpFile: File,
        info: OverlayPackStore.FkDictInfo,
        blake3Hex: String,
        sha512Hex: String,
    ) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(10f), dp(18f), dp(4f))
        }
        val summaryTv = TextView(activity).apply {
            text = buildString {
                append(AppI18n.tf("overlay.confirm.kind", "種類：{kind}", "kind" to info.localizedKindLabel())).append('\n')
                append(
                    AppI18n.tf(
                        "overlay.confirm.stats",
                        "筆數：{count} · 大小：{kb} KB",
                        "count" to info.entryCount,
                        "kb" to ((info.sizeBytes + 1023L) / 1024L),
                    ),
                ).append('\n')
                append(AppI18n.tf("overlay.confirm.abi", "ABI 需求：>= v{abi}（已通過相容性檢查）", "abi" to info.minAbiVersion)).append('\n')
                append("payload_sha256: ").append(info.sha256PrefixHex).append(" (PASS)\n")
                if (blake3Hex.isNotEmpty()) append("BLAKE3-512: ").append(blake3Hex.take(24)).append("…\n")
                if (sha512Hex.isNotEmpty()) append("SHA-512: ").append(sha512Hex.take(24)).append('…')
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        box.addView(summaryTv)

        var topicEt: EditText? = null
        if (info.kind == OverlayPackStore.KIND_TOPIC_PACK) {
            topicEt = EditText(activity).apply {
                hint = AppI18n.t("overlay.confirm.topic_hint", "主題 ID（僅英數與 _ -，例：tw_idioms）")
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                isSingleLine = true
            }
            box.addView(topicEt)
        }
        val defaultLicense = AppI18n.t("overlay.license.default", "本機匯入（請確認為寬鬆商用授權）")
        val licenseEt = EditText(activity).apply {
            hint = AppI18n.t("overlay.confirm.license_hint", "授權標籤（建議僅匯入 MIT / BSD / Apache / CC0）")
            setText(defaultLicense)
            isSingleLine = true
        }
        box.addView(licenseEt)

        var committed = false
        val dialog = SettingsFeedbackGuard.showDialog(activity) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("overlay.confirm.title", "確認掛載 FKDICT01 擴充包"))
                .setView(box)
                .setPositiveButton(AppI18n.t("overlay.confirm.ok", "驗證並掛載")) { _, _ ->
                    committed = true
                    val topicId = topicEt?.text?.toString().orEmpty()
                    val licenseLabel = licenseEt.text?.toString().orEmpty()
                        .ifBlank { defaultLicense }
                    ioExecutor.execute {
                        try {
                            val outcome = OverlayPackStore.installPackFromFile(
                                filesDir = activity.filesDir,
                                sourceFile = tmpFile,
                                topicId = topicId,
                                sourceUrl = "local-import",
                                licenseLabel = licenseLabel,
                                blake3Hex512 = blake3Hex,
                                sha512Hex = sha512Hex,
                            )
                            activity.runOnUiThread {
                                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                SettingsFeedbackGuard.showToast(activity, outcome.message, Toast.LENGTH_LONG)
                                refresh()
                            }
                        } finally {
                            tmpFile.delete()
                        }
                    }
                }
                .setNegativeButton(AppI18n.t("common.cancel", "取消")) { _, _ -> tmpFile.delete() }
                .create()
        }
        if (dialog == null) {
            tmpFile.delete()
        } else {
            dialog.setOnDismissListener { if (!committed) tmpFile.delete() }
        }
    }
}
