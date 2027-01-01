package com.keyboardwander.ipc

/**
 * Pure, zero-PII voice engine exception classifier shared between :offline_ai and unit tests.
 * Never embeds file paths, user text, or non-ASCII runtime strings into diagnostic codes.
 */
object VoiceErrorClassifier {

    data class ClassifiedError(
        val code: String,
        val userMessage: String,
        val diagSummary: String,
        val shouldReleaseRecognizer: Boolean,
    )

    private val PATH_REGEX = Regex("""(?:/[\w.\-]+){2,}""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun sanitizeAsciiMessage(raw: String?, maxLen: Int = 72): String {
        if (raw.isNullOrBlank()) return ""
        val withoutPaths = PATH_REGEX.replace(raw, "<path>")
        val sb = StringBuilder(minOf(withoutPaths.length, maxLen))
        for (ch in withoutPaths) {
            if (sb.length >= maxLen) break
            val code = ch.code
            if (code in 0x20..0x7E) {
                sb.append(ch)
            } else if (ch == '\n' || ch == '\r' || ch == '\t') {
                sb.append(' ')
            }
        }
        return WHITESPACE_REGEX.replace(sb.toString(), " ").trim()
    }

    fun classify(t: Throwable, engineMode: Int, stage: String): ClassifiedError {
        val clsName = sanitizeAsciiMessage(t.javaClass.simpleName.ifEmpty { "Throwable" }, maxLen = 28)
            .ifEmpty { "Throwable" }
        val msg = sanitizeAsciiMessage(t.message, maxLen = 72)
        val lower = (clsName + " " + msg).lowercase()

        val isOom = t is OutOfMemoryError ||
            lower.contains("bad_alloc") ||
            lower.contains("out of memory") ||
            lower.contains("failed to allocate") ||
            lower.contains("allocat") && lower.contains("memory") ||
            lower.contains("cannot allocate") ||
            lower.contains("mmap") ||
            lower.contains("oom")

        val isShape = !isOom && (
            lower.contains("dimension") ||
                lower.contains("shape") ||
                lower.contains("broadcast") ||
                lower.contains("conv") ||
                lower.contains("stride") ||
                lower.contains("invalid expand")
            )

        val isConfig = !isOom && !isShape && (
            t is IllegalArgumentException ||
                lower.contains("invalid offlinerecognizerconfig") ||
                lower.contains("provider config") ||
                lower.contains("failed to open") ||
                lower.contains("does not exist")
            )

        val isJni = !isOom && (
            t is UnsatisfiedLinkError ||
                t is NoSuchFieldError ||
                t is NoSuchMethodError ||
                lower.contains("failed to get field id") ||
                lower.contains("findclass")
            )

        val isOrt = !isOom && !isShape && !isConfig && !isJni && (
            lower.contains("offlinerecognizer_decode") ||
                lower.contains("ort") ||
                lower.contains("onnx") ||
                lower.contains("status code") ||
                lower.contains("native exception")
            )

        val code: String
        val userMsg: String
        val release: Boolean
        when {
            isOom -> {
                code = "OOM"
                userMsg = if (engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) {
                    AppI18n.t("voice.err.oom_flagship", "旗艦記憶體不足，請切中階 X-ASR")
                } else {
                    AppI18n.t("voice.err.oom", "記憶體不足，請重試 [OOM]")
                }
                release = true
            }
            isShape -> {
                code = "SHAPE"
                userMsg = AppI18n.t("voice.err.shape", "語音段落異常，請重試 [SHAPE]")
                release = false
            }
            isConfig -> {
                code = "CFG"
                userMsg = AppI18n.t("voice.err.cfg", "引擎設定異常 [CFG]")
                release = true
            }
            isJni -> {
                code = "JNI"
                userMsg = AppI18n.t("voice.err.jni", "引擎連結異常 [JNI]")
                release = true
            }
            isOrt -> {
                code = "ORT"
                userMsg = AppI18n.t("voice.err.ort", "辨識引擎異常 [ORT]")
                release = true
            }
            else -> {
                code = clsName.take(8).uppercase()
                userMsg = if (stage == "load") {
                    AppI18n.tf("voice.err.load", "模型載入異常 [{code}]", "code" to code)
                } else {
                    AppI18n.tf("voice.err.decode", "語音辨識異常 [{code}]", "code" to code)
                }
                release = true
            }
        }

        val safeStage = sanitizeAsciiMessage(stage, maxLen = 12).ifEmpty { "err" }
        val diag = buildString {
            append(safeStage)
            append(':')
            append(code)
            append(':')
            append(clsName)
            if (msg.isNotEmpty()) {
                append(':')
                append(msg)
            }
        }.take(120)

        return ClassifiedError(
            code = code,
            userMessage = userMsg,
            diagSummary = diag,
            shouldReleaseRecognizer = release,
        )
    }
}
