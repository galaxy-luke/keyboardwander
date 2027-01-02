package com.keyboardwander.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.security.MessageDigest
import java.util.ArrayDeque

/**
 * Zero-PII Armored RAM-Only Clipboard History Manager.
 *
 * 6-Layer Privacy Defense:
 *  1. Opt-in only (default OFF in Settings).
 *  2. Strictly RAM-only (ArrayDeque, NEVER written to disk/SQLite/prefs/logs).
 *  3. Respects Android 13+ ClipDescription.EXTRA_IS_SENSITIVE & legacy IS_SENSITIVE flags.
 *  4. Paused in Armor Mode (password/OTP/incognito/locked screen) AND records suppressed clip
 *     fingerprints (timestamp + SHA-256 hash only, zero text stored) so leaving a password field
 *     never retroactively ingests a password copied during Armor Mode.
 *  5. Strict MIME check (text/plain or text/html only via item.text — NEVER calls coerceToText
 *     so content:// gallery/file URIs are never opened on the main thread).
 *  6. Smart filters: Luhn credit cards, alphanumeric/symbol/JWT/hex password tokens are skipped;
 *     OTPs (4-8 digits, 123-456, G-123456) get a 60s single-use pill ONLY with live auto-expiry.
 */
class ArmoredClipboardManager(private val context: Context) {

    data class ClipEntry(
        val id: Long,
        val text: String,
        val createdAtMs: Long,
        val expiresAtMs: Long,
        val isOtp: Boolean,
        val isPinned: Boolean = false,
    )

    interface Listener {
        fun onClipboardUpdated()
    }

    var listener: Listener? = null

    private val cm: ClipboardManager? =
        runCatching { context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager }.getOrNull()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var enabled = false
    private var armorPaused = false
    private var ttlMinutes = 15
    private var nextId = 1L
    private var lastSeenFingerprint: String = ""
    private var suppressedClipTimestamp: Long = -1L

    private val history = ArrayDeque<ClipEntry>(MAX_ITEMS)
    private var quickPill: ClipEntry? = null
    private var lastEntry: ClipEntry? = null
    private var consumedFingerprint: String = ""

    private val expiryTicker = Runnable {
        if (pruneExpired()) {
            listener?.onClipboardUpdated()
        }
        rescheduleExpiryTimer()
    }

