package com.keyboardwander.ipc

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated guard against Android ART ICU4C regex incompatibilities across :ipc-contract objects
 * (prevents regressions like v1.4.9 where OpenJDK accepted (?U) but ART crashed at <clinit>).
 */
class IcuRegexCompatibilityTest {

    private fun assertAllRegexFieldsIcuSafe(target: Any, minExpectedCount: Int) {
        val cls = target.javaClass
        var checked = 0
        for (field in cls.declaredFields) {
            if (field.type == Regex::class.java) {
                field.isAccessible = true
                val regex = field.get(target) as Regex
                val pattern = regex.pattern
                checked++
                assertFalse(
                    "Android ICU4C rejects (?U) flag in ${cls.simpleName}.${field.name}: $pattern",
                    pattern.contains("(?U)") || Regex("""\(\?[a-zA-Z]*U""").containsMatchIn(pattern),
                )
                for (i in 0 until pattern.length - 1) {
                    if (pattern[i] == '\\') {
                        val next = pattern[i + 1]
                        assertTrue(
                            "Avoid backslash-escaped non-ASCII char in ${cls.simpleName}.${field.name}: \\$next",
                            next.code < 0x80,
                        )
                    }
                }
            }
        }
        assertTrue(
            "Expected at least $minExpectedCount Regex fields on ${cls.simpleName}, found $checked",
            checked >= minExpectedCount,
        )
    }

    @Test
    fun allIpcContractRegexFields_areAndroidIcuCompatible() {
        assertAllRegexFieldsIcuSafe(VoiceTranscriptGuard, minExpectedCount = 4)
        assertAllRegexFieldsIcuSafe(VoiceErrorClassifier, minExpectedCount = 2)
        assertAllRegexFieldsIcuSafe(EmailHistoryStore, minExpectedCount = 2)
    }
}
