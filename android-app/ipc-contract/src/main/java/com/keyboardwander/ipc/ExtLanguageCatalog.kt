package com.keyboardwander.ipc

/**
 * Lightweight external/multilingual keyboard catalog shared between :ipc-contract, :ime,
 * and :app-settings without introducing a reverse dependency on :multilingual.
 *
 * Parity with :multilingual's LanguageRegistry is enforced by unit test in :ime.
 */
object ExtLanguageCatalog {

    enum class Region { ASIA, EUROPE }

    data class LangEntry(
        val id: String,
        val displayName: String,
        val shortLabel: String,
        val keyBadge: String,
        val scriptSummary: String,
        val dictKind: Int? = null,
        val region: Region = Region.ASIA,
        val speechLocale: String = "zh-TW",
    )

    val SUPPORTED: List<LangEntry> = listOf(
        LangEntry(
            id = "ja_romaji",
            displayName = "日文（羅馬字）",
            shortLabel = "日本語",
            keyBadge = "日",
            scriptSummary = "Romaji → 平／片假名＋長句漢字轉換 · 空白確認候選",
            dictKind = FkDictKind.JA_KANJI,
            speechLocale = "ja-JP",
        ),
        LangEntry(
            id = "ja_flick",
            displayName = "日文（12 鍵五十音滑動）",
            shortLabel = "日本語12",
            keyBadge = "あ",
            scriptSummary = "iOS / Gboard 五十音四向滑動（←い ↑う →え ↓お）＋濁音小字＋長句轉換",
            dictKind = FkDictKind.JA_KANJI,
            speechLocale = "ja-JP",
        ),
        LangEntry(
            id = "ko_2set",
            displayName = "韓文（2-Set 兩套式）",
            shortLabel = "한국어",
            keyBadge = "韓",
            scriptSummary = "KS X 5002 組字 · 上滑直打 ㅃㅉㄸㄲㅆㅒㅖ 免按 Shift",
            dictKind = null,
            speechLocale = "ko-KR",
        ),
        LangEntry(
            id = "ko_cheonjiin",
            displayName = "韓文（天地人 10 鍵）",
            shortLabel = "천지인",
            keyBadge = "천",
            scriptSummary = "Samsung 天地人（ㅣㆍㅡ）大按鍵單手輸入 · 全 21 母音＋連按循環子音",
            dictKind = null,
            speechLocale = "ko-KR",
        ),
        LangEntry(
            id = "vi_telex",
            displayName = "越南文（Telex）",
            shortLabel = "Tiếng Việt",
            keyBadge = "越",
            scriptSummary = "QWERTY 聲調／母音修飾 · 英文單字自動防誤轉還原",
            dictKind = null,
            speechLocale = "vi-VN",
        ),
        LangEntry(
            id = "vi_vni",
            displayName = "越南文（VNI 數字鍵）",
            shortLabel = "VNI",
            keyBadge = "VN",
            scriptSummary = "常駐 1–0 數字鍵聲調／母音修飾（1–5 聲調、6–9 變音、0 清調）",
            dictKind = null,
            speechLocale = "vi-VN",
        ),
        LangEntry(
            id = "th_kedmanee",
            displayName = "泰文（Kedmanee）",
            shortLabel = "ไทย",
            keyBadge = "泰",
            scriptSummary = "TIS 820-2538 四排鍵盤直出（含 Shift 層）",
            dictKind = null,
            speechLocale = "th-TH",
        ),
        LangEntry(
            id = "id_ms",
            displayName = "印尼文／馬來文",
            shortLabel = "Bahasa",
            keyBadge = "印",
            scriptSummary = "標準拉丁 QWERTY（長按 e 支援重音）",
            dictKind = null,
            speechLocale = "id-ID",
        ),
        LangEntry(
            id = "tl_ph",
            displayName = "菲律賓文（Tagalog）",
            shortLabel = "Filipino",
            keyBadge = "菲",
            scriptSummary = "拉丁 QWERTY（N 鍵支援 Ñ/ñ 與母音重音）",
            dictKind = null,
            speechLocale = "fil-PH",
        ),
        LangEntry(
            id = "my_mm",
            displayName = "緬甸文（Unicode）",
            shortLabel = "မြန်မာ",
            keyBadge = "緬",
            scriptSummary = "Unicode 4 排＋智慧音節重排（ေ／ြ 前置自動轉標準序，防 ◌ 亂碼）",
            dictKind = null,
            speechLocale = "my-MM",
        ),
        LangEntry(
            id = "km_kh",
            displayName = "高棉文（NiDA）",
            shortLabel = "ខ្មែរ",
            keyBadge = "高",
            scriptSummary = "NiDA 4 排＋智慧叢集重排（Coeng ្／聲域符／母音自動歸位，防 ◌）",
            dictKind = null,
            speechLocale = "km-KH",
        ),
        LangEntry(
            id = "lo_la",
            displayName = "寮文（Lao）",
            shortLabel = "ລາວ",
            keyBadge = "寮",
            scriptSummary = "標準寮文 4 排＋智慧聲調重排（上下母音與 4 聲調自動歸位，防 ◌）",
            dictKind = null,
            speechLocale = "lo-LA",
        ),
        LangEntry(
            id = "es_es",
            displayName = "西班牙文（Español）",
            shortLabel = "Español",
            keyBadge = "ES",
            scriptSummary = "西班牙文 QWERTY（獨立 Ñ 鍵＋áéíóúü 與 ¿¡ 長按）",
            dictKind = null,
            region = Region.EUROPE,
            speechLocale = "es-ES",
        ),
        LangEntry(
            id = "fr_fr",
            displayName = "法文（AZERTY · Français）",
            shortLabel = "Français",
            keyBadge = "FR",
            scriptSummary = "法國標準 AZERTY（上滑 ç＋éèêë／àâæ／ôœ／ùûü 長按）",
            dictKind = null,
            region = Region.EUROPE,
            speechLocale = "fr-FR",
        ),
        LangEntry(
            id = "de_de",
            displayName = "德文（QWERTZ · Deutsch）",
            shortLabel = "Deutsch",
            keyBadge = "DE",
            scriptSummary = "德語標準 QWERTZ（a/o/u/s 上滑直打 ä ö ü ß）",
            dictKind = null,
            region = Region.EUROPE,
            speechLocale = "de-DE",
        ),
        LangEntry(
            id = "pt_br",
            displayName = "葡萄牙文（Português）",
            shortLabel = "Português",
            keyBadge = "PT",
            scriptSummary = "葡語 QWERTY（c 上滑直打 ç＋ã õ á à â é ê ó ô 長按）",
            dictKind = null,
            region = Region.EUROPE,
            speechLocale = "pt-BR",
        ),
        LangEntry(
            id = "it_it",
            displayName = "義大利文（Italiano）",
            shortLabel = "Italiano",
            keyBadge = "IT",
            scriptSummary = "義語 QWERTY（母音上滑／長按直打 à è é ì ò ù）",
            dictKind = null,
            region = Region.EUROPE,
            speechLocale = "it-IT",
        ),
        LangEntry(
            id = "ru_ru",
            displayName = "俄文（ЙЦУКЕН · Русский）",
            shortLabel = "Русский",
            keyBadge = "RU",
            scriptSummary = "俄語標準 33 字母 ЙЦУКЕН（е 上滑 ё、ь 上滑 ъ）",
            dictKind = null,
            region = Region.EUROPE,
            speechLocale = "ru-RU",
        ),
    )

