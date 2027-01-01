package com.keyboardwander.settings

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure JVM-testable math for split-hand & 12-zone (3x4) 2D bilinear touch offset calibration.
 * Zero user text, zero keystrokes, 100% local numeric geometry.
 */
internal object TouchBiasMath {
    const val MAX_SAMPLE_DEVIATION_DP = 24f
    // Shrinkage damping + safe auto-calibration cap (±4.0 dp) prevent small-sample noise while
    // allowing genuine lower-row thumb parallax to calibrate fully (manual sliders allow ±6.0 dp).
    const val AUTO_CAL_DAMPING = 0.75
    const val AUTO_CAL_MAX_HALF_DP = 8
    // 3 taps per zone (2 distinct keys + 1 intentional repeat of the same key) = 36 taps per layout,
    // improving per-key & per-zone average stability (72 total samples across Zhuyin + English).
    const val TAPS_PER_ZONE = 3
    const val TOTAL_CALIBRATION_STEPS = KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES * TAPS_PER_ZONE

    data class SpatialCalibrationResult(
        val gridHalfDp24: IntArray, // 12 zones * 2 (dx, dy) in half-dp (-5..+5 auto-calibrated)
        val avgLeftXHalfDp: Int,
        val avgLeftYHalfDp: Int,
        val avgRightXHalfDp: Int,
        val avgRightYHalfDp: Int,
    )

    fun applyAutoCalibrationDamping(rawHalfDp: Int): Int {
        val damped = (rawHalfDp * AUTO_CAL_DAMPING).roundToInt()
        return damped.coerceIn(-AUTO_CAL_MAX_HALF_DP, AUTO_CAL_MAX_HALF_DP)
    }

    fun isValidTapSample(dxPx: Float, dyPx: Float, density: Float): Boolean {
        if (density <= 0f) return false
        val distDp = hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat() / density
        return distDp <= MAX_SAMPLE_DEVIATION_DP
    }

    /**
     * Converts compensation delta samples `(targetCoord - tapCoord)` in pixels into a clamped
     * 0.5 dp integer step (`-8..+8`, i.e., `-4.0..+4.0 dp`), using a 1-each-end trimmed mean
     * when `>= 4` samples are provided to reject accidental slips.
     */
    fun computeTrimmedMeanHalfDp(deltasPx: FloatArray, density: Float): Int {
        if (deltasPx.isEmpty() || density <= 0f) return 0
        val sorted = deltasPx.copyOf().apply { sort() }
        val start = if (sorted.size >= 4) 1 else 0
        val end = if (sorted.size >= 4) sorted.size - 1 else sorted.size
        var sum = 0.0
        var count = 0
        for (i in start until end) {
            sum += sorted[i].toDouble()
            count++
        }
        if (count == 0) return 0
        val meanDp = (sum / count.toDouble()) / density.toDouble()
        val halfDp = (meanDp * 2.0).roundToInt()
        return halfDp.coerceIn(
            KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP,
            KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP,
        )
    }

    /**
     * Computes all 12 spatial anchor points (`3 rows x 4 cols`) from per-zone compensation deltas
     * `(targetCenter - tapCoord)` in pixels, plus summary left-half and right-half averages.
     */
    fun computeZoneGridHalfDp(
        zoneDxSamples: Array<FloatArray>,
        zoneDySamples: Array<FloatArray>,
        density: Float,
    ): SpatialCalibrationResult {
        val zones = KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES
        val grid = IntArray(zones * 2)
        var lxSum = 0; var lySum = 0; var lCnt = 0
        var rxSum = 0; var rySum = 0; var rCnt = 0
        for (z in 0 until zones) {
            val dxSamples = zoneDxSamples.getOrNull(z) ?: FloatArray(0)
            val dySamples = zoneDySamples.getOrNull(z) ?: FloatArray(0)
            val dxHalf = applyAutoCalibrationDamping(computeTrimmedMeanHalfDp(dxSamples, density))
            val dyHalf = applyAutoCalibrationDamping(computeTrimmedMeanHalfDp(dySamples, density))
            grid[z * 2] = dxHalf
            grid[z * 2 + 1] = dyHalf
            val col = z % KeyboardWanderPrefs.TOUCH_BIAS_GRID_COLS
            if (col < 2) {
                lxSum += dxHalf; lySum += dyHalf; lCnt++
            } else {
                rxSum += dxHalf; rySum += dyHalf; rCnt++
            }
        }
        val avgLx = if (lCnt > 0) (lxSum.toDouble() / lCnt).roundToInt() else 0
        val avgLy = if (lCnt > 0) (lySum.toDouble() / lCnt).roundToInt() else 0
        val avgRx = if (rCnt > 0) (rxSum.toDouble() / rCnt).roundToInt() else 0
        val avgRy = if (rCnt > 0) (rySum.toDouble() / rCnt).roundToInt() else 0
        return SpatialCalibrationResult(
            gridHalfDp24 = grid,
            avgLeftXHalfDp = avgLx.coerceIn(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP),
            avgLeftYHalfDp = avgLy.coerceIn(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP),
            avgRightXHalfDp = avgRx.coerceIn(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP),
            avgRightYHalfDp = avgRy.coerceIn(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP),
        )
    }

    fun shouldShowFirstTimeCalibrationPrompt(
        prefs: KeyboardWanderPrefs,
        imeEnabledAndSelected: Boolean = true,
    ): Boolean {
        if (!imeEnabledAndSelected) return false
        if (prefs.touchBiasPromptDismissed) return false
        if (KeyboardWanderPrefs.parseTouchBiasGridHalfDp(prefs.touchBiasGridHalfDp) != null) return false
        if (prefs.touchBiasLeftXHalfDp != 0 || prefs.touchBiasLeftYHalfDp != 0 ||
            prefs.touchBiasRightXHalfDp != 0 || prefs.touchBiasRightYHalfDp != 0
        ) {
            return false
        }
        return true
    }

    fun presetModeOf(prefs: KeyboardWanderPrefs): Int = when {
        KeyboardWanderPrefs.parseTouchBiasGridHalfDp(prefs.touchBiasGridHalfDp) != null -> 2
        prefs.touchBiasLeftXHalfDp == 0 &&
            prefs.touchBiasLeftYHalfDp == 0 &&
            prefs.touchBiasRightXHalfDp == 0 &&
            prefs.touchBiasRightYHalfDp == 0 -> 0
        prefs.touchBiasLeftXHalfDp == KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_X &&
            prefs.touchBiasLeftYHalfDp == KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_Y &&
            prefs.touchBiasRightXHalfDp == KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_X &&
            prefs.touchBiasRightYHalfDp == KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_Y -> 1
        else -> 2
    }

    fun localizedZoneLabel(raw: String): String = when (raw) {
        "最上·最左區" -> AppI18n.t("touch.zone.0_0", "最上·最左區")
        "最上·左中區" -> AppI18n.t("touch.zone.0_1", "最上·左中區")
        "最上·右中區" -> AppI18n.t("touch.zone.0_2", "最上·右中區")
        "最上·最右區" -> AppI18n.t("touch.zone.0_3", "最上·最右區")
        "中排·最左區" -> AppI18n.t("touch.zone.1_0", "中排·最左區")
        "中排·左中區" -> AppI18n.t("touch.zone.1_1", "中排·左中區")
        "中排·右中區" -> AppI18n.t("touch.zone.1_2", "中排·右中區")
        "中排·最右區" -> AppI18n.t("touch.zone.1_3", "中排·最右區")
        "最下·最左區" -> AppI18n.t("touch.zone.2_0", "最下·最左區")
        "最下·左中區" -> AppI18n.t("touch.zone.2_1", "最下·左中區")
        "最下·右中區" -> AppI18n.t("touch.zone.2_2", "最下·右中區")
        "最下·最右區" -> AppI18n.t("touch.zone.2_3", "最下·最右區")
        else -> raw
    }

    fun formatAxisX(halfDp: Int): String = when {
        halfDp == 0 -> AppI18n.t("touch.axis.center", "正中 (0 dp)")
        halfDp < 0 -> AppI18n.tf(
            "touch.axis.left",
            "← 往左補 {dp} dp",
            "dp" to String.format(Locale.US, "%.1f", abs(halfDp) * 0.5),
        )
        else -> AppI18n.tf(
            "touch.axis.right",
            "往右補 {dp} dp →",
            "dp" to String.format(Locale.US, "%.1f", halfDp * 0.5),
        )
    }

    fun formatAxisY(halfDp: Int): String = when {
        halfDp == 0 -> AppI18n.t("touch.axis.center", "正中 (0 dp)")
        halfDp < 0 -> AppI18n.tf(
            "touch.axis.up",
            "↑ 往上補 {dp} dp",
            "dp" to String.format(Locale.US, "%.1f", abs(halfDp) * 0.5),
        )
        else -> AppI18n.tf(
            "touch.axis.down",
            "↓ 往下補 {dp} dp",
            "dp" to String.format(Locale.US, "%.1f", halfDp * 0.5),
        )
    }

    fun formatCompactPair(xHalfDp: Int, yHalfDp: Int): String {
        if (xHalfDp == 0 && yHalfDp == 0) return AppI18n.t("touch.pair.center", "正中 0 dp")
        val xStr = when {
            xHalfDp < 0 -> AppI18n.tf("touch.pair.left", "左{dp}", "dp" to String.format(Locale.US, "%.1f", abs(xHalfDp) * 0.5))
            xHalfDp > 0 -> AppI18n.tf("touch.pair.right", "右{dp}", "dp" to String.format(Locale.US, "%.1f", xHalfDp * 0.5))
            else -> AppI18n.t("touch.pair.h0", "橫0")
        }
        val yStr = when {
            yHalfDp < 0 -> AppI18n.tf("touch.pair.up", "上{dp}", "dp" to String.format(Locale.US, "%.1f", abs(yHalfDp) * 0.5))
            yHalfDp > 0 -> AppI18n.tf("touch.pair.down", "下{dp}", "dp" to String.format(Locale.US, "%.1f", yHalfDp * 0.5))
            else -> AppI18n.t("touch.pair.v0", "縱0")
        }
        return "$xStr · $yStr dp"
    }

    fun mergeZoneSamples(
        a: Array<FloatArray>,
        b: Array<FloatArray>,
    ): Array<FloatArray> {
        val zones = KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES
        return Array(zones) { z ->
            val sa = a.getOrNull(z) ?: FloatArray(0)
            val sb = b.getOrNull(z) ?: FloatArray(0)
            if (sa.isEmpty()) sb.copyOf()
            else if (sb.isEmpty()) sa.copyOf()
            else FloatArray(sa.size + sb.size).also { out ->
                sa.copyInto(out, 0)
                sb.copyInto(out, sa.size)
            }
        }
    }

    fun formatDualModeTabLabel(isEnglish: Boolean, done: Boolean): String {
        val base = if (isEnglish) {
            AppI18n.t("touch.tab.en", "② 英文 QWERTY")
        } else {
            AppI18n.t("touch.tab.zh", "① 注音 4×10")
        }
        return if (done) {
            AppI18n.tf("touch.tab.done", "{base}  ✓已測", "base" to base)
        } else {
            AppI18n.tf("touch.tab.pending", "{base}（待測）", "base" to base)
        }
    }

    fun formatDualProgressBadge(zhDone: Boolean, enDone: Boolean): String = when {
        zhDone && enDone -> AppI18n.t("touch.progress.both", "✓ 進度 2/2：注音＋英文皆已完成！請點「套用」")
        zhDone -> AppI18n.t("touch.progress.zh_only", "★ 進度 1/2：注音已完成！請點「② 英文 QWERTY」繼續測試第 2 種鍵盤")
        enDone -> AppI18n.t("touch.progress.en_only", "★ 進度 1/2：英文已完成！請點「① 注音 4×10」補測第 2 種鍵盤")
        else -> AppI18n.t("touch.progress.none", "★ 需測試 2 種鍵盤（0/2）：請依序完成 ① 注音 4×10 ＋ ② 英文 QWERTY")
    }

    /**
     * Picks 2 distinct keys from each of the 12 spatial zone pools and intentionally repeats one
     * of them a second time (3 taps/zone = 36 taps total) so each button's natural tap center is
     * averaged more reliably, then shuffles across the entire keyboard without left/right hand splits.
     */
    fun <T> buildRandomizedZoneSteps(
        zonePools: List<List<T>>,
        zoneOf: (T) -> Int,
        random: Random = Random.Default,
    ): List<T> {
        val selected = ArrayList<T>(zonePools.size * TAPS_PER_ZONE)
        for (pool in zonePools) {
            if (pool.isEmpty()) continue
            val picked = pool.shuffled(random)
            val first = picked[0]
            val second = if (picked.size >= 2) picked[1] else first
            selected.add(first)
            selected.add(second)
            selected.add(first) // Intentional 2nd tap on the same key (separated by full-keyboard shuffle)
        }
        return shuffleFullKeyboardSteps(selected, zoneOf = zoneOf, random = random)
    }

