package com.keyboardwander.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * 100% Offline Pure Unicode Emoji & Kaomoji Picker Panel (Stage 1B).
 *
 * Privacy & Design guarantees:
 *  - ZERO online GIF/Tenor/Giphy search, ZERO network permissions or endpoints.
 *  - ZERO Emoji characters used as UI chrome icons (category tabs use clean Traditional Chinese labels).
 *  - Matches active Keyboard-Wander theme palette cleanly across all 22 themes.
 */
class EmojiKaomojiPanelView(context: Context) : LinearLayout(context) {

    data class Category(
        val id: String,
        val label: String,
        val isKaomoji: Boolean,
        val items: List<String>,
    )

    var onInsertText: ((String) -> Unit)? = null
    var onBackspace: (() -> Unit)? = null
    var onClosePanel: (() -> Unit)? = null

    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, true)
    private var activeCategoryIndex: Int = 1 // Default to Smileys; switches to Recent if populated
    private var recentItems: MutableList<String> = mutableListOf()

    private val tabViews = ArrayList<TextView>()
    private val tabRow: LinearLayout
    private val scrollView: ScrollView
    private val gridContainer: GridLayout
    private val footerBar: LinearLayout
    private val backToKeyboardBtn: TextView
    private val hintLabel: TextView
    private val deleteBtn: TextView

    private val repeatDeleteRunnable = object : Runnable {
        override fun run() {
            onBackspace?.invoke()
            postDelayed(this, 65L)
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private val staticCategories: List<Category> = listOf(
        Category(
            id = "recent",
            label = "常用",
            isKaomoji = false,
            items = emptyList(),
        ),
        Category(
            id = "smileys",
            label = "表情",
            isKaomoji = false,
            items = listOf(
                "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂",
                "🙂", "🙃", "😉", "😊", "😇", "🥰", "😍", "🤩",
                "😘", "😗", "😋", "😛", "😜", "🤪", "😝", "🤑",
                "🤗", "🤭", "🤫", "🤔", "🫡", "🤐", "🤨", "😐",
                "😑", "😶", "😏", "😒", "🙄", "😬", "😮‍💨", "😌",
                "😔", "😪", "🤤", "😴", "😷", "🤒", "🤕", "🤢",
                "🤮", "🤧", "🥵", "🥶", "🥴", "😵", "🤯", "🤠",
                "🥳", "🥸", "😎", "🤓", "🧐", "😕", "😟", "🙁",
                "😮", "😯", "😲", "😳", "🥺", "🥹", "😦", "😨",
                "😰", "😥", "😢", "😭", "😱", "😖", "😣", "😞",
                "😓", "😩", "😫", "🥱", "😤", "😡", "😠", "🤬",
            ),
        ),
        Category(
            id = "gestures",
            label = "手勢",
            isKaomoji = false,
            items = listOf(
                "👍", "👎", "👏", "🙌", "🫶", "🤝", "🙏", "✌️",
                "🤞", "🤟", "🤘", "👌", "🤌", "🤏", "👈", "👉",
                "👆", "👇", "☝️", "✋", "🤚", "🖐️", "🖖", "👋",
                "🤙", "💪", "✍️", "🤳", "💅", "👀", "🧠", "🫀",
                "🙋", "🙆", "🙅", "🤷", "🤦", "🙇", "🏃", "🚶",
            ),
        ),
        Category(
            id = "nature",
            label = "自然",
            isKaomoji = false,
            items = listOf(
                "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼",
                "🐨", "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🐔",
                "🐧", "🐦", "🐤", "🦆", "🦉", "🐝", "🦋", "🐢",
                "🌸", "🌷", "🌹", "🌺", "🌻", "🌼", "🍀", "🌿",
                "☀️", "🌤️", "⛅", "🌧️", "⛈️", "🌈", "⭐", "🌙",
                "🔥", "💧", "❄️", "⚡", "🌊", "🌍", "🏔️", "🏝️",
            ),
        ),
        Category(
            id = "food",
            label = "食物",
            isKaomoji = false,
            items = listOf(
                "🧋", "☕", "🍵", "🍺", "🍻", "🥂", "🍷", "🥤",
                "🍚", "🍜", "🍝", "🍣", "🍤", "🥟", "🍱", "🍛",
                "🍔", "🍟", "🍕", "🌭", "🥪", "🌮", "🍗", "🍖",
                "🍰", "🎂", "🧁", "🍩", "🍪", "🍫", "🍬", "🍦",
                "🍎", "🍊", "🍋", "🍌", "🍉", "🍇", "🍓", "🍑",
                "🥭", "🍍", "🥑", "🍅", "🌽", "🥕", "🍳", "🥐",
            ),
        ),
        Category(
            id = "objects",
            label = "物件",
            isKaomoji = false,
            items = listOf(
                "🎉", "🎊", "🎈", "🎁", "🏆", "🥇", "🎯", "🎮",
                "🎵", "🎶", "🎧", "🎤", "🎬", "📷", "📱", "💻",
                "⌨️", "🖥️", "🔋", "💡", "🔦", "📚", "📝", "✏️",
                "📌", "📎", "📅", "⏰", "🔒", "🔑", "🛡️", "🔧",
                "✈️", "🚗", "🚄", "🚇", "🚲", "🏠", "🏢", "🏥",
            ),
        ),
        Category(
            id = "symbols",
            label = "符號",
            isKaomoji = false,
            items = listOf(
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍",
                "🩷", "🩵", "💔", "❤️‍🔥", "💕", "💖", "💗", "💘",
                "✨", "💫", "💥", "💢", "💦", "💨", "💤", "💯",
                "✅", "❌", "⭕", "❗", "❓", "⚠️", "🚫", "♻️",
                "➕", "➖", "✖️", "➗", "➡️", "⬅️", "⬆️", "⬇️",
                "🔄", "🔝", "🆕", "🆓", "🆗", "🆘", "🔴", "🟢",
            ),
        ),
        Category(
            id = "kaomoji",
            label = "顏文字",
            isKaomoji = true,
            items = listOf(
                "(｡•̀ᴗ-)✧", "ヽ(✿ﾟ▽ﾟ)ノ", "(*¯︶¯*)", "(≧▽≦)",
                "(๑•̀ㅂ•́)و✧", "(づ｡◕‿‿◕｡)づ", "(*´∀`)~♥", "(｡･ω･｡)ﾉ♡",
                "(´･ω･`)", "( ´•̥̥̥ω•̥̥̥` )", "(╯°□°）╯︵ ┻━┻", "┬─┬ノ( º _ ºノ)",
                "¯\\_(ツ)_/¯", "( ˘•ω•˘ )", "( ﾟдﾟ)", "(⊙_⊙)？",
                "(눈_눈)", "(¬_¬)", "(°ロ°) !", "(つд⊂)",
                "QAQ", "Orz", "UwU", "OwO",
                "(*ﾟ∀ﾟ*)", "٩(ˊᗜˋ*)و", "(｡ì _ í｡)", "ヾ(●゜▽゜●)♡",
                "(´▽`ʃ♡ƪ)", "∠( ᐛ 」∠)＿", "(๑´ㅂ`๑)", "(ง •̀_•́)ง",
                "(((*°▽°*)八(*°▽°*)))", "(´-ω-`)", "(;´༎ຶД༎ຶ`)", "Σ(°△°|||)",
            ),
        ),
    )

    init {
        orientation = VERTICAL
        setPadding(dp(6f), dp(4f), dp(6f), dp(4f))

        // Category tab strip (horizontal scroll, crisp text chips)
        val tabScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        tabRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(2f), dp(2f), dp(4f))
        }
        staticCategories.forEachIndexed { idx, cat ->
            val tab = TextView(context).apply {
                text = localizedCategoryLabel(cat.id)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                setOnClickListener {
                    selectCategory(idx)
                }
            }
            tabViews.add(tab)
            tabRow.addView(
                tab,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(5f)
                },
            )
        }
        tabScroll.addView(tabRow)
        addView(tabScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Scrollable grid area
        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        gridContainer = GridLayout(context).apply {
            columnCount = 8
            setPadding(dp(2f), dp(2f), dp(2f), dp(4f))
        }
        scrollView.addView(gridContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Bottom control bar: [鍵盤]  <offline hint>  [刪除]
        footerBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(4f), dp(2f), dp(2f))
        }
        backToKeyboardBtn = TextView(context).apply {
            text = AppI18n.t("emoji.back_keyboard", "返回鍵盤")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { onClosePanel?.invoke() }
        }
        hintLabel = TextView(context).apply {
            text = AppI18n.t("emoji.offline_hint", "100% 離線純 Unicode")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        deleteBtn = TextView(context).apply {
            text = "⌫"
            contentDescription = AppI18n.t("hw.pad.backspace_cd", "退格")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18f), dp(5f), dp(18f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { onBackspace?.invoke() }
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        onBackspace?.invoke()
                        removeCallbacks(repeatDeleteRunnable)
                        postDelayed(repeatDeleteRunnable, 360L)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        removeCallbacks(repeatDeleteRunnable)
                        v.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        removeCallbacks(repeatDeleteRunnable)
                        true
                    }
                    else -> false
                }
            }
        }
        footerBar.addView(backToKeyboardBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        footerBar.addView(hintLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        footerBar.addView(deleteBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(footerBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        applyTheme(palette)
        selectCategory(1)
    }

    fun setRecentEmojis(items: List<String>) {
        recentItems.clear()
        recentItems.addAll(items.filter { it.isNotBlank() }.distinct().take(32))
        if (activeCategoryIndex == 0) {
            renderActiveCategory()
        }
    }

    fun openPanel(preferredHeightPx: Int) {
        layoutParams = (layoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, preferredHeightPx)).apply {
            height = preferredHeightPx.coerceAtLeast(dp(220f))
        }
        if (recentItems.isNotEmpty() && activeCategoryIndex == 1) {
            // Keep Smileys as initial tab unless user selects Recent; refresh grid cleanly
        }
        renderActiveCategory()
    }

    fun applyTheme(p: ImeThemePalette) {
        palette = p
        setBackgroundColor(p.imeBg)
        styleTabs()
        backToKeyboardBtn.setTextColor(p.accentText)
        (backToKeyboardBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        hintLabel.setTextColor(p.keySubText)
        deleteBtn.setTextColor(p.keyMainText)
        (deleteBtn.background as? GradientDrawable)?.setColor(p.fnKeyBg)
        renderActiveCategory()
    }

    private fun selectCategory(index: Int) {
        activeCategoryIndex = index.coerceIn(0, staticCategories.lastIndex)
        styleTabs()
        renderActiveCategory()
        scrollView.scrollTo(0, 0)
    }

    fun refreshLocalizedTexts() {
        tabViews.forEachIndexed { idx, tv ->
            val cat = staticCategories[idx]
            tv.text = localizedCategoryLabel(cat.id)
        }
        backToKeyboardBtn.text = AppI18n.t("emoji.back_keyboard", "返回鍵盤")
        hintLabel.text = AppI18n.t("emoji.offline_hint", "100% 離線純 Unicode")
        deleteBtn.contentDescription = AppI18n.t("hw.pad.backspace_cd", "退格")
        if (staticCategories[activeCategoryIndex].id == "recent" && recentItems.isEmpty()) {
            renderActiveCategory()
        }
    }

    fun cancelBackspaceRepeat() {
        deleteBtn.removeCallbacks(repeatDeleteRunnable)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            cancelBackspaceRepeat()
        }
    }

    private fun localizedCategoryLabel(id: String): String = when (id) {
        "recent" -> AppI18n.t("emoji.cat.recent", "常用")
        "smileys" -> AppI18n.t("emoji.cat.smileys", "表情")
        "gestures" -> AppI18n.t("emoji.cat.gestures", "手勢")
        "nature" -> AppI18n.t("emoji.cat.nature", "自然")
        "food" -> AppI18n.t("emoji.cat.food", "食物")
        "objects" -> AppI18n.t("emoji.cat.objects", "物件")
        "symbols" -> AppI18n.t("emoji.cat.symbols", "符號")
        else -> AppI18n.t("emoji.cat.kaomoji", "顏文字")
    }

    private fun styleTabs() {
        val p = palette
        tabViews.forEachIndexed { idx, tv ->
            val active = idx == activeCategoryIndex
            tv.setTextColor(if (active) p.accentText else p.keyMainText)
            (tv.background as? GradientDrawable)?.apply {
                setColor(if (active) p.accentBg else p.fnKeyBg)
            }
        }
    }

    private fun renderActiveCategory() {
        val cat = staticCategories[activeCategoryIndex]
        val items = if (cat.id == "recent") recentItems else cat.items
        val isKaomoji = cat.isKaomoji

        gridContainer.removeAllViews()
        gridContainer.columnCount = if (isKaomoji) 3 else 8

        if (items.isEmpty()) {
            gridContainer.columnCount = 1
            val emptyTv = TextView(context).apply {
                text = AppI18n.t("emoji.empty_recent", "尚無最近使用的表情符號（點選其他分類即可自動記憶）")
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(palette.keySubText)
                setPadding(dp(12f), dp(36f), dp(12f), dp(36f))
            }
            gridContainer.addView(
                emptyTv,
                GridLayout.LayoutParams().apply {
                    width = GridLayout.LayoutParams.MATCH_PARENT
                },
            )
            return
        }

        val cellPadV = if (isKaomoji) dp(9f) else dp(7f)
        val cellPadH = if (isKaomoji) dp(4f) else dp(2f)
        val marginPx = if (isKaomoji) dp(3f) else dp(1f)
        val textSp = if (isKaomoji) 12.5f else 22f

        for (item in items) {
            val cell = TextView(context).apply {
                text = item
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                setTextColor(palette.keyMainText)
                setPadding(cellPadH, cellPadV, cellPadH, cellPadV)
                if (isKaomoji) {
                    background = GradientDrawable().apply {
                        setColor(palette.keyBg)
                        cornerRadius = dp(7f).toFloat()
                    }
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val outValue = TypedValue()
                        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                        setBackgroundResource(outValue.resourceId)
                    }
                }
                setOnClickListener {
                    onInsertText?.invoke(item)
                }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(marginPx, marginPx, marginPx, marginPx)
            }
            gridContainer.addView(cell, lp)
        }
    }

    override fun onDetachedFromWindow() {
        cancelBackspaceRepeat()
        removeCallbacks(repeatDeleteRunnable)
        super.onDetachedFromWindow()
    }
}
