package com.keyboardwander.settings

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.ipc.ThemeCategory

/**
 * Modular 22-Theme Live Gallery section for Advanced Settings (Category: `theme`).
 * Holds an isolated [themeAppliers] list (never mutated during render) and dispatches
 * all preference changes as deltas via [onMutatePrefs].
 */
class ThemeGallerySection(
    private val context: Context,
    initialPalette: ImeThemePalette,
    initialPrefs: KeyboardWanderPrefs,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    private val onPaletteSelected: (ImeThemePalette) -> Unit = {},
) {
    private val themeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private var activePalette: ImeThemePalette = initialPalette
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs
    private var selectedCategory: ThemeCategory? = null

    private lateinit var followSystemSwitch: KeyboardWanderToggleSwitch
    private lateinit var activeThemeBadge: TextView
    private lateinit var categoryPillsRow: LinearLayout
    private lateinit var themeGridContainer: LinearLayout

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(context, v)

    private fun isSystemDarkMode(): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun buildInto(parent: LinearLayout) {
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(8f))
        }
        val title = AdvancedSectionUi.makeSectionTitle(
            context = context,
            title = AppI18n.t("theme.gallery.title", "主題色系（26 款即時換膚）"),
            icon = SettingsIcon.PALETTE,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
            anchorTag = "主題色系（26 款即時換膚）",
        )
        activeThemeBadge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        themeAppliers.add { p ->
            updateBadgeText(p)
            activeThemeBadge.setTextColor(p.candPrimaryText)
            (activeThemeBadge.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
        }
        headerRow.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(
            activeThemeBadge,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        parent.addView(headerRow)

        followSystemSwitch = AdvancedSectionUi.addHairlineSwitchRow(
            context = context,
            parent = parent,
            title = AppI18n.t("theme.gallery.follow_sys_title", "跟隨系統深淺模式自動切換"),
            subtitle = AppI18n.t("theme.gallery.follow_sys_sub", "淺色預設「海鹽薄荷」、深色預設「深海靜青」"),
            initial = currentPrefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID,
            themeAppliers = themeAppliers,
            anchorTag = "跟隨系統深淺模式自動切換",
        ) { on ->
            val targetId = if (on) ThemeCatalog.SYSTEM_AUTO_ID else activePalette.id
            selectThemeId(targetId, updateSwitch = false)
        }

        categoryPillsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(10f))
        }
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryPillsRow)
        }
        parent.addView(
            catScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )

        themeGridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        parent.addView(
            themeGridContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            },
        )

        rebuildCategoryPills()
        rebuildThemeGrid()
        applyPalette(activePalette)
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        if (::followSystemSwitch.isInitialized) {
            val shouldBeAuto = prefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID
            if (followSystemSwitch.isChecked != shouldBeAuto) {
                followSystemSwitch.isChecked = shouldBeAuto
            }
        }
        if (::activeThemeBadge.isInitialized) {
            updateBadgeText(activePalette)
        }
        if (::themeGridContainer.isInitialized) {
            rebuildThemeGrid()
        }
    }

    fun applyPalette(palette: ImeThemePalette) {
        activePalette = palette
        for (applier in themeAppliers) {
            applier(palette)
        }
        if (::categoryPillsRow.isInitialized) {
            rebuildCategoryPills()
        }
        if (::themeGridContainer.isInitialized) {
            rebuildThemeGrid()
        }
    }

    private fun updateBadgeText(p: ImeThemePalette) {
        if (!::activeThemeBadge.isInitialized) return
        activeThemeBadge.text = if (currentPrefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID) {
            AppI18n.tf("theme.gallery.badge_follow", "跟隨系統 · {name}", "name" to ThemeCatalog.localizedName(p))
        } else {
            ThemeCatalog.localizedName(p)
        }
    }

    private fun rebuildCategoryPills() {
        categoryPillsRow.removeAllViews()
        val totalCount = ThemeCatalog.all.size
        val categories: List<Pair<ThemeCategory?, String>> = buildList {
            add(null to AppI18n.tf("theme.gallery.all_count", "全部 ({count})", "count" to totalCount))
            ThemeCategory.entries.forEach { add(it to ThemeCatalog.localizedCategoryName(it)) }
        }
        categories.forEach { (cat, label) ->
            val selected = (cat == selectedCategory)
            val pill = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (selected) activePalette.accentText else activePalette.appTextSecondary)
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(if (selected) activePalette.accentBg else activePalette.appSurface)
                    if (!selected) setStroke(dp(1f), activePalette.appBorder)
                }
                setOnClickListener {
                    selectedCategory = cat
                    rebuildCategoryPills()
                    rebuildThemeGrid()
                }
            }
            categoryPillsRow.addView(
                pill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(7f)
                },
            )
        }
    }

    private fun rebuildThemeGrid() {
        themeGridContainer.removeAllViews()
        val themes = ThemeCatalog.byCategory(selectedCategory)
        val gap = dp(8f)
        var idx = 0
        while (idx < themes.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val leftTheme = themes[idx]
            val rightTheme = themes.getOrNull(idx + 1)
            row.addView(
                makeThemeCard(leftTheme),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = gap / 2
                },
            )
            if (rightTheme != null) {
                row.addView(
                    makeThemeCard(rightTheme),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = gap / 2
                    },
                )
            } else {
                row.addView(
                    View(context),
                    LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = gap / 2 },
                )
            }
            themeGridContainer.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = gap
                },
            )
            idx += 2
        }
    }

    private fun makeThemeCard(theme: ImeThemePalette): LinearLayout {
        val isSelected = (activePalette.id == theme.id)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(activePalette.appSurface)
                setStroke(
                    if (isSelected) dp(2f) else dp(1f),
                    if (isSelected) activePalette.accentBg else activePalette.appBorder,
                )
            }
            setOnClickListener {
                selectThemeId(theme.id, updateSwitch = true)
            }
        }

        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8f))
        }
        val swatches = intArrayOf(theme.imeBg, theme.keyBg, theme.accentBg, theme.keyMainText)
        swatches.forEachIndexed { sIdx, colorInt ->
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(6f).toFloat()
                    setColor(colorInt)
                    setStroke(dp(1f), Color.argb(38, 128, 128, 128))
                }
            }
            swatchRow.addView(
                dot,
                LinearLayout.LayoutParams(0, dp(20f), 1f).apply {
                    if (sIdx < swatches.lastIndex) marginEnd = dp(4f)
                },
            )
        }

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val nameTv = TextView(context).apply {
            text = ThemeCatalog.localizedName(theme)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(activePalette.appTextPrimary)
            maxLines = 1
        }
        val modeTag = TextView(context).apply {
            text = if (theme.isDark) AppI18n.t("theme.gallery.dark_tag", "深") else AppI18n.t("theme.gallery.light_tag", "淺")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (isSelected) activePalette.candPrimaryText else activePalette.appTextSecondary)
            setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
            background = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(if (isSelected) activePalette.candPrimaryBg else activePalette.appBg)
            }
        }
        footerRow.addView(nameTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        footerRow.addView(modeTag, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        card.addView(swatchRow)
        card.addView(footerRow)
        return card
    }

    private fun selectThemeId(newThemeId: String, updateSwitch: Boolean) {
        val resolved = ThemeCatalog.resolve(newThemeId, isSystemDarkMode())
        activePalette = resolved
        currentPrefs = currentPrefs.copy(themeId = newThemeId)
        if (updateSwitch && ::followSystemSwitch.isInitialized) {
            val shouldBeAuto = (newThemeId == ThemeCatalog.SYSTEM_AUTO_ID)
            if (followSystemSwitch.isChecked != shouldBeAuto) {
                followSystemSwitch.isChecked = shouldBeAuto
            }
        }
        onMutatePrefs { it.copy(themeId = newThemeId) }
        onPaletteSelected(resolved)
        applyPalette(resolved)
    }
}
