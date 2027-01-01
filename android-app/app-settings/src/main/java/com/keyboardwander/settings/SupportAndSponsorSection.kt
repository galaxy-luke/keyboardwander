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
import android.widget.TextView
import android.widget.Toast
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Strictly Main-App-Only (:app-settings) Ethical Sponsor & Security Pledge Section (AGENTS.md §3.1):
 *  - Zero AdMob / Play Billing SDKs linked into :ime (Gate 4B/4C1 physically enforced).
 *  - Integrates Google Play Billing Library 9.2.1 consumable INAPP tips:
 *      - keyboardwander_tip_coffee (NT$ 50)
 *      - keyboardwander_tip_boba   (NT$ 120)
 *      - keyboardwander_tip_armor  (NT$ 300)
 *  - Automatically consumes completed INAPP purchases so supporters can tip again anytime and
 *    Play never auto-refunds unacknowledged purchases.
 *  - High-contrast warm golden-amber palette so users recognize the Sponsor block across all 22 themes.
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
                tabActiveBg = 0xFFB45309.toInt(),
                tabActiveText = 0xFFFFFFFF.toInt(),
                badgeBg = 0xFFFEF3C7.toInt(),
                badgeBorder = 0xFFD97706.toInt(),
                badgeTitle = 0xFF78350F.toInt(),
                badgeBody = 0xFF92400E.toInt(),
            )
        }
    }

    private val tiers = listOf(
        TipTier("keyboardwander_tip_coffee", "小杯美式", "TWD 50", "請開發者喝杯咖啡"),
        TipTier("keyboardwander_tip_boba", "台灣珍奶", "TWD 120", "支持詞庫與語音維護"),
        TipTier("keyboardwander_tip_armor", "頂級護航", "TWD 300", "贊助雙平台長期維護"),
    )

    private fun tierTitle(tier: TipTier): String = when (tier.sku) {
        "keyboardwander_tip_coffee" -> AppI18n.t("sponsor.tier.coffee.title", "小杯美式")
        "keyboardwander_tip_boba" -> AppI18n.t("sponsor.tier.boba.title", "台灣珍奶")
        else -> AppI18n.t("sponsor.tier.armor.title", "頂級護航")
    }

    private fun tierSubtitle(tier: TipTier): String = when (tier.sku) {
        "keyboardwander_tip_coffee" -> AppI18n.t("sponsor.tier.coffee.sub", "請開發者喝杯咖啡")
        "keyboardwander_tip_boba" -> AppI18n.t("sponsor.tier.boba.sub", "支持詞庫與語音維護")
        else -> AppI18n.t("sponsor.tier.armor.sub", "贊助雙平台長期維護")
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val priceViews = LinkedHashMap<String, TextView>()
    private val productDetailsMap = ConcurrentHashMap<String, ProductDetails>()
    private val consumingNotifyFlags = ConcurrentHashMap<String, AtomicBoolean>()

    @Volatile private var billingClient: BillingClient? = null
    @Volatile private var billingConnecting: Boolean = false
    @Volatile private var pendingTapRequest: TipTier? = null
    @Volatile private var destroyed: Boolean = false

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        activity.runOnUiThread {
            if (destroyed || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            when (billingResult.responseCode) {
                BillingClient.BillingResponseCode.OK -> {
                    val list = purchases.orEmpty()
                    if (list.isNotEmpty()) {
                        handlePurchases(list, notifyOnConsumed = true)
                    }
                }
                BillingClient.BillingResponseCode.USER_CANCELED -> {
                    SettingsFeedbackGuard.showToast(activity, AppI18n.t("sponsor.billing_canceled", "已取消本次贊助結帳"), Toast.LENGTH_SHORT)
                }
                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                    // Consume any lingering owned consumable purchase right away
                    queryAndConsumeExistingPurchases(notifyOnConsumed = true)
                }
                else -> {
                    val detail = billingResult.debugMessage.ifBlank {
                        AppI18n.tf("sponsor.err_code", "錯誤碼 {code}", "code" to billingResult.responseCode)
                    }
                    SettingsFeedbackGuard.showToast(
                        activity,
                        AppI18n.tf("sponsor.billing_incomplete", "Google Play 結帳未完成：{detail}", "detail" to detail),
                        Toast.LENGTH_LONG,
                    )
                }
            }
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    fun buildInto(parent: LinearLayout) {
        priceViews.clear()

        val descTv = TextView(activity).apply {
            text = AppI18n.t("sponsor.desc", "Keyboard-Wander 承諾所有輸入法核心功能永久免費、零帳號、零訂閱陷阱、鍵盤本體永遠 0 聯網與 0 廣告。")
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
                setOnClickListener { onTierClicked(tier) }
            }
            val titleTv = TextView(activity).apply {
                text = tierTitle(tier)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val priceTv = TextView(activity).apply {
                text = productDetailsMap[tier.sku]?.oneTimePurchaseOfferDetails?.formattedPrice ?: tier.priceLabel
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(4f), 0, dp(3f))
            }
            priceViews[tier.sku] = priceTv
            val subTv = TextView(activity).apply {
                text = tierSubtitle(tier)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                minLines = 2
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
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
            text = AppI18n.t("sponsor.pledge_title", "資料安全第一性原則 · 預設完全離線 · 絕不竊取個資")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val pledgeSub = TextView(activity).apply {
            text = AppI18n.t("sponsor.pledge_body", "App 預設秉持資料安全第一性原則，所有離線模型與字典均來自官方指定來源並通過雜湊與雙簽章完整性驗證，可全程完全離線使用、絕不竊取任何個資；任何語音連線服務僅限於您依個人需求主動開啟「Google 系統語音辨識」時才會使用。")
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

        ensureBillingConnected()
    }

    /** Starts Billing connection in background on Activity creation so settled PENDING tips are always consumed. */
    fun startBackgroundReconcile() {
        if (destroyed) return
        ensureBillingConnected()
    }

    fun onResume() {
        if (destroyed) return
        val client = billingClient
        if (client != null && client.isReady) {
            queryAndConsumeExistingPurchases(notifyOnConsumed = false)
            if (productDetailsMap.isEmpty()) {
                queryTipProducts()
            }
        } else {
            ensureBillingConnected()
        }
    }

    fun destroy() {
        destroyed = true
        pendingTapRequest = null
        mainHandler.removeCallbacksAndMessages(null)
        priceViews.clear()
        consumingNotifyFlags.clear()
        val client = billingClient
        billingClient = null
        runCatching { client?.endConnection() }
    }

    private fun onTierClicked(tier: TipTier) {
        if (destroyed) return
        val details = productDetailsMap[tier.sku]
        val client = billingClient
        if (details != null && client != null && client.isReady) {
            launchBillingForProduct(details, tier)
            return
        }
        pendingTapRequest = tier
        SettingsFeedbackGuard.showToast(
            activity,
            AppI18n.t("sponsor.connecting_play", "正在連線 Google Play 商店…"),
        )
        ensureBillingConnected()
    }

    private fun ensureBillingConnected() {
        if (destroyed) return
        val existing = billingClient
        if (existing != null && existing.isReady) {
            if (productDetailsMap.isEmpty() || pendingTapRequest != null) {
                queryTipProducts()
            }
            return
        }
        if (billingConnecting) return

        val client = existing ?: BillingClient.newBuilder(activity.applicationContext)
            .setListener(purchasesUpdatedListener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build(),
            )
            .enableAutoServiceReconnection()
            .build()
            .also { billingClient = it }

        billingConnecting = true
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                activity.runOnUiThread {
                    billingConnecting = false
                    if (destroyed || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        queryAndConsumeExistingPurchases(notifyOnConsumed = false)
                        queryTipProducts()
                    } else {
                        val requested = pendingTapRequest
                        pendingTapRequest = null
                        if (requested != null) {
                            showPlayUnavailableDialog(requested, billingResult.debugMessage)
                        }
                    }
                }
            }

            override fun onBillingServiceDisconnected() {
                activity.runOnUiThread {
                    billingConnecting = false
                }
            }
        })
    }

    private fun queryTipProducts() {
        val client = billingClient ?: return
        if (!client.isReady) return

        val productList = tiers.map { tier ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(tier.sku)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        client.queryProductDetailsAsync(params) { billingResult, queryProductDetailsResult ->
            if (destroyed) return@queryProductDetailsAsync
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                for (pd in queryProductDetailsResult.productDetailsList) {
                    productDetailsMap[pd.productId] = pd
                }
            }
            activity.runOnUiThread {
                if (destroyed || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                for (tier in tiers) {
                    val price = productDetailsMap[tier.sku]?.oneTimePurchaseOfferDetails?.formattedPrice
                    if (!price.isNullOrBlank()) {
                        priceViews[tier.sku]?.text = price
                    }
                }
                val requested = pendingTapRequest
                if (requested != null) {
                    pendingTapRequest = null
                    val pd = productDetailsMap[requested.sku]
                    if (pd != null) {
                        launchBillingForProduct(pd, requested)
                    } else {
                        showPlayUnavailableDialog(requested, billingResult.debugMessage)
                    }
                }
            }
        }
    }

    private fun launchBillingForProduct(details: ProductDetails, tier: TipTier) {
        val client = billingClient
        if (client == null || !client.isReady) {
            pendingTapRequest = tier
            ensureBillingConnected()
            return
        }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
            .build()
        val res = client.launchBillingFlow(activity, flowParams)
        if (res.responseCode != BillingClient.BillingResponseCode.OK &&
            res.responseCode != BillingClient.BillingResponseCode.USER_CANCELED
        ) {
            SettingsFeedbackGuard.showToast(
                activity,
                AppI18n.tf(
                    "sponsor.launch_fail",
                    "無法開啟 Google Play 結帳：{detail}",
                    "detail" to res.debugMessage.ifBlank { res.responseCode.toString() },
                ),
                Toast.LENGTH_LONG,
            )
        }
    }

    private fun queryAndConsumeExistingPurchases(notifyOnConsumed: Boolean) {
        val client = billingClient ?: return
        if (!client.isReady) return
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        client.queryPurchasesAsync(params) { billingResult, purchases ->
            if (destroyed || billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryPurchasesAsync
            if (purchases.isNotEmpty()) {
                handlePurchases(purchases, notifyOnConsumed = notifyOnConsumed)
            }
        }
    }

    private fun handlePurchases(purchases: List<Purchase>, notifyOnConsumed: Boolean) {
        val client = billingClient ?: return
        for (purchase in purchases) {
            when (purchase.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    val token = purchase.purchaseToken
                    val newFlag = AtomicBoolean(notifyOnConsumed)
                    val existing = consumingNotifyFlags.putIfAbsent(token, newFlag)
                    if (existing != null) {
                        // Upgrade notification flag if onResume() raced ahead of purchasesUpdatedListener
                        if (notifyOnConsumed) existing.set(true)
                        continue
                    }
                    consumePurchaseToken(client, token, newFlag, retryRemaining = 1)
                }
                Purchase.PurchaseState.PENDING -> {
                    if (notifyOnConsumed) {
                        activity.runOnUiThread {
                            if (!destroyed && !activity.isFinishing && !activity.isDestroyed) {
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    AppI18n.t("sponsor.pending", "贊助交易等待付款確認中（完成後將自動生效，不會重複扣款）"),
                                    Toast.LENGTH_LONG,
                                )
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
    }

    private fun consumePurchaseToken(
        client: BillingClient,
        token: String,
        notifyFlag: AtomicBoolean,
        retryRemaining: Int,
    ) {
        val consumeParams = ConsumeParams.newBuilder()
            .setPurchaseToken(token)
            .build()
        client.consumeAsync(consumeParams) { result, _ ->
            if (destroyed) {
                consumingNotifyFlags.remove(token)
                return@consumeAsync
            }
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                consumingNotifyFlags.remove(token)
                if (notifyFlag.get()) {
                    activity.runOnUiThread {
                        if (destroyed || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        SettingsFeedbackGuard.showDialog(activity) {
                            AlertDialog.Builder(activity)
                                .setTitle(AppI18n.t("sponsor.thanks_title", "感謝您支持 Keyboard-Wander！"))
                                .setMessage(
                                    AppI18n.t("sponsor.thanks_body", "您的一次性小額贊助已透過 Google Play 安全完成，絕無任何自動續訂或額外扣款。\n\n您的鼓勵是我們持續維護台灣注音、離線語音與抗量子隱私鍵盤的最大動力！"),
                                )
                                .setPositiveButton(AppI18n.t("sponsor.thanks_ok", "關閉"), null)
                                .create()
                        }
                    }
                }
            } else if (retryRemaining > 0) {
                mainHandler.postDelayed(
                    {
                        if (destroyed) {
                            consumingNotifyFlags.remove(token)
                            return@postDelayed
                        }
                        val activeClient = billingClient
                        if (activeClient != null && activeClient.isReady) {
                            consumePurchaseToken(activeClient, token, notifyFlag, retryRemaining - 1)
                        } else {
                            consumingNotifyFlags.remove(token)
                            notifyConsumeDelayedIfNeeded(notifyFlag)
                        }
                    },
                    2_500L,
                )
            } else {
                consumingNotifyFlags.remove(token)
                notifyConsumeDelayedIfNeeded(notifyFlag)
            }
        }
    }

    private fun notifyConsumeDelayedIfNeeded(notifyFlag: AtomicBoolean) {
        if (!notifyFlag.get()) return
        activity.runOnUiThread {
            if (!destroyed && !activity.isFinishing && !activity.isDestroyed) {
                SettingsFeedbackGuard.showToast(
                    activity,
                    AppI18n.t("sponsor.sync_delayed", "贊助已收到，Google Play 正在同步收據，下次開啟設定將自動完成確認"),
                    Toast.LENGTH_LONG,
                )
            }
        }
    }

    private fun showPlayUnavailableDialog(tier: TipTier, debugMsg: String) {
        val extraHint = if (debugMsg.isNotBlank()) {
            "\n" + AppI18n.tf("sponsor.play_status_hint", "（Play 商店狀態：{msg}）", "msg" to debugMsg)
        } else {
            ""
        }
        val tTitle = tierTitle(tier)
        SettingsFeedbackGuard.showDialog(activity) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.tf("sponsor.unavail_title", "感謝支持 Keyboard-Wander（{tier}）", "tier" to tTitle))
                .setMessage(
                    AppI18n.tf(
                        "sponsor.unavail_body",
                        "贊助方案：{tier}（{price} · 一次性小額贊助，絕無自動續訂）\n\n目前無法取得此 Google Play 商店內購商品：\n• 若您使用的是剛送審中的測試版，需先於 Google Play Console 啟用該一次性商品並從 Play 測試連結安裝。\n• 若目前裝置處於離線或未安裝 Google Play 商店，請於連線後再試。\n\n本鍵盤所有輸入法核心功能永久免費，且鍵盤本體永遠保持 100% 離線零網路。{extra}",
                        "tier" to tTitle,
                        "price" to tier.priceLabel,
                        "extra" to extraHint,
                    ),
                )
                .setPositiveButton(AppI18n.t("common.understood", "了解"), null)
                .create()
        }
    }
}
