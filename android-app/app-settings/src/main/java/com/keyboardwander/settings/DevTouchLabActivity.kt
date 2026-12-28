package com.keyboardwander.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.keyboardwander.ipc.DevTouchLabContract
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Developer-Mode Unlimited Typing Tester & Touch Telemetry Analyzer (`*7533967#`).
 *
 * Uses the REAL `:ime` system keyboard via a 3-lock Zero-PII session token passed in
 * `EditorInfo.privateImeOptions` (`packageName == com.keyboardwander.ime` + `pixelBoardDevUnlocked`).
 * Captures exact raw down/up coordinates, visual glyph offsets, 8-direction neighbor mis-taps,
 * per-row & sub-zone residuals, and runs Leave-One-Out What-If Offline Replay (`M0..M4`).
 */
class DevTouchLabActivity : Activity() {

    private val ioExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r -> Thread(r, "fk-dev-touch-lab").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
        ThreadPoolExecutor.DiscardPolicy(),
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var palette: ImeThemePalette
    private var currentPrefs: KeyboardWanderPrefs = KeyboardWanderPrefs()
    private var savedBiasBeforeApply: KeyboardWanderPrefs? = null

    private var sessionToken: String = DevTouchLabContract.newSessionToken()
    private val generator = DevTouchLabCorpus.PromptGenerator(DevTouchLabCorpus.LabMode.ZHUYIN)
    private val promptQueue = ArrayDeque<DevTouchLabCorpus.LabPrompt>(4)
    private val completedAttempts = ArrayList<DevTouchLabAnalyzer.PromptAttempt>()
    private val keySampleCounts = HashMap<Int, Int>()
    private var currentPrompt: DevTouchLabCorpus.LabPrompt? = null
    private var currentPromptStartTsMs: Long = 0L
    private var showBopomofoHint: Boolean = true
    private var suppressTextWatcher: Boolean = false
    private var showingReport: Boolean = false
    private var hasViewedReportOnce: Boolean = false
    private var lastReport: DevTouchLabAnalyzer.AnalysisReport? = null
    private var livePollActive: Boolean = false
    private var backCallback: Any? = null

    // Views
    private lateinit var rootLayout: LinearLayout
    private lateinit var typingContainer: LinearLayout
    private lateinit var reportScroll: ScrollView
    private lateinit var reportBody: LinearLayout
    private lateinit var imeWarnBanner: LinearLayout
    private lateinit var liveStatsTv: TextView
    private lateinit var biasSummaryTv: TextView
    private lateinit var promptTextTv: TextView
    private lateinit var promptHintTv: TextView
    private lateinit var upcomingTv: TextView
    private lateinit var lastFeedbackTv: TextView
    private lateinit var inputEt: EditText
    private lateinit var hintToggleBtn: TextView
    private val modeChipViews = LinkedHashMap<DevTouchLabCorpus.LabMode, TextView>()

    private val autoAdvanceRunnable = Runnable {
        if (!isFinishing && !isDestroyed && !showingReport) {
            commitCurrentPromptAndAdvance(skipped = false)
        }
    }

    private val liveTailRunnable = object : Runnable {
        override fun run() {
            if (!livePollActive || showingReport || isFinishing || isDestroyed) return
            val tok = sessionToken
            ioExecutor.execute {
                val f = DevTouchLabContract.sessionFile(this@DevTouchLabActivity, tok)
                val parsed = if (f != null && f.isFile) DevTouchLabContract.readSession(f) else null
                val rawTaps = parsed?.events?.count { it.actionName == "CHAR" || it.actionName == "SPACE" } ?: 0
                val lastEv = parsed?.events?.lastOrNull { it.actionName == "CHAR" }
                val modeStr = lastEv?.mode ?: "-"
                val dyAvg = if (parsed != null && parsed.events.isNotEmpty()) {
                    var sum = 0.0
                    var cnt = 0
                    for (ev in parsed.events) {
                        if (ev.actionName != "CHAR") continue
                        val cy = (ev.keyTop + ev.keyBottom) * 0.5f
                        sum += ((ev.rawDownY - cy) / ev.density.coerceAtLeast(1f)).toDouble()
                        cnt++
                    }
                    if (cnt > 0) (sum / cnt).toFloat() else 0f
                } else {
                    0f
                }
                mainHandler.post {
                    if (!isFinishing && !isDestroyed && !showingReport) {
                        liveStatsTv.text = String.format(
                            Locale.US,
                            "已完成 %d 題 · 真實鍵盤紀錄 %d 下 (%s) · 粗估 Y 落點 %+.1f dp",
                            completedAttempts.size,
                            rawTaps,
                            modeStr,
                            dyAvg,
                        )
                    }
                }
            }
            mainHandler.postDelayed(this, 1_300L)
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { window.setHideOverlayWindows(true) }
        }
        currentPrefs = KeyboardWanderPrefs.load(this)
        if (!currentPrefs.pixelBoardDevUnlocked) {
            SettingsFeedbackGuard.showToast(this, "開發者模式尚未解鎖", Toast.LENGTH_SHORT)
            finish()
            return
        }

        val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        palette = ThemeCatalog.resolve(currentPrefs.themeId, isNight)

        ioExecutor.execute {
            DevTouchLabContract.cleanupStaleSessions(this@DevTouchLabActivity, keepToken = sessionToken)
        }

        buildUi()
        registerBackHandler()
        startFreshSession(resetMode = false)
    }

