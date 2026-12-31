package com.keyboardwander.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * SwiftKey-inspired 2-column Armored Clipboard Panel (pure native Android View, zero Compose, zero Emoji).
 *
 * Privacy & UX design:
 *  - Pinned items: user-explicitly pinned, persisted with Android KeyStore AES-256-GCM hardware encryption.
 *  - Ephemeral items: RAM-only with live TTL auto-burn (passwords, credit cards, JWTs, API keys filtered).
 *  - 2-column card grid for high visibility; 1-tap paste, 1-tap Pin/Unpin, 1-tap Delete, filter tabs.
 */
class ClipboardPanelView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onPasteItem(text: String)
        fun onTogglePin(text: String, currentlyPinned: Boolean)
        fun onDeleteItem(entry: ArmoredClipboardManager.ClipEntry)
        fun onClearEphemeralAll()
        fun onManagePinnedInSettings()
        fun onClosePanel()
    }

    var listener: Listener? = null

    private enum class FilterTab { ALL, PINNED, RECENT }

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val backIcon: VectorIconDrawable
    private val clipIcon: VectorIconDrawable
    private val trashIcon: VectorIconDrawable
    private val settingsIcon: VectorIconDrawable

    private val backBtn: ImageView
    private val headerTitle: TextView
    private val clearBtn: TextView
    private val settingsBtn: ImageView
    private val filterRow: LinearLayout
    private val tabAllBtn: TextView
    private val tabPinnedBtn: TextView
    private val tabRecentBtn: TextView
    private val gridContainer: LinearLayout

    private var activeTab: FilterTab = FilterTab.ALL
    private var lastEntries: List<ArmoredClipboardManager.ClipEntry> = emptyList()
    private var lastTtlMinutes: Int = 15

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        setPadding(dp(8f), dp(6f), dp(8f), dp(6f))

        backIcon = VectorIconDrawable(ImeIcon.CHEVRON_LEFT, dp(18f), palette.keyMainText, strokePx)
        clipIcon = VectorIconDrawable(ImeIcon.CLIPBOARD, dp(15f), palette.accentBg, strokePx)
        trashIcon = VectorIconDrawable(ImeIcon.TRASH, dp(13.5f), palette.warnText, strokePx)
        settingsIcon = VectorIconDrawable(ImeIcon.SETTINGS, dp(16f), palette.keyMainText, strokePx)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        backBtn = ImageView(context).apply {
            setImageDrawable(backIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("clip.back_cd", "返回鍵盤")
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { listener?.onClosePanel() }
        }
        headerTitle = TextView(context).apply {
            text = AppI18n.t("clip.title", "裝甲剪貼簿")
            setCompoundDrawables(clipIcon, null, null, null)
            compoundDrawablePadding = dp(5f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8f), 0, dp(4f), 0)
        }
        clearBtn = TextView(context).apply {
            text = AppI18n.t("clip.btn_clear", "清空暫存")
            setCompoundDrawables(trashIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { listener?.onClearEphemeralAll() }
        }
        settingsBtn = ImageView(context).apply {
            setImageDrawable(settingsIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("clip.settings_cd", "管理釘選與剪貼簿設定")
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { listener?.onManagePinnedInSettings() }
        }

        header.addView(backBtn, LayoutParams(dp(32f), dp(30f)))
        header.addView(headerTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(clearBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30f)).apply { marginEnd = dp(5f) })
        header.addView(settingsBtn, LayoutParams(dp(32f), dp(30f)))
        addView(
            header,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        // Filter pills row: [全部] [已釘選] [暫存]
        filterRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabAllBtn = makeFilterPill(AppI18n.t("vault.ns.all", "全部")) { setTab(FilterTab.ALL) }
        tabPinnedBtn = makeFilterPill(AppI18n.t("clip.tab_pinned", "已釘選")) { setTab(FilterTab.PINNED) }
        tabRecentBtn = makeFilterPill(AppI18n.t("clip.tab_recent", "最近複製")) { setTab(FilterTab.RECENT) }
        filterRow.addView(tabAllBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(26f)).apply { marginEnd = dp(6f) })
        filterRow.addView(tabPinnedBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(26f)).apply { marginEnd = dp(6f) })
        filterRow.addView(tabRecentBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(26f)))
        addView(
            filterRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        gridContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            addView(gridContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        applyTheme(palette)
    }

    private fun setTab(tab: FilterTab) {
        if (activeTab == tab) return
        activeTab = tab
        styleFilterTabs()
        renderGrid()
    }

    private fun makeFilterPill(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(10f), 0, dp(10f), 0)
        background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        setOnClickListener { onClick() }
    }

    private fun styleFilterTabs() {
        val pinnedCount = lastEntries.count { it.isPinned }
        val recentCount = lastEntries.count { !it.isPinned }
        tabAllBtn.text = AppI18n.tf("clip.tab_all_count", "全部 ({count})", "count" to lastEntries.size)
        tabPinnedBtn.text = AppI18n.tf("clip.tab_pinned_count", "已釘選 ({count})", "count" to pinnedCount)
        tabRecentBtn.text = AppI18n.tf("clip.tab_recent_count", "暫存 ({count})", "count" to recentCount)

        fun style(btn: TextView, selected: Boolean) {
            btn.setTextColor(if (selected) palette.accentText else palette.keySubText)
            (btn.background as? GradientDrawable)?.setColor(
                if (selected) palette.accentBg else palette.fnKeyBg
            )
        }
        style(tabAllBtn, activeTab == FilterTab.ALL)
        style(tabPinnedBtn, activeTab == FilterTab.PINNED)
        style(tabRecentBtn, activeTab == FilterTab.RECENT)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)

        backIcon.setIconColor(newPalette.keyMainText)
        (backBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        val titleColor = if (newPalette.isDark) newPalette.candPrimaryText else newPalette.accentBg
        headerTitle.setTextColor(titleColor)
        clipIcon.setIconColor(titleColor)

        clearBtn.setTextColor(newPalette.warnText)
        trashIcon.setIconColor(newPalette.warnText)
        (clearBtn.background as? GradientDrawable)?.setColor(newPalette.warnBg)

        settingsIcon.setIconColor(newPalette.keyMainText)
        (settingsBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        styleFilterTabs()
        renderGrid()
    }

    fun renderEntries(entries: List<ArmoredClipboardManager.ClipEntry>, ttlMinutes: Int) {
        lastEntries = entries
        lastTtlMinutes = ttlMinutes
        headerTitle.text = AppI18n.tf("clip.title_ttl", "裝甲剪貼簿（暫存 {min}m 焚毀）", "min" to ttlMinutes)
        styleFilterTabs()
        renderGrid()
    }

    fun refreshLocalizedTexts() {
        backBtn.contentDescription = AppI18n.t("clip.back_cd", "返回鍵盤")
        clearBtn.text = AppI18n.t("clip.btn_clear", "清空暫存")
        settingsBtn.contentDescription = AppI18n.t("clip.settings_cd", "管理釘選與剪貼簿設定")
        headerTitle.text = AppI18n.tf("clip.title_ttl", "裝甲剪貼簿（暫存 {min}m 焚毀）", "min" to lastTtlMinutes)
        styleFilterTabs()
        renderGrid()
    }

    companion object {
        /**
         * Returns `(leftHeight, rightHeight)` for a 2-column WRAP_CONTENT row.
         * Never mix `MATCH_PARENT` with a `1px` placeholder on odd-count rows, or Android's
         * `LinearLayout` collapses the entire row height to `1px` and hides the lone card.
         */
        internal fun resolveRowCardHeights(hasRightCard: Boolean): Pair<Int, Int> =
            if (hasRightCard) {
                LayoutParams.MATCH_PARENT to LayoutParams.MATCH_PARENT
            } else {
                LayoutParams.WRAP_CONTENT to 0
            }
    }

    private fun renderGrid() {
        gridContainer.removeAllViews()
        val filtered = when (activeTab) {
            FilterTab.ALL -> lastEntries
            FilterTab.PINNED -> lastEntries.filter { it.isPinned }
            FilterTab.RECENT -> lastEntries.filter { !it.isPinned }
        }

        if (filtered.isEmpty()) {
            renderEmptyTipCards()
            return
        }

        val now = SystemClock.elapsedRealtime()
        val gap = dp(6f)
        var i = 0
        while (i < filtered.size) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
            }
            val left = filtered[i]
            val right = filtered.getOrNull(i + 1)
            val (leftHeight, rightHeight) = resolveRowCardHeights(hasRightCard = right != null)

            row.addView(
                makeClipCard(left, now),
                LayoutParams(0, leftHeight, 1f).apply {
                    marginEnd = gap / 2
                },
            )
            if (right != null) {
                row.addView(
                    makeClipCard(right, now),
                    LayoutParams(0, rightHeight, 1f).apply {
                        marginStart = gap / 2
                    },
                )
            } else {
                row.addView(
                    View(context),
                    LayoutParams(0, rightHeight, 1f).apply { marginStart = gap / 2 },
                )
            }

            gridContainer.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = gap
                },
            )
            i += 2
        }
    }

    private fun makeClipCard(item: ArmoredClipboardManager.ClipEntry, nowMs: Long): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(9f), dp(7f), dp(8f), dp(8f))
            background = GradientDrawable().apply {
                setColor(if (item.isPinned) palette.candPrimaryBg else palette.keyBg)
                cornerRadius = dp(10f).toFloat()
                setStroke(
                    dp(1f),
                    if (item.isPinned) palette.accentBg else palette.appBorder,
                )
            }
            setOnClickListener { listener?.onPasteItem(item.text) }
        }

        // Top metadata & action bar inside card: [status badge] ... [Pin] [×]
        val topMeta = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val metaTv = TextView(context).apply {
            if (item.isPinned) {
                text = AppI18n.t("clip.badge_pinned", "已釘選 · AES加密")
                setTextColor(palette.candPrimaryText)
            } else {
                val remMin = (((item.expiresAtMs - nowMs).coerceAtLeast(0L) + 59_999L) / 60_000L).toInt()
                text = AppI18n.tf("clip.badge_temp", "暫存 {min}m", "min" to remMin)
                setTextColor(palette.keySubText)
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        val pinIcon = VectorIconDrawable(
            ImeIcon.PIN,
            dp(13f),
            if (item.isPinned) palette.accentBg else palette.keySubText,
            strokePx,
        )
        val pinBtn = ImageView(context).apply {
            setImageDrawable(pinIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = if (item.isPinned) {
                AppI18n.t("clip.unpin_cd", "取消釘選")
            } else {
                AppI18n.t("clip.pin_cd", "釘選常駐")
            }
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
            setOnClickListener { listener?.onTogglePin(item.text, item.isPinned) }
        }

        val delIcon = VectorIconDrawable(ImeIcon.CLOSE, dp(12f), palette.keySubText, strokePx)
        val delBtn = ImageView(context).apply {
            setImageDrawable(delIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("clip.delete_cd", "刪除此則")
            setPadding(dp(4f), dp(2f), dp(2f), dp(2f))
            setOnClickListener { listener?.onDeleteItem(item) }
        }

        topMeta.addView(metaTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        topMeta.addView(pinBtn, LayoutParams(dp(32f), dp(32f)).apply { marginEnd = dp(4f) })
        topMeta.addView(delBtn, LayoutParams(dp(32f), dp(32f)))
        card.addView(
            topMeta,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4f)
            },
        )

        val bodyTv = TextView(context).apply {
            text = item.text.replace('\n', ' ')
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(if (item.isPinned) palette.candPrimaryText else palette.keyMainText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(1.5f).toFloat(), 1.0f)
        }
        card.addView(bodyTv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun renderEmptyTipCards() {
        val gap = dp(6f)
        val banner = TextView(context).apply {
            text = AppI18n.t("clip.tip_banner", "教學卡片（目前無剪貼簿內容，非實際紀錄）")
            setTextColor(palette.keyMainText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2f), 0, dp(2f), dp(5f))
        }
        gridContainer.addView(banner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        fun makeTipCard(tag: String, body: String): LinearLayout = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
            background = GradientDrawable().apply {
                setColor(palette.fnKeyBg)
                cornerRadius = dp(10f).toFloat()
                setStroke(dp(1f), palette.appBorder, dp(5f).toFloat(), dp(3f).toFloat())
            }
            addView(
                TextView(context).apply {
                    text = AppI18n.tf("clip.tip_prefix", "教學卡片 · {tag}", "tag" to tag)
                    setTextColor(palette.candPrimaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.DEFAULT_BOLD
                }
            )
            addView(
                TextView(context).apply {
                    text = body
                    setTextColor(palette.keyMainText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, dp(3f), 0, 0)
                }
            )
        }

        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(
                makeTipCard(
                    AppI18n.t("clip.tip1_tag", "純記憶體防洩漏"),
                    AppI18n.tf("clip.tip1_body", "複製文字自動顯示於此，自動過濾密碼／卡號，{min} 分鐘後自動焚毀。", "min" to lastTtlMinutes),
                ),
                LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = gap / 2 },
            )
            addView(
                makeTipCard(
                    AppI18n.t("clip.tip2_tag", "硬體加密釘選"),
                    AppI18n.t("clip.tip2_body", "點擊卡片釘選圖示（或按右上角齒輪新增）可透過 KeyStore AES-256-GCM 永久保存。"),
                ),
                LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginStart = gap / 2 },
            )
        }
        gridContainer.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
}
