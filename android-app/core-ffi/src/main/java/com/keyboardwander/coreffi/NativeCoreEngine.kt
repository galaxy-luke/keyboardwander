package com.keyboardwander.coreffi

import android.content.res.AssetFileDescriptor
import android.content.res.AssetManager
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * Thread-safe JNI wrapper over keyboard_wander_core.h C ABI.
 * Zero networking, zero disk plaintext writes, supports zero-copy AssetManager.openFd() mmap
 * for Android Direct Boot (BFU) compliance. All native calls are serialized under a private lock
 * to guarantee zero C++ Use-After-Free or data races across UI and Binder threads.
 */
class NativeCoreEngine private constructor(
    private var handle: Long,
    private val openAfds: List<AssetFileDescriptor>,
) : AutoCloseable {

    private val lock = Any()
    // Guards native handle lifetime so thread-safe OpenCcBridge conversions can run without
    // acquiring the main composing `lock` (eliminating OpenCC disk-load stalls on UI `processKey`).
    private val handleRwLock = ReentrantReadWriteLock()

    data class CandidateMeta(
        val source: Int,
        val spanStart: Int,
        val spanEnd: Int,
        val isFullSentence: Boolean,
    )

    data class KeyResponse(
        val committedText: String,
        val composingText: String,
        val cursorUtf16: Int,
        val consumed: Boolean,
        val armorActive: Boolean,
        val candidates: List<String>,
        val readingText: String = "",
        val syllableCount: Int = 0,
        val activeSyllableCursor: Int = 0,
        val activeSegmentUtf16Start: Int = 0,
        val activeSegmentUtf16End: Int = 0,
        val segmentedReadingText: String = "",
        val segmentEditActive: Boolean = false,
        val candidateMetas: List<CandidateMeta> = emptyList(),
        val invalidSyllableAlert: Boolean = false,
        val neighborRepaired: Boolean = false,
    )

    companion object {
        const val EXPECTED_ABI_VERSION = 7

        const val STYLE_BALANCED = 0
        const val STYLE_CHAT = 1
        const val STYLE_FORMAL = 2

        const val KEY_CHAR = 0
        const val KEY_SPACE = 1
        const val KEY_BACKSPACE = 2
        const val KEY_ENTER = 3
        const val KEY_SELECT_CANDIDATE = 4
        const val KEY_CLEAR = 5
        const val KEY_COMMIT_RAW = 6
        const val KEY_MOVE_CURSOR = 7
        const val KEY_COMMIT_SENTENCE = 8

        const val MOVE_CURSOR_LEFT = 0
        const val MOVE_CURSOR_RIGHT = 1
        const val MOVE_CURSOR_JUMP_BASE = 0x100

        const val FLAG_NONE = 0
        const val FLAG_ENGLISH_MODE = 1 shl 0
        const val FLAG_SHIFT = 1 shl 1
        const val FLAG_HAS_COORDS = 1 shl 2
        const val FLAG_NO_MIXED_ENGLISH = 1 shl 3
        const val FLAG_PINYIN_MODE = 1 shl 4
        const val FLAG_NO_AUTO_CORRECT = 1 shl 5
        const val FLAG_NO_TONELESS_SHORTHAND = 1 shl 6
        const val FLAG_NO_ORDER_TOLERANCE = 1 shl 7
        const val FLAG_NO_SEGMENT_EDIT = 1 shl 8
        const val FLAG_NO_FIRST_SYMBOL_ASSOC = 1 shl 9
        const val FLAG_REPAIR_LEVEL_SHIFT = 10
        const val FLAG_REPAIR_LEVEL_MASK = 3 shl 10

        fun repairLevelFlag(level: Int): Int =
            (level.coerceIn(0, 3) shl FLAG_REPAIR_LEVEL_SHIFT) and FLAG_REPAIR_LEVEL_MASK

        const val CAND_ZHUYIN_FULL = 0
        const val CAND_ZHUYIN_SHORTHAND = 1
        const val CAND_ENGLISH_EXACT = 2
        const val CAND_ENGLISH_FUZZY = 3
        const val CAND_RAW_FALLBACK = 4
        const val CAND_PINYIN = 5
        const val CAND_CONTEXT_ASSOC = 6

        const val PINYIN_FULL = 0
        const val PINYIN_XIAOHE = 1
        const val PINYIN_ZIRANMA = 2
        const val PINYIN_MSPY = 3
        const val PINYIN_GUOBIAO = 4

        const val ZHUYIN_LAYOUT_STANDARD = 0
        const val ZHUYIN_LAYOUT_ETEN26 = 1
        const val ZHUYIN_LAYOUT_HSU = 2

        const val FUZZY_Z_ZH = 1 shl 0
        const val FUZZY_C_CH = 1 shl 1
        const val FUZZY_S_SH = 1 shl 2
        const val FUZZY_N_L = 1 shl 3
        const val FUZZY_F_H = 1 shl 4
        const val FUZZY_R_L = 1 shl 5
        const val FUZZY_AN_ANG = 1 shl 6
        const val FUZZY_EN_ENG = 1 shl 7
        const val FUZZY_IN_ING = 1 shl 8
        const val FUZZY_IAN_IANG = 1 shl 9
        const val FUZZY_UAN_UANG = 1 shl 10

        const val USER_DB_MEMORY = 0
        const val USER_DB_READONLY = 1
        const val USER_DB_ENCRYPTED_RW = 2

        const val OPENCC_OFF = 0
        const val OPENCC_TW_TO_S = 1
        const val OPENCC_TW_TO_SP = 2
        const val OPENCC_S_TO_TW = 3
        const val OPENCC_S_TO_TWP = 4

        init {
            System.loadLibrary("keyboard_wander_jni")
        }

        /**
         * Opens uncompressed APK dict assets via zero-copy mmap (Direct Boot BFU safe).
         * Safely closes all opened AssetFileDescriptors if any step fails.
         */
        fun createFromApkAssets(
            assets: AssetManager,
            openccDataDir: String?,
            armorModeInit: Boolean,
        ): NativeCoreEngine {
            val actualAbi = nativeAbiVersion()
            if (actualAbi != EXPECTED_ABI_VERSION) {
                throw IllegalStateException(
                    "NativeCoreEngine ABI mismatch: expected=$EXPECTED_ABI_VERSION actual=$actualAbi",
                )
            }
            val opened = mutableListOf<AssetFileDescriptor>()
            try {
                val mcbAfd = assets.openFd("dicts/data.txt").also { opened.add(it) }
                val shAfd = assets.openFd("dicts/fk_shorthand.fkdict").also { opened.add(it) }
                val enAfd = assets.openFd("dicts/fk_symspell_en.fkdict").also { opened.add(it) }
                val assocAfd = runCatching { assets.openFd("dicts/associated-phrases-v2.txt") }
                    .getOrNull()?.also { opened.add(it) }

                val h = nativeCreateFromFds(
                    mcbAfd.parcelFileDescriptor.fd, mcbAfd.startOffset, mcbAfd.declaredLength,
                    shAfd.parcelFileDescriptor.fd, shAfd.startOffset, shAfd.declaredLength,
                    enAfd.parcelFileDescriptor.fd, enAfd.startOffset, enAfd.declaredLength,
                    assocAfd?.parcelFileDescriptor?.fd ?: -1,
                    assocAfd?.startOffset ?: 0L,
                    assocAfd?.declaredLength ?: 0L,
                    openccDataDir,
                    armorModeInit,
                )
                if (h == 0L) {
                    throw IllegalStateException("fk_engine_create failed on APK assets")
                }
                val pyAfd = runCatching { assets.openFd("dicts/fk_pinyin.fkdict") }
                    .getOrNull()?.also { opened.add(it) }
                if (pyAfd != null) {
                    nativeLoadPinyinDictFd(
                        h,
                        pyAfd.parcelFileDescriptor.fd,
                        pyAfd.startOffset,
                        pyAfd.declaredLength,
                    )
                }
                return NativeCoreEngine(h, opened.toList())
            } catch (t: Throwable) {
                opened.forEach { runCatching { it.close() } }
                throw t
            }
        }

        @JvmStatic private external fun nativeAbiVersion(): Int
        @JvmStatic private external fun nativeCreateFromFds(
            mcbFd: Int, mcbOff: Long, mcbLen: Long,
            shFd: Int, shOff: Long, shLen: Long,
            enFd: Int, enOff: Long, enLen: Long,
            assocFd: Int, assocOff: Long, assocLen: Long,
            openccDir: String?,
            armorInit: Boolean,
        ): Long
        @JvmStatic private external fun nativeDestroy(handle: Long)
        @JvmStatic private external fun nativeProcessKey(
            handle: Long,
            eventType: Int,
            keycode: Int,
            normX: Float,
            normY: Float,
            tsMs: Long,
            flags: Int,
        ): Array<String>?
        @JvmStatic private external fun nativeReset(handle: Long)
        @JvmStatic private external fun nativeSetArmorMode(handle: Long, enabled: Boolean)
        @JvmStatic private external fun nativeSetOpenCcMode(handle: Long, mode: Int): Int
        @JvmStatic private external fun nativeConvertText(handle: Long, mode: Int, input: String): String
        @JvmStatic private external fun nativeTrimMemory(handle: Long, level: Int)
        @JvmStatic private external fun nativePredictNext(handle: Long, preceding: String): Array<String>?
        @JvmStatic private external fun nativeSetPrecedingContext(handle: Long, preceding: String)
        @JvmStatic private external fun nativeLookupReading(handle: Long, utf8Char: String): String
        @JvmStatic private external fun nativeLoadPinyinDictFd(handle: Long, fd: Int, off: Long, len: Long): Int
        @JvmStatic private external fun nativeSetPinyinConfig(handle: Long, scheme: Int, fuzzyMask: Int)
        @JvmStatic private external fun nativeSetZhuyinLayout(handle: Long, layout: Int)
        @JvmStatic private external fun nativeDecodeGlide(
            handle: Long,
            xs: FloatArray,
            ys: FloatArray,
            sensitivity: Int,
            flags: Int,
        ): Array<String>?
        @JvmStatic private external fun nativeDecodeZhuyinGlide(
            handle: Long,
            xs: FloatArray,
            ys: FloatArray,
            sensitivity: Int,
            flags: Int,
        ): Array<String>?
        @JvmStatic private external fun nativeLookupPinyin(handle: Long, utf8Char: String): String
        @JvmStatic private external fun nativeSetUserDbMode(handle: Long, mode: Int)
        @JvmStatic private external fun nativeImportUserBoost(
            handle: Long,
            ns: String,
            key: String,
            phrase: String,
            count: Int,
        )
        @JvmStatic private external fun nativeImportUserBoostBatch(
            handle: Long,
            namespaces: Array<String>,
            keys: Array<String>,
            phrases: Array<String>,
            counts: IntArray,
            clearFirst: Boolean,
        )
        @JvmStatic private external fun nativeRemoveUserBoost(
            handle: Long,
            ns: String,
            key: String,
            phrase: String,
        ): Int
        @JvmStatic private external fun nativeClearUserBoosts(handle: Long)
        @JvmStatic private external fun nativeSetUserPhrases(handle: Long, utf8Lines: String): Int
        @JvmStatic private external fun nativeClearUserPhrases(handle: Long)
        @JvmStatic private external fun nativePopLearnedEvent(handle: Long): String?
        @JvmStatic private external fun nativeGetMetricsJson(handle: Long): String
        @JvmStatic private external fun nativeMountPackPath(
            handle: Long,
            packId: String,
            path: String,
            priority: Int,
            weightX100: Int,
        ): Int
        @JvmStatic private external fun nativeUnmountPack(handle: Long, packId: String): Int
        @JvmStatic private external fun nativeApplyDictPatchPath(handle: Long, path: String): Int
        @JvmStatic private external fun nativeClearDictPatch(handle: Long)
        @JvmStatic private external fun nativeSetStyleProfile(handle: Long, style: Int)
        @JvmStatic private external fun nativeLoadNgramTablePath(handle: Long, path: String): Int
        @JvmStatic private external fun nativeClearNgramTable(handle: Long)
    }

    fun abiVersion(): Int = nativeAbiVersion()

    fun setPrecedingContext(precedingText: String) = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeSetPrecedingContext(h, precedingText)
    }

    fun predictNext(precedingText: String): List<String> = synchronized(lock) {
        val h = handle
        if (h == 0L) return emptyList()
        nativePredictNext(h, precedingText)?.toList() ?: emptyList()
    }

    private fun parseKeyResponse(raw: Array<String>): KeyResponse {
        val committed = raw.getOrNull(0).orEmpty()
        val composing = raw.getOrNull(1).orEmpty()
        val metaParts = raw.getOrNull(2).orEmpty().split(',')
        val cursorUtf16 = metaParts.getOrNull(0)?.toIntOrNull() ?: 0
        val consumed = (metaParts.getOrNull(1)?.toIntOrNull() ?: 0) != 0
        val armor = (metaParts.getOrNull(2)?.toIntOrNull() ?: 0) != 0
        val syllableCount = metaParts.getOrNull(3)?.toIntOrNull() ?: 0
        val activeSyllableCursor = metaParts.getOrNull(4)?.toIntOrNull() ?: 0
        val activeSegmentUtf16Start = metaParts.getOrNull(5)?.toIntOrNull() ?: 0
        val activeSegmentUtf16End = metaParts.getOrNull(6)?.toIntOrNull() ?: 0
        val segmentEditActive = (metaParts.getOrNull(7)?.toIntOrNull() ?: 0) != 0
        val invalidSyllableAlert = (metaParts.getOrNull(8)?.toIntOrNull() ?: 0) != 0
        val neighborRepaired = (metaParts.getOrNull(9)?.toIntOrNull() ?: 0) != 0
        val readingText = raw.getOrNull(3).orEmpty()
        val segmentedReadingText = raw.getOrNull(4).orEmpty()
        val candMetaCsv = raw.getOrNull(5).orEmpty()
        val candidateMetas = if (candMetaCsv.isEmpty()) {
            emptyList()
        } else {
            candMetaCsv.split(';').mapNotNull { entry ->
                if (entry.isEmpty()) return@mapNotNull null
                val f = entry.split(':')
                if (f.size < 4) return@mapNotNull null
                CandidateMeta(
                    source = f[0].toIntOrNull() ?: CAND_ZHUYIN_FULL,
                    spanStart = f[1].toIntOrNull() ?: 0,
                    spanEnd = f[2].toIntOrNull() ?: 0,
                    isFullSentence = (f[3].toIntOrNull() ?: 1) != 0,
                )
            }
        }
        val candidates = if (raw.size > 6) raw.slice(6 until raw.size) else emptyList()
        return KeyResponse(
            committedText = committed,
            composingText = composing,
            cursorUtf16 = cursorUtf16,
            consumed = consumed,
            armorActive = armor,
            candidates = candidates,
            readingText = readingText,
            syllableCount = syllableCount,
            activeSyllableCursor = activeSyllableCursor,
            activeSegmentUtf16Start = activeSegmentUtf16Start,
            activeSegmentUtf16End = activeSegmentUtf16End,
            segmentedReadingText = segmentedReadingText,
            segmentEditActive = segmentEditActive,
            candidateMetas = candidateMetas,
            invalidSyllableAlert = invalidSyllableAlert,
            neighborRepaired = neighborRepaired,
        )
    }

    fun processKey(
        eventType: Int,
        keycode: Int,
        normX: Float = 0f,
        normY: Float = 0f,
        tsMs: Long = 0L,
        flags: Int = FLAG_NONE,
    ): KeyResponse = synchronized(lock) {
        val h = handle
        if (h == 0L) return KeyResponse("", "", 0, false, true, emptyList())
        val raw = nativeProcessKey(h, eventType, keycode, normX, normY, tsMs, flags)
            ?: return KeyResponse("", "", 0, false, false, emptyList())
        parseKeyResponse(raw)
    }

    fun reset() = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeReset(h)
    }

    fun setArmorMode(enabled: Boolean) = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeSetArmorMode(h, enabled)
    }

    fun setOpenCcMode(mode: Int): Boolean = synchronized(lock) {
        val h = handle
        h != 0L && nativeSetOpenCcMode(h, mode) == 0
    }

    fun convertText(mode: Int, text: String): String {
        val rl = handleRwLock.readLock()
        rl.lock()
        return try {
            val h = handle
            if (h != 0L) nativeConvertText(h, mode, text) else text
        } finally {
            rl.unlock()
        }
    }

    fun trimMemory(level: Int) = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeTrimMemory(h, level)
    }

    fun lookupReading(singleChar: String): String = synchronized(lock) {
        val h = handle
        if (h == 0L || singleChar.isEmpty()) return ""
        nativeLookupReading(h, singleChar)
    }

    fun setPinyinConfig(scheme: Int, fuzzyMask: Int) = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeSetPinyinConfig(h, scheme, fuzzyMask)
    }

    fun setZhuyinLayout(layout: Int) = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeSetZhuyinLayout(h, layout)
    }

    fun decodeGlide(
        xs: FloatArray,
        ys: FloatArray,
        sensitivity: Int,
        shift: Boolean = false,
    ): List<String> = synchronized(lock) {
        val h = handle
        if (h == 0L || xs.size < 2 || ys.size < 2) return emptyList()
        val flags = if (shift) FLAG_SHIFT else FLAG_NONE
        nativeDecodeGlide(h, xs, ys, sensitivity.coerceIn(0, 2), flags)?.toList() ?: emptyList()
    }

    fun decodeZhuyinGlide(
        xs: FloatArray,
        ys: FloatArray,
        sensitivity: Int,
        flags: Int = FLAG_NO_MIXED_ENGLISH,
    ): KeyResponse? = synchronized(lock) {
        val h = handle
        if (h == 0L || xs.size < 2 || ys.size < 2) return null
        val raw = nativeDecodeZhuyinGlide(h, xs, ys, sensitivity.coerceIn(0, 2), flags) ?: return null
        parseKeyResponse(raw)
    }

    fun lookupPinyin(singleChar: String): String = synchronized(lock) {
        val h = handle
        if (h == 0L || singleChar.isEmpty()) return ""
        nativeLookupPinyin(h, singleChar)
    }

    fun setUserDbMode(mode: Int) = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeSetUserDbMode(h, mode)
    }

    fun importUserBoost(ns: String, key: String, phrase: String, count: Int) = synchronized(lock) {
        val h = handle
        if (h != 0L && count > 0) nativeImportUserBoost(h, ns, key, phrase, count)
    }

    fun importUserBoostBatch(
        namespaces: Array<String>,
        keys: Array<String>,
        phrases: Array<String>,
        counts: IntArray,
    ) = synchronized(lock) {
        val h = handle
        if (h != 0L && counts.isNotEmpty()) {
            nativeImportUserBoostBatch(h, namespaces, keys, phrases, counts, clearFirst = false)
        }
    }

    /**
     * Atomically replaces the in-memory boost table in a single JNI crossing while preserving
     * any learned events recorded on the UI thread since the caller's last DB read.
     * Returns those freshly drained events so the caller can persist them on the next flush.
     */
    fun replaceUserBoostsAtomic(
        namespaces: Array<String>,
        keys: Array<String>,
        phrases: Array<String>,
        counts: IntArray,
    ): List<Triple<String, String, String>> = synchronized(lock) {
        val h = handle
        if (h == 0L) return emptyList()
        val freshlyLearned = ArrayList<Triple<String, String, String>>()
        for (i in 0 until 32) {
            val raw = nativePopLearnedEvent(h) ?: break
            parseLearnedEvent(raw)?.let { freshlyLearned.add(it) }
        }
        nativeImportUserBoostBatch(h, namespaces, keys, phrases, counts, clearFirst = true)
        for ((ns, key, phrase) in freshlyLearned) {
            nativeImportUserBoost(h, ns, key, phrase, 1)
        }
        freshlyLearned
    }

    fun removeUserBoost(ns: String, key: String, phrase: String): Boolean = synchronized(lock) {
        val h = handle
        if (h == 0L || ns.isEmpty() || key.isEmpty() || phrase.isEmpty()) return false
        nativeRemoveUserBoost(h, ns, key, phrase) == 0
    }

    fun clearUserBoosts() = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeClearUserBoosts(h)
    }

    fun setUserPhrases(utf8Lines: String): Boolean = synchronized(lock) {
        val h = handle
        if (h == 0L) return false
        nativeSetUserPhrases(h, utf8Lines) == 0
    }

    fun clearUserPhrases() = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeClearUserPhrases(h)
    }

    private fun parseLearnedEvent(raw: String): Triple<String, String, String>? {
        val firstSep = raw.indexOf('\u001f')
        val lastSep = raw.lastIndexOf('\u001f')
        if (firstSep <= 0 || lastSep <= firstSep || lastSep >= raw.length - 1) return null
        return Triple(
            raw.substring(0, firstSep),
            raw.substring(firstSep + 1, lastSep),
            raw.substring(lastSep + 1),
        )
    }

    fun popLearnedEvent(): Triple<String, String, String>? = synchronized(lock) {
        val h = handle
        if (h == 0L) return null
        val raw = nativePopLearnedEvent(h) ?: return null
        parseLearnedEvent(raw)
    }

    fun popAllLearnedEvents(maxCount: Int = 16): List<Triple<String, String, String>> = synchronized(lock) {
        val h = handle
        if (h == 0L || maxCount <= 0) return emptyList()
        val out = ArrayList<Triple<String, String, String>>()
        for (i in 0 until maxCount) {
            val raw = nativePopLearnedEvent(h) ?: break
            parseLearnedEvent(raw)?.let { out.add(it) }
        }
        out
    }

    fun getMetricsJson(): String = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeGetMetricsJson(h) else "{}"
    }

    fun mountPackPath(
        packId: String,
        path: String,
        priority: Int = 0,
        weightX100: Int = 100,
    ): Boolean = synchronized(lock) {
        val h = handle
        if (h == 0L || packId.isBlank() || path.isBlank()) return false
        nativeMountPackPath(h, packId, path, priority, weightX100) == 0
    }

    fun unmountPack(packId: String): Boolean = synchronized(lock) {
        val h = handle
        if (h == 0L || packId.isBlank()) return false
        nativeUnmountPack(h, packId) == 0
    }

    fun applyDictPatchPath(path: String): Boolean = synchronized(lock) {
        val h = handle
        if (h == 0L || path.isBlank()) return false
        nativeApplyDictPatchPath(h, path) == 0
    }

    fun clearDictPatch() = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeClearDictPatch(h)
    }

    fun setStyleProfile(style: Int) = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeSetStyleProfile(h, style)
    }

    fun loadNgramTablePath(path: String): Boolean = synchronized(lock) {
        val h = handle
        if (h == 0L || path.isBlank()) return false
        nativeLoadNgramTablePath(h, path) == 0
    }

    fun clearNgramTable() = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeClearNgramTable(h)
    }

    override fun close() {
        val wl = handleRwLock.writeLock()
        wl.lock()
        val h: Long
        try {
            synchronized(lock) {
                h = handle
                handle = 0L
            }
        } finally {
            wl.unlock()
        }
        if (h != 0L) {
            nativeDestroy(h)
        }
        openAfds.forEach { runCatching { it.close() } }
    }
}
