package com.keyboardwander.ipc

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Schema v1 JSON payload codec for .keyboardwanderbak zero-account encrypted backups.
 * Plaintext JSON lives ONLY in memory immediately before Argon2id + XChaCha20-Poly1305 encryption
 * (or immediately after decryption) and is never written unencrypted to disk.
 */
object KeyboardWanderBackupCodec {

    const val SCHEMA_VERSION = 1
    private const val MAX_EXTRA_KEYS = 64
    private const val MAX_EXTRA_JSON_BYTES = 64 * 1024
    private val KNOWN_KEYS = setOf(
        "schemaVersion",
        "exportedAtMs",
        "prefsProperties",
        "boosts",
        "shortcuts",
        "userPhrases",
        "pinnedClips",
        "emailHistory",
    )

    data class BackupSnapshot(
        val schemaVersion: Int = SCHEMA_VERSION,
        val exportedAtMs: Long = System.currentTimeMillis(),
        val prefsProperties: String = "",
        val boosts: List<EncryptedUserDb.BoostEntry> = emptyList(),
        val shortcuts: List<EncryptedUserDb.ShortcutEntry> = emptyList(),
        val userPhrases: List<EncryptedUserDb.UserPhraseEntry> = emptyList(),
        val pinnedClips: List<String> = emptyList(),
        val emailHistory: List<String> = emptyList(),
        /** Unknown top-level JSON fields preserved verbatim for forward/cross-platform interop. */
        val extraFieldsJson: String = "{}",
    )

    fun captureFromDevice(context: Context): BackupSnapshot {
        val prefsProps = KeyboardWanderPrefs.exportPropertiesString(context)
        val dbPair = EncryptedUserDb.exportPayload(context)
        val phrases = EncryptedUserDb.exportUserPhrases(context)
        val pinned = PinnedClipboardStore.loadPinned(context)
        val emails = EmailHistoryStore.loadEntries(context)
        return BackupSnapshot(
            schemaVersion = SCHEMA_VERSION,
            exportedAtMs = System.currentTimeMillis(),
            prefsProperties = prefsProps,
            boosts = dbPair?.first.orEmpty(),
            shortcuts = dbPair?.second.orEmpty(),
            userPhrases = phrases,
            pinnedClips = pinned,
            emailHistory = emails,
        )
    }

    fun restoreToDevice(context: Context, snapshot: BackupSnapshot, replaceExisting: Boolean = false): Boolean {
        if (snapshot.schemaVersion < 1 || snapshot.schemaVersion > SCHEMA_VERSION) return false
        val validatedProps = if (snapshot.prefsProperties.isNotBlank()) {
            KeyboardWanderPrefs.validateAndParseBackupProps(snapshot.prefsProperties) ?: return false
        } else {
            null
        }
        val dbOk = EncryptedUserDb.importPayload(
            context = context,
            boosts = snapshot.boosts,
            shortcuts = snapshot.shortcuts,
            replaceExisting = replaceExisting,
        )
        if (!dbOk) return false
        if (replaceExisting || snapshot.userPhrases.isNotEmpty()) {
            val phraseOk = EncryptedUserDb.importUserPhrases(
                context = context,
                phrases = snapshot.userPhrases,
                replaceExisting = replaceExisting,
            )
            if (!phraseOk) return false
        }
        if (replaceExisting) {
            PinnedClipboardStore.clearAllPinned(context)
        }
        for (clip in snapshot.pinnedClips.asReversed()) {
            PinnedClipboardStore.pinItem(context, clip)
        }
        if (replaceExisting) {
            EmailHistoryStore.clearAll(context)
        }
        for (email in snapshot.emailHistory.asReversed()) {
            EmailHistoryStore.recordEntry(context, email)
        }
        if (validatedProps != null && !KeyboardWanderPrefs.importValidatedProperties(context, validatedProps)) {
            return false
        }
        return true
    }

    fun encodeToUtf8(snapshot: BackupSnapshot): ByteArray {
        val root = JSONObject()
        root.put("schemaVersion", snapshot.schemaVersion)
        root.put("exportedAtMs", snapshot.exportedAtMs)
        root.put("prefsProperties", snapshot.prefsProperties)

        val boostsArr = JSONArray()
        for (b in snapshot.boosts) {
            boostsArr.put(
                JSONObject()
                    .put("ns", b.ns)
                    .put("k", b.key)
                    .put("p", b.phrase)
                    .put("c", b.count),
            )
        }
        root.put("boosts", boostsArr)

        val scArr = JSONArray()
        for (s in snapshot.shortcuts) {
            scArr.put(
                JSONObject()
                    .put("g", s.group)
                    .put("t", s.trigger)
                    .put("e", s.expansion),
            )
        }
        root.put("shortcuts", scArr)

        val upArr = JSONArray()
        for (u in snapshot.userPhrases) {
            upArr.put(
                JSONObject()
                    .put("p", u.phrase)
                    .put("r", u.reading)
                    .put("w", u.weight)
                    .put("s", u.source),
            )
        }
        root.put("userPhrases", upArr)

        val pinArr = JSONArray()
        for (p in snapshot.pinnedClips) pinArr.put(p)
        root.put("pinnedClips", pinArr)

        val emailArr = JSONArray()
        for (e in snapshot.emailHistory) emailArr.put(e)
        root.put("emailHistory", emailArr)

        // Preserve forward/cross-platform unknown fields without ever overriding known schema keys.
        if (snapshot.extraFieldsJson.isNotBlank() &&
            snapshot.extraFieldsJson.toByteArray(Charsets.UTF_8).size <= MAX_EXTRA_JSON_BYTES
        ) {
            runCatching {
                val extras = JSONObject(snapshot.extraFieldsJson)
                val it = extras.keys()
                var count = 0
                while (it.hasNext() && count < MAX_EXTRA_KEYS) {
                    val key = it.next()
                    if (key !in KNOWN_KEYS) {
                        root.put(key, extras.get(key))
                        count++
                    }
                }
            }
        }

        return root.toString().toByteArray(Charsets.UTF_8)
    }