    /**
     * Randomly shuffles all calibration steps across the entire keyboard (all 12 zones mixed,
     * never split into left-hand vs right-hand phases) so left-handed, right-handed, and
     * asymmetric thumb habits are classified naturally per spatial zone.
     * Avoids consecutive taps falling in the exact same spatial zone whenever possible.
     */
    fun <T> shuffleFullKeyboardSteps(
        steps: List<T>,
        zoneOf: (T) -> Int,
        random: Random = Random.Default,
    ): List<T> {
        if (steps.size <= 1) return steps
        fun countAdjacentSameZone(list: List<T>): Int {
            var count = 0
            for (i in 1 until list.size) {
                if (zoneOf(list[i]) == zoneOf(list[i - 1])) count++
            }
            return count
        }

        var best = steps.shuffled(random)
        var bestAdj = countAdjacentSameZone(best)
        if (bestAdj == 0) return best

        for (attempt in 0 until 24) {
            val candidate = steps.shuffled(random)
            val adj = countAdjacentSameZone(candidate)
            if (adj < bestAdj) {
                best = candidate
                bestAdj = adj
                if (adj == 0) return best
            }
        }

        if (bestAdj > 0) {
            val arr = best.toMutableList()
            for (i in 1 until arr.size) {
                if (zoneOf(arr[i]) == zoneOf(arr[i - 1])) {
                    val zI = zoneOf(arr[i])
                    for (j in arr.indices) {
                        if (j == i || j == i - 1) continue
                        val zJ = zoneOf(arr[j])
                        val okAtI = zJ != zoneOf(arr[i - 1]) && (i + 1 >= arr.size || zJ != zoneOf(arr[i + 1]))
                        val okAtJ = (j == 0 || zI != zoneOf(arr[j - 1])) && (j + 1 >= arr.size || zI != zoneOf(arr[j + 1]))
                        if (okAtI && okAtJ) {
                            val tmp = arr[i]
                            arr[i] = arr[j]
                            arr[j] = tmp
                            break
                        }
                    }
                }
            }
            best = arr
        }
        return best
    }

    /** Formats the bright top tutorial headline & step-by-step key prompt for the 1:1 wizard. */
    fun formatGuideHeadline(stepIdx: Int, totalSteps: Int, badTap: Boolean, done: Boolean): String = when {
        done -> AppI18n.tf(
            "touch.guide.done",
            "✓ 此鍵盤 {total} 點隨機智慧檢測完成！請依上方提示完成第 2 種或套用",
            "total" to totalSteps,
        )
        badTap -> AppI18n.t("touch.guide.bad_tap", "⚠ 偏離發光按鍵太遠，這下未計入，請重按閃亮按鍵！")
        else -> AppI18n.t("touch.guide.prompt", "★ 智慧檢測：不限左右手，請依平常習慣自然點擊發光鍵！")
    }

    fun formatStepPrompt(
        stepIdx: Int,
        totalSteps: Int,
        targetLabel: String,
        zoneLabel: String,
        badTap: Boolean,
        done: Boolean,
    ): String {
        val displayKey = if (targetLabel.isNotBlank()) {
            AppI18n.tf("touch.step.quoted_key", "「{key}」", "key" to targetLabel)
        } else {
            AppI18n.t("touch.step.glow_key", "閃亮按鍵")
        }
        val locZone = localizedZoneLabel(zoneLabel)
        return when {
            done -> AppI18n.tf(
                "touch.step.done",
                "已完成全鍵盤 {total} 下隨機檢測，確認無誤後即可套用",
                "total" to totalSteps,
            )
            badTap -> AppI18n.tf(
                "touch.step.bad_tap",
                "請自然點擊 {key} 鍵（{zone} · 第 {step}/{total} 下）",
                "key" to displayKey,
                "zone" to locZone,
                "step" to (stepIdx + 1),
                "total" to totalSteps,
            )
            else -> AppI18n.tf(
                "touch.step.normal",
                "第 {step}/{total} 下 → 請自然點擊 {key} 鍵（{zone}）",
                "step" to (stepIdx + 1),
                "total" to totalSteps,
                "key" to displayKey,
                "zone" to locZone,
            )
        }
    }
}

/**
 * Modular Split-Hand & 12-Zone Spatial Touch Offset Compensation card +
 * 1:1 Bottom-Anchored Full-Keyboard Calibration Wizard (Zhuyin 4x10 & English QWERTY).
 */