    const val BUILTIN_ZH_TW = "zh_tw"
    const val BUILTIN_ZH_CN = "zh_cn"
    const val BUILTIN_EN = "en"
    const val MAX_QUICK_CAPSULE_ITEMS = 5
    const val DEFAULT_QUICK_CAPSULE_CSV = "zh_tw,zh_cn,en"

    data class QuickCapsuleEntry(
        val id: String,
        val label: String,
    )

    val SUPPORTED_IDS: List<String> = SUPPORTED.map { it.id }

    private val byId = SUPPORTED.associateBy { it.id }

    fun isValidId(id: String?): Boolean = id != null && byId.containsKey(id)

    fun entryOf(id: String?): LangEntry? = if (id == null) null else byId[id]

    fun resolveSpeechLocale(extLangId: String?, appUiLang: String = ""): String? {
        val id = extLangId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (id == "id_ms") {
            return if (appUiLang.equals("ms", ignoreCase = true)) "ms-MY" else "id-ID"
        }
        return entryOf(id)?.speechLocale
    }

    fun quickCapsuleLabelOf(id: String): String? = when (id) {
        BUILTIN_ZH_TW -> "繁中"
        BUILTIN_ZH_CN -> "簡中"
        BUILTIN_EN -> "En"
        "ja_romaji" -> "日文"
        "ja_flick" -> "日12"
        "ko_2set" -> "韓文"
        "ko_cheonjiin" -> "天地人"
        "vi_telex" -> "越文"
        "vi_vni" -> "VNI"
        "th_kedmanee" -> "泰文"
        "id_ms" -> "印馬"
        "tl_ph" -> "菲文"
        "my_mm" -> "緬文"
        "km_kh" -> "高棉"
        "lo_la" -> "寮文"
        "es_es" -> "西語"
        "fr_fr" -> "法語"
        "de_de" -> "德語"
        "pt_br" -> "葡語"
        "it_it" -> "義語"
        "ru_ru" -> "俄語"
        else -> null
    }

    fun availableQuickCapsuleIds(enabledExtIds: List<String>): List<String> = buildList {
        add(BUILTIN_ZH_TW)
        add(BUILTIN_ZH_CN)
        add(BUILTIN_EN)
        for (id in enabledExtIds) {
            if (isValidId(id) && id !in this) {
                add(id)
            }
        }
    }

    fun parseQuickCapsuleIds(csv: String?, enabledExtIds: List<String>): List<String> {
        val allowed = availableQuickCapsuleIds(enabledExtIds).toSet()
        val seen = LinkedHashSet<String>()
        if (!csv.isNullOrBlank()) {
            for (part in csv.split(',')) {
                val trimmed = part.trim()
                if (trimmed in allowed) {
                    seen.add(trimmed)
                    if (seen.size >= MAX_QUICK_CAPSULE_ITEMS) break
                }
            }
        }
        return if (seen.isEmpty()) {
            listOf(BUILTIN_ZH_TW, BUILTIN_ZH_CN, BUILTIN_EN)
        } else {
            seen.toList()
        }
    }

    fun sanitizeQuickCapsuleCsv(csv: String?, enabledExtIds: List<String>): String =
        parseQuickCapsuleIds(csv, enabledExtIds).joinToString(",")

    fun resolveQuickCapsuleEntries(csv: String?, enabledExtIds: List<String>): List<QuickCapsuleEntry> =
        parseQuickCapsuleIds(csv, enabledExtIds).mapNotNull { id ->
            localizedQuickCapsuleLabel(id)?.let { QuickCapsuleEntry(id, it) }
        }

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

    fun localizedDisplayName(entry: LangEntry): String =
        AppI18n.t("ext.name.${entry.id}", entry.displayName)

    fun localizedScriptSummary(entry: LangEntry): String =
        AppI18n.t("ext.desc.${entry.id}", entry.scriptSummary)

    fun localizedQuickCapsuleLabel(id: String): String? =
        quickCapsuleLabelOf(id)?.let { AppI18n.t("ext.cap.$id", it) }
}
