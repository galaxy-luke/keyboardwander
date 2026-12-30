package com.keyboardwander.ime

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/**
 * Pure, zero-network resolver for locally verified declarative overlay packs promoted into
 * Credential-Encrypted (CE) storage (`filesDir/packs/`) strictly by :app-settings.
 *
 * Security & Direct-Boot (BFU) invariants:
 *  - Caller MUST verify UserManager.isUserUnlocked == true before invoking.
 *  - :ime never downloads or writes files here; read-only mmap only.
 *  - Enforces strict file-size bounds (64B..32MB) and caps mounted topic packs at 8.
 */
internal object OverlayPackMountRegistry {

    const val PACKS_DIR_REL = "packs"
    const val ACTIVE_DICTPATCH_NAME = "active_dictpatch.fkdict"
    const val ACTIVE_NGRAM_NAME = "active_ngram.fkdict"
    const val TOPIC_PREFIX = "topic_"
    const val LANG_PREFIX = "lang_"
    const val FKDICT_SUFFIX = ".fkdict"
    const val MAX_TOPIC_PACKS = 8
    const val MAX_LANG_DICTS = 8
    const val MIN_OVERLAY_BYTES = 64L
    const val MAX_OVERLAY_BYTES = 32L * 1024L * 1024L

    data class MountPlan(
        val dictPatch: File?,
        val ngramTable: File?,
        val topicPacks: List<Pair<String, File>>,
        val langDicts: Map<String, File> = emptyMap(),
    )

    fun resolveMountPlan(filesDir: File): MountPlan {
        val packsDir = File(filesDir, PACKS_DIR_REL)
        if (!packsDir.isDirectory) {
            return MountPlan(null, null, emptyList(), emptyMap())
        }

        fun validOrNull(f: File): File? {
            if (!f.isFile) return null
            val len = f.length()
            return if (len in MIN_OVERLAY_BYTES..MAX_OVERLAY_BYTES) f else null
        }

        val patch = validOrNull(File(packsDir, ACTIVE_DICTPATCH_NAME))
        val ngram = validOrNull(File(packsDir, ACTIVE_NGRAM_NAME))
        val allFiles = packsDir.listFiles().orEmpty()
        val topics = allFiles
            .filter { f ->
                val name = f.name
                name.startsWith(TOPIC_PREFIX) &&
                    name.endsWith(FKDICT_SUFFIX) &&
                    validOrNull(f) != null
            }
            .sortedBy { it.name }
            .take(MAX_TOPIC_PACKS)
            .map { f ->
                val id = f.name.removePrefix(TOPIC_PREFIX).removeSuffix(FKDICT_SUFFIX).take(64)
                id to f
            }
            .filter { it.first.isNotEmpty() }

        val langDicts = LinkedHashMap<String, File>()
        allFiles
            .filter { f ->
                val name = f.name
                name.startsWith(LANG_PREFIX) &&
                    name.endsWith(FKDICT_SUFFIX) &&
                    validOrNull(f) != null
            }
            .sortedBy { it.name }
            .take(MAX_LANG_DICTS)
            .forEach { f ->
                val slot = f.name.removePrefix(LANG_PREFIX).removeSuffix(FKDICT_SUFFIX).take(32)
                if (slot.isNotEmpty()) {
                    langDicts[slot] = f
                }
            }

        return MountPlan(patch, ngram, topics, langDicts)
    }

    private fun fileStamp(f: File): String = runCatching {
        val attrs = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)
        "${attrs.size()}:${attrs.lastModifiedTime().toMillis()}:${attrs.fileKey() ?: ""}"
    }.getOrElse { "${f.length()}:${f.lastModified()}" }

    /** Lightweight stat-only fingerprint so :ime hot-reloads packs only when files change. */
    fun computeStamp(filesDir: File): String {
        val packsDir = File(filesDir, PACKS_DIR_REL)
        if (!packsDir.isDirectory) return ""
        val plan = resolveMountPlan(filesDir)
        val sb = StringBuilder()
        plan.dictPatch?.let { sb.append("d:").append(it.name).append(':').append(fileStamp(it)).append(';') }
        plan.ngramTable?.let { sb.append("n:").append(it.name).append(':').append(fileStamp(it)).append(';') }
        for ((id, f) in plan.topicPacks) {
            sb.append("t:").append(id).append(':').append(fileStamp(f)).append(';')
        }
        for ((slot, f) in plan.langDicts) {
            sb.append("l:").append(slot).append(':').append(fileStamp(f)).append(';')
        }
        return sb.toString()
    }
}
