package com.keyboardwander.ipc

/**
 * Zero-R2, commit-SHA-pinned catalog of TinyASR `.tzf.gz` packs and shared Silero VAD v6.
 *
 * Pure string constants & locale routing ONLY — zero `java.net.*` imports so `:ipc-contract`
 * stays strictly Gate 4C1 air-gapped.
 */
object TinyAsrCatalog {

    const val HF_COMMIT_SHA = "688bb321efd4609a4ff1378647faba0a6ce4e48e"
    const val TINYASR_DIR_REL = "models/tinyasr"
    const val VAD_FILE_NAME = "silero_vad.onnx"
    const val VAD_MAX_UNCOMPRESSED_BYTES = 8L * 1024L * 1024L
    const val MODEL_MAX_UNCOMPRESSED_BYTES = 128L * 1024L * 1024L
    private const val BASE_URL = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/$HF_COMMIT_SHA/models"

    data class VerifiedGzAsset(
        val fileName: String,
        val gzFileName: String,
        val url: String,
        val expectedGzBytes: Long,
        val sha512Hex: String,
        val blake3Hex512: String,
        val maxUncompressedBytes: Long,
    )

    data class PackSpec(
        val id: String,
        val approxMb: Int,
        val tinyAsrLangs: List<String>,
        val asset: VerifiedGzAsset,
    ) {
        fun localizedDisplayName(): String = when (id) {
            "zh" -> AppI18n.t("ai.tinyasr.pack.zh", "中文（繁／簡）")
            "en_ru_uk" -> AppI18n.t("ai.tinyasr.pack.en_ru_uk", "英文／俄文／烏克蘭文")
            "ja" -> AppI18n.t("ai.tinyasr.pack.ja", "日文")
            "ko" -> AppI18n.t("ai.tinyasr.pack.ko", "韓文")
            "vi" -> AppI18n.t("ai.tinyasr.pack.vi", "越南文")
            "th_lo" -> AppI18n.t("ai.tinyasr.pack.th_lo", "泰文／寮文")
            "id_ms" -> AppI18n.t("ai.tinyasr.pack.id_ms", "印尼文／馬來文")
            "my" -> AppI18n.t("ai.tinyasr.pack.my", "緬甸文")
            "en_km" -> AppI18n.t("ai.tinyasr.pack.en_km", "高棉文（含英文）")
            "en_es_it_pt" -> AppI18n.t("ai.tinyasr.pack.en_es_it_pt", "西／葡／義文（含英文）")
            "fr_de" -> AppI18n.t("ai.tinyasr.pack.fr_de", "法文／德文")
            "yue" -> AppI18n.t("ai.tinyasr.pack.yue", "粵語")
            else -> id
        }
    }

    val SHARED_VAD = VerifiedGzAsset(
        fileName = VAD_FILE_NAME,
        gzFileName = "silero_vad.onnx.gz",
        url = "$BASE_URL/silero_vad.onnx.gz",
        expectedGzBytes = 1_936_861L,
        sha512Hex = "83084eec8352d35dda4697fbb01e66861ab947cc93ea79b833b446e49be75a98943f1e574d512777f025803da6058fd0f92e28e2aa3e201ffd498d837aad4f99",
        blake3Hex512 = "b07a2b2527cee0d396958c7a2b53b215891902a06053e5299c3715564192246940f20ec01cd6523071aa69e2b4a94b8b2a35129e7081b55c52524e276c7aba33",
        maxUncompressedBytes = VAD_MAX_UNCOMPRESSED_BYTES,
    )

