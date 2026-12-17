package com.keyboardwander.coreffi

import android.content.res.AssetFileDescriptor
import android.content.res.AssetManager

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

    data class KeyResponse(
        val committedText: String,
        val composingText: String,
        val cursorUtf16: Int,
        val consumed: Boolean,
        val armorActive: Boolean,
        val candidates: List<String>,
        val readingText: String = "",
    )

    companion object {
        const val KEY_CHAR = 0
        const val KEY_SPACE = 1
        const val KEY_BACKSPACE = 2
        const val KEY_ENTER = 3
        const val KEY_SELECT_CANDIDATE = 4
        const val KEY_CLEAR = 5

        const val FLAG_NONE = 0
        const val FLAG_ENGLISH_MODE = 1 shl 0
        const val FLAG_SHIFT = 1 shl 1
        const val FLAG_HAS_COORDS = 1 shl 2
        const val FLAG_NO_MIXED_ENGLISH = 1 shl 3
        const val FLAG_PINYIN_MODE = 1 shl 4
        const val FLAG_NO_AUTO_CORRECT = 1 shl 5
        const val FLAG_NO_TONELESS_SHORTHAND = 1 shl 6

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
        @JvmStatic private external fun nativeClearUserBoosts(handle: Long)
        @JvmStatic private external fun nativePopLearnedEvent(handle: Long): String?
        @JvmStatic private external fun nativeGetMetricsJson(handle: Long): String
    }

    fun predictNext(precedingText: String): List<String> = synchronized(lock) {
        val h = handle
        if (h == 0L) return emptyList()
        nativePredictNext(h, precedingText)?.toList() ?: emptyList()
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
        val committed = raw.getOrNull(0).orEmpty()
        val composing = raw.getOrNull(1).orEmpty()
        val metaParts = raw.getOrNull(2).orEmpty().split(',')
        val cursorUtf16 = metaParts.getOrNull(0)?.toIntOrNull() ?: 0
        val consumed = (metaParts.getOrNull(1)?.toIntOrNull() ?: 0) != 0
        val armor = (metaParts.getOrNull(2)?.toIntOrNull() ?: 0) != 0
        val readingText = raw.getOrNull(3).orEmpty()
        val candidates = if (raw.size > 4) raw.slice(4 until raw.size) else emptyList()
        KeyResponse(committed, composing, cursorUtf16, consumed, armor, candidates, readingText)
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

    fun convertText(mode: Int, text: String): String = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeConvertText(h, mode, text) else text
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
        val committed = raw.getOrNull(0).orEmpty()
        val composing = raw.getOrNull(1).orEmpty()
        val metaParts = raw.getOrNull(2).orEmpty().split(',')
        val cursorUtf16 = metaParts.getOrNull(0)?.toIntOrNull() ?: 0
        val consumed = (metaParts.getOrNull(1)?.toIntOrNull() ?: 0) != 0
        val armor = (metaParts.getOrNull(2)?.toIntOrNull() ?: 0) != 0
        val readingText = raw.getOrNull(3).orEmpty()
        val candidates = if (raw.size > 4) raw.slice(4 until raw.size) else emptyList()
        KeyResponse(committed, composing, cursorUtf16, consumed, armor, candidates, readingText)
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

    fun clearUserBoosts() = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeClearUserBoosts(h)
    }

    fun popLearnedEvent(): Triple<String, String, String>? = synchronized(lock) {
        val h = handle
        if (h == 0L) return null
        val raw = nativePopLearnedEvent(h) ?: return null
        val parts = raw.split('\u001f')
        if (parts.size != 3) null else Triple(parts[0], parts[1], parts[2])
    }

    fun getMetricsJson(): String = synchronized(lock) {
        val h = handle
        if (h != 0L) nativeGetMetricsJson(h) else "{}"
    }

    override fun close() {
        val h: Long
        synchronized(lock) {
            h = handle
            handle = 0L
        }
        if (h != 0L) {
            nativeDestroy(h)
        }
        openAfds.forEach { runCatching { it.close() } }
    }
}
