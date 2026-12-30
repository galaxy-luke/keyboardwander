package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import java.util.concurrent.Executor

/**
 * 100% Offline Third-Party Open-Source & Proprietary SDK License Viewer (:app-settings only).
 * Lazily reads and parses assets/notices/THIRD-PARTY-NOTICES.txt off the main thread on first
 * expansion so SettingsActivity.onCreate() performs zero blocking asset I/O.
 */
class ThirdPartyNoticesSection(
    private val activity: Activity,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val paletteProvider: () -> ImeThemePalette,
) {
    private data class NoticeEntry(
        val component: String,
        val license: String,
        val copyright: String,
        val homepage: String,
        val body: String,
    )

    companion object {
        private const val ASSET_PATH = "notices/THIRD-PARTY-NOTICES.txt"
        private const val ENTRY_SEP = "================================================================================"
        private const val BODY_SEP = "--------------------------------------------------------------------------------"
    }

    private var container: LinearLayout? = null
    private var loadingStarted = false
    @Volatile private var cachedRawText: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun buildInto(parent: LinearLayout) {
        container = parent
        val loadingTv = TextView(activity).apply {
            text = AppI18n.t("notices.loading", "展開後自動載入內建授權全文…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4f), 0, dp(4f))
        }
        themeAppliers.add { p -> loadingTv.setTextColor(p.appTextSecondary) }
        parent.addView(loadingTv)
    }

    /** Loads & renders the bundled notices asynchronously the first time the accordion opens. */
    fun ensureLoadedAsync(ioExecutor: Executor) {
        val parent = container ?: return
        if (loadingStarted) return
        loadingStarted = true
        ioExecutor.execute {
            val raw = runCatching {
                activity.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrDefault(AppI18n.tf("notices.load_fail", "無法載入內建授權聲明檔（{path}）。", "path" to ASSET_PATH))
            cachedRawText = raw
            val parsed = parseNotices(raw)
            mainHandler.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    renderLoaded(parent, raw, parsed)
                }
            }
        }
    }

    private fun renderLoaded(parent: LinearLayout, rawNoticeText: String, entries: List<NoticeEntry>) {
        parent.removeAllViews()
        val versionLabel = runCatching {
            val pi = activity.packageManager.getPackageInfo(activity.packageName, 0)
            "v${pi.versionName ?: "1.0"} (${pi.longVersionCode})"
        }.getOrDefault("v1.0")

        val metaTv = TextView(activity).apply {
            text = AppI18n.tf("notices.meta", "鍵盤漫遊 Keyboard-Wander · {pkg} · {ver}", "pkg" to activity.packageName, "ver" to versionLabel)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6f))
        }
        val metaApplier: (ImeThemePalette) -> Unit = { p -> metaTv.setTextColor(p.appTextPrimary) }
        themeAppliers.add(metaApplier)
        parent.addView(metaTv)

        val introTv = TextView(activity).apply {
            text = AppI18n.t("notices.intro", "本軟體整合以下第三方開源專案與軟體開發套件（SDK），其版權歸屬與授權條款全文已隨本 App 離線內建。點擊各項目可檢視完整版權宣告與原始授權全文：")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(10f))
        }
        val introApplier: (ImeThemePalette) -> Unit = { p -> introTv.setTextColor(p.appTextSecondary) }
        themeAppliers.add(introApplier)
        parent.addView(introTv)

        val rowAppliers = ArrayList<(ImeThemePalette) -> Unit>(entries.size + 3)
        rowAppliers.add(metaApplier)
        rowAppliers.add(introApplier)

        for (entry in entries) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8f) }
                isClickable = true
                isFocusable = true
                setOnClickListener { showNoticeDialog(entry.component, buildEntryFullText(entry)) }
            }

            val topLine = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleTv = TextView(activity).apply {
                text = entry.component
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val chevronTv = TextView(activity).apply {
                text = AppI18n.t("notices.full_text_btn", "全文 ▸")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8f), 0, 0, 0)
            }
            topLine.addView(titleTv)
            topLine.addView(chevronTv)

            val subTv = TextView(activity).apply {
                text = "${entry.license}\n${entry.copyright}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, dp(3f), 0, 0)
            }

            row.addView(topLine)
            row.addView(subTv)

            val rowApplier: (ImeThemePalette) -> Unit = { p ->
                row.background = GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
                titleTv.setTextColor(p.appTextPrimary)
                chevronTv.setTextColor(p.accentBg)
                subTv.setTextColor(p.appTextSecondary)
            }
            themeAppliers.add(rowApplier)
            rowAppliers.add(rowApplier)
            parent.addView(row)
        }

        val fullDocBtn = TextView(activity).apply {
            text = AppI18n.t("notices.view_merged", "檢視完整合併授權檔（THIRD-PARTY-NOTICES.txt）")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4f) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                showNoticeDialog("THIRD-PARTY-NOTICES.txt", cachedRawText ?: rawNoticeText)
            }
        }
        val btnApplier: (ImeThemePalette) -> Unit = { p ->
            fullDocBtn.background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
                setColor(p.appBg)
                setStroke(dp(1f), p.accentBg)
            }
            fullDocBtn.setTextColor(p.appTextPrimary)
        }
        themeAppliers.add(btnApplier)
        rowAppliers.add(btnApplier)
        parent.addView(fullDocBtn)

        val currentPalette = paletteProvider()
        for (applier in rowAppliers) {
            applier(currentPalette)
        }
    }

    private fun buildEntryFullText(e: NoticeEntry): String = buildString {
        appendLine(AppI18n.tf("notices.fld_component", "元件名稱：{val}", "val" to e.component))
        appendLine(AppI18n.tf("notices.fld_license", "授權條款：{val}", "val" to e.license))
        appendLine(AppI18n.tf("notices.fld_copyright", "版權宣告：{val}", "val" to e.copyright))
        if (e.homepage.isNotBlank()) {
            appendLine(AppI18n.tf("notices.fld_homepage", "專案來源：{val}", "val" to e.homepage))
        }
        appendLine()
        appendLine(BODY_SEP)
        appendLine()
        append(e.body)
    }

    private fun showNoticeDialog(title: String, content: String) {
        val tv = TextView(activity).apply {
            text = content
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(activity).apply {
            addView(tv)
        }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton(AppI18n.t("common.close", "關閉"), null)
            .show()
    }

    private fun parseNotices(raw: String): List<NoticeEntry> {
        val sections = raw.split(ENTRY_SEP).drop(1)
        val out = ArrayList<NoticeEntry>(sections.size)
        for (sec in sections) {
            val trimmed = sec.trim()
            if (trimmed.isEmpty()) continue
            val splitIdx = trimmed.indexOf(BODY_SEP)
            val header = if (splitIdx >= 0) trimmed.substring(0, splitIdx) else trimmed
            val body = if (splitIdx >= 0) trimmed.substring(splitIdx + BODY_SEP.length).trim() else ""
            var component = ""
            var license = ""
            var copyright = ""
            var homepage = ""
            for (line in header.lineSequence()) {
                when {
                    line.startsWith("Component:") -> component = line.removePrefix("Component:").trim()
                    line.startsWith("License:") -> license = line.removePrefix("License:").trim()
                    line.startsWith("Copyright:") -> copyright = line.removePrefix("Copyright:").trim()
                    line.startsWith("Homepage:") -> homepage = line.removePrefix("Homepage:").trim()
                }
            }
            if (component.isNotEmpty()) {
                out.add(NoticeEntry(component, license, copyright, homepage, body))
            }
        }
        return out
    }

    private fun dp(v: Float): Int = (v * activity.resources.displayMetrics.density).toInt()
}