    companion object {
        private const val MAX_ITEMS = 15
        internal const val MAX_TEXT_LEN = 12_288
        private const val QUICK_PILL_TTL_MS = 120_000L
        private const val OTP_PILL_TTL_MS = 60_000L
        // Lenient on purpose: anything shaped like an e-mail (also `mailto:`, `<a@b.co>`, `a@b.co,`) must never be
        // dropped by the password-token heuristic — users copy & paste e-mail addresses constantly.
        private val EMAIL_LIKE_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
        private val OTP_REGEX = Regex("""^(?:[A-Za-z]{1,2}-)?\d{4,8}$|^\d{3}[-\s]\d{3}$""")
        private val HEX_TOKEN_REGEX = Regex("""^[0-9a-fA-F]{32,}$""")

        /**
         * Returns remaining TTL milliseconds for a system clip based on its wall-clock timestamp,
         * or `null` if the clip has already expired relative to [ttlMinutes].
         * If [clipTimestampMs] is unavailable (<= 0) or skewed into the future, falls back to full TTL.
         */
        internal fun resolveRemainingTtlMs(
            clipTimestampMs: Long,
            wallNowMs: Long,
            ttlMinutes: Int,
        ): Long? {
            val maxAgeMs = ttlMinutes.coerceIn(5, 30) * 60_000L
            if (clipTimestampMs <= 0L || clipTimestampMs > wallNowMs) return maxAgeMs
            val ageMs = wallNowMs - clipTimestampMs
            return if (ageMs >= maxAgeMs) null else (maxAgeMs - ageMs)
        }

        /**
         * TTL for re-arming the quick-paste pill of an already-ingested clip, or `null` when it must stay hidden.
         *  - Keyboard re-open (`freshCopy = false`): regular clips re-arm only while still alive in history and
         *    not already pasted by the user; OTP never (60s single-use counted from the copy itself).
         *  - Identical text copied again (`freshCopy = true`): regular clips and OTP both re-arm with a full
         *    pill TTL, even if the previous pill was already pasted.
         */
        internal fun resolveRearmTtlMs(
            isOtp: Boolean,
            freshCopy: Boolean,
            alreadyConsumed: Boolean,
            historyExpiresAtMs: Long?,
            nowMs: Long,
        ): Long? {
            if (isOtp) return if (freshCopy) OTP_PILL_TTL_MS else null
            val remaining = (historyExpiresAtMs ?: return null) - nowMs
            if (remaining <= 0L) return null
            if (!freshCopy && alreadyConsumed) return null
            return minOf(QUICK_PILL_TTL_MS, remaining)
        }

        internal fun looksLikeOtp(s: String): Boolean = OTP_REGEX.matches(s)

        internal fun looksLikeEmailAddress(s: String): Boolean = EMAIL_LIKE_REGEX.containsMatchIn(s)

        internal fun looksLikeCreditCard(s: String): Boolean {
            val digits = buildString {
                for (c in s) {
                    if (c.isDigit()) append(c)
                    else if (c != ' ' && c != '-') return false
                }
            }
            if (digits.length !in 13..19) return false
            var sum = 0
            var dbl = false
            for (i in digits.length - 1 downTo 0) {
                var d = digits[i] - '0'
                if (dbl) {
                    d *= 2
                    if (d > 9) d -= 9
                }
                sum += d
                dbl = !dbl
            }
            return sum % 10 == 0
        }

        internal fun looksLikePasswordToken(s: String): Boolean {
            if (s.length < 8) return false
            if (s.any { it.isWhitespace() }) return false
            val lower = s.lowercase()
            if (lower.startsWith("http://") || lower.startsWith("https://")) return false
            if (looksLikeEmailAddress(s)) return false
            // Must be pure printable ASCII token to apply secret-token heuristics
            if (s.any { it.code < 33 || it.code > 126 }) return false

            // JWT (xxx.yyy.zzz), Bearer/API keys, or >=32-char hex/base64 secrets
            if (s.startsWith("eyJ") && s.count { it == '.' } == 2 && s.length >= 24) return true
            if (s.startsWith("sk-") || s.startsWith("pk_") || s.startsWith("ghp_") || s.startsWith("AIza")) return true
            if (HEX_TOKEN_REGEX.matches(s)) return true

            var classes = 0
            if (s.any { it in 'a'..'z' }) classes++
            if (s.any { it in 'A'..'Z' }) classes++
            if (s.any { it in '0'..'9' }) classes++
            if (s.any { !it.isLetterOrDigit() }) classes++

            // 3+ character classes (including mixed Upper+Lower+Digit like MyBankPass2026) OR long high-entropy token
            if (s.length <= 128 && classes >= 3) return true
            if (s.length >= 32 && classes >= 2 && !s.contains('/')) return true
            return false
        }
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!enabled) return@OnPrimaryClipChangedListener
        if (armorPaused) {
            recordSuppressedCurrentClip()
        } else {
            ingestCurrentPrimaryClip(freshCopy = true)
        }
    }

    fun configure(isEnabled: Boolean, ttlMin: Int) {
        val clamped = ttlMin.coerceIn(5, 30)
        val ttlChanged = (clamped != ttlMinutes)
        ttlMinutes = clamped
        if (ttlChanged && history.isNotEmpty()) {
            val now = SystemClock.elapsedRealtime()
            val maxExpires = now + ttlMinutes * 60_000L
            val updated = ArrayDeque<ClipEntry>(history.size)
            for (e in history) {
                val cappedExp = minOf(e.expiresAtMs, maxExpires)
                if (cappedExp > now) {
                    updated.addLast(e.copy(expiresAtMs = cappedExp))
                }
            }
            history.clear()
            history.addAll(updated)
            rescheduleExpiryTimer()
            listener?.onClipboardUpdated()
        }
        if (isEnabled == enabled) return
        enabled = isEnabled
        if (enabled) {
            runCatching { cm?.addPrimaryClipChangedListener(clipListener) }
        } else {
            runCatching { cm?.removePrimaryClipChangedListener(clipListener) }
            clearAll()
        }
    }

    fun setArmorPaused(paused: Boolean) {
        if (paused && !armorPaused) {
            // Snapshot current clip metadata so anything copied during Armor Mode won't leak afterward
            recordSuppressedCurrentClip()
        }
        armorPaused = paused
    }

    /**
     * Called on onStartInputView so newly copied clips while IME was inactive are picked up safely, and an
     * already-ingested clip whose 120s pill expired while the keyboard was closed re-arms its pill.
     */
    fun pollOnInputStart() {
        if (!enabled || armorPaused) return
        val pruned = pruneExpired()
        ingestCurrentPrimaryClip(freshCopy = false)
        if (pruned) listener?.onClipboardUpdated()
        rescheduleExpiryTimer()
    }

    fun getQuickPastePill(): ClipEntry? {
        if (!enabled || armorPaused) return null
        if (pruneExpired()) listener?.onClipboardUpdated()
        return quickPill
    }

    fun consumeQuickPastePill(): String? {
        val pill = getQuickPastePill() ?: return null
        quickPill = null
        consumedFingerprint = sha256Hex(pill.text)
        rescheduleExpiryTimer()
        listener?.onClipboardUpdated()
        return pill.text
    }

    fun getHistory(pinnedTexts: List<String> = emptyList()): List<ClipEntry> {
        if (!enabled || armorPaused) return emptyList()
        if (pruneExpired()) listener?.onClipboardUpdated()
        if (pinnedTexts.isEmpty()) return history.toList()
        val pinnedSet = pinnedTexts.toHashSet()
        val out = ArrayList<ClipEntry>(pinnedTexts.size + history.size)
        var pinId = -1L
        for (p in pinnedTexts) {
            out.add(
                ClipEntry(
                    id = pinId--,
                    text = p,
                    createdAtMs = 0L,
                    expiresAtMs = Long.MAX_VALUE,
                    isOtp = false,
                    isPinned = true,
                )
            )
        }
        for (e in history) {
            if (e.text !in pinnedSet) {
                out.add(e)
            }
        }
        return out
    }

    fun deleteEntry(id: Long) {
        val removedTexts = history.filter { it.id == id }.map { it.text }.toHashSet()
        val pillText = if (quickPill?.id == id) quickPill?.text else null
        history.removeAll { it.id == id }
        if (quickPill?.id == id) quickPill = null
        if (removedTexts.isNotEmpty() || pillText != null) {
            val clip = runCatching { cm?.primaryClip }.getOrNull()
            val curText = clip?.let { extractSafePlainText(it) }
            if (curText != null && (curText in removedTexts || curText == pillText)) {
                suppressAndClearPrimaryClip(clearSystemClip = true)
            }
        }
        rescheduleExpiryTimer()
        listener?.onClipboardUpdated()
    }

    /**
     * Clears all RAM-only unpinned clipboard items.
     * When [clearSystemAndSuppress] is true (explicit user "Clear" action), records the current
     * system clip fingerprint/timestamp AND calls `clearPrimaryClip()` (API 28+) so reopening the
     * keyboard never re-ingests the cleared content.
     */
    fun clearAll(clearSystemAndSuppress: Boolean = false) {
        mainHandler.removeCallbacks(expiryTicker)
        history.clear()
        quickPill = null
        lastEntry = null
        consumedFingerprint = ""
        if (clearSystemAndSuppress) {
            suppressAndClearPrimaryClip(clearSystemClip = true)
        } else {
            lastSeenFingerprint = ""
            suppressedClipTimestamp = -1L
        }
        listener?.onClipboardUpdated()
    }

    private fun suppressAndClearPrimaryClip(clearSystemClip: Boolean) {
        recordSuppressedCurrentClip()
        if (clearSystemClip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { cm?.clearPrimaryClip() }
        }
    }

    fun destroy() {
        listener = null
        mainHandler.removeCallbacks(expiryTicker)
        runCatching { cm?.removePrimaryClipChangedListener(clipListener) }
        clearAll()
    }

    private fun pruneExpired(): Boolean {
        val now = SystemClock.elapsedRealtime()
        val beforeHist = history.size
        history.removeAll { it.expiresAtMs <= now }
        var changed = (history.size != beforeHist)
        val pill = quickPill
        if (pill != null && pill.expiresAtMs <= now) {
            quickPill = null
            changed = true
        }
        return changed
    }

    private fun rescheduleExpiryTimer() {
        mainHandler.removeCallbacks(expiryTicker)
        if (!enabled) return
        var earliest = Long.MAX_VALUE
        quickPill?.let { earliest = minOf(earliest, it.expiresAtMs) }
        for (e in history) {
            earliest = minOf(earliest, e.expiresAtMs)
        }
        if (earliest < Long.MAX_VALUE) {
            val delay = (earliest - SystemClock.elapsedRealtime()).coerceAtLeast(100L)
            mainHandler.postDelayed(expiryTicker, delay)
        }
    }

    private fun extractSafePlainText(clip: ClipData): String? {
        val desc = clip.description ?: return null
        val isPlainOrHtml = desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        if (!isPlainOrHtml || clip.itemCount <= 0) return null
        // Strictly read direct CharSequence text — NEVER call coerceToText(context) which opens content:// URIs!
        val raw = clip.getItemAt(0).text?.toString()?.trim() ?: return null
        return if (raw.isEmpty() || raw.length > MAX_TEXT_LEN) null else raw
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) append("%02x".format(b))
        }
    }

    /** Records ONLY non-reversible fingerprint/timestamp of clips copied during Armor Mode so they are skipped later. */
    private fun recordSuppressedCurrentClip() {
        val clip = runCatching { cm?.primaryClip }.getOrNull() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ts = clip.description?.timestamp ?: -1L
            if (ts > 0L) suppressedClipTimestamp = ts
        }
        val raw = extractSafePlainText(clip)
        if (raw != null) {
            lastSeenFingerprint = sha256Hex(raw)
        }
    }

    private fun ingestCurrentPrimaryClip(freshCopy: Boolean) {
        val clip = runCatching { cm?.primaryClip }.getOrNull() ?: return
        if (clip.itemCount <= 0) return

        // Skip clips copied while Armor Mode was active
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ts = clip.description?.timestamp ?: -1L
            if (ts > 0L && ts == suppressedClipTimestamp) return
        }

        // Layer 3: Strict Android 13+ EXTRA_IS_SENSITIVE check (password managers / banking apps)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val isSensitive = clip.description.extras?.getBoolean(
                ClipDescription.EXTRA_IS_SENSITIVE,
                false,
            ) == true
            if (isSensitive) return
        } else {
            val legacySensitive = clip.description.extras?.getBoolean(
                "android.content.extra.IS_SENSITIVE",
                false,
            ) == true
            if (legacySensitive) return
        }

        val raw = extractSafePlainText(clip) ?: return
        val fp = sha256Hex(raw)
        if (fp == lastSeenFingerprint) {
            // Same text as before: the keyboard re-opened after the 120s pill expired, or the user re-copied
            // identical text. Re-arm the pill instead of silently leaving the toolbar empty.
            rearmQuickPill(raw, fp, freshCopy)
            return
        }
        lastSeenFingerprint = fp

        val clipTsMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            clip.description?.timestamp ?: -1L
        } else {
            -1L
        }
        val remainingTtlMs = resolveRemainingTtlMs(
            clipTimestampMs = clipTsMs,
            wallNowMs = System.currentTimeMillis(),
            ttlMinutes = ttlMinutes,
        ) ?: run {
            // Already older than configured TTL (e.g. after :ime process restart); never re-ingest.
            if (clipTsMs > 0L) suppressedClipTimestamp = clipTsMs
            return
        }

        // Layer 5a: Skip Luhn-valid credit card numbers (13-19 digits)
        if (looksLikeCreditCard(raw)) return

        // Layer 5b: Skip password / API key / JWT / secret tokens
        if (looksLikePasswordToken(raw)) return

        val now = SystemClock.elapsedRealtime()

        // Layer 5c: OTP -> NEVER store in history; 60s ephemeral single-use pill only
        if (looksLikeOtp(raw)) {
            quickPill = ClipEntry(
                id = nextId++,
                text = raw,
                createdAtMs = now,
                expiresAtMs = now + minOf(OTP_PILL_TTL_MS, remainingTtlMs),
                isOtp = true,
            )
            lastEntry = quickPill
            rescheduleExpiryTimer()
            listener?.onClipboardUpdated()
            return
        }

        val entry = ClipEntry(
            id = nextId++,
            text = raw,
            createdAtMs = now,
            expiresAtMs = now + remainingTtlMs,
            isOtp = false,
        )
        lastEntry = entry
        history.removeAll { it.text == raw }
        history.addFirst(entry)
        while (history.size > MAX_ITEMS) {
            history.removeLast()
        }
        quickPill = entry.copy(expiresAtMs = now + minOf(QUICK_PILL_TTL_MS, remainingTtlMs))
        rescheduleExpiryTimer()
        listener?.onClipboardUpdated()
    }

    /**
     * Re-arms the quick-paste pill for an already-ingested clip (same text as [lastEntry]): on keyboard re-open
     * while the entry is still alive in history (unless the user already pasted it), or whenever the identical
     * text is copied again (always, including OTP).
     */
    private fun rearmQuickPill(raw: String, fp: String, freshCopy: Boolean) {
        val last = lastEntry?.takeIf { it.text == raw } ?: return
        val now = SystemClock.elapsedRealtime()
        val historyExpiresAtMs = history.firstOrNull { it.id == last.id }?.expiresAtMs
        val ttlMs = resolveRearmTtlMs(
            isOtp = last.isOtp,
            freshCopy = freshCopy,
            alreadyConsumed = (fp == consumedFingerprint),
            historyExpiresAtMs = historyExpiresAtMs,
            nowMs = now,
        ) ?: return
        quickPill = last.copy(expiresAtMs = now + ttlMs)
        consumedFingerprint = ""
        rescheduleExpiryTimer()
        listener?.onClipboardUpdated()
    }
}
