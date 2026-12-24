package com.keyboardwander.pixelboard

/**
 * In-memory-only suffix matcher for pixel art triggers.
 * Zero disk writes, zero logging, zero telemetry.
 * Longest trigger match wins so specific phrases (e.g. "聖誕樹") beat shorter substrings.
 */
class PixelTriggerMatcher(items: List<PixelItem> = emptyList()) {

    private var entries: List<Entry> = emptyList()
    private var maxTriggerLen: Int = 0

    private data class Entry(
        val lowerTrigger: String,
        val item: PixelItem,
    )

    init {
        replaceItems(items)
    }

    fun replaceItems(items: List<PixelItem>) {
        if (items.isEmpty()) {
            entries = emptyList()
            maxTriggerLen = 0
            return
        }
        val list = ArrayList<Entry>()
        var maxLen = 0
        for (item in items) {
            for (trig in item.triggers) {
                val lower = trig.trim().lowercase()
                if (lower.isEmpty()) continue
                list.add(Entry(lower, item))
                if (lower.length > maxLen) maxLen = lower.length
            }
        }
        // Sort longest-first so first endsWith hit is always the most specific match.
        list.sortByDescending { it.lowerTrigger.length }
        entries = list
        maxTriggerLen = maxLen
    }

    fun itemCount(): Int = entries.asSequence().map { it.item.id }.distinct().count()

    fun matchTail(committedTail: String, blocked: Boolean): PixelItem? {
        if (blocked || entries.isEmpty() || committedTail.isEmpty()) return null
        val tail = if (committedTail.length > maxTriggerLen) {
            committedTail.takeLast(maxTriggerLen).lowercase()
        } else {
            committedTail.lowercase()
        }
        for (entry in entries) {
            if (tail.endsWith(entry.lowerTrigger)) {
                return entry.item
            }
        }
        return null
    }
}
