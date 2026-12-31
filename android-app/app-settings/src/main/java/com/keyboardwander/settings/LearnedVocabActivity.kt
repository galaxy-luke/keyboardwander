package com.keyboardwander.settings

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.EncryptedUserDb
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Pure pagination math for the horizontal 20-items/page learned-vocabulary viewer.
 * Default initial window represents 200 items = 20 items x 10 pages; remaining items
 * seamlessly extend rightward page-by-page (page 11, 12, ...).
 */
internal object VocabPagination {
    const val PAGE_SIZE = 20
    const val DEFAULT_WINDOW_PAGES = 10
    const val DEFAULT_WINDOW_ITEMS = PAGE_SIZE * DEFAULT_WINDOW_PAGES // 200

    data class PageInfo(
        val pageIndex: Int,      // 0-based
        val totalPages: Int,     // >= 1
        val totalItems: Int,     // >= 0
        val startRank: Int,      // 1-based inclusive (0 when empty)
        val endRank: Int,        // 1-based inclusive (0 when empty)
        val offset: Int,         // 0-based DB offset
        val limit: Int,          // PAGE_SIZE
        val isBeyondDefault200: Boolean,
    )

    fun totalPagesFor(totalItems: Int): Int {
        if (totalItems <= 0) return 1
        return (totalItems + PAGE_SIZE - 1) / PAGE_SIZE
    }

    fun clampPage(requestedPage: Int, totalItems: Int): Int {
        val pages = totalPagesFor(totalItems)
        return requestedPage.coerceIn(0, pages - 1)
    }

    fun pageInfo(pageIndex: Int, totalItems: Int): PageInfo {
        val safeTotal = totalItems.coerceAtLeast(0)
        val pages = totalPagesFor(safeTotal)
        val clamped = pageIndex.coerceIn(0, pages - 1)
        val offset = clamped * PAGE_SIZE
        val startRank = if (safeTotal == 0) 0 else offset + 1
        val endRank = if (safeTotal == 0) 0 else minOf(safeTotal, offset + PAGE_SIZE)
        return PageInfo(
            pageIndex = clamped,
            totalPages = pages,
            totalItems = safeTotal,
            startRank = startRank,
            endRank = endRank,
            offset = offset,
            limit = PAGE_SIZE,
            isBeyondDefault200 = clamped >= DEFAULT_WINDOW_PAGES,
        )
    }

    fun formatPageSummary(info: PageInfo): String {
        if (info.totalItems == 0) return AppI18n.t("vocab.summary_empty", "共 0 筆已學詞彙")
        val range = AppI18n.tf(
            "vocab.summary_range",
            "第 {page} / {pages} 頁 · 第 {start}–{end} 筆（共 {total} 筆）",
            "page" to (info.pageIndex + 1),
            "pages" to info.totalPages,
            "start" to info.startRank,
            "end" to info.endRank,
            "total" to info.totalItems,
        )
        return when {
            info.totalItems <= DEFAULT_WINDOW_ITEMS -> AppI18n.tf("vocab.summary_swipe", "{range} · 左右滑動換頁", "range" to range)
            !info.isBeyondDefault200 -> AppI18n.tf("vocab.summary_first200", "{range} · 前 200 筆（20×10 頁），第 11 頁起向右滑動", "range" to range)
            else -> AppI18n.tf("vocab.summary_ext", "{range} · 剩餘延伸頁（每頁 20 筆）", "range" to range)
        }
    }
}

/**
 * Full-screen FLAG_SECURE independent activity for inspecting ALL learned vocabulary entries
 * inside the SQLCipher CE vault using horizontal swipeable pages of 20 items/page
 * (20 x 10 = 200 items across pages 1..10, remaining items extending right from page 11+).
 *
 * Pure native Android SDK Views (zero RecyclerView/ViewPager2/Compose bloat) with lazy
 * page inflation (current +/- 1 pages materialized) for smooth 60fps swiping even at 6,000+ rows.
 */
class LearnedVocabActivity : Activity() {

    companion object {
        const val EXTRA_NS_FILTER = "extra_ns_filter"
        const val EXTRA_SEARCH_QUERY = "extra_search_query"
    }