    override fun onResume() {
        super.onResume()
        updateImeBannerVisibility()
        ioExecutor.execute {
            val loaded = KeyboardWanderPrefs.load(this@DevTouchLabActivity)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                currentPrefs = loaded
                if (!loaded.pixelBoardDevUnlocked) {
                    finish()
                    return@post
                }
                updateBiasSummaryText()
            }
        }
        if (!showingReport) {
            livePollActive = true
            mainHandler.removeCallbacks(liveTailRunnable)
            mainHandler.postDelayed(liveTailRunnable, 600L)
        }
    }

    override fun onPause() {
        livePollActive = false
        mainHandler.removeCallbacks(liveTailRunnable)
        mainHandler.removeCallbacks(autoAdvanceRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        livePollActive = false
        mainHandler.removeCallbacksAndMessages(null)
        unregisterBackHandler()
        SettingsFeedbackGuard.clearForActivity(this)
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun registerBackHandler() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback { handleBackNavigation() }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
        }
    }

    private fun unregisterBackHandler() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backCallback as? OnBackInvokedCallback)?.let { cb ->
                runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb) }
            }
            backCallback = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleBackNavigation()
    }

    private fun handleBackNavigation() {
        if (showingReport) {
            finish()
            return
        }
        if (completedAttempts.isNotEmpty() && !hasViewedReportOnce) {
            finishAndAnalyze()
        } else {
            finish()
        }
    }

    private fun buildUi() {
        val p = palette
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.appBg)
            filterTouchesWhenObscured = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
            }
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.appSurface)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        val backBtn = TextView(this).apply {
            text = "←"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
            setPadding(dp(6f), dp(4f), dp(12f), dp(4f))
            setOnClickListener {
                if (showingReport) showTypingView() else finish()
            }
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = TextView(this).apply {
            text = "開發者鍵盤手感測驗室"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
        }
        val subTv = TextView(this).apply {
            text = "真實鍵盤無限盲打 · Zero-PII 3重鎖幾何 Log"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(p.appTextSecondary)
        }
        titleCol.addView(titleTv)
        titleCol.addView(subTv)

        val finishBtn = TextView(this).apply {
            text = "結束並分析"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentText)
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(p.accentBg)
            }
            setOnClickListener { finishAndAnalyze() }
        }
        topBar.addView(backBtn)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(finishBtn)
        rootLayout.addView(topBar)

        val divider = View(this).apply { setBackgroundColor(p.appBorder) }
        rootLayout.addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)))

        // Content switcher frame
        val contentHost = FrameLayout(this)

        // ==================== Typing View ====================
        val typingScroll = ScrollView(this).apply { isFillViewport = true }
        typingContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(12f))
        }

        // IME warning banner
        imeWarnBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
                setColor(if (p.isDark) Color.parseColor("#3B1D1D") else Color.parseColor("#FEF2F2"))
                setStroke(dp(1f), Color.parseColor("#EF4444"))
            }
            visibility = View.GONE
        }
        val warnTv = TextView(this).apply {
            text = "⚠ 尚未切換至「鍵盤漫遊」，將無法記錄真實觸控座標！"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(if (p.isDark) Color.parseColor("#FCA5A5") else Color.parseColor("#B91C1C"))
        }
        val switchImeBtn = TextView(this).apply {
            text = "切換鍵盤"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
                setColor(Color.parseColor("#DC2626"))
            }
            setOnClickListener {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
        }
        imeWarnBanner.addView(warnTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        imeWarnBanner.addView(switchImeBtn)
        typingContainer.addView(
            imeWarnBanner,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Mode chips strip
        val modeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (m in DevTouchLabCorpus.LabMode.entries) {
            val chip = TextView(this).apply {
                text = m.shortLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
                setOnClickListener { selectLabMode(m) }
            }
            modeChipViews[m] = chip
            modeRow.addView(
                chip,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                },
            )
        }
        modeScroll.addView(modeRow)
        typingContainer.addView(
            modeScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        // Status & Current Bias Row
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        biasSummaryTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(p.appTextSecondary)
        }
        hintToggleBtn = TextView(this).apply {
            text = "注音提示：開"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentBg)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            setOnClickListener {
                showBopomofoHint = !showBopomofoHint
                text = if (showBopomofoHint) "注音提示：開" else "注音提示：關（純盲打）"
                renderCurrentPrompt()
            }
        }
        metaRow.addView(biasSummaryTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        metaRow.addView(hintToggleBtn)
        typingContainer.addView(
            metaRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        // Live telemetry pulse bar
        liveStatsTv = TextView(this).apply {
            text = "已完成 0 題 · 等待真實鍵盤輸入..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentBg)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        typingContainer.addView(
            liveStatsTv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Prompt Conveyor Card
        val promptCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(p.appSurface)
                setStroke(dp(1.2f), p.accentBg)
            }
        }
        promptTextTv = TextView(this).apply {
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
            gravity = Gravity.CENTER
        }
        promptHintTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(p.accentBg)
            gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, dp(4f))
        }
        upcomingTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(p.appTextSecondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, 0)
        }
        lastFeedbackTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(p.appTextSecondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, 0)
        }
        promptCard.addView(promptTextTv)
        promptCard.addView(promptHintTv)
        promptCard.addView(upcomingTv)
        promptCard.addView(lastFeedbackTv)
        typingContainer.addView(
            promptCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            },
        )

        // Real EditText attached to real `:ime` via 3-lock privateImeOptions
        inputEt = EditText(this).apply {
            hint = "直接依平常速度輸入上方詞彙（打完自動換下一題）"
            setHintTextColor(p.appTextSecondary)
            setTextColor(p.appTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            privateImeOptions = DevTouchLabContract.buildPrivateImeOptions(sessionToken)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
                setColor(p.appSurface)
                setStroke(dp(1.4f), p.appBorder)
            }
            setOnEditorActionListener { _, actionId, event ->
                val isEnter = actionId == EditorInfo.IME_ACTION_NEXT ||
                    actionId == EditorInfo.IME_ACTION_DONE ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (isEnter) {
                    commitCurrentPromptAndAdvance(skipped = false)
                    true
                } else {
                    false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (suppressTextWatcher || showingReport) return
                    val prompt = currentPrompt ?: return
                    val raw = s?.toString().orEmpty()
                    if (raw.isEmpty()) return

                    if (prompt.lang == DevTouchLabCorpus.PromptLang.EN) {
                        val trimmed = raw.trim()
                        if (raw.endsWith(" ") && trimmed.isNotEmpty()) {
                            mainHandler.removeCallbacks(autoAdvanceRunnable)
                            mainHandler.postDelayed(autoAdvanceRunnable, 60L)
                        } else if (trimmed.equals(prompt.text, ignoreCase = true)) {
                            mainHandler.removeCallbacks(autoAdvanceRunnable)
                            mainHandler.postDelayed(autoAdvanceRunnable, 110L)
                        }
                    } else {
                        // Zhuyin: auto-advance when committed text matches target word
                        val trimmed = raw.trim()
                        if (trimmed == prompt.text || trimmed.endsWith(prompt.text)) {
                            mainHandler.removeCallbacks(autoAdvanceRunnable)
                            mainHandler.postDelayed(autoAdvanceRunnable, 120L)
                        }
                    }
                }
            })
        }
        typingContainer.addView(
            inputEt,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Quick action row above keyboard
        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val skipBtn = makeSecondaryBtn("下一題 / 略過") {
            commitCurrentPromptAndAdvance(skipped = inputEt.text.isNullOrBlank())
        }
        val zeroBiasBtn = makeSecondaryBtn("暫時歸零補償(基準測)") {
            resetBiasToZeroForBaseline()
        }
        quickRow.addView(
            skipBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) },
        )
        quickRow.addView(
            zeroBiasBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f),
        )
        typingContainer.addView(quickRow)

        val tipTv = TextView(this).apply {
            text = "提示：若打錯按 ⌫ 重打，測驗室會自動將「按錯鍵 → ⌫ → 正確鍵」標記為最高置信度鄰鍵誤觸樣本。建議連續輸入 50～150 題（中／英皆可隨時切鍵盤）後點右上「結束並分析」。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setTextColor(p.appTextSecondary)
            setPadding(0, dp(8f), 0, 0)
        }
        typingContainer.addView(tipTv)
        typingScroll.addView(typingContainer)

        // ==================== Report View ====================
        reportScroll = ScrollView(this).apply { visibility = View.GONE }
        reportBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(24f))
        }
        reportScroll.addView(reportBody)

        contentHost.addView(
            typingScroll,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
        contentHost.addView(
            reportScroll,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
        rootLayout.addView(
            contentHost,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        setContentView(rootLayout)

        // API 35-37 edge-to-edge safe insets (statusBar + navBar + displayCutout + IME)
        rootLayout.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(sys.left, sys.top, sys.right, max(sys.bottom, ime.bottom))
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
            }
            insets
        }
        selectLabMode(DevTouchLabCorpus.LabMode.ZHUYIN)
    }

    private fun makeSecondaryBtn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(palette.appTextPrimary)
        setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
        background = GradientDrawable().apply {
            cornerRadius = dp(10f).toFloat()
            setColor(palette.appSurface)
            setStroke(dp(1f), palette.appBorder)
        }
        setOnClickListener { onClick() }
    }

    private fun makePrimaryBtn(label: String, bgColor: Int = palette.accentBg, fgColor: Int = palette.accentText, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fgColor)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
                setColor(bgColor)
            }
            setOnClickListener { onClick() }
        }

    private fun selectLabMode(mode: DevTouchLabCorpus.LabMode) {
        generator.mode = mode
        for ((m, chip) in modeChipViews) {
            val active = (m == mode)
            chip.setTextColor(if (active) palette.accentText else palette.appTextPrimary)
            (chip.background as? GradientDrawable)?.apply {
                setColor(if (active) palette.accentBg else palette.appSurface)
                setStroke(dp(1f), if (active) palette.accentBg else palette.appBorder)
            }
        }
        promptQueue.clear()
        fillQueue()
        advanceToNextPrompt()
    }

    private fun startFreshSession(resetMode: Boolean) {
        sessionToken = DevTouchLabContract.newSessionToken()
        completedAttempts.clear()
        keySampleCounts.clear()
        promptQueue.clear()
        lastReport = null
        hasViewedReportOnce = false
        if (resetMode) generator.mode = DevTouchLabCorpus.LabMode.ZHUYIN
        inputEt.privateImeOptions = DevTouchLabContract.buildPrivateImeOptions(sessionToken)
        fillQueue()
        advanceToNextPrompt()
        showTypingView()
    }

    private fun fillQueue() {
        while (promptQueue.size < 3) {
            promptQueue.addLast(generator.nextPrompt(keySampleCounts))
        }
    }

    private fun advanceToNextPrompt() {
        fillQueue()
        currentPrompt = promptQueue.removeFirst()
        fillQueue()
        currentPromptStartTsMs = System.currentTimeMillis()
        suppressTextWatcher = true
        inputEt.setText("")
        suppressTextWatcher = false
        renderCurrentPrompt()
    }

    private fun renderCurrentPrompt() {
        val cur = currentPrompt ?: return
        promptTextTv.text = cur.text
        if (cur.lang == DevTouchLabCorpus.PromptLang.ZH) {
            promptHintTv.visibility = View.VISIBLE
            promptHintTv.text = if (showBopomofoHint) cur.bopomofoHint else "（盲打模式 · 已隱藏注音提示）"
        } else {
            promptHintTv.visibility = View.VISIBLE
            promptHintTv.text = "英文 QWERTY（請切至英文鍵盤輸入）"
        }
        upcomingTv.text = "接下來：" + promptQueue.take(2).joinToString("  ·  ") { it.text }
    }

    private fun commitCurrentPromptAndAdvance(skipped: Boolean) {
        mainHandler.removeCallbacks(autoAdvanceRunnable)
        val cur = currentPrompt ?: return
        val typed = inputEt.text?.toString().orEmpty().trim()
        val endTs = System.currentTimeMillis()
        if (!skipped || typed.isNotEmpty()) {
            completedAttempts.add(
                DevTouchLabAnalyzer.PromptAttempt(
                    promptId = cur.id,
                    lang = cur.lang,
                    targetText = cur.text,
                    expectedCodes = cur.expectedCodes,
                    startTsMs = currentPromptStartTsMs,
                    endTsMs = endTs,
                    submittedText = typed,
                    skipped = skipped,
                ),
            )
            for (code in cur.expectedCodes) {
                if (code != ' '.code) {
                    keySampleCounts[code] = (keySampleCounts[code] ?: 0) + 1
                }
            }
            val matched = if (cur.lang == DevTouchLabCorpus.PromptLang.EN) {
                typed.equals(cur.text, ignoreCase = true)
            } else {
                typed == cur.text || typed.endsWith(cur.text)
            }
            lastFeedbackTv.text = if (matched) {
                "✓ 上題「${cur.text}」完成（累計 ${completedAttempts.size} 題）"
            } else {
                "• 上題「${cur.text}」紀錄（實打：${typed.ifEmpty { "略過" }} · 累計 ${completedAttempts.size} 題）"
            }
        }
        advanceToNextPrompt()
    }

    private fun resetBiasToZeroForBaseline() {
        if (savedBiasBeforeApply == null) {
            savedBiasBeforeApply = currentPrefs
        }
        ioExecutor.execute {
            val updated = KeyboardWanderPrefs.updateAtomic(this) { cur ->
                cur.copy(
                    touchBiasLeftXHalfDp = 0,
                    touchBiasLeftYHalfDp = 0,
                    touchBiasRightXHalfDp = 0,
                    touchBiasRightYHalfDp = 0,
                    touchBiasGridHalfDp = "",
                )
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                currentPrefs = updated
                updateBiasSummaryText()
                restartImeInputForUpdatedPrefs()
                SettingsFeedbackGuard.showToast(this, "已將觸控補償歸零，開始收集純淨基準數據", Toast.LENGTH_SHORT)
            }
        }
    }

    private fun restartImeInputForUpdatedPrefs() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(inputEt.windowToken, 0)
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed && !showingReport) {
                inputEt.requestFocus()
                imm.restartInput(inputEt)
                imm.showSoftInput(inputEt, 0)
            }
        }, 160L)
    }

    private fun showTypingView() {
        showingReport = false
        reportScroll.visibility = View.GONE
        (typingContainer.parent as? View)?.visibility = View.VISIBLE
        updateImeBannerVisibility()
        updateBiasSummaryText()
        inputEt.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed && !showingReport) {
                imm?.restartInput(inputEt)
                imm?.showSoftInput(inputEt, 0)
            }
        }, 120L)
        livePollActive = true
        mainHandler.removeCallbacks(liveTailRunnable)
        mainHandler.postDelayed(liveTailRunnable, 700L)
    }

    private fun finishAndAnalyze() {
        mainHandler.removeCallbacks(autoAdvanceRunnable)
        // Flush any in-progress typed text into the last attempt before analyzing
        val inProgressText = inputEt.text?.toString().orEmpty().trim()
        if (inProgressText.isNotEmpty()) {
            commitCurrentPromptAndAdvance(skipped = false)
        } else if (currentPrompt != null) {
            // Capture partial taps on the current prompt (even if unfinished!)
            val cur = currentPrompt!!
            completedAttempts.add(
                DevTouchLabAnalyzer.PromptAttempt(
                    promptId = cur.id,
                    lang = cur.lang,
                    targetText = cur.text,
                    expectedCodes = cur.expectedCodes,
                    startTsMs = currentPromptStartTsMs,
                    endTsMs = System.currentTimeMillis() + 500L,
                    submittedText = "",
                    skipped = true,
                ),
            )
        }

        livePollActive = false
        mainHandler.removeCallbacks(liveTailRunnable)
        showingReport = true
        hasViewedReportOnce = true
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(inputEt.windowToken, 0)

        (typingContainer.parent as? View)?.visibility = View.GONE
        reportScroll.visibility = View.VISIBLE
        reportBody.removeAllViews()
        reportBody.addView(
            TextView(this).apply {
                text = "正在解析真實觸控座標並執行 M0～M4 留一交叉驗證重播模擬..."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(palette.appTextPrimary)
                setPadding(dp(12f), dp(24f), dp(12f), dp(24f))
                gravity = Gravity.CENTER
            },
        )

        val tok = sessionToken
        val attemptsCopy = completedAttempts.toList()
        // Wait 180ms so `:ime`'s ioExecutor finishes flushing the final tap line to disk
        mainHandler.postDelayed({
            ioExecutor.execute {
                val file = DevTouchLabContract.sessionFile(this@DevTouchLabActivity, tok)
                val parsed = if (file != null && file.isFile) {
                    DevTouchLabContract.readSession(file)
                } else {
                    DevTouchLabContract.ParsedSession(emptyMap(), emptyList())
                }
                val report = DevTouchLabAnalyzer.analyze(parsed, attemptsCopy)
                mainHandler.post {
                    if (!isFinishing && !isDestroyed && showingReport) {
                        lastReport = report
                        renderReportUi(report, file)
                    }
                }
            }
        }, 180L)
    }

    private fun renderReportUi(report: DevTouchLabAnalyzer.AnalysisReport, logFile: File?) {
        val p = palette
        reportBody.removeAllViews()

        // 1. Hero Verdict Card
        val hero = makeCard()
        hero.addView(
            TextView(this).apply {
                text = report.verdictHeadline
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.accentBg)
            },
        )
        hero.addView(
            TextView(this).apply {
                text = report.verdictDetails
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setLineSpacing(dp(3f).toFloat(), 1f)
                setTextColor(p.appTextPrimary)
                setPadding(0, dp(6f), 0, dp(8f))
            },
        )

        // 4 KPI pills
        val kpiRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val kpis = listOf(
            "對齊按鍵" to "${report.totalAlignedTaps} 下\n(中${report.zhAlignedTaps}/英${report.enAlignedTaps})",
            "鄰鍵誤觸率" to String.format(Locale.US, "%.1f%%\n(%d 次 · ⌫%d)", report.misTapPct, report.misTapCount, report.backspaceCorrectionCount),
            "偏下方佔比" to String.format(Locale.US, "%.0f%%\n(S+SW+SE)", report.downwardMisTapSharePct),
            "平均垂直偏" to String.format(Locale.US, "%+.1f dp (%+.0f%%)\n字心 %+.1f dp", report.meanGeomDyDp, report.meanGeomDyPctKeyH, report.meanVisDyDp),
        )
        kpis.forEachIndexed { idx, (k, v) ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4f), dp(7f), dp(4f), dp(7f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8f).toFloat()
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
            box.addView(
                TextView(this).apply {
                    text = k
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(p.appTextSecondary)
                    gravity = Gravity.CENTER
                },
            )
            box.addView(
                TextView(this).apply {
                    text = v
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(p.appTextPrimary)
                    gravity = Gravity.CENTER
                },
            )
            kpiRow.addView(
                box,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 3) marginEnd = dp(4f)
                },
            )
        }
        hero.addView(kpiRow)
        reportBody.addView(hero, cardParams())

        // 2. Canvas Visual Diagnostics: 8-Dir Mis-tap Radar + Spatial Residual Vector Heatmap
        if (report.totalAlignedTaps > 0) {
            val vizCard = makeCard()
            vizCard.addView(makeSectionTitle("8 方向鄰鍵誤觸雷達 ＆ 區塊落點向量熱圖"))
            vizCard.addView(
                TextView(this).apply {
                    text = "左圖顯示誤觸鄰鍵方向分佈（紅＝偏下方 S/SW/SE）；右圖每格紅箭頭指出手指實際落點相對於按鍵中心的偏移方向。"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(p.appTextSecondary)
                    setPadding(0, dp(2f), 0, dp(6f))
                },
            )
            val viz = DevTouchVisualReportView(this, report, p)
            vizCard.addView(viz, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(190f)))
            reportBody.addView(vizCard, cardParams())
        }

        // 3. What-If Offline Replay Simulator Table (M0..M4 + DOWN vs UP)
        if (report.replayModels.isNotEmpty()) {
            val simCard = makeCard()
            simCard.addView(makeSectionTitle("離線重播模擬對照（同批原始座標 · LOO 交叉驗證）"))
            simCard.addView(
                TextView(this).apply {
                    text = "檢驗「全域修正 / 分排補償 / 3×4 / 4×4 / 4×5 細分區塊 / 語境熱區 / 按下 vs 離手」各自能壓低多少誤觸："
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(p.appTextSecondary)
                    setPadding(0, dp(2f), 0, dp(6f))
                },
            )
            val bestPct = report.replayModels.minOf { it.misTapPct }
            val goodColor = if (p.isDark) Color.parseColor("#34D399") else Color.parseColor("#065F46")
            val badColor = if (p.isDark) Color.parseColor("#F87171") else Color.parseColor("#B91C1C")
            for (m in report.replayModels) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6f), dp(5f), dp(6f), dp(5f))
                }
                val isBest = abs(m.misTapPct - bestPct) < 0.05f && m.id != "M0_CURRENT"
                if (isBest) {
                    row.background = GradientDrawable().apply {
                        cornerRadius = dp(6f).toFloat()
                        setColor(if (p.isDark) Color.argb(55, 16, 185, 129) else Color.parseColor("#ECFDF5"))
                    }
                }
                val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                leftCol.addView(
                    TextView(this).apply {
                        text = m.name
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (isBest) goodColor else p.appTextPrimary)
                    },
                )
                leftCol.addView(
                    TextView(this).apply {
                        text = m.desc
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                        setTextColor(p.appTextSecondary)
                    },
                )
                val deltaStr = if (m.id == "M0_CURRENT") {
                    "基準"
                } else {
                    String.format(Locale.US, "%+.1f%%", m.deltaVsCurrentPct)
                }
                val rightTv = TextView(this).apply {
                    text = String.format(Locale.US, "%.1f%% (%d)\n%s", m.misTapPct, m.misTaps, deltaStr)
                    gravity = Gravity.END
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(
                        when {
                            m.deltaVsCurrentPct <= -0.5f -> goodColor
                            m.deltaVsCurrentPct >= 0.5f -> badColor
                            else -> p.appTextPrimary
                        },
                    )
                }
                row.addView(leftCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(rightTv)
                simCard.addView(row)
            }
            reportBody.addView(simCard, cardParams())
        }

        // 4. Per-Row & Transition Direction Card
        if (report.rowStats.isNotEmpty()) {
            val rowCard = makeCard()
            rowCard.addView(makeSectionTitle("逐排落點殘差（正 Y = 手指偏下，需 ↑ 往上補）"))
            for (r in report.rowStats) {
                rowCard.addView(
                    TextView(this).apply {
                        text = String.format(
                            Locale.US,
                            "[%s 第%d排] n=%d · 誤觸 %.1f%% (偏下%d) · 幾何(%+.1f, %+.1f dp / %+.0f%%H) · 字心Y %+.1f dp",
                            if (r.layoutGroup == "ZH") "注音" else "英文",
                            r.rowIndex + 1,
                            r.count,
                            r.misTapPct,
                            r.downwardMisTaps,
                            r.meanDxDp,
                            r.meanDyDp,
                            r.meanDyPctKeyH,
                            r.meanVisDyDp,
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f)
                        setTextColor(p.appTextPrimary)
                        setPadding(0, dp(3f), 0, dp(3f))
                    },
                )
            }
            if (report.transitionStats.isNotEmpty()) {
                rowCard.addView(
                    TextView(this).apply {
                        text = "前鍵移動慣性（驗證由上往下按是否更易偏下）："
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(p.accentBg)
                        setPadding(0, dp(8f), 0, dp(3f))
                    },
                )
                for (tr in report.transitionStats) {
                    rowCard.addView(
                        TextView(this).apply {
                            text = String.format(
                                Locale.US,
                                "• %s：n=%d · 誤觸 %.1f%% · 平均 Y 偏差 %+.2f dp",
                                tr.dir.label,
                                tr.count,
                                tr.misTapPct,
                                tr.meanDyDp,
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f)
                            setTextColor(p.appTextPrimary)
                            setPadding(0, dp(2f), 0, dp(2f))
                        },
                    )
                }
            }
            reportBody.addView(rowCard, cardParams())
        }

        // 5. Top 10 Confusion Pairs
        if (report.topConfusions.isNotEmpty()) {
            val confCard = makeCard()
            confCard.addView(makeSectionTitle("Top ${report.topConfusions.size} 最常誤觸按鍵對"))
            for (c in report.topConfusions) {
                confCard.addView(
                    TextView(this).apply {
                        text = String.format(
                            Locale.US,
                            "• [%s] 想按「%s」→ 誤按「%s」（%s）× %d 次｜落點 (%+.1f, %+.1f dp)",
                            c.mode,
                            c.intendedLabel,
                            c.actualLabel,
                            c.dir.label,
                            c.count,
                            c.meanDxDp,
                            c.meanDyDp,
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTextColor(p.appTextPrimary)
                        setPadding(0, dp(3f), 0, dp(3f))
                    },
                )
            }
            reportBody.addView(confCard, cardParams())
        }

        // 6. Action Buttons (One-tap Apply, Undo, Copy JSON, Share, Retest, Clear Logs)
        val actCard = makeCard()
        actCard.addView(makeSectionTitle("立即調校 ＆ 匯出分析資料"))
        actCard.addView(
            TextView(this).apply {
                text = "本輪建議 12 區補償：${report.recommendedBiasLabel}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(p.appTextSecondary)
                setPadding(0, dp(3f), 0, dp(8f))
            },
        )
        val rec = report.recommendedTouchBias
        if (rec != null) {
            val applyLabel = if (report.recommendedUseFourAxisGradient) {
                "一鍵套用 LOO 最佳 4 軸＋分排梯度補償，並開新一輪 A/B 回測"
            } else {
                "一鍵套用 LOO 最佳 12 區網格補償，並開新一輪 A/B 回測"
            }
            actCard.addView(
                makePrimaryBtn(
                    label = applyLabel,
                    bgColor = Color.parseColor("#047857"),
                    fgColor = Color.WHITE,
                ) {
                    applyRecommendedBiasAndRetest(rec, useFourAxisGradient = report.recommendedUseFourAxisGradient)
                },
                btnParams(),
            )
        }
        if (savedBiasBeforeApply != null) {
            actCard.addView(
                makeSecondaryBtn("還原進入測驗室前的原本補償") {
                    restoreOriginalBias()
                },
                btnParams(),
            )
        }
        actCard.addView(
            makePrimaryBtn("複製完整 JSON 分析報告（可直接貼給 AI 調校）") {
                val json = report.toExportJson()
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("DevTouchLabReport", json))
                SettingsFeedbackGuard.showToast(this, "已複製 JSON 分析報告（${json.length} 字元）", Toast.LENGTH_SHORT)
            },
            btnParams(),
        )
        actCard.addView(
            makeSecondaryBtn("分享 / 匯出 JSON 報告") {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Keyboard-Wander Dev Touch Lab Report")
                    putExtra(Intent.EXTRA_TEXT, report.toExportJson())
                }
                val launched = runCatching {
                    startActivity(Intent.createChooser(send, "分享觸控分析報告"))
                }.isSuccess
                if (!launched) {
                    SettingsFeedbackGuard.showToast(this, "找不到可分享的應用程式，請改用「複製完整 JSON」", Toast.LENGTH_SHORT)
                }
            },
            btnParams(),
        )
        actCard.addView(
            makeSecondaryBtn("保留目前設定，開始新一輪測驗") {
                startFreshSession(resetMode = false)
            },
            btnParams(),
        )
        val logSizeKb = if (logFile != null && logFile.isFile) (logFile.length() / 1024L).coerceAtLeast(1L) else 0L
        actCard.addView(
            makeSecondaryBtn("刪除所有本機測驗暫存檔（目前約 ${logSizeKb} KB）") {
                ioExecutor.execute {
                    val removed = DevTouchLabContract.deleteAllSessions(this)
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            SettingsFeedbackGuard.showToast(this, "已刪除 $removed 份本機測驗暫存 Log", Toast.LENGTH_SHORT)
                        }
                    }
                }
            },
            btnParams(),
        )
        reportBody.addView(actCard, cardParams())
    }

    private fun applyRecommendedBiasAndRetest(
        rec: TouchBiasMath.SpatialCalibrationResult,
        useFourAxisGradient: Boolean,
    ) {
        if (savedBiasBeforeApply == null) {
            savedBiasBeforeApply = currentPrefs
        }
        val encoded = if (useFourAxisGradient) "" else KeyboardWanderPrefs.encodeTouchBiasGridHalfDp(rec.gridHalfDp24)
        ioExecutor.execute {
            val updated = KeyboardWanderPrefs.updateAtomic(this) { cur ->
                cur.copy(
                    touchBiasLeftXHalfDp = rec.avgLeftXHalfDp,
                    touchBiasLeftYHalfDp = rec.avgLeftYHalfDp,
                    touchBiasRightXHalfDp = rec.avgRightXHalfDp,
                    touchBiasRightYHalfDp = rec.avgRightYHalfDp,
                    touchBiasGridHalfDp = encoded,
                    touchBiasPromptDismissed = true,
                )
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                currentPrefs = updated
                val modeMsg = if (useFourAxisGradient) "4 軸＋分排垂直梯度補償（已清除舊 12 區網格）" else "12 區網格補償"
                SettingsFeedbackGuard.showToast(
                    this,
                    "已套用 $modeMsg！現在開始新一輪 A/B 實測對照",
                    Toast.LENGTH_SHORT,
                )
                startFreshSession(resetMode = false)
            }
        }
    }

    private fun restoreOriginalBias() {
        val orig = savedBiasBeforeApply ?: return
        ioExecutor.execute {
            val updated = KeyboardWanderPrefs.updateAtomic(this) { cur ->
                cur.copy(
                    touchBiasLeftXHalfDp = orig.touchBiasLeftXHalfDp,
                    touchBiasLeftYHalfDp = orig.touchBiasLeftYHalfDp,
                    touchBiasRightXHalfDp = orig.touchBiasRightXHalfDp,
                    touchBiasRightYHalfDp = orig.touchBiasRightYHalfDp,
                    touchBiasGridHalfDp = orig.touchBiasGridHalfDp,
                )
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                currentPrefs = updated
                savedBiasBeforeApply = null
                updateBiasSummaryText()
                SettingsFeedbackGuard.showToast(this, "已還原原本觸控補償設定", Toast.LENGTH_SHORT)
            }
        }
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
        background = GradientDrawable().apply {
            cornerRadius = dp(12f).toFloat()
            setColor(palette.appSurface)
            setStroke(dp(1f), palette.appBorder)
        }
    }

    private fun cardParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10f)
        }

    private fun btnParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(7f)
        }

    private fun makeSectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(palette.appTextPrimary)
    }

    private fun updateImeBannerVisibility() {
        val currentDefault = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull().orEmpty()
        val isOurIme = currentDefault.startsWith("$packageName/")
        imeWarnBanner.visibility = if (isOurIme) View.GONE else View.VISIBLE
    }

    private fun updateBiasSummaryText() {
        val p = currentPrefs
        val modeName = when (TouchBiasMath.presetModeOf(p)) {
            0 -> "歸零 0 dp"
            1 -> "人因預設"
            else -> if (KeyboardWanderPrefs.parseTouchBiasGridHalfDp(p.touchBiasGridHalfDp) != null) "12區網格" else "手動自訂"
        }
        biasSummaryTv.text = "目前：$modeName · 高度${p.activeHeightPercent()}% · 左(${TouchBiasMath.formatCompactPair(p.touchBiasLeftXHalfDp, p.touchBiasLeftYHalfDp)})"
    }
}

