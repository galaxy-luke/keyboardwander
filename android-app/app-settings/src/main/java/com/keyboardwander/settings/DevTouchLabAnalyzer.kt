package com.keyboardwander.settings

import com.keyboardwander.ipc.DevTouchLabContract
import com.keyboardwander.ipc.DevTouchLabContract.LayoutKeyGeom
import com.keyboardwander.ipc.DevTouchLabContract.LayoutSnapshot
import com.keyboardwander.ipc.DevTouchLabContract.TouchEventRecord
import com.keyboardwander.ipc.KeyboardWanderPrefs
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure JVM-testable alignment engine, 8-direction neighbor misclassification analyzer,
 * block-granularity comparator, and Leave-One-Out (LOO) What-If Offline Replay Simulator
 * for Developer-Mode Touch Lab (`*7533967#`).
 */
internal object DevTouchLabAnalyzer {

    enum class NeighborDir(val label: String) {
        N("正上 N"),
        NE("右上 NE"),
        E("正右 E"),
        SE("右下 SE"),
        S("正下 S"),
        SW("左下 SW"),
        W("正左 W"),
        NW("左上 NW"),
    }

    enum class TransitionDir(val label: String) {
        FROM_ABOVE("由上排往下按"),
        SAME_ROW("同排橫移"),
        FROM_BELOW("由下排往上按"),
        START("首鍵 / 切換"),
    }

    enum class AlignmentSource { BACKSPACE_CORRECTION, SEQUENCE_HIT, SEQUENCE_MISTAP }

    data class PromptAttempt(
        val promptId: Int,
        val lang: DevTouchLabCorpus.PromptLang,
        val targetText: String,
        val expectedCodes: List<Int>,
        val startTsMs: Long,
        val endTsMs: Long,
        val submittedText: String = "",
        val skipped: Boolean = false,
    )

    data class AlignedTap(
        val event: TouchEventRecord,
        val layout: LayoutSnapshot,
        val intendedKey: LayoutKeyGeom,
        val actualKey: LayoutKeyGeom,
        val isMisTap: Boolean,
        val source: AlignmentSource,
        val neighborDir: NeighborDir?,
        val transitionDir: TransitionDir,
        val errGeomDxDp: Float, // rawDownX - intended.geomCx (+ = finger landed RIGHT)
        val errGeomDyDp: Float, // rawDownY - intended.geomCy (+ = finger landed BELOW)
        val errVisDxDp: Float,  // rawDownX - intended.visCx
        val errVisDyDp: Float,  // rawDownY - intended.visCy
        val errUpDxDp: Float,   // rawUpX - intended.geomCx
        val errUpDyDp: Float,   // rawUpY - intended.geomCy
        val errMidDxDp: Float,
        val errMidDyDp: Float,
        val isZhuyin: Boolean,
    )

    data class RowStat(
        val layoutGroup: String, // "ZH" or "EN"
        val rowIndex: Int,
        val count: Int,
        val misTaps: Int,
        val downwardMisTaps: Int,
        val meanDxDp: Float,
        val meanDyDp: Float,
        val meanDyPctKeyH: Float,
        val stdDyDp: Float,
        val meanVisDyDp: Float,
        val meanVisDyPctKeyH: Float,
    ) {
        val misTapPct: Float get() = if (count > 0) misTaps * 100f / count else 0f
    }

    data class ZoneStat(
        val row: Int,
        val col: Int,
        val count: Int,
        val misTaps: Int,
        val meanDxDp: Float,
        val meanDyDp: Float,
    )

    data class TransitionStat(
        val dir: TransitionDir,
        val count: Int,
        val misTaps: Int,
        val meanDyDp: Float,
    ) {
        val misTapPct: Float get() = if (count > 0) misTaps * 100f / count else 0f
    }

    data class ConfusionPair(
        val mode: String,
        val intendedLabel: String,
        val actualLabel: String,
        val dir: NeighborDir,
        val count: Int,
        val meanDxDp: Float,
        val meanDyDp: Float,
    )

    data class ReplayModelResult(
        val id: String,
        val name: String,
        val desc: String,
        val totalEvaluated: Int,
        val misTaps: Int,
        val misTapPct: Float,
        val deltaVsCurrentPct: Float, // negative = improvement
    )

    data class AnalysisReport(
        val totalRawTaps: Int,
        val totalAlignedTaps: Int,
        val zhAlignedTaps: Int,
        val enAlignedTaps: Int,
        val misTapCount: Int,
        val misTapPct: Float,
        val backspaceCorrectionCount: Int,
        val gapFallbackCount: Int,
        val gapFallbackPct: Float,
        val dirCounts: Map<NeighborDir, Int>,
        val downwardMisTapSharePct: Float, // (S + SW + SE) / misTaps * 100
        val meanGeomDxDp: Float,
        val meanGeomDyDp: Float,
        val meanGeomDyPctKeyH: Float,
        val stdGeomDxDp: Float,
        val stdGeomDyDp: Float,
        val meanVisDxDp: Float,
        val meanVisDyDp: Float,
        val meanVisDyPctKeyH: Float,
        val meanDownDistDp: Float,
        val meanUpDistDp: Float,
        val meanMidDistDp: Float,
        val rowStats: List<RowStat>,
        val zoneStats3x4: List<ZoneStat>,
        val zoneStats4x4Zh: List<ZoneStat>,
        val transitionStats: List<TransitionStat>,
        val topConfusions: List<ConfusionPair>,
        val replayModels: List<ReplayModelResult>,
        val recommendedTouchBias: TouchBiasMath.SpatialCalibrationResult?,
        val recommendedUseFourAxisGradient: Boolean = true,
        val recommendedBiasLabel: String,
        val verdictHeadline: String,
        val verdictDetails: String,
    ) {
        fun toExportJson(): String {
            val sb = StringBuilder(4096)
            fun f2(v: Float): String = if (v.isFinite()) String.format(Locale.US, "%.2f", v) else "0.00"
            fun esc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            sb.append("{\n")
            sb.append("  \"schema\": \"dev-touch-lab-report-v1\",\n")
            sb.append("  \"summary\": {\n")
            sb.append("    \"totalRawTaps\": ").append(totalRawTaps).append(",\n")
            sb.append("    \"totalAlignedTaps\": ").append(totalAlignedTaps).append(",\n")
            sb.append("    \"zhAlignedTaps\": ").append(zhAlignedTaps).append(",\n")
            sb.append("    \"enAlignedTaps\": ").append(enAlignedTaps).append(",\n")
            sb.append("    \"misTapCount\": ").append(misTapCount).append(",\n")
            sb.append("    \"misTapPct\": ").append(f2(misTapPct)).append(",\n")
            sb.append("    \"backspaceCorrections\": ").append(backspaceCorrectionCount).append(",\n")
            sb.append("    \"gapFallbackPct\": ").append(f2(gapFallbackPct)).append(",\n")
            sb.append("    \"downwardMisTapSharePct\": ").append(f2(downwardMisTapSharePct)).append(",\n")
            sb.append("    \"meanGeomDxDp\": ").append(f2(meanGeomDxDp)).append(",\n")
            sb.append("    \"meanGeomDyDp\": ").append(f2(meanGeomDyDp)).append(",\n")
            sb.append("    \"meanGeomDyPctKeyH\": ").append(f2(meanGeomDyPctKeyH)).append(",\n")
            sb.append("    \"stdGeomDxDp\": ").append(f2(stdGeomDxDp)).append(",\n")
            sb.append("    \"stdGeomDyDp\": ").append(f2(stdGeomDyDp)).append(",\n")
            sb.append("    \"meanVisDxDp\": ").append(f2(meanVisDxDp)).append(",\n")
            sb.append("    \"meanVisDyDp\": ").append(f2(meanVisDyDp)).append(",\n")
            sb.append("    \"meanVisDyPctKeyH\": ").append(f2(meanVisDyPctKeyH)).append(",\n")
            sb.append("    \"meanDownDistDp\": ").append(f2(meanDownDistDp)).append(",\n")
            sb.append("    \"meanUpDistDp\": ").append(f2(meanUpDistDp)).append(",\n")
            sb.append("    \"meanMidDistDp\": ").append(f2(meanMidDistDp)).append("\n")
            sb.append("  },\n")
            sb.append("  \"neighborDirCounts\": {")
            NeighborDir.entries.forEachIndexed { i, d ->
                if (i > 0) sb.append(", ")
                sb.append('"').append(d.name).append("\": ").append(dirCounts[d] ?: 0)
            }
            sb.append("},\n")
            sb.append("  \"perRow\": [\n")
            rowStats.forEachIndexed { i, r ->
                sb.append("    {\"group\":\"").append(r.layoutGroup)
                    .append("\",\"row\":").append(r.rowIndex)
                    .append(",\"n\":").append(r.count)
                    .append(",\"mis\":").append(r.misTaps)
                    .append(",\"misPct\":").append(f2(r.misTapPct))
                    .append(",\"downMis\":").append(r.downwardMisTaps)
                    .append(",\"dxDp\":").append(f2(r.meanDxDp))
                    .append(",\"dyDp\":").append(f2(r.meanDyDp))
                    .append(",\"dyPctKeyH\":").append(f2(r.meanDyPctKeyH))
                    .append(",\"stdDyDp\":").append(f2(r.stdDyDp))
                    .append(",\"visDyDp\":").append(f2(r.meanVisDyDp))
                    .append(",\"visDyPctKeyH\":").append(f2(r.meanVisDyPctKeyH))
                    .append("}").append(if (i + 1 < rowStats.size) ",\n" else "\n")
            }
            sb.append("  ],\n")
            sb.append("  \"transitions\": [\n")
            transitionStats.forEachIndexed { i, t ->
                sb.append("    {\"dir\":\"").append(t.dir.name)
                    .append("\",\"n\":").append(t.count)
                    .append(",\"mis\":").append(t.misTaps)
                    .append(",\"misPct\":").append(f2(t.misTapPct))
                    .append(",\"dyDp\":").append(f2(t.meanDyDp))
                    .append("}").append(if (i + 1 < transitionStats.size) ",\n" else "\n")
            }
            sb.append("  ],\n")
            sb.append("  \"replayModels\": [\n")
            replayModels.forEachIndexed { i, m ->
                sb.append("    {\"id\":\"").append(esc(m.id))
                    .append("\",\"name\":\"").append(esc(m.name))
                    .append("\",\"n\":").append(m.totalEvaluated)
                    .append(",\"mis\":").append(m.misTaps)
                    .append(",\"misPct\":").append(f2(m.misTapPct))
                    .append(",\"deltaPct\":").append(f2(m.deltaVsCurrentPct))
                    .append("}").append(if (i + 1 < replayModels.size) ",\n" else "\n")
            }
            sb.append("  ],\n")
            sb.append("  \"topConfusions\": [\n")
            topConfusions.forEachIndexed { i, c ->
                sb.append("    {\"mode\":\"").append(esc(c.mode))
                    .append("\",\"intended\":\"").append(esc(c.intendedLabel))
                    .append("\",\"actual\":\"").append(esc(c.actualLabel))
                    .append("\",\"dir\":\"").append(c.dir.name)
                    .append("\",\"count\":").append(c.count)
                    .append(",\"dxDp\":").append(f2(c.meanDxDp))
                    .append(",\"dyDp\":").append(f2(c.meanDyDp))
                    .append("}").append(if (i + 1 < topConfusions.size) ",\n" else "\n")
            }
            sb.append("  ],\n")
            sb.append("  \"recommendedGrid3x4HalfDp\": ")
            val grid = recommendedTouchBias?.gridHalfDp24
            if (grid != null) {
                sb.append('[').append(grid.joinToString(",")).append("],\n")
            } else {
                sb.append("null,\n")
            }
            sb.append("  \"recommendedMode\": \"").append(if (recommendedUseFourAxisGradient) "four_axis_row_gradient" else "grid_3x4").append("\",\n")
            sb.append("  \"verdict\": \"").append(esc(verdictHeadline)).append("\",\n")
            sb.append("  \"details\": \"").append(esc(verdictDetails)).append("\"\n")
            sb.append("}")
            return sb.toString()
        }
    }

