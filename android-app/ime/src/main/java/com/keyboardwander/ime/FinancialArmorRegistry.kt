package com.keyboardwander.ime

import com.keyboardwander.ipc.AppI18n

/**
 * 100% offline curated Financial / Banking / Payment / Crypto Wallet / Password Manager
 * package registry for automatic Offline Armor Mode activation (MASTER-BLUEPRINT §4.2 / Stage 1B).
 *
 * Strictly inspects EditorInfo.packageName in RAM — zero PackageManager queries, zero networking,
 * zero PII logged.
 */
object FinancialArmorRegistry {

    private data class PrefixRule(val prefix: String, val category: String)

    private val exactPackages: Map<String, String> = mapOf(
        // Taiwan Major Banks & Digital Banks
        "com.cathaybk.cube" to "金融銀行",
        "com.cathaybk.mymobibanking" to "金融銀行",
        "com.ctbc.android.homebank" to "金融銀行",
        "com.ctbcbank.android.homebank" to "金融銀行",
        "com.esunbank.ebank" to "金融銀行",
        "com.esunbank.wallet" to "行動支付",
        "com.taishinbank.richart" to "金融銀行",
        "com.taishinbank.mbank" to "金融銀行",
        "com.fubon.aibank" to "金融銀行",
        "com.fubon.mbank" to "金融銀行",
        "com.sinopac.dawho" to "金融銀行",
        "com.sinopac.mba" to "金融銀行",
        "com.firstbank.ileoj" to "金融銀行",
        "com.hncb.snay" to "金融銀行",
        "com.megabank.mobile" to "金融銀行",
        "com.linebank.tw" to "金融銀行",
        "com.rakutenbank.tw" to "金融銀行",
        "com.nextbank.app" to "金融銀行",
        "tw.gov.post.mpost" to "金融銀行",
        "com.bot.mobilebank" to "金融銀行",
        "com.landbank.mobile" to "金融銀行",
        "com.tcb.mobilebank" to "金融銀行",
        "com.yuanta.mobilebank" to "金融銀行",
        "com.kgi.mobilebank" to "金融銀行",
        "com.sc.tw.mobile" to "金融銀行",
        "com.hsbc.hsbctw" to "金融銀行",
        "com.dbs.tw.dbsmbanking" to "金融銀行",

        // Taiwan & Global Mobile Payments / E-Wallets
        "com.linecorp.linepay" to "行動支付",
        "com.jkos.app" to "行動支付",
        "com.icash.icashpay" to "行動支付",
        "com.pxpay.plus" to "行動支付",
        "com.easycard.easywallet" to "行動支付",
        "com.piwallet.app" to "行動支付",
        "com.twmp.tawallet" to "行動支付",
        "com.google.android.apps.walletnfcrel" to "行動支付",
        "com.samsung.android.spay" to "行動支付",
        "com.paypal.android.p2pmobile" to "行動支付",
        "com.eg.android.alipaygphone" to "行動支付",

        // Crypto Wallets & Exchanges
        "io.metamask" to "加密錢包",
        "com.wallet.crypto.trustapp" to "加密錢包",
        "com.binance.dev" to "加密錢包",
        "com.coinbase.android" to "加密錢包",
        "org.toshi" to "加密錢包",
        "com.okinc.okex.gp" to "加密錢包",
        "com.bitopro.app" to "加密錢包",
        "com.maicoin.max" to "加密錢包",
        "com.ledger.live" to "加密錢包",
        "app.phantom" to "加密錢包",

        // Password Managers & 2FA Authenticators
        "com.x8bit.bitwarden" to "密碼管家",
        "com.onepassword.android" to "密碼管家",
        "com.agilebits.onepassword" to "密碼管家",
        "keepass2android.keepass2android" to "密碼管家",
        "com.kunzisoft.keepass.free" to "密碼管家",
        "com.google.android.apps.authenticator2" to "安全驗證",
        "com.authy.authy" to "安全驗證",
        "com.beemdevelopment.aegis" to "安全驗證",
        "com.azure.authenticator" to "安全驗證",
    )

    private val prefixRules: List<PrefixRule> = listOf(
        PrefixRule("com.cathaybk.", "金融銀行"),
        PrefixRule("com.ctbcbank.", "金融銀行"),
        PrefixRule("com.esunbank.", "金融銀行"),
        PrefixRule("com.taishinbank.", "金融銀行"),
        PrefixRule("com.fubon.", "金融銀行"),
        PrefixRule("com.sinopac.", "金融銀行"),
        PrefixRule("com.firstbank.", "金融銀行"),
        PrefixRule("com.yuanta.", "金融銀行"),
        PrefixRule("com.megabank.", "金融銀行"),
        PrefixRule("com.dbs.", "金融銀行"),
        PrefixRule("com.hsbc.", "金融銀行"),
        PrefixRule("com.citibank.", "金融銀行"),
        PrefixRule("com.chase.", "金融銀行"),
        PrefixRule("com.bankofamerica.", "金融銀行"),
        PrefixRule("com.jkos.", "行動支付"),
        PrefixRule("com.icash.", "行動支付"),
        PrefixRule("com.pxpay.", "行動支付"),
        PrefixRule("com.binance.", "加密錢包"),
        PrefixRule("com.coinbase.", "加密錢包"),
        PrefixRule("com.bitwarden.", "密碼管家"),
        PrefixRule("com.onepassword.", "密碼管家"),
        PrefixRule("keepass2android.", "密碼管家"),
    )

    /**
     * Returns the matched security category label (e.g. "金融銀行") if the host app requires
     * automatic Offline Armor Mode, or null for regular apps.
     */
    fun matchCategory(packageName: String?): String? {
        if (packageName.isNullOrBlank()) return null
        val pkg = packageName.trim().lowercase(java.util.Locale.ROOT)
        exactPackages[pkg]?.let { return it }
        for (rule in prefixRules) {
            if (pkg.startsWith(rule.prefix)) return rule.category
        }
        // Heuristic fallback for unlisted banking/authenticator apps
        if (pkg.contains(".bank.") || pkg.endsWith(".bank") ||
            pkg.contains("mobilebank") || pkg.contains("ebanking") ||
            pkg.contains("authenticator")
        ) {
            return "金融安全"
        }
        return null
    }

    fun localizedCategory(raw: String): String = when (raw) {
        "金融銀行" -> AppI18n.t("armor.cat.bank", "金融銀行")
        "行動支付" -> AppI18n.t("armor.cat.payment", "行動支付")
        "加密錢包" -> AppI18n.t("armor.cat.crypto", "加密錢包")
        "密碼管家" -> AppI18n.t("armor.cat.password", "密碼管家")
        "安全驗證" -> AppI18n.t("armor.cat.auth", "安全驗證")
        "金融安全" -> AppI18n.t("armor.cat.security", "金融安全")
        else -> raw
    }
}
