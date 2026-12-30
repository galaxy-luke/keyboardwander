package com.keyboardwander.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.AppLocaleResolver
import com.keyboardwander.ipc.ImeThemePalette

/**
 * Canonical HTTPS endpoints for official website navigation and user-initiated issue reporting.
 */
object OfficialLinks {
    const val WEBSITE_URL = "https://keyboardwander.kiliancraft.com"
    const val CONTACT_URL = "https://keyboardwander.kiliancraft.com/#contact"
    const val PRIVACY_URL = "https://keyboardwander.kiliancraft.com/privacy"
    const val TERMS_URL = "https://keyboardwander.kiliancraft.com/terms"
    const val GITHUB_ISSUES_URL = "https://github.com/galaxy-luke/keyboardwander/issues"
    const val SUPPORT_EMAIL = "keyboardwander@kiliancraft.com"

    private fun prefixFor(slug: String): String {
        val norm = AppLocaleResolver.metaOf(slug).slug
        return if (norm == AppLocaleResolver.DEFAULT_ZH_TW) "" else "/$norm"
    }

    fun localizedWebsiteUrl(slug: String = AppI18n.activeSlug): String =
        if (prefixFor(slug).isEmpty()) WEBSITE_URL else "$WEBSITE_URL${prefixFor(slug)}/"

    fun localizedContactUrl(slug: String = AppI18n.activeSlug): String =
        if (prefixFor(slug).isEmpty()) CONTACT_URL else "$WEBSITE_URL${prefixFor(slug)}/#contact"

    fun localizedPrivacyUrl(slug: String = AppI18n.activeSlug): String =
        "$WEBSITE_URL${prefixFor(slug)}/privacy"

    fun localizedTermsUrl(slug: String = AppI18n.activeSlug): String =
        "$WEBSITE_URL${prefixFor(slug)}/terms"
}

/**
 * Opens an external HTTPS URL via the system browser and reports missing browser handlers
 * through [SettingsFeedbackGuard] to prevent stacked Toasts.
 */
internal fun openExternalBrowserUrl(
    activity: Activity,
    url: String,
    fallbackLabel: String = url,
) {
    runCatching {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        SettingsFeedbackGuard.showToast(
            activity,
            AppI18n.tf("official.no_browser", "找不到可用的瀏覽器，請手動前往：{url}", "url" to fallbackLabel),
            Toast.LENGTH_LONG,
        )
    }
}

/**
 * Dedicated Official Website & Support tab content (Tab 3: 官網).
 * Uses external browser Intents only (zero embedded WebView); keeps the Sponsor tab strictly free of external links.
 */
internal class OfficialLinksSection(
    private val activity: Activity,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
) {
    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        val mainCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(10f)
            }
        }
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("official.title", "鍵盤漫遊官方網站 ＆ 問題回報")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val descTv = TextView(activity).apply {
            text = AppI18n.t("official.desc", "檢視完整產品特色、更新公告與抗量子安全白皮書，或前往官網「聯絡我們」留言回報。以下皆透過系統外部瀏覽器開啟，App 不內嵌 WebView，鍵盤本體維持物理零聯網。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, dp(12f))
        }
        val websitePrimaryBtn = TextView(activity).apply {
            text = AppI18n.t("official.btn_website", "開啟鍵盤漫遊官方網站 ↗")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(44f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.localizedWebsiteUrl()) }
        }
        val contactSecondaryBtn = TextView(activity).apply {
            text = AppI18n.t("official.btn_contact", "前往官網「聯絡我們」回報問題 ↗")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(42f)
            setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.localizedContactUrl()) }
        }
        val githubSecondaryBtn = TextView(activity).apply {
            text = AppI18n.t("official.btn_github", "前往 GitHub Issues 問題追蹤 ↗")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(42f)
            setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.GITHUB_ISSUES_URL, "GitHub Issues") }
        }

        mainCard.addView(titleTv)
        mainCard.addView(descTv)
        mainCard.addView(
            websitePrimaryBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8f) },
        )
        mainCard.addView(
            contactSecondaryBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8f) },
        )
        mainCard.addView(
            githubSecondaryBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val infoCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(12f))
            background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(14f)
            }
        }
        val infoTitle = TextView(activity).apply {
            text = AppI18n.t("official.info_title", "官方聯絡資訊 ＆ 隱私條款")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val pkgInfo = runCatching { activity.packageManager.getPackageInfo(activity.packageName, 0) }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "unknown"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 0).toLong()
        }
        val metaTv = TextView(activity).apply {
            text = AppI18n.tf(
                "official.meta",
                "目前版本：v{ver} ({code})\n官方網站：{site}\n客服信箱：{email}\n提示：回報異常時可先至「進階 → 抗量子雙簽章更新核驗 ＆ 零個資回報」一鍵複製零個資診斷 JSON。",
                "ver" to versionName,
                "code" to versionCode,
                "site" to OfficialLinks.localizedWebsiteUrl(),
                "email" to OfficialLinks.SUPPORT_EMAIL,
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2.5f).toFloat(), 1f)
            setPadding(0, dp(6f), 0, dp(10f))
        }
        val copyEmailBtn = TextView(activity).apply {
            text = AppI18n.tf("official.copy_email", "複製客服信箱（{email}）", "email" to OfficialLinks.SUPPORT_EMAIL)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(40f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Keyboard-Wander Support Email", OfficialLinks.SUPPORT_EMAIL))
                SettingsFeedbackGuard.showToast(
                    activity,
                    AppI18n.tf("official.copied_email", "已複製客服信箱：{email}", "email" to OfficialLinks.SUPPORT_EMAIL),
                    Toast.LENGTH_SHORT,
                )
            }
        }
        val legalRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val privacyLink = TextView(activity).apply {
            text = AppI18n.t("official.privacy_link", "隱私權政策 ↗")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.localizedPrivacyUrl()) }
        }
        val legalDot = TextView(activity).apply {
            text = "·"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        val termsLink = TextView(activity).apply {
            text = AppI18n.t("official.terms_link", "使用條款與授權 ↗")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.localizedTermsUrl()) }
        }
        legalRow.addView(privacyLink)
        legalRow.addView(legalDot)
        legalRow.addView(termsLink)

        infoCard.addView(infoTitle)
        infoCard.addView(metaTv)
        infoCard.addView(
            copyEmailBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        infoCard.addView(legalRow)

        themeAppliers.add { p ->
            for (card in listOf(mainCard, infoCard)) {
                (card.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), p.appBorder)
                }
            }
            titleTv.setTextColor(p.appTextPrimary)
            descTv.setTextColor(p.appTextSecondary)
            websitePrimaryBtn.setTextColor(p.accentText)
            (websitePrimaryBtn.background as? GradientDrawable)?.setColor(p.accentBg)
            for (btn in listOf(contactSecondaryBtn, githubSecondaryBtn, copyEmailBtn)) {
                btn.setTextColor(p.appTextPrimary)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
            infoTitle.setTextColor(p.appTextPrimary)
            metaTv.setTextColor(p.appTextSecondary)
            privacyLink.setTextColor(p.accentBg)
            legalDot.setTextColor(p.appTextSecondary)
            termsLink.setTextColor(p.accentBg)
        }

        parent.addView(mainCard)
        parent.addView(infoCard)
    }
}