    fun decodeFromUtf8(bytes: ByteArray): BackupSnapshot? {
        return runCatching {
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            val ver = root.optInt("schemaVersion", -1)
            if (ver < 1 || ver > SCHEMA_VERSION) return null
            val exportedAt = root.optLong("exportedAtMs", 0L)
            val prefsProps = root.optString("prefsProperties", "")

            val boosts = ArrayList<EncryptedUserDb.BoostEntry>()
            val boostsArr = root.optJSONArray("boosts")
            if (boostsArr != null) {
                for (i in 0 until minOf(boostsArr.length(), 6144)) {
                    val o = boostsArr.optJSONObject(i) ?: continue
                    val ns = o.optString("ns", "")
                    val k = o.optString("k", "")
                    val p = o.optString("p", "")
                    val c = o.optInt("c", 1).coerceIn(1, 1_000_000)
                    if (ns.isNotEmpty() && k.isNotEmpty() && p.isNotEmpty()) {
                        boosts.add(EncryptedUserDb.BoostEntry(ns, k, p, c))
                    }
                }
            }

            val shortcuts = ArrayList<EncryptedUserDb.ShortcutEntry>()
            val scArr = root.optJSONArray("shortcuts")
            if (scArr != null) {
                for (i in 0 until minOf(scArr.length(), 500)) {
                    val o = scArr.optJSONObject(i) ?: continue
                    val g = EncryptedUserDb.normalizeGroup(o.optString("g", EncryptedUserDb.GROUP_ALL))
                    val t = o.optString("t", "").trim().lowercase()
                    val rawE = o.optString("e", "")
                    val e = if (g == EncryptedUserDb.GROUP_VOICE_PUNCT) rawE else rawE.trim()
                    if (t.isNotEmpty() && e.isNotEmpty()) {
                        shortcuts.add(EncryptedUserDb.ShortcutEntry(g, t, e))
                    }
                }
            }

            val userPhrases = ArrayList<EncryptedUserDb.UserPhraseEntry>()
            val upArr = root.optJSONArray("userPhrases")
            if (upArr != null) {
                for (i in 0 until minOf(upArr.length(), EncryptedUserDb.MAX_USER_PHRASES)) {
                    val o = upArr.optJSONObject(i) ?: continue
                    val p = EncryptedUserDb.sanitizePhraseToken(o.optString("p", "")) ?: continue
                    val r = EncryptedUserDb.sanitizeReadingToken(o.optString("r", "")) ?: continue
                    val w = o.optInt("w", 100).coerceIn(1, 1_000_000)
                    val s = EncryptedUserDb.normalizePhraseSource(o.optString("s", EncryptedUserDb.SOURCE_MANUAL))
                    userPhrases.add(EncryptedUserDb.UserPhraseEntry(p, r, w, s))
                }
            }

            val pinned = ArrayList<String>()
            val pinArr = root.optJSONArray("pinnedClips")
            if (pinArr != null) {
                for (i in 0 until minOf(pinArr.length(), 30)) {
                    val v = pinArr.optString(i, "").trim()
                    if (v.isNotEmpty()) pinned.add(v)
                }
            }

            val emails = ArrayList<String>()
            val emailArr = root.optJSONArray("emailHistory")
            if (emailArr != null) {
                for (i in 0 until minOf(emailArr.length(), 60)) {
                    val v = emailArr.optString(i, "").trim().lowercase()
                    if (v.isNotEmpty()) emails.add(v)
                }
            }

            val extras = JSONObject()
            val keysIt = root.keys()
            var extraCount = 0
            while (keysIt.hasNext() && extraCount < MAX_EXTRA_KEYS) {
                val key = keysIt.next()
                if (key !in KNOWN_KEYS) {
                    extras.put(key, root.get(key))
                    extraCount++
                }
            }
            val serializedExtras = extras.toString()
            val safeExtras = if (serializedExtras.toByteArray(Charsets.UTF_8).size <= MAX_EXTRA_JSON_BYTES) {
                serializedExtras
            } else {
                "{}"
            }

            BackupSnapshot(
                schemaVersion = ver,
                exportedAtMs = exportedAt,
                prefsProperties = prefsProps,
                boosts = boosts,
                shortcuts = shortcuts,
                userPhrases = userPhrases,
                pinnedClips = pinned,
                emailHistory = emails,
                extraFieldsJson = safeExtras,
            )
        }.getOrNull()
    }
}