internal class TouchBiasCalibrationSection(
    private val context: Context,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
) {
    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

    private data class PresetModeButtonHolder(
        val container: LinearLayout,
        val titleTv: TextView,
        val descTv: TextView,
    )

    private val presetBtns = ArrayList<PresetModeButtonHolder>(3)
    private var modeBadgeTv: TextView? = null
    private var visualizer: DualTouchBiasVisualizerView? = null
    private var suppressSeekCallback = false
    private var leftXSeek: SeekBar? = null
    private var leftYSeek: SeekBar? = null
    private var rightXSeek: SeekBar? = null
    private var rightYSeek: SeekBar? = null
    private var leftXValTv: TextView? = null
    private var leftYValTv: TextView? = null
    private var rightXValTv: TextView? = null
    private var rightYValTv: TextView? = null
    private var currentPalette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    fun buildInto(parent: LinearLayout) {
        val initial = prefsProvider()
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            clipChildren = false
            clipToPadding = false
        }

        val titleTv = TextView(context).apply {
            text = AppI18n.t("touch.card.title", "鍵盤感應區智慧檢測與觸控補償（0.5 dp 細調）")
            tag = "鍵盤感應區智慧檢測"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(context).apply {
            text = AppI18n.t(
                "touch.card.sub",
                "涵蓋「最左／左中／右中／最右 × 最上／中排／最下」共 12 個區域平滑雙線性補償；智慧檢測採全鍵盤隨機出題、不限左右手，自動依您的慣用手與打字習慣分類落點視差。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(3f), 0, dp(6f))
        }
        val badgeTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4f))
        }
        val presetGuideTv = TextView(context).apply {
            text = AppI18n.t("touch.card.preset_guide", "選擇補償模式（點擊即時切換，或點右側「智慧檢測」開始全盤實測）：")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2f), 0, dp(5f))
        }
        modeBadgeTv = badgeTv
        card.addView(titleTv)
        card.addView(subTv)
        card.addView(badgeTv)
        card.addView(presetGuideTv)

        // 3-Mode Tactile Preset & Smart-Detection Button Bar
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val presetSpecs = listOf(
            AppI18n.t("touch.preset.center", "標準正中") to AppI18n.t("touch.preset.center_desc", "歸零 0 dp\n關閉補償"),
            AppI18n.t("touch.preset.thumb", "雙拇指人因") to AppI18n.t("touch.preset.thumb_desc", "分排漸進\n↑ 往上補 2.0 dp"),
            AppI18n.t("touch.preset.detect", "智慧檢測 ▸") to AppI18n.t("touch.preset.detect_desc", "12 區實測\n自動分類落點"),
        )
        presetSpecs.forEachIndexed { idx, (label, desc) ->
            val btnTitle = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val btnDesc = TextView(context).apply {
                text = desc
                gravity = Gravity.CENTER
                maxLines = 2
                setLineSpacing(dp(1f).toFloat(), 1f)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                setPadding(0, dp(3f), 0, 0)
            }
            val btnBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(64f)
                setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
                background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                isClickable = true
                isFocusable = true
                addView(btnTitle)
                addView(btnDesc)
                setOnClickListener {
                    when (idx) {
                        0 -> applySimpleBiasValues(0, 0, 0, 0)
                        1 -> applySimpleBiasValues(
                            KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_X,
                            KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_Y,
                            KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_X,
                            KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_Y,
                        )
                        else -> launchFullKeyboardCalibrationDialog()
                    }
                }
            }
            presetBtns.add(PresetModeButtonHolder(btnBox, btnTitle, btnDesc))
            presetRow.addView(
                btnBox,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 2) marginEnd = dp(6f)
                },
            )
        }
        card.addView(
            presetRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8f) },
        )

        // Live Dual Bullseye / 12-Zone Spatial Vector Visualizer
        val viz = DualTouchBiasVisualizerView(context)
        visualizer = viz
        card.addView(
            viz,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(132f),
            ).apply { bottomMargin = dp(8f) },
        )

        // 1:1 Bottom-Anchored Full-Keyboard 12-Zone Smart Detection Button
        val calibrateBtn = TextView(context).apply {
            text = AppI18n.t("touch.btn.start_detect", "開始 1:1 全鍵盤智慧檢測（隨機出題 · 注音 ＋ 英文）")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener { launchFullKeyboardCalibrationDialog() }
        }
        card.addView(
            calibrateBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8f) },
        )

        // 4 Quick Manual Fine-Tune Sliders (-4.0 .. +4.0 dp, step 0.5 dp => SeekBar 0..16)
        val (lxSeek, lxVal) = addBiasSlider(
            parent = card,
            label = AppI18n.t("touch.slider.left_x", "左半區 · 水平補償（指腹偏右時往左補）"),
            isHorizontal = true,
            initialHalfDp = initial.touchBiasLeftXHalfDp,
            anchorTag = "左半區 · 水平補償",
        ) { v ->
            val cur = prefsProvider()
            applySimpleBiasValues(v, cur.touchBiasLeftYHalfDp, cur.touchBiasRightXHalfDp, cur.touchBiasRightYHalfDp)
        }
        leftXSeek = lxSeek
        leftXValTv = lxVal

        val (lySeek, lyVal) = addBiasSlider(
            parent = card,
            label = AppI18n.t("touch.slider.left_y", "左半區 · 垂直補償（常按到下方鍵請往左調 ↑）"),
            isHorizontal = false,
            initialHalfDp = initial.touchBiasLeftYHalfDp,
            anchorTag = "左半區 · 垂直補償",
        ) { v ->
            val cur = prefsProvider()
            applySimpleBiasValues(cur.touchBiasLeftXHalfDp, v, cur.touchBiasRightXHalfDp, cur.touchBiasRightYHalfDp)
        }
        leftYSeek = lySeek
        leftYValTv = lyVal

        val (rxSeek, rxVal) = addBiasSlider(
            parent = card,
            label = AppI18n.t("touch.slider.right_x", "右半區 · 水平補償（指腹偏左時往右補）"),
            isHorizontal = true,
            initialHalfDp = initial.touchBiasRightXHalfDp,
            anchorTag = "右半區 · 水平補償",
        ) { v ->
            val cur = prefsProvider()
            applySimpleBiasValues(cur.touchBiasLeftXHalfDp, cur.touchBiasLeftYHalfDp, v, cur.touchBiasRightYHalfDp)
        }
        rightXSeek = rxSeek
        rightXValTv = rxVal

        val (rySeek, ryVal) = addBiasSlider(
            parent = card,
            label = AppI18n.t("touch.slider.right_y", "右半區 · 垂直補償（常按到下方鍵請往左調 ↑）"),
            isHorizontal = false,
            initialHalfDp = initial.touchBiasRightYHalfDp,
            anchorTag = "右半區 · 垂直補償",
        ) { v ->
            val cur = prefsProvider()
            applySimpleBiasValues(cur.touchBiasLeftXHalfDp, cur.touchBiasLeftYHalfDp, cur.touchBiasRightXHalfDp, v)
        }
        rightYSeek = rySeek
        rightYValTv = ryVal

        themeAppliers.add { p ->
            currentPalette = p
            titleTv.setTextColor(p.appTextPrimary)
            subTv.setTextColor(p.appTextSecondary)
            badgeTv.setTextColor(p.accentBg)
            presetGuideTv.setTextColor(p.appTextSecondary)
            (card.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
            calibrateBtn.setTextColor(p.accentText)
            (calibrateBtn.background as? GradientDrawable)?.setColor(p.accentBg)
            viz.applyTheme(p)
            updatePresetHighlight(prefsProvider())
        }

        parent.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6f)
                bottomMargin = dp(8f)
            },
        )
        renderPrefs(initial)
    }

    private fun addBiasSlider(
        parent: LinearLayout,
        label: String,
        isHorizontal: Boolean,
        initialHalfDp: Int,
        anchorTag: String = label,
        onCommit: (Int) -> Unit,
    ): Pair<SeekBar, TextView> {
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, 0)
        }
        val lblTv = TextView(context).apply {
            text = label
            tag = anchorTag
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }
        val valTv = TextView(context).apply {
            text = if (isHorizontal) TouchBiasMath.formatAxisX(initialHalfDp) else TouchBiasMath.formatAxisY(initialHalfDp)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(lblTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(valTv)

        val sb = SeekBar(context).apply {
            max = KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP - KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP
            progress = (initialHalfDp - KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP).coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val halfDp = progress + KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP
                    valTv.text = if (isHorizontal) TouchBiasMath.formatAxisX(halfDp) else TouchBiasMath.formatAxisY(halfDp)
                    if (fromUser && !suppressSeekCallback) {
                        val cur = prefsProvider()
                        val lx = if (seekBar === leftXSeek) halfDp else cur.touchBiasLeftXHalfDp
                        val ly = if (seekBar === leftYSeek) halfDp else cur.touchBiasLeftYHalfDp
                        val rx = if (seekBar === rightXSeek) halfDp else cur.touchBiasRightXHalfDp
                        val ry = if (seekBar === rightYSeek) halfDp else cur.touchBiasRightYHalfDp
                        visualizer?.updateSimpleBias(lx, ly, rx, ry)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (suppressSeekCallback) return
                    val halfDp = (seekBar?.progress ?: 8) + KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP
                    onCommit(halfDp)
                }
            })
        }
        themeAppliers.add { p ->
            lblTv.setTextColor(p.appTextPrimary)
            valTv.setTextColor(p.accentBg)
        }
        parent.addView(header)
        parent.addView(sb)
        return sb to valTv
    }

    private fun applySimpleBiasValues(lx: Int, ly: Int, rx: Int, ry: Int) {
        onMutatePrefs {
            it.copy(
                touchBiasLeftXHalfDp = lx,
                touchBiasLeftYHalfDp = ly,
                touchBiasRightXHalfDp = rx,
                touchBiasRightYHalfDp = ry,
                touchBiasGridHalfDp = "",
                touchBiasPromptDismissed = true,
            )
        }
        renderPrefs(
            prefsProvider().copy(
                touchBiasLeftXHalfDp = lx,
                touchBiasLeftYHalfDp = ly,
                touchBiasRightXHalfDp = rx,
                touchBiasRightYHalfDp = ry,
                touchBiasGridHalfDp = "",
                touchBiasPromptDismissed = true,
            ),
        )
    }

    private fun applySpatialGridResult(res: TouchBiasMath.SpatialCalibrationResult) {
        onMutatePrefs { applySpatialResultToPrefs(it, res) }
        renderPrefs(applySpatialResultToPrefs(prefsProvider(), res))
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        suppressSeekCallback = true
        try {
            val offset = -KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP
            val maxProgress = KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP - KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP
            leftXSeek?.progress = (prefs.touchBiasLeftXHalfDp + offset).coerceIn(0, maxProgress)
            leftYSeek?.progress = (prefs.touchBiasLeftYHalfDp + offset).coerceIn(0, maxProgress)
            rightXSeek?.progress = (prefs.touchBiasRightXHalfDp + offset).coerceIn(0, maxProgress)
            rightYSeek?.progress = (prefs.touchBiasRightYHalfDp + offset).coerceIn(0, maxProgress)
            leftXValTv?.text = TouchBiasMath.formatAxisX(prefs.touchBiasLeftXHalfDp)
            leftYValTv?.text = TouchBiasMath.formatAxisY(prefs.touchBiasLeftYHalfDp)
            rightXValTv?.text = TouchBiasMath.formatAxisX(prefs.touchBiasRightXHalfDp)
            rightYValTv?.text = TouchBiasMath.formatAxisY(prefs.touchBiasRightYHalfDp)

            val parsedGrid = KeyboardWanderPrefs.parseTouchBiasGridHalfDp(prefs.touchBiasGridHalfDp)
            if (parsedGrid != null) {
                modeBadgeTv?.text = AppI18n.t(
                    "touch.mode.spatial",
                    "目前啟用：智慧檢測 12 區雙線性補償（最左/左中/右中/最右 × 上/中/下）· 拖動下方滑桿可改回簡易 4 軸",
                )
                visualizer?.updateSpatialGrid(parsedGrid)
            } else {
                modeBadgeTv?.text = when (TouchBiasMath.presetModeOf(prefs)) {
                    0 -> AppI18n.t("touch.mode.center", "目前狀態：標準正中（未套用視差補償）")
                    1 -> AppI18n.t("touch.mode.thumb", "目前啟用：雙拇指人因分排漸進補償（預設往上 2.0 dp · 下排自動加深 · 空白排歸零保護）")
                    else -> AppI18n.tf(
                        "touch.mode.manual",
                        "目前啟用：手動 4 軸補償（左半盤 {left} ／ 右半盤 {right}）",
                        "left" to TouchBiasMath.formatCompactPair(prefs.touchBiasLeftXHalfDp, prefs.touchBiasLeftYHalfDp),
                        "right" to TouchBiasMath.formatCompactPair(prefs.touchBiasRightXHalfDp, prefs.touchBiasRightYHalfDp),
                    )
                }
                visualizer?.updateSimpleBias(
                    prefs.touchBiasLeftXHalfDp,
                    prefs.touchBiasLeftYHalfDp,
                    prefs.touchBiasRightXHalfDp,
                    prefs.touchBiasRightYHalfDp,
                )
            }
            updatePresetHighlight(prefs)
        } finally {
            suppressSeekCallback = false
        }
    }

    private fun updatePresetHighlight(prefs: KeyboardWanderPrefs) {
        val activeMode = TouchBiasMath.presetModeOf(prefs)
        val hasSpatialGrid = KeyboardWanderPrefs.parseTouchBiasGridHalfDp(prefs.touchBiasGridHalfDp) != null
        val p = currentPalette
        val detectTintBg = Color.argb(
            if (p.isDark) 42 else 22,
            Color.red(p.accentBg),
            Color.green(p.accentBg),
            Color.blue(p.accentBg),
        )
        presetBtns.forEachIndexed { idx, holder ->
            val selected = (idx == activeMode)
            val isDetectBtn = (idx == 2)
            when (idx) {
                0 -> {
                    holder.titleTv.text = if (selected) AppI18n.t("touch.preset.center_on", "✓ 標準正中") else AppI18n.t("touch.preset.center", "標準正中")
                    holder.descTv.text = if (selected) AppI18n.t("touch.preset.center_desc_on", "已歸零 0 dp\n不做偏移補償") else AppI18n.t("touch.preset.center_desc", "歸零 0 dp\n關閉補償")
                }
                1 -> {
                    holder.titleTv.text = if (selected) AppI18n.t("touch.preset.thumb_on", "✓ 雙拇指人因") else AppI18n.t("touch.preset.thumb", "雙拇指人因")
                    holder.descTv.text = if (selected) AppI18n.t("touch.preset.thumb_desc_on", "已套用漸進\n↑ 往上補 2.0 dp") else AppI18n.t("touch.preset.thumb_desc", "分排漸進\n↑ 往上補 2.0 dp")
                }
                else -> {
                    holder.titleTv.text = if (selected) AppI18n.t("touch.preset.detect_on", "✓ 智慧檢測") else AppI18n.t("touch.preset.detect", "智慧檢測 ▸")
                    holder.descTv.text = when {
                        selected && hasSpatialGrid -> AppI18n.t("touch.preset.detect_desc_grid", "12 區生效中\n點擊重新檢測")
                        selected -> AppI18n.t("touch.preset.detect_desc_manual", "手動 4 軸中\n點擊實盤檢測")
                        else -> AppI18n.t("touch.preset.detect_desc", "12 區實測\n自動分類落點")
                    }
                }
            }

            if (selected) {
                holder.titleTv.setTextColor(p.accentText)
                holder.descTv.setTextColor(p.accentText)
                holder.descTv.alpha = 0.90f
                holder.container.elevation = dp(3f).toFloat()
                (holder.container.background as? GradientDrawable)?.apply {
                    setColor(p.accentBg)
                    setStroke(dp(1.8f), if (p.isDark) Color.argb(180, 255, 255, 255) else p.accentBg)
                }
            } else if (isDetectBtn) {
                holder.titleTv.setTextColor(p.accentBg)
                holder.descTv.setTextColor(p.appTextPrimary)
                holder.descTv.alpha = 0.85f
                holder.container.elevation = dp(1.5f).toFloat()
                (holder.container.background as? GradientDrawable)?.apply {
                    setColor(detectTintBg)
                    setStroke(dp(1.6f), p.accentBg)
                }
            } else {
                holder.titleTv.setTextColor(p.appTextPrimary)
                holder.descTv.setTextColor(p.appTextSecondary)
                holder.descTv.alpha = 1f
                holder.container.elevation = dp(1.5f).toFloat()
                (holder.container.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1.4f), p.appBorder)
                }
            }
        }
    }

    private fun launchFullKeyboardCalibrationDialog() {
        launchCalibrationDialog(
            context = context,
            prefs = prefsProvider(),
            palette = currentPalette,
            onApplied = { res -> applySpatialGridResult(res) },
        )
    }

    internal data class EncodedCalibrationStep(
        val row: Int,
        val col: Int,
        val zoneRow: Int,
        val zoneCol: Int,
        val zoneLabel: String,
    )

    internal data class CalibrationSessionSnapshot(
        val activeIsEn: Boolean,
        val zhDone: Boolean,
        val enDone: Boolean,
        val activeStepIdx: Int,
        val activeSteps: List<EncodedCalibrationStep>,
        val activeSamples: Pair<Array<FloatArray>, Array<FloatArray>>,
        val zhSamples: Pair<Array<FloatArray>, Array<FloatArray>>?,
        val enSamples: Pair<Array<FloatArray>, Array<FloatArray>>?,
    )

    companion object {
        private val activeExporters = java.util.WeakHashMap<Activity, () -> String>()

        fun exportActiveSession(activity: Activity): String? =
            activeExporters[activity]?.invoke()

        private fun encodeSamplesMatrix(samples: Pair<Array<FloatArray>, Array<FloatArray>>?): String {
            if (samples == null) return ""
            fun enc(mat: Array<FloatArray>): String =
                mat.joinToString(";") { row ->
                    row.filter { it.isFinite() }.joinToString(",")
                }
            return "${enc(samples.first)}~${enc(samples.second)}"
        }

        private fun decodeSamplesMatrix(raw: String, zones: Int): Pair<Array<FloatArray>, Array<FloatArray>>? {
            if (raw.isEmpty()) return null
            val halves = raw.split("~")
            if (halves.size != 2) return null
            fun dec(part: String): Array<FloatArray>? {
                val rows = part.split(";")
                if (rows.size != zones) return null
                return Array(zones) { i ->
                    if (rows[i].isEmpty()) {
                        FloatArray(0)
                    } else {
                        val vals = rows[i].split(",")
                        FloatArray(vals.size) { j ->
                            val f = vals[j].toFloatOrNull() ?: return null
                            if (!f.isFinite()) return null
                            f
                        }
                    }
                }
            }
            val dx = dec(halves[0]) ?: return null
            val dy = dec(halves[1]) ?: return null
            return dx to dy
        }

        internal fun encodeCalibrationSnapshot(snap: CalibrationSessionSnapshot): String {
            val stepsStr = snap.activeSteps.joinToString(";") { s ->
                val cleanLbl = s.zoneLabel.replace("|", "").replace(";", "").replace(":", "")
                "${s.row}:${s.col}:${s.zoneRow}:${s.zoneCol}:$cleanLbl"
            }
            return listOf(
                "v1",
                if (snap.activeIsEn) "1" else "0",
                if (snap.zhDone) "1" else "0",
                if (snap.enDone) "1" else "0",
                snap.activeStepIdx.toString(),
                stepsStr,
                encodeSamplesMatrix(snap.activeSamples),
                encodeSamplesMatrix(snap.zhSamples),
                encodeSamplesMatrix(snap.enSamples),
            ).joinToString("|")
        }

        internal fun decodeCalibrationSnapshot(raw: String?): CalibrationSessionSnapshot? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split("|")
            if (parts.size != 9 || parts[0] != "v1") return null
            val zones = KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES
            val activeIsEn = when (parts[1]) { "1" -> true; "0" -> false; else -> return null }
            val zhDone = when (parts[2]) { "1" -> true; "0" -> false; else -> return null }
            val enDone = when (parts[3]) { "1" -> true; "0" -> false; else -> return null }
            val stepIdx = parts[4].toIntOrNull() ?: return null
            val steps = if (parts[5].isEmpty()) {
                emptyList()
            } else {
                val rawSteps = parts[5].split(";")
                if (rawSteps.size > 72) return null
                rawSteps.map { token ->
                    val segs = token.split(":", limit = 5)
                    if (segs.size != 5) return null
                    val r = segs[0].toIntOrNull() ?: return null
                    val c = segs[1].toIntOrNull() ?: return null
                    val zr = segs[2].toIntOrNull() ?: return null
                    val zc = segs[3].toIntOrNull() ?: return null
                    if (r !in 0..5 || c !in 0..12 || zr !in 0..2 || zc !in 0..3 || segs[4].isEmpty()) return null
                    EncodedCalibrationStep(r, c, zr, zc, segs[4])
                }
            }
            if (stepIdx < 0 || stepIdx > steps.size) return null
            val activeSamples = decodeSamplesMatrix(parts[6], zones) ?: return null
            val zhSamples = decodeSamplesMatrix(parts[7], zones)
            val enSamples = decodeSamplesMatrix(parts[8], zones)
            return CalibrationSessionSnapshot(
                activeIsEn = activeIsEn,
                zhDone = zhDone && zhSamples != null,
                enDone = enDone && enSamples != null,
                activeStepIdx = stepIdx,
                activeSteps = steps,
                activeSamples = activeSamples,
                zhSamples = zhSamples,
                enSamples = enSamples,
            )
        }

        fun applySpatialResultToPrefs(
            cur: KeyboardWanderPrefs,
            res: TouchBiasMath.SpatialCalibrationResult,
        ): KeyboardWanderPrefs = cur.copy(
            touchBiasLeftXHalfDp = res.avgLeftXHalfDp,
            touchBiasLeftYHalfDp = res.avgLeftYHalfDp,
            touchBiasRightXHalfDp = res.avgRightXHalfDp,
            touchBiasRightYHalfDp = res.avgRightYHalfDp,
            touchBiasGridHalfDp = KeyboardWanderPrefs.encodeTouchBiasGridHalfDp(res.gridHalfDp24),
            touchBiasPromptDismissed = true,
        )

        fun launchCalibrationDialog(
            context: Context,
            prefs: KeyboardWanderPrefs,
            palette: ImeThemePalette,
            bypassCooldown: Boolean = false,
            restoredStateJson: String? = null,
            onApplied: (TouchBiasMath.SpatialCalibrationResult) -> Unit,
            onClosed: (applied: Boolean) -> Unit = {},
        ): Boolean {
            val act = context as? Activity
            if (act != null && (act.isFinishing || act.isDestroyed)) return false
            val p = palette
            fun dp(v: Float): Int =
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

            fun styleChip(tv: TextView, active: Boolean) {
                tv.setTextColor(if (active) p.accentText else p.appTextPrimary)
                (tv.background as? GradientDrawable)?.apply {
                    setColor(if (active) p.accentBg else p.appSurface)
                    setStroke(if (active) 0 else dp(1f), p.appBorder)
                }
            }

            fun makeChip(label: String, active: Boolean): TextView =
                TextView(context).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                    background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
                    styleChip(this, active)
                }

            val dialog = Dialog(context).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(p.imeBg)
                filterTouchesWhenObscured = true
                clipChildren = false
                clipToPadding = false
            }

            val headerBaseLeftPx = dp(12f)
            val headerBaseTopPx = dp(10f)
            val headerBaseRightPx = dp(12f)
            val headerBaseBottomPx = dp(8f)
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(headerBaseLeftPx, headerBaseTopPx, headerBaseRightPx, headerBaseBottomPx)
                setBackgroundColor(p.candPrimaryBg)
                clipChildren = false
                clipToPadding = false
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleTv = TextView(context).apply {
                text = AppI18n.tf(
                    "touch.dlg.title",
                    "1:1 全鍵盤智慧檢測（隨機 {total} 點 · 需測 2 種）",
                    "total" to TouchBiasMath.TOTAL_CALIBRATION_STEPS,
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextPrimary)
            }
            topRow.addView(titleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val guideHeadlineColor = if (p.isDark) Color.parseColor("#FF6EA2") else Color.parseColor("#D81B60")
            val guideErrorColor = if (p.isDark) Color.parseColor("#FF6B6B") else Color.parseColor("#DC2626")
            val guideDoneColor = if (p.isDark) Color.parseColor("#34D399") else Color.parseColor("#047857")
            val guideBannerBg = if (p.isDark) Color.argb(46, 255, 46, 120) else Color.parseColor("#FFF0F5")
            val guideBannerStroke = if (p.isDark) Color.parseColor("#FF5C93") else Color.parseColor("#E11D48")
            val guideStepTextColor = if (p.isDark) Color.WHITE else Color.parseColor("#881337")

            // Prominent full-width 2-step keyboard selector row (impossible to miss both layouts!)
            val dualTabsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val zhModeBtn = makeChip(TouchBiasMath.formatDualModeTabLabel(false, false), active = true).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            }
            val enModeBtn = makeChip(TouchBiasMath.formatDualModeTabLabel(true, false), active = false).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            }
            dualTabsRow.addView(zhModeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) })
            dualTabsRow.addView(enModeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val dualBadgeTv = TextView(context).apply {
                text = TouchBiasMath.formatDualProgressBadge(zhDone = false, enDone = false)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(guideHeadlineColor)
                setPadding(dp(2f), dp(5f), dp(2f), dp(2f))
            }

            val guideBanner = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(guideBannerBg)
                    setStroke(dp(1.5f), guideBannerStroke)
                }
            }
            val guideHeadlineTv = TextView(context).apply {
                text = TouchBiasMath.formatGuideHeadline(0, TouchBiasMath.TOTAL_CALIBRATION_STEPS, badTap = false, done = false)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(guideHeadlineColor)
            }
            val statusTv = TextView(context).apply {
                text = AppI18n.tf(
                    "touch.dlg.first_step",
                    "第 1/{total} 下 → 請自然點擊發光按鍵",
                    "total" to TouchBiasMath.TOTAL_CALIBRATION_STEPS,
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(guideStepTextColor)
                setPadding(0, dp(3f), 0, dp(5f))
            }
            val progressView = CalibrationProgressBarView(context, totalSteps = TouchBiasMath.TOTAL_CALIBRATION_STEPS, isDark = p.isDark)
            guideBanner.addView(guideHeadlineTv)
            guideBanner.addView(statusTv)
            guideBanner.addView(
                progressView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(8f),
                ),
            )

            val hintTv = TextView(context).apply {
                text = AppI18n.tf(
                    "touch.dlg.geometry_hint",
                    "已 1:1 套用您目前的鍵盤高度（{height}%）、底距（{bottom}dp）與間隙，純本機幾何計算零個資。",
                    "height" to prefs.heightPercent,
                    "bottom" to prefs.bottomOffsetDp,
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(p.appTextSecondary)
                setPadding(0, dp(5f), 0, 0)
            }

            fun makeActionButton(
                label: String,
                bgColor: Int,
                strokeColor: Int,
                strokeDp: Float,
                textColor: Int,
                textSp: Float = 12.5f,
            ): TextView = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(textColor)
                setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
                minHeight = dp(42f)
                background = GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(bgColor)
                    if (strokeDp > 0f) {
                        setStroke(dp(strokeDp), strokeColor)
                    }
                }
            }

            val argbEval = ArgbEvaluator()
            var applyPulseAnim: ValueAnimator? = null
            var nextPulseAnim: ValueAnimator? = null

            fun stopPulse(view: View, anim: ValueAnimator?, baseElevDp: Float = 0f) {
                anim?.cancel()
                view.scaleX = 1f
                view.scaleY = 1f
                view.elevation = dp(baseElevDp).toFloat()
            }

            fun startBreathingPulse(
                view: TextView,
                baseBg: Int,
                peakBg: Int,
                baseStroke: Int,
                peakStroke: Int,
                baseStrokeDp: Float,
                peakStrokeDp: Float,
                peakScale: Float,
                baseElevDp: Float,
                peakElevDp: Float,
            ): ValueAnimator {
                if (!ValueAnimator.areAnimatorsEnabled()) {
                    return ValueAnimator.ofFloat(0f, 0f)
                }
                return ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 720L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        val s = 1f + (peakScale - 1f) * f
                        view.scaleX = s
                        view.scaleY = s
                        view.elevation = dp(baseElevDp + (peakElevDp - baseElevDp) * f).toFloat()
                        val bg = argbEval.evaluate(f, baseBg, peakBg) as Int
                        val st = argbEval.evaluate(f, baseStroke, peakStroke) as Int
                        (view.background as? GradientDrawable)?.apply {
                            setColor(bg)
                            setStroke(dp(baseStrokeDp + (peakStrokeDp - baseStrokeDp) * f), st)
                        }
                    }
                    start()
                }
            }

            fun styleApplyButton(btn: TextView, doneCount: Int) {
                btn.text = AppI18n.t("touch.btn.apply", "套用")
                val bg: Int
                val stroke: Int
                val strokeDp: Float
                val fg: Int
                val elevDp: Float
                when (doneCount) {
                    2 -> {
                        bg = if (p.isDark) Color.parseColor("#10B981") else Color.parseColor("#059669")
                        stroke = if (p.isDark) Color.parseColor("#D1FAE5") else Color.parseColor("#A7F3D0")
                        strokeDp = 1.6f
                        fg = Color.WHITE
                        elevDp = 2.5f
                    }
                    1 -> {
                        bg = if (p.isDark) Color.parseColor("#0D9488") else Color.parseColor("#0F766E")
                        stroke = if (p.isDark) Color.parseColor("#5EEAD4") else Color.parseColor("#115E59")
                        strokeDp = 1.2f
                        fg = Color.WHITE
                        elevDp = 1f
                    }
                    else -> {
                        bg = if (p.isDark) Color.parseColor("#2A3937") else Color.parseColor("#E2E8F0")
                        stroke = if (p.isDark) Color.parseColor("#4B5F5C") else Color.parseColor("#94A3B8")
                        strokeDp = 1.2f
                        fg = if (p.isDark) Color.parseColor("#7F9591") else Color.parseColor("#64748B")
                        elevDp = 0f
                    }
                }
                btn.isEnabled = doneCount > 0
                btn.alpha = 1f
                btn.elevation = dp(elevDp).toFloat()
                btn.setTextColor(fg)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(bg)
                    setStroke(dp(strokeDp), stroke)
                }
            }

            val nextLayoutBtn = makeActionButton(
                label = AppI18n.t("touch.btn.next_en", "下一步：測 ② 英文 →"),
                bgColor = Color.parseColor("#FF2E78"),
                strokeColor = Color.WHITE,
                strokeDp = 1.5f,
                textColor = Color.WHITE,
                textSp = 13.5f,
            ).apply {
                visibility = View.GONE
                elevation = dp(2f).toFloat()
            }

            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8f), 0, dp(2f))
                clipChildren = false
                clipToPadding = false
            }
            val cancelBtn = makeActionButton(
                label = AppI18n.t("common.cancel", "取消"),
                bgColor = if (p.isDark) Color.parseColor("#233230") else Color.parseColor("#F1F5F9"),
                strokeColor = if (p.isDark) Color.parseColor("#64748B") else Color.parseColor("#94A3B8"),
                strokeDp = 1.4f,
                textColor = if (p.isDark) Color.parseColor("#E2E8F0") else Color.parseColor("#334155"),
                textSp = 13f,
            )
            val resetBtn = makeActionButton(
                label = AppI18n.t("touch.btn.reset", "重新隨機檢測"),
                bgColor = if (p.isDark) Color.parseColor("#3A2B18") else Color.parseColor("#FFFBEB"),
                strokeColor = if (p.isDark) Color.parseColor("#F59E0B") else Color.parseColor("#D97706"),
                strokeDp = 1.5f,
                textColor = if (p.isDark) Color.parseColor("#FCD34D") else Color.parseColor("#B45309"),
                textSp = 12.5f,
            )
            val applyBtn = makeActionButton(
                label = AppI18n.t("touch.btn.apply", "套用"),
                bgColor = if (p.isDark) Color.parseColor("#2A3937") else Color.parseColor("#E2E8F0"),
                strokeColor = if (p.isDark) Color.parseColor("#4B5F5C") else Color.parseColor("#94A3B8"),
                strokeDp = 1.2f,
                textColor = if (p.isDark) Color.parseColor("#7F9591") else Color.parseColor("#64748B"),
                textSp = 13.5f,
            ).apply {
                isEnabled = false
            }

            fun stopAllActionPulses(applyBaseElevDp: Float = 0f, nextBaseElevDp: Float = 0f) {
                stopPulse(applyBtn, applyPulseAnim, applyBaseElevDp)
                applyPulseAnim = null
                stopPulse(nextLayoutBtn, nextPulseAnim, nextBaseElevDp)
                nextPulseAnim = null
            }
            actionRow.addView(
                cancelBtn,
                LinearLayout.LayoutParams(0, dp(42f), 0.85f).apply { marginEnd = dp(6f) },
            )
            actionRow.addView(
                resetBtn,
                LinearLayout.LayoutParams(0, dp(42f), 1.9f).apply { marginEnd = dp(6f) },
            )
            actionRow.addView(
                applyBtn,
                LinearLayout.LayoutParams(0, dp(42f), 0.95f),
            )

            header.addView(topRow)
            header.addView(
                dualTabsRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6f) },
            )
            header.addView(dualBadgeTv)
            header.addView(
                guideBanner,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4f) },
            )
            header.addView(hintTv)
            header.addView(
                nextLayoutBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(42f),
                ).apply { topMargin = dp(8f) },
            )
            header.addView(actionRow)
            root.addView(header)

            var activeIsEn = false
            var zhDone = false
            var enDone = false
            var zhSamples: Pair<Array<FloatArray>, Array<FloatArray>>? = null
            var enSamples: Pair<Array<FloatArray>, Array<FloatArray>>? = null
            var pendingResult: TouchBiasMath.SpatialCalibrationResult? = null
            val density = context.resources.displayMetrics.density

            fun styleDualTab(btn: TextView, isEnglish: Boolean, isActive: Boolean, isDone: Boolean) {
                btn.text = TouchBiasMath.formatDualModeTabLabel(isEnglish, isDone)
                val bg = when {
                    isActive -> if (isEnglish) Color.parseColor("#FF6B1A") else Color.parseColor("#FF2E78")
                    isDone -> if (p.isDark) Color.argb(60, 16, 185, 129) else Color.parseColor("#ECFDF5")
                    else -> p.appSurface
                }
                val fg = when {
                    isActive -> Color.WHITE
                    isDone -> guideDoneColor
                    else -> p.appTextPrimary
                }
                val strokeColor = when {
                    isActive -> Color.WHITE
                    isDone -> guideDoneColor
                    else -> guideBannerStroke
                }
                btn.setTextColor(fg)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(bg)
                    setStroke(dp(if (isActive) 2f else 1.3f), strokeColor)
                }
            }

            fun recomputeMergedResult(): TouchBiasMath.SpatialCalibrationResult? {
                val zh = zhSamples
                val en = enSamples
                return when {
                    zh != null && en != null -> {
                        val mergedDx = TouchBiasMath.mergeZoneSamples(zh.first, en.first)
                        val mergedDy = TouchBiasMath.mergeZoneSamples(zh.second, en.second)
                        TouchBiasMath.computeZoneGridHalfDp(mergedDx, mergedDy, density)
                    }
                    zh != null -> TouchBiasMath.computeZoneGridHalfDp(zh.first, zh.second, density)
                    en != null -> TouchBiasMath.computeZoneGridHalfDp(en.first, en.second, density)
                    else -> null
                }
            }

            fun refreshDualHeaderUi() {
                styleDualTab(zhModeBtn, isEnglish = false, isActive = !activeIsEn, isDone = zhDone)
                styleDualTab(enModeBtn, isEnglish = true, isActive = activeIsEn, isDone = enDone)
                dualBadgeTv.text = TouchBiasMath.formatDualProgressBadge(zhDone, enDone)
                dualBadgeTv.setTextColor(if (zhDone && enDone) guideDoneColor else guideHeadlineColor)

                pendingResult = recomputeMergedResult()
                val doneCount = (if (zhDone) 1 else 0) + (if (enDone) 1 else 0)
                stopAllActionPulses(
                    applyBaseElevDp = if (doneCount == 2) 2.5f else if (doneCount == 1) 1f else 0f,
                    nextBaseElevDp = if (doneCount == 1) 2f else 0f,
                )
                styleApplyButton(applyBtn, doneCount)
                when (doneCount) {
                    2 -> {
                        nextLayoutBtn.visibility = View.GONE
                        val baseBg = if (p.isDark) Color.parseColor("#10B981") else Color.parseColor("#059669")
                        val peakBg = if (p.isDark) Color.parseColor("#34D399") else Color.parseColor("#10B981")
                        val baseStroke = if (p.isDark) Color.parseColor("#D1FAE5") else Color.parseColor("#A7F3D0")
                        applyPulseAnim = startBreathingPulse(
                            view = applyBtn,
                            baseBg = baseBg,
                            peakBg = peakBg,
                            baseStroke = baseStroke,
                            peakStroke = Color.WHITE,
                            baseStrokeDp = 1.6f,
                            peakStrokeDp = 3.0f,
                            peakScale = 1.07f,
                            baseElevDp = 2.5f,
                            peakElevDp = 7f,
                        )
                    }
                    1 -> {
                        val goEn = !enDone
                        nextLayoutBtn.text = if (goEn) {
                            AppI18n.t("touch.btn.next_en", "下一步：測 ② 英文 →")
                        } else {
                            AppI18n.t("touch.btn.next_zh", "下一步：測 ① 注音 →")
                        }
                        val baseBg = if (goEn) Color.parseColor("#FF6B1A") else Color.parseColor("#FF2E78")
                        val peakBg = if (goEn) Color.parseColor("#FB923C") else Color.parseColor("#FF5C93")
                        (nextLayoutBtn.background as? GradientDrawable)?.setColor(baseBg)
                        nextLayoutBtn.visibility = View.VISIBLE
                        nextPulseAnim = startBreathingPulse(
                            view = nextLayoutBtn,
                            baseBg = baseBg,
                            peakBg = peakBg,
                            baseStroke = Color.parseColor("#FFE4E6"),
                            peakStroke = Color.WHITE,
                            baseStrokeDp = 1.5f,
                            peakStrokeDp = 2.8f,
                            peakScale = 1.028f,
                            baseElevDp = 2f,
                            peakElevDp = 6f,
                        )
                    }
                    else -> {
                        nextLayoutBtn.visibility = View.GONE
                    }
                }
            }

            fun updateBannerAccent(strokeColor: Int, bgColor: Int) {
                (guideBanner.background as? GradientDrawable)?.apply {
                    setColor(bgColor)
                    setStroke(dp(1.5f), strokeColor)
                }
            }

            var calViewRef: FullKeyboardCalibrationView? = null
            val calView = FullKeyboardCalibrationView(
                context = context,
                prefs = prefs,
                palette = p,
            ) { stepIdx, totalSteps, targetLabel, zoneLabel, badTap, doneRes ->
                progressView.updateProgress(stepIdx, totalSteps)
                if (badTap) {
                    guideHeadlineTv.text = TouchBiasMath.formatGuideHeadline(stepIdx, totalSteps, badTap = true, done = false)
                    guideHeadlineTv.setTextColor(guideErrorColor)
                    statusTv.text = TouchBiasMath.formatStepPrompt(stepIdx, totalSteps, targetLabel, zoneLabel, badTap = true, done = false)
                    updateBannerAccent(guideErrorColor, if (p.isDark) Color.argb(58, 239, 68, 68) else Color.parseColor("#FEF2F2"))
                    return@FullKeyboardCalibrationView
                }
                if (doneRes != null) {
                    // Save this layout's raw samples without wiping the other layout!
                    val snap = calViewRef?.snapshotSamples()
                    if (snap != null) {
                        if (activeIsEn) {
                            enSamples = snap
                            enDone = true
                        } else {
                            zhSamples = snap
                            zhDone = true
                        }
                    }
                    refreshDualHeaderUi()
                    val bothDone = zhDone && enDone
                    val merged = pendingResult ?: doneRes
                    guideHeadlineTv.text = if (bothDone) {
                        AppI18n.t("touch.dlg.done_both", "✓ 注音＋英文（2/2）都已測完！請點「套用」生效")
                    } else if (activeIsEn) {
                        AppI18n.t("touch.dlg.done_en", "✓ 英文已測完（1/2）！請點「下一步：測 ① 注音 →」完成第 2 種")
                    } else {
                        AppI18n.t("touch.dlg.done_zh", "✓ 注音已測完（1/2）！請點「下一步：測 ② 英文 →」完成第 2 種")
                    }
                    guideHeadlineTv.setTextColor(guideDoneColor)
                    statusTv.text = if (bothDone) {
                        AppI18n.tf(
                            "touch.dlg.merged_status",
                            "已合併雙盤 {total} 下樣本 · 左半盤 {left} ／ 右半盤 {right}",
                            "total" to (TouchBiasMath.TOTAL_CALIBRATION_STEPS * 2),
                            "left" to TouchBiasMath.formatCompactPair(merged.avgLeftXHalfDp, merged.avgLeftYHalfDp),
                            "right" to TouchBiasMath.formatCompactPair(merged.avgRightXHalfDp, merged.avgRightYHalfDp),
                        )
                    } else {
                        AppI18n.tf(
                            "touch.dlg.single_status",
                            "已完成 {layout} · 建議接著測完另一種鍵盤更準確！",
                            "layout" to if (activeIsEn) AppI18n.t("touch.tab.en", "② 英文 QWERTY") else AppI18n.t("touch.tab.zh", "① 注音 4×10"),
                        )
                    }
                    updateBannerAccent(guideDoneColor, if (p.isDark) Color.argb(46, 16, 185, 129) else Color.parseColor("#ECFDF5"))
                    hintTv.text = AppI18n.tf(
                        "touch.dlg.auto_avg_hint",
                        "自動分類平均補償：左半盤 {left} ／ 右半盤 {right}（12 區各有獨立微調值）",
                        "left" to TouchBiasMath.formatCompactPair(merged.avgLeftXHalfDp, merged.avgLeftYHalfDp),
                        "right" to TouchBiasMath.formatCompactPair(merged.avgRightXHalfDp, merged.avgRightYHalfDp),
                    )
                } else {
                    guideHeadlineTv.text = TouchBiasMath.formatGuideHeadline(stepIdx, totalSteps, badTap = false, done = false)
                    guideHeadlineTv.setTextColor(guideHeadlineColor)
                    statusTv.text = TouchBiasMath.formatStepPrompt(stepIdx, totalSteps, targetLabel, zoneLabel, badTap = false, done = false)
                    updateBannerAccent(guideBannerStroke, guideBannerBg)
                }
            }
            calViewRef = calView

            val leftPadPx = dp((prefs.sideEdgePaddingDp.coerceIn(0, 20) + prefs.sideMarginLeftDp.coerceIn(0, 90)).toFloat())
            val rightPadPx = dp((prefs.sideEdgePaddingDp.coerceIn(0, 20) + prefs.sideMarginRightDp.coerceIn(0, 90)).toFloat())
            val userBottomLiftPx = dp(prefs.bottomOffsetDp.coerceIn(0, 160).toFloat())

            val kbHost = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(leftPadPx, 0, rightPadPx, userBottomLiftPx)
                setBackgroundColor(p.imeBg)
                addView(
                    calView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            root.addView(kbHost)

            val dialogScroll = ScrollView(context).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                setBackgroundColor(p.imeBg)
                setOnApplyWindowInsetsListener { _, insets ->
                    val sysLeft: Int
                    val sysTop: Int
                    val sysRight: Int
                    val sysBottom: Int
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val ins = insets.getInsets(
                            WindowInsets.Type.systemBars() or
                                WindowInsets.Type.displayCutout() or
                                WindowInsets.Type.mandatorySystemGestures(),
                        )
                        sysLeft = ins.left
                        sysTop = ins.top
                        sysRight = ins.right
                        sysBottom = ins.bottom
                    } else {
                        @Suppress("DEPRECATION")
                        sysLeft = insets.systemWindowInsetLeft
                        @Suppress("DEPRECATION")
                        sysTop = insets.systemWindowInsetTop
                        @Suppress("DEPRECATION")
                        sysRight = insets.systemWindowInsetRight
                        @Suppress("DEPRECATION")
                        sysBottom = insets.systemWindowInsetBottom
                    }
                    header.setPadding(
                        maxOf(headerBaseLeftPx, sysLeft),
                        maxOf(headerBaseTopPx, sysTop),
                        maxOf(headerBaseRightPx, sysRight),
                        headerBaseBottomPx,
                    )
                    val finalLeft = maxOf(leftPadPx, sysLeft)
                    val finalRight = maxOf(rightPadPx, sysRight)
                    val finalBottom = maxOf(sysBottom, userBottomLiftPx)
                    if (kbHost.paddingLeft != finalLeft ||
                        kbHost.paddingRight != finalRight ||
                        kbHost.paddingBottom != finalBottom
                    ) {
                        kbHost.setPadding(finalLeft, 0, finalRight, finalBottom)
                    }
                    insets
                }
                addView(
                    root,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }

            fun styleToggle(isEn: Boolean) {
                activeIsEn = isEn
                calView.setEnglishLayout(isEn)
                val total = TouchBiasMath.TOTAL_CALIBRATION_STEPS
                progressView.updateProgress(0, total)
                guideHeadlineTv.text = TouchBiasMath.formatGuideHeadline(0, total, badTap = false, done = false)
                guideHeadlineTv.setTextColor(guideHeadlineColor)
                updateBannerAccent(guideBannerStroke, guideBannerBg)
                val firstKey = calView.currentTargetLabel()
                val firstZone = calView.currentTargetZoneLabel()
                statusTv.text = TouchBiasMath.formatStepPrompt(0, total, firstKey, firstZone, badTap = false, done = false)
                hintTv.text = AppI18n.tf(
                    "touch.dlg.mode_hint",
                    "目前模式：{mode} · 高度 {height}% · 底距 {bottom}dp",
                    "mode" to if (isEn) {
                        AppI18n.t("touch.dlg.mode_en", "② 英文 QWERTY 全盤隨機（含同鍵複測）")
                    } else {
                        AppI18n.t("touch.dlg.mode_zh", "① 大千 4×10 注音全盤隨機（含同鍵複測）")
                    },
                    "height" to prefs.heightPercent,
                    "bottom" to prefs.bottomOffsetDp,
                )
                refreshDualHeaderUi()
            }

            zhModeBtn.setOnClickListener { styleToggle(false) }
            enModeBtn.setOnClickListener { styleToggle(true) }
            nextLayoutBtn.setOnClickListener { styleToggle(!enDone) }
            cancelBtn.setOnClickListener { dialog.dismiss() }
            resetBtn.setOnClickListener {
                if (activeIsEn) {
                    enDone = false
                    enSamples = null
                } else {
                    zhDone = false
                    zhSamples = null
                }
                calView.resetCalibration()
                val total = TouchBiasMath.TOTAL_CALIBRATION_STEPS
                progressView.updateProgress(0, total)
                guideHeadlineTv.text = TouchBiasMath.formatGuideHeadline(0, total, badTap = false, done = false)
                guideHeadlineTv.setTextColor(guideHeadlineColor)
                updateBannerAccent(guideBannerStroke, guideBannerBg)
                val firstKey = calView.currentTargetLabel()
                val firstZone = calView.currentTargetZoneLabel()
                statusTv.text = TouchBiasMath.formatStepPrompt(0, total, firstKey, firstZone, badTap = false, done = false)
                refreshDualHeaderUi()
            }
            var appliedInSession = false
            applyBtn.setOnClickListener {
                val res = pendingResult ?: return@setOnClickListener
                val scopeLabel = when {
                    zhDone && enDone -> AppI18n.t("touch.scope.both", "雙盤 2/2")
                    zhDone -> AppI18n.t("touch.scope.zh", "僅注音 1/2")
                    else -> AppI18n.t("touch.scope.en", "僅英文 1/2")
                }
                appliedInSession = true
                onApplied(res)
                dialog.dismiss()
                if (act != null) {
                    SettingsFeedbackGuard.showToast(
                        act,
                        AppI18n.tf(
                            "touch.toast.applied",
                            "已套用智慧檢測 12 區補償（{scope} · 左半盤 {left} ／ 右半盤 {right}）",
                            "scope" to scopeLabel,
                            "left" to TouchBiasMath.formatCompactPair(res.avgLeftXHalfDp, res.avgLeftYHalfDp),
                            "right" to TouchBiasMath.formatCompactPair(res.avgRightXHalfDp, res.avgRightYHalfDp),
                        ),
                        Toast.LENGTH_LONG,
                    )
                }
            }

            dialog.setContentView(dialogScroll)
            fun applyFullWidthBottomWindow() {
                dialog.window?.apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        // Draw edge-to-edge to the physical bottom of the screen so kbHost's
                        // maxOf(sysBottom, bottomOffsetDp) matches the real IME 1:1 instead of
                        // stacking 46 dp ON TOP of the Dialog's own navigation bar inset.
                        @Suppress("DEPRECATION")
                        setDecorFitsSystemWindows(false)
                    } else {
                        @Suppress("DEPRECATION")
                        decorView.systemUiVisibility = (
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            )
                    }
                    decorView.setPadding(0, 0, 0, 0)
                    setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    setGravity(Gravity.BOTTOM)
                    setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
                    setDimAmount(0.55f)
                    addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setHideOverlayWindows(true)
                    }
                }
            }
            applyFullWidthBottomWindow()
            val restored = decodeCalibrationSnapshot(restoredStateJson)
            fun applyRestoredState() {
                if (restored == null) {
                    styleToggle(false)
                    return
                }
                zhDone = restored.zhDone
                enDone = restored.enDone
                zhSamples = restored.zhSamples
                enSamples = restored.enSamples
                styleToggle(restored.activeIsEn)
                if (restored.activeSteps.isNotEmpty()) {
                    calView.restoreInProgressState(
                        stepIdx = restored.activeStepIdx,
                        savedSteps = restored.activeSteps.map {
                            FullKeyboardCalibrationView.CalStep(it.row, it.col, it.zoneRow, it.zoneCol, it.zoneLabel)
                        },
                        samples = restored.activeSamples,
                    )
                }
                val total = if (restored.activeSteps.isNotEmpty()) restored.activeSteps.size else TouchBiasMath.TOTAL_CALIBRATION_STEPS
                val activeDone = if (activeIsEn) enDone else zhDone
                val clampedStep = restored.activeStepIdx.coerceIn(0, total)
                progressView.updateProgress(clampedStep, total)
                refreshDualHeaderUi()
                val merged = pendingResult
                if (activeDone && merged != null) {
                    val bothDone = zhDone && enDone
                    guideHeadlineTv.text = if (bothDone) {
                        AppI18n.t("touch.dlg.done_both", "✓ 注音＋英文（2/2）都已測完！請點「套用」生效")
                    } else if (activeIsEn) {
                        AppI18n.t("touch.dlg.done_en", "✓ 英文已測完（1/2）！請點「下一步：測 ① 注音 →」完成第 2 種")
                    } else {
                        AppI18n.t("touch.dlg.done_zh", "✓ 注音已測完（1/2）！請點「下一步：測 ② 英文 →」完成第 2 種")
                    }
                    guideHeadlineTv.setTextColor(guideDoneColor)
                    statusTv.text = if (bothDone) {
                        AppI18n.tf(
                            "touch.dlg.merged_status",
                            "已合併雙盤 {total} 下樣本 · 左半盤 {left} ／ 右半盤 {right}",
                            "total" to (TouchBiasMath.TOTAL_CALIBRATION_STEPS * 2),
                            "left" to TouchBiasMath.formatCompactPair(merged.avgLeftXHalfDp, merged.avgLeftYHalfDp),
                            "right" to TouchBiasMath.formatCompactPair(merged.avgRightXHalfDp, merged.avgRightYHalfDp),
                        )
                    } else {
                        AppI18n.tf(
                            "touch.dlg.single_status",
                            "已完成 {layout} · 建議接著測完另一種鍵盤更準確！",
                            "layout" to if (activeIsEn) AppI18n.t("touch.tab.en", "② 英文 QWERTY") else AppI18n.t("touch.tab.zh", "① 注音 4×10"),
                        )
                    }
                    updateBannerAccent(guideDoneColor, if (p.isDark) Color.argb(46, 16, 185, 129) else Color.parseColor("#ECFDF5"))
                } else {
                    guideHeadlineTv.text = TouchBiasMath.formatGuideHeadline(clampedStep, total, badTap = false, done = false)
                    guideHeadlineTv.setTextColor(guideHeadlineColor)
                    val curKey = calView.currentTargetLabel()
                    val curZone = calView.currentTargetZoneLabel()
                    statusTv.text = TouchBiasMath.formatStepPrompt(clampedStep, total, curKey, curZone, badTap = false, done = false)
                    updateBannerAccent(guideBannerStroke, guideBannerBg)
                }
            }
            val sessionExporter: () -> String = {
                val (curStepIdx, curSteps, curSamples) = calView.snapshotInProgressState()
                encodeCalibrationSnapshot(
                    CalibrationSessionSnapshot(
                        activeIsEn = activeIsEn,
                        zhDone = zhDone,
                        enDone = enDone,
                        activeStepIdx = curStepIdx,
                        activeSteps = curSteps.map {
                            EncodedCalibrationStep(it.row, it.col, it.zoneRow, it.zoneCol, it.zoneLabel)
                        },
                        activeSamples = curSamples,
                        zhSamples = zhSamples,
                        enSamples = enSamples,
                    ),
                )
            }
            if (act != null) {
                val shown = SettingsFeedbackGuard.showManagedDialog(
                    activity = act,
                    onDismiss = {
                        activeExporters.remove(act)
                        stopAllActionPulses()
                        calView.stopPulse()
                        onClosed(appliedInSession)
                    },
                    bypassCooldown = bypassCooldown,
                ) { dialog }
                if (shown != null) {
                    activeExporters[act] = sessionExporter
                    applyFullWidthBottomWindow()
                    applyRestoredState()
                    calView.startPulse()
                    return true
                }
                return false
            } else {
                dialog.setOnDismissListener {
                    stopAllActionPulses()
                    calView.stopPulse()
                    onClosed(appliedInSession)
                }
                val shown = runCatching { dialog.show(); true }.getOrDefault(false)
                if (!shown) return false
                applyFullWidthBottomWindow()
                applyRestoredState()
                calView.startPulse()
                return true
            }
        }
    }
}