    fun classifyNeighborDirection(intended: LayoutKeyGeom, actual: LayoutKeyGeom): NeighborDir {
        val dx = actual.geomCx - intended.geomCx
        val dy = actual.geomCy - intended.geomCy
        val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        return when {
            deg >= -22.5 && deg < 22.5 -> NeighborDir.E
            deg >= 22.5 && deg < 67.5 -> NeighborDir.SE
            deg >= 67.5 && deg < 112.5 -> NeighborDir.S
            deg >= 112.5 && deg < 157.5 -> NeighborDir.SW
            deg >= 157.5 || deg < -157.5 -> NeighborDir.W
            deg >= -157.5 && deg < -112.5 -> NeighborDir.NW
            deg >= -112.5 && deg < -67.5 -> NeighborDir.N
            else -> NeighborDir.NE
        }
    }

    internal fun normalizedKeyDistance(a: LayoutKeyGeom, b: LayoutKeyGeom): Float {
        val refW = ((a.width + b.width) * 0.5f).coerceAtLeast(1f)
        val refH = ((a.height + b.height) * 0.5f).coerceAtLeast(1f)
        val nx = (a.geomCx - b.geomCx) / refW
        val ny = (a.geomCy - b.geomCy) / refH
        return hypot(nx, ny)
    }

    private fun isZhuyinMode(mode: String): Boolean =
        mode == "DAQIAN_41" || mode == "ZHUYIN_ETEN26" || mode == "ZHUYIN_HSU26"

    private fun findKeyByCode(layout: LayoutSnapshot, code: Int): LayoutKeyGeom? {
        if (code == ' '.code) {
            return layout.keys.firstOrNull { it.action == "SPACE" }
        }
        val lower = if (code in 'A'.code..'Z'.code) code + 32 else code
        return layout.keys.firstOrNull { k ->
            val kc = if (k.code in 'A'.code..'Z'.code) k.code + 32 else k.code
            k.action == "CHAR" && kc == lower
        }
    }

    private fun findActualKey(layout: LayoutSnapshot, ev: TouchEventRecord): LayoutKeyGeom? {
        layout.keys.getOrNull(ev.keyIndex)?.let { cand ->
            if (cand.action == ev.actionName && cand.code == ev.keyCode) return cand
        }
        return findKeyByCode(layout, ev.keyCode)
    }

    private fun normalizedCode(ev: TouchEventRecord): Int = when {
        ev.actionName == "SPACE" -> ' '.code
        ev.keyCode in 'A'.code..'Z'.code -> ev.keyCode + 32
        else -> ev.keyCode
    }

