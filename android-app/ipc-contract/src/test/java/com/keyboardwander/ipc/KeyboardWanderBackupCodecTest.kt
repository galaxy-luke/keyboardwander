package com.keyboardwander.ipc

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardWanderBackupCodecTest {

    @Test
    fun roundTrip_preservesUnknownTopLevelFieldsWithoutOverridingKnownKeys() {
        val rawJson = JSONObject()
            .put("schemaVersion", 1)
            .put("exportedAtMs", 1700000000000L)
            .put("prefsProperties", "theme=0")
            .put("desktopCursorMode", "vim")
            .put("iosStyleProfile", 2)
            .toString()

        val decoded = KeyboardWanderBackupCodec.decodeFromUtf8(rawJson.toByteArray(Charsets.UTF_8))
        assertNotNull(decoded)
        decoded!!

        val reencoded = JSONObject(String(KeyboardWanderBackupCodec.encodeToUtf8(decoded), Charsets.UTF_8))
        assertEquals(1, reencoded.getInt("schemaVersion"))
        assertEquals("vim", reencoded.getString("desktopCursorMode"))
        assertEquals(2, reencoded.getInt("iosStyleProfile"))

        // Known keys inside extraFieldsJson must never clobber canonical fields
        val spoofed = decoded.copy(
            extraFieldsJson = JSONObject()
                .put("schemaVersion", 99)
                .put("futureFlag", true)
                .toString(),
        )
        val spoofedOut = JSONObject(String(KeyboardWanderBackupCodec.encodeToUtf8(spoofed), Charsets.UTF_8))
        assertEquals(1, spoofedOut.getInt("schemaVersion"))
        assertEquals(true, spoofedOut.getBoolean("futureFlag"))
    }

    @Test
    fun decode_rejectsUnsupportedSchemaVersion() {
        val future = JSONObject().put("schemaVersion", 2).toString()
        assertNull(KeyboardWanderBackupCodec.decodeFromUtf8(future.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun userPhrases_roundTripAndBackwardCompatAndFormatterSanitizes() {
        val snap = KeyboardWanderBackupCodec.BackupSnapshot(
            schemaVersion = 1,
            exportedAtMs = 1700000000000L,
            userPhrases = listOf(
                EncryptedUserDb.UserPhraseEntry("鍵盤漫遊", "ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", 250, EncryptedUserDb.SOURCE_EXTERNAL),
                EncryptedUserDb.UserPhraseEntry("bad phrase", "ㄐㄧㄢˋ", 10, EncryptedUserDb.SOURCE_MANUAL),
                EncryptedUserDb.UserPhraseEntry("壞注音", "abc-def", 10, EncryptedUserDb.SOURCE_MANUAL),
            ),
        )
        val encoded = KeyboardWanderBackupCodec.encodeToUtf8(snap)
        val decoded = KeyboardWanderBackupCodec.decodeFromUtf8(encoded)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.userPhrases.size)
        assertEquals("鍵盤漫遊", decoded.userPhrases[0].phrase)
        assertEquals("ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", decoded.userPhrases[0].reading)
        assertEquals(250, decoded.userPhrases[0].weight)
        assertEquals(EncryptedUserDb.SOURCE_EXTERNAL, decoded.userPhrases[0].source)

        // Legacy v1 JSON lacking "userPhrases" decodes cleanly to emptyList()
        val legacyJson = JSONObject()
            .put("schemaVersion", 1)
            .put("exportedAtMs", 1700000000000L)
            .put("prefsProperties", "")
            .toString()
        val legacyDecoded = KeyboardWanderBackupCodec.decodeFromUtf8(legacyJson.toByteArray(Charsets.UTF_8))
        assertNotNull(legacyDecoded)
        assertEquals(0, legacyDecoded!!.userPhrases.size)

        // Formatter produces 4-col weighted lines ("phrase reading weight src\n") and skips malformed entries
        val formatted = EncryptedUserDb.formatForMcBopomofo(snap.userPhrases)
        assertEquals("鍵盤漫遊 ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ 250 e\n", formatted)
        assertEquals("m", EncryptedUserDb.sourceCodeForEngine(EncryptedUserDb.SOURCE_MANUAL))
        assertEquals("a", EncryptedUserDb.sourceCodeForEngine(EncryptedUserDb.SOURCE_AUTO))
        assertEquals("e", EncryptedUserDb.sourceCodeForEngine(EncryptedUserDb.SOURCE_EXTERNAL))
        assertEquals("m", EncryptedUserDb.sourceCodeForEngine("unknown"))
        assertTrue(EncryptedUserDb.SQL_USER_PHRASE_SOURCE_MERGE.contains("excluded.source = 'manual'"))
        assertTrue(EncryptedUserDb.SQL_USER_PHRASE_PRIORITY_ORDER.contains("WHEN source = 'auto' THEN 1"))
        assertEquals("ㄉㄜ˙", EncryptedUserDb.sanitizeReadingToken("ㄉㄜ˙"))
        assertNull(EncryptedUserDb.sanitizeReadingToken("˙ㄉㄜ"))
        assertNull(EncryptedUserDb.sanitizeReadingToken("ㄉˊㄜ"))
        assertNull(EncryptedUserDb.sanitizeReadingToken("˙ㄉㄜ˙"))
        assertNull(EncryptedUserDb.sanitizeReadingToken("-ㄅㄚ"))
        assertNull(EncryptedUserDb.sanitizePhraseToken("has space"))
        assertNull(EncryptedUserDb.sanitizePhraseToken("has\u0000nul"))
        assertNull(EncryptedUserDb.sanitizePhraseToken("#comment"))
        assertNull(EncryptedUserDb.sanitizePhraseToken("MACRO@DATE"))

        // UTF-8 byte budget truncation keeps highest-priority leading entries (Review H1)
        val longLineEntries = listOf(
            EncryptedUserDb.UserPhraseEntry("鍵盤", "ㄐㄧㄢˋ-ㄆㄢˊ", 500, EncryptedUserDb.SOURCE_MANUAL),
            EncryptedUserDb.UserPhraseEntry("漫遊", "ㄇㄢˋ-ㄧㄡˊ", 400, EncryptedUserDb.SOURCE_AUTO),
            EncryptedUserDb.UserPhraseEntry("台灣", "ㄊㄞˊ-ㄨㄢ", 300, EncryptedUserDb.SOURCE_EXTERNAL),
        )
        val oneLineBytes = "鍵盤 ㄐㄧㄢˋ-ㄆㄢˊ 500 m\n".toByteArray(Charsets.UTF_8).size
        val capped = EncryptedUserDb.formatForMcBopomofo(longLineEntries, maxUtf8Bytes = oneLineBytes + 5)
        assertEquals("鍵盤 ㄐㄧㄢˋ-ㄆㄢˊ 500 m\n", capped)
        assertTrue(capped.toByteArray(Charsets.UTF_8).size <= oneLineBytes + 5)

        // All three source codes serialize cleanly with clamped weights
        val allThree = EncryptedUserDb.formatForMcBopomofo(longLineEntries)
        assertEquals(
            "鍵盤 ㄐㄧㄢˋ-ㄆㄢˊ 500 m\n漫遊 ㄇㄢˋ-ㄧㄡˊ 400 a\n台灣 ㄊㄞˊ-ㄨㄢ 300 e\n",
            allThree,
        )
    }
}