/**
 * Dual-mode live visualizer inside Settings:
 *  - When 12-zone spatial calibration is active: draws a 3x4 directional vector heatmap showing
 *    all 12 zones (左外/左中/右中/右外 × 上/中/下).
 *  - Otherwise: draws dual Left/Right bullseye keycaps.
 */
private class DualTouchBiasVisualizerView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val boxRect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
        pathEffect = DashPathEffect(floatArrayOf(2.5f * density, 2.5f * density), 0f)
    }
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#10B981") }
    private val fingerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(56, 239, 68, 68) }
    private val fingerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 10.5f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * density
    }

    private var colLabels = arrayOf(
        AppI18n.t("touch.viz.col0", "最左"),
        AppI18n.t("touch.viz.col1", "左中"),
        AppI18n.t("touch.viz.col2", "右中"),
        AppI18n.t("touch.viz.col3", "最右"),
    )
    private var leftSideLabel = AppI18n.t("touch.viz.left_side", "左半盤補償")
    private var rightSideLabel = AppI18n.t("touch.viz.right_side", "右半盤補償")
    private var leftCompactText = ""
    private var rightCompactText = ""
    private var spatialGrid24: IntArray? = null
    private var leftX = 0
    private var leftY = 0
    private var rightX = 0
    private var rightY = 0

    fun applyTheme(p: ImeThemePalette) {
        colLabels = arrayOf(
            AppI18n.t("touch.viz.col0", "最左"),
            AppI18n.t("touch.viz.col1", "左中"),
            AppI18n.t("touch.viz.col2", "右中"),
            AppI18n.t("touch.viz.col3", "最右"),
        )
        leftSideLabel = AppI18n.t("touch.viz.left_side", "左半盤補償")
        rightSideLabel = AppI18n.t("touch.viz.right_side", "右半盤補償")
        leftCompactText = TouchBiasMath.formatCompactPair(leftX, leftY)
        rightCompactText = TouchBiasMath.formatCompactPair(rightX, rightY)
        bgPaint.color = p.appBg
        keyPaint.color = p.keyBg
        borderPaint.color = p.appBorder
        crossPaint.color = (p.appTextSecondary and 0x00FFFFFF) or 0x66000000
        arrowPaint.color = p.accentBg
        titlePaint.color = p.appTextPrimary
        subPaint.color = p.appTextSecondary
        invalidate()
    }

    fun updateSimpleBias(lx: Int, ly: Int, rx: Int, ry: Int) {
        spatialGrid24 = null
        leftX = lx
        leftY = ly
        rightX = rx
        rightY = ry
        leftCompactText = TouchBiasMath.formatCompactPair(lx, ly)
        rightCompactText = TouchBiasMath.formatCompactPair(rx, ry)
        invalidate()
    }

    fun updateSpatialGrid(grid24: IntArray) {
        spatialGrid24 = grid24.copyOf()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val grid = spatialGrid24
        if (grid != null && grid.size == KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES * 2) {
            drawSpatialGrid12(canvas, w, h, grid)
        } else {
            val gap = 8f * density
            val halfW = (w - gap) * 0.5f
            drawSide(canvas, 0f, halfW, h, leftSideLabel, leftX, leftY, leftCompactText)
            drawSide(canvas, halfW + gap, halfW, h, rightSideLabel, rightX, rightY, rightCompactText)
        }
    }

    private fun drawSpatialGrid12(canvas: Canvas, w: Float, h: Float, grid: IntArray) {
        boxRect.set(0f, 0f, w, h)
        canvas.drawRoundRect(boxRect, 9f * density, 9f * density, bgPaint)
        canvas.drawRoundRect(boxRect, 9f * density, 9f * density, borderPaint)

        val padX = 8f * density
        val headerH = 16f * density
        val gap = 4f * density
        val cols = 4
        val rows = 3
        val cellW = (w - padX * 2f - gap * (cols - 1)) / cols
        val cellH = (h - headerH - 6f * density - gap * (rows - 1)) / rows

        for (c in 0 until cols) {
            val cx = padX + c * (cellW + gap) + cellW * 0.5f
            canvas.drawText(colLabels[c], cx, 12.5f * density, titlePaint)
        }

        val scalePx = 1.15f * density
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val z = r * cols + c
                val dxH = grid[z * 2]
                val dyH = grid[z * 2 + 1]
                val l = padX + c * (cellW + gap)
                val t = headerH + r * (cellH + gap)
                boxRect.set(l, t, l + cellW, t + cellH)
                canvas.drawRoundRect(boxRect, 5f * density, 5f * density, keyPaint)
                canvas.drawRoundRect(boxRect, 5f * density, 5f * density, borderPaint)

                val cx = boxRect.centerX()
                val cy = boxRect.centerY()
                val fx = (cx - dxH * scalePx).coerceIn(boxRect.left + 4f * density, boxRect.right - 4f * density)
                val fy = (cy - dyH * scalePx).coerceIn(boxRect.top + 4f * density, boxRect.bottom - 4f * density)
                if (dxH != 0 || dyH != 0) {
                    canvas.drawLine(fx, fy, cx, cy, arrowPaint)
                }
                canvas.drawCircle(fx, fy, 4.8f * density, fingerHaloPaint)
                canvas.drawCircle(fx, fy, 2.3f * density, fingerDotPaint)
                canvas.drawCircle(cx, cy, 2.2f * density, targetPaint)
            }
        }
    }

    private fun drawSide(
        canvas: Canvas,
        startX: Float,
        panelW: Float,
        panelH: Float,
        title: String,
        biasXHalfDp: Int,
        biasYHalfDp: Int,
        compactLabel: String,
    ) {
        boxRect.set(startX, 0f, startX + panelW, panelH)
        canvas.drawRoundRect(boxRect, 9f * density, 9f * density, bgPaint)
        canvas.drawRoundRect(boxRect, 9f * density, 9f * density, borderPaint)

        val cx = startX + panelW * 0.5f
        canvas.drawText(title, cx, 16f * density, titlePaint)

        val keyW = (panelW * 0.56f).coerceIn(58f * density, 96f * density)
        val keyH = 64f * density
        val ky = 24f * density
        boxRect.set(cx - keyW * 0.5f, ky, cx + keyW * 0.5f, ky + keyH)
        canvas.drawRoundRect(boxRect, 7f * density, 7f * density, keyPaint)
        canvas.drawRoundRect(boxRect, 7f * density, 7f * density, borderPaint)

        val kcx = boxRect.centerX()
        val kcy = boxRect.centerY()
        canvas.drawLine(boxRect.left + 6f * density, kcy, boxRect.right - 6f * density, kcy, crossPaint)
        canvas.drawLine(kcx, boxRect.top + 6f * density, kcx, boxRect.bottom - 6f * density, crossPaint)

        val visualScalePx = 1.6f * density
        val fingerX = (kcx - biasXHalfDp * visualScalePx).coerceIn(boxRect.left + 5f * density, boxRect.right - 5f * density)
        val fingerY = (kcy - biasYHalfDp * visualScalePx).coerceIn(boxRect.top + 5f * density, boxRect.bottom - 5f * density)

        if (biasXHalfDp != 0 || biasYHalfDp != 0) {
            canvas.drawLine(fingerX, fingerY, kcx, kcy, arrowPaint)
        }
        canvas.drawCircle(fingerX, fingerY, 8.5f * density, fingerHaloPaint)
        canvas.drawCircle(fingerX, fingerY, 3.8f * density, fingerDotPaint)
        canvas.drawCircle(kcx, kcy, 3.2f * density, targetPaint)

        canvas.drawText(compactLabel, cx, panelH - 10f * density, subPaint)
    }
}