    private val dbExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r -> Thread(r, "fk-vocab-pager").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
        ThreadPoolExecutor.DiscardPolicy(),
    )

    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)
    private var selectedNs: String = "all"
    private var currentQuery: String = ""
    private var totalItems: Int = 0
    private var totalPages: Int = 1
    private var currentPage: Int = 0
    private var dataEpoch: Int = 0

    private lateinit var rootLayout: LinearLayout
    private lateinit var subtitleTv: TextView
    private lateinit var pageSummaryTv: TextView
    private lateinit var searchEt: EditText
    private lateinit var pagerScroll: HorizontalSnapPagerView
    private lateinit var pagerTrack: LinearLayout
    private lateinit var prevBtn: TextView
    private lateinit var nextBtn: TextView
    private lateinit var pageStripScroll: HorizontalScrollView
    private lateinit var pageStripRow: LinearLayout

    private val nsChipViews = ArrayList<Pair<String, TextView>>()
    private val pageContainers = ArrayList<FrameLayout>()
    private val pageCache = LinkedHashMap<Int, List<EncryptedUserDb.BoostEntry>>()
    private val loadingPages = HashSet<Int>()
    private val pageJumpButtons = ArrayList<TextView>()

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun isSystemDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { window.setHideOverlayWindows(true) }
            }
        }

        val prefs = KeyboardWanderPrefs.load(this)
        AppI18n.init(this, prefs.appUiLang)
        title = AppI18n.t("vocab.title", "已學詞彙全部檢視")
        palette = ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode())
        selectedNs = intent?.getStringExtra(EXTRA_NS_FILTER)?.takeIf {
            it in listOf("all", "zh", "ctx", "py")
        } ?: "all"
        currentQuery = intent?.getStringExtra(EXTRA_SEARCH_QUERY).orEmpty()

        buildUi()
        setContentView(rootLayout)
        reloadAllFromDb(preservePage = false)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val curPrefs = KeyboardWanderPrefs.load(this)
        val nextPalette = ThemeCatalog.resolve(curPrefs.themeId, isSystemDarkMode())
        if (nextPalette != palette) {
            palette = nextPalette
            buildUi()
            setContentView(rootLayout)
            reloadAllFromDb(preservePage = true)
        }
    }

    override fun onDestroy() {
        SettingsFeedbackGuard.clearForActivity(this)
        dbExecutor.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        nsChipViews.clear()
        val p = palette
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.appBg)
            filterTouchesWhenObscured = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            rootLayout.setOnApplyWindowInsetsListener { v, insets ->
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
                insets
            }
        }

        // Top Header Bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(8f))
        }
        val backBtn = TextView(this).apply {
            text = AppI18n.t("vocab.back", "← 返回")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentBg)
            setPadding(dp(10f), dp(7f), dp(12f), dp(7f))
            background = GradientDrawable().apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
                cornerRadius = dp(999f).toFloat()
            }
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, 0, 0)
        }
        val titleTv = TextView(this).apply {
            text = AppI18n.t("vocab.title", "已學詞彙全部檢視")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
        }
        subtitleTv = TextView(this).apply {
            text = AppI18n.t("vocab.subtitle", "每頁 20 筆 · 預設前 200 筆（20×10 頁），其餘向右滑動")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(p.appTextSecondary)
        }
        titleCol.addView(titleTv)
        titleCol.addView(subtitleTv)
        header.addView(backBtn)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rootLayout.addView(header)

        // Namespace Filter Chips
        val nsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(2f), dp(14f), dp(6f))
        }
        for ((code, label) in listOf(
            "all" to AppI18n.t("vault.ns.all", "全部"),
            "zh" to AppI18n.t("vault.ns.zh", "注音"),
            "ctx" to AppI18n.t("vault.ns.ctx", "習慣聯想"),
            "py" to AppI18n.t("vault.ns.py", "拼音"),
        )) {
            val chip = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                setOnClickListener {
                    if (selectedNs != code) {
                        selectedNs = code
                        styleNsChips()
                        reloadAllFromDb(preservePage = false)
                    }
                }
            }
            nsChipViews.add(code to chip)
            nsRow.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6f)
                },
            )
        }
        styleNsChips()
        rootLayout.addView(nsRow)

        // Search Row
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(14f), dp(6f))
        }
        searchEt = EditText(this).apply {
            hint = AppI18n.t("vocab.search_hint", "篩選字詞或讀音（留空檢視全部）")
            setText(currentQuery)
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(p.appTextPrimary)
            setHintTextColor(p.appTextSecondary)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            background = GradientDrawable().apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
                cornerRadius = dp(9f).toFloat()
            }
        }
        val queryBtn = TextView(this).apply {
            text = AppI18n.t("common.search", "查詢")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentText)
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background = GradientDrawable().apply {
                setColor(p.accentBg)
                cornerRadius = dp(9f).toFloat()
            }
            setOnClickListener {
                currentQuery = searchEt.text.toString().trim()
                reloadAllFromDb(preservePage = false)
            }
        }
        searchRow.addView(
            searchEt,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            },
        )
        searchRow.addView(queryBtn)
        rootLayout.addView(searchRow)

        // Page Summary Pill
        pageSummaryTv = TextView(this).apply {
            text = AppI18n.t("vocab.loading_vault", "載入加密詞庫中…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.candPrimaryText)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply {
                setColor(p.candPrimaryBg)
                cornerRadius = dp(9f).toFloat()
            }
        }
        rootLayout.addView(
            pageSummaryTv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(14f)
                marginEnd = dp(14f)
                bottomMargin = dp(6f)
            },
        )

        // Horizontal Snap Pager (1 full-width page = 20 items)
        pagerTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        pagerScroll = HorizontalSnapPagerView(this) { newPage ->
            onPageChanged(newPage)
        }.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(
                pagerTrack,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                val newW = right - left
                val oldW = oldRight - oldLeft
                if (newW > 0 && newW != oldW) {
                    resizePageContainers(newW)
                    post { snapImmediateTo(currentPage) }
                }
            }
        }
        rootLayout.addView(
            pagerScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        // Bottom Navigation Bar: [◀ 上一頁]  [1 2 3 ... 10 11 ...]  [下一頁 ▶]
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(10f))
            setBackgroundColor(p.appSurface)
        }
        prevBtn = makeNavBtn("◀") { goToPage(currentPage - 1) }
        nextBtn = makeNavBtn("▶") { goToPage(currentPage + 1) }
        pageStripRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pageStripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(pageStripRow)
        }
        navBar.addView(prevBtn)
        navBar.addView(
            pageStripScroll,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6f)
                marginEnd = dp(6f)
            },
        )
        navBar.addView(nextBtn)
        rootLayout.addView(navBar)
    }

    private fun makeNavBtn(label: String, onClick: () -> Unit): TextView {
        val p = palette
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            background = GradientDrawable().apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
                cornerRadius = dp(8f).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun styleNsChips() {
        val p = palette
        for ((code, chip) in nsChipViews) {
            val active = (code == selectedNs)
            chip.setTextColor(if (active) p.accentText else p.appTextSecondary)
            (chip.background as? GradientDrawable)?.apply {
                setColor(if (active) p.accentBg else p.appSurface)
                setStroke(if (active) 0 else dp(1f), p.appBorder)
            }
        }
    }

    private fun reloadAllFromDb(preservePage: Boolean) {
        val epoch = ++dataEpoch
        val nsFilter = if (selectedNs == "all") null else selectedNs
        val query = currentQuery
        val desiredPage = if (preservePage) currentPage else 0
        pageCache.clear()
        loadingPages.clear()
        pageSummaryTv.text = AppI18n.t("common.loading", "載入中…")

        dbExecutor.execute {
            val count = EncryptedUserDb.countBoosts(this, nsFilter = nsFilter, searchQuery = query)
            val clampedPage = VocabPagination.clampPage(desiredPage, count)
            val firstPageItems = if (count > 0) {
                EncryptedUserDb.queryBoosts(
                    context = this,
                    nsFilter = nsFilter,
                    searchQuery = query,
                    limit = VocabPagination.PAGE_SIZE,
                    offset = clampedPage * VocabPagination.PAGE_SIZE,
                )
            } else {
                emptyList()
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || epoch != dataEpoch) return@runOnUiThread
                totalItems = count
                totalPages = VocabPagination.totalPagesFor(count)
                currentPage = clampedPage
                pageCache[clampedPage] = firstPageItems
                rebuildPagerSlots()
                rebuildPageStrip()
                updateHeaderAndNav()
                materializeWindow(currentPage)
                pagerScroll.post { pagerScroll.snapImmediateTo(currentPage) }
            }
        }
    }

    private fun rebuildPagerSlots() {
        pagerTrack.removeAllViews()
        pageContainers.clear()
        val pageW = pagerScroll.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        pagerScroll.setPageCount(totalPages)
        for (i in 0 until totalPages) {
            val slot = FrameLayout(this)
            pageContainers.add(slot)
            pagerTrack.addView(
                slot,
                LinearLayout.LayoutParams(pageW, LinearLayout.LayoutParams.MATCH_PARENT),
            )
        }
    }

    private fun resizePageContainers(newW: Int) {
        for (slot in pageContainers) {
            val lp = slot.layoutParams as? LinearLayout.LayoutParams ?: continue
            if (lp.width != newW) {
                lp.width = newW
                slot.layoutParams = lp
            }
        }
    }

    private fun rebuildPageStrip() {
        pageStripRow.removeAllViews()
        pageJumpButtons.clear()
        for (i in 0 until totalPages) {
            val pageNum = i + 1
            val btn = TextView(this).apply {
                text = if (i == VocabPagination.DEFAULT_WINDOW_PAGES) "| $pageNum" else "$pageNum"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
                setOnClickListener { goToPage(i) }
            }
            pageJumpButtons.add(btn)
            pageStripRow.addView(
                btn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = dp(4f)
                },
            )
        }
        stylePageStrip()
    }

    private fun stylePageStrip() {
        val p = palette
        for (i in pageJumpButtons.indices) {
            val btn = pageJumpButtons[i]
            val active = (i == currentPage)
            btn.setTextColor(if (active) p.accentText else p.appTextSecondary)
            btn.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            (btn.background as? GradientDrawable)?.apply {
                setColor(if (active) p.accentBg else Color.TRANSPARENT)
                setStroke(if (active) 0 else dp(1f), p.appBorder)
            }
        }
        val activeBtn = pageJumpButtons.getOrNull(currentPage)
        if (activeBtn != null) {
            pageStripScroll.post {
                val targetX = (activeBtn.left - pageStripScroll.width / 2 + activeBtn.width / 2).coerceAtLeast(0)
                pageStripScroll.smoothScrollTo(targetX, 0)
            }
        }
    }

    private fun updateHeaderAndNav() {
        val info = VocabPagination.pageInfo(currentPage, totalItems)
        pageSummaryTv.text = VocabPagination.formatPageSummary(info)
        prevBtn.alpha = if (currentPage > 0) 1f else 0.35f
        nextBtn.alpha = if (currentPage < totalPages - 1) 1f else 0.35f
        stylePageStrip()
    }

    private fun goToPage(target: Int) {
        val clamped = target.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        if (clamped != currentPage) {
            currentPage = clamped
            updateHeaderAndNav()
            materializeWindow(clamped)
        }
        pagerScroll.smoothSnapTo(clamped)
    }

    private fun onPageChanged(newPage: Int) {
        val clamped = newPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        if (clamped != currentPage) {
            currentPage = clamped
            updateHeaderAndNav()
            materializeWindow(clamped)
        }
    }

    /** Lazy-inflates [center - 1 .. center + 1] and clears distant pages to keep RAM tiny. */
    private fun materializeWindow(center: Int) {
        for (i in pageContainers.indices) {
            val slot = pageContainers[i]
            if (abs(i - center) <= 1) {
                if (slot.childCount == 0) {
                    val cached = pageCache[i]
                    if (cached != null) {
                        populatePageSlot(slot, i, cached)
                    } else {
                        populateLoadingSlot(slot, i)
                        fetchPageAsync(i)
                    }
                }
            } else if (slot.childCount > 0) {
                slot.removeAllViews()
            }
        }
    }

    private fun fetchPageAsync(pageIndex: Int) {
        if (!loadingPages.add(pageIndex)) return
        val epoch = dataEpoch
        val nsFilter = if (selectedNs == "all") null else selectedNs
        val query = currentQuery
        val offset = pageIndex * VocabPagination.PAGE_SIZE
        dbExecutor.execute {
            val entries = EncryptedUserDb.queryBoosts(
                context = this,
                nsFilter = nsFilter,
                searchQuery = query,
                limit = VocabPagination.PAGE_SIZE,
                offset = offset,
            )
            runOnUiThread {
                loadingPages.remove(pageIndex)
                if (isFinishing || isDestroyed || epoch != dataEpoch) return@runOnUiThread
                pageCache[pageIndex] = entries
                if (abs(pageIndex - currentPage) <= 1 && pageIndex in pageContainers.indices) {
                    populatePageSlot(pageContainers[pageIndex], pageIndex, entries)
                }
            }
        }
    }

    private fun populateLoadingSlot(slot: FrameLayout, pageIndex: Int) {
        slot.removeAllViews()
        val tv = TextView(this).apply {
            text = AppI18n.tf("vocab.loading_page", "載入第 {page} 頁…", "page" to (pageIndex + 1))
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(palette.appTextSecondary)
        }
        slot.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun populatePageSlot(
        slot: FrameLayout,
        pageIndex: Int,
        items: List<EncryptedUserDb.BoostEntry>,
    ) {
        slot.removeAllViews()
        val p = palette
        val sv = ScrollView(this).apply {
            isFillViewport = true
        }
        val listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(14f))
        }
        if (items.isEmpty()) {
            listCol.addView(
                TextView(this).apply {
                    text = AppI18n.t("vocab.empty_page", "此篩選條件目前沒有已學詞彙。")
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(16f), dp(36f), dp(16f), dp(36f))
                },
            )
        } else {
            val nsLabel = mapOf(
                "zh" to AppI18n.t("vault.ns.zh", "注音"),
                "zh_syl" to AppI18n.t("vault.ns.zh_syl", "單字"),
                "zh_ctx" to AppI18n.t("vault.ns.zh_ctx", "連字"),
                "py" to AppI18n.t("vault.ns.py", "拼音"),
                "ctx1" to AppI18n.t("vault.ns.ctx1", "聯想1"),
                "ctx2" to AppI18n.t("vault.ns.ctx2", "聯想2"),
            )
            val baseRank = pageIndex * VocabPagination.PAGE_SIZE + 1
            for (idx in items.indices) {
                val item = items[idx]
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                    background = GradientDrawable().apply {
                        setColor(p.appSurface)
                        setStroke(dp(1f), p.appBorder)
                        cornerRadius = dp(10f).toFloat()
                    }
                }
                val rankTv = TextView(this).apply {
                    text = "#${baseRank + idx}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.MONOSPACE
                    setTextColor(p.appTextSecondary)
                    minWidth = dp(34f)
                }
                val pill = TextView(this).apply {
                    text = nsLabel[item.ns] ?: item.ns
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(p.candPrimaryText)
                    setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                    background = GradientDrawable().apply {
                        setColor(p.candPrimaryBg)
                        cornerRadius = dp(6f).toFloat()
                    }
                }
                val displayKey = item.key.replace('\u001f', '·')
                val bodyTv = TextView(this).apply {
                    text = AppI18n.tf("vault.boost.item_row", "{phrase}（{count} 次）  ·  {key}", "phrase" to item.phrase, "count" to item.count, "key" to displayKey)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(p.appTextPrimary)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(8f), 0, dp(8f), 0)
                }
                val forgetBtn = TextView(this).apply {
                    text = AppI18n.t("vault.boost.btn_forget", "忘記")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(8f), dp(5f), dp(8f), dp(5f))
                    setOnClickListener {
                        dbExecutor.execute {
                            val removed = EncryptedUserDb.deleteBoost(this@LearnedVocabActivity, item.ns, item.key, item.phrase)
                            runOnUiThread {
                                if (isFinishing || isDestroyed) return@runOnUiThread
                                if (removed) {
                                    SettingsFeedbackGuard.showToast(
                                        this@LearnedVocabActivity,
                                        AppI18n.tf("vault.boost.toast_forgot", "已忘記：{phrase}", "phrase" to item.phrase),
                                    )
                                }
                                reloadAllFromDb(preservePage = true)
                            }
                        }
                    }
                }
                card.addView(rankTv)
                card.addView(pill)
                card.addView(bodyTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(forgetBtn)
                listCol.addView(
                    card,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = dp(6f)
                    },
                )
            }
        }
        sv.addView(listCol)
        slot.addView(sv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /**
     * Zero-dependency horizontal full-width snap pager built directly on Android HorizontalScrollView.
     * Snaps cleanly on velocity fling or drag release so mobile left/right page browsing feels native.
     */
    private class HorizontalSnapPagerView(
        context: Context,
        private val onPageSettled: (Int) -> Unit,
    ) : HorizontalScrollView(context) {
        private var pageCount = 1
        private var currentIndex = 0
        private var velocityTracker: VelocityTracker? = null
        private val minFlingPxPerSec = 280f * resources.displayMetrics.density

        fun setPageCount(count: Int) {
            pageCount = count.coerceAtLeast(1)
            currentIndex = currentIndex.coerceIn(0, pageCount - 1)
        }

        fun snapImmediateTo(page: Int) {
            val w = width
            currentIndex = page.coerceIn(0, pageCount - 1)
            if (w > 0) {
                scrollTo(currentIndex * w, 0)
            }
        }

        fun smoothSnapTo(page: Int) {
            val w = width
            currentIndex = page.coerceIn(0, pageCount - 1)
            if (w > 0) {
                smoothScrollTo(currentIndex * w, 0)
            }
        }

        override fun fling(velocityX: Int) {
            // Suppress default free-wheel fling so snap logic controls exact 1-page transitions
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain()
            }
            velocityTracker?.addMovement(ev)
            val handled = super.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val w = width.coerceAtLeast(1)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null

                    val target = when {
                        vx <= -minFlingPxPerSec -> (currentIndex + 1).coerceAtMost(pageCount - 1)
                        vx >= minFlingPxPerSec -> (currentIndex - 1).coerceAtLeast(0)
                        else -> ((scrollX + w / 2) / w).coerceIn(0, pageCount - 1)
                    }
                    currentIndex = target
                    smoothScrollTo(target * w, 0)
                    onPageSettled(target)
                }
            }
            return handled
        }
    }
}
