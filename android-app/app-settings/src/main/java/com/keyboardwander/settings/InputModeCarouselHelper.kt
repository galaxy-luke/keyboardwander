package com.keyboardwander.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette

/**
 * Horizontally swipeable visual keyboard mode introduction carousel.
 * Each card renders a crisp miniature Canvas keyboard diagram + concise highlight + [啟用]/[已啟用] button.
 */
object InputModeCarouselHelper {

    data class ModeCardSpec(
        val modeId: Int,
        val key: String,
        val title: String,
        val tag: String,
        val desc: String,
    )

    private val CARDS = listOf(
        ModeCardSpec(
            modeId = KeyboardWanderPrefs.ZH_MODE_DAQIAN_41,
            key = "daqian41",
            title = "標準大千 41 鍵注音",
            tag = "台灣標準",
            desc = "4×10 完整注音對齊格線，支援整句選字與首碼聲母簡拼。",
        ),
        ModeCardSpec(
            modeId = KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26,
            key = "eten26",
            title = "倚天 26 鍵注音",
            tag = "諧音大鍵",
            desc = "僅用 26 顆大鍵帽（B=ㄅ、P=ㄆ），手機單手極速防誤觸。",
        ),
        ModeCardSpec(
            modeId = KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26,
            key = "hsu26",
            title = "許氏 26 鍵注音",
            tag = "自然鍵位",
            desc = "自然輸入法經典 26 鍵，依指頻最佳化，雙手交替更流暢。",
        ),
        ModeCardSpec(
            modeId = KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4,
            key = "zy3x4",
            title = "注音 3×4 九宮格",
            tag = "單手大鍵",
            desc = "超大防誤觸鍵帽，左右滑動直選聲韻或連點快速輪換。",
        ),
        ModeCardSpec(
            modeId = KeyboardWanderPrefs.ZH_MODE_STROKE,
            key = "stroke",
            title = "五筆畫輸入法",
            tag = "免背讀音",
            desc = "一 丨 丿 丶 ┐ ＋ 通配鍵，不會注音或拼音也能輕鬆輸入。",
        ),
        ModeCardSpec(
            modeId = KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL,
            key = "py_full",
            title = "漢語全拼 26 鍵",
            tag = "純 MIT 詞庫",
            desc = "整句智能切分、聲母簡拼（tw→台灣）、中英混打與模糊音。",
        ),
        ModeCardSpec(
            modeId = KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE,
            key = "py_double",
            title = "雙拼 26 鍵",
            tag = "兩鍵極速",
            desc = "支援小鶴／自然碼／微軟／國標，鍵帽右下自動提示韻母。",
        ),
    )

    private fun cardTitle(spec: ModeCardSpec): String = when (spec.key) {
        "daqian41" -> AppI18n.t("modecard.daqian41.title", "標準大千 41 鍵注音")
        "eten26" -> AppI18n.t("modecard.eten26.title", "倚天 26 鍵注音")
        "hsu26" -> AppI18n.t("modecard.hsu26.title", "許氏 26 鍵注音")
        "zy3x4" -> AppI18n.t("modecard.zy3x4.title", "注音 3×4 九宮格")
        "stroke" -> AppI18n.t("modecard.stroke.title", "五筆畫輸入法")
        "py_full" -> AppI18n.t("modecard.py_full.title", "漢語全拼 26 鍵")
        else -> AppI18n.t("modecard.py_double.title", "雙拼 26 鍵")
    }

    private fun cardTag(spec: ModeCardSpec): String = when (spec.key) {
        "daqian41" -> AppI18n.t("modecard.daqian41.tag", "台灣標準")
        "eten26" -> AppI18n.t("modecard.eten26.tag", "諧音大鍵")
        "hsu26" -> AppI18n.t("modecard.hsu26.tag", "自然鍵位")
        "zy3x4" -> AppI18n.t("modecard.zy3x4.tag", "單手大鍵")
        "stroke" -> AppI18n.t("modecard.stroke.tag", "免背讀音")
        "py_full" -> AppI18n.t("modecard.py_full.tag", "純 MIT 詞庫")
        else -> AppI18n.t("modecard.py_double.tag", "兩鍵極速")
    }