private class CalibrationProgressBarView(
    context: Context,
    private val totalSteps: Int,
    isDark: Boolean,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val segRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isDark) Color.argb(60, 255, 255, 255) else Color.argb(38, 15, 23, 42)
    }
    private val donePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF2E78")
    }
    private val currentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isDark) Color.WHITE else Color.parseColor("#881337")
    }
    private var completedSteps = 0

    fun updateProgress(completed: Int, total: Int) {
        completedSteps = completed.coerceIn(0, total.coerceAtLeast(1))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || totalSteps <= 0) return
        val gap = (if (totalSteps > 24) 1.3f else 2f) * density
        val segW = ((w - gap * (totalSteps - 1)) / totalSteps).coerceAtLeast(1f)
        val rad = h * 0.5f
        var x = 0f
        for (i in 0 until totalSteps) {
            segRect.set(x, 0f, x + segW, h)
            val paint = when {
                i < completedSteps -> donePaint
                i == completedSteps -> currentPaint
                else -> trackPaint
            }
            canvas.drawRoundRect(segRect, rad, rad, paint)
            x += segW + gap
        }
    }
}

/**
 * 1:1 Bottom-Anchored Full-Keyboard Smart Detection View matching the exact real keyboard geometry
 * (`heightPercent`, `keyGapDp`, `rowGapDp`, `keyCornerRadiusDp`, `numberRowZhuyin`/`numberRowEnglish`)
 * and covering ALL 12 spatial zones (Left-Outer / Left-Inner / Right-Inner / Right-Outer × Top / Mid / Bottom)
 * with 3 taps per zone (2 distinct keys + 1 intentional repeat of the same key, 36 taps total),
 * shuffled across the ENTIRE keyboard without forcing left-hand vs right-hand phases.
 */
