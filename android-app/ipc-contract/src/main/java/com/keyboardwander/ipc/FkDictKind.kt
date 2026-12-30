package com.keyboardwander.ipc

/**
 * Single Kotlin source of truth for FKDICT01 binary kind identifiers.
 * Must stay synchronized with `lexicon-pipeline/fkdict_kinds.py`.
 */
object FkDictKind {
    const val SHORTHAND = 1
    const val SYMSPELL_EN = 2
    const val PINYIN = 3
    const val TOPIC_PACK = 4
    const val DICT_PATCH = 5
    const val NGRAM = 6
    const val JA_KANJI = 7
    const val YUE_JYUTPING = 8
    // 9..15 reserved for future external language packs

    val ALL_DEFINED_KINDS: Map<String, Int> = linkedMapOf(
        "SHORTHAND" to SHORTHAND,
        "SYMSPELL_EN" to SYMSPELL_EN,
        "PINYIN" to PINYIN,
        "TOPIC_PACK" to TOPIC_PACK,
        "DICT_PATCH" to DICT_PATCH,
        "NGRAM" to NGRAM,
        "JA_KANJI" to JA_KANJI,
        "YUE_JYUTPING" to YUE_JYUTPING,
    )
}
