package com.keyboardwander.ipc

/**
 * Curated offline translation language catalog backed by Google ML Kit On-Device Translation
 * (zero network imports, Gate 4C1 clean, shared across :ime, :offline_ai, and :app-settings).
 *
 * When targetCode == "zh", :ime automatically runs OpenCC (s2twp/s2tw) so output is authentic
 * Taiwan Traditional Chinese.
 */
object TranslateLanguageCatalog {

    data class LangInfo(
        val code: String,
        val displayName: String,
        val shortName: String,
        val approxMb: Int,
    )

    val SUPPORTED: List<LangInfo> = listOf(
        LangInfo("zh", "繁體中文", "繁中", 30),
        LangInfo("en", "英文 (English)", "英文", 30),
        LangInfo("ja", "日文 (日本語)", "日文", 30),
        LangInfo("ko", "韓文 (한국어)", "韓文", 30),
        LangInfo("th", "泰文 (ไทย)", "泰文", 30),
        LangInfo("vi", "越南文 (Tiếng Việt)", "越文", 30),
        LangInfo("fr", "法文 (Français)", "法文", 30),
        LangInfo("de", "德文 (Deutsch)", "德文", 30),
        LangInfo("es", "西班牙文 (Español)", "西文", 30),
        LangInfo("id", "印尼文 (Bahasa Indonesia)", "印尼", 30),
    )

    private val byCode = SUPPORTED.associateBy { it.code }

    fun isValidCode(code: String?): Boolean = code != null && byCode.containsKey(code)

    fun displayName(code: String): String = byCode[code]?.displayName ?: code

    fun shortName(code: String): String = byCode[code]?.shortName ?: code

    fun localizedDisplayName(code: String): String =
        byCode[code]?.let { AppI18n.t("tx.name.$code", it.displayName) } ?: code

    fun localizedShortName(code: String): String =
        byCode[code]?.let { AppI18n.t("tx.short.$code", it.shortName) } ?: code
}
