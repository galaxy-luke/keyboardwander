package com.keyboardwander.multilingual

/**
 * Explicit zero-reflection registry for all external language profiles (R8 Full Mode safe).
 */
object LanguageRegistry {
    const val FKDICT_KIND_JA_KANJI = 7

    val PROFILES: List<LanguageProfile> = listOf(
        LanguageProfile(
            id = ExtLanguageId.JA_ROMAJI,
            ordinalIndex = 1,
            displayName = "日文（羅馬字）",
            shortLabel = "日本語",
            keyBadge = "日",
            spaceLabel = "日本語",
            numberRowPolicy = NumberRowPolicy.FOLLOW_EN,
            spacePolicy = SpacePolicy.COMMIT_TOP_NO_SPACE_ELSE_SPACE,
            dictKind = FKDICT_KIND_JA_KANJI,
            layoutFactory = JapaneseRomajiLayout::buildRows,
            composerFactory = ::JapaneseRomajiComposer,
        ),
        LanguageProfile(
            id = ExtLanguageId.KO_2SET,
            ordinalIndex = 2,
            displayName = "韓文（2-Set 兩套式）",
            shortLabel = "한국어",
            keyBadge = "韓",
            spaceLabel = "한국어",
            numberRowPolicy = NumberRowPolicy.FOLLOW_EN,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = Korean2SetLayout::buildRows,
            composerFactory = ::Korean2SetComposer,
        ),
        LanguageProfile(
            id = ExtLanguageId.VI_TELEX,
            ordinalIndex = 3,
            displayName = "越南文（Telex）",
            shortLabel = "Tiếng Việt",
            keyBadge = "越",
            spaceLabel = "Tiếng Việt",
            numberRowPolicy = NumberRowPolicy.FOLLOW_EN,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = VietnameseTelexLayout::buildRows,
            composerFactory = ::VietnameseTelexComposer,
        ),
        LanguageProfile(
            id = ExtLanguageId.TH_KEDMANEE,
            ordinalIndex = 4,
            displayName = "泰文（Kedmanee）",
            shortLabel = "ไทย",
            keyBadge = "泰",
            spaceLabel = "ไทย",
            numberRowPolicy = NumberRowPolicy.FORCE_OFF,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = ThaiKedmaneeLayout::buildRows,
            composerFactory = null,
        ),
        LanguageProfile(
            id = ExtLanguageId.ID_MS,
            ordinalIndex = 5,
            displayName = "印尼文／馬來文",
            shortLabel = "Bahasa",
            keyBadge = "印",
            spaceLabel = "Bahasa Indonesia",
            numberRowPolicy = NumberRowPolicy.FOLLOW_EN,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = IndonesianMalayLayout::buildRows,
            composerFactory = null,
        ),
        LanguageProfile(
            id = ExtLanguageId.TL_PH,
            ordinalIndex = 6,
            displayName = "菲律賓文（Tagalog）",
            shortLabel = "Filipino",
            keyBadge = "菲",
            spaceLabel = "Filipino",
            numberRowPolicy = NumberRowPolicy.FOLLOW_EN,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = FilipinoLayout::buildRows,
            composerFactory = null,
        ),
        LanguageProfile(
            id = ExtLanguageId.MY_MM,
            ordinalIndex = 7,
            displayName = "緬甸文（Unicode）",
            shortLabel = "မြန်မာ",
            keyBadge = "緬",
            spaceLabel = "မြန်မာ",
            numberRowPolicy = NumberRowPolicy.FORCE_OFF,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = MyanmarUnicodeLayout::buildRows,
            composerFactory = null,
        ),
        LanguageProfile(
            id = ExtLanguageId.KM_KH,
            ordinalIndex = 8,
            displayName = "高棉文（NiDA）",
            shortLabel = "ខ្មែរ",
            keyBadge = "高",
            spaceLabel = "ខ្មែរ",
            numberRowPolicy = NumberRowPolicy.FORCE_OFF,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = KhmerNidaLayout::buildRows,
            composerFactory = null,
        ),
        LanguageProfile(
            id = ExtLanguageId.LO_LA,
            ordinalIndex = 9,
            displayName = "寮文（Lao）",
            shortLabel = "ລາວ",
            keyBadge = "寮",
            spaceLabel = "ລາວ",
            numberRowPolicy = NumberRowPolicy.FORCE_OFF,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            dictKind = null,
            layoutFactory = LaoStandardLayout::buildRows,
            composerFactory = null,
        ),
    )

    val allIds: List<String> = PROFILES.map { it.id }

    private val byId: Map<String, LanguageProfile> = PROFILES.associateBy { it.id }

    fun profileOf(id: String?): LanguageProfile? = if (id == null) null else byId[id]
}