private class FullKeyboardCalibrationView(
    context: Context,
    private val prefs: KeyboardWanderPrefs,
    private val palette: ImeThemePalette,
    private val onProgress: (
        stepIdx: Int,
        totalSteps: Int,
        targetLabel: String,
        zoneLabel: String,
        badTap: Boolean,
        doneResult: TouchBiasMath.SpatialCalibrationResult?,
    ) -> Unit,
) : View(context) {

    private data class KeyCell(
        val label: String,
        val weight: Float,
        val isFunc: Boolean = false,
        val rect: RectF = RectF(),
    )

    internal data class CalStep(
        val row: Int, // relative to main character rows (0..3 for Zhuyin, 0..2 for English)
        val col: Int,
        val zoneRow: Int, // 0=top, 1=mid, 2=bottom
        val zoneCol: Int, // 0=left-outer, 1=left-inner, 2=right-inner, 3=right-outer
        val zoneLabel: String,
    ) {
        val zoneIdx: Int get() = zoneRow * KeyboardWanderPrefs.TOUCH_BIAS_GRID_COLS + zoneCol
    }

    private val density = context.resources.displayMetrics.density
    private val keyGapPx = prefs.keyGapDp.coerceIn(0, 10) * density
    private val rowGapPx = prefs.rowGapDp.coerceIn(0, 12) * density
    private val cornerPx = prefs.keyCornerRadiusDp.coerceIn(0, 14) * density

    private var englishMode = false
    private var rows: List<List<KeyCell>> = emptyList()
    private var charRowStart = 0
    private var steps: List<CalStep> = emptyList()

    private val zoneDx = Array(KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES) { ArrayList<Float>(TouchBiasMath.TAPS_PER_ZONE) }
    private val zoneDy = Array(KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES) { ArrayList<Float>(TouchBiasMath.TAPS_PER_ZONE) }
    private var stepIdx = 0
    private var lastTapX = -1f
    private var lastTapY = -1f
    private var lastTapWasBad = false
    private var pulsing = false
    private val haloRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.imeBg }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.keyBg }
    private val fnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.fnKeyBg }
    private val dimVeilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (palette.isDark) Color.argb(122, 0, 0, 0) else Color.argb(86, 15, 23, 42)
    }
    private val activeTargetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF2E78") }
    private val activeHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val activeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
        color = Color.WHITE
    }
    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.WHITE
    }
    private val keyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.keyMainText
        alpha = 148
        textAlign = Paint.Align.CENTER
        textSize = (17f * (prefs.fontScalePercent / 100f)).coerceIn(13f, 22f) * density
    }
    private val activeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = (20f * (prefs.fontScalePercent / 100f)).coerceIn(15f, 26f) * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val goodTapDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 16, 185, 129)
    }
    private val badTapDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 239, 68, 68)
    }

    private val pulseTicker = object : Runnable {
        override fun run() {
            if (!pulsing || !isAttachedToWindow || stepIdx >= steps.size) return
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        rebuildLayout(isEnglish = false)
    }

    fun startPulse() {
        if (pulsing) return
        pulsing = true
        postOnAnimation(pulseTicker)
    }

    fun stopPulse() {
        pulsing = false
        removeCallbacks(pulseTicker)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (pulsing && stepIdx < steps.size) {
            removeCallbacks(pulseTicker)
            postOnAnimation(pulseTicker)
        }
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        super.onDetachedFromWindow()
    }

    fun currentTargetLabel(): String = activeTargetCell()?.label.orEmpty()

    fun currentTargetZoneLabel(): String = steps.getOrNull(stepIdx)?.zoneLabel.orEmpty()

    fun snapshotSamples(): Pair<Array<FloatArray>, Array<FloatArray>> =
        Array(zoneDx.size) { i -> zoneDx[i].toFloatArray() } to
            Array(zoneDy.size) { i -> zoneDy[i].toFloatArray() }

    internal fun snapshotInProgressState(): Triple<Int, List<CalStep>, Pair<Array<FloatArray>, Array<FloatArray>>> =
        Triple(stepIdx, steps.toList(), snapshotSamples())

    internal fun restoreInProgressState(
        stepIdx: Int,
        savedSteps: List<CalStep>,
        samples: Pair<Array<FloatArray>, Array<FloatArray>>,
    ) {
        if (savedSteps.isEmpty()) return
        steps = savedSteps
        this.stepIdx = stepIdx.coerceIn(0, savedSteps.size)
        lastTapX = -1f
        lastTapY = -1f
        lastTapWasBad = false
        for (i in zoneDx.indices) {
            zoneDx[i].clear()
            zoneDy[i].clear()
            samples.first.getOrNull(i)?.forEach { if (it.isFinite()) zoneDx[i].add(it) }
            samples.second.getOrNull(i)?.forEach { if (it.isFinite()) zoneDy[i].add(it) }
        }
        if (pulsing && isAttachedToWindow && this.stepIdx < steps.size) {
            removeCallbacks(pulseTicker)
            postOnAnimation(pulseTicker)
        }
        invalidate()
    }

    fun setEnglishLayout(isEnglish: Boolean) {
        rebuildLayout(isEnglish)
        requestLayout()
        invalidate()
    }

    fun resetCalibration() {
        steps = buildRandomFullKeyboardSteps(englishMode)
        stepIdx = 0
        lastTapX = -1f
        lastTapY = -1f
        lastTapWasBad = false
        for (i in zoneDx.indices) {
            zoneDx[i].clear()
            zoneDy[i].clear()
        }
        if (pulsing && isAttachedToWindow) {
            removeCallbacks(pulseTicker)
            postOnAnimation(pulseTicker)
        }
        invalidate()
    }

    private fun buildRandomFullKeyboardSteps(isEnglish: Boolean): List<CalStep> {
        // Each of the 12 spatial zones (3 rows x 4 cols) provides a pool of real keys;
        // pick 2 distinct keys + 1 repeat per zone (36 taps total) and shuffle across the ENTIRE keyboard
        // without any left/right hand split.
        val zonePools: List<List<CalStep>> = if (isEnglish) {
            listOf(
                // Top row (row 0)
                listOf(CalStep(0, 0, 0, 0, "最上·最左區"), CalStep(0, 1, 0, 0, "最上·最左區")), // q, w
                listOf(CalStep(0, 2, 0, 1, "最上·左中區"), CalStep(0, 3, 0, 1, "最上·左中區"), CalStep(0, 4, 0, 1, "最上·左中區")), // e, r, t
                listOf(CalStep(0, 5, 0, 2, "最上·右中區"), CalStep(0, 6, 0, 2, "最上·右中區"), CalStep(0, 7, 0, 2, "最上·右中區")), // y, u, i
                listOf(CalStep(0, 8, 0, 3, "最上·最右區"), CalStep(0, 9, 0, 3, "最上·最右區")), // o, p
                // Mid row (row 1)
                listOf(CalStep(1, 0, 1, 0, "中排·最左區"), CalStep(1, 1, 1, 0, "中排·最左區")), // a, s
                listOf(CalStep(1, 2, 1, 1, "中排·左中區"), CalStep(1, 3, 1, 1, "中排·左中區"), CalStep(1, 4, 1, 1, "中排·左中區")), // d, f, g
                listOf(CalStep(1, 5, 1, 2, "中排·右中區"), CalStep(1, 6, 1, 2, "中排·右中區")), // h, j
                listOf(CalStep(1, 7, 1, 3, "中排·最右區"), CalStep(1, 8, 1, 3, "中排·最右區")), // k, l
                // Bottom row (row 2)
                listOf(CalStep(2, 1, 2, 0, "最下·最左區"), CalStep(2, 2, 2, 0, "最下·最左區")), // z, x
                listOf(CalStep(2, 3, 2, 1, "最下·左中區"), CalStep(2, 4, 2, 1, "最下·左中區")), // c, v
                listOf(CalStep(2, 5, 2, 2, "最下·右中區"), CalStep(2, 6, 2, 2, "最下·右中區")), // b, n
                listOf(CalStep(2, 7, 2, 3, "最下·最右區"), CalStep(2, 8, 2, 3, "最下·最右區")), // m, ⌫
            )
        } else {
            listOf(
                // Top row (char row 0)
                listOf(CalStep(0, 0, 0, 0, "最上·最左區"), CalStep(0, 1, 0, 0, "最上·最左區")), // ㄅ, ㄉ
                listOf(CalStep(0, 2, 0, 1, "最上·左中區"), CalStep(0, 3, 0, 1, "最上·左中區"), CalStep(0, 4, 0, 1, "最上·左中區")), // ˇ, ˋ, ㄓ
                listOf(CalStep(0, 5, 0, 2, "最上·右中區"), CalStep(0, 6, 0, 2, "最上·右中區"), CalStep(0, 7, 0, 2, "最上·右中區")), // ˊ, ˙, ㄚ
                listOf(CalStep(0, 8, 0, 3, "最上·最右區"), CalStep(0, 9, 0, 3, "最上·最右區")), // ㄞ, ㄢ
                // Mid rows (char rows 1 & 2)
                listOf(CalStep(1, 0, 1, 0, "中排·最左區"), CalStep(1, 1, 1, 0, "中排·最左區"), CalStep(2, 0, 1, 0, "中排·最左區"), CalStep(2, 1, 1, 0, "中排·最左區")),
                listOf(CalStep(1, 2, 1, 1, "中排·左中區"), CalStep(1, 3, 1, 1, "中排·左中區"), CalStep(1, 4, 1, 1, "中排·左中區"), CalStep(2, 2, 1, 1, "中排·左中區"), CalStep(2, 3, 1, 1, "中排·左中區"), CalStep(2, 4, 1, 1, "中排·左中區")),
                listOf(CalStep(1, 5, 1, 2, "中排·右中區"), CalStep(1, 6, 1, 2, "中排·右中區"), CalStep(1, 7, 1, 2, "中排·右中區"), CalStep(2, 5, 1, 2, "中排·右中區"), CalStep(2, 6, 1, 2, "中排·右中區"), CalStep(2, 7, 1, 2, "中排·右中區")),
                listOf(CalStep(1, 8, 1, 3, "中排·最右區"), CalStep(1, 9, 1, 3, "中排·最右區"), CalStep(2, 8, 1, 3, "中排·最右區"), CalStep(2, 9, 1, 3, "中排·最右區")),
                // Bottom row (char row 3)
                listOf(CalStep(3, 0, 2, 0, "最下·最左區"), CalStep(3, 1, 2, 0, "最下·最左區")), // ㄈ, ㄌ
                listOf(CalStep(3, 2, 2, 1, "最下·左中區"), CalStep(3, 3, 2, 1, "最下·左中區"), CalStep(3, 4, 2, 1, "最下·左中區")), // ㄏ, ㄒ, ㄖ
                listOf(CalStep(3, 5, 2, 2, "最下·右中區"), CalStep(3, 6, 2, 2, "最下·右中區"), CalStep(3, 7, 2, 2, "最下·右中區")), // ㄙ, ㄩ, ㄝ
                listOf(CalStep(3, 8, 2, 3, "最下·最右區"), CalStep(3, 9, 2, 3, "最下·最右區")), // ㄡ, ㄥ
            )
        }
        return TouchBiasMath.buildRandomizedZoneSteps(zonePools, zoneOf = { it.zoneIdx })
    }

    private fun rebuildLayout(isEnglish: Boolean) {
        englishMode = isEnglish
        val list = ArrayList<List<KeyCell>>()
        val includeNumRow = if (isEnglish) prefs.numberRowEnglish else prefs.numberRowZhuyin
        if (includeNumRow) {
            list.add(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { KeyCell(it, 1f) })
        }
        charRowStart = list.size

        if (isEnglish) {
            list.add(listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map { KeyCell(it, 1f) })
            list.add(listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map { KeyCell(it, 1f) })
            list.add(
                listOf(
                    KeyCell("⇧", 1.50f, isFunc = true),
                    KeyCell("z", 1f), KeyCell("x", 1f), KeyCell("c", 1f),
                    KeyCell("v", 1f), KeyCell("b", 1f), KeyCell("n", 1f), KeyCell("m", 1f),
                    KeyCell("⌫", 1.50f, isFunc = true),
                ),
            )
            list.add(
                listOf(
                    KeyCell("En/中", 1.45f, isFunc = true),
                    KeyCell("123", 1.15f, isFunc = true),
                    KeyCell(",", 0.9f, isFunc = true),
                    KeyCell("Space", 4.1f),
                    KeyCell(".", 0.9f, isFunc = true),
                    KeyCell("↵", 1.5f, isFunc = true),
                ),
            )
        } else {
            list.add(listOf("ㄅ", "ㄉ", "ˇ", "ˋ", "ㄓ", "ˊ", "˙", "ㄚ", "ㄞ", "ㄢ").map { KeyCell(it, 1f) })
            list.add(listOf("ㄆ", "ㄊ", "ㄍ", "ㄐ", "ㄔ", "ㄗ", "ㄧ", "ㄛ", "ㄟ", "ㄣ").map { KeyCell(it, 1f) })
            list.add(listOf("ㄇ", "ㄋ", "ㄎ", "ㄑ", "ㄕ", "ㄘ", "ㄨ", "ㄜ", "ㄠ", "ㄤ").map { KeyCell(it, 1f) })
            list.add(listOf("ㄈ", "ㄌ", "ㄏ", "ㄒ", "ㄖ", "ㄙ", "ㄩ", "ㄝ", "ㄡ", "ㄥ").map { KeyCell(it, 1f) })
            list.add(
                listOf(
                    KeyCell("中/En", 1.35f, isFunc = true),
                    KeyCell("123", 1.05f, isFunc = true),
                    KeyCell("，", 0.9f, isFunc = true),
                    KeyCell(AppI18n.t("touch.cal.space_zh", "空白 / 一聲"), 2.4f),
                    KeyCell("。", 0.9f, isFunc = true),
                    KeyCell("ㄦ", 0.9f),
                    KeyCell("⌫", 1.15f, isFunc = true),
                    KeyCell("↵", 1.35f, isFunc = true),
                ),
            )
        }
        rows = list
        resetCalibration()
        layoutKeyRects()
    }

    private fun desiredHeightPx(): Int {
        val rowCount = rows.size.coerceAtLeast(4)
        val scale = prefs.heightPercent / 100f
        val baseRowDp = when {
            rowCount <= 4 -> 56f
            rowCount >= 6 -> 44.5f
            else -> 51f
        }
        val rowHeightPx = (baseRowDp * scale * density).toInt()
        return rowCount * rowHeightPx + (10f * density).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, desiredHeightPx())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeyRects()
    }

    private fun layoutKeyRects() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || rows.isEmpty()) return

        val padX = 2.5f * density
        val padTop = 4f * density
        val padBottom = 4f * density
        val usableW = w - padX * 2f
        val usableH = h - padTop - padBottom
        val rowH = ((usableH - rowGapPx * (rows.size - 1)) / rows.size).coerceAtLeast(1f)

        for (rIdx in rows.indices) {
            val row = rows[rIdx]
            var totalW = 0f
            for (k in row) totalW += k.weight
            val unitW = ((usableW - keyGapPx * (row.size - 1)) / totalW.coerceAtLeast(1f)).coerceAtLeast(1f)
            val top = padTop + rIdx * (rowH + rowGapPx)
            val bottom = top + rowH
            var x = padX
            for (k in row) {
                val kw = unitW * k.weight
                k.rect.set(x, top, x + kw, bottom)
                x += kw + keyGapPx
            }
        }
    }

    private fun activeTargetCell(): KeyCell? {
        if (stepIdx >= steps.size) return null
        val st = steps[stepIdx]
        val rowIdx = charRowStart + st.row
        return rows.getOrNull(rowIdx)?.getOrNull(st.col)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(bgPaint.color)
        val activeCell = activeTargetCell()

        // Pass 1: draw non-target keys dimmed so the active key stands out unmistakably
        for (row in rows) {
            for (cell in row) {
                if (cell === activeCell) continue
                canvas.drawRoundRect(cell.rect, cornerPx, cornerPx, if (cell.isFunc) fnPaint else keyPaint)
                if (activeCell != null) {
                    canvas.drawRoundRect(cell.rect, cornerPx, cornerPx, dimVeilPaint)
                }
                val ty = cell.rect.centerY() - (keyTextPaint.descent() + keyTextPaint.ascent()) * 0.5f
                canvas.drawText(cell.label, cell.rect.centerX(), ty, keyTextPaint)
            }
        }

        // Pass 2: tap feedback marker behind target spotlight
        if (lastTapX >= 0f && lastTapY >= 0f) {
            canvas.drawCircle(
                lastTapX,
                lastTapY,
                5f * density,
                if (lastTapWasBad) badTapDotPaint else goodTapDotPaint,
            )
        }

        // Pass 3: unified pulsing neon target keycap + outer glow + centered bullseye crosshair
        if (activeCell != null) {
            val tSec = SystemClock.uptimeMillis() / 1000.0
            val pulse = ((sin(tSec * 2.0 * PI * 1.45) + 1.0) * 0.5).toFloat()
            val haloExpand = (1.5f + 4.0f * pulse) * density
            val haloAlpha = (210 - (120 * pulse)).toInt().coerceIn(70, 220)

            activeHaloPaint.color = Color.argb(haloAlpha, 255, 46, 120)
            activeHaloPaint.strokeWidth = (2.6f + 1.8f * pulse) * density
            haloRect.set(
                activeCell.rect.left - haloExpand,
                activeCell.rect.top - haloExpand,
                activeCell.rect.right + haloExpand,
                activeCell.rect.bottom + haloExpand,
            )
            canvas.drawRoundRect(haloRect, cornerPx + haloExpand * 0.5f, cornerPx + haloExpand * 0.5f, activeHaloPaint)

            canvas.drawRoundRect(activeCell.rect, cornerPx, cornerPx, activeTargetPaint)
            canvas.drawRoundRect(activeCell.rect, cornerPx, cornerPx, activeRingPaint)

            // Subtle centered bullseye crosshair behind the key label (replaces top-edge downward
            // arrow which biased users to tap below the keycap center during calibration).
            val cx = activeCell.rect.centerX()
            val cy = activeCell.rect.centerY()
            val crossR = (minOf(activeCell.rect.width(), activeCell.rect.height()) * 0.34f).coerceAtLeast(8f * density)
            arrowStrokePaint.alpha = 95
            canvas.drawLine(cx - crossR, cy, cx + crossR, cy, arrowStrokePaint)
            canvas.drawLine(cx, cy - crossR, cx, cy + crossR, arrowStrokePaint)
            arrowStrokePaint.alpha = 255

            val ty = cy - (activeTextPaint.descent() + activeTextPaint.ascent()) * 0.5f
            canvas.drawText(activeCell.label, cx, ty, activeTextPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return true
        if (stepIdx >= steps.size) return true

        val st = steps[stepIdx]
        val cell = activeTargetCell() ?: return true
        val tapX = event.x
        val tapY = event.y
        val compDx = cell.rect.centerX() - tapX
        val compDy = cell.rect.centerY() - tapY
        lastTapX = tapX
        lastTapY = tapY

        if (!TouchBiasMath.isValidTapSample(compDx, compDy, density)) {
            lastTapWasBad = true
            performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.REJECT
                } else {
                    HapticFeedbackConstants.LONG_PRESS
                },
            )
            invalidate()
            onProgress(stepIdx, steps.size, cell.label, st.zoneLabel, true, null)
            return true
        }

        lastTapWasBad = false
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        val zoneIdx = st.zoneIdx
        zoneDx[zoneIdx].add(compDx)
        zoneDy[zoneIdx].add(compDy)
        stepIdx += 1
        invalidate()

        if (stepIdx >= steps.size) {
            val dxArr = Array(zoneDx.size) { i -> zoneDx[i].toFloatArray() }
            val dyArr = Array(zoneDy.size) { i -> zoneDy[i].toFloatArray() }
            val result = TouchBiasMath.computeZoneGridHalfDp(dxArr, dyArr, density)
            onProgress(stepIdx, steps.size, "", st.zoneLabel, false, result)
        } else {
            val next = steps[stepIdx]
            val nextLabel = activeTargetCell()?.label.orEmpty()
            onProgress(stepIdx, steps.size, nextLabel, next.zoneLabel, false, null)
        }
        return true
    }
}
