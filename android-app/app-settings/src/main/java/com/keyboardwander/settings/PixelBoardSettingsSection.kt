package com.keyboardwander.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.pixelboard.PixelBoardController
import com.keyboardwander.pixelboard.PixelBoardLimits
import com.keyboardwander.pixelboard.PixelPackParser
import java.util.concurrent.ExecutorService

/**
 * Hidden Developer-Mode settings section for `:pixel-board`.
 *
 * Visibility & Push Invariants:
 *  - Controls are strictly hidden until the user enters `*7533967#` on the keyboard's numeric/symbol pad.
 *  - Display (`pixelBoardEnabled`) defaults to ON (`true`) with the fixed bundled 40-item safe pack (25% independent chance).
 *  - Cloud pixel pack push checks (`ManifestUpdater.fetchAndInspectManifest(..., includePixelPacks = true)`)
 *    and verified R2 downloads are strictly gated behind the separate `pixelBoardPushEnabled` switch (default OFF)
 *    plus `pixelBoardDevUnlocked`.
 *  - All UI feedback routes through [SettingsFeedbackGuard] and guards `isFinishing || isDestroyed`.
 */
class PixelBoardSettingsSection(
    private val activity: Activity,
    initialPrefs: KeyboardWanderPrefs,
    private val ioExecutor: ExecutorService,
    private val networkExecutor: ExecutorService = ioExecutor,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val paletteProvider: () -> ImeThemePalette,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit,
) {
    companion object {
        const val REQ_IMPORT_PIXEL_PACK = 4202
        private val DURATION_STEPS_MS = intArrayOf(
            KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PACK_DEFAULT,
            1_000,
            2_000,
            3_000,
            4_000,
            5_000,
            6_000,
            8_000,
            10_000,
            15_000,
            20_000,
            30_000,
            45_000,
            60_000,
            KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT,
        )
    }

    @Volatile
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs
    private val pushSessionEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    private var suppressSwitchCallback: Boolean = false
    private var cachedCustomSummary: String? = null
    private var summaryRequestSeq: Long = 0L
    private var isCheckingPush: Boolean = false
    private val dynamicPushButtons = ArrayList<TextView>()

    private var enabledSwitch: KeyboardWanderToggleSwitch? = null
    private var pushEnabledSwitch: KeyboardWanderToggleSwitch? = null
    private var suppressPushSwitchCallback: Boolean = false
    private var durationValueTv: TextView? = null
    private var durationSeekBar: android.widget.SeekBar? = null
    private var suppressDurationSeekCallback: Boolean = false
    private var statusTv: TextView? = null
    private var pushStatusTv: TextView? = null
    private var pushListContainer: LinearLayout? = null
    private var checkPushBtn: TextView? = null

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    private fun isAlive(): Boolean = !activity.isFinishing && !activity.isDestroyed

    private fun postUi(block: () -> Unit) {
        activity.runOnUiThread {
            if (isAlive()) block()
        }
    }

    fun buildInto(parent: LinearLayout) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }

        val chancePct = PixelBoardLimits.TRIGGER_PROBABILITY_PERCENT
        val descTv = TextView(activity).apply {
            text = "開發者實驗面板（於數字鍵盤輸入 *7533967# 解鎖／切換）。一般使用者預設開啟內建 41 款 100% 原創／公有領域安全點陣動畫（每次命中關鍵字獨立 $chancePct% 機率觸發、播完停 1 秒關閉，不含商標或受保護角色 IP）。本面板之開關、雲端推播接收與 JSON 匯入皆僅限開發者模式；密碼框、裝甲態與隱身模式一律停用。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(8f))
        }
        card.addView(descTv)

        val sw = AdvancedSectionUi.addHairlineSwitchRow(
            context = activity,
            parent = card,
            title = "啟用像素白板",
            subtitle = "預設開啟；內建 41 款安全動畫（每次命中關鍵字獨立 $chancePct% 機率觸發）",
            initial = currentPrefs.pixelBoardEnabled,
            themeAppliers = themeAppliers,
        ) { enabled ->
            if (suppressSwitchCallback) return@addHairlineSwitchRow
            currentPrefs = currentPrefs.copy(pixelBoardEnabled = enabled)
            onMutatePrefs { it.copy(pixelBoardEnabled = enabled) }
            renderState()
        }
        enabledSwitch = sw

        val pushSw = AdvancedSectionUi.addHairlineSwitchRow(
            context = activity,
            parent = card,
            title = "接收雲端像素圖包推播",
            subtitle = "預設關閉（與顯示開關分離）；開啟後才檢查並下載已簽章雲端圖包",
            initial = currentPrefs.pixelBoardPushEnabled,
            themeAppliers = themeAppliers,
        ) { pushEnabled ->
            if (suppressPushSwitchCallback) return@addHairlineSwitchRow
            if (!pushEnabled) pushSessionEpoch.incrementAndGet()
            currentPrefs = currentPrefs.copy(pixelBoardPushEnabled = pushEnabled)
            onMutatePrefs { it.copy(pixelBoardPushEnabled = pushEnabled) }
            if (!pushEnabled) clearPushListViews()
            renderState()
        }
        pushEnabledSwitch = pushSw

        // Display duration control: pack default, 1s..60s curated stops, or persistent until Space tap / hide
        val durRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f), 0, dp(4f))
        }
        val durHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val durLabelTv = TextView(activity).apply {
            text = "空白鍵動畫顯示時間"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val durValTv = TextView(activity).apply {
            text = formatDurationLabel(currentPrefs.pixelBoardDurationMs)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        durationValueTv = durValTv
        durHeader.addView(
            durLabelTv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        durHeader.addView(durValTv)
        val durSeek = android.widget.SeekBar(activity).apply {
            max = DURATION_STEPS_MS.lastIndex
            progress = durationMsToProgress(currentPrefs.pixelBoardDurationMs)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    val ms = progressToDurationMs(p)
                    durationValueTv?.text = formatDurationLabel(ms)
                    if (fromUser && !suppressDurationSeekCallback) {
                        currentPrefs = currentPrefs.copy(pixelBoardDurationMs = ms)
                        onMutatePrefs { it.copy(pixelBoardDurationMs = ms) }
                    }
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        durationSeekBar = durSeek
        durRow.addView(durHeader)
        durRow.addView(durSeek)
        card.addView(durRow)

        val sTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8f), 0, dp(6f))
        }
        statusTv = sTv
        card.addView(sTv)

        card.addView(
            makeActionBtn("匯入本機 .kwpixel.json 圖包", primary = true) { launchImportPicker() },
            btnParams(),
        )
        card.addView(
            makeActionBtn("清除自訂圖包（恢復內建 41 款安全版）", primary = false) { clearCustomPack() },
            btnParams(),
        )

        val pushBtn = makeActionBtn("檢查雲端像素圖包推播", primary = false) {
            checkPixelPackUpdates()
        }
        checkPushBtn = pushBtn
        card.addView(pushBtn, btnParams())

        val pTv = TextView(activity).apply {
            text = "尚未檢查雲端像素圖包推播。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, dp(6f))
        }
        pushStatusTv = pTv
        card.addView(pTv)

        val listBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        pushListContainer = listBox
        card.addView(listBox)

        val lockBtn = makeActionBtn("隱藏開發者模式並關閉推播", primary = false) {
            pushSessionEpoch.incrementAndGet()
            currentPrefs = currentPrefs.copy(
                pixelBoardEnabled = true,
                pixelBoardPushEnabled = false,
                pixelBoardDevUnlocked = false,
            )
            onMutatePrefs {
                it.copy(
                    pixelBoardEnabled = true,
                    pixelBoardPushEnabled = false,
                    pixelBoardDevUnlocked = false,
                )
            }
            clearPushListViews()
            SettingsFeedbackGuard.showToast(
                activity,
                "已隱藏開發者模式並關閉推播接收（恢復預設內建安全圖包；可再輸入 *7533967# 開啟）",
                Toast.LENGTH_SHORT,
            )
            onVisibilityChanged(false)
        }
        card.addView(lockBtn, btnParams())

        themeAppliers.add { p ->
            descTv.setTextColor(p.appTextSecondary)
            durLabelTv.setTextColor(p.appTextPrimary)
            durValTv.setTextColor(p.accentBg)
            sTv.setTextColor(p.appTextPrimary)
            pTv.setTextColor(p.appTextSecondary)
            (card.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
            for (btn in dynamicPushButtons) {
                btn.setTextColor(p.accentText)
                (btn.background as? GradientDrawable)?.setColor(p.accentBg)
            }
        }

        parent.addView(card)
        renderState()
        refreshSummaryAsync()
    }

    private fun btnParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = dp(6f)
        }

    private fun makeActionBtn(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            setOnClickListener { onClick() }
            themeAppliers.add { p ->
                if (primary) {
                    setTextColor(p.accentText)
                    (background as? GradientDrawable)?.setColor(p.accentBg)
                } else {
                    setTextColor(p.appTextPrimary)
                    (background as? GradientDrawable)?.apply {
                        setColor(p.appBg)
                        setStroke(dp(1f), p.appBorder)
                    }
                }
            }
        }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        onVisibilityChanged(prefs.pixelBoardDevUnlocked)
        enabledSwitch?.let { sw ->
            if (sw.isChecked != prefs.pixelBoardEnabled) {
                suppressSwitchCallback = true
                try {
                    sw.isChecked = prefs.pixelBoardEnabled
                } finally {
                    suppressSwitchCallback = false
                }
            }
        }
        pushEnabledSwitch?.let { sw ->
            if (sw.isChecked != prefs.pixelBoardPushEnabled) {
                suppressPushSwitchCallback = true
                try {
                    sw.isChecked = prefs.pixelBoardPushEnabled
                } finally {
                    suppressPushSwitchCallback = false
                }
            }
        }
        if (!prefs.pixelBoardPushEnabled || !prefs.pixelBoardDevUnlocked) {
            pushSessionEpoch.incrementAndGet()
            clearPushListViews()
        }
        durationSeekBar?.let { sb ->
            val targetProgress = durationMsToProgress(prefs.pixelBoardDurationMs)
            if (sb.progress != targetProgress) {
                suppressDurationSeekCallback = true
                try {
                    sb.progress = targetProgress
                } finally {
                    suppressDurationSeekCallback = false
                }
            }
        }
        durationValueTv?.text = formatDurationLabel(prefs.pixelBoardDurationMs)
        renderState()
    }

    private fun durationMsToProgress(ms: Int): Int {
        if (ms == KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT) return DURATION_STEPS_MS.lastIndex
        if (ms <= 0) return 0
        var bestIdx = 1
        var bestDiff = Int.MAX_VALUE
        for (i in 1 until DURATION_STEPS_MS.lastIndex) {
            val d = kotlin.math.abs(DURATION_STEPS_MS[i] - ms)
            if (d < bestDiff) {
                bestDiff = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun progressToDurationMs(progress: Int): Int =
        DURATION_STEPS_MS[progress.coerceIn(0, DURATION_STEPS_MS.lastIndex)]

    private fun formatDurationLabel(ms: Int): String = when {
        ms == KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT -> "常駐（按空白鍵或收合結束）"
        ms <= 0 -> "播完停 1 秒關閉"
        ms % 1000 == 0 -> "${ms / 1000} 秒"
        else -> String.format(java.util.Locale.US, "%.1f 秒", ms / 1000.0)
    }

    fun refreshSummaryAsync() {
        val seq = ++summaryRequestSeq
        val appCtx = activity.applicationContext
        ioExecutor.execute {
            val summary = PixelBoardController.readCustomPackSummary(appCtx)
            postUi {
                if (seq != summaryRequestSeq) return@postUi
                cachedCustomSummary = summary
                renderState()
            }
        }
    }

    private fun clearPushListViews() {
        dynamicPushButtons.clear()
        pushListContainer?.removeAllViews()
    }

    private fun renderState() {
        val prefs = currentPrefs
        val customSummary = cachedCustomSummary
        val pushLabel = if (prefs.pixelBoardPushEnabled) "推播開" else "推播關"
        val chancePct = PixelBoardLimits.TRIGGER_PROBABILITY_PERCENT
        statusTv?.text = if (customSummary != null) {
            "目前狀態：${if (prefs.pixelBoardEnabled) "已啟用" else "已暫停"}（$pushLabel · $chancePct% 機率）· 自訂圖包已載入：$customSummary"
        } else {
            "目前狀態：${if (prefs.pixelBoardEnabled) "已啟用" else "已暫停"}（$pushLabel · $chancePct% 機率）· 僅使用內建 41 款安全點陣動畫（無商標／IP 風險）"
        }
        checkPushBtn?.isEnabled = !isCheckingPush
        checkPushBtn?.alpha = if (prefs.pixelBoardPushEnabled && !isCheckingPush) 1f else 0.5f
    }

    private fun launchImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        runCatching { activity.startActivityForResult(intent, REQ_IMPORT_PIXEL_PACK) }
            .onFailure {
                SettingsFeedbackGuard.showToast(activity, "無法開啟檔案選取器", Toast.LENGTH_SHORT)
            }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_IMPORT_PIXEL_PACK || resultCode != Activity.RESULT_OK) return
        val uri: Uri = data?.data ?: return
        val appCtx = activity.applicationContext
        ioExecutor.execute {
            val raw = runCatching {
                appCtx.contentResolver.openInputStream(uri)?.use { ins ->
                    val buf = ByteArray(PixelBoardLimits.MAX_PACK_BYTES + 1)
                    var total = 0
                    while (total < buf.size) {
                        val n = ins.read(buf, total, buf.size - total)
                        if (n <= 0) break
                        total += n
                    }
                    if (total > PixelBoardLimits.MAX_PACK_BYTES) return@use null
                    String(buf, 0, total, Charsets.UTF_8)
                }
            }.getOrNull()

            if (raw == null) {
                postUi {
                    SettingsFeedbackGuard.showToast(
                        activity,
                        "讀取失敗或檔案超過 1 MiB 安全上限",
                        Toast.LENGTH_LONG,
                    )
                }
                return@execute
            }

            val parsed = PixelPackParser.parse(raw)
            if (parsed.pack == null) {
                postUi {
                    SettingsFeedbackGuard.showToast(
                        activity,
                        "格式驗證失敗：${parsed.error}",
                        Toast.LENGTH_LONG,
                    )
                }
                return@execute
            }

            val saved = PixelBoardController.writeCustomPackAtomic(appCtx, raw)
            postUi {
                if (saved) {
                    SettingsFeedbackGuard.showToast(
                        activity,
                        "已匯入像素圖包：${parsed.pack!!.title}（${parsed.pack!!.items.size} 組）",
                        Toast.LENGTH_LONG,
                    )
                } else {
                    SettingsFeedbackGuard.showToast(activity, "寫入自訂圖包失敗", Toast.LENGTH_SHORT)
                }
                refreshSummaryAsync()
            }
        }
    }

    private fun clearCustomPack() {
        val appCtx = activity.applicationContext
        ioExecutor.execute {
            runCatching { PixelBoardController.customPackFile(appCtx).delete() }
            postUi {
                SettingsFeedbackGuard.showToast(
                    activity,
                    "已清除自訂圖包，恢復內建 41 款安全點陣動畫",
                    Toast.LENGTH_SHORT,
                )
                refreshSummaryAsync()
            }
        }
    }

    private fun checkPixelPackUpdates() {
        val prefs = currentPrefs
        if (!prefs.pixelBoardDevUnlocked || !prefs.pixelBoardPushEnabled) {
            clearPushListViews()
            pushStatusTv?.text = "雲端像素圖包推播目前為關閉狀態，已依規定略過所有推播檢查。"
            SettingsFeedbackGuard.showToast(
                activity,
                "請先開啟「接收雲端像素圖包推播」",
                Toast.LENGTH_SHORT,
            )
            return
        }
        if (isCheckingPush) return
        isCheckingPush = true
        clearPushListViews()
        pushStatusTv?.text = "正在檢查已簽章的雲端像素圖包清單…"
        renderState()
        val appCtx = activity.applicationContext
        networkExecutor.execute {
            val res = ManifestUpdater.fetchAndInspectManifest(
                context = appCtx,
                includePixelPacks = true,
            )
            postUi {
                isCheckingPush = false
                renderState()
                if (!currentPrefs.pixelBoardDevUnlocked || !currentPrefs.pixelBoardPushEnabled) {
                    clearPushListViews()
                    pushStatusTv?.text = "雲端推播開關已關閉，已略過此次推播結果。"
                    return@postUi
                }
                if (res.pixelPacks.isEmpty()) {
                    pushStatusTv?.text = "${res.message}\n（目前無新的已核驗像素圖包推播）"
                    return@postUi
                }
                pushStatusTv?.text = "收到 ${res.pixelPacks.size} 個已通過雙簽核驗的像素圖包："
                renderPushEntries(res.pixelPacks)
            }
        }
    }

    private fun renderPushEntries(entries: List<ManifestUpdater.PixelPackManifestEntry>) {
        val box = pushListContainer ?: return
        clearPushListViews()
        val p = paletteProvider()
        for (entry in entries) {
            val btn = TextView(activity).apply {
                text = "下載並套用：${entry.title}（${entry.packId} v${entry.version}）"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                setTextColor(p.accentText)
                background = GradientDrawable().apply {
                    cornerRadius = dp(8f).toFloat()
                    setColor(p.accentBg)
                }
                setOnClickListener { downloadAndInstallEntry(entry, this) }
            }
            dynamicPushButtons.add(btn)
            box.addView(btn, btnParams())
        }
    }

    private fun downloadAndInstallEntry(entry: ManifestUpdater.PixelPackManifestEntry, btn: TextView) {
        val prefs = currentPrefs
        if (!prefs.pixelBoardDevUnlocked || !prefs.pixelBoardPushEnabled) return
        val startEpoch = pushSessionEpoch.get()
        btn.isEnabled = false
        btn.text = "下載與雜湊校驗中…"
        val appCtx = activity.applicationContext
        networkExecutor.execute {
            val isStillAuthorized: () -> Boolean = {
                startEpoch == pushSessionEpoch.get() &&
                    currentPrefs.pixelBoardDevUnlocked &&
                    currentPrefs.pixelBoardPushEnabled
            }
            val raw = if (isStillAuthorized()) {
                ManifestUpdater.downloadAndVerifyPixelPack(appCtx, entry)
            } else {
                null
            }
            val parsed = raw?.let { PixelPackParser.parse(it) }
            val saved = if (raw != null && parsed?.pack != null) {
                PixelBoardController.writeCustomPackAtomic(appCtx, raw, shouldCommit = isStillAuthorized)
            } else {
                false
            }
            val abortedByToggle = !isStillAuthorized()
            postUi {
                btn.isEnabled = true
                if (abortedByToggle || !currentPrefs.pixelBoardDevUnlocked || !currentPrefs.pixelBoardPushEnabled) {
                    clearPushListViews()
                    pushStatusTv?.text = "雲端推播開關已於下載期間關閉，已取消套用雲端圖包。"
                    return@postUi
                }
                if (saved && parsed?.pack != null) {
                    btn.text = "已套用：${parsed.pack!!.title}"
                    SettingsFeedbackGuard.showToast(
                        activity,
                        "已驗證並套用雲端圖包：${parsed.pack!!.title}",
                        Toast.LENGTH_LONG,
                    )
                    refreshSummaryAsync()
                } else {
                    btn.text = "校驗失敗，點此重試：${entry.packId}"
                    SettingsFeedbackGuard.showToast(
                        activity,
                        "圖包下載或 SHA-512／BLAKE3／格式校驗失敗，已拒收",
                        Toast.LENGTH_LONG,
                    )
                }
            }
        }
    }
}
