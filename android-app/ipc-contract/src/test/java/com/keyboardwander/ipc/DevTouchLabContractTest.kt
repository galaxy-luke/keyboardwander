package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DevTouchLabContractTest {

    @Test
    fun threeLockSecurityGate_rejectsNormalUsersAndExternalPackages() {
        val tok = DevTouchLabContract.newSessionToken()
        assertTrue(DevTouchLabContract.isValidToken(tok))
        val opts = DevTouchLabContract.buildPrivateImeOptions(tok)

        // All 3 locks satisfied -> allowed
        assertEquals(
            tok,
            DevTouchLabContract.extractSessionToken(
                privateImeOptions = opts,
                editorPackageName = "com.keyboardwander.ime",
                hostPackageName = "com.keyboardwander.ime",
                devUnlocked = true,
            ),
        )
        // Comma-separated extra options still work
        assertEquals(
            tok,
            DevTouchLabContract.extractSessionToken(
                privateImeOptions = "nm, $opts, other=1",
                editorPackageName = "com.keyboardwander.ime",
                hostPackageName = "com.keyboardwander.ime",
                devUnlocked = true,
            ),
        )
        // Lock 1 fails: dev mode not unlocked
        assertNull(
            DevTouchLabContract.extractSessionToken(
                privateImeOptions = opts,
                editorPackageName = "com.keyboardwander.ime",
                hostPackageName = "com.keyboardwander.ime",
                devUnlocked = false,
            ),
        )
        // Lock 2 fails: external app trying to spoof privateImeOptions
        assertNull(
            DevTouchLabContract.extractSessionToken(
                privateImeOptions = opts,
                editorPackageName = "jp.naver.line.android",
                hostPackageName = "com.keyboardwander.ime",
                devUnlocked = true,
            ),
        )
        // Lock 3 fails: path traversal or malformed token rejected
        assertFalse(DevTouchLabContract.isValidToken("../escape"))
        assertFalse(DevTouchLabContract.isValidToken("short"))
        assertNull(
            DevTouchLabContract.extractSessionToken(
                privateImeOptions = "${DevTouchLabContract.PRIVATE_IME_OPT_PREFIX}../../evil.txt",
                editorPackageName = "com.keyboardwander.ime",
                hostPackageName = "com.keyboardwander.ime",
                devUnlocked = true,
            ),
        )
    }

    @Test
    fun layoutAndEventJsonlRoundTrip_preservesExactGeometryAndUnicodeLabels() {
        val layout = DevTouchLabContract.LayoutSnapshot(
            layoutSeq = 3,
            mode = "DAQIAN_41",
            kbW = 1080f,
            kbH = 780f,
            rowH = 148f,
            density = 3f,
            rowCount = 5,
            hasNumberRow = false,
            keyGapDp = 3,
            rowGapDp = 5,
            heightPercent = 100,
            keys = listOf(
                DevTouchLabContract.LayoutKeyGeom(
                    index = 0,
                    label = "ㄅ",
                    code = '1'.code,
                    action = "CHAR",
                    row = 0,
                    col = 0,
                    left = 7.5f,
                    top = 12f,
                    right = 105.5f,
                    bottom = 160f,
                    visCx = 51.2f,
                    visCy = 92.5f,
                    isFunc = false,
                ),
                DevTouchLabContract.LayoutKeyGeom(
                    index = 10,
                    label = "ㄆ",
                    code = 'q'.code,
                    action = "CHAR",
                    row = 1,
                    col = 0,
                    left = 7.5f,
                    top = 175f,
                    right = 105.5f,
                    bottom = 323f,
                    visCx = 51.2f,
                    visCy = 255.5f,
                    isFunc = false,
                ),
            ),
        )
        val ev = DevTouchLabContract.TouchEventRecord(
            seq = 12,
            tsMs = 1735350001234L,
            layoutSeq = 3,
            mode = "DAQIAN_41",
            actionName = "CHAR",
            keyLabel = "ㄆ",
            keyCode = 'q'.code,
            keyIndex = 10,
            keyRow = 1,
            keyCol = 0,
            rawDownX = 56.25f,
            rawDownY = 178.5f,
            rawUpX = 57.1f,
            rawUpY = 176.25f,
            effX = 56.25f,
            effY = 178.5f,
            keyLeft = 7.5f,
            keyTop = 175f,
            keyRight = 105.5f,
            keyBottom = 323f,
            visCx = 51.2f,
            visCy = 255.5f,
            touchMajorPx = 28.5f,
            touchMinorPx = 21.0f,
            holdMs = 54L,
            dragDistPx = 2.4f,
            wasRetargeted = false,
            wasGapFallback = true,
            kbW = 1080f,
            kbH = 780f,
            rowH = 148f,
            density = 3f,
        )

        val lines = sequenceOf(
            DevTouchLabContract.encodeLayoutLine(layout),
            DevTouchLabContract.encodeEventLine(ev),
            "corrupted-not-json",
            "",
        )
        val parsed = DevTouchLabContract.parseSessionLines(lines)
        assertEquals(1, parsed.layouts.size)
        assertEquals(1, parsed.events.size)

        val gotL = parsed.layouts[3]
        assertNotNull(gotL)
        assertEquals("DAQIAN_41", gotL!!.mode)
        assertEquals(2, gotL.keys.size)
        assertEquals("ㄅ", gotL.keys[0].label)
        assertEquals(92.5f, gotL.keys[0].visCy, 0.02f)

        val gotE = parsed.events[0]
        assertEquals(12, gotE.seq)
        assertEquals(1735350001234L, gotE.tsMs)
        assertEquals("ㄆ", gotE.keyLabel)
        assertEquals(178.5f, gotE.rawDownY, 0.02f)
        assertTrue(gotE.wasGapFallback)
        assertFalse(gotE.wasRetargeted)
    }

    @Test
    fun parseSessionLines_isolatesBadUnicodeEscapesAndDeepNestingWithoutCrashing() {
        val goodLayout = DevTouchLabContract.LayoutSnapshot(
            layoutSeq = 7,
            mode = "EN",
            kbW = 1080f,
            kbH = 720f,
            rowH = 144f,
            density = 3f,
            rowCount = 4,
            hasNumberRow = false,
            keyGapDp = 3,
            rowGapDp = 5,
            heightPercent = 100,
            keys = emptyList(),
        )
        val deeplyNested = "{\"a\":".repeat(500) + "1" + "}".repeat(500)
        val deeplyNestedArr = "{\"a\":" + "[".repeat(500) + "1" + "]".repeat(500) + "}"
        val badHexEscape = "{\"t\":\"L\",\"mode\":\"\\uZZZZ\"}"
        val negativeHexEscape = "{\"t\":\"L\",\"mode\":\"\\u-123\"}"
        val shortHexEscape = "{\"t\":\"L\",\"mode\":\"\\u12\"}"
        val badNumberToken = "{\"t\":\"L\",\"seq\":1.2.3,\"mode\":\"BAD\"}"
        val badBareToken = "{\"t\":\"L\",\"seq\":xyz,\"mode\":\"BAD\"}"

        val parsed = DevTouchLabContract.parseSessionLines(
            sequenceOf(
                badHexEscape,
                negativeHexEscape,
                shortHexEscape,
                badNumberToken,
                badBareToken,
                deeplyNested,
                deeplyNestedArr,
                DevTouchLabContract.encodeLayoutLine(goodLayout),
            ),
        )
        assertEquals(1, parsed.layouts.size)
        assertEquals("EN", parsed.layouts[7]?.mode)
        assertTrue(parsed.events.isEmpty())
    }

    @Test
    fun appendLineCapped_enforcesMaxSessionLinesCap() {
        val tmp = java.io.File.createTempFile("dev_touch_cap_", ".jsonl")
        try {
            // Seed file with MAX_SESSION_LINES - 2 lines, then append up to cap
            val seedCount = DevTouchLabContract.MAX_SESSION_LINES - 2
            tmp.bufferedWriter(Charsets.UTF_8).use { w ->
                repeat(seedCount) {
                    w.write("{}\n")
                }
            }
            assertTrue(DevTouchLabContract.appendLineCapped(tmp, "{\"seq\":1}"))
            assertTrue(DevTouchLabContract.appendLineCapped(tmp, "{\"seq\":2}"))
            val sizeAtCap = tmp.length()
            assertFalse(DevTouchLabContract.appendLineCapped(tmp, "{\"seq\":3}"))
            assertEquals(sizeAtCap, tmp.length())
        } finally {
            tmp.delete()
        }
    }
}
