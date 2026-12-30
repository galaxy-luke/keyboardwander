package com.keyboardwander.settings

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Prominently color-highlighted full-width settings cards for:
 *  1. One-Handed Mode (Teal/Cyan gradient banner): Off / Left / Right + Width + Toolbar opt-in toggle
 *  2. Floating Mode (Violet/Indigo gradient banner): On/Off + Width + Reset position + Toolbar opt-in toggle
 *
 * Both entry points (Top Toolbar icons and [123] 8-way Quick-Flick) default strictly to OFF so users
 * opt in intentionally.
 */
internal class KeyboardModeLayoutSection(
    private val context: Context,
    private val themeAppliers: ArrayList<(ImeThemePalette) -> Unit>,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
) {
    private fun dp(v: Float): Int = AdvancedSectionUi.dp(context, v)

    private var ohStatusBadge: TextView? = null
    private var ohBody: LinearLayout? = null
    private var ohChevron: ImageView? = null
    private var ohExpanded: Boolean = false
    private val ohModeBtns = ArrayList<Pair<Int, TextView>>(3)
    private var ohWidthSeek: SeekBar? = null
    private var ohWidthLabel: TextView? = null
    private var ohToolbarSwitch: KeyboardWanderToggleSwitch? = null

    private var flStatusBadge: TextView? = null
    private var flBody: LinearLayout? = null
    private var flChevron: ImageView? = null
    private var flExpanded: Boolean = false
    private var flEnableSwitch: KeyboardWanderToggleSwitch? = null
    private var flWidthSeek: SeekBar? = null
    private var flWidthLabel: TextView? = null
    private var flToolbarSwitch: KeyboardWanderToggleSwitch? = null
    private var suppressCallbacks: Boolean = false

    private val chevRightDrawable = SettingsIconDrawable(
        SettingsIcon.CHEVRON_RIGHT,
        dp(16f),
        Color.WHITE,
        1.85f * context.resources.displayMetrics.density,
    )
    private val chevDownDrawable = SettingsIconDrawable(
        SettingsIcon.CHEVRON_DOWN,
        dp(16f),
        Color.WHITE,
        1.85f * context.resources.displayMetrics.density,
    )

    var anchorView: View? = null
        private set
    private var ohCardView: View? = null
    private var flCardView: View? = null

    fun getAnchorView(sectionHint: String?): View? = when (sectionHint) {
        "layout_one_handed" -> ohCardView ?: anchorView
        "layout_floating" -> flCardView ?: anchorView
        else -> anchorView
    }

    fun expandMode(sectionHint: String?) {
        when (sectionHint) {
            "layout_one_handed" -> {
                setOhExpanded(true)
                setFlExpanded(false)
            }
            "layout_floating" -> {
                setOhExpanded(false)
                setFlExpanded(true)
            }
        }
    }

    private fun setOhExpanded(open: Boolean) {
        ohExpanded = open
        ohBody?.visibility = if (open) View.VISIBLE else View.GONE
        ohChevron?.setImageDrawable(if (open) chevDownDrawable else chevRightDrawable)
        ohChevron?.contentDescription = if (open) {
            AppI18n.t("layout.oh.collapse", "收合單手模式設定")
        } else {
            AppI18n.t("layout.oh.expand", "展開單手模式設定")
        }
    }

    private fun setFlExpanded(open: Boolean) {
        flExpanded = open
        flBody?.visibility = if (open) View.VISIBLE else View.GONE
        flChevron?.setImageDrawable(if (open) chevDownDrawable else chevRightDrawable)
        flChevron?.contentDescription = if (open) {
            AppI18n.t("layout.fl.collapse", "收合漂浮模式設定")
        } else {
            AppI18n.t("layout.fl.expand", "展開漂浮模式設定")
        }
    }

    companion object {
        fun applyModeBannerBackground(
            view: View,
            isFloating: Boolean,
            isDark: Boolean,
            cornerRadiusPx: Float,
            strokePx: Int,
        ) {
            val colors = if (isFloating) {
                if (isDark) {
                    intArrayOf(Color.parseColor("#311D5C"), Color.parseColor("#252363"))
                } else {
                    intArrayOf(Color.parseColor("#6D28D9"), Color.parseColor("#4338CA"))
                }
            } else {
                if (isDark) {
                    intArrayOf(Color.parseColor("#0F3F4E"), Color.parseColor("#115E59"))
                } else {
                    intArrayOf(Color.parseColor("#0E7490"), Color.parseColor("#0F766E"))
                }
            }
            val strokeColor = if (isFloating) {
                if (isDark) Color.parseColor("#A78BFA") else Color.parseColor("#C4B5FD")
            } else {
                if (isDark) Color.parseColor("#2DD4BF") else Color.parseColor("#5EEAD4")
            }
            view.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                colors,
            ).apply {
                cornerRadius = cornerRadiusPx
                setStroke(strokePx.coerceAtLeast(1), strokeColor)
            }
        }
    }

    fun buildInto(parent: LinearLayout) {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4f), 0, dp(6f))
        }
        anchorView = wrapper

        // --- Banner 1: One-Handed Mode (Teal-Cyan full-width highlighted card) ---
        val ohCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable()
        }
        ohCardView = ohCard
        val ohHeadRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { setOhExpanded(!ohExpanded) }
        }
        val ohTitleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val ohTitle = TextView(context).apply {
            text = AppI18n.t("layout.oh.title", "單手模式（左手／右手）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val ohSub = TextView(context).apply {
            text = AppI18n.t("layout.oh.sub", "縮排靠左或靠右，點此展開調整與工具列開關")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            setTextColor(Color.parseColor("#E0F2FE"))
            setPadding(0, dp(2f), 0, 0)
        }
        ohTitleCol.addView(ohTitle)
        ohTitleCol.addView(ohSub)

        val ohBadge = makeStatusPill(AppI18n.t("layout.status.disabled", "已停用"))
        ohStatusBadge = ohBadge
        val ohChev = ImageView(context).apply {
            setImageDrawable(chevRightDrawable)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("layout.oh.expand", "展開單手模式設定")
        }
        ohChevron = ohChev
        ohHeadRow.addView(ohTitleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        ohHeadRow.addView(ohBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
        ohHeadRow.addView(ohChev, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginStart = dp(4f) })
        ohCard.addView(ohHeadRow)

        val ohBodyBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (ohExpanded) View.VISIBLE else View.GONE
        }
        ohBody = ohBodyBox

        val ohSegRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(6f))
        }
        ohModeBtns.clear()
        listOf(
            AppI18n.t("layout.oh.off", "關閉（全寬）") to KeyboardWanderPrefs.ONE_HANDED_OFF,
            AppI18n.t("layout.oh.left", "左手（靠左）") to KeyboardWanderPrefs.ONE_HANDED_LEFT,
            AppI18n.t("layout.oh.right", "右手（靠右）") to KeyboardWanderPrefs.ONE_HANDED_RIGHT,
        ).forEachIndexed { idx, (label, modeVal) ->
            val btn = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(6f), dp(9f), dp(6f), dp(9f))
                background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
                setOnClickListener {
                    onMutatePrefs { cur ->
                        val rememberSide = if (modeVal == KeyboardWanderPrefs.ONE_HANDED_LEFT || modeVal == KeyboardWanderPrefs.ONE_HANDED_RIGHT) {
                            modeVal
                        } else {
                            cur.lastOneHandedSide
                        }
                        cur.copy(
                            oneHandedMode = modeVal,
                            lastOneHandedSide = rememberSide,
                            floatingModeEnabled = if (modeVal != KeyboardWanderPrefs.ONE_HANDED_OFF) false else cur.floatingModeEnabled,
                        )
                    }
                    renderPrefs(prefsProvider())
                }
            }
            ohModeBtns.add(modeVal to btn)
            ohSegRow.addView(
                btn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 2) marginEnd = dp(6f)
                },
            )
        }
        ohBodyBox.addView(ohSegRow)

        val (ohWLabel, ohWSeek) = makeBannerSlider(
            label = AppI18n.t("layout.oh.width", "單手鍵盤寬度"),
            minVal = KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN,
            maxVal = KeyboardWanderPrefs.ONE_HANDED_WIDTH_MAX,
            initial = prefsProvider().oneHandedWidthPercent,
            unit = "%",
            onCommit = { pct ->
                onMutatePrefs { cur -> cur.copy(oneHandedWidthPercent = pct) }
            },
        )
        ohWidthLabel = ohWLabel
        ohWidthSeek = ohWSeek
        ohBodyBox.addView(ohWLabel)
        ohBodyBox.addView(ohWSeek)

        val ohTbRow = makeBannerSwitchRow(
            title = AppI18n.t("layout.oh.tb_toggle", "顯示「單手模式」於頂部工具列（預設關閉）"),
            initial = prefsProvider().showToolbarOneHandedIcon,
        ) { on ->
            onMutatePrefs { cur -> cur.copy(showToolbarOneHandedIcon = on) }
        }
        ohToolbarSwitch = ohTbRow.second
        ohBodyBox.addView(ohTbRow.first)

        ohBodyBox.addView(makeHintChip(AppI18n.t("layout.oh.hint", "空白側邊內建展開／翻轉／調整 3 顆控制鈕，亦可至 [123] 八方向十字快捷鍵自訂加入")))
        ohCard.addView(ohBodyBox)

        wrapper.addView(
            ohCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10f) },
        )

        // --- Banner 2: Floating Mode (Violet-Indigo full-width highlighted card) ---
        val flCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable()
        }
        flCardView = flCard
        val flHeadRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { setFlExpanded(!flExpanded) }
        }
        val flTitleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val flTitle = TextView(context).apply {
            text = AppI18n.t("layout.fl.title", "漂浮模式（自由拖移）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val flSub = TextView(context).apply {
            text = AppI18n.t("layout.fl.sub", "圓角懸浮＋背後點擊穿透，點此展開調整與工具列開關")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            setTextColor(Color.parseColor("#EDE9FE"))
            setPadding(0, dp(2f), 0, 0)
        }
        flTitleCol.addView(flTitle)
        flTitleCol.addView(flSub)

        val flBadge = makeStatusPill(AppI18n.t("layout.status.disabled", "已停用"))
        flStatusBadge = flBadge
        val flChev = ImageView(context).apply {
            setImageDrawable(chevRightDrawable)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("layout.fl.expand", "展開漂浮模式設定")
        }
        flChevron = flChev
        flHeadRow.addView(flTitleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        flHeadRow.addView(flBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
        flHeadRow.addView(flChev, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginStart = dp(4f) })
        flCard.addView(flHeadRow)

        val flBodyBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (flExpanded) View.VISIBLE else View.GONE
        }
        flBody = flBodyBox

        val flEnableRow = makeBannerSwitchRow(
            title = AppI18n.t("layout.fl.enable", "啟用漂浮鍵盤模式"),
            initial = prefsProvider().floatingModeEnabled,
            topMarginDp = 10f,
        ) { on ->
            onMutatePrefs { cur ->
                if (on && !cur.floatingModeEnabled) {
                    cur.withFloatingPositionReset().copy(floatingModeEnabled = true)
                } else {
                    cur.copy(floatingModeEnabled = on)
                }
            }
            renderPrefs(prefsProvider())
        }
        flEnableSwitch = flEnableRow.second
        flBodyBox.addView(flEnableRow.first)

        val (flWLabel, flWSeek) = makeBannerSlider(
            label = AppI18n.t("layout.fl.width", "漂浮卡片寬度"),
            minVal = KeyboardWanderPrefs.FLOATING_WIDTH_MIN,
            maxVal = KeyboardWanderPrefs.FLOATING_WIDTH_MAX,
            initial = prefsProvider().floatingWidthPercent,
            unit = "%",
            onCommit = { pct ->
                onMutatePrefs { cur -> cur.copy(floatingWidthPercent = pct) }
            },
        )
        flWidthLabel = flWLabel
        flWidthSeek = flWSeek
        flBodyBox.addView(flWLabel)
        flBodyBox.addView(flWSeek)

        val flTbRow = makeBannerSwitchRow(
            title = AppI18n.t("layout.fl.tb_toggle", "顯示「漂浮模式」於頂部工具列（預設關閉）"),
            initial = prefsProvider().showToolbarFloatingIcon,
        ) { on ->
            onMutatePrefs { cur -> cur.copy(showToolbarFloatingIcon = on) }
        }
        flToolbarSwitch = flTbRow.second
        flBodyBox.addView(flTbRow.first)

        val flResetBtn = TextView(context).apply {
            text = AppI18n.t("layout.fl.reset", "重設漂浮位置（回底部置中）")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(9f).toFloat()
                setColor(Color.argb(46, 255, 255, 255))
                setStroke(dp(1.2f), Color.argb(140, 255, 255, 255))
            }
            setOnClickListener {
                onMutatePrefs { cur -> cur.withFloatingPositionReset() }
                val act = context as? Activity
                if (act != null) {
                    SettingsFeedbackGuard.showToast(
                        act,
                        AppI18n.t("layout.fl.reset_toast", "已重設漂浮鍵盤位置至底部置中"),
                        Toast.LENGTH_SHORT,
                    )
                }
            }
        }
        flBodyBox.addView(
            flResetBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8f) },
        )

        flBodyBox.addView(makeHintChip(AppI18n.t("layout.fl.hint", "底部把手可自由拖移與貼回底部，亦可至 [123] 八方向十字快捷鍵自訂加入")))
        flCard.addView(flBodyBox)

        wrapper.addView(
            flCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(6f) },
        )

        parent.addView(wrapper)

        themeAppliers.add { p ->
            applyModeBannerBackground(ohCard, isFloating = false, isDark = p.isDark, cornerRadiusPx = dp(14f).toFloat(), strokePx = dp(1.6f))
            applyModeBannerBackground(flCard, isFloating = true, isDark = p.isDark, cornerRadiusPx = dp(14f).toFloat(), strokePx = dp(1.6f))
            renderPrefs(prefsProvider())
        }
        renderPrefs(prefsProvider())
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        suppressCallbacks = true
        try {
            val activeOh = prefs.oneHandedMode
            ohStatusBadge?.text = when {
                prefs.floatingModeEnabled -> AppI18n.t("layout.status.floating", "漂浮中")
                activeOh == KeyboardWanderPrefs.ONE_HANDED_LEFT -> AppI18n.t("layout.status.left", "左手靠左")
                activeOh == KeyboardWanderPrefs.ONE_HANDED_RIGHT -> AppI18n.t("layout.status.right", "右手靠右")
                else -> AppI18n.t("layout.status.disabled", "已停用")
            }
            ohModeBtns.forEach { (modeVal, btn) ->
                val selected = !prefs.floatingModeEnabled && activeOh == modeVal
                btn.setTextColor(if (selected) Color.parseColor("#0F4C5C") else Color.WHITE)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(if (selected) Color.WHITE else Color.argb(38, 255, 255, 255))
                    setStroke(dp(if (selected) 0f else 1f), Color.argb(120, 255, 255, 255))
                }
            }
            val ohPct = prefs.oneHandedWidthPercent.coerceIn(
                KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN,
                KeyboardWanderPrefs.ONE_HANDED_WIDTH_MAX,
            )
            ohWidthLabel?.text = AppI18n.tf("layout.oh.width_val", "單手鍵盤寬度：{pct}%", "pct" to ohPct)
            ohWidthSeek?.progress = ohPct - KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN
            ohToolbarSwitch?.isChecked = prefs.showToolbarOneHandedIcon

            flStatusBadge?.text = if (prefs.floatingModeEnabled) {
                AppI18n.t("layout.status.active", "使用中")
            } else {
                AppI18n.t("layout.status.disabled", "已停用")
            }
            flEnableSwitch?.isChecked = prefs.floatingModeEnabled
            val flPct = prefs.floatingWidthPercent.coerceIn(
                KeyboardWanderPrefs.FLOATING_WIDTH_MIN,
                KeyboardWanderPrefs.FLOATING_WIDTH_MAX,
            )
            flWidthLabel?.text = AppI18n.tf("layout.fl.width_val", "漂浮卡片寬度：{pct}%", "pct" to flPct)
            flWidthSeek?.progress = flPct - KeyboardWanderPrefs.FLOATING_WIDTH_MIN
            flToolbarSwitch?.isChecked = prefs.showToolbarFloatingIcon
        } finally {
            suppressCallbacks = false
        }
    }

    private fun makeStatusPill(initial: String): TextView = TextView(context).apply {
        text = initial
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        setPadding(dp(9f), dp(3.5f), dp(9f), dp(3.5f))
        background = GradientDrawable().apply {
            cornerRadius = dp(999f).toFloat()
            setColor(Color.argb(56, 255, 255, 255))
            setStroke(dp(1f), Color.argb(145, 255, 255, 255))
        }
    }

    private fun makeHintChip(text: String): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
        setTextColor(Color.argb(235, 255, 255, 255))
        setPadding(dp(10f), dp(5.5f), dp(10f), dp(5.5f))
        background = GradientDrawable().apply {
            cornerRadius = dp(8f).toFloat()
            setColor(Color.argb(32, 0, 0, 0))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8f) }
    }

    private fun makeBannerSlider(
        label: String,
        minVal: Int,
        maxVal: Int,
        initial: Int,
        unit: String,
        onCommit: (Int) -> Unit,
    ): Pair<TextView, SeekBar> {
        val labelTv = TextView(context).apply {
            text = "$label：${initial.coerceIn(minVal, maxVal)}$unit"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(4f), 0, dp(2f))
        }
        val seek = SeekBar(context).apply {
            max = (maxVal - minVal).coerceAtLeast(1)
            progress = (initial - minVal).coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                private var trackingTouch = false

                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    val v = minVal + value
                    labelTv.text = "$label：$v$unit"
                    if (fromUser && !trackingTouch && !suppressCallbacks) {
                        onCommit(v)
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    trackingTouch = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    trackingTouch = false
                    if (suppressCallbacks) return
                    val v = minVal + (seekBar?.progress ?: 0)
                    onCommit(v)
                }
            })
        }
        return labelTv to seek
    }

    private fun makeBannerSwitchRow(
        title: String,
        initial: Boolean,
        topMarginDp: Float = 6f,
        onChanged: (Boolean) -> Unit,
    ): Pair<LinearLayout, KeyboardWanderToggleSwitch> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(2f), dp(5f), dp(2f), dp(3f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(topMarginDp) }
        }
        val tv = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val sw = KeyboardWanderToggleSwitch(context).apply {
            applyBannerStyle()
            isChecked = initial
            setOnCheckedChangeListener { _, checked ->
                if (!suppressCallbacks) onChanged(checked)
            }
        }
        row.setOnClickListener { sw.toggle() }
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            sw,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(10f) },
        )
        return row to sw
    }
}
