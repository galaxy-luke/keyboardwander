package com.keyboardwander.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.pixelboard.PixelBoardController
import com.keyboardwander.pixelboard.PixelBoardLimits
import com.keyboardwander.pixelboard.PixelPackParser
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService

/**
 * Hidden Developer-Mode settings section for `:pixel-board`.
 *
 * Visibility & Push Invariants:
 *  - Strictly hidden until the user enters `*7533967#` on the keyboard's numeric/symbol pad.
 *  - Disabled by default (`pixelBoardEnabled = false`).
 *  - Cloud pixel pack push checks (`ManifestUpdater.fetchAndInspectManifest(..., includePixelPacks = true)`)
 *    are strictly gated behind `pixelBoardDevUnlocked && pixelBoardEnabled`.
 */
class PixelBoardSettingsSection(
    private val activity: Activity,
    private val ioExecutor: ExecutorService,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val paletteProvider: () -> ImeThemePalette,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit,
) {
    companion object {
        const val REQ_IMPORT_PIXEL_PACK = 4202
    }

    private var rootCard: LinearLayout? = null
    private var enabledSwitch: KeyboardWanderToggleSwitch? = null
    private var statusTv: TextView? = null
    private var pushStatusTv: TextView? = null
    private var checkPushBtn: TextView? = null

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        rootCard = card

        val descTv = TextView(activity).apply {
            text = "開發者實驗功能（於數字鍵盤輸入 *7533967# 解鎖／切換）。內建 6 組點陣圖：小馬、台灣、聖誕樹、小鴨、機車、薩爾達(三角形)。僅於此開關開啟時才會顯示動畫並檢查雲端像素圖包推播；密碼框、裝甲態與隱身模式一律停用。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(8f))
        }
        card.addView(descTv)

        val initialPrefs = KeyboardWanderPrefs.load(activity)
        val sw = AdvancedSectionUi.addHairlineSwitchRow(
            context = activity,
            parent = card,
            title = "啟用像素白板與推播接收",
            subtitle = "關閉時停止點陣觸發，且不會接收雲端像素圖包推播",
            initial = initialPrefs.pixelBoardEnabled,
            themeAppliers = themeAppliers,
        ) { enabled ->
            onMutatePrefs { it.copy(pixelBoardEnabled = enabled) }
            refresh()
        }
        enabledSwitch = sw

        val sTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8f), 0, dp(6f))
        }
        statusTv = sTv
        card.addView(sTv)

        val importBtn = makeActionBtn("匯入本機 .kwpixel.json 圖包", primary = true) {
            launchImportPicker()
        }
        card.addView(importBtn, btnParams())

        val clearBtn = makeActionBtn("清除自訂圖包（恢復預設 6 款）", primary = false) {
            clearCustomPack()
        }
        card.addView(clearBtn, btnParams())

        val pushBtn = makeActionBtn("檢查雲端像素圖包推播", primary = false) {
            checkPixelPackUpdates()
        }
        checkPushBtn = pushBtn
        card.addView(pushBtn, btnParams())

        val pTv = TextView(activity).apply {
            text = "尚未檢查雲端像素圖包推播。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, dp(8f))
        }
        pushStatusTv = pTv
        card.addView(pTv)

        val lockBtn = makeActionBtn("關閉並隱藏開發者模式", primary = false) {
            onMutatePrefs { it.copy(pixelBoardEnabled = false, pixelBoardDevUnlocked = false) }
            Toast.makeText(activity, "已關閉並隱藏像素白板（可再於數字鍵盤輸入 *7533967# 開啟）", Toast.LENGTH_SHORT).show()
            onVisibilityChanged(false)
        }
        card.addView(lockBtn, btnParams())

        themeAppliers.add { p ->
            descTv.setTextColor(p.appTextSecondary)
            sTv.setTextColor(p.appTextPrimary)
            pTv.setTextColor(p.appTextSecondary)
            (card.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }

        parent.addView(card)
        refresh()
    }

    private fun btnParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = dp(6f)
        }

    private fun makeActionBtn(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            setOnClickListener { onClick() }
            themeAppliers.add { p ->
                if (primary) {
                    setTextColor(p.accentText)
                    (background as? GradientDrawable)?.setColor(p.accentBg)
                } else {
                    setTextColor(p.appTextPrimary)
                    (background as? GradientDrawable)?.apply {
                        setColor(p.appBg)
                        setStroke(dp(1f), p.appBorder)
                    }
                }
            }
        }

    fun refresh() {
        val prefs = KeyboardWanderPrefs.load(activity)
        val unlocked = prefs.pixelBoardDevUnlocked
        onVisibilityChanged(unlocked)
        enabledSwitch?.let { sw ->
            if (sw.isChecked != prefs.pixelBoardEnabled) sw.isChecked = prefs.pixelBoardEnabled
        }
        val customSummary = PixelBoardController.readCustomPackSummary(activity)
        statusTv?.text = if (customSummary != null) {
            "目前狀態：${if (prefs.pixelBoardEnabled) "已啟用" else "已暫停"} · 自訂圖包已載入：$customSummary"
        } else {
            "目前狀態：${if (prefs.pixelBoardEnabled) "已啟用" else "已暫停"} · 僅使用內建 6 款（小馬／台灣／聖誕樹／小鴨／機車／薩爾達）"
        }
        checkPushBtn?.alpha = if (prefs.pixelBoardEnabled) 1f else 0.5f
    }

    private fun launchImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        runCatching { activity.startActivityForResult(intent, REQ_IMPORT_PIXEL_PACK) }
            .onFailure { Toast.makeText(activity, "無法開啟檔案選取器", Toast.LENGTH_SHORT).show() }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_IMPORT_PIXEL_PACK || resultCode != Activity.RESULT_OK) return
        val uri: Uri = data?.data ?: return
        ioExecutor.execute {
            val raw = runCatching {
                activity.contentResolver.openInputStream(uri)?.use { ins ->
                    val buf = ByteArray(PixelBoardLimits.MAX_PACK_BYTES + 1)
                    var total = 0
                    while (total < buf.size) {
                        val n = ins.read(buf, total, buf.size - total)
                        if (n <= 0) break
                        total += n
                    }
                    if (total > PixelBoardLimits.MAX_PACK_BYTES) return@use null
                    String(buf, 0, total, Charsets.UTF_8)
                }
            }.getOrNull()

            if (raw == null) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "讀取失敗或檔案超過 256 KiB 安全上限", Toast.LENGTH_LONG).show()
                }
                return@execute
            }

            val parsed = PixelPackParser.parse(raw)
            if (parsed.pack == null) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "格式驗證失敗：${parsed.error}", Toast.LENGTH_LONG).show()
                }
                return@execute
            }

            val saved = runCatching {
                val dir = PixelBoardController.deDir(activity)
                if (!dir.exists()) dir.mkdirs()
                val target = PixelBoardController.customPackFile(activity)
                val tmp = File(dir, "custom.${System.nanoTime()}.tmp")
                FileOutputStream(tmp).use { fos ->
                    fos.write(raw.toByteArray(Charsets.UTF_8))
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    error("rename_failed")
                }
                true
            }.getOrDefault(false)

            activity.runOnUiThread {
                if (saved) {
                    Toast.makeText(
                        activity,
                        "已匯入像素圖包：${parsed.pack!!.title}（${parsed.pack!!.items.size} 組）",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    Toast.makeText(activity, "寫入自訂圖包失敗", Toast.LENGTH_SHORT).show()
                }
                refresh()
            }
        }
    }

    private fun clearCustomPack() {
        ioExecutor.execute {
            runCatching { PixelBoardController.customPackFile(activity).delete() }
            activity.runOnUiThread {
                Toast.makeText(activity, "已清除自訂圖包，恢復預設 6 款點陣圖", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
    }

    private fun checkPixelPackUpdates() {
        val prefs = KeyboardWanderPrefs.load(activity)
        if (!prefs.pixelBoardDevUnlocked || !prefs.pixelBoardEnabled) {
            pushStatusTv?.text = "像素白板目前為關閉狀態，已依規定略過所有像素圖包推播檢查。"
            Toast.makeText(activity, "請先開啟「啟用像素白板與推播接收」", Toast.LENGTH_SHORT).show()
            return
        }
        pushStatusTv?.text = "正在檢查已簽章的雲端像素圖包清單…"
        ioExecutor.execute {
            val res = ManifestUpdater.fetchAndInspectManifest(
                context = activity,
                includePixelPacks = true,
            )
            activity.runOnUiThread {
                val msg = if (res.pixelPacks.isNotEmpty()) {
                    val list = res.pixelPacks.joinToString("\n") { "• ${it.title}（${it.packId} v${it.version}）" }
                    "收到 ${res.pixelPacks.size} 個已核驗像素圖包推播：\n$list"
                } else {
                    "${res.message}\n（目前無新的已核驗像素圖包推播）"
                }
                pushStatusTv?.text = msg
            }
        }
    }
}