    private fun cardDesc(spec: ModeCardSpec): String = when (spec.key) {
        "daqian41" -> AppI18n.t("modecard.daqian41.desc", "4×10 完整注音對齊格線，支援整句選字與首碼聲母簡拼。")
        "eten26" -> AppI18n.t("modecard.eten26.desc", "僅用 26 顆大鍵帽（B=ㄅ、P=ㄆ），手機單手極速防誤觸。")
        "hsu26" -> AppI18n.t("modecard.hsu26.desc", "自然輸入法經典 26 鍵，依指頻最佳化，雙手交替更流暢。")
        "zy3x4" -> AppI18n.t("modecard.zy3x4.desc", "超大防誤觸鍵帽，左右滑動直選聲韻或連點快速輪換。")
        "stroke" -> AppI18n.t("modecard.stroke.desc", "一 丨 丿 丶 ┐ ＋ 通配鍵，不會注音或拼音也能輕鬆輸入。")
        "py_full" -> AppI18n.t("modecard.py_full.desc", "整句智能切分、聲母簡拼（tw→台灣）、中英混打與模糊音。")
        else -> AppI18n.t("modecard.py_double.desc", "支援小鶴／自然碼／微軟／國標，鍵帽右下自動提示韻母。")
    }

    fun buildInto(
        context: Context,
        parent: LinearLayout,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        paletteProvider: () -> ImeThemePalette,
        prefsProvider: () -> KeyboardWanderPrefs,
        onModeEnabled: (Int) -> Unit,
    ): () -> Unit {
        fun dp(v: Float): Int =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

        val hintTv = TextView(context).apply {
            text = AppI18n.t("modecard.hint", "左右滑動瀏覽各輸入法配置，點選卡片下方 [啟用] 立即切換")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, dp(8f))
        }
        themeAppliers.add { p -> hintTv.setTextColor(p.appTextSecondary) }
        parent.addView(hintTv)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), dp(4f), dp(4f))
        }

        val cardRefs = ArrayList<Triple<Int, LinearLayout, TextView>>()
        val previewViews = ArrayList<MiniKeyboardDiagramView>()
        val titleViews = ArrayList<TextView>()
        val descViews = ArrayList<TextView>()
        val tagViews = ArrayList<TextView>()

        fun refreshCardStyles() {
            val p = paletteProvider()
            val curMode = prefsProvider().zhInputMode
            for ((modeId, card, btn) in cardRefs) {
                val active = (modeId == curMode)
                (card.background as? GradientDrawable)?.apply {
                    setColor(if (active) p.candPrimaryBg else p.appBg)
                    setStroke(if (active) dp(2f) else dp(1f), if (active) p.accentBg else p.appBorder)
                }
                btn.text = if (active) {
                    AppI18n.t("common.enabled", "已啟用")
                } else {
                    AppI18n.t("common.enable", "啟用")
                }
                btn.setTextColor(if (active) p.candPrimaryText else p.accentText)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(if (active) p.appSurface else p.accentBg)
                    setStroke(if (active) dp(1f) else 0, p.accentBg)
                }
            }
            previewViews.forEach { it.applyTheme(p) }
            titleViews.forEach { it.setTextColor(p.appTextPrimary) }
            descViews.forEach { it.setTextColor(p.appTextSecondary) }
            tagViews.forEach { tv ->
                tv.setTextColor(p.candPrimaryText)
                (tv.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
            }
        }

        for (spec in CARDS) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11f), dp(10f), dp(11f), dp(10f))
                background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat() }
                layoutParams = LinearLayout.LayoutParams(dp(218f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10f)
                }
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleTv = TextView(context).apply {
                text = cardTitle(spec)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            }
            val tagTv = TextView(context).apply {
                text = cardTag(spec)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            }
            titleViews.add(titleTv)
            tagViews.add(tagTv)
            topRow.addView(titleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            topRow.addView(tagTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            val diagram = MiniKeyboardDiagramView(context, spec.modeId).apply {
                applyTheme(paletteProvider())
            }
            previewViews.add(diagram)

            val descTv = TextView(context).apply {
                text = cardDesc(spec)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setLineSpacing(dp(1.5f).toFloat(), 1f)
                minLines = 2
                maxLines = 2
                setPadding(0, dp(6f), 0, dp(8f))
            }
            descViews.add(descTv)

            val actionBtn = TextView(context).apply {
                text = AppI18n.t("common.enable", "啟用")
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
                setOnClickListener {
                    onModeEnabled(spec.modeId)
                    refreshCardStyles()
                }
            }

            card.addView(topRow)
            card.addView(
                diagram,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(88f)).apply {
                    topMargin = dp(8f)
                },
            )
            card.addView(descTv)
            card.addView(actionBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            cardRefs.add(Triple(spec.modeId, card, actionBtn))
            row.addView(card)
        }

        val scroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        parent.addView(
            scroller,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        themeAppliers.add { refreshCardStyles() }
        refreshCardStyles()
        return ::refreshCardStyles
    }

    private class MiniKeyboardDiagramView(
        context: Context,
        private val modeId: Int,
    ) : View(context) {
        private val density = resources.displayMetrics.density
        private var palette: ImeThemePalette = com.keyboardwander.ipc.ThemeCatalog.resolve(com.keyboardwander.ipc.ThemeCatalog.SYSTEM_AUTO_ID, true)
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.RIGHT
        }
        private val rect = RectF()

        fun applyTheme(p: ImeThemePalette) {
            palette = p
            bgPaint.color = p.imeBg
            keyPaint.color = p.keyBg
            fnPaint.color = p.fnKeyBg
            accentPaint.color = p.accentBg
            borderPaint.color = p.appBorder
            borderPaint.strokeWidth = density
            textPaint.color = p.keyMainText
            subPaint.color = p.accentBg
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val outerR = 10f * density
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, outerR, outerR, bgPaint)
            canvas.drawRoundRect(rect, outerR, outerR, borderPaint)

            val pad = 5f * density
            val innerW = w - pad * 2f
            val innerH = h - pad * 2f
            val gap = 2.5f * density
            val keyR = 4f * density

            when (modeId) {
                KeyboardWanderPrefs.ZH_MODE_DAQIAN_41 -> drawGrid(
                    canvas, pad, pad, innerW, innerH, gap, keyR,
                    listOf(
                        listOf("ㄅ", "ㄉ", "ˇ", "ˋ", "ㄓ", "ˊ", "˙", "ㄚ", "ㄞ", "ㄢ"),
                        listOf("ㄆ", "ㄊ", "ㄍ", "ㄐ", "ㄔ", "ㄗ", "ㄧ", "ㄛ", "ㄟ", "ㄣ"),
                        listOf("ㄇ", "ㄋ", "ㄎ", "ㄑ", "ㄕ", "ㄘ", "ㄨ", "ㄜ", "ㄠ", "ㄤ"),
                        listOf("中", "123", "，", "空白 / 一聲", "。", "⌫", "↵"),
                    ),
                    null,
                )
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> drawGrid(
                    canvas, pad, pad, innerW, innerH, gap, keyR,
                    listOf(
                        listOf("ㄗ", "ㄘ", "ㄧ", "ㄜ", "ㄊ", "ㄔ", "ㄩ", "ㄞ", "ㄛ", "ㄆ"),
                        listOf("ㄚ", "ㄙ", "ㄉ", "ㄈ", "ㄓ", "ㄏ", "ㄖ", "ㄎ", "ㄌ"),
                        listOf("中排", "ㄠ", "ㄨ", "ㄕ", "ㄍ", "ㄅ", "ㄋ", "ㄇ", "⌫"),
                        listOf("中", "123", "，", "倚天 · 一聲", "。", "↵"),
                    ),
                    mapOf("ㄉ" to "˙", "ㄈ" to "ˊ", "ㄖ" to "ˇ", "ㄎ" to "ˋ", "ㄗ" to "ㄟ", "ㄆ" to "ㄡ"),
                )
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> drawGrid(
                    canvas, pad, pad, innerW, innerH, gap, keyR,
                    listOf(
                        listOf("q", "ㄠ", "ㄧ", "ㄖ", "ㄊ", "ㄚ", "ㄩ", "ㄞ", "ㄡ", "ㄆ"),
                        listOf("ㄘ", "ㄙ", "ㄉ", "ㄈ", "ㄍ", "ㄏ", "ㄐ", "ㄎ", "ㄌ"),
                        listOf("中排", "ㄗ", "ㄨ", "ㄒ", "ㄑ", "ㄅ", "ㄋ", "ㄇ", "⌫"),
                        listOf("中", "123", "，", "許氏 · 一聲", "。", "↵"),
                    ),
                    mapOf("ㄙ" to "˙", "ㄉ" to "ˊ", "ㄈ" to "ˇ", "ㄐ" to "ˋ", "ㄘ" to "ㄟ", "ㄌ" to "ㄦ"),
                )
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 -> drawGrid(
                    canvas, pad, pad, innerW, innerH, gap, keyR,
                    listOf(
                        listOf("ㄅㄆㄇㄈ", "ㄉㄊㄋㄌ", "ㄍㄎㄏ", "⌫"),
                        listOf("ㄐㄑㄒ", "ㄓㄔㄕㄖ", "ㄗㄘㄙ", "清空"),
                        listOf("ㄧㄨㄩ", "ㄚㄛㄜㄝ", "ㄞㄟㄠㄡ", "聲調"),
                        listOf("中/En", "123", "空白", "↵"),
                    ),
                    null,
                )
                KeyboardWanderPrefs.ZH_MODE_STROKE -> drawGrid(
                    canvas, pad, pad, innerW, innerH, gap, keyR,
                    listOf(
                        listOf("？", "一", "丨", "丿", "⌫"),
                        listOf("！", "丶", "┐", "通配", "清空"),
                        listOf("…", "分詞", "，", "；", "@"),
                        listOf("中", "123", "筆畫 · 空白", "。", "↵"),
                    ),
                    null,
                )
                KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL -> drawGrid(
                    canvas, pad, pad, innerW, innerH, gap, keyR,
                    listOf(
                        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
                        listOf("'", "z", "x", "c", "v", "b", "n", "m", "⌫"),
                        listOf("中", "123", "，", "漢語全拼", "。", "↵"),
                    ),
                    null,
                )
                else -> drawGrid(
                    canvas, pad, pad, innerW, innerH, gap, keyR,
                    listOf(
                        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
                        listOf("'", "z", "x", "c", "v", "b", "n", "m", "⌫"),
                        listOf("中", "123", "，", "小鶴雙拼", "。", "↵"),
                    ),
                    mapOf(
                        "q" to "iu", "w" to "ei", "r" to "uan", "u" to "sh", "i" to "ch",
                        "h" to "ang", "j" to "an", "k" to "ing", "v" to "zh", "c" to "ao",
                    ),
                )
            }
        }

        private fun drawGrid(
            canvas: Canvas,
            left: Float,
            top: Float,
            availW: Float,
            availH: Float,
            gap: Float,
            keyR: Float,
            rows: List<List<String>>,
            subs: Map<String, String>?,
        ) {
            val rowH = (availH - gap * (rows.size - 1)) / rows.size
            for (rIdx in rows.indices) {
                val row = rows[rIdx]
                val y0 = top + rIdx * (rowH + gap)
                val weights = row.map { lbl ->
                    when {
                        lbl.contains("空白") || lbl.contains("全拼") || lbl.contains("雙拼") || lbl.contains("一聲") -> 2.6f
                        lbl == "⌫" || lbl == "↵" || lbl == "清空" || lbl == "聲調" || lbl == "中排" -> 1.25f
                        else -> 1f
                    }
                }
                val sumW = weights.sum()
                val usableW = availW - gap * (row.size - 1)
                var x = left
                for (cIdx in row.indices) {
                    val lbl = row[cIdx]
                    val kw = usableW * (weights[cIdx] / sumW)
                    rect.set(x, y0, x + kw, y0 + rowH)
                    val isEnter = lbl == "↵"
                    val isFn = lbl == "⌫" || lbl == "123" || lbl == "中" || lbl == "中/En" || lbl == "清空" || lbl == "聲調" || lbl == "'"
                    val p = when {
                        isEnter -> accentPaint
                        isFn -> fnPaint
                        else -> keyPaint
                    }
                    canvas.drawRoundRect(rect, keyR, keyR, p)

                    val fontSp = when {
                        lbl.length >= 4 -> 6.8f
                        lbl.length >= 2 -> 7.6f
                        else -> 8.8f
                    }
                    textPaint.textSize = fontSp * density
                    textPaint.color = if (isEnter) palette.accentText else palette.keyMainText
                    val cy = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
                    canvas.drawText(lbl, rect.centerX(), cy, textPaint)

                    val sub = subs?.get(lbl)
                    if (sub != null) {
                        subPaint.textSize = 5.2f * density
                        canvas.drawText(sub, rect.right - 1.5f * density, rect.bottom - 1.5f * density, subPaint)
                    }
                    x += kw + gap
                }
            }
        }
    }
}
