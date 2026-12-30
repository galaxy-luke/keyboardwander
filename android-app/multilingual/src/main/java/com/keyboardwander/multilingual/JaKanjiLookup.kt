package com.keyboardwander.multilingual

/**
 * Pure lookup seam for optional offline Japanese Hiragana -> Kanji/Katakana dictionaries.
 */
interface JaKanjiLookup {
    fun lookup(hiragana: String, exactLimit: Int = 12, prefixLimit: Int = 4): List<String>

    fun close() {}
}
