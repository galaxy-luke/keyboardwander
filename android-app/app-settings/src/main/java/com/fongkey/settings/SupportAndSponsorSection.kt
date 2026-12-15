package com.fongkey.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.fongkey.ipc.ImeThemePalette

/**
 * Strictly Main-App-Only (:app-settings) Ethical Monetization Section (AGENTS.md §3.1):
 *  - Zero AdMob / Play Billing SDKs linked into :ime (Gate 4B/4C1 physically enforced).
 *  - Tip Jar (One-Time Consumable IAP tiers — zero subscriptions, zero paywalled typing features).
 *  - Non-Personalized Banner Ad container (npa=1) strictly confined to Settings footer,
 *    automatically hidden once the user supports via Tip Jar.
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

    private val tiers = listOf(
        TipTier("fongkey_tip_coffee", "小杯美式", "NT\$ 50", "請開發者喝杯咖啡"),
        TipTier("fongkey_tip_boba", "台灣珍奶", "NT\$ 120", "支持詞庫與語音維護"),
        TipTier("fongkey_tip_armor", "頂級護航", "NT\$ 300", "贊助雙平台長期開源"),
    )

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        val descTv = TextView(activity).apply {
            text = "FongKey 承諾所有輸入法核心功能永久免費、零帳號、零訂閱陷阱、鍵盤本體永遠 0 聯網與 0 廣告。完整開源原始碼與第三方授權清單皆公開可稽核。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, dp(10f))
        }
        themeAppliers.add { p -> descTv.setTextColor(p.appTextSecondary) }
        parent.addView(descTv)

        val isDebuggable = (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            tiers.forEachIndexed { idx, tier ->
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
                    background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
                    setOnClickListener {
                        AlertDialog.Builder(activity)
                            .setTitle("感謝支持 FongKey（${tier.title}）")
                            .setMessage(
                                "商品編號：${tier.sku}\n" +
                                    "方案金額：${tier.priceLabel}（一次性贊助，絕無自動續訂）\n\n" +
                                    "待 Google Play Console 建立商品後即串接官方 Play Billing 一次性內購；鍵盤進程 (:ime) 永不引入任何金流或廣告程式碼。",
                            )
                            .setPositiveButton("了解") { _, _ ->
                                Toast.makeText(activity, "感謝您的支持！", Toast.LENGTH_SHORT).show()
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
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(3f), 0, dp(2f))
                }
                val subTv = TextView(activity).apply {
                    text = tier.subtitle
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    maxLines = 2
                }
                card.addView(titleTv)
                card.addView(priceTv)
                card.addView(subTv)

                themeAppliers.add { p ->
                    titleTv.setTextColor(p.appTextPrimary)
                    priceTv.setTextColor(p.accentBg)
                    subTv.setTextColor(p.appTextSecondary)
                    (card.background as? GradientDrawable)?.apply {
                        setColor(p.appBg)
                        setStroke(dp(1f), p.appBorder)
                    }
                }

                row.addView(
                    card,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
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
        }

        // Release-safe privacy & open-source provenance card (zero placeholder ads / zero Debug copy)
        val pledgeBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/galaxy-luke/FongKey")))
                }
            }
        }
        val pledgeLabel = TextView(activity).apply {
            text = "零個資物理隔離承諾 · 檢視 GitHub 開源專案"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val pledgeSub = TextView(activity).apply {
            text = "鍵盤進程 (:ime) 0 網路權限 · 0 廣告 SDK · 0 行為遙測"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, dp(2f), 0, 0)
        }
        pledgeBox.addView(pledgeLabel)
        pledgeBox.addView(pledgeSub)
        themeAppliers.add { p ->
            pledgeLabel.setTextColor(p.candPrimaryText)
            pledgeSub.setTextColor(p.appTextSecondary)
            (pledgeBox.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(pledgeBox)
    }
}