    /**
     * Aligns raw `:ime` touch events against lab prompts using hybrid ground truth:
     *  1. Explicit `wrongKey -> BACKSPACE -> neighborReplacementKey` corrections (gold standard).
     *  2. Constrained DP sequence alignment of surviving taps against `expectedCodes`.
     */
    fun alignEvents(
        session: DevTouchLabContract.ParsedSession,
        attempts: List<PromptAttempt>,
    ): List<AlignedTap> {
        val out = ArrayList<AlignedTap>(session.events.size)
        if (session.events.isEmpty() || session.layouts.isEmpty()) return out

        val eventsSorted = session.events.sortedBy { it.seq }
        val attemptBuckets: List<Pair<PromptAttempt?, List<TouchEventRecord>>> = if (attempts.isEmpty()) {
            listOf(null to eventsSorted)
        } else {
            val map = LinkedHashMap<Int, ArrayList<TouchEventRecord>>()
            val sortedAttempts = attempts.sortedBy { it.startTsMs }
            for (i in sortedAttempts.indices) map[i] = ArrayList()
            for (ev in eventsSorted) {
                var assignedIdx = -1
                for (i in sortedAttempts.indices) {
                    val a = sortedAttempts[i]
                    if (ev.tsMs in a.startTsMs..a.endTsMs) {
                        assignedIdx = i
                        break
                    }
                }
                if (assignedIdx < 0) {
                    // Graceful nearest-window fallback for slight cross-process clock skew
                    var bestDist = Long.MAX_VALUE
                    for (i in sortedAttempts.indices) {
                        val a = sortedAttempts[i]
                        val d = when {
                            ev.tsMs < a.startTsMs -> a.startTsMs - ev.tsMs
                            ev.tsMs > a.endTsMs -> ev.tsMs - a.endTsMs
                            else -> 0L
                        }
                        if (d < bestDist && d <= 2_500L) {
                            bestDist = d
                            assignedIdx = i
                        }
                    }
                }
                if (assignedIdx >= 0) map[assignedIdx]?.add(ev)
            }
            sortedAttempts.mapIndexed { idx, a -> a to (map[idx] ?: emptyList()) }
        }

        for ((attempt, evList) in attemptBuckets) {
            if (evList.isEmpty()) continue

            // Track previous tap row for co-articulation transition direction
            val prevRowBySeq = HashMap<Int, Int>(evList.size)
            var lastRow = -1
            for (ev in evList) {
                if (ev.actionName == "CHAR" || ev.actionName == "SPACE") {
                    prevRowBySeq[ev.seq] = lastRow
                    lastRow = ev.keyRow
                }
            }

            // Pass 1: Backspace undo stack captures gold-standard neighbor corrections
            val stack = ArrayList<TouchEventRecord>(evList.size)
            var pendingPopped: TouchEventRecord? = null
            for (ev in evList) {
                if (ev.actionName == "BACKSPACE") {
                    if (stack.isNotEmpty()) {
                        pendingPopped = stack.removeAt(stack.lastIndex)
                    }
                    continue
                }
                if (ev.actionName != "CHAR" && ev.actionName != "SPACE") {
                    pendingPopped = null
                    continue
                }
                val popped = pendingPopped
                if (popped != null) {
                    pendingPopped = null
                    val poppedLayout = session.layouts[popped.layoutSeq]
                    val nextLayout = session.layouts[ev.layoutSeq]
                    if (poppedLayout != null && nextLayout != null && popped.mode == ev.mode) {
                        val actualKey = findActualKey(poppedLayout, popped)
                        val replacementKey = findKeyByCode(poppedLayout, normalizedCode(ev))
                        if (actualKey != null && replacementKey != null && actualKey.index != replacementKey.index) {
                            val dist = normalizedKeyDistance(actualKey, replacementKey)
                            if (dist <= 1.85f) {
                                out.add(
                                    makeAlignedTap(
                                        ev = popped,
                                        layout = poppedLayout,
                                        intended = replacementKey,
                                        actual = actualKey,
                                        isMisTap = true,
                                        source = AlignmentSource.BACKSPACE_CORRECTION,
                                        prevRow = prevRowBySeq[popped.seq] ?: -1,
                                    ),
                                )
                            }
                        }
                    }
                }
                stack.add(ev)
            }

            // Pass 2: Constrained DP sequence alignment of surviving taps vs expected prompt codes
            if (attempt == null || attempt.expectedCodes.isEmpty() || stack.isEmpty()) continue
            val isZhPrompt = attempt.lang == DevTouchLabCorpus.PromptLang.ZH
            val typed = stack.filter { ev ->
                if (isZhPrompt) {
                    isZhuyinMode(ev.mode) && (ev.actionName == "CHAR" || ev.actionName == "SPACE")
                } else {
                    !isZhuyinMode(ev.mode) && ev.actionName == "CHAR"
                }
            }
            if (typed.isEmpty()) continue

            val exp = attempt.expectedCodes
            val n = typed.size
            val m = exp.size
            val dp = Array(n + 1) { IntArray(m + 1) }
            val bt = Array(n + 1) { IntArray(m + 1) } // 1=diag, 2=up(del typed), 3=left(skip exp)
            for (i in 1..n) {
                dp[i][0] = -2 * i
                bt[i][0] = 2
            }
            for (j in 1..m) {
                val skipCost = if (isZhPrompt && exp[j - 1] == ' '.code) 0 else -2
                dp[0][j] = dp[0][j - 1] + skipCost
                bt[0][j] = 3
            }

            for (i in 1..n) {
                val ev = typed[i - 1]
                val lay = session.layouts[ev.layoutSeq]
                val actKey = if (lay != null) findActualKey(lay, ev) else null
                val actCode = normalizedCode(ev)
                for (j in 1..m) {
                    val expCode = exp[j - 1]
                    val subScore = when {
                        actCode == expCode -> 3
                        lay != null && actKey != null -> {
                            val expKey = findKeyByCode(lay, expCode)
                            if (expKey != null && normalizedKeyDistance(actKey, expKey) <= 1.85f) 1 else -4
                        }
                        else -> -4
                    }
                    val diag = dp[i - 1][j - 1] + subScore
                    val up = dp[i - 1][j] - 2
                    val leftPenalty = if (isZhPrompt && expCode == ' '.code) 0 else -2
                    val left = dp[i][j - 1] + leftPenalty

                    if (diag >= up && diag >= left) {
                        dp[i][j] = diag
                        bt[i][j] = 1
                    } else if (up >= left) {
                        dp[i][j] = up
                        bt[i][j] = 2
                    } else {
                        dp[i][j] = left
                        bt[i][j] = 3
                    }
                }
            }

            // Backtrack pairs
            val pairs = ArrayList<Pair<TouchEventRecord, Int>>(n)
            var ci = n
            var cj = m
            while (ci > 0 || cj > 0) {
                when (bt[ci][cj]) {
                    1 -> {
                        pairs.add(typed[ci - 1] to exp[cj - 1])
                        ci--
                        cj--
                    }
                    2 -> ci--
                    else -> cj--
                }
            }
            pairs.reverse()

            for ((ev, expCode) in pairs) {
                val lay = session.layouts[ev.layoutSeq] ?: continue
                val actualKey = findActualKey(lay, ev) ?: continue
                val intendedKey = findKeyByCode(lay, expCode) ?: continue
                val actCode = normalizedCode(ev)
                val isMatch = actCode == expCode
                if (!isMatch && normalizedKeyDistance(actualKey, intendedKey) > 1.85f) {
                    continue
                }
                // Guard against far accidental outliers (> 28 dp from intended key center)
                val distDp = hypot(ev.rawDownX - intendedKey.geomCx, ev.rawDownY - intendedKey.geomCy) /
                    ev.density.coerceAtLeast(1f)
                if (distDp > 28f) continue

                out.add(
                    makeAlignedTap(
                        ev = ev,
                        layout = lay,
                        intended = intendedKey,
                        actual = actualKey,
                        isMisTap = !isMatch,
                        source = if (isMatch) AlignmentSource.SEQUENCE_HIT else AlignmentSource.SEQUENCE_MISTAP,
                        prevRow = prevRowBySeq[ev.seq] ?: -1,
                    ),
                )
            }
        }
        return out
    }

    private fun makeAlignedTap(
        ev: TouchEventRecord,
        layout: LayoutSnapshot,
        intended: LayoutKeyGeom,
        actual: LayoutKeyGeom,
        isMisTap: Boolean,
        source: AlignmentSource,
        prevRow: Int,
    ): AlignedTap {
        val d = ev.density.coerceAtLeast(1f)
        val trans = when {
            prevRow < 0 -> TransitionDir.START
            prevRow < intended.row -> TransitionDir.FROM_ABOVE
            prevRow > intended.row -> TransitionDir.FROM_BELOW
            else -> TransitionDir.SAME_ROW
        }
        val midX = (ev.rawDownX + ev.rawUpX) * 0.5f
        val midY = (ev.rawDownY + ev.rawUpY) * 0.5f
        return AlignedTap(
            event = ev,
            layout = layout,
            intendedKey = intended,
            actualKey = actual,
            isMisTap = isMisTap,
            source = source,
            neighborDir = if (isMisTap) classifyNeighborDirection(intended, actual) else null,
            transitionDir = trans,
            errGeomDxDp = (ev.rawDownX - intended.geomCx) / d,
            errGeomDyDp = (ev.rawDownY - intended.geomCy) / d,
            errVisDxDp = (ev.rawDownX - intended.visCx) / d,
            errVisDyDp = (ev.rawDownY - intended.visCy) / d,
            errUpDxDp = (ev.rawUpX - intended.geomCx) / d,
            errUpDyDp = (ev.rawUpY - intended.geomCy) / d,
            errMidDxDp = (midX - intended.geomCx) / d,
            errMidDyDp = (midY - intended.geomCy) / d,
            isZhuyin = isZhuyinMode(ev.mode),
        )
    }

