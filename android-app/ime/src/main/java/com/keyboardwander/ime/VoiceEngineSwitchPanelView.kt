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
        val title: String,
        val subtitle: String,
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
        EngineChoice(
            KeyboardWanderPrefs.VOICE_STREAMING_ZH,
            "串流 · Streaming 純串流極省電 (~25 MB)",
            "100% 離線 · 可單獨極省電使用；搭配主引擎自動充當第 1 關即時快顯",
        ),
        EngineChoice(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            "第 1 階 · Zipformer 極速中文 (~350 MB)",
            "100% 離線 · 純中文最準、零幻覺、最省電流暢",
        ),
        EngineChoice(
            KeyboardWanderPrefs.VOICE_WHISPER_SMALL,
            "第 2 階 · Whisper-small 標點多語 (~358 MB)",
            "100% 離線 · 自動加標點、多語系辨識",
        ),
        EngineChoice(
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            "第 3 階 · FireRedASR2 旗艦中英 (~740 MB)",
            "100% 離線 · 中英夾雜與抗口音最強、零幻覺",
        ),
        EngineChoice(
            KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM,
            "Google 線上系統語音",
            "需連網 · 僅語音串流交由 Google 系統服務處理",
        ),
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
            text = "切換語音識別引擎"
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
                setOnClickListener {
                    selectedMode = choice.mode
                    refreshSelectionUi()
                }
            }
            val textCol = LinearLayout(context).apply {
                orientation = VERTICAL
            }
            val titleTv = TextView(context).apply {
                text = choice.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val subTv = TextView(context).apply {
                text = choice.subtitle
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
            text = "語音口說標點（逗號／句號／換行／自訂）"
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
            setOnClickListener {
                val next = !spokenPunctEnabled
                spokenPunctEnabled = next
                refreshSelectionUi()
                listener?.onToggleSpokenPunctuation(next)
            }
        }
        punctSettingsBtn = TextView(context).apply {
            text = "設定"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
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
            text = "取消"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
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
        headerTitleTv.setTextColor(palette.keyMainText)
        currentBadgeTv.text = "目前：${OfflineModelRegistry.engineShortLabel(activeMode)}"
        currentBadgeTv.setTextColor(palette.candPrimaryText)
        (currentBadgeTv.background as? GradientDrawable)?.setColor(palette.candPrimaryBg)

        for (item in optionUis) {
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
                !item.ready && item.choice.mode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "未偵測"
                !item.ready -> "未下載"
                isCurrent -> "使用中 ✓"
                isSelected -> "待啟用"
                else -> "已就緒"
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

        cancelBtn.setTextColor(palette.keyMainText)
        (cancelBtn.background as? GradientDrawable)?.setColor(palette.fnKeyBg)

        (punctRow.background as? GradientDrawable)?.apply {
            setColor(palette.keyBg)
            setStroke(dp(1f), palette.appBorder)
        }
        punctLabelTv.setTextColor(palette.keyMainText)
        punctToggleBtn.text = if (spokenPunctEnabled) "已開啟" else "已關閉"
        punctToggleBtn.setTextColor(if (spokenPunctEnabled) palette.accentText else palette.keySubText)
        (punctToggleBtn.background as? GradientDrawable)?.apply {
            setColor(if (spokenPunctEnabled) palette.accentBg else palette.fnKeyBg)
        }
        punctSettingsBtn.setTextColor(palette.candPrimaryText)
        (punctSettingsBtn.background as? GradientDrawable)?.setColor(palette.candPrimaryBg)

        when {
            !isReady && isGoogle -> {
                confirmBtn.text = "本機未偵測到 Google 系統語音"
                confirmBtn.isEnabled = false
                confirmBtn.alpha = 0.55f
                confirmBtn.setTextColor(palette.keySubText)
                (confirmBtn.background as? GradientDrawable)?.apply {
                    setColor(palette.fnKeyBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            !isReady -> {
                confirmBtn.text = "前往設定安全下載語音包"
                confirmBtn.isEnabled = true
                confirmBtn.alpha = 1f
                confirmBtn.setTextColor(palette.warnText)
                (confirmBtn.background as? GradientDrawable)?.apply {
                    setColor(palette.warnBg)
                    setStroke(dp(1f), palette.warnText)
                }
            }
            isSame -> {
                confirmBtn.text = "已啟用「${OfflineModelRegistry.engineShortLabel(selectedMode)}」（點擊返回）"
                confirmBtn.isEnabled = true
                confirmBtn.alpha = 1f
                confirmBtn.setTextColor(palette.candPrimaryText)
                (confirmBtn.background as? GradientDrawable)?.apply {
                    setColor(palette.candPrimaryBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            else -> {
                confirmBtn.text = "確定啟用：${OfflineModelRegistry.engineShortLabel(selectedMode)}"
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

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)
        refreshSelectionUi()
    }
}