/**
 * Pure native Canvas diagnostic view:
 *  - Left: 8-direction neighbor mis-tap rose (highlights downward S/SW/SE in coral/red)
 *  - Right: 4x4 (Zhuyin) or 3x4 spatial residual arrow heatmap
 */
private class DevTouchVisualReportView(
    context: Context,
    private val report: DevTouchLabAnalyzer.AnalysisReport,
    private val palette: ImeThemePalette,
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val rect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.appBg }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = palette.appBorder
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = (palette.appTextSecondary and 0x00FFFFFF) or 0x55000000
    }
    private val spokeNormalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f * density
        strokeCap = Paint.Cap.ROUND
        color = palette.accentBg
    }
    private val spokeDownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6.5f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#EF4444")
    }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.keyBg }
    private val centerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#10B981") }
    private val fingerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#EF4444")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * density
        color = palette.appTextSecondary
        typeface = Typeface.DEFAULT_BOLD
    }
    private val tinyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 8.5f * density
        color = palette.appTextSecondary
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val gap = 8f * density
        val leftW = w * 0.44f
        val rightX = leftW + gap
        val rightW = (w - rightX).coerceAtLeast(1f)

        drawEightDirRose(canvas, 0f, leftW, h)
        drawZoneHeatmap(canvas, rightX, rightW, h)
    }

    private fun drawEightDirRose(canvas: Canvas, x0: Float, pw: Float, ph: Float) {
        rect.set(x0, 0f, x0 + pw, ph)
        canvas.drawRoundRect(rect, 9f * density, 9f * density, bgPaint)
        canvas.drawRoundRect(rect, 9f * density, 9f * density, borderPaint)
        canvas.drawText("8 向誤觸分佈", x0 + pw * 0.5f, 15f * density, labelPaint)

        val cx = x0 + pw * 0.5f
        val cy = ph * 0.54f
        val maxR = min(pw * 0.34f, ph * 0.34f)
        canvas.drawCircle(cx, cy, maxR, ringPaint)
        canvas.drawCircle(cx, cy, maxR * 0.5f, ringPaint)

        val maxCount = max(1, report.dirCounts.values.maxOrNull() ?: 1)
        val anglesDeg = mapOf(
            DevTouchLabAnalyzer.NeighborDir.E to 0.0,
            DevTouchLabAnalyzer.NeighborDir.SE to 45.0,
            DevTouchLabAnalyzer.NeighborDir.S to 90.0,
            DevTouchLabAnalyzer.NeighborDir.SW to 135.0,
            DevTouchLabAnalyzer.NeighborDir.W to 180.0,
            DevTouchLabAnalyzer.NeighborDir.NW to -135.0,
            DevTouchLabAnalyzer.NeighborDir.N to -90.0,
            DevTouchLabAnalyzer.NeighborDir.NE to -45.0,
        )
        for ((dir, deg) in anglesDeg) {
            val cnt = report.dirCounts[dir] ?: 0
            val rad = Math.toRadians(deg)
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            if (cnt > 0) {
                val len = maxR * (0.22f + 0.78f * (cnt.toFloat() / maxCount))
                val isDown = dir == DevTouchLabAnalyzer.NeighborDir.S ||
                    dir == DevTouchLabAnalyzer.NeighborDir.SW ||
                    dir == DevTouchLabAnalyzer.NeighborDir.SE
                canvas.drawLine(cx, cy, cx + cosA * len, cy + sinA * len, if (isDown) spokeDownPaint else spokeNormalPaint)
            }
            val lx = cx + cosA * (maxR + 13f * density)
            val ly = cy + sinA * (maxR + 13f * density) + 3f * density
            canvas.drawText("${dir.name}:$cnt", lx, ly, tinyPaint)
        }
        canvas.drawCircle(cx, cy, 3f * density, centerDotPaint)
    }

    private fun drawZoneHeatmap(canvas: Canvas, x0: Float, pw: Float, ph: Float) {
        rect.set(x0, 0f, x0 + pw, ph)
        canvas.drawRoundRect(rect, 9f * density, 9f * density, bgPaint)
        canvas.drawRoundRect(rect, 9f * density, 9f * density, borderPaint)

        val use4x4 = report.zoneStats4x4Zh.isNotEmpty()
        val zones = if (use4x4) report.zoneStats4x4Zh else report.zoneStats3x4
        val rows = if (use4x4) 4 else 3
        val cols = 4
        canvas.drawText(if (use4x4) "注音 4×4 落點殘差" else "全盤 3×4 落點殘差", x0 + pw * 0.5f, 15f * density, labelPaint)

        val pad = 7f * density
        val topY = 22f * density
        val gap = 4f * density
        val cellW = (pw - pad * 2f - gap * (cols - 1)) / cols
        val cellH = (ph - topY - pad - gap * (rows - 1)) / rows
        val vecScale = 2.6f * density

        for (z in zones) {
            val l = x0 + pad + z.col * (cellW + gap)
            val t = topY + z.row * (cellH + gap)
            rect.set(l, t, l + cellW, t + cellH)
            canvas.drawRoundRect(rect, 5f * density, 5f * density, cellPaint)
            canvas.drawRoundRect(rect, 5f * density, 5f * density, borderPaint)

            val cx = rect.centerX()
            val cy = rect.centerY()
            canvas.drawCircle(cx, cy, 2.2f * density, centerDotPaint)
            if (z.count > 0) {
                val fx = (cx + z.meanDxDp * vecScale).coerceIn(rect.left + 3f * density, rect.right - 3f * density)
                val fy = (cy + z.meanDyDp * vecScale).coerceIn(rect.top + 3f * density, rect.bottom - 3f * density)
                canvas.drawLine(cx, cy, fx, fy, arrowPaint)
                canvas.drawCircle(fx, fy, 2.8f * density, fingerDotPaint)
                canvas.drawText(
                    String.format(Locale.US, "%+.1f", z.meanDyDp),
                    cx,
                    rect.bottom - 2.5f * density,
                    tinyPaint,
                )
            }
        }
    }
}