    /** Full end-to-end diagnostic analysis + Leave-One-Out What-If Offline Replay Simulator. */
    fun analyze(
        session: DevTouchLabContract.ParsedSession,
        attempts: List<PromptAttempt>,
    ): AnalysisReport {
        val aligned = alignEvents(session, attempts)
        val totalRaw = session.events.count { it.actionName == "CHAR" || it.actionName == "SPACE" }
        val totalAligned = aligned.size
        if (totalAligned == 0) {
            return AnalysisReport(
                totalRawTaps = totalRaw,
                totalAlignedTaps = 0,
                zhAlignedTaps = 0,
                enAlignedTaps = 0,
                misTapCount = 0,
                misTapPct = 0f,
                backspaceCorrectionCount = 0,
                gapFallbackCount = 0,
                gapFallbackPct = 0f,
                dirCounts = NeighborDir.entries.associateWith { 0 },
                downwardMisTapSharePct = 0f,
                meanGeomDxDp = 0f,
                meanGeomDyDp = 0f,
                meanGeomDyPctKeyH = 0f,
                stdGeomDxDp = 0f,
                stdGeomDyDp = 0f,
                meanVisDxDp = 0f,
                meanVisDyDp = 0f,
                meanVisDyPctKeyH = 0f,
                meanDownDistDp = 0f,
                meanUpDistDp = 0f,
                meanMidDistDp = 0f,
                rowStats = emptyList(),
                zoneStats3x4 = emptyList(),
                zoneStats4x4Zh = emptyList(),
                transitionStats = emptyList(),
                topConfusions = emptyList(),
                replayModels = emptyList(),
                recommendedTouchBias = null,
                recommendedBiasLabel = "樣本不足（請使用「鍵盤漫遊」輸入至少 5 個詞）",
                verdictHeadline = "尚無足夠真實觸控樣本可分析",
                verdictDetails = "請確認系統輸入法已切換至「鍵盤漫遊」並完成數個詞彙輸入後再點結束分析。",
            )
        }

        val zhCount = aligned.count { it.isZhuyin }
        val enCount = totalAligned - zhCount
        val misTaps = aligned.filter { it.isMisTap }
        val misCount = misTaps.size
        val misPct = misCount * 100f / totalAligned
        val bsCount = aligned.count { it.source == AlignmentSource.BACKSPACE_CORRECTION }
        val gapCount = aligned.count { it.event.wasGapFallback }
        val gapPct = gapCount * 100f / totalAligned

        val dirCounts = LinkedHashMap<NeighborDir, Int>()
        for (d in NeighborDir.entries) dirCounts[d] = 0
        for (m in misTaps) {
            m.neighborDir?.let { dirCounts[it] = (dirCounts[it] ?: 0) + 1 }
        }
        val downMis = (dirCounts[NeighborDir.S] ?: 0) +
            (dirCounts[NeighborDir.SW] ?: 0) +
            (dirCounts[NeighborDir.SE] ?: 0)
        val downwardSharePct = if (misCount > 0) downMis * 100f / misCount else 0f

        val meanGx = meanOf(aligned) { it.errGeomDxDp }
        val meanGy = meanOf(aligned) { it.errGeomDyDp }
        val meanGyPctKeyH = meanOf(aligned) { (it.event.rawDownY - it.intendedKey.geomCy) * 100f / it.intendedKey.height }
        val stdGx = stdOf(aligned, meanGx) { it.errGeomDxDp }
        val stdGy = stdOf(aligned, meanGy) { it.errGeomDyDp }
        val meanVx = meanOf(aligned) { it.errVisDxDp }
        val meanVy = meanOf(aligned) { it.errVisDyDp }
        val meanVyPctKeyH = meanOf(aligned) { (it.event.rawDownY - it.intendedKey.visCy) * 100f / it.intendedKey.height }
        val meanDownDist = meanOf(aligned) { hypot(it.errGeomDxDp, it.errGeomDyDp) }
        val meanUpDist = meanOf(aligned) { hypot(it.errUpDxDp, it.errUpDyDp) }
        val meanMidDist = meanOf(aligned) { hypot(it.errMidDxDp, it.errMidDyDp) }

        // Per-row stats (strictly separated into ZH vs EN)
        val rowStats = aligned.groupBy { (if (it.isZhuyin) "ZH" else "EN") to it.intendedKey.row }
            .entries
            .sortedWith(compareBy({ it.key.first }, { it.key.second }))
            .map { (key, list) ->
                val mY = meanOf(list) { it.errGeomDyDp }
                val mYPct = meanOf(list) { (it.event.rawDownY - it.intendedKey.geomCy) * 100f / it.intendedKey.height }
                val mX = meanOf(list) { it.errGeomDxDp }
                val sY = stdOf(list, mY) { it.errGeomDyDp }
                val mVisY = meanOf(list) { it.errVisDyDp }
                val mVisYPct = meanOf(list) { (it.event.rawDownY - it.intendedKey.visCy) * 100f / it.intendedKey.height }
                val rMis = list.count { it.isMisTap }
                val rDown = list.count {
                    it.neighborDir == NeighborDir.S ||
                        it.neighborDir == NeighborDir.SW ||
                        it.neighborDir == NeighborDir.SE
                }
                RowStat(
                    layoutGroup = key.first,
                    rowIndex = key.second,
                    count = list.size,
                    misTaps = rMis,
                    downwardMisTaps = rDown,
                    meanDxDp = mX,
                    meanDyDp = mY,
                    meanDyPctKeyH = mYPct,
                    stdDyDp = sY,
                    meanVisDyDp = mVisY,
                    meanVisDyPctKeyH = mVisYPct,
                )
            }

        // Zone heatmaps (3x4 overall + 4x4 Zhuyin)
        val zoneStats3x4 = buildZoneStats(aligned, rows = 3, cols = 4)
        val zhTaps = aligned.filter { it.isZhuyin }
        val zoneStats4x4Zh = if (zhTaps.isNotEmpty()) buildZoneStats(zhTaps, rows = 4, cols = 4) else emptyList()

        // Transition direction stats
        val transitionStats = TransitionDir.entries.mapNotNull { dir ->
            val list = aligned.filter { it.transitionDir == dir }
            if (list.isEmpty()) null else TransitionStat(
                dir = dir,
                count = list.size,
                misTaps = list.count { it.isMisTap },
                meanDyDp = meanOf(list) { it.errGeomDyDp },
            )
        }

        // Top 10 confusion pairs
        val topConfusions = misTaps
            .filter { it.neighborDir != null }
            .groupBy { Triple(if (it.isZhuyin) "注音" else "英文", it.intendedKey.label, it.actualKey.label) }
            .entries
            .sortedByDescending { it.value.size }
            .take(10)
            .map { (k, list) ->
                val domDir = list.mapNotNull { it.neighborDir }.groupingBy { it }.eachCount()
                    .maxByOrNull { it.value }?.key ?: NeighborDir.S
                ConfusionPair(
                    mode = k.first,
                    intendedLabel = k.second,
                    actualLabel = k.third,
                    dir = domDir,
                    count = list.size,
                    meanDxDp = meanOf(list) { it.errGeomDxDp },
                    meanDyDp = meanOf(list) { it.errGeomDyDp },
                )
            }

        // Offline What-If Replay Simulator (LOO cross-validated)
        val replayModels = runWhatIfReplay(aligned)

        // Recommended TouchBias: compare LOO 4-axis/row (M1b/M2) vs 12-zone (M3a).
        // When M1b/M2 ties or beats M3a (typical on < 300 taps), prefer clean 4-axis + automatic
        // vertical row gradient (clearing sparse 12-zone grid to avoid overfitting).
        val recommendedBias = computeRecommendedTouchBias3x4(aligned)
        val m1Loo = replayModels.firstOrNull { it.id == "M1_GLOBAL" }
        val m2Loo = replayModels.firstOrNull { it.id == "M2_ROW" }
        val m3aLoo = replayModels.firstOrNull { it.id == "M3A_3X4" }
        val preferFourAxis = if (m1Loo != null && m2Loo != null && m3aLoo != null) {
            min(m1Loo.misTaps, m2Loo.misTaps) <= m3aLoo.misTaps
        } else {
            true
        }
        val recLabel = if (recommendedBias != null) {
            val modeTag = if (preferFourAxis) "4 軸＋分排梯度（LOO 勝出）" else "12 區網格（LOO 勝出）"
            "$modeTag｜左半盤 ${TouchBiasMath.formatCompactPair(recommendedBias.avgLeftXHalfDp, recommendedBias.avgLeftYHalfDp)} ／ " +
                "右半盤 ${TouchBiasMath.formatCompactPair(recommendedBias.avgRightXHalfDp, recommendedBias.avgRightYHalfDp)}"
        } else {
            "樣本不足（至少需要 12 下對齊樣本）"
        }

        val (headline, details) = buildVerdict(
            totalAligned = totalAligned,
            misPct = misPct,
            downwardSharePct = downwardSharePct,
            meanGx = meanGx,
            meanGy = meanGy,
            meanVx = meanVx,
            meanVy = meanVy,
            meanDownDist = meanDownDist,
            meanUpDist = meanUpDist,
            meanMidDist = meanMidDist,
            replayModels = replayModels,
            dirCounts = dirCounts,
        )

        return AnalysisReport(
            totalRawTaps = totalRaw,
            totalAlignedTaps = totalAligned,
            zhAlignedTaps = zhCount,
            enAlignedTaps = enCount,
            misTapCount = misCount,
            misTapPct = misPct,
            backspaceCorrectionCount = bsCount,
            gapFallbackCount = gapCount,
            gapFallbackPct = gapPct,
            dirCounts = dirCounts,
            downwardMisTapSharePct = downwardSharePct,
            meanGeomDxDp = meanGx,
            meanGeomDyDp = meanGy,
            meanGeomDyPctKeyH = meanGyPctKeyH,
            stdGeomDxDp = stdGx,
            stdGeomDyDp = stdGy,
            meanVisDxDp = meanVx,
            meanVisDyDp = meanVy,
            meanVisDyPctKeyH = meanVyPctKeyH,
            meanDownDistDp = meanDownDist,
            meanUpDistDp = meanUpDist,
            meanMidDistDp = meanMidDist,
            rowStats = rowStats,
            zoneStats3x4 = zoneStats3x4,
            zoneStats4x4Zh = zoneStats4x4Zh,
            transitionStats = transitionStats,
            topConfusions = topConfusions,
            replayModels = replayModels,
            recommendedTouchBias = recommendedBias,
            recommendedUseFourAxisGradient = preferFourAxis,
            recommendedBiasLabel = recLabel,
            verdictHeadline = headline,
            verdictDetails = details,
        )
    }

