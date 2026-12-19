package com.keyboardwander.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.ImeThemePalette

/**
 * Canonical HTTPS endpoints for official website navigation and user-initiated issue reporting.
 */
object OfficialLinks {
    const val WEBSITE_URL = "https://keyboardwander.kiliancraft.com"
    const val CONTACT_URL = "https://keyboardwander.kiliancraft.com/#contact"
    const val PRIVACY_URL = "https://keyboardwander.kiliancraft.com/privacy"
    const val TERMS_URL = "https://keyboardwander.kiliancraft.com/terms"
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
            "找不到可用的瀏覽器，請手動前往：$fallbackLabel",
            Toast.LENGTH_LONG,
        )
    }
}

/**
 * Plan A: Official Website & Contact Us card rendered at the bottom of the Gesture Guide tab.
 * Uses external browser Intents only; the Sponsor tab stays strictly free of external links.
 */
internal class OfficialLinksSection(
    private val activity: Activity,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
) {
    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        val contactCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(12f))
            background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6f)
                bottomMargin = dp(14f)
            }
        }
        val contactTitle = TextView(activity).apply {
            text = "官方網站 ＆ 問題回報"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val contactDesc = TextView(activity).apply {
            text = "遇到使用問題、功能建議，或需檢視完整隱私白皮書與最新版本公告，歡迎前往官網「聯絡我們」留言回報（以外部瀏覽器開啟，鍵盤本體維持物理零聯網）。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, dp(10f))
        }
        val contactPrimaryBtn = TextView(activity).apply {
            text = "前往官網「聯絡我們」回報 ↗"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(44f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.CONTACT_URL) }
        }
        val websiteSecondaryBtn = TextView(activity).apply {
            text = "開啟鍵盤漫遊官方網站 ↗"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(42f)
            setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.WEBSITE_URL) }
        }
        val legalRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val privacyLink = TextView(activity).apply {
            text = "隱私權政策 ↗"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.PRIVACY_URL) }
        }
        val legalDot = TextView(activity).apply {
            text = "·"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val termsLink = TextView(activity).apply {
            text = "使用條款與授權 ↗"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener { openExternalBrowserUrl(activity, OfficialLinks.TERMS_URL) }
        }
        legalRow.addView(privacyLink)
        legalRow.addView(legalDot)
        legalRow.addView(termsLink)

        contactCard.addView(contactTitle)
        contactCard.addView(contactDesc)
        contactCard.addView(
            contactPrimaryBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8f) },
        )
        contactCard.addView(
            websiteSecondaryBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        contactCard.addView(legalRow)

        themeAppliers.add { p ->
            (contactCard.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            contactTitle.setTextColor(p.appTextPrimary)
            contactDesc.setTextColor(p.appTextSecondary)
            contactPrimaryBtn.setTextColor(p.accentText)
            (contactPrimaryBtn.background as? GradientDrawable)?.setColor(p.accentBg)
            websiteSecondaryBtn.setTextColor(p.appTextPrimary)
            (websiteSecondaryBtn.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
            privacyLink.setTextColor(p.accentBg)
            legalDot.setTextColor(p.appTextSecondary)
            termsLink.setTextColor(p.accentBg)
        }
        parent.addView(contactCard)
    }
}
