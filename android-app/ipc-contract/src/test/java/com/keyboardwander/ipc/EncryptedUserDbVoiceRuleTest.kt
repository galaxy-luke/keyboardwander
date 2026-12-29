package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedUserDbVoiceRuleTest {

    /**
     * Minimal schema-checked in-memory mirror of `personal_shortcut` parsed directly from
     * [EncryptedUserDb.PERSONAL_SHORTCUT_TABLE_SQL], failing with "no such column" if SQL
     * references any undeclared column (e.g. legacy `grp` instead of `group_code`).
     */
    private class SchemaCheckedShortcutTable(ddl: String) {
        val columns: Set<String> = Regex("""^\s*([a-z_]+)\s+(?:TEXT|INTEGER)\b""", RegexOption.MULTILINE)
            .findAll(ddl)
            .map { it.groupValues[1] }
            .toSet()

        val rows = LinkedHashMap<Pair<String, String>, Map<String, Any>>()

        fun queryCount(sql: String, args: Array<String>): Int {
            val whereClause = Regex("""WHERE\s+(.+)$""", RegexOption.IGNORE_CASE)
                .find(sql)?.groupValues?.get(1)
                ?: throw IllegalArgumentException("Unexpected query: $sql")
            val cols = Regex("""([a-z_]+)\s*=\s*\?""", RegexOption.IGNORE_CASE)
                .findAll(whereClause)
                .map { it.groupValues[1] }
                .toList()
            require(cols.size == args.size) { "Arg count mismatch for $sql" }
            for (col in cols) {
                require(col in columns) { "no such column: $col (table columns=$columns)" }
            }
            return rows.values.count { row ->
                cols.indices.all { i -> row[cols[i]] == args[i] }
            }
        }

        fun insert(table: String, values: Map<String, Any>): Long {
            require(table == "personal_shortcut") { "no such table: $table" }
            for (col in values.keys) {
                require(col in columns) { "no such column: $col (table columns=$columns)" }
            }
            val groupCode = values[EncryptedUserDb.COL_GROUP_CODE] as String
            val triggerKey = values[EncryptedUserDb.COL_TRIGGER_KEY] as String
            val pk = groupCode to triggerKey
            if (pk in rows) return -1L
            rows[pk] = LinkedHashMap(values)
            return rows.size.toLong()
        }
    }

    @Test
    fun insertVoiceRuleIfAbsent_storesGroupCodeAndDuplicateIsNoOp() {
        val table = SchemaCheckedShortcutTable(EncryptedUserDb.PERSONAL_SHORTCUT_TABLE_SQL)
        assertEquals(
            setOf("group_code", "trigger_key", "expansion", "updated_at"),
            table.columns,
        )

        var invalidations = 0
        val firstInserted = EncryptedUserDb.insertVoiceRuleIfAbsentCore(
            rawTrigger = " 花蘇 ",
            rawExpansion = " 花書 ",
            nowMs = 1_700_000_000_000L,
            queryCount = table::queryCount,
            insertRow = table::insert,
            onInserted = { invalidations++ },
        )
        assertTrue(firstInserted)
        assertEquals(1, invalidations)
        assertEquals(1, table.rows.size)

        val stored = table.rows[EncryptedUserDb.GROUP_VOICE_PUNCT to "花蘇"]!!
        assertEquals(EncryptedUserDb.GROUP_VOICE_PUNCT, stored["group_code"])
        assertEquals("花蘇", stored["trigger_key"])
        assertEquals("花書", stored["expansion"])
        assertEquals(1_700_000_000_000L, stored["updated_at"])

        // Calling again with same trigger must be a no-op and must not overwrite existing rule
        val duplicateInserted = EncryptedUserDb.insertVoiceRuleIfAbsentCore(
            rawTrigger = "花蘇",
            rawExpansion = "花叔",
            nowMs = 1_700_000_005_000L,
            queryCount = table::queryCount,
            insertRow = table::insert,
            onInserted = { invalidations++ },
        )
        assertFalse(duplicateInserted)
        assertEquals(1, invalidations)
        assertEquals(1, table.rows.size)
        assertEquals("花書", table.rows[EncryptedUserDb.GROUP_VOICE_PUNCT to "花蘇"]!!["expansion"])
    }

    @Test
    fun insertVoiceRuleIfAbsent_enforcesInputValidationAndRuleCap() {
        val table = SchemaCheckedShortcutTable(EncryptedUserDb.PERSONAL_SHORTCUT_TABLE_SQL)

        assertFalse(
            EncryptedUserDb.insertVoiceRuleIfAbsentCore(
                rawTrigger = "   ",
                rawExpansion = "測試",
                nowMs = 1L,
                queryCount = table::queryCount,
                insertRow = table::insert,
            ),
        )
        assertFalse(
            EncryptedUserDb.insertVoiceRuleIfAbsentCore(
                rawTrigger = "同詞",
                rawExpansion = "同詞",
                nowMs = 1L,
                queryCount = table::queryCount,
                insertRow = table::insert,
            ),
        )
        assertEquals(0, table.rows.size)

        // Non-voice shortcut in another group must not count toward MAX_VOICE_PUNCT_RULES
        table.insert(
            "personal_shortcut",
            mapOf(
                EncryptedUserDb.COL_GROUP_CODE to EncryptedUserDb.GROUP_ZH_TW,
                EncryptedUserDb.COL_TRIGGER_KEY to "addr",
                EncryptedUserDb.COL_EXPANSION to "台北市",
                EncryptedUserDb.COL_UPDATED_AT to 1L,
            ),
        )

        repeat(EncryptedUserDb.MAX_VOICE_PUNCT_RULES) { i ->
            assertTrue(
                "Expected rule #$i to insert",
                EncryptedUserDb.insertVoiceRuleIfAbsentCore(
                    rawTrigger = "錯詞$i",
                    rawExpansion = "正詞$i",
                    nowMs = 100L + i,
                    queryCount = table::queryCount,
                    insertRow = table::insert,
                ),
            )
        }
        assertFalse(
            EncryptedUserDb.insertVoiceRuleIfAbsentCore(
                rawTrigger = "超額錯詞",
                rawExpansion = "超額正詞",
                nowMs = 999L,
                queryCount = table::queryCount,
                insertRow = table::insert,
            ),
        )
        assertEquals(EncryptedUserDb.MAX_VOICE_PUNCT_RULES + 1, table.rows.size)
    }

    @Test
    fun voiceRuleSqlConstants_useGroupCodeAndNotLegacyGrp() {
        assertTrue(EncryptedUserDb.SQL_COUNT_VOICE_RULE_BY_TRIGGER.contains("group_code"))
        assertTrue(EncryptedUserDb.SQL_COUNT_VOICE_RULES.contains("group_code"))
        assertFalse(Regex("""\bgrp\b""").containsMatchIn(EncryptedUserDb.SQL_COUNT_VOICE_RULE_BY_TRIGGER))
        assertFalse(Regex("""\bgrp\b""").containsMatchIn(EncryptedUserDb.SQL_COUNT_VOICE_RULES))
    }

    @Test
    fun insertVoiceRuleIfAbsent_normalizesTriggerToLowercaseForCaseInsensitiveDedup() {
        val table = SchemaCheckedShortcutTable(EncryptedUserDb.PERSONAL_SHORTCUT_TABLE_SQL)
        assertTrue(
            EncryptedUserDb.insertVoiceRuleIfAbsentCore(
                rawTrigger = " OKAY ",
                rawExpansion = "好",
                nowMs = 10L,
                queryCount = table::queryCount,
                insertRow = table::insert,
            ),
        )
        assertTrue((EncryptedUserDb.GROUP_VOICE_PUNCT to "okay") in table.rows)
        assertFalse(
            EncryptedUserDb.insertVoiceRuleIfAbsentCore(
                rawTrigger = "Okay",
                rawExpansion = "行",
                nowMs = 20L,
                queryCount = table::queryCount,
                insertRow = table::insert,
            ),
        )
        assertEquals("好", table.rows[EncryptedUserDb.GROUP_VOICE_PUNCT to "okay"]!!["expansion"])
    }

    /**
     * Evaluates the SQLite `CASE WHEN ... THEN ... ELSE ... END` expression in
     * [EncryptedUserDb.SQL_USER_PHRASE_SOURCE_MERGE] against concrete `(existing, incoming)`
     * source values, failing immediately if the SQL contains an unrecognized predicate shape.
     */
    private fun evaluateSourceMergeCase(sql: String, existing: String, incoming: String): String {
        val trimmed = sql.trim()
        assertTrue("Expected CASE expression: $trimmed", trimmed.startsWith("CASE ") && trimmed.endsWith(" END"))
        val whenMatches = Regex("""WHEN\s+(.+?)\s+THEN\s+'([a-z]+)'""").findAll(trimmed).toList()
        assertTrue("Expected at least one WHEN branch in $trimmed", whenMatches.isNotEmpty())
        val elseVal = Regex("""ELSE\s+'([a-z]+)'\s+END$""").find(trimmed)?.groupValues?.get(1)
            ?: throw AssertionError("Missing ELSE branch in $trimmed")

        fun evalAtom(atom: String): Boolean {
            val m = Regex("""^(user_phrase|excluded)\.source\s*=\s*'([a-z]+)'$""").matchEntire(atom.trim())
                ?: throw AssertionError("Unsupported predicate atom: '$atom'")
            val target = if (m.groupValues[1] == "user_phrase") existing else incoming
            return target == m.groupValues[2]
        }

        fun evalCondition(cond: String): Boolean =
            cond.split(Regex("""\s+OR\s+""")).any { orBranch ->
                orBranch.split(Regex("""\s+AND\s+""")).all { atom -> evalAtom(atom) }
            }

        for (wm in whenMatches) {
            if (evalCondition(wm.groupValues[1])) {
                return wm.groupValues[2]
            }
        }
        return elseVal
    }

    @Test
    fun userPhraseSourceMerge_executesCasePrecedenceManualOverExternalOverAuto() {
        val sql = EncryptedUserDb.SQL_USER_PHRASE_SOURCE_MERGE
        val cases = listOf(
            Triple("manual", "manual", "manual"),
            Triple("manual", "external", "manual"),
            Triple("manual", "auto", "manual"),
            Triple("external", "manual", "manual"),
            Triple("external", "external", "external"),
            Triple("external", "auto", "external"),
            Triple("auto", "manual", "manual"),
            Triple("auto", "external", "external"),
            Triple("auto", "auto", "auto"),
        )
        for ((existing, incoming, expected) in cases) {
            assertEquals(
                "Merge ($existing, $incoming)",
                expected,
                evaluateSourceMergeCase(sql, existing, incoming),
            )
        }
    }
}
