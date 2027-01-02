package com.keyboardwander.ime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.SystemVoiceImeHelper
import com.keyboardwander.ipc.ThemeCatalog

/**
 * In-keyboard Voice Engine Switcher Panel with explicit "確定啟用" confirmation button.
 * Strictly lives in :ime (zero network / ad / billing / ML imports).
 */
class VoiceEngineSwitchPanelView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onConfirmEngine(mode: Int)
        fun onGoDownloadEngine()
        fun onDismissSwitchPanel()
        fun onToggleSpokenPunctuation(enabled: Boolean) {}
        fun onOpenSpokenPunctuationSettings() {}
    }

    var listener: Listener? = null

    private data class EngineChoice(
        val mode: Int,
    )

    private data class OptionRowUi(
        val choice: EngineChoice,
        val row: LinearLayout,
        val titleTv: TextView,
        val subTv: TextView,
        val badgeTv: TextView,
        var ready: Boolean = false,
    )

    private val choices = listOf(
        EngineChoice(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC),
        EngineChoice(KeyboardWanderPrefs.VOICE_FIRERED_CTC),
        EngineChoice(KeyboardWanderPrefs.VOICE_TINYASR),
        EngineChoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM),
    )

    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)
    private var activeMode: Int = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
    private var selectedMode: Int = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
    private var spokenPunctEnabled: Boolean = false

    private val headerTitleTv: TextView
    private val currentBadgeTv: TextView
    private val rowsContainer: LinearLayout
    private val punctRow: LinearLayout
    private val punctLabelTv: TextView
    private val punctToggleBtn: TextView
    private val punctSettingsBtn: TextView
    private val cancelBtn: TextView
    private val confirmBtn: TextView
    private val optionUis = ArrayList<OptionRowUi>(choices.size)

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        visibility = View.GONE
        setPadding(dp(10f), dp(8f), dp(10f), dp(8f))

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitleTv = TextView(context).apply {
            text = AppI18n.t("voice.switch.title", "切換語音識別引擎")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        currentBadgeTv = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        headerRow.addView(headerTitleTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(currentBadgeTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(
            headerRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        rowsContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        choices.forEachIndexed { idx, choice ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                isClickable = true
                isSoundEffectsEnabled = false
                setOnClickListener {
                    selectedMode = choice.mode
                    refreshSelectionUi()
                }
            }
            val textCol = LinearLayout(context).apply {
                orientation = VERTICAL
            }
            val titleTv = TextView(context).apply {
                text = choiceTitle(choice.mode)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val subTv = TextView(context).apply {
                text = choiceSubtitle(choice.mode)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            textCol.addView(titleTv)
            textCol.addView(subTv)

            val badgeTv = TextView(context).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            }
            row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
            row.addView(badgeTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

            rowsContainer.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = dp(5f)
                },
            )
            optionUis.add(OptionRowUi(choice, row, titleTv, subTv, badgeTv))
        }

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = true
            addView(rowsContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(
            scroll,
            LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = dp(6f)
            },
        )

        punctRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(6f), dp(8f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        punctLabelTv = TextView(context).apply {
            text = AppI18n.t("voice.switch.punct_label", "語音口說標點（逗號／句號／換行／自訂）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        punctToggleBtn = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            isSoundEffectsEnabled = false
            setOnClickListener {
                val next = !spokenPunctEnabled
                spokenPunctEnabled = next
                refreshSelectionUi()
                listener?.onToggleSpokenPunctuation(next)
            }
        }
        punctSettingsBtn = TextView(context).apply {
            text = AppI18n.t("voice.switch.btn_settings", "設定")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            isSoundEffectsEnabled = false
            setOnClickListener { listener?.onOpenSpokenPunctuationSettings() }
        }
        punctRow.addView(punctLabelTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) })
        punctRow.addView(punctToggleBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(5f) })
        punctRow.addView(punctSettingsBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(
            punctRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        val btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cancelBtn = TextView(context).apply {
            text = AppI18n.t("common.cancel", "取消")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            isSoundEffectsEnabled = false
            setOnClickListener { listener?.onDismissSwitchPanel() }
        }
        confirmBtn = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            isSoundEffectsEnabled = false
            setOnClickListener { handleConfirmClick() }
        }
        btnRow.addView(cancelBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.7f).apply { marginEnd = dp(8f) })
        btnRow.addView(confirmBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.6f))
        addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        applyTheme(palette)
    }

    fun prepareForDisplay(currentMode: Int, spokenPunctuationEnabled: Boolean = spokenPunctEnabled) {
        activeMode = currentMode
        selectedMode = currentMode
        spokenPunctEnabled = spokenPunctuationEnabled
        val googleReady = SystemVoiceImeHelper.isSpeechServiceReady(context)
        for (item in optionUis) {
            item.ready = if (item.choice.mode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
                googleReady
            } else {
                OfflineModelRegistry.isEngineReady(context, item.choice.mode)
            }
        }
        refreshSelectionUi()
    }

    fun setSpokenPunctuationEnabled(enabled: Boolean) {
        spokenPunctEnabled = enabled
        refreshSelectionUi()
    }

    private fun handleConfirmClick() {
        val selected = optionUis.firstOrNull { it.choice.mode == selectedMode } ?: return
        if (!selected.ready) {
            if (selected.choice.mode != KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
                listener?.onGoDownloadEngine()
            }
            return
        }
        if (selectedMode == activeMode) {
            listener?.onDismissSwitchPanel()
            return
        }
        listener?.onConfirmEngine(selectedMode)
    }

    private fun refreshSelectionUi() {
        headerTitleTv.text = AppI18n.t("voice.switch.title", "切換語音識別引擎")
        headerTitleTv.setTextColor(palette.keyMainText)
        currentBadgeTv.text = AppI18n.tf(
            "voice.switch.current_badge",
            "目前：{engine}",
            "engine" to OfflineModelRegistry.engineShortLabel(activeMode),
        )
        currentBadgeTv.setTextColor(palette.candPrimaryText)
        (currentBadgeTv.background as? GradientDrawable)?.setColor(palette.candPrimaryBg)

        for (item in optionUis) {
            item.titleTv.text = choiceTitle(item.choice.mode)
            item.subTv.text = choiceSubtitle(item.choice.mode)
            val isSelected = (item.choice.mode == selectedMode)
            val isCurrent = (item.choice.mode == activeMode)
            (item.row.background as? GradientDrawable)?.apply {
                setColor(if (isSelected) palette.candPrimaryBg else palette.keyBg)
                setStroke(
                    dp(if (isSelected) 1.6f else 1f),
                    if (isSelected) palette.accentBg else palette.appBorder,
                )
            }
            item.titleTv.setTextColor(palette.keyMainText)
            item.subTv.setTextColor(palette.keySubText)
            item.badgeTv.text = when {
                !item.ready && item.choice.mode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM ->
                    AppI18n.t("voice.switch.badge_not_detected", "未偵測")
                !item.ready -> AppI18n.t("voice.switch.badge_not_downloaded", "未下載")
                isCurrent -> AppI18n.t("voice.switch.badge_active", "使用中 ✓")
                isSelected -> AppI18n.t("voice.switch.badge_pending", "待啟用")
                else -> AppI18n.t("voice.switch.badge_ready", "已就緒")
            }
            when {
                isSelected && item.ready -> {
                    item.badgeTv.setTextColor(palette.accentText)
                    (item.badgeTv.background as? GradientDrawable)?.setColor(palette.accentBg)
                }
                item.ready -> {
                    item.badgeTv.setTextColor(palette.candPrimaryText)
                    (item.badgeTv.background as? GradientDrawable)?.setColor(palette.candPrimaryBg)
                }
                else -> {
                    item.badgeTv.setTextColor(palette.warnText)
                    (item.badgeTv.background as? GradientDrawable)?.setColor(palette.warnBg)
                }
            }
        }

        val selected = optionUis.firstOrNull { it.choice.mode == selectedMode }
        val isReady = selected?.ready == true
        val isGoogle = selectedMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM
        val isSame = selectedMode == activeMode

        cancelBtn.text = AppI18n.t("common.cancel", "取消")
        cancelBtn.setTextColor(palette.keyMainText)
        (cancelBtn.background as? GradientDrawable)?.setColor(palette.fnKeyBg)

        (punctRow.background as? GradientDrawable)?.apply {
            setColor(palette.keyBg)
            setStroke(dp(1f), palette.appBorder)
        }
        punctLabelTv.text = AppI18n.t("voice.switch.punct_label", "語音口說標點（逗號／句號／換行／自訂）")
        punctLabelTv.setTextColor(palette.keyMainText)
        punctToggleBtn.text = if (spokenPunctEnabled) {
            AppI18n.t("voice.switch.state_on", "已開啟")
        } else {
            AppI18n.t("voice.switch.state_off", "已關閉")
        }
        punctToggleBtn.setTextColor(if (spokenPunctEnabled) palette.accentText else palette.keySubText)
        (punctToggleBtn.background as? GradientDrawable)?.apply {
            setColor(if (spokenPunctEnabled) palette.accentBg else palette.fnKeyBg)
        }
        punctSettingsBtn.text = AppI18n.t("voice.switch.btn_settings", "設定")
        punctSettingsBtn.setTextColor(palette.candPrimaryText)
        (punctSettingsBtn.background as? GradientDrawable)?.setColor(palette.candPrimaryBg)

        when {
            !isReady && isGoogle -> {
                confirmBtn.text = AppI18n.t("voice.switch.confirm_google_missing", "本機未偵測到 Google 系統語音")
                confirmBtn.isEnabled = false
                confirmBtn.alpha = 0.55f
                confirmBtn.setTextColor(palette.keySubText)
                (confirmBtn.background as? GradientDrawable)?.apply {
                    setColor(palette.fnKeyBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            !isReady -> {
                confirmBtn.text = AppI18n.t("voice.switch.confirm_download", "前往設定安全下載語音包")
                confirmBtn.isEnabled = true
                confirmBtn.alpha = 1f
                confirmBtn.setTextColor(palette.warnText)
                (confirmBtn.background as? GradientDrawable)?.apply {
                    setColor(palette.warnBg)
                    setStroke(dp(1f), palette.warnText)
                }
            }
            isSame -> {
                confirmBtn.text = AppI18n.tf(
                    "voice.switch.confirm_same",
                    "已啟用「{engine}」（點擊返回）",
                    "engine" to OfflineModelRegistry.engineShortLabel(selectedMode),
                )
                confirmBtn.isEnabled = true
                confirmBtn.alpha = 1f
                confirmBtn.setTextColor(palette.candPrimaryText)
                (confirmBtn.background as? GradientDrawable)?.apply {
                    setColor(palette.candPrimaryBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            else -> {
                confirmBtn.text = AppI18n.tf(
                    "voice.switch.confirm_enable",
                    "確定啟用：{engine}",
                    "engine" to OfflineModelRegistry.engineShortLabel(selectedMode),
                )
                confirmBtn.isEnabled = true
                confirmBtn.alpha = 1f
                confirmBtn.setTextColor(palette.accentText)
                (confirmBtn.background as? GradientDrawable)?.apply {
                    setColor(palette.accentBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
        }
    }

    private fun choiceTitle(mode: Int): String = when (mode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC ->
            AppI18n.t("voice.switch.xasr_title", "中階 · X-ASR 中英主力 (~168 MB)")
        KeyboardWanderPrefs.VOICE_FIRERED_CTC ->
            AppI18n.t("voice.switch.qwen_title", "旗艦 · Qwen3-ASR 多語台語 (~941 MB)")
        KeyboardWanderPrefs.VOICE_TINYASR ->
            AppI18n.t("voice.switch.tinyasr_title", "輕量 · TinyASR 多語離線 (~29–38 MB／語)")
        else ->
            AppI18n.t("voice.switch.google_title", "Google 線上系統語音")
    }

    private fun choiceSubtitle(mode: Int): String = when (mode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC ->
            AppI18n.t("voice.switch.xasr_sub", "100% 離線 · 中英混說極準、自動標點、零幻覺極速省電（推薦）")
        KeyboardWanderPrefs.VOICE_FIRERED_CTC ->
            AppI18n.t("voice.switch.qwen_sub", "100% 離線 · 中英混說、台語／粵語與多國口音（建議 12 GB RAM 以上）")
        KeyboardWanderPrefs.VOICE_TINYASR ->
            AppI18n.t("voice.switch.tinyasr_sub", "100% 離線 · 18 國語系與粵語極速串流，按鍵盤語系自動對應語言包")
        else ->
            AppI18n.t("voice.switch.google_sub", "需連網 · 僅語音串流交由 Google 系統服務處理")
    }

    fun refreshLocalizedTexts() {
        refreshSelectionUi()
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)
        refreshSelectionUi()
    }
}