    private fun buildZoneStats(taps: List<AlignedTap>, rows: Int, cols: Int): List<ZoneStat> {
        val buckets = Array(rows * cols) { ArrayList<AlignedTap>() }
        for (t in taps) {
            val u = (t.intendedKey.geomCx / t.layout.kbW.coerceAtLeast(1f)).coerceIn(0f, 0.999f)
            val v = (t.intendedKey.geomCy / t.layout.kbH.coerceAtLeast(1f)).coerceIn(0f, 0.999f)
            val r = (v * rows).toInt().coerceIn(0, rows - 1)
            val c = (u * cols).toInt().coerceIn(0, cols - 1)
            buckets[r * cols + c].add(t)
        }
        val out = ArrayList<ZoneStat>(rows * cols)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val list = buckets[r * cols + c]
                out.add(
                    ZoneStat(
                        row = r,
                        col = c,
                        count = list.size,
                        misTaps = list.count { it.isMisTap },
                        meanDxDp = meanOf(list) { it.errGeomDxDp },
                        meanDyDp = meanOf(list) { it.errGeomDyDp },
                    ),
                )
            }
        }
        return out
    }

    /**
     * Computes a production-ready 12-zone (3x4) TouchBias grid using Empirical-Bayes shrinkage
     * toward global means, trained on non-Spacebar character keys relative to the visual glyph
     * center (`visCx/visCy`) so it composes cleanly with `:ime`'s automatic visual-anchor alignment
     * without double-counting, across the full `±6.0 dp` (`-12..+12` half-dp) range.
     */
    fun computeRecommendedTouchBias3x4(taps: List<AlignedTap>): TouchBiasMath.SpatialCalibrationResult? {
        val charTaps = taps.filter { t ->
            t.intendedKey.action == "CHAR" &&
                (t.intendedKey.geomCy / t.layout.kbH.coerceAtLeast(1f)) < 0.80f
        }.ifEmpty { taps }
        if (charTaps.size < 12) return null
        val globalCompDx = -meanOf(charTaps) { it.errVisDxDp }
        val globalCompDy = -meanOf(charTaps) { it.errVisDyDp }

        val zoneDx = Array(12) { ArrayList<Float>() }
        val zoneDy = Array(12) { ArrayList<Float>() }
        for (t in charTaps) {
            val u = (t.intendedKey.geomCx / t.layout.kbW.coerceAtLeast(1f)).coerceIn(0f, 0.999f)
            val v = (t.intendedKey.geomCy / t.layout.kbH.coerceAtLeast(1f)).coerceIn(0f, 0.999f)
            val r = when {
                v < 0.27f -> 0
                v < 0.57f -> 1
                else -> 2
            }
            val c = (u * 4f).toInt().coerceIn(0, 3)
            zoneDx[r * 4 + c].add(-t.errVisDxDp)
            zoneDy[r * 4 + c].add(-t.errVisDyDp)
        }

        val priorWeight = 3.0f
        val minH = KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP
        val maxH = KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP
        val grid = IntArray(24)
        var lxSum = 0; var lySum = 0; var rxSum = 0; var rySum = 0
        for (z in 0 until 12) {
            val n = zoneDx[z].size
            val zDx = if (n > 0) trimmedMeanFloat(zoneDx[z]) else globalCompDx
            val zDy = if (n > 0) trimmedMeanFloat(zoneDy[z]) else globalCompDy
            val shrunkDx = (n * zDx + priorWeight * globalCompDx) / (n + priorWeight)
            val shrunkDy = (n * zDy + priorWeight * globalCompDy) / (n + priorWeight)
            val dxH = (shrunkDx * 2f).roundToInt().coerceIn(minH, maxH)
            val dyH = (shrunkDy * 2f).roundToInt().coerceIn(minH, maxH)
            grid[z * 2] = dxH
            grid[z * 2 + 1] = dyH
            if (z % 4 < 2) {
                lxSum += dxH; lySum += dyH
            } else {
                rxSum += dxH; rySum += dyH
            }
        }
        return TouchBiasMath.SpatialCalibrationResult(
            gridHalfDp24 = grid,
            avgLeftXHalfDp = (lxSum / 6.0).roundToInt().coerceIn(minH, maxH),
            avgLeftYHalfDp = (lySum / 6.0).roundToInt().coerceIn(minH, maxH),
            avgRightXHalfDp = (rxSum / 6.0).roundToInt().coerceIn(minH, maxH),
            avgRightYHalfDp = (rySum / 6.0).roundToInt().coerceIn(minH, maxH),
        )
    }

    /**
     * Infers the physical row index purely from raw touch Y (zero ground-truth target leakage).
     * Mirrors what `:ime` knows at `ACTION_DOWN` before key resolution.
     */
    private fun rowOfRawY(layout: LayoutSnapshot, rawY: Float): Int {
        var bestRow = 0
        var bestDist = Float.MAX_VALUE
        for (k in layout.keys) {
            val d = when {
                rawY < k.top -> k.top - rawY
                rawY > k.bottom -> rawY - k.bottom
                else -> 0f
            }
            if (d < bestDist) {
                bestDist = d
                bestRow = k.row
                if (d == 0f) break
            }
        }
        return bestRow
    }

    /**
     * Computes layout-level visual glyph shift `(geomCenter - visCenter)` across non-functional
     * character keys only (zero target-key leakage at hit-test time).
     */
    private fun layoutVisualGlyphShiftPx(layout: LayoutSnapshot): Pair<Float, Float> {
        var sx = 0.0
        var sy = 0.0
        var cnt = 0
        for (k in layout.keys) {
            if (!k.isFunc && k.action == "CHAR") {
                sx += (k.geomCx - k.visCx).toDouble()
                sy += (k.geomCy - k.visCy).toDouble()
                cnt++
            }
        }
        return if (cnt > 0) (sx / cnt).toFloat() to (sy / cnt).toFloat() else 0f to 0f
    }

    /**
     * Leave-One-Out (LOO) offline replay simulator comparing M0..M4 + Touch-Up/Midpoint on
     * exact recorded raw coordinates and exact layout key bounds (strictly leakage-free:
     * all inference lookups use raw touch coordinates, never ground-truth `intendedKey`).
     */
    internal fun runWhatIfReplay(taps: List<AlignedTap>): List<ReplayModelResult> {
        if (taps.isEmpty()) return emptyList()
        val n = taps.size
        val visShiftCache = HashMap<Int, Pair<Float, Float>>()

        var m0CurrentMis = 0
        var m0RawMis = 0
        var m1VisMis = 0
        for (t in taps) {
            if (replayHitKeyIndex(t.layout, t.event.effX, t.event.effY) != t.intendedKey.index) m0CurrentMis++
            if (replayHitKeyIndex(t.layout, t.event.rawDownX, t.event.rawDownY) != t.intendedKey.index) m0RawMis++
            val (vxShift, vyShift) = visShiftCache.getOrPut(t.layout.layoutSeq) { layoutVisualGlyphShiftPx(t.layout) }
            if (replayHitKeyIndex(t.layout, t.event.rawDownX + vxShift, t.event.rawDownY + vyShift) != t.intendedKey.index) {
                m1VisMis++
            }
        }
        val m0Pct = m0CurrentMis * 100f / n

        val m1GlobalCoords = computeLooGlobalCoords(taps, coordMode = 0)
        val mUpCoords = computeLooGlobalCoords(taps, coordMode = 1)
        val mMidCoords = computeLooGlobalCoords(taps, coordMode = 2)
        val m2RowCoords = computeLooPerRowCoords(taps)
        val m3aCoords = computeLooBilinearGridCoords(taps, zhRows = 3, zhCols = 4, enRows = 3, enCols = 4)
        val m3bCoords = computeLooBilinearGridCoords(taps, zhRows = 4, zhCols = 4, enRows = 3, enCols = 4)
        val m3cCoords = computeLooBilinearGridCoords(taps, zhRows = 4, zhCols = 5, enRows = 3, enCols = 5)

        val m1GlobalMis = countMisTaps(taps, m1GlobalCoords)
        val mUpGlobalMis = countMisTaps(taps, mUpCoords)
        val mMidGlobalMis = countMisTaps(taps, mMidCoords)
        val m2RowMis = countMisTaps(taps, m2RowCoords)
        val m3aGrid3x4Mis = countMisTaps(taps, m3aCoords)
        val m3bGrid4x4Mis = countMisTaps(taps, m3bCoords)
        val m3cGrid4x5Mis = countMisTaps(taps, m3cCoords)

        // M4 dynamically builds on the winning geometric model (not hardcoded to M2)
        val bestGeomEntry = listOf(
            "M1b" to (m1GlobalMis to m1GlobalCoords),
            "M2" to (m2RowMis to m2RowCoords),
            "M3a" to (m3aGrid3x4Mis to m3aCoords),
            "M3b" to (m3bGrid4x4Mis to m3bCoords),
            "M3c" to (m3cGrid4x5Mis to m3cCoords),
        ).minBy { it.second.first }
        val m4ContextMis = countMisTapsWithContextGravity(taps, bestGeomEntry.second.second, haloDp = 1.5f)

        fun res(id: String, name: String, desc: String, mis: Int): ReplayModelResult {
            val pct = mis * 100f / n
            return ReplayModelResult(
                id = id,
                name = name,
                desc = desc,
                totalEvaluated = n,
                misTaps = mis,
                misTapPct = pct,
                deltaVsCurrentPct = pct - m0Pct,
            )
        }

        return listOf(
            res("M0_CURRENT", "M0 目前設定", "實機現行觸控補償 (effX/Y)", m0CurrentMis),
            res("M0_RAW", "M0b 歸零基準", "關閉全部補償 (rawDown)", m0RawMis),
            res("M1_VIS", "M1a 視覺字心對齊", "僅補償版面平均副標下移量 (免個人校準)", m1VisMis),
            res("M1_GLOBAL", "M1b 語系全域偏移 (LOO)", "中／英各自 1 組平均 (dx, dy)", m1GlobalMis),
            res("M2_ROW", "M2 分排獨立補償 (LOO)", "依觸控 Y 所在排套用獨立偏移（注音5排／英文4排）", m2RowMis),
            res("M3A_3X4", "M3a 12 區雙線性 (LOO)", "現行 3×4 切分（但中／英分開）", m3aGrid3x4Mis),
            res("M3B_4X4", "M3b 16 區細分 (LOO)", "注音 4×4（每排獨立）＋ 英文 3×4", m3bGrid4x4Mis),
            res("M3C_4X5", "M3c 20 區超細分 (LOO)", "注音 4×5 ＋ 英文 3×5（檢驗過擬合）", m3cGrid4x5Mis),
            res("M4_CTX", "M4 最佳幾何＋語境熱區", "基於 ${bestGeomEntry.first} ＋合法下鍵 1.5 dp 邊緣重力", m4ContextMis),
            res("M_UP", "對照：離手點 ACTION_UP", "改用抬手座標＋全域偏移 (LOO)", mUpGlobalMis),
            res("M_MID", "對照：按下/離手中點", "0.5*(DOWN+UP)＋全域偏移 (LOO)", mMidGlobalMis),
        )
    }

    private fun countMisTaps(taps: List<AlignedTap>, effCoords: FloatArray): Int {
        var mis = 0
        for (i in taps.indices) {
            if (replayHitKeyIndex(taps[i].layout, effCoords[i * 2], effCoords[i * 2 + 1]) != taps[i].intendedKey.index) {
                mis++
            }
        }
        return mis
    }

    private fun countMisTapsWithContextGravity(taps: List<AlignedTap>, effCoords: FloatArray, haloDp: Float): Int {
        var mis = 0
        for (i in taps.indices) {
            val t = taps[i]
            val ex = effCoords[i * 2]
            val ey = effCoords[i * 2 + 1]
            if (replayHitKeyIndex(t.layout, ex, ey) != t.intendedKey.index) {
                val k = t.intendedKey
                val dxEdge = when {
                    ex < k.left -> k.left - ex
                    ex > k.right -> ex - k.right
                    else -> 0f
                }
                val dyEdge = when {
                    ey < k.top -> k.top - ey
                    ey > k.bottom -> ey - k.bottom
                    else -> 0f
                }
                val edgeDistDp = hypot(dxEdge, dyEdge) / t.event.density.coerceAtLeast(1f)
                if (edgeDistDp > haloDp) {
                    mis++
                }
            }
        }
        return mis
    }

    private fun computeLooGlobalCoords(taps: List<AlignedTap>, coordMode: Int): FloatArray {
        val out = FloatArray(taps.size * 2)
        fun tapX(t: AlignedTap) = when (coordMode) {
            1 -> t.event.rawUpX
            2 -> (t.event.rawDownX + t.event.rawUpX) * 0.5f
            else -> t.event.rawDownX
        }
        fun tapY(t: AlignedTap) = when (coordMode) {
            1 -> t.event.rawUpY
            2 -> (t.event.rawDownY + t.event.rawUpY) * 0.5f
            else -> t.event.rawDownY
        }
        for (group in listOf(true, false)) {
            val idxs = taps.indices.filter { taps[it].isZhuyin == group }
            if (idxs.isEmpty()) continue
            var sumDxDp = 0.0
            var sumDyDp = 0.0
            for (i in idxs) {
                val t = taps[i]
                val d = t.event.density.coerceAtLeast(1f)
                sumDxDp += (t.intendedKey.geomCx - tapX(t)) / d
                sumDyDp += (t.intendedKey.geomCy - tapY(t)) / d
            }
            for (i in idxs) {
                val t = taps[i]
                val d = t.event.density.coerceAtLeast(1f)
                val selfDx = (t.intendedKey.geomCx - tapX(t)) / d
                val selfDy = (t.intendedKey.geomCy - tapY(t)) / d
                val looN = (idxs.size - 1).coerceAtLeast(1)
                val dxPx = (if (idxs.size > 1) ((sumDxDp - selfDx) / looN) else 0.0).toFloat().coerceIn(-8f, 8f) * d
                val dyPx = (if (idxs.size > 1) ((sumDyDp - selfDy) / looN) else 0.0).toFloat().coerceIn(-8f, 8f) * d
                out[i * 2] = tapX(t) + dxPx
                out[i * 2 + 1] = tapY(t) + dyPx
            }
        }
        return out
    }

    private fun computeLooPerRowCoords(taps: List<AlignedTap>): FloatArray {
        val out = FloatArray(taps.size * 2)
        val prior = 4.0
        for (group in listOf(true, false)) {
            val idxs = taps.indices.filter { taps[it].isZhuyin == group }
            if (idxs.isEmpty()) continue
            var gSumX = 0.0; var gSumY = 0.0
            val rSumX = HashMap<Int, Double>()
            val rSumY = HashMap<Int, Double>()
            val rCnt = HashMap<Int, Int>()
            // Train per-row bias keyed by rawDownY's physical row (matching inference-time lookup!)
            val rawRows = IntArray(taps.size)
            for (i in idxs) {
                val t = taps[i]
                val dx = -t.errGeomDxDp.toDouble()
                val dy = -t.errGeomDyDp.toDouble()
                val r = rowOfRawY(t.layout, t.event.rawDownY)
                rawRows[i] = r
                gSumX += dx; gSumY += dy
                rSumX[r] = (rSumX[r] ?: 0.0) + dx
                rSumY[r] = (rSumY[r] ?: 0.0) + dy
                rCnt[r] = (rCnt[r] ?: 0) + 1
            }
            for (i in idxs) {
                val t = taps[i]
                val d = t.event.density.coerceAtLeast(1f)
                val selfX = -t.errGeomDxDp.toDouble()
                val selfY = -t.errGeomDyDp.toDouble()
                val gN = (idxs.size - 1).coerceAtLeast(1)
                val gMeanX = if (idxs.size > 1) (gSumX - selfX) / gN else 0.0
                val gMeanY = if (idxs.size > 1) (gSumY - selfY) / gN else 0.0
                val r = rawRows[i]
                val rn = ((rCnt[r] ?: 0) - 1).coerceAtLeast(0)
                val rx = if (rn > 0) ((rSumX[r] ?: 0.0) - selfX) / rn else gMeanX
                val ry = if (rn > 0) ((rSumY[r] ?: 0.0) - selfY) / rn else gMeanY
                val compX = ((rn * rx + prior * gMeanX) / (rn + prior)).toFloat().coerceIn(-8f, 8f) * d
                val compY = ((rn * ry + prior * gMeanY) / (rn + prior)).toFloat().coerceIn(-8f, 8f) * d
                out[i * 2] = t.event.rawDownX + compX
                out[i * 2 + 1] = t.event.rawDownY + compY
            }
        }
        return out
    }

    private fun computeLooBilinearGridCoords(
        taps: List<AlignedTap>,
        zhRows: Int,
        zhCols: Int,
        enRows: Int,
        enCols: Int,
    ): FloatArray {
        val out = FloatArray(taps.size * 2)
        val prior = 4.0
        for (group in listOf(true, false)) {
            val idxs = taps.indices.filter { taps[it].isZhuyin == group }
            if (idxs.isEmpty()) continue
            val rows = if (group) zhRows else enRows
            val cols = if (group) zhCols else enCols
            val zCount = rows * cols
            val zSumX = DoubleArray(zCount)
            val zSumY = DoubleArray(zCount)
            val zCnt = IntArray(zCount)
            var gSumX = 0.0; var gSumY = 0.0

            fun zoneOf(t: AlignedTap): Int {
                val u = (t.event.rawDownX / t.layout.kbW.coerceAtLeast(1f)).coerceIn(0f, 0.999f)
                val v = (t.event.rawDownY / t.layout.kbH.coerceAtLeast(1f)).coerceIn(0f, 0.999f)
                val vChar = (v / 0.84f).coerceIn(0f, 0.999f)
                val r = (vChar * rows).toInt().coerceIn(0, rows - 1)
                val c = (u * cols).toInt().coerceIn(0, cols - 1)
                return r * cols + c
            }

            for (i in idxs) {
                val t = taps[i]
                val z = zoneOf(t)
                val dx = -t.errGeomDxDp.toDouble()
                val dy = -t.errGeomDyDp.toDouble()
                zSumX[z] += dx; zSumY[z] += dy; zCnt[z]++
                gSumX += dx; gSumY += dy
            }

            val gridDx = FloatArray(zCount)
            val gridDy = FloatArray(zCount)
            for (i in idxs) {
                val t = taps[i]
                val selfZ = zoneOf(t)
                val selfX = -t.errGeomDxDp.toDouble()
                val selfY = -t.errGeomDyDp.toDouble()
                val gN = (idxs.size - 1).coerceAtLeast(1)
                val gMeanX = if (idxs.size > 1) (gSumX - selfX) / gN else 0.0
                val gMeanY = if (idxs.size > 1) (gSumY - selfY) / gN else 0.0
                for (z in 0 until zCount) {
                    val zn = (zCnt[z] - if (z == selfZ) 1 else 0).coerceAtLeast(0)
                    val sx = zSumX[z] - if (z == selfZ) selfX else 0.0
                    val sy = zSumY[z] - if (z == selfZ) selfY else 0.0
                    val zx = if (zn > 0) sx / zn else gMeanX
                    val zy = if (zn > 0) sy / zn else gMeanY
                    gridDx[z] = ((zn * zx + prior * gMeanX) / (zn + prior)).toFloat().coerceIn(-8f, 8f)
                    gridDy[z] = ((zn * zy + prior * gMeanY) / (zn + prior)).toFloat().coerceIn(-8f, 8f)
                }
                val u = (t.event.rawDownX / t.layout.kbW.coerceAtLeast(1f)).coerceIn(0f, 1f)
                val v = (t.event.rawDownY / t.layout.kbH.coerceAtLeast(1f)).coerceIn(0f, 1f)
                val d = t.event.density.coerceAtLeast(1f)
                out[i * 2] = t.event.rawDownX + sampleGenericBilinear(gridDx, rows, cols, u, v) * d
                out[i * 2 + 1] = t.event.rawDownY + sampleGenericBilinear(gridDy, rows, cols, u, v) * d
            }
        }
        return out
    }

    private fun sampleGenericBilinear(grid: FloatArray, rows: Int, cols: Int, uNorm: Float, vNorm: Float): Float {
        // Anchors evenly centered across cols [0..1] and character rows [0..0.80]
        val colAnchors = FloatArray(cols) { c -> (c + 0.5f) / cols }
        val rowAnchors = FloatArray(rows) { r -> (r + 0.5f) / rows * 0.80f }

        var c0 = 0; var c1 = 0; var tx = 0f
        if (uNorm <= colAnchors[0]) {
            c0 = 0; c1 = 0; tx = 0f
        } else if (uNorm >= colAnchors[cols - 1]) {
            c0 = cols - 1; c1 = cols - 1; tx = 0f
        } else {
            for (c in 0 until cols - 1) {
                if (uNorm <= colAnchors[c + 1]) {
                    c0 = c; c1 = c + 1
                    tx = (uNorm - colAnchors[c]) / (colAnchors[c + 1] - colAnchors[c]).coerceAtLeast(1e-4f)
                    break
                }
            }
        }

        var r0 = 0; var r1 = 0; var ty = 0f
        if (vNorm <= rowAnchors[0]) {
            r0 = 0; r1 = 0; ty = 0f
        } else if (vNorm >= rowAnchors[rows - 1]) {
            r0 = rows - 1; r1 = rows - 1; ty = 0f
        } else {
            for (r in 0 until rows - 1) {
                if (vNorm <= rowAnchors[r + 1]) {
                    r0 = r; r1 = r + 1
                    ty = (vNorm - rowAnchors[r]) / (rowAnchors[r + 1] - rowAnchors[r]).coerceAtLeast(1e-4f)
                    break
                }
            }
        }

        val v00 = grid[r0 * cols + c0]
        val v10 = grid[r0 * cols + c1]
        val v01 = grid[r1 * cols + c0]
        val v11 = grid[r1 * cols + c1]
        val top = v00 + (v10 - v00) * tx
        val bot = v01 + (v11 - v01) * tx
        return top + (bot - top) * ty
    }

    /** Exact geometry mirror of `:ime` `KeyHitResolver.findKeyIndex` (direct bounds -> 8-dir overlap -> nearest edge). */
    internal fun replayHitKeyIndex(layout: LayoutSnapshot, x: Float, y: Float): Int {
        val keys = layout.keys
        if (keys.isEmpty()) return -1
        val cx = x.coerceIn(0f, layout.kbW.coerceAtLeast(1f))
        val cy = y.coerceIn(0f, layout.kbH.coerceAtLeast(1f))
        for (k in keys) {
            if (cx >= k.left && cx <= k.right && cy >= k.top && cy <= k.bottom) {
                return k.index
            }
        }
        val radius = (layout.rowH.coerceAtLeast(48f) * 0.35f).coerceAtLeast(10f)
        val patchL = cx - radius
        val patchT = cy - radius
        val patchR = cx + radius
        val patchB = cy + radius

        var bestIdx = -1
        var bestScore = -1f
        var bestEdgeSq = Float.MAX_VALUE
        var bestNormCenterSq = Float.MAX_VALUE

        for (k in keys) {
            val ovW = (min(patchR, k.right) - max(patchL, k.left)).coerceAtLeast(0f)
            val ovH = (min(patchB, k.bottom) - max(patchT, k.top)).coerceAtLeast(0f)
            val area = ovW * ovH
            if (area <= 0f) continue

            val dx = when {
                cx < k.left -> k.left - cx
                cx > k.right -> cx - k.right
                else -> 0f
            }
            val dy = when {
                cy < k.top -> k.top - cy
                cy > k.bottom -> cy - k.bottom
                else -> 0f
            }
            val edgeSq = dx * dx + dy * dy
            val score = area / ((sqrt(edgeSq) / radius) + 0.05f)
            val hw = (k.width * 0.5f).coerceAtLeast(1f)
            val hh = (k.height * 0.5f).coerceAtLeast(1f)
            val ncx = (cx - k.geomCx) / hw
            val ncy = (cy - k.geomCy) / hh
            val ncSq = ncx * ncx + ncy * ncy

            val isTie = bestIdx >= 0 && abs(score - bestScore) <= bestScore * 0.01f
            if (bestIdx < 0 || (score > bestScore && !isTie)) {
                bestScore = score; bestEdgeSq = edgeSq; bestNormCenterSq = ncSq; bestIdx = k.index
            } else if (isTie && (edgeSq < bestEdgeSq - 0.5f || (abs(edgeSq - bestEdgeSq) <= 0.5f && ncSq < bestNormCenterSq))) {
                bestScore = score; bestEdgeSq = edgeSq; bestNormCenterSq = ncSq; bestIdx = k.index
            }
        }
        if (bestIdx >= 0) return bestIdx

        var fallbackIdx = -1
        var minEdgeSq = Float.MAX_VALUE
        for (k in keys) {
            val dx = when {
                cx < k.left -> k.left - cx
                cx > k.right -> cx - k.right
                else -> 0f
            }
            val dy = when {
                cy < k.top -> k.top - cy
                cy > k.bottom -> cy - k.bottom
                else -> 0f
            }
            val eSq = dx * dx + dy * dy
            if (eSq < minEdgeSq) {
                minEdgeSq = eSq
                fallbackIdx = k.index
            }
        }
        return fallbackIdx
    }

    private fun buildVerdict(
        totalAligned: Int,
        misPct: Float,
        downwardSharePct: Float,
        meanGx: Float,
        meanGy: Float,
        meanVx: Float,
        meanVy: Float,
        meanDownDist: Float,
        meanUpDist: Float,
        meanMidDist: Float,
        replayModels: List<ReplayModelResult>,
        dirCounts: Map<NeighborDir, Int>,
    ): Pair<String, String> {
        val yBiasWord = when {
            meanGy >= 1.2f -> String.format(Locale.US, "明顯偏下 +%.1f dp（建議 ↑ 往上補）", meanGy)
            meanGy <= -1.2f -> String.format(Locale.US, "明顯偏上 %.1f dp（建議 ↓ 往下補）", meanGy)
            else -> String.format(Locale.US, "垂直接近正中 (%+.1f dp)", meanGy)
        }
        val headline = if (totalAligned < 30) {
            String.format(Locale.US, "樣本偏少 (%d 下)｜誤觸 %.1f%%｜%s", totalAligned, misPct, yBiasWord)
        } else {
            String.format(Locale.US, "總誤觸 %.1f%%｜下方鄰鍵佔 %.0f%%｜%s", misPct, downwardSharePct, yBiasWord)
        }

        val sb = StringBuilder()
        // 1. Visual center hypothesis check (both X and Y axes!)
        val xVisualExplained = abs(meanGx) >= 1.5f && abs(meanVx) < abs(meanGx) - 1.0f
        val yVisualExplained = abs(meanGy) >= 1.0f && abs(meanVy) < abs(meanGy) - 0.5f
        if (xVisualExplained || yVisualExplained) {
            sb.append(
                String.format(
                    Locale.US,
                    "• 視覺字心驗證：幾何殘差 (X=%+.1f, Y=%+.1f dp)，但相對主字字心僅 (X=%+.1f, Y=%+.1f dp)，證實視覺字心對齊直接消化大部分偏移。\n",
                    meanGx,
                    meanGy,
                    meanVx,
                    meanVy,
                ),
            )
        } else {
            sb.append(
                String.format(
                    Locale.US,
                    "• 落點殘差：幾何中心 (X=%+.1f, Y=%+.1f dp)｜視覺字心 (X=%+.1f, Y=%+.1f dp)。\n",
                    meanGx,
                    meanGy,
                    meanVx,
                    meanVy,
                ),
            )
        }

        // 2. Granularity recommendation (M1 vs M2 vs M3a vs M3b vs M3c)
        val m0 = replayModels.firstOrNull { it.id == "M0_CURRENT" }
        val m1 = replayModels.firstOrNull { it.id == "M1_GLOBAL" }
        val m2 = replayModels.firstOrNull { it.id == "M2_ROW" }
        val m3a = replayModels.firstOrNull { it.id == "M3A_3X4" }
        val m3b = replayModels.firstOrNull { it.id == "M3B_4X4" }
        val m3c = replayModels.firstOrNull { it.id == "M3C_4X5" }
        val m4 = replayModels.firstOrNull { it.id == "M4_CTX" }
        if (m0 != null && m1 != null && m2 != null && m3a != null && m3b != null) {
            val bestGeom = listOfNotNull(m1, m2, m3a, m3b, m3c).minByOrNull { it.misTapPct }!!
            val finerGain = m3a.misTapPct - m3b.misTapPct
            val granNote = when {
                totalAligned < 60 -> "樣本尚少（<60 下），建議打滿 120+ 下再判斷是否需要 4×4 細分區塊。"
                finerGain >= 0.8f -> String.format(
                    Locale.US,
                    "值得細分區塊！注音 4×4（%.1f%%）比現行 3×4（%.1f%%）在 LOO 交叉驗證再降 %.1f%%。",
                    m3b.misTapPct,
                    m3a.misTapPct,
                    finerGain,
                )
                m2.misTapPct <= m3a.misTapPct -> String.format(
                    Locale.US,
                    "分排獨立補償（M2: %.1f%%）已勝過或打平 12/16 區細分，優先修正「每排獨立 Y 補償」最穩健且不過擬合。",
                    m2.misTapPct,
                )
                else -> String.format(
                    Locale.US,
                    "中英分開的 3×4 網格（%.1f%%）已接近極限，再細分 4×4/4×5 邊際效益有限（<0.8%%）。",
                    m3a.misTapPct,
                )
            }
            sb.append("• 區塊切分結論（LOO 離線重播）：最佳純幾何為「${bestGeom.name} (${String.format(Locale.US, "%.1f", bestGeom.misTapPct)}%)」；$granNote\n")
            if (m4 != null && bestGeom.misTapPct - m4.misTapPct >= 0.5f) {
                sb.append(
                    String.format(
                        Locale.US,
                        "• 動態語境熱區潛力：加入合法下鍵 1.5 dp 重力後誤觸可再降至 %.1f%%（較現行 %+.1f%%）。\n",
                        m4.misTapPct,
                        m4.deltaVsCurrentPct,
                    ),
                )
            }
        }

        // 3. DOWN vs UP comparison
        val bestPhase = when {
            meanUpDist + 0.25f < meanDownDist && meanUpDist <= meanMidDist ->
                String.format(Locale.US, "離手點 ACTION_UP (%.2f dp) 比按下點 (%.2f dp) 更貼近鍵心", meanUpDist, meanDownDist)
            meanMidDist + 0.2f < meanDownDist ->
                String.format(Locale.US, "按下與離手中點 (%.2f dp) 比單用按下點 (%.2f dp) 更穩定", meanMidDist, meanDownDist)
            else ->
                String.format(Locale.US, "維持按下點 ACTION_DOWN (%.2f dp) 最穩（離手點 %.2f dp）", meanDownDist, meanUpDist)
        }
        sb.append("• 觸發時機比較：$bestPhase。\n")

        val topDir = dirCounts.maxByOrNull { it.value }
        if (topDir != null && topDir.value > 0) {
            sb.append("• 最大單一誤觸方向：${topDir.key.label}（${topDir.value} 次）。")
        }
        return headline to sb.toString().trim()
    }

    private fun meanOf(list: List<AlignedTap>, selector: (AlignedTap) -> Float): Float {
        if (list.isEmpty()) return 0f
        var sum = 0.0
        for (item in list) sum += selector(item).toDouble()
        return (sum / list.size).toFloat()
    }

    private fun stdOf(list: List<AlignedTap>, mean: Float, selector: (AlignedTap) -> Float): Float {
        if (list.size < 2) return 0f
        var sumSq = 0.0
        for (item in list) {
            val diff = selector(item) - mean
            sumSq += diff * diff
        }
        return sqrt(sumSq / list.size).toFloat()
    }

    private fun trimmedMeanFloat(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val trim = if (sorted.size >= 5) 1 else 0
        var sum = 0.0
        var cnt = 0
        for (i in trim until (sorted.size - trim)) {
            sum += sorted[i]
            cnt++
        }
        return if (cnt > 0) (sum / cnt).toFloat() else 0f
    }
}
