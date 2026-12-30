package com.keyboardwander.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.ThemeCatalog

/**
 * In-keyboard hard-block & security trust prompt shown whenever the user taps Voice without the
 * required offline voice pack downloaded (lives strictly in :ime with ZERO network references).
 *
 * Guarantees:
 *  - Never enters voice recording / listening UI when model files are missing.
 *  - Clearly explains open-source provenance, HTTPS + 512-bit SHA-512 verification, 100% air-gapped
 *    offline inference, instant C++ PCM memory wiping, and Android KeyStore AES-256-GCM encryption.
 *  - Gives 1-tap navigation to SettingsActivity's Voice Model Downloader.
 */
class VoiceModelPromptPanelView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onGoDownloadClick()
        fun onSwitchAlternateOfflineClick(engineMode: Int)
        fun onSwitchGoogleVoiceClick()
        fun onDismissClick()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val shieldIcon: VectorIconDrawable
    private val titleTv: TextView
    private val missingBadgeTv: TextView
    private val trustCard: LinearLayout
    private val trustBodyTv: TextView
    private val dismissBtn: TextView
    private val downloadBtn: TextView
    private val altOfflineBtn: TextView
    private var altOfflineMode: Int? = null
    private var lastSelectedEngineName: String? = null
    private var lastAlternateReadyName: String? = null
    private val googleVoiceBtn: TextView
    private var googleVoiceReady: Boolean = true

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        visibility = View.GONE
        setPadding(dp(12f), dp(10f), dp(12f), dp(10f))

        shieldIcon = VectorIconDrawable(ImeIcon.SHIELD_LOCK, dp(18f), palette.accentBg, strokePx)

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleTv = TextView(context).apply {
            text = AppI18n.t("voice.prompt.title", "尚未下載離線語音包，已禁止啟動錄音")
            setCompoundDrawables(shieldIcon, null, null, null)
            compoundDrawablePadding = dp(7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        headerRow.addView(titleTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(
            headerRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        missingBadgeTv = TextView(context).apply {
            text = AppI18n.t("voice.prompt.default_missing", "缺少模型：X-ASR 中英主力包 (~168 MB)")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
        }
        addView(
            missingBadgeTv,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        trustBodyTv = TextView(context).apply {
            text = AppI18n.t(
                "voice.prompt.trust_body",
                "資料安全第一性原則（App 預設完全離線）：\n• 提供兩款 100% 離線語音包：中階「X-ASR 中英主力 (~168 MB)」（Apache-2.0，中英混說極準、自動標點大小寫、零幻覺極速省電，全機型優先推薦）與旗艦「Qwen3-ASR 多語台語 (~941 MB)」（Apache-2.0，支援中英混說、台語／粵語與多國口音，建議 12 GB RAM 以上安裝）。\n• 來源為 HuggingFace k2-fsa / sherpa-onnx 官方開源庫，強制 HTTPS ＋ 512-bit SHA-512 驗證，下載後鍵盤進程實體 0 網路權限。\n• 即時抹除＋硬體加密：音訊辨識完立即原生 C++ 歸零抹除不落盤，密碼欄自動停用語音。\n• 連線服務邊界：若您沒有下載離線包，或有特殊需求，亦可自主點擊下方改用系統內建「Google 線上語音辨識」（僅此項目由 Google 系統語音服務處理）。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1.0f)
        }

        trustCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(11f), dp(8f), dp(11f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            addView(trustBodyTv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = true
            addView(trustCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(
            scroll,
            LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = dp(8f)
            },
        )

        val btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dismissBtn = TextView(context).apply {
            text = AppI18n.t("voice.prompt.btn_dismiss", "暫時不用（返回鍵盤）")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            isSoundEffectsEnabled = false
            setOnClickListener { listener?.onDismissClick() }
        }
        downloadBtn = TextView(context).apply {
            text = AppI18n.t("voice.prompt.btn_download", "前往安全下載語音包")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            isSoundEffectsEnabled = false
            setOnClickListener { listener?.onGoDownloadClick() }
        }
        btnRow.addView(
            dismissBtn,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        btnRow.addView(
            downloadBtn,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.25f),
        )
        addView(
            btnRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        altOfflineBtn = TextView(context).apply {
            text = ""
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            visibility = View.GONE
            isSoundEffectsEnabled = false
            setOnClickListener {
                altOfflineMode?.let { mode -> listener?.onSwitchAlternateOfflineClick(mode) }
            }
        }
        addView(
            altOfflineBtn,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        googleVoiceBtn = TextView(context).apply {
            text = AppI18n.t("voice.prompt.btn_google_enable", "確定啟用：系統／Google 線上語音服務")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            isSoundEffectsEnabled = false
            setOnClickListener { listener?.onSwitchGoogleVoiceClick() }
        }
        addView(googleVoiceBtn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        applyTheme(palette)
    }

    fun setMissingModelInfo(
        selectedEngineName: String,
        alternateReadyMode: Int?,
        alternateReadyName: String?,
        googleSpeechReady: Boolean,
    ) {
        altOfflineMode = alternateReadyMode
        lastSelectedEngineName = selectedEngineName
        lastAlternateReadyName = alternateReadyName
        googleVoiceReady = googleSpeechReady
        missingBadgeTv.text = if (alternateReadyName != null) {
            AppI18n.tf(
                "voice.prompt.missing_with_alt",
                "目前選擇的「{selected}」未安裝（可前往下載，或改用已就緒的 {alt}）",
                "selected" to selectedEngineName,
                "alt" to alternateReadyName,
            )
        } else {
            AppI18n.tf(
                "voice.prompt.missing_single",
                "尚未安裝：{selected}（僅需下載一次，永久離線）",
                "selected" to selectedEngineName,
            )
        }
        if (alternateReadyMode != null && alternateReadyName != null) {
            altOfflineBtn.text = AppI18n.tf(
                "voice.prompt.btn_use_alt",
                "改用已就緒：{engine}",
                "engine" to OfflineModelRegistry.engineShortLabel(alternateReadyMode),
            )
            altOfflineBtn.visibility = View.VISIBLE
        } else {
            altOfflineBtn.visibility = View.GONE
        }
        refreshGoogleButtonState(palette)
    }

    fun refreshLocalizedTexts() {
        titleTv.text = AppI18n.t("voice.prompt.title", "尚未下載離線語音包，已禁止啟動錄音")
        trustBodyTv.text = AppI18n.t(
            "voice.prompt.trust_body",
            "資料安全第一性原則（App 預設完全離線）：\n• 提供兩款 100% 離線語音包：中階「X-ASR 中英主力 (~168 MB)」（Apache-2.0，中英混說極準、自動標點大小寫、零幻覺極速省電，全機型優先推薦）與旗艦「Qwen3-ASR 多語台語 (~941 MB)」（Apache-2.0，支援中英混說、台語／粵語與多國口音，建議 12 GB RAM 以上安裝）。\n• 來源為 HuggingFace k2-fsa / sherpa-onnx 官方開源庫，強制 HTTPS ＋ 512-bit SHA-512 驗證，下載後鍵盤進程實體 0 網路權限。\n• 即時抹除＋硬體加密：音訊辨識完立即原生 C++ 歸零抹除不落盤，密碼欄自動停用語音。\n• 連線服務邊界：若您沒有下載離線包，或有特殊需求，亦可自主點擊下方改用系統內建「Google 線上語音辨識」（僅此項目由 Google 系統語音服務處理）。",
        )
        dismissBtn.text = AppI18n.t("voice.prompt.btn_dismiss", "暫時不用（返回鍵盤）")
        downloadBtn.text = AppI18n.t("voice.prompt.btn_download", "前往安全下載語音包")
        val sel = lastSelectedEngineName
        if (sel != null) {
            setMissingModelInfo(sel, altOfflineMode, lastAlternateReadyName, googleVoiceReady)
        } else {
            missingBadgeTv.text = AppI18n.t("voice.prompt.default_missing", "缺少模型：X-ASR 中英主力包 (~168 MB)")
            refreshGoogleButtonState(palette)
        }
    }

    private fun refreshGoogleButtonState(p: ImeThemePalette) {
        if (googleVoiceReady) {
            googleVoiceBtn.text = AppI18n.t("voice.prompt.btn_google_enable", "確定啟用：系統／Google 線上語音服務")
            googleVoiceBtn.isEnabled = true
            googleVoiceBtn.alpha = 1f
            googleVoiceBtn.setTextColor(p.keyMainText)
            (googleVoiceBtn.background as? GradientDrawable)?.apply {
                setColor(p.fnKeyBg)
                setStroke(dp(1f), p.appBorder)
            }
        } else {
            googleVoiceBtn.text = AppI18n.t("voice.prompt.btn_google_missing", "本機未偵測到系統／Google 語音服務")
            googleVoiceBtn.isEnabled = false
            googleVoiceBtn.alpha = 0.55f
            googleVoiceBtn.setTextColor(p.keySubText)
            (googleVoiceBtn.background as? GradientDrawable)?.apply {
                setColor(p.fnKeyBg)
                setStroke(0, android.graphics.Color.TRANSPARENT)
            }
        }
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)
        shieldIcon.setIconColor(newPalette.accentBg)
        titleTv.setTextColor(newPalette.keyMainText)
        missingBadgeTv.setTextColor(newPalette.warnText)
        (missingBadgeTv.background as? GradientDrawable)?.setColor(newPalette.warnBg)
        trustBodyTv.setTextColor(newPalette.keyMainText)
        (trustCard.background as? GradientDrawable)?.apply {
            setColor(newPalette.keyBg)
            setStroke(dp(1f), newPalette.appBorder)
        }
        dismissBtn.setTextColor(newPalette.keyMainText)
        (dismissBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)
        downloadBtn.setTextColor(newPalette.accentText)
        (downloadBtn.background as? GradientDrawable)?.setColor(newPalette.accentBg)
        altOfflineBtn.setTextColor(newPalette.candPrimaryText)
        (altOfflineBtn.background as? GradientDrawable)?.apply {
            setColor(newPalette.candPrimaryBg)
            setStroke(dp(1f), newPalette.accentBg)
        }
        refreshGoogleButtonState(newPalette)
    }
}
