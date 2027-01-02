package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.QuickFlickCatalog

/**
 * Modular 8-Way Quick-Flick Cross Customizer ([123] key) section for Advanced Settings (Category: `flick`).
 * Holds an isolated [themeAppliers] list and dispatches all slot mutations via [onMutatePrefs].
 */
class FlickCustomizerSection(
    private val activity: Activity,
    initialPalette: ImeThemePalette,
    initialPrefs: KeyboardWanderPrefs,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
) {
    private val themeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private var activePalette: ImeThemePalette = initialPalette
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs

    private lateinit var flickPreviewCanvas: FlickCrossPreviewCanvas
    private val flickSlotValueViews = LinkedHashMap<String, TextView>()

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(activity, v)

    fun buildInto(parent: LinearLayout) {
        parent.addView(
            AdvancedSectionUi.makeSectionTitle(
                context = activity,
                title = AppI18n.t("flick.custom.title", "八方向十字快捷鍵自訂（[123] 鍵）"),
                icon = SettingsIcon.SLIDERS,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
                anchorTag = "八方向十字快捷鍵自訂（[123] 鍵）",
            ),
        )

        val intro = TextView(activity).apply {
            text = AppI18n.t("flick.custom.intro", "中央永遠固定為「取消」防誤觸；四周共 8 個方向（← ↖ ↑ ↗ → ↘ ↓ ↙）皆可自由指定功能（含隱身無痕模式、即時拖拉調尺寸、中排切換等）。短按 [123] 依然秒開數字符號頁。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(10f))
        }
        themeAppliers.add { p -> intro.setTextColor(p.appTextSecondary) }
        parent.addView(intro)

        flickPreviewCanvas = FlickCrossPreviewCanvas(activity).apply {
            updateState(currentPrefs, activePalette)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12f) }
        }
        parent.addView(flickPreviewCanvas)

        data class SlotDef(val key: String, val arrow: String, val name: String, val warnNote: String = "")
        val slots = listOf(
            SlotDef("left", "←", AppI18n.t("flick.slot.left", "左撥（預設：設定）")),
            SlotDef("up_left", "↖", AppI18n.t("flick.slot.up_left", "左上撥（預設：隱身無痕模式）")),
            SlotDef("up", "↑", AppI18n.t("flick.slot.up", "上撥（預設：離線語音）")),
            SlotDef("up_right", "↗", AppI18n.t("flick.slot.up_right", "右上撥（預設：離線翻譯）")),
            SlotDef("right", "→", AppI18n.t("flick.slot.right", "右撥（預設：離線手寫）")),
            SlotDef("down_right", "↘", AppI18n.t("flick.slot.down_right", "右下撥（預設：調整鍵盤尺寸）")),
            SlotDef("down", "↓", AppI18n.t("flick.slot.down", "下撥（預設：裝甲剪貼簿）")),
            SlotDef("down_left", "↙", AppI18n.t("flick.slot.down_left", "左下撥（預設：停用）"), AppI18n.t("flick.slot.down_left_warn", "不建議設定：靠螢幕左下邊緣易被手掌遮擋，但仍可自由指定")),
        )

        flickSlotValueViews.clear()
        for (slot in slots) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8f) }
                setOnClickListener { openFlickSlotPicker(slot.key, "${slot.arrow} ${slot.name}") }
            }
            val dirBadge = TextView(activity).apply {
                text = slot.arrow
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            }
            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f), 0, dp(8f), 0)
            }
            val titleTv = TextView(activity).apply {
                text = slot.name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
            }
            textCol.addView(titleTv)
            val warnTv = if (slot.warnNote.isNotEmpty()) {
                TextView(activity).apply {
                    text = slot.warnNote
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, dp(2f), 0, 0)
                }.also { textCol.addView(it) }
            } else {
                null
            }
            val valPill = TextView(activity).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            }
            flickSlotValueViews[slot.key] = valPill
            row.addView(dirBadge, LinearLayout.LayoutParams(dp(34f), dp(34f)))
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(
                valPill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
            )
            themeAppliers.add { p ->
                (row.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), if (warnTv != null) p.warnText else p.appBorder)
                }
                (dirBadge.background as? GradientDrawable)?.setColor(if (warnTv != null) p.warnBg else p.candPrimaryBg)
                dirBadge.setTextColor(if (warnTv != null) p.warnText else p.candPrimaryText)
                titleTv.setTextColor(p.appTextPrimary)
                warnTv?.setTextColor(p.warnText)
                (valPill.background as? GradientDrawable)?.setColor(p.accentBg)
                valPill.setTextColor(p.accentText)
            }
            parent.addView(row)
        }
        refreshFlickSlotLabels(currentPrefs)

        parent.addView(
            AdvancedSectionUi.makeSecondaryButton(
                context = activity,
                label = AppI18n.t("flick.custom.reset", "恢復八方向快捷鍵預設配置"),
                icon = null,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
            ) {
                onMutatePrefs { cur ->
                    cur.copy(
                        flickLeft = QuickFlickCatalog.DEFAULT_LEFT,
                        flickUpLeft = QuickFlickCatalog.DEFAULT_UP_LEFT,
                        flickUp = QuickFlickCatalog.DEFAULT_UP,
                        flickUpRight = QuickFlickCatalog.DEFAULT_UP_RIGHT,
                        flickRight = QuickFlickCatalog.DEFAULT_RIGHT,
                        flickDownRight = QuickFlickCatalog.DEFAULT_DOWN_RIGHT,
                        flickDown = QuickFlickCatalog.DEFAULT_DOWN,
                        flickDownLeft = QuickFlickCatalog.DEFAULT_DOWN_LEFT,
                    )
                }
                SettingsFeedbackGuard.showToast(activity, AppI18n.t("flick.custom.reset_toast", "已恢復八方向預設配置（左下預設停用）"), Toast.LENGTH_SHORT)
            },
        )

        applyPalette(activePalette)
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        if (::flickPreviewCanvas.isInitialized) {
            flickPreviewCanvas.updateState(prefs, activePalette)
        }
        refreshFlickSlotLabels(prefs)
    }

    fun applyPalette(palette: ImeThemePalette) {
        activePalette = palette
        for (applier in themeAppliers) {
            applier(palette)
        }
        if (::flickPreviewCanvas.isInitialized) {
            flickPreviewCanvas.updateState(currentPrefs, palette)
        }
    }

    private fun refreshFlickSlotLabels(prefs: KeyboardWanderPrefs) {
        flickSlotValueViews["left"]?.text = QuickFlickCatalog.titleFor(prefs.flickLeft)
        flickSlotValueViews["up_left"]?.text = QuickFlickCatalog.titleFor(prefs.flickUpLeft)
        flickSlotValueViews["up"]?.text = QuickFlickCatalog.titleFor(prefs.flickUp)
        flickSlotValueViews["up_right"]?.text = QuickFlickCatalog.titleFor(prefs.flickUpRight)
        flickSlotValueViews["right"]?.text = QuickFlickCatalog.titleFor(prefs.flickRight)
        flickSlotValueViews["down_right"]?.text = QuickFlickCatalog.titleFor(prefs.flickDownRight)
        flickSlotValueViews["down"]?.text = QuickFlickCatalog.titleFor(prefs.flickDown)
        flickSlotValueViews["down_left"]?.text = QuickFlickCatalog.titleFor(prefs.flickDownLeft)
    }

    private fun openFlickSlotPicker(slotKey: String, slotTitle: String) {
        val options = QuickFlickCatalog.ALL
        val labels = options.map { "${QuickFlickCatalog.titleFor(it.id)} — ${QuickFlickCatalog.descriptionFor(it.id)}" }.toTypedArray()
        val latest = prefsProvider()
        val currentId = when (slotKey) {
            "left" -> latest.flickLeft
            "up_left" -> latest.flickUpLeft
            "up" -> latest.flickUp
            "up_right" -> latest.flickUpRight
            "right" -> latest.flickRight
            "down_right" -> latest.flickDownRight
            "down" -> latest.flickDown
            "down_left" -> latest.flickDownLeft
            else -> QuickFlickCatalog.ACTION_NONE
        }
        val checkedIdx = options.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle(AppI18n.tf("flick.custom.pick_title", "選擇「{slot}」功能", "slot" to slotTitle))
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val picked = options[which].id
                onMutatePrefs { cur ->
                    when (slotKey) {
                        "left" -> cur.copy(flickLeft = picked)
                        "up_left" -> cur.copy(flickUpLeft = picked)
                        "up" -> cur.copy(flickUp = picked)
                        "up_right" -> cur.copy(flickUpRight = picked)
                        "right" -> cur.copy(flickRight = picked)
                        "down_right" -> cur.copy(flickDownRight = picked)
                        "down" -> cur.copy(flickDown = picked)
                        "down_left" -> cur.copy(flickDownLeft = picked)
                        else -> cur
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
            .show()
    }
}
