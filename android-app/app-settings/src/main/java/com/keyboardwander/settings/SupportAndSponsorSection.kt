package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.ImeThemePalette

/**
 * Strictly Main-App-Only (:app-settings) Ethical Sponsor & Security Pledge Section (AGENTS.md §3.1):
 *  - Zero AdMob / Play Billing SDKs linked into :ime (Gate 4B/4C1 physically enforced).
 *  - High-contrast warm golden-amber palette so users recognize the Sponsor block at a single glance
 *    across all 22 light/dark themes.
 *  - Emphasizes verified authentic sources, 100% offline usage, zero cloud upload, and zero PII theft.
 */
class SupportAndSponsorSection(
    private val activity: Activity,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
) {
    data class TipTier(
        val sku: String,
        val title: String,
        val priceLabel: String,
        val subtitle: String,
    )

    companion object {
        data class SponsorStyle(
            val cardBg: Int,
            val cardBorder: Int,
            val titleText: Int,
            val bodyText: Int,
            val tileBg: Int,
            val tileBorder: Int,
            val priceText: Int,
            val tabIdleBg: Int,
            val tabIdleBorder: Int,
            val tabIdleText: Int,
            val tabActiveBg: Int,
            val tabActiveText: Int,
            val badgeBg: Int,
            val badgeBorder: Int,
            val badgeTitle: Int,
            val badgeBody: Int,
        )

        /** High-contrast warm golden-amber palette calibrated for both dark and light themes. */
        fun styleFor(p: ImeThemePalette): SponsorStyle = if (p.isDark) {
            SponsorStyle(
                cardBg = 0xFF281F0B.toInt(),
                cardBorder = 0xFFF59E0B.toInt(),
                titleText = 0xFFFDE68A.toInt(),
                bodyText = 0xFFEAD59A.toInt(),
                tileBg = 0xFF362A0F.toInt(),
                tileBorder = 0xFFD97706.toInt(),
                priceText = 0xFFFBBF24.toInt(),
                tabIdleBg = 0xFF33260B.toInt(),
                tabIdleBorder = 0xFFF59E0B.toInt(),
                tabIdleText = 0xFFFCD34D.toInt(),
                tabActiveBg = 0xFFF59E0B.toInt(),
                tabActiveText = 0xFF1A1200.toInt(),
                badgeBg = 0xFF1F1909.toInt(),
                badgeBorder = 0xFFB45309.toInt(),
                badgeTitle = 0xFFFDE68A.toInt(),
                badgeBody = 0xFFE5D29F.toInt(),
            )
        } else {
            SponsorStyle(
                cardBg = 0xFFFFFBEB.toInt(),
                cardBorder = 0xFFD97706.toInt(),
                titleText = 0xFF92400E.toInt(),
                bodyText = 0xFF78350F.toInt(),
                tileBg = 0xFFFFFFFF.toInt(),
                tileBorder = 0xFFF59E0B.toInt(),
                priceText = 0xFFB45309.toInt(),
                tabIdleBg = 0xFFFEF3C7.toInt(),
                tabIdleBorder = 0xFFD97706.toInt(),
                tabIdleText = 0xFF92400E.toInt(),
                tabActiveBg = 0xFFD97706.toInt(),
                tabActiveText = 0xFFFFFFFF.toInt(),
                badgeBg = 0xFFFEF3C7.toInt(),
                badgeBorder = 0xFFD97706.toInt(),
                badgeTitle = 0xFF78350F.toInt(),
                badgeBody = 0xFF92400E.toInt(),
            )
        }
    }

    private val tiers = listOf(
        TipTier("keyboardwander_tip_coffee", "小杯美式", "NT\$ 50", "請開發者喝杯咖啡"),
        TipTier("keyboardwander_tip_boba", "台灣珍奶", "NT\$ 120", "支持詞庫與語音維護"),
        TipTier("keyboardwander_tip_armor", "頂級護航", "NT\$ 300", "贊助雙平台長期維護"),
    )

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        val descTv = TextView(activity).apply {
            text = "Keyboard-Wander 承諾所有輸入法核心功能永久免費、零帳號、零訂閱陷阱、鍵盤本體永遠 0 聯網與 0 廣告。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, dp(10f))
        }
        themeAppliers.add { p -> descTv.setTextColor(styleFor(p).bodyText) }
        parent.addView(descTv)

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        tiers.forEachIndexed { idx, tier ->
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8f), dp(11f), dp(8f), dp(11f))
                background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
                setOnClickListener {
                    AlertDialog.Builder(activity)
                        .setTitle("感謝支持 Keyboard-Wander（${tier.title}）")
                        .setMessage(
                            "贊助方案：${tier.title}（${tier.priceLabel} · 一次性小額贊助，絕無自動續訂）\n\n" +
                                "商店一次性贊助結帳將於正式上架 Google Play 後自動啟用；本鍵盤所有核心功能永久免費、絕不鎖功能，且鍵盤本體永遠保持 100% 離線零網路。",
                        )
                        .setPositiveButton("感謝支持") { _, _ ->
                            Toast.makeText(activity, "非常感謝您對 Keyboard-Wander 的支持！", Toast.LENGTH_SHORT).show()
                        }
                        .show()
                }
            }
            val titleTv = TextView(activity).apply {
                text = tier.title
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val priceTv = TextView(activity).apply {
                text = tier.priceLabel
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(4f), 0, dp(3f))
            }
            val subTv = TextView(activity).apply {
                text = tier.subtitle
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                minLines = 2
                maxLines = 2
            }
            card.addView(titleTv)
            card.addView(priceTv)
            card.addView(subTv)

            themeAppliers.add { p ->
                val s = styleFor(p)
                titleTv.setTextColor(s.titleText)
                priceTv.setTextColor(s.priceText)
                subTv.setTextColor(s.bodyText)
                (card.background as? GradientDrawable)?.apply {
                    setColor(s.tileBg)
                    setStroke(dp(1.25f), s.tileBorder)
                }
            }

            row.addView(
                card,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx > 0) marginStart = dp(6f)
                },
            )
        }
        parent.addView(
            row,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            },
        )

        // Strict offline & verified-source privacy guarantee box
        val pledgeBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val pledgeTitle = TextView(activity).apply {
            text = "資料安全第一性原則 · 預設完全離線 · 絕不竊取個資"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val pledgeSub = TextView(activity).apply {
            text = "App 預設秉持資料安全第一性原則，所有離線模型與字典均來自官方指定來源並通過雜湊與雙簽章完整性驗證，可全程完全離線使用、絕不竊取任何個資；任何語音連線服務僅限於您依個人需求主動開啟「Google 系統語音辨識」時才會使用。"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(3f), 0, 0)
        }
        pledgeBox.addView(pledgeTitle)
        pledgeBox.addView(pledgeSub)
        themeAppliers.add { p ->
            val s = styleFor(p)
            pledgeTitle.setTextColor(s.badgeTitle)
            pledgeSub.setTextColor(s.badgeBody)
            (pledgeBox.background as? GradientDrawable)?.apply {
                setColor(s.badgeBg)
                setStroke(dp(1f), s.badgeBorder)
            }
        }
        parent.addView(pledgeBox)
    }
}
