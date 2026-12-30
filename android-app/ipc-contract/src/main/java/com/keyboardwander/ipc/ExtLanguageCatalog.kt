package com.keyboardwander.ipc

/**
 * Lightweight external/multilingual keyboard catalog shared between :ipc-contract, :ime,
 * and :app-settings without introducing a reverse dependency on :multilingual.
 *
 * Parity with :multilingual's LanguageRegistry is enforced by unit test in :ime.
 */
object ExtLanguageCatalog {

    data class LangEntry(
        val id: String,
        val displayName: String,
        val shortLabel: String,
        val keyBadge: String,
        val scriptSummary: String,
        val dictKind: Int? = null,
    )

    val SUPPORTED: List<LangEntry> = listOf(
        LangEntry(
            id = "ja_romaji",
            displayName = "日文（羅馬字）",
            shortLabel = "日本語",
            keyBadge = "日",
            scriptSummary = "Romaji → 平假名／片假名 · 空白確認候選",
            dictKind = FkDictKind.JA_KANJI,
        ),
        LangEntry(
            id = "ko_2set",
            displayName = "韓文（2-Set 兩套式）",
            shortLabel = "한국어",
            keyBadge = "韓",
            scriptSummary = "KS X 5002 即時組字、連音拆字與逐層退格",
            dictKind = null,
        ),
        LangEntry(
            id = "vi_telex",
            displayName = "越南文（Telex）",
            shortLabel = "Tiếng Việt",
            keyBadge = "越",
            scriptSummary = "QWERTY + 聲調／母音修飾（新式落點）",
            dictKind = null,
        ),
        LangEntry(
            id = "th_kedmanee",
            displayName = "泰文（Kedmanee）",
            shortLabel = "ไทย",
            keyBadge = "泰",
            scriptSummary = "TIS 820-2538 四排鍵盤直出（含 Shift 層）",
            dictKind = null,
        ),
        LangEntry(
            id = "id_ms",
            displayName = "印尼文／馬來文",
            shortLabel = "Bahasa",
            keyBadge = "印",
            scriptSummary = "標準拉丁 QWERTY（長按 e 支援重音）",
            dictKind = null,
        ),
        LangEntry(
            id = "tl_ph",
            displayName = "菲律賓文（Tagalog）",
            shortLabel = "Filipino",
            keyBadge = "菲",
            scriptSummary = "拉丁 QWERTY（N 鍵支援 Ñ/ñ 與母音重音）",
            dictKind = null,
        ),
        LangEntry(
            id = "my_mm",
            displayName = "緬甸文（Unicode）",
            shortLabel = "မြန်မာ",
            keyBadge = "緬",
            scriptSummary = "標準 Unicode 4 排直出（全 34 字元＋介音／聲調，非 Zawgyi）",
            dictKind = null,
        ),
        LangEntry(
            id = "km_kh",
            displayName = "高棉文（NiDA）",
            shortLabel = "ខ្មែរ",
            keyBadge = "高",
            scriptSummary = "柬埔寨 NiDA 4 排直出（全 33 子音＋16 母音＋下標 ្）",
            dictKind = null,
        ),
        LangEntry(
            id = "lo_la",
            displayName = "寮文（Lao）",
            shortLabel = "ລາວ",
            keyBadge = "寮",
            scriptSummary = "標準寮文 4 排直出（全 27 子音＋4 聲調＋寮文數字）",
            dictKind = null,
        ),
    )

    val SUPPORTED_IDS: List<String> = SUPPORTED.map { it.id }

    private val byId = SUPPORTED.associateBy { it.id }

    fun isValidId(id: String?): Boolean = id != null && byId.containsKey(id)

    fun entryOf(id: String?): LangEntry? = if (id == null) null else byId[id]

    fun parseEnabledIds(csv: String?): List<String> {
        if (csv.isNullOrBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (part in csv.split(',')) {
            val trimmed = part.trim()
            if (isValidId(trimmed)) {
                seen.add(trimmed)
            }
        }
        return seen.toList()
    }

    fun sanitizeCsv(csv: String?): String = parseEnabledIds(csv).joinToString(",")

    fun sanitizeActiveId(activeId: String?, enabledIds: List<String>): String =
        activeId?.trim()?.takeIf { it in enabledIds }.orEmpty()
}