    val PACKS: List<PackSpec> = listOf(
        PackSpec(
            id = "zh",
            approxMb = 36,
            tinyAsrLangs = listOf("zh-Hant", "zh-Hans"),
            asset = VerifiedGzAsset(
                fileName = "zh.tzf",
                gzFileName = "zh.tzf.gz",
                url = "$BASE_URL/zh.tzf.gz",
                expectedGzBytes = 37_248_428L,
                sha512Hex = "b59e2c4b8904303dac5a13f7ac0db2b7e4e287fd125343b2dd297d9a96f6ad1ea0997ac948ca20ce644eb83fed156d5617ccf14f9593adfbf461441bc4928bf1",
                blake3Hex512 = "326c4274e414acf86deac084f5df6718e2e6f68bac40ae6deb02a943ecc9759b8f77e6287d63b4528656deb7c10a8bd794d100e654b787ae7646400f896e338c",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "en_ru_uk",
            approxMb = 32,
            tinyAsrLangs = listOf("en", "ru", "uk"),
            asset = VerifiedGzAsset(
                fileName = "en-ru-uk.tzf",
                gzFileName = "en-ru-uk.tzf.gz",
                url = "$BASE_URL/en-ru-uk.tzf.gz",
                expectedGzBytes = 33_400_935L,
                sha512Hex = "90d56a41b086086e875bbbcfdb2e0ced1e05530d787097884822feb30531e42310acfae663aac8053eab33ea6dbf0defd840136a8faec3c8928cf1f6a67f2ec1",
                blake3Hex512 = "0c4b92196103799ccc2fc8165dc5e20e0814756bd35b9409a22fd23400d9d999704ff20bb72fa3e3072ab1c1677f4a9daccccb7fee9c454e5174378a03f3ca8c",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "ja",
            approxMb = 37,
            tinyAsrLangs = listOf("ja"),
            asset = VerifiedGzAsset(
                fileName = "ja.tzf",
                gzFileName = "ja.tzf.gz",
                url = "$BASE_URL/ja.tzf.gz",
                expectedGzBytes = 38_764_152L,
                sha512Hex = "0ecff288a4a5807e1c89dd150d2b4f8bd4dfb6d840d05f8feefbdf97290a6b6559761fc4aa88add1916edfc25a0db9466e9e0210e75d123ffccda4ca1c4ebddc",
                blake3Hex512 = "1f985f4bf9d798ade74ba142038d12277793d7af77fc7a74a65f4568353445788e9343b7a6f238c87d8b19b736f71e2e1edb116e1976ddf697c2035d9e6f326b",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "ko",
            approxMb = 36,
            tinyAsrLangs = listOf("ko"),
            asset = VerifiedGzAsset(
                fileName = "ko.tzf",
                gzFileName = "ko.tzf.gz",
                url = "$BASE_URL/ko.tzf.gz",
                expectedGzBytes = 37_771_646L,
                sha512Hex = "640939b5c332317d54cdb25f1a629856e0b52f4b9c71b4481408d74a84a7b8fe9a110aad8d37c52a4b6c313a670d38871a4b2b08e0b96861fba4ef68f1ed48a0",
                blake3Hex512 = "e828f48f1f4280e3f1ea542b5c4d42fa421071c8036bb8bb24b3c15071fa80e81264fff8258880ed691ffc5b716f1996b25aa38619424d8e5830007f6a92b93d",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "vi",
            approxMb = 35,
            tinyAsrLangs = listOf("vi"),
            asset = VerifiedGzAsset(
                fileName = "vi.tzf",
                gzFileName = "vi.tzf.gz",
                url = "$BASE_URL/vi.tzf.gz",
                expectedGzBytes = 36_794_068L,
                sha512Hex = "47e0bb72fb34bb4be0768768ac9018758b937bf8e9140f87a360f02d24a8a82de3f355d5daf3d245ca42c896f5a7897b8395cc88db9c94d7ca8d62e126a36469",
                blake3Hex512 = "8b55416b91f04f83aaaef67f783dde7279d53f3459a49caff8eab403e369a6f358f7bed9df13d722faade67b4ca17e5a920afda75b29a7f8c60ad7ca819c0afa",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "th_lo",
            approxMb = 35,
            tinyAsrLangs = listOf("th", "lo"),
            asset = VerifiedGzAsset(
                fileName = "th-lo.tzf",
                gzFileName = "th-lo.tzf.gz",
                url = "$BASE_URL/th-lo.tzf.gz",
                expectedGzBytes = 36_804_870L,
                sha512Hex = "d27a733720976dab7edc435da209a0ab919cdc2c1f514c46dcdfe53e0bfbeef4ddfdc9dc4fc1b18358fd7d92cc90ceb02d902b52302737abf82f0b376243321f",
                blake3Hex512 = "bb473e4f9362c23748036a6ef251b456f8df9d5db809586b389aefec7d69d2b65d31ebc7c6cb460ae5e6b5004bcb57c448978fa3dca4157b08887ed1908836c0",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "id_ms",
            approxMb = 30,
            tinyAsrLangs = listOf("id", "ms"),
            asset = VerifiedGzAsset(
                fileName = "id-ms.tzf",
                gzFileName = "id-ms.tzf.gz",
                url = "$BASE_URL/id-ms.tzf.gz",
                expectedGzBytes = 31_307_736L,
                sha512Hex = "30a8982996d575f0d9ffab0bc0f54a3a218ee8611db35d760a0e4622f734c9476814e73e6780f4a6e1239f040f5f794bc4a36f79d77851bad5a6b0d5421687cc",
                blake3Hex512 = "5b0d98fa6f3bec079a7ec16e1fda3d2a0e563cd9b23e75dfa71d53fb99309e07fe81249b5ace7985f734e94d08fd3f0f5ccf4d5b3f8584750ea4d97bac450113",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "my",
            approxMb = 34,
            tinyAsrLangs = listOf("my"),
            asset = VerifiedGzAsset(
                fileName = "my.tzf",
                gzFileName = "my.tzf.gz",
                url = "$BASE_URL/my.tzf.gz",
                expectedGzBytes = 35_838_550L,
                sha512Hex = "cf43a3ca50a617ec6aa0165af2afacaf60c6028f5481b7707fcda78ba68a3e2da74d8cdcca5a389138aebcbd291a61c8430c2c6e6db2770b4a8a9e56b51a41a2",
                blake3Hex512 = "b4e09af5feaf419b54e2594262949edf0214f5cac7c67792dd60f5575c6608b9bda1524fd2948517ed19b91dbd94ebb468666419b578079fd94c26090d03c09a",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "en_km",
            approxMb = 29,
            tinyAsrLangs = listOf("km", "en"),
            asset = VerifiedGzAsset(
                fileName = "en-km.tzf",
                gzFileName = "en-km.tzf.gz",
                url = "$BASE_URL/en-km.tzf.gz",
                expectedGzBytes = 30_127_841L,
                sha512Hex = "7a662918eac82837289b05d13abe898d76adc6c892789519415bcd478860a16924745e49e664061773380ce8b0d235438ed286ecff8cbca37e261d31eab7cf94",
                blake3Hex512 = "b597bf79971f4f0687bc08702821586ae7fe39f419180c33296e8d978d56d5fcd11aa80cba74bf82bdb3833ca052ffc2e5bb1a7165c368a8043f4dfe0a2a87dd",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "en_es_it_pt",
            approxMb = 31,
            tinyAsrLangs = listOf("es", "pt", "it", "en"),
            asset = VerifiedGzAsset(
                fileName = "en-es-it-pt.tzf",
                gzFileName = "en-es-it-pt.tzf.gz",
                url = "$BASE_URL/en-es-it-pt.tzf.gz",
                expectedGzBytes = 32_201_841L,
                sha512Hex = "da6983ffe5184abdfc9c490bdca37fe7c61144229099b3f9d24f2a40cdeeee3c29099a2ed04931e533d8df01342c46fcbe7b33523360526913f5407c3ddf20ad",
                blake3Hex512 = "44b7ce0d151be2aa5f8f24b46442ab02b379ea8648eb54486d2751392aa18611a831ed0051918f038ab3767e1b421221d0a980e4e96acc2690e983174ca83e5f",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "fr_de",
            approxMb = 31,
            tinyAsrLangs = listOf("fr", "de"),
            asset = VerifiedGzAsset(
                fileName = "fr-de.tzf",
                gzFileName = "fr-de.tzf.gz",
                url = "$BASE_URL/fr-de.tzf.gz",
                expectedGzBytes = 32_274_593L,
                sha512Hex = "979a2d456a8e5abce02f9fb821707efa184b2e6cea1451bff78a4773dcf9d8078998ab9c00b4ac776d3033436896db0d36a79029a869cbcf1e69aa3f38dd736c",
                blake3Hex512 = "80b7355d58f02d351d6be119b37d149b26df057d9190d29ca03591af4e94a0ef71097054208c775c1a1b40d37468fe48394b1386e5c173d7e7837b83b848d3d0",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
        PackSpec(
            id = "yue",
            approxMb = 38,
            tinyAsrLangs = listOf("yue"),
            asset = VerifiedGzAsset(
                fileName = "yue.tzf",
                gzFileName = "yue.tzf.gz",
                url = "$BASE_URL/yue.tzf.gz",
                expectedGzBytes = 39_728_127L,
                sha512Hex = "17656202f8c2fd291860b39e32329d62d6a253518582e2b25cd3128d5c84ed9fa0977d0e07c8bac16bf9c8b261d5d5e5b33c306affe8df1479468117d1d680e3",
                blake3Hex512 = "c081a7cb2fe7e07b8511424070ab1dd24b8e96febdae4f95391f4a6fa44b22c91ab366ec5f59ce9c6240a610c0512bff0d1424befc3f0ca26e33e5ea7e7a95c9",
                maxUncompressedBytes = MODEL_MAX_UNCOMPRESSED_BYTES,
            ),
        ),
    )

    private val packsById: Map<String, PackSpec> = PACKS.associateBy { it.id }

    fun packById(id: String): PackSpec? = packsById[id]

    fun expectedPackForSpeechLocale(speechLocale: String?): PackSpec? {
        val norm = normalizeLocale(speechLocale)
        return when {
            norm == "zh-hk" || norm == "zh-hant-hk" || norm == "zh-mo" || norm == "zh-hant-mo" ||
                norm == "yue" || norm.startsWith("yue-") -> packById("yue")
            norm.startsWith("zh") -> packById("zh")
            norm == "en" || norm.startsWith("en-") -> packById("en_ru_uk")
            norm == "ru" || norm.startsWith("ru-") -> packById("en_ru_uk")
            norm == "uk" || norm.startsWith("uk-") -> packById("en_ru_uk")
            norm == "ja" || norm.startsWith("ja-") -> packById("ja")
            norm == "ko" || norm.startsWith("ko-") -> packById("ko")
            norm == "vi" || norm.startsWith("vi-") -> packById("vi")
            norm == "th" || norm.startsWith("th-") -> packById("th_lo")
            norm == "lo" || norm.startsWith("lo-") -> packById("th_lo")
            norm == "id" || norm.startsWith("id-") -> packById("id_ms")
            norm == "ms" || norm.startsWith("ms-") -> packById("id_ms")
            norm == "my" || norm.startsWith("my-") -> packById("my")
            norm == "km" || norm.startsWith("km-") -> packById("en_km")
            norm == "es" || norm.startsWith("es-") -> packById("en_es_it_pt")
            norm == "pt" || norm.startsWith("pt-") -> packById("en_es_it_pt")
            norm == "it" || norm.startsWith("it-") -> packById("en_es_it_pt")
            norm == "fr" || norm.startsWith("fr-") -> packById("fr_de")
            norm == "de" || norm.startsWith("de-") -> packById("fr_de")
            else -> null
        }
    }

    /**
     * Resolves `(PackSpec, tinyAsrLangCode)` strictly from already-installed packs.
     * Returns `null` when the locale is unsupported (e.g. `fil-PH` / `tl-PH`) or not yet installed.
     */
    fun resolveTargetForSpeechLocale(
        speechLocale: String?,
        installedPackIds: Set<String>,
    ): Pair<PackSpec, String>? {
        if (installedPackIds.isEmpty()) return null
        val norm = normalizeLocale(speechLocale)
        fun pickFirst(candidates: List<Pair<String, String>>): Pair<PackSpec, String>? {
            for ((packId, lang) in candidates) {
                if (packId in installedPackIds) {
                    val spec = packById(packId)
                    if (spec != null) return spec to lang
                }
            }
            return null
        }
        return when {
            norm == "zh-cn" || norm == "zh-sg" || norm == "zh-hans" || norm.startsWith("zh-hans-") ->
                pickFirst(listOf("zh" to "zh-Hans"))
            norm == "zh-hk" || norm == "zh-hant-hk" || norm == "zh-mo" || norm == "zh-hant-mo" ||
                norm == "yue" || norm.startsWith("yue-") ->
                pickFirst(listOf("yue" to "yue", "zh" to "zh-Hant"))
            norm == "zh" || norm == "zh-tw" || norm == "zh-hant" || norm.startsWith("zh-hant-") || norm.startsWith("zh-") ->
                pickFirst(listOf("zh" to "zh-Hant"))
            norm == "en" || norm.startsWith("en-") ->
                pickFirst(listOf("en_ru_uk" to "en", "en_es_it_pt" to "en", "en_km" to "en"))
            norm == "ja" || norm.startsWith("ja-") -> pickFirst(listOf("ja" to "ja"))
            norm == "ko" || norm.startsWith("ko-") -> pickFirst(listOf("ko" to "ko"))
            norm == "vi" || norm.startsWith("vi-") -> pickFirst(listOf("vi" to "vi"))
            norm == "th" || norm.startsWith("th-") -> pickFirst(listOf("th_lo" to "th"))
            norm == "lo" || norm.startsWith("lo-") -> pickFirst(listOf("th_lo" to "lo"))
            norm == "id" || norm.startsWith("id-") -> pickFirst(listOf("id_ms" to "id"))
            norm == "ms" || norm.startsWith("ms-") -> pickFirst(listOf("id_ms" to "ms"))
            norm == "my" || norm.startsWith("my-") -> pickFirst(listOf("my" to "my"))
            norm == "km" || norm.startsWith("km-") -> pickFirst(listOf("en_km" to "km"))
            norm == "es" || norm.startsWith("es-") -> pickFirst(listOf("en_es_it_pt" to "es"))
            norm == "pt" || norm.startsWith("pt-") -> pickFirst(listOf("en_es_it_pt" to "pt"))
            norm == "it" || norm.startsWith("it-") -> pickFirst(listOf("en_es_it_pt" to "it"))
            norm == "fr" || norm.startsWith("fr-") -> pickFirst(listOf("fr_de" to "fr"))
            norm == "de" || norm.startsWith("de-") -> pickFirst(listOf("fr_de" to "de"))
            norm == "ru" || norm.startsWith("ru-") -> pickFirst(listOf("en_ru_uk" to "ru"))
            norm == "uk" || norm.startsWith("uk-") -> pickFirst(listOf("en_ru_uk" to "uk"))
            norm == "fil" || norm.startsWith("fil-") || norm == "tl" || norm.startsWith("tl-") -> null
            else -> null
        }
    }

    private fun normalizeLocale(raw: String?): String {
        val t = raw?.trim()?.replace('_', '-')?.lowercase()
        return if (t.isNullOrEmpty()) "zh-tw" else t
    }
}
