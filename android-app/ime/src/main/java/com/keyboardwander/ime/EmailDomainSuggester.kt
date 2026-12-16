package com.keyboardwander.ime

/**
 * Offline, zero-PII global + Taiwan mainstream email domain suggester with user-history prioritization.
 *
 * Priority order after '@':
 *  1. Domains from user's remembered emails matching the exact local part before '@'
 *  2. Other domains from user's remembered emails/domains (most-recently-used first)
 *  3. Built-in 50+ global & Taiwan mainstream domains
 *
 * Inside dedicated Email input fields (before '@'):
 *  - Also surfaces user's remembered full email addresses for 1-tap completion.
 */
object EmailDomainSuggester {

    private val BUILTIN_DOMAINS = listOf(
        // Global + Taiwan Top Tier
        "gmail.com",
        "yahoo.com.tw",
        "outlook.com",
        "icloud.com",
        "hotmail.com",
        "yahoo.com",
        "live.com",
        "proton.me",
        "msn.com",
        "me.com",
        "hinet.net",
        "msa.hinet.net",
        // Major Global / Privacy / Regional / ISP
        "protonmail.com",
        "qq.com",
        "163.com",
        "126.com",
        "naver.com",
        "daum.net",
        "hanmail.net",
        "yahoo.co.jp",
        "outlook.jp",
        "docomo.ne.jp",
        "softbank.ne.jp",
        "ezweb.ne.jp",
        "gmx.com",
        "gmx.de",
        "web.de",
        "t-online.de",
        "yandex.com",
        "mail.ru",
        "aol.com",
        "zoho.com",
        "fastmail.com",
        "tuta.io",
        "tutanota.com",
        "hey.com",
        "mail.com",
        "email.com",
        "mac.com",
        "googlemail.com",
        "foxmail.com",
        "sina.com",
        "sohu.com",
        // Taiwan local & edu
        "pchome.com.tw",
        "seed.net.tw",
        "kimo.com",
        "livemail.tw",
        "hotmail.com.tw",
        "ntu.edu.tw",
        "edu.tw",
        // US / EU ISP
        "comcast.net",
        "verizon.net",
        "att.net",
        "btinternet.com",
        "orange.fr",
        "free.fr",
        "libero.it",
    )

    data class MatchResult(
        val committedPrefixLen: Int,
        val suggestions: List<String>,
        val isFullEmailCompletion: Boolean = false,
    )

    fun match(
        textBeforeCursor: String,
        activeComposing: String,
        userHistory: List<String> = emptyList(),
        isEmailField: Boolean = false,
    ): MatchResult? {
        // Android's InputConnection.getTextBeforeCursor usually already includes activeComposing.
        val combined = if (activeComposing.isNotEmpty() && textBeforeCursor.endsWith(activeComposing)) {
            textBeforeCursor
        } else {
            textBeforeCursor + activeComposing
        }

        // Case 1: Cursor is after '@' -> prioritize user-remembered domains + global domains
        val atIdx = combined.lastIndexOf('@')
        if (atIdx >= 0) {
            val afterAt = combined.substring(atIdx + 1)
            if (afterAt.length <= 32 && afterAt.all { it.isLetterOrDigit() || it == '.' || it == '-' }) {
                val localPart = extractLocalBeforeAt(combined, atIdx).lowercase()
                val prefix = afterAt.lowercase()
                val committedPrefixLen = (afterAt.length - activeComposing.length).coerceAtLeast(0)

                val rankedDomains = buildRankedDomains(userHistory, localPart)
                if (prefix.isEmpty()) {
                    return MatchResult(
                        committedPrefixLen = 0,
                        suggestions = rankedDomains.take(10),
                    )
                }

                // Hide once user has typed an exact complete domain from the ranked list
                if (rankedDomains.any { it == prefix }) {
                    return null
                }

                val starts = ArrayList<String>(10)
                val contains = ArrayList<String>(6)
                for (d in rankedDomains) {
                    if (d.startsWith(prefix)) {
                        starts.add(d)
                        if (starts.size >= 10) break
                    } else if (prefix.length >= 2 && d.contains(prefix)) {
                        if (contains.size < 6) contains.add(d)
                    }
                }
                val merged = if (starts.size >= 6) starts else (starts + contains).take(10)
                if (merged.isNotEmpty()) {
                    return MatchResult(
                        committedPrefixLen = committedPrefixLen,
                        suggestions = merged,
                    )
                }
            }
        }

        // Case 2: Inside an Email input field (before '@') -> 1-tap remembered full emails
        if (isEmailField && userHistory.isNotEmpty()) {
            val savedEmails = userHistory.filter { it.contains('@') }
            if (savedEmails.isNotEmpty()) {
                val token = extractCurrentToken(combined).lowercase()
                if (token.isEmpty()) {
                    return MatchResult(
                        committedPrefixLen = 0,
                        suggestions = savedEmails.take(6),
                        isFullEmailCompletion = true,
                    )
                }
                if (!token.contains('@')) {
                    val hits = savedEmails.filter { it.startsWith(token) }.take(6)
                    if (hits.isNotEmpty()) {
                        val committedPrefixLen = (token.length - activeComposing.length).coerceAtLeast(0)
                        return MatchResult(
                            committedPrefixLen = committedPrefixLen,
                            suggestions = hits,
                            isFullEmailCompletion = true,
                        )
                    }
                }
            }
        }

        return null
    }

    private fun buildRankedDomains(userHistory: List<String>, localPart: String): List<String> {
        val seen = LinkedHashSet<String>(BUILTIN_DOMAINS.size + userHistory.size)
        // Priority 1: Domains from remembered emails matching the exact local part before '@'
        if (localPart.isNotEmpty()) {
            for (entry in userHistory) {
                val idx = entry.indexOf('@')
                if (idx > 0) {
                    val histLocal = entry.substring(0, idx).lowercase()
                    val histDomain = entry.substring(idx + 1).lowercase()
                    if (histLocal == localPart && histDomain.isNotEmpty()) {
                        seen.add(histDomain)
                    }
                }
            }
        }
        // Priority 2: All other domains from user's remembered emails / custom domains (MRU first)
        for (entry in userHistory) {
            val idx = entry.indexOf('@')
            val domain = if (idx >= 0) entry.substring(idx + 1).lowercase() else entry.lowercase()
            if (domain.contains('.')) {
                seen.add(domain)
            }
        }
        // Priority 3: Built-in global + Taiwan mainstream domains
        for (d in BUILTIN_DOMAINS) {
            seen.add(d)
        }
        return seen.toList()
    }

    private fun extractLocalBeforeAt(combined: String, atIdx: Int): String {
        var s = atIdx
        while (s > 0) {
            val ch = combined[s - 1]
            if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-' || ch == '+' || ch == '%') {
                s--
            } else {
                break
            }
        }
        return combined.substring(s, atIdx)
    }

    private fun extractCurrentToken(combined: String): String {
        var s = combined.length
        while (s > 0) {
            val ch = combined[s - 1]
            if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-' || ch == '+' || ch == '%' || ch == '@') {
                s--
            } else {
                break
            }
        }
        return combined.substring(s)
    }
}
