package com.fongkey.settings

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
            text = "FongKey 承諾所有輸入法核心功能永久免費、零帳號、零訂閱陷阱、鍵盤本體永遠 0 聯網與 0 廣告。若您喜歡這份純粹隱私體驗，歡迎一次性小額贊助（未來上架商店後由 Google Play 一次性內購處理，贊助即隱藏設定頁下方非個人化橫幅）。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, dp(10f))
        }
        themeAppliers.add { p -> descTv.setTextColor(p.appTextSecondary) }
        parent.addView(descTv)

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
                                "目前為開發測試版（Debug Build），尚未串接正式商店結帳；正式上架 Google Play 後將直接呼叫 Play Billing 一次性內購流程，且鍵盤進程 (:ime) 永不引入任何金流或廣告程式碼。",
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

        // Strictly isolated non-personalized (npa=1) Settings-only banner container placeholder
        val npaSlot = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val npaLabel = TextView(activity).apply {
            text = "設定頁專屬非個人化廣告位 (AdMob npa=1 隔離區)"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val npaSub = TextView(activity).apply {
            text = "物理隔離於主 App 設定頁 · 鍵盤本體 (:ime) 0 廣告 SDK · 關閉跨 App 追蹤"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, dp(2f), 0, 0)
        }
        npaSlot.addView(npaLabel)
        npaSlot.addView(npaSub)
        themeAppliers.add { p ->
            npaLabel.setTextColor(p.appTextSecondary)
            npaSub.setTextColor(p.appTextSecondary)
            (npaSlot.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(npaSlot)
    }
}
