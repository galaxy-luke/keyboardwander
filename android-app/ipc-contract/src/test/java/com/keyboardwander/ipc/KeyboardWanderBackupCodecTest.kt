package com.keyboardwander.ipc

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}
