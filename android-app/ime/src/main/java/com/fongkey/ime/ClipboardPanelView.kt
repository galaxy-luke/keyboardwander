package com.fongkey.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.fongkey.ipc.ImeThemePalette
import com.fongkey.ipc.ThemeCatalog

/**
 * Pure native Android View RAM-only clipboard panel (zero Compose, zero Emoji, full ImeThemePalette theming).
 * Tap item to paste; long-press item to delete; one-tap Clear All.
 */
class ClipboardPanelView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onPasteItem(text: String)
        fun onDeleteItem(id: Long)
        fun onClearAll()
        fun onClosePanel()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val clipIcon: VectorIconDrawable
    private val trashIcon: VectorIconDrawable
    private val closeIcon: VectorIconDrawable
    private val headerTitle: TextView
    private val clearBtn: TextView
    private val closeBtn: TextView
    private val listContainer: LinearLayout

    private var lastEntries: List<ArmoredClipboardManager.ClipEntry> = emptyList()
    private var lastTtlMinutes: Int = 15

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        setPadding(dp(8f), dp(6f), dp(8f), dp(6f))

        clipIcon = VectorIconDrawable(ImeIcon.CLIPBOARD, dp(15f), palette.accentBg, strokePx)
        trashIcon = VectorIconDrawable(ImeIcon.TRASH, dp(14f), palette.warnText, strokePx)
        closeIcon = VectorIconDrawable(ImeIcon.CLOSE, dp(14f), palette.keyMainText, strokePx)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        headerTitle = TextView(context).apply {
            text = "純記憶體剪貼簿（已過濾密碼/卡號）"
            setCompoundDrawables(clipIcon, null, null, null)
            compoundDrawablePadding = dp(6f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        clearBtn = makeHeaderBtn("清空", trashIcon) {
            listener?.onClearAll()
        }
        closeBtn = makeHeaderBtn("返回", closeIcon) {
            listener?.onClosePanel()
        }

        header.addView(headerTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(clearBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30f)).apply { marginEnd = dp(6f) })
        header.addView(closeBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30f)))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6f)
        })

        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        val scroll = ScrollView(context).apply {
            addView(listContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)

        val titleColor = if (newPalette.isDark) newPalette.candPrimaryText else newPalette.accentBg
        headerTitle.setTextColor(titleColor)
        clipIcon.setIconColor(titleColor)

        clearBtn.setTextColor(newPalette.warnText)
        trashIcon.setIconColor(newPalette.warnText)
        (clearBtn.background as? GradientDrawable)?.setColor(newPalette.warnBg)

        closeBtn.setTextColor(newPalette.keyMainText)
        closeIcon.setIconColor(newPalette.keyMainText)
        (closeBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        renderEntries(lastEntries, lastTtlMinutes)
    }

    fun renderEntries(entries: List<ArmoredClipboardManager.ClipEntry>, ttlMinutes: Int) {
        lastEntries = entries
        lastTtlMinutes = ttlMinutes
        headerTitle.text = "純記憶體剪貼簿（${ttlMinutes} 分鐘焚毀 · 已跳過密碼/卡號）"
        listContainer.removeAllViews()

        if (entries.isEmpty()) {
            val empty = TextView(context).apply {
                text = "目前無暫存項目。\n（所有複製文字僅存於 RAM，長按單筆可刪除）"
                gravity = Gravity.CENTER
                setTextColor(palette.keySubText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(12f), dp(28f), dp(12f), dp(28f))
            }
            listContainer.addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return
        }

        val now = SystemClock.elapsedRealtime()
        for (item in entries) {
            val remMin = (((item.expiresAtMs - now).coerceAtLeast(0L) + 59_999L) / 60_000L).toInt()
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                background = GradientDrawable().apply {
                    setColor(palette.keyBg)
                    cornerRadius = dp(8f).toFloat()
                    setStroke(dp(1f), palette.appBorder)
                }
                setOnClickListener { listener?.onPasteItem(item.text) }
                setOnLongClickListener {
                    listener?.onDeleteItem(item.id)
                    true
                }
            }

            val textTv = TextView(context).apply {
                text = item.text.replace('\n', ' ')
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(palette.keyMainText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            val ttlTv = TextView(context).apply {
                text = "${remMin}m"
                setTextColor(palette.keySubText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(8f), 0, 0, 0)
            }

            row.addView(textTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(ttlTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            listContainer.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6f)
                },
            )
        }
    }

    private fun makeHeaderBtn(text: String, icon: VectorIconDrawable, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            this.text = text
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(4f)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(2f), dp(9f), dp(2f))
            background = GradientDrawable().apply {
                cornerRadius = dp(7f).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }
}
