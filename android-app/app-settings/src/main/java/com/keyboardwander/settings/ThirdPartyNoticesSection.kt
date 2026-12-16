package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.ImeThemePalette

/**
 * 100% Offline Third-Party Open-Source & Proprietary SDK License Viewer (:app-settings only).
 * Reads verbatim copyright notices and full license texts bundled inside the APK at
 * assets/notices/THIRD-PARTY-NOTICES.txt so redistributed binaries always carry complete notices
 * without requiring WebView or network access.
 */
class ThirdPartyNoticesSection(
    private val activity: Activity,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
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

    private val rawNoticeText: String by lazy {
        runCatching {
            activity.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("無法載入內建授權聲明檔（$ASSET_PATH）。")
    }

    private val entries: List<NoticeEntry> by lazy { parseNotices(rawNoticeText) }

    fun buildInto(parent: LinearLayout) {
        val versionLabel = runCatching {
            val pi = activity.packageManager.getPackageInfo(activity.packageName, 0)
            "v${pi.versionName ?: "1.0"} (${pi.longVersionCode})"
        }.getOrDefault("v1.0")

        val metaTv = TextView(activity).apply {
            text = "鍵盤漫遊 Keyboard-Wander · ${activity.packageName} · $versionLabel"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6f))
        }
        themeAppliers.add { p -> metaTv.setTextColor(p.appTextPrimary) }
        parent.addView(metaTv)

        val introTv = TextView(activity).apply {
            text = "本軟體整合以下第三方開源專案與軟體開發套件（SDK），其版權歸屬與授權條款全文已隨本 App 離線內建。點擊各項目可檢視完整版權宣告與原始授權全文："
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(10f))
        }
        themeAppliers.add { p -> introTv.setTextColor(p.appTextSecondary) }
        parent.addView(introTv)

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
                text = "全文 ▸"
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

            themeAppliers.add { p ->
                row.background = GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
                titleTv.setTextColor(p.appTextPrimary)
                chevronTv.setTextColor(p.accentBg)
                subTv.setTextColor(p.appTextSecondary)
            }
            parent.addView(row)
        }

        val fullDocBtn = TextView(activity).apply {
            text = "檢視完整合併授權檔（THIRD-PARTY-NOTICES.txt）"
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
                showNoticeDialog("THIRD-PARTY-NOTICES.txt", rawNoticeText)
            }
        }
        themeAppliers.add { p ->
            fullDocBtn.background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
                setColor(p.appBg)
                setStroke(dp(1f), p.accentBg)
            }
            fullDocBtn.setTextColor(p.appTextPrimary)
        }
        parent.addView(fullDocBtn)
    }

    private fun buildEntryFullText(e: NoticeEntry): String = buildString {
        appendLine("元件名稱：${e.component}")
        appendLine("授權條款：${e.license}")
        appendLine("版權宣告：${e.copyright}")
        if (e.homepage.isNotBlank()) {
            appendLine("專案來源：${e.homepage}")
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
            .setPositiveButton("關閉", null)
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
