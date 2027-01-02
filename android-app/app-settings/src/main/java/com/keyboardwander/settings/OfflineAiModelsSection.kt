package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.EncryptedUserDb
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.SystemVoiceImeHelper
import com.keyboardwander.ipc.TranslateLanguageCatalog
import com.keyboardwander.ipc.VoiceSpokenPunctuationEngine
import java.util.Locale
import java.util.concurrent.ExecutorService

/**
 * Modular Offline AI Models section for Advanced Settings (Category: `offline_ai`).
 * Manages:
 *  1. Offline Voice engines (2 offline models: Zipformer-CTC 2025 ~350 MB Mid / FireRedASR2-CTC ~740 MB High + Opt-in Google System Voice)
 *  2. Voice Capsule high-contrast 10-color swatch selector (`voiceCapsuleColor` 1..10, default 5 = 海鹽薄荷)
 *  3. Voice compact mode, silence timeout & noise filter threshold
 *  4. Offline ML Kit Digital Ink Handwriting download & settings
 *  5. All 10 Offline ML Kit Translation language packs
 *
 * Uses silent clickable rows instead of vertical RadioGroup so programmatic [renderPrefs]
 * never re-triggers downloads or dialogs. Handwriting & Translation launch foreground downloads
 * directly without redundant POST_NOTIFICATIONS prompts.
 */
class OfflineAiModelsSection(
    private val activity: Activity,
    private val ioExecutor: ExecutorService,
    private val downloadCoordinator: SettingsDownloadCoordinator,
    private val uiStore: SettingsUiStore,
    initialPalette: ImeThemePalette,
    initialPrefs: KeyboardWanderPrefs,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    private val onRequestVoiceDownload: ((VoiceModelDownloader.Pack) -> Unit)? = null,
) {
    private val themeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private val prefRenderers = ArrayList<(KeyboardWanderPrefs) -> Unit>()

    private var activePalette: ImeThemePalette = initialPalette
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs
    private var stagedVoiceEngineMode: Int? = null
    private var syncVoiceEngineRows: ((Int) -> Unit)? = null
    private var latestDownloadState: DownloadUiState = downloadCoordinator.currentState
    private var lastRenderedTranslateState: TranslateDownloadState? = null
    private var lastRenderedTranslatePalette: ImeThemePalette? = null

    private lateinit var voiceSectionView: View
    private lateinit var voicePunctSectionView: View
    private var voiceCapsuleColorView: View? = null
    private lateinit var voicePunctListContainer: LinearLayout
    private lateinit var voicePunctEmptyHint: TextView
    private var lastLoadedVoicePunctRules: List<EncryptedUserDb.ShortcutEntry> = emptyList()
    private lateinit var hwSectionView: View
    private var handwritingInkColorView: View? = null
    private lateinit var translateSectionView: View
    private lateinit var voiceConfirmStrip: VoiceSwitchConfirmStrip

    private lateinit var zipformerCtcStatusPill: TextView
    private lateinit var fireRedCtcStatusPill: TextView
    private lateinit var hwStatusPill: TextView
    private lateinit var voiceDownloadStatusTv: TextView
    private lateinit var voiceProgressBar: ProgressBar
    private lateinit var voiceCancelBtn: TextView
    private lateinit var zipformerCtcActionBtn: TextView
    private lateinit var fireRedCtcActionBtn: TextView

    private lateinit var hwStatusDetail: TextView
    private lateinit var hwProgressBar: ProgressBar
    private lateinit var hwActionBtn: TextView

    private lateinit var translateStatusDetail: TextView
    private lateinit var translateProgressBar: ProgressBar
    private lateinit var translateQuickBtn: TextView
    private lateinit var translateLangListContainer: LinearLayout

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(activity, v)
    private val strokePx: Float get() = AdvancedSectionUi.strokePx(activity)

    fun buildInto(parent: LinearLayout) {
        // ==================== Voice Sub-Section ====================
        voiceSectionView = AdvancedSectionUi.makeSectionTitle(
            context = activity,
            title = AppI18n.t("ai.voice.section_title", "本機離線 AI 模型（零上傳）"),
            icon = SettingsIcon.MIC,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
        )
        parent.addView(voiceSectionView)

        val trustShield = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(16f), activePalette.candPrimaryText, strokePx)
        val trustHeader = TextView(activity).apply {
            text = AppI18n.t("ai.voice.trust_title", "資料安全第一性原則 · 預設完全離線與連線邊界")
            setCompoundDrawables(trustShield, null, null, null)
            compoundDrawablePadding = dp(7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val trustDetails = TextView(activity).apply {
            text = AppI18n.t(
                "ai.voice.trust_body",
                "• 資料安全第一性原則（預設完全離線）：App 預設不進行任何線上語音傳輸，您可以選擇下方 100% 完全離線語音，飛航模式也能隨時語音輸入。\n• 連線服務僅限 Google 系統語音：除您手動點擊下載離線模型包外，語音辨識連線服務僅限於您依個人需求「自主開啟系統／Google 線上語音辨識」時由 Google 系統服務處理，未開啟前絕不觸發連線。\n• 官方開源來源＋512-bit 驗證：提供兩款 Apache-2.0 官方開源離線語音包（HuggingFace k2-fsa / sherpa-onnx：中階 X-ASR-zh-en ~168 MB ／ 旗艦 Qwen3-ASR-0.6B ~941 MB），強制 HTTPS ＋ SHA-512 雜湊驗證，竄改 1 bit 即拒收。\n• 鍵盤實體斷網＋記憶體即時歸零：鍵盤進程 (:ime) 實體 0 網路權限，離線音訊辨識完立即原生 C++ 歸零抹除不落盤；密碼欄與金融裝甲自動停用所有語音。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2.5f).toFloat(), 1.0f)
            setPadding(0, dp(6f), 0, 0)
        }
        val trustCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
            background = GradientDrawable().apply { cornerRadius = dp(13f).toFloat() }
            addView(trustHeader)
            addView(trustDetails)
        }
        themeAppliers.add { p ->
            trustShield.setIconColor(p.candPrimaryText)
            trustHeader.setTextColor(p.candPrimaryText)
            trustDetails.setTextColor(p.appTextPrimary)
            (trustCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            trustCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            },
        )

        zipformerCtcStatusPill = addModelStatusRow(
            parent = parent,
            title = AppI18n.t("ai.voice.row_xasr_title", "中階 · X-ASR 中英主力 (~168 MB)"),
            subtitle = AppI18n.t("ai.voice.row_xasr_sub", "Apache-2.0 · 優勢：中英混說極準、自動標點大小寫、零幻覺極速省電（全機型預設推薦）"),
        ) { handleVoicePackAction(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH) }

        fireRedCtcStatusPill = addModelStatusRow(
            parent = parent,
            title = AppI18n.t("ai.voice.row_qwen_title", "旗艦 · Qwen3-ASR 多語台語 (~941 MB)"),
            subtitle = AppI18n.t("ai.voice.row_qwen_sub", "Apache-2.0 · 優勢：中英混說、台語／粵語與多國口音、精準英文格式（建議 12 GB RAM 以上）"),
        ) { handleVoicePackAction(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC) }

        hwStatusPill = addModelStatusRow(
            parent = parent,
            title = AppI18n.t("ai.hw.row_title", "繁體草書離線手寫模型 (~18 MB)"),
            subtitle = AppI18n.t("ai.hw.row_sub", "zh-Hant-TW · 長按句號啟用（點擊下載／管理）"),
        ) { handleHandwritingPackAction() }

        voiceDownloadStatusTv = TextView(activity).apply {
            text = AppI18n.t("ai.voice.default_offline_hint", "預設採用完全離線語音；未下載離線語音包前將禁止本機錄音，亦可自主依需求開啟系統／Google 語音服務。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(6f), 0, dp(4f))
        }
        voiceProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            visibility = View.GONE
        }
        voiceCancelBtn = TextView(activity).apply {
            text = AppI18n.t("ai.voice.cancel_dl", "取消下載")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            setOnClickListener {
                downloadCoordinator.cancelVoiceDownload()
            }
        }
        themeAppliers.add { p ->
            voiceDownloadStatusTv.setTextColor(p.appTextSecondary)
            voiceProgressBar.progressTintList = ColorStateList.valueOf(p.accentBg)
            voiceProgressBar.progressBackgroundTintList = ColorStateList.valueOf(p.appBorder)
            voiceCancelBtn.setTextColor(p.warnText)
            (voiceCancelBtn.background as? GradientDrawable)?.setColor(p.warnBg)
        }
        parent.addView(voiceDownloadStatusTv)
        parent.addView(
            voiceProgressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                bottomMargin = dp(6f)
            },
        )
        parent.addView(
            voiceCancelBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        zipformerCtcActionBtn = AdvancedSectionUi.makePrimaryButton(
            context = activity,
            label = AppI18n.t("ai.voice.btn_dl_xasr", "安全下載 X-ASR 中英主力包 (~168 MB)"),
            themeAppliers = themeAppliers,
        ) {
            handleVoicePackAction(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH)
        }
        fireRedCtcActionBtn = AdvancedSectionUi.makeSecondaryButton(
            context = activity,
            label = AppI18n.t("ai.voice.btn_dl_qwen", "安全下載 Qwen3-ASR 旗艦多語包 (~941 MB)"),
            icon = null,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
        ) {
            handleVoicePackAction(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC)
        }
        parent.addView(zipformerCtcActionBtn)
        parent.addView(fireRedCtcActionBtn)

        // Silent clickable rows replacing vertical RadioGroup #1 (zero re-entrant side effects!)
        lateinit var updateVoiceEngineRows: (Int) -> Unit
        updateVoiceEngineRows = AdvancedSectionUi.addVerticalChoiceRows(
            context = activity,
            parent = parent,
            options = listOf(
                KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC to AppI18n.t("ai.voice.opt_xasr", "中階 · X-ASR 中英主力（~168 MB｜優勢：中英混說極準、自動標點、零幻覺極速省電）"),
                KeyboardWanderPrefs.VOICE_FIRERED_CTC to AppI18n.t("ai.voice.opt_qwen", "旗艦 · Qwen3-ASR 多語台語（~941 MB｜優勢：中英混說、台語／多國口音，建議 12 GB RAM 以上）"),
                KeyboardWanderPrefs.VOICE_TINYASR to AppI18n.t("ai.voice.opt_tinyasr", "輕量 · TinyASR 多語離線（~29–38 MB／語｜支援 18 國語系與粵語，純中／外語極速串流）"),
                KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM to AppI18n.t("ai.voice.opt_sys", "系統／Google 線上語音（須自主開啟，僅語音串流交由 Google 系統服務處理）"),
            ),
            selectedId = currentPrefs.voiceEngineMode,
            allowReselect = true,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { mode ->
            if (mode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
                if (!SystemVoiceImeHelper.isSpeechServiceReady(activity)) {
                    stagedVoiceEngineMode = null
                    refreshVoiceConfirmUi()
                    SettingsFeedbackGuard.showDialog(activity) {
                        AlertDialog.Builder(activity)
                            .setTitle(AppI18n.t("ai.voice.missing_sys_title", "此裝置缺少系統／Google 語音辨識服務"))
                            .setMessage(
                                AppI18n.t(
                                    "ai.voice.missing_sys_msg",
                                    "本機目前未偵測到可用的 Android RecognitionService（例如未安裝 Google App 或系統未內建語音辨識服務）。\n\n建議使用本 App 內建的 2 款 100% 離線語音包（X-ASR-zh-en / Qwen3-ASR-0.6B），飛航模式也能隨時語音轉文字；或先於系統安裝 Google App 並開啟語音服務。",
                                ),
                            )
                            .setPositiveButton(AppI18n.t("common.got_it", "知道了"), null)
                            .create()
                    }
                    return@addVerticalChoiceRows
                }
            } else if (mode == KeyboardWanderPrefs.VOICE_TINYASR && !OfflineModelRegistry.isEngineReady(activity, mode)) {
                stagedVoiceEngineMode = null
                refreshVoiceConfirmUi()
                SettingsFeedbackGuard.showToast(
                    activity,
                    AppI18n.t("ai.tinyasr.toast_pick_pack", "請先在下方「TinyASR 多國輕量離線語音包」下載至少一個語言包"),
                    Toast.LENGTH_LONG,
                )
                return@addVerticalChoiceRows
            } else if (!OfflineModelRegistry.isEngineReady(activity, mode)) {
                stagedVoiceEngineMode = null
                refreshVoiceConfirmUi()
                if (!downloadCoordinator.currentState.voice.isBusy) {
                    val pack = if (mode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) {
                        VoiceModelDownloader.Pack.FIRERED_ASR2_CTC
                    } else {
                        VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH
                    }
                    handleVoicePackAction(pack)
                } else {
                    SettingsFeedbackGuard.showToast(activity, AppI18n.t("voice.dl_busy_wait", "目前已有語音包正在下載中，請稍候或先取消"), Toast.LENGTH_SHORT)
                }
                return@addVerticalChoiceRows
            }

            if (mode == currentPrefs.voiceEngineMode) {
                stagedVoiceEngineMode = null
                VoiceSwitchConfirmStrip.showAlreadyActiveToast(activity, mode)
            } else {
                stagedVoiceEngineMode = mode
            }
            refreshVoiceConfirmUi()
        }
        syncVoiceEngineRows = updateVoiceEngineRows

        voiceConfirmStrip = VoiceSwitchConfirmStrip(
            context = activity,
            onCancel = {
                stagedVoiceEngineMode = null
                refreshVoiceConfirmUi()
            },
            onConfirm = { targetMode ->
                if (!isVoiceModeReadyNow(targetMode)) {
                    stagedVoiceEngineMode = null
                    refreshVoiceConfirmUi()
                    SettingsFeedbackGuard.showToast(activity, AppI18n.t("ai.voice.engine_not_ready", "該語音引擎尚未安裝或已刪除，無法啟用"), Toast.LENGTH_LONG)
                    return@VoiceSwitchConfirmStrip
                }
                stagedVoiceEngineMode = null
                if (KeyboardWanderPrefs.isOfflineVoiceMode(targetMode)) {
                    uiStore.writePreferredOfflineVoiceMode(targetMode)
                }
                onMutatePrefs { it.copy(voiceEngineMode = targetMode) }
                VoiceSwitchConfirmStrip.showConfirmedToast(activity, targetMode)
            },
        )
        parent.addView(
            voiceConfirmStrip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4f); bottomMargin = dp(8f) },
        )
        themeAppliers.add { p ->
            refreshVoiceConfirmUi(p)
        }
        prefRenderers.add {
            refreshVoiceConfirmUi()
        }

        // ==================== TinyASR Lightweight Multilingual Packs (Zero-R2, HF Commit-SHA Pinned) ====================
        buildTinyAsrPacksSection(parent)

        // Silent clickable rows replacing vertical RadioGroup #2
        val updateCompactRows = AdvancedSectionUi.addVerticalChoiceRows(
            context = activity,
            parent = parent,
            options = listOf(
                1 to AppI18n.t("ai.voice.compact_on", "精簡純語音模式（隱藏鍵盤＋雙排大量字卡，最大可視空間）"),
                0 to AppI18n.t("ai.voice.compact_off", "鍵盤常駐語音列（保留完整注音／英文鍵盤，邊講邊打）"),
            ),
            selectedId = if (currentPrefs.voiceCompactMode) 1 else 0,
            allowReselect = false,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { v ->
            onMutatePrefs { it.copy(voiceCompactMode = (v == 1)) }
        }
        prefRenderers.add { p -> updateCompactRows(if (p.voiceCompactMode) 1 else 0) }

        // 10-color high-contrast Voice Capsule / waveform background swatch grid (default 海鹽薄荷)
        buildVoiceCapsuleColorRow(parent)

        val updateSilenceSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = activity,
            parent = parent,
            label = AppI18n.t("ai.voice.silence_timeout", "連續無人聲自動中斷秒數"),
            minVal = 5,
            maxVal = 15,
            initial = currentPrefs.voiceSilenceTimeoutSec,
            unit = AppI18n.t("ai.voice.unit_sec_suffix", " 秒"),
            themeAppliers = themeAppliers,
            anchorTag = "連續無人聲自動中斷秒數",
            onLiveChange = {},
            onCommitChange = { v -> onMutatePrefs { it.copy(voiceSilenceTimeoutSec = v) } },
        )
        prefRenderers.add { p -> updateSilenceSlider(p.voiceSilenceTimeoutSec) }

        val updateNoiseFilter = AdvancedSectionUi.addHorizontalPillGroup(
            context = activity,
            parent = parent,
            options = listOf(
                1 to AppI18n.t("ai.voice.noise_1", "寬鬆收音"),
                2 to AppI18n.t("ai.voice.noise_2", "標準抗噪"),
                3 to AppI18n.t("ai.voice.noise_3", "強效濾雜音"),
            ),
            selectedId = currentPrefs.voiceNoiseFilterLevel,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { lvl ->
            onMutatePrefs { it.copy(voiceNoiseFilterLevel = lvl) }
        }
        prefRenderers.add { p -> updateNoiseFilter(p.voiceNoiseFilterLevel) }

        // ==================== Voice Spoken Punctuation Sub-Section ====================
        buildVoiceSpokenPunctuationSection(parent)

        // ==================== Handwriting Sub-Section ====================
        hwSectionView = AdvancedSectionUi.makeSectionTitle(
            context = activity,
            title = AppI18n.t("ai.hw.section_title", "離線草書手寫設定"),
            icon = SettingsIcon.PEN,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
        )
        parent.addView(hwSectionView)

        hwStatusDetail = TextView(activity).apply {
            text = AppI18n.t("hw.status.checking", "正在檢查離線手寫模型狀態…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2f), 0, dp(6f))
        }
        hwProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        themeAppliers.add { p ->
            hwStatusDetail.setTextColor(p.appTextSecondary)
            hwProgressBar.indeterminateTintList = ColorStateList.valueOf(p.accentBg)
        }
        parent.addView(hwStatusDetail)
        parent.addView(
            hwProgressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                bottomMargin = dp(6f)
            },
        )

        hwActionBtn = AdvancedSectionUi.makePrimaryButton(
            context = activity,
            label = AppI18n.t("ai.hw.btn_dl", "下載離線繁體手寫模型 (~18 MB)"),
            themeAppliers = themeAppliers,
        ) {
            handleHandwritingPackAction()
        }
        parent.addView(hwActionBtn)

        val hwBopomofoSw = AdvancedSectionUi.addHairlineSwitchRow(
            context = activity,
            parent = parent,
            title = AppI18n.t("ai.hw.bopomofo_title", "手寫候選字自動標註注音讀音"),
            subtitle = AppI18n.t("ai.hw.bopomofo_sub", "遇到不會念的生僻字，一寫即顯示注音讀音"),
            initial = currentPrefs.handwritingShowBopomofo,
            themeAppliers = themeAppliers,
            anchorTag = "手寫候選字自動標註注音讀音",
        ) { on -> onMutatePrefs { it.copy(handwritingShowBopomofo = on) } }
        prefRenderers.add { p -> hwBopomofoSw.isChecked = p.handwritingShowBopomofo }

        val hwAdaptiveSw = AdvancedSectionUi.addHairlineSwitchRow(
            context = activity,
            parent = parent,
            title = AppI18n.t("ai.hw.adaptive_title", "自動適應個人寫字停筆速度"),
            subtitle = AppI18n.t("ai.hw.adaptive_sub", "依實際筆畫間隔平滑微調自動上字節奏"),
            initial = currentPrefs.handwritingAdaptiveSpeed,
            themeAppliers = themeAppliers,
        ) { on -> onMutatePrefs { it.copy(handwritingAdaptiveSpeed = on) } }
        prefRenderers.add { p -> hwAdaptiveSw.isChecked = p.handwritingAdaptiveSpeed }

        val updateHwAutoCommitSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = activity,
            parent = parent,
            label = AppI18n.t("ai.hw.autocommit_label", "停筆自動上字並清畫布間隔"),
            minVal = 400,
            maxVal = 1600,
            initial = currentPrefs.handwritingAutoCommitMs,
            unit = " ms",
            themeAppliers = themeAppliers,
            anchorTag = "停筆自動上字並清畫布間隔",
            onLiveChange = {},
            onCommitChange = { v -> onMutatePrefs { it.copy(handwritingAutoCommitMs = v) } },
        )
        prefRenderers.add { p -> updateHwAutoCommitSlider(p.handwritingAutoCommitMs) }

        buildHandwritingInkSwatchSection(parent)

        // ==================== Translation Sub-Section (All 10 Languages) ====================
        translateSectionView = AdvancedSectionUi.makeSectionTitle(
            context = activity,
            title = AppI18n.t("ai.tx.section_title", "100% 離線即時翻譯語言包（a文）"),
            icon = SettingsIcon.SHIELD_CHECK,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
        )
        parent.addView(translateSectionView)

        val txTrustCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val txTrustText = TextView(activity).apply {
            text = AppI18n.t(
                "ai.tx.trust_body",
                "離線翻譯隱私與安全說明：\n• 官方 Google ML Kit On-Device Translation 離線神經翻譯模型（本 App 已於編譯期移除全部 Clearcut 遙測元件）。\n• 每個語言包約 30 MB，下載一次後飛航模式也能即時邊打邊譯，對話文字絕不上傳雲端。\n• 外語翻中文時自動經內建 OpenCC 轉為道地台灣繁體用詞，密碼欄自動停用翻譯。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1.0f)
        }
        txTrustCard.addView(txTrustText)
        themeAppliers.add { p ->
            txTrustText.setTextColor(p.appTextPrimary)
            (txTrustCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            txTrustCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        translateStatusDetail = TextView(activity).apply {
            text = AppI18n.t("ai.tx.checking", "正在檢查已下載的離線翻譯語言包…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2f), 0, dp(6f))
        }
        translateProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        themeAppliers.add { p ->
            translateStatusDetail.setTextColor(p.appTextSecondary)
            translateProgressBar.indeterminateTintList = ColorStateList.valueOf(p.accentBg)
        }
        parent.addView(translateStatusDetail)
        parent.addView(
            translateProgressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                bottomMargin = dp(6f)
            },
        )

        translateQuickBtn = AdvancedSectionUi.makePrimaryButton(
            context = activity,
            label = AppI18n.t("ai.tx.btn_quick_base", "一鍵下載 繁中 ＋ 英文 基礎離線翻譯包 (~60 MB)"),
            themeAppliers = themeAppliers,
        ) {
            val tx = downloadCoordinator.currentState.translate
            if (!tx.modelsLoaded) {
                downloadCoordinator.refreshTranslateModels()
            } else {
                downloadCoordinator.startTranslateBatchDownload(listOf("zh", "en"))
            }
        }
        parent.addView(translateQuickBtn)

        translateLangListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (translateLangListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            translateLangListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            },
        )

        applyPalette(activePalette)
        renderPrefs(currentPrefs)
        renderDownloads(downloadCoordinator.currentState)
    }

    private fun buildVoiceCapsuleColorRow(parent: LinearLayout) {
        val block = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10f), 0, dp(10f))
        }
        voiceCapsuleColorView = block
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("ai.voice.capsule_color_title", "收音膠囊／波紋底色（10 種色系，預設海鹽薄荷）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(activity).apply {
            text = AppI18n.t("ai.voice.capsule_color_sub", "收音期間恆亮並顯示 11 條高對比動態聲波，點選膠囊即可結束收音")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, dp(8f))
        }
        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        data class SwatchViews(
            val colorIndex: Int,
            val fillColor: Int,
            val barColor: Int,
            val card: LinearLayout,
            val swatchPill: TextView,
            val labelTv: TextView,
        )

        val items = ArrayList<SwatchViews>(KeyboardWanderPrefs.VOICE_CAPSULE_COLORS.size)

        fun styleSwatches(p: ImeThemePalette, selectedIdx: Int) {
            val clamped = selectedIdx.coerceIn(1, KeyboardWanderPrefs.VOICE_CAPSULE_COLORS.size)
            for (item in items) {
                val active = item.colorIndex == clamped
                val isPastel = item.barColor != Color.WHITE
                val accentStroke = if (isPastel) item.barColor else item.fillColor
                val subtleOutline = Color.argb(
                    100,
                    Color.red(item.barColor),
                    Color.green(item.barColor),
                    Color.blue(item.barColor),
                )
                (item.card.background as? GradientDrawable)?.apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(if (active) p.candPrimaryBg else p.appSurface)
                    setStroke(if (active) dp(2f) else dp(1f), if (active) accentStroke else p.appBorder)
                }
                (item.swatchPill.background as? GradientDrawable)?.apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(item.fillColor)
                    when {
                        active -> setStroke(dp(1.5f), if (isPastel) item.barColor else Color.WHITE)
                        isPastel -> setStroke(dp(1f), subtleOutline)
                        else -> setStroke(0, Color.TRANSPARENT)
                    }
                }
                item.swatchPill.setTextColor(item.barColor)
                item.swatchPill.text = if (active) "✓ |||||" else "|||||"
                item.labelTv.setTextColor(if (active) p.appTextPrimary else p.appTextSecondary)
                item.labelTv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }

        val rows = KeyboardWanderPrefs.VOICE_CAPSULE_DISPLAY_ORDER.chunked(5)
        rows.forEachIndexed { rowIdx, rowColorIndices ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            rowColorIndices.forEachIndexed { colIdx, colorIdx ->
                val fillColor = KeyboardWanderPrefs.resolveVoiceCapsuleColor(colorIdx)
                val barColor = KeyboardWanderPrefs.resolveVoiceCapsuleBarColor(colorIdx)
                val colorName = KeyboardWanderPrefs.voiceCapsuleColorName(colorIdx)
                val isDefault = (colorIdx == KeyboardWanderPrefs.DEFAULT_VOICE_CAPSULE_COLOR)
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(4f), dp(7f), dp(4f), dp(7f))
                    background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                    isClickable = true
                    isFocusable = true
                    contentDescription = if (isDefault) AppI18n.tf("common.default_paren", "{name}（預設）", "name" to colorName) else colorName
                    setOnClickListener {
                        currentPrefs = currentPrefs.copy(voiceCapsuleColor = colorIdx)
                        styleSwatches(activePalette, colorIdx)
                        onMutatePrefs { cur -> cur.copy(voiceCapsuleColor = colorIdx) }
                    }
                }
                val swatchPill = TextView(activity).apply {
                    text = "|||||"
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(barColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.DEFAULT_BOLD
                    background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                }
                val labelTv = TextView(activity).apply {
                    text = colorName
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(0, dp(4f), 0, 0)
                }
                card.addView(swatchPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(22f)))
                card.addView(labelTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                items.add(SwatchViews(colorIdx, fillColor, barColor, card, swatchPill, labelTv))
                row.addView(
                    card,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(4f)
                    },
                )
            }
            grid.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (rowIdx > 0) topMargin = dp(6f)
                },
            )
        }

        themeAppliers.add { p ->
            titleTv.setTextColor(p.appTextPrimary)
            subTv.setTextColor(p.appTextSecondary)
            styleSwatches(p, currentPrefs.voiceCapsuleColor)
        }
        prefRenderers.add { p ->
            styleSwatches(activePalette, p.voiceCapsuleColor)
        }

        block.addView(titleTv)
        block.addView(subTv)
        block.addView(grid)
        parent.addView(block)
        parent.addView(AdvancedSectionUi.makeHairline(activity, themeAppliers))
    }

    private fun buildHandwritingInkSwatchSection(parent: LinearLayout) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat() }
        }
        handwritingInkColorView = card

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("ai.hw.ink_title", "手寫筆畫顏色（10 色可選）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val activeBadge = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        headerRow.addView(
            titleTv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        headerRow.addView(activeBadge)

        val subTv = TextView(activity).apply {
            text = AppI18n.t("ai.hw.ink_sub", "預設跟隨「主題亮色」，點選下方色塊立即套用；自動適配深／淺色主題確保筆跡清晰")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(3f), 0, dp(9f))
        }

        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val previewWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val previewLabelTv = TextView(activity).apply {
            text = AppI18n.t("ai.hw.ink_preview", "筆跡預覽")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(10f), 0)
        }
        val previewStrokeView = object : View(activity) {
            var strokeColor: Int = 0xFF0F766E.toInt()
                set(value) {
                    field = value
                    invalidate()
                }
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(4.5f).toFloat()
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
            private val path = android.graphics.Path()
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 4f || h <= 4f) return
                path.reset()
                path.moveTo(dp(4f).toFloat(), h * 0.65f)
                path.cubicTo(w * 0.22f, h * 0.10f, w * 0.36f, h * 0.90f, w * 0.56f, h * 0.44f)
                path.cubicTo(w * 0.72f, h * 0.12f, w * 0.84f, h * 0.82f, w - dp(4f), h * 0.38f)
                paint.color = strokeColor
                canvas.drawPath(path, paint)
            }
        }
        previewWrap.addView(previewLabelTv)
        previewWrap.addView(
            previewStrokeView,
            LinearLayout.LayoutParams(0, dp(26f), 1f),
        )

        data class InkSwatchViews(
            val colorMode: Int,
            val card: LinearLayout,
            val swatchBar: TextView,
            val labelTv: TextView,
        )

        val items = ArrayList<InkSwatchViews>(KeyboardWanderPrefs.HANDWRITING_INK_MAX_COLOR)

        fun inkContrastText(color: Int): Int {
            val r = ((color ushr 16) and 0xFF) / 255.0
            val g = ((color ushr 8) and 0xFF) / 255.0
            val b = (color and 0xFF) / 255.0
            val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
            return if (lum > 0.52) 0xFF0F172A.toInt() else Color.WHITE
        }

        fun styleInkSwatches(p: ImeThemePalette, selectedMode: Int) {
            val clamped = selectedMode.coerceIn(1, KeyboardWanderPrefs.HANDWRITING_INK_MAX_COLOR)
            val activeInk = KeyboardWanderPrefs.resolveHandwritingInkColor(
                colorMode = clamped,
                isDark = p.isDark,
                accentBg = p.accentBg,
                keyMainText = p.keyMainText,
            )
            val activeName = KeyboardWanderPrefs.handwritingInkColorName(clamped)
            activeBadge.text = if (clamped == KeyboardWanderPrefs.DEFAULT_HANDWRITING_INK_COLOR) {
                AppI18n.tf("ai.hw.ink_current_default", "目前：{name}（預設）", "name" to activeName)
            } else {
                AppI18n.tf("ai.hw.ink_current", "目前：{name}", "name" to activeName)
            }
            activeBadge.setTextColor(inkContrastText(activeInk))
            (activeBadge.background as? GradientDrawable)?.setColor(activeInk)
            previewStrokeView.strokeColor = activeInk

            (card.background as? GradientDrawable)?.apply {
                cornerRadius = dp(14f).toFloat()
                setColor(p.candPrimaryBg)
                setStroke(dp(1.5f), p.accentBg)
            }
            (previewWrap.background as? GradientDrawable)?.apply {
                cornerRadius = dp(10f).toFloat()
                setColor(p.keyBg)
                setStroke(dp(1f), p.appBorder)
            }
            previewLabelTv.setTextColor(p.appTextSecondary)
            titleTv.setTextColor(p.appTextPrimary)
            subTv.setTextColor(p.appTextSecondary)

            for (item in items) {
                val active = item.colorMode == clamped
                val inkColor = KeyboardWanderPrefs.resolveHandwritingInkColor(
                    colorMode = item.colorMode,
                    isDark = p.isDark,
                    accentBg = p.accentBg,
                    keyMainText = p.keyMainText,
                )
                (item.card.background as? GradientDrawable)?.apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(if (active) p.appSurface else p.appBg)
                    setStroke(if (active) dp(2.2f) else dp(1f), if (active) inkColor else p.appBorder)
                }
                (item.swatchBar.background as? GradientDrawable)?.apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(inkColor)
                    setStroke(
                        if (active) dp(1.5f) else dp(0.75f),
                        if (active) inkContrastText(inkColor) else Color.argb(60, 0, 0, 0),
                    )
                }
                item.swatchBar.setTextColor(inkContrastText(inkColor))
                item.swatchBar.text = if (active) "✓" else ""
                item.labelTv.setTextColor(if (active) p.appTextPrimary else p.appTextSecondary)
                item.labelTv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }

        val rows = KeyboardWanderPrefs.HANDWRITING_INK_DISPLAY_ORDER.chunked(5)
        rows.forEachIndexed { rowIdx, rowModes ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            rowModes.forEachIndexed { colIdx, mode ->
                val name = KeyboardWanderPrefs.handwritingInkColorName(mode)
                val isDefault = mode == KeyboardWanderPrefs.DEFAULT_HANDWRITING_INK_COLOR
                val swatchCard = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(4f), dp(7f), dp(4f), dp(6f))
                    background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                    isClickable = true
                    isFocusable = true
                    contentDescription = if (isDefault) AppI18n.tf("common.default_paren", "{name}（預設）", "name" to name) else name
                    setOnClickListener {
                        currentPrefs = currentPrefs.copy(handwritingInkColor = mode)
                        styleInkSwatches(activePalette, mode)
                        onMutatePrefs { cur -> cur.copy(handwritingInkColor = mode) }
                    }
                }
                val swatchBar = TextView(activity).apply {
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                }
                val labelTv = TextView(activity).apply {
                    text = if (isDefault) "★$name" else name
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(0, dp(4f), 0, 0)
                }
                swatchCard.addView(swatchBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(24f)))
                swatchCard.addView(labelTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                items.add(InkSwatchViews(mode, swatchCard, swatchBar, labelTv))
                row.addView(
                    swatchCard,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(4f)
                    },
                )
            }
            grid.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (rowIdx > 0) topMargin = dp(6f)
                },
            )
        }

        themeAppliers.add { p ->
            styleInkSwatches(p, currentPrefs.handwritingInkColor)
        }
        prefRenderers.add { p ->
            styleInkSwatches(activePalette, p.handwritingInkColor)
        }

        card.addView(headerRow)
        card.addView(subTv)
        card.addView(grid)
        card.addView(
            previewWrap,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(9f)
            },
        )
        parent.addView(
            card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
                bottomMargin = dp(10f)
            },
        )
        parent.addView(AdvancedSectionUi.makeHairline(activity, themeAppliers))
        styleInkSwatches(activePalette, currentPrefs.handwritingInkColor)
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        for (renderer in prefRenderers) {
            renderer(prefs)
        }
        refreshVoiceStatusLine(latestDownloadState.voice)
    }

    fun applyPalette(palette: ImeThemePalette) {
        activePalette = palette
        for (applier in themeAppliers) {
            applier(palette)
        }
        renderDownloads(latestDownloadState)
    }

    fun refreshVoiceReadiness() {
        downloadCoordinator.refreshAll()
        renderDownloads(downloadCoordinator.currentState)
        refreshTinyAsrInstalledAsync()
    }

    fun renderDownloads(state: DownloadUiState) {
        latestDownloadState = state
        renderVoiceDownloadState(state.voice)
        renderHandwritingDownloadState(state.handwriting)
        renderTranslateDownloadState(state.translate)
    }

    fun getAnchorView(sectionHint: String?): View? = when (sectionHint) {
        "voice" -> if (::voiceSectionView.isInitialized) voiceSectionView else null
        "voice_punct" -> if (::voicePunctSectionView.isInitialized) voicePunctSectionView else null
        "voice_capsule_color" -> voiceCapsuleColorView ?: if (::voiceSectionView.isInitialized) voiceSectionView else null
        "handwriting" -> if (::hwSectionView.isInitialized) hwSectionView else null
        "handwriting_ink_color" -> handwritingInkColorView ?: if (::hwSectionView.isInitialized) hwSectionView else null
        "translate" -> if (::translateSectionView.isInitialized) translateSectionView else null
        else -> if (::voiceSectionView.isInitialized) voiceSectionView else null
    }

    private fun buildVoiceSpokenPunctuationSection(parent: LinearLayout) {
        voicePunctSectionView = AdvancedSectionUi.makeSectionTitle(
            context = activity,
            title = AppI18n.t("ai.vp.section_title", "語音口說標點與自訂關聯"),
            icon = SettingsIcon.MIC,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
        )
        parent.addView(voicePunctSectionView)

        val masterSw = AdvancedSectionUi.addHairlineSwitchRow(
            context = activity,
            parent = parent,
            title = AppI18n.t("ai.vp.master_title", "開啟語音口說符號判斷（預設關閉）"),
            subtitle = AppI18n.t("ai.vp.master_sub", "唸出「逗號、句號、換行」或自訂語詞時額外轉成符號（X-ASR 與 Qwen3-ASR 皆已內建自動標點，若希望口說精準控制換行或自訂符號可開啟本項）"),
            initial = currentPrefs.voiceSpokenPunctuationEnabled,
            themeAppliers = themeAppliers,
        ) { on ->
            onMutatePrefs { cur ->
                cur.copy(
                    voiceSpokenPunctuationEnabled = on,
                    voicePunctPromptDismissed = if (on) true else cur.voicePunctPromptDismissed,
                )
            }
        }
        prefRenderers.add { p -> masterSw.isChecked = p.voiceSpokenPunctuationEnabled }

        val builtinLabel = TextView(activity).apply {
            text = AppI18n.t("ai.vp.builtin_label", "內建口說標點（可個別開關）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(6f))
        }
        themeAppliers.add { p -> builtinLabel.setTextColor(p.appTextPrimary) }
        parent.addView(builtinLabel)

        val chipPairs = ArrayList<Pair<Int, TextView>>(VoiceSpokenPunctuationEngine.BUILTIN_SPECS.size)
        val styleBuiltinChips: (Int, ImeThemePalette) -> Unit = { mask, p ->
            for ((bit, tv) in chipPairs) {
                val active = (mask and bit) != 0
                tv.setTextColor(if (active) p.accentText else p.appTextPrimary)
                tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                (tv.background as? GradientDrawable)?.apply {
                    setColor(if (active) p.accentBg else p.appSurface)
                    setStroke(if (active) 0 else dp(1f), p.appBorder)
                }
            }
        }
        VoiceSpokenPunctuationEngine.BUILTIN_SPECS.chunked(4).forEachIndexed { rowIdx, chunk ->
            val chipRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            chunk.forEachIndexed { colIdx, spec ->
                val chip = TextView(activity).apply {
                    text = spec.localizedLabel()
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                    background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
                    setOnClickListener {
                        val curMask = prefsProvider().voiceBuiltinPunctMask
                        val nextMask = curMask xor spec.bit
                        onMutatePrefs { it.copy(voiceBuiltinPunctMask = nextMask and KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL) }
                    }
                }
                chipPairs.add(spec.bit to chip)
                chipRow.addView(
                    chip,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(5f)
                    },
                )
            }
            parent.addView(
                chipRow,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (rowIdx > 0) topMargin = dp(6f)
                },
            )
        }
        themeAppliers.add { p -> styleBuiltinChips(currentPrefs.voiceBuiltinPunctMask, p) }
        prefRenderers.add { p -> styleBuiltinChips(p.voiceBuiltinPunctMask, activePalette) }

        val customLabel = TextView(activity).apply {
            text = AppI18n.t("ai.vp.custom_label", "自訂特定字語 → 符號／文字關聯（加密保存）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14f), 0, dp(3f))
        }
        val customSub = TextView(activity).apply {
            text = AppI18n.tf(
                "ai.vp.custom_sub",
                "使用 SQLCipher AES-256 加密存放（最多 {max} 條，含 .keyboardwanderbak 備份）；密碼框與金融裝甲自動停用。",
                "max" to EncryptedUserDb.MAX_VOICE_PUNCT_RULES,
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setPadding(0, 0, 0, dp(8f))
        }
        val spokenInput = EditText(activity).apply {
            hint = AppI18n.t("ai.vp.trigger_hint", "口說觸發詞（例：左括號、斜線、艾特、我的信箱）")
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val outputInput = EditText(activity).apply {
            hint = AppI18n.t("ai.vp.output_hint", "轉換符號或文字（例：（、/、@，輸入 \\n 代表換行）")
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val addBtn = AdvancedSectionUi.makePrimaryButton(
            context = activity,
            label = AppI18n.t("ai.vp.btn_add", "新增／更新自訂語音關聯"),
            themeAppliers = themeAppliers,
        ) {
            val trigger = spokenInput.text.toString().trim()
            val rawOut = outputInput.text.toString()
            val unescaped = VoiceSpokenPunctuationEngine.unescapeUserOutput(rawOut)
            if (trigger.isEmpty() || unescaped.isEmpty()) {
                SettingsFeedbackGuard.showToast(activity, AppI18n.t("ai.vp.toast_empty", "請同時輸入觸發詞與轉換內容"), Toast.LENGTH_SHORT)
                return@makePrimaryButton
            }
            ioExecutor.execute {
                val ok = EncryptedUserDb.upsertVoicePunctRule(activity, trigger, unescaped)
                activity.runOnUiThread {
                    if (ok) {
                        spokenInput.setText("")
                        outputInput.setText("")
                        SettingsFeedbackGuard.showToast(
                            activity,
                            AppI18n.tf(
                                "ai.vp.toast_saved",
                                "已加密儲存：{trig} → {out}",
                                "trig" to trigger,
                                "out" to VoiceSpokenPunctuationEngine.formatOutputForDisplay(unescaped),
                            ),
                            Toast.LENGTH_SHORT,
                        )
                        refreshVoicePunctRules()
                    } else {
                        SettingsFeedbackGuard.showToast(activity, AppI18n.t("ai.vp.toast_locked", "裝置鎖定或儲存失敗，請解鎖後再試"), Toast.LENGTH_SHORT)
                    }
                }
            }
        }
        voicePunctListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6f), 0, dp(4f))
        }
        voicePunctEmptyHint = TextView(activity).apply {
            text = AppI18n.t("ai.vp.empty_hint", "尚未新增自訂語音關聯規則（上方 8 種常用標點開啟總開關即生效）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2f), dp(4f), dp(2f), dp(4f))
        }
        themeAppliers.add { p ->
            customLabel.setTextColor(p.appTextPrimary)
            customSub.setTextColor(p.appTextSecondary)
            spokenInput.setTextColor(p.appTextPrimary)
            spokenInput.setHintTextColor(p.appTextSecondary)
            (spokenInput.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            outputInput.setTextColor(p.appTextPrimary)
            outputInput.setHintTextColor(p.appTextSecondary)
            (outputInput.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            voicePunctEmptyHint.setTextColor(p.appTextSecondary)
            renderVoicePunctRulesList(lastLoadedVoicePunctRules, p)
        }

        parent.addView(customLabel)
        parent.addView(customSub)
        parent.addView(
            spokenInput,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )
        parent.addView(
            outputInput,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )
        parent.addView(addBtn)
        parent.addView(voicePunctListContainer)
        parent.addView(AdvancedSectionUi.makeHairline(activity, themeAppliers))
        refreshVoicePunctRules()
    }

    fun refreshVoicePunctRules() {
        if (!::voicePunctListContainer.isInitialized) return
        ioExecutor.execute {
            val rules = EncryptedUserDb.loadVoicePunctRules(activity)
            activity.runOnUiThread {
                lastLoadedVoicePunctRules = rules
                renderVoicePunctRulesList(rules, activePalette)
            }
        }
    }

    private fun renderVoicePunctRulesList(items: List<EncryptedUserDb.ShortcutEntry>, p: ImeThemePalette) {
        if (!::voicePunctListContainer.isInitialized) return
        voicePunctListContainer.removeAllViews()
        if (items.isEmpty()) {
            voicePunctListContainer.addView(voicePunctEmptyHint)
            return
        }
        for (rule in items) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5f), 0, dp(5f))
            }
            val textTv = TextView(activity).apply {
                val formatted = VoiceSpokenPunctuationEngine.formatOutputForDisplay(rule.expansion)
                text = AppI18n.tf("ai.vp.rule_row", "「{trig}」 → {out}", "trig" to rule.trigger, "out" to formatted)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(p.appTextPrimary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val delBtn = TextView(activity).apply {
                text = AppI18n.t("common.delete", "刪除")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.warnText)
                setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
                background = GradientDrawable().apply {
                    setColor(p.warnBg)
                    cornerRadius = dp(8f).toFloat()
                }
                setOnClickListener {
                    ioExecutor.execute {
                        val deleted = EncryptedUserDb.deleteVoicePunctRule(activity, rule.trigger)
                        activity.runOnUiThread {
                            if (deleted) {
                                refreshVoicePunctRules()
                            } else {
                                SettingsFeedbackGuard.showToast(activity, AppI18n.t("ai.vp.toast_del_failed", "刪除失敗，請稍後再試"), Toast.LENGTH_SHORT)
                            }
                        }
                    }
                }
            }
            row.addView(textTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            })
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            voicePunctListContainer.addView(row)
        }
    }

    private fun isVoiceModeReadyNow(mode: Int): Boolean =
        if (mode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
            SystemVoiceImeHelper.isSpeechServiceReady(activity)
        } else {
            OfflineModelRegistry.isEngineReady(activity, mode)
        }

    private lateinit var tinyAsrStatusTv: TextView
    private lateinit var tinyAsrProgressBar: ProgressBar
    private lateinit var tinyAsrCancelBtn: TextView
    private lateinit var tinyAsrListContainer: LinearLayout
    private var tinyAsrListener: TinyAsrPackDownloader.Callback? = null
    @Volatile private var cachedTinyAsrInstalledIds: Set<String> = emptySet()

    private fun refreshTinyAsrInstalledAsync(onUpdated: (() -> Unit)? = null) {
        ioExecutor.execute {
            val ids = OfflineModelRegistry.installedTinyAsrPackIds(activity)
            cachedTinyAsrInstalledIds = ids
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                renderTinyAsrSection()
                onUpdated?.invoke()
            }
        }
    }

    private fun buildTinyAsrPacksSection(parent: LinearLayout) {
        val header = AdvancedSectionUi.makeSectionTitle(
            context = activity,
            title = AppI18n.t("ai.tinyasr.section_title", "TinyASR 多國輕量離線語音包（18 國＋粵語）"),
            icon = SettingsIcon.MIC,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
        )
        parent.addView(header)

        val infoTv = TextView(activity).apply {
            text = AppI18n.t(
                "ai.tinyasr.section_desc",
                "• 來源：HuggingFace TelegramMessenger/TinyASR 官方固定快照（Apache-2.0；Silero VAD v6 MIT，零 R2 儲存）。\n• 驗證：HTTPS 直載＋精確位元組長度＋SHA-512 & BLAKE3-512 雙雜湊校驗＋解壓上限防護。菲文／台語仍分別使用 Google 系統語音與 Qwen3-ASR。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1.0f)
            setPadding(0, dp(2f), 0, dp(6f))
        }
        tinyAsrStatusTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, dp(4f))
        }
        tinyAsrProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            visibility = View.GONE
        }
        tinyAsrCancelBtn = TextView(activity).apply {
            text = AppI18n.t("ai.voice.cancel_dl", "取消下載")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            setOnClickListener { TinyAsrPackDownloader.cancelActiveDownload() }
        }
        tinyAsrListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            infoTv.setTextColor(p.appTextSecondary)
            tinyAsrStatusTv.setTextColor(p.appTextSecondary)
            tinyAsrProgressBar.progressTintList = ColorStateList.valueOf(p.accentBg)
            tinyAsrProgressBar.progressBackgroundTintList = ColorStateList.valueOf(p.appBorder)
            tinyAsrCancelBtn.setTextColor(p.warnText)
            (tinyAsrCancelBtn.background as? GradientDrawable)?.setColor(p.warnBg)
            (tinyAsrListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            renderTinyAsrSection()
        }
        parent.addView(infoTv)
        parent.addView(tinyAsrStatusTv)
        parent.addView(
            tinyAsrProgressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                bottomMargin = dp(6f)
            },
        )
        parent.addView(
            tinyAsrCancelBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )
        parent.addView(
            tinyAsrListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            },
        )

        val cb = object : TinyAsrPackDownloader.Callback {
            override fun onProgress(
                pack: com.keyboardwander.ipc.TinyAsrCatalog.PackSpec,
                downloadedBytes: Long,
                totalBytes: Long,
                statusLine: String,
            ) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    renderTinyAsrProgressOnly(
                        downloadedBytes = downloadedBytes,
                        totalBytes = totalBytes,
                        statusLine = statusLine,
                    )
                }
            }

            override fun onSuccess(pack: com.keyboardwander.ipc.TinyAsrCatalog.PackSpec) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    cachedTinyAsrInstalledIds = cachedTinyAsrInstalledIds + pack.id
                    renderTinyAsrSection(
                        statusLine = AppI18n.tf(
                            "ai.tinyasr.status_done",
                            "{name} 下載並通過 SHA-512／BLAKE3-512 驗證完成",
                            "name" to pack.localizedDisplayName(),
                        ),
                        successTint = true,
                    )
                    refreshVoiceConfirmUi()
                    downloadCoordinator.refreshAll()
                    refreshTinyAsrInstalledAsync()
                }
            }

            override fun onCancelled(pack: com.keyboardwander.ipc.TinyAsrCatalog.PackSpec) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    renderTinyAsrSection(
                        statusLine = AppI18n.t("voice.dl.status_cancelled", "已取消下載並清除所有暫存檔案。"),
                    )
                }
            }

            override fun onError(pack: com.keyboardwander.ipc.TinyAsrCatalog.PackSpec, message: String) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    renderTinyAsrSection(
                        statusLine = AppI18n.tf("ai.voice.dl_aborted", "下載中止：{err}（點擊按鈕即可重新下載）", "err" to message),
                        errorTint = true,
                    )
                }
            }
        }
        tinyAsrListener = cb
        TinyAsrPackDownloader.setListener(cb)
        renderTinyAsrSection()
        refreshTinyAsrInstalledAsync()
    }

    private fun formatTinyAsrProgress(
        downloadedBytes: Long,
        totalBytes: Long,
        statusLine: String,
    ): Pair<Int, String> {
        val pct = if (totalBytes > 0L) ((downloadedBytes * 1000L) / totalBytes).toInt().coerceIn(0, 1000) else 0
        val doneMb = downloadedBytes / (1024.0 * 1024.0)
        val totMb = totalBytes / (1024.0 * 1024.0)
        val text = String.format(
            Locale.US,
            "%s (%.1f / %.1f MB · %d%%)",
            statusLine.ifEmpty { AppI18n.t("voice.dl.status_connecting", "正在建立 HTTPS 加密連線…") },
            doneMb,
            totMb,
            pct / 10,
        )
        return pct to text
    }

    private fun renderTinyAsrProgressOnly(
        downloadedBytes: Long,
        totalBytes: Long,
        statusLine: String,
    ) {
        if (!::tinyAsrProgressBar.isInitialized) return
        val p = activePalette
        tinyAsrProgressBar.visibility = View.VISIBLE
        tinyAsrCancelBtn.visibility = View.VISIBLE
        val (pct, text) = formatTinyAsrProgress(downloadedBytes, totalBytes, statusLine)
        tinyAsrProgressBar.progress = pct
        tinyAsrStatusTv.text = text
        tinyAsrStatusTv.setTextColor(p.accentBg)
    }

    private fun renderTinyAsrSection(
        busyPack: com.keyboardwander.ipc.TinyAsrCatalog.PackSpec? = TinyAsrPackDownloader.activeDownloadPack(),
        downloadedBytes: Long = TinyAsrPackDownloader.currentProgress()?.downloadedBytes ?: 0L,
        totalBytes: Long = TinyAsrPackDownloader.currentProgress()?.totalBytes ?: 0L,
        statusLine: String = "",
        successTint: Boolean = false,
        errorTint: Boolean = false,
    ) {
        if (!::tinyAsrListContainer.isInitialized) return
        val p = activePalette
        val installed = cachedTinyAsrInstalledIds
        val isBusy = busyPack != null || TinyAsrPackDownloader.isDownloading()
        tinyAsrProgressBar.visibility = if (isBusy) View.VISIBLE else View.GONE
        tinyAsrCancelBtn.visibility = if (isBusy) View.VISIBLE else View.GONE
        if (isBusy) {
            val (pct, text) = formatTinyAsrProgress(downloadedBytes, totalBytes, statusLine)
            tinyAsrProgressBar.progress = pct
            tinyAsrStatusTv.text = text
            tinyAsrStatusTv.setTextColor(p.accentBg)
        } else if (statusLine.isNotEmpty()) {
            tinyAsrStatusTv.text = statusLine
            tinyAsrStatusTv.setTextColor(
                when {
                    errorTint -> p.warnText
                    successTint -> p.candPrimaryText
                    else -> p.appTextSecondary
                },
            )
        } else {
            tinyAsrStatusTv.text = if (installed.isEmpty()) {
                AppI18n.t("ai.tinyasr.empty_hint", "尚未下載 TinyASR 語言包（首次下載將自動一併下載共用 ~1.9 MB Silero VAD v6）。")
            } else {
                AppI18n.tf(
                    "ai.tinyasr.ready_count",
                    "已就緒 {count}/{total} 個 TinyASR 輕量離線語言包。",
                    "count" to installed.size,
                    "total" to com.keyboardwander.ipc.TinyAsrCatalog.PACKS.size,
                )
            }
            tinyAsrStatusTv.setTextColor(if (installed.isNotEmpty()) p.candPrimaryText else p.appTextSecondary)
        }

        tinyAsrListContainer.removeAllViews()
        for (pack in com.keyboardwander.ipc.TinyAsrCatalog.PACKS) {
            val isReady = pack.id in installed
            val isPackBusy = busyPack?.id == pack.id
            val locName = pack.localizedDisplayName()
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
            }
            val titleTv = TextView(activity).apply {
                text = if (isReady) {
                    AppI18n.tf("ai.tx.lang_row_ready", "{lang}  (~{mb} MB)  · 已下載", "lang" to locName, "mb" to pack.approxMb)
                } else {
                    AppI18n.tf("ai.tx.lang_row", "{lang}  (~{mb} MB)", "lang" to locName, "mb" to pack.approxMb)
                }
                setTextColor(p.appTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = if (isReady) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val btn = TextView(activity).apply {
                text = when {
                    isPackBusy -> AppI18n.t("common.downloading", "下載中…")
                    isReady -> AppI18n.t("ai.tx.btn_del", "刪除檔案")
                    else -> AppI18n.t("common.download", "下載")
                }
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8f).toFloat()
                    setColor(
                        when {
                            isPackBusy -> p.fnKeyBg
                            isReady -> p.warnBg
                            else -> p.accentBg
                        },
                    )
                }
                setTextColor(
                    when {
                        isPackBusy -> p.appTextSecondary
                        isReady -> p.warnText
                        else -> p.accentText
                    },
                )
                isEnabled = !isBusy
                alpha = if (!isBusy || isPackBusy) 1.0f else 0.55f
                setOnClickListener {
                    if (isReady) {
                        SettingsFeedbackGuard.showDialog(activity) {
                            AlertDialog.Builder(activity)
                                .setTitle(AppI18n.t("ai.tinyasr.del_title", "刪除 TinyASR 離線語言包？"))
                                .setMessage(
                                    AppI18n.tf(
                                        "ai.tinyasr.del_msg",
                                        "即將刪除「{name}」（約 {mb} MB）。若已無其他 TinyASR 語言包，共用 Silero VAD v6 亦將一併移除。",
                                        "name" to locName,
                                        "mb" to pack.approxMb,
                                    ),
                                )
                                .setPositiveButton(AppI18n.t("common.confirm_delete", "確定刪除")) { _, _ ->
                                    if (TinyAsrPackDownloader.isDownloading()) {
                                        SettingsFeedbackGuard.showToast(
                                            activity,
                                            AppI18n.t("voice.dl_busy_wait", "目前已有語音包正在下載中，請稍候或先取消"),
                                            Toast.LENGTH_SHORT,
                                        )
                                        return@setPositiveButton
                                    }
                                    ioExecutor.execute {
                                        TinyAsrPackDownloader.deletePack(activity, pack)
                                        val remainingIds = OfflineModelRegistry.installedTinyAsrPackIds(activity)
                                        val stillReady = remainingIds.isNotEmpty()
                                        val fallbackMode = if (!stillReady) {
                                            when {
                                                OfflineModelRegistry.isZipformerCtcReady(activity) -> KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
                                                OfflineModelRegistry.isFireRedCtcReady(activity) -> KeyboardWanderPrefs.VOICE_FIRERED_CTC
                                                else -> KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
                                            }
                                        } else {
                                            null
                                        }
                                        activity.runOnUiThread {
                                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                            cachedTinyAsrInstalledIds = remainingIds
                                            if (fallbackMode != null && currentPrefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_TINYASR) {
                                                onMutatePrefs { it.copy(voiceEngineMode = fallbackMode) }
                                            }
                                            renderTinyAsrSection()
                                            refreshVoiceConfirmUi()
                                            downloadCoordinator.refreshAll()
                                        }
                                    }
                                }
                                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                                .create()
                        }
                    } else {
                        SettingsFeedbackGuard.showDialog(activity) {
                            AlertDialog.Builder(activity)
                                .setTitle(AppI18n.t("ai.tinyasr.dl_title", "下載 TinyASR 輕量離線語言包？"))
                                .setMessage(
                                    AppI18n.tf(
                                        "ai.tinyasr.dl_msg",
                                        "即將下載：{name}（約 {mb} MB，Apache-2.0）\n\n• 來源：HuggingFace TelegramMessenger/TinyASR 固定快照（零 R2 儲存）\n• 驗證：HTTPS ＋ SHA-512 & BLAKE3-512 雙雜湊校驗＋防炸彈解壓（建議 Wi-Fi）",
                                        "name" to locName,
                                        "mb" to pack.approxMb,
                                    ),
                                )
                                .setPositiveButton(AppI18n.t("ai.voice.dl_dlg_start", "開始下載")) { _, _ ->
                                    if (downloadCoordinator.currentState.voice.isBusy || VoiceModelDownloader.isDownloading()) {
                                        SettingsFeedbackGuard.showToast(
                                            activity,
                                            AppI18n.t("voice.dl_busy_wait", "目前已有語音包正在下載中，請稍候或先取消"),
                                            Toast.LENGTH_SHORT,
                                        )
                                        return@setPositiveButton
                                    }
                                    val cb = tinyAsrListener ?: return@setPositiveButton
                                    val started = TinyAsrPackDownloader.startDownload(activity, pack, cb)
                                    if (!started) {
                                        SettingsFeedbackGuard.showToast(
                                            activity,
                                            AppI18n.t("voice.dl_busy_wait", "目前已有語音包正在下載中，請稍候或先取消"),
                                            Toast.LENGTH_SHORT,
                                        )
                                    } else {
                                        renderTinyAsrSection(
                                            busyPack = pack,
                                            downloadedBytes = 0L,
                                            totalBytes = TinyAsrPackDownloader.currentProgress()?.totalBytes ?: pack.asset.expectedGzBytes,
                                            statusLine = AppI18n.t("voice.dl.status_connecting", "正在建立 HTTPS 加密連線…"),
                                        )
                                    }
                                }
                                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                                .create()
                        }
                    }
                }
            }
            row.addView(titleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            tinyAsrListContainer.addView(row)
        }
    }

    fun onDestroy() {
        tinyAsrListener?.let { TinyAsrPackDownloader.clearListener(it) }
        tinyAsrListener = null
    }

    private fun refreshVoiceConfirmUi(palette: ImeThemePalette = activePalette) {
        if (!::voiceConfirmStrip.isInitialized) return
        val active = currentPrefs.voiceEngineMode
        val staged = stagedVoiceEngineMode
        if (staged != null && (staged == active || !isVoiceModeReadyNow(staged))) {
            stagedVoiceEngineMode = null
        }
        syncVoiceEngineRows?.invoke(stagedVoiceEngineMode ?: active)
        voiceConfirmStrip.render(active, isVoiceModeReadyNow(active), stagedVoiceEngineMode, palette)
    }

    private fun renderVoiceDownloadState(voice: VoiceDownloadState) {
        if (!::zipformerCtcStatusPill.isInitialized) return
        refreshVoiceConfirmUi()
        val p = activePalette
        val zCtcReady = voice.zipformerCtcInstalled
        val fCtcReady = voice.fireRedCtcInstalled
        styleStatusPill(
            zipformerCtcStatusPill,
            zCtcReady,
            AppI18n.t("ai.status.verified_ready", "已驗證就緒"),
            AppI18n.t("common.not_downloaded", "未下載"),
        )
        styleStatusPill(
            fireRedCtcStatusPill,
            fCtcReady,
            AppI18n.t("ai.status.verified_ready", "已驗證就緒"),
            AppI18n.t("common.not_downloaded", "未下載"),
        )

        val busy = voice.isBusy
        val cancelling = voice.isCancelling
        val activePack = voice.activePack

        zipformerCtcActionBtn.isEnabled = !busy
        zipformerCtcActionBtn.alpha = if (busy) 0.55f else 1.0f
        zipformerCtcActionBtn.text = when {
            activePack == VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH -> AppI18n.t("ai.voice.btn_dlin_xasr", "正在 HTTPS 下載並校驗 X-ASR…")
            zCtcReady -> AppI18n.t("ai.voice.btn_del_xasr", "刪除 X-ASR 已下載檔案 (~168 MB)")
            else -> AppI18n.t("ai.voice.btn_dl_xasr", "安全下載 X-ASR 中英主力包 (~168 MB)")
        }
        val zCtcWarn = zCtcReady && activePack != VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH
        zipformerCtcActionBtn.setTextColor(if (zCtcWarn) p.warnText else p.accentText)
        (zipformerCtcActionBtn.background as? GradientDrawable)?.apply {
            setColor(if (zCtcWarn) p.warnBg else p.accentBg)
            setStroke(if (zCtcWarn) dp(1f) else 0, p.warnText)
        }

        fireRedCtcActionBtn.isEnabled = !busy
        fireRedCtcActionBtn.alpha = if (busy) 0.55f else 1.0f
        fireRedCtcActionBtn.text = when {
            activePack == VoiceModelDownloader.Pack.FIRERED_ASR2_CTC -> AppI18n.t("ai.voice.btn_dlin_qwen", "正在 HTTPS 下載並校驗 Qwen3-ASR…")
            fCtcReady -> AppI18n.t("ai.voice.btn_del_qwen", "刪除 Qwen3-ASR 已下載檔案 (~941 MB)")
            else -> AppI18n.t("ai.voice.btn_dl_qwen", "安全下載 Qwen3-ASR 旗艦多語包 (~941 MB)")
        }
        val fCtcWarn = fCtcReady && activePack != VoiceModelDownloader.Pack.FIRERED_ASR2_CTC
        fireRedCtcActionBtn.setTextColor(if (fCtcWarn) p.warnText else p.appTextPrimary)
        (fireRedCtcActionBtn.background as? GradientDrawable)?.apply {
            setColor(if (fCtcWarn) p.warnBg else p.appSurface)
            setStroke(dp(1f), if (fCtcWarn) p.warnText else p.appBorder)
        }

        voiceCancelBtn.visibility = if (busy) View.VISIBLE else View.GONE
        voiceCancelBtn.isEnabled = !cancelling
        voiceCancelBtn.alpha = if (cancelling) 0.6f else 1.0f
        voiceCancelBtn.text = if (cancelling) AppI18n.t("ai.voice.cancelling", "正在取消中…") else AppI18n.t("ai.voice.cancel_dl", "取消下載")

        voiceProgressBar.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy) {
            val total = voice.totalBytes
            val pct = if (total > 0L) ((voice.downloadedBytes * 1000L) / total).toInt().coerceIn(0, 1000) else 0
            voiceProgressBar.progress = pct
        } else {
            voiceProgressBar.progress = 0
        }

        refreshVoiceStatusLine(voice)
    }

    private fun refreshVoiceStatusLine(voice: VoiceDownloadState) {
        if (!::voiceDownloadStatusTv.isInitialized) return
        val p = activePalette
        if (voice.isBusy) {
            val doneMb = voice.downloadedBytes / (1024.0 * 1024.0)
            val totMb = voice.totalBytes / (1024.0 * 1024.0)
            val pct = if (voice.totalBytes > 0L) {
                ((voice.downloadedBytes * 1000L) / voice.totalBytes).toInt().coerceIn(0, 1000) / 10
            } else {
                0
            }
            val label = voice.statusLine.ifEmpty { AppI18n.t("voice.dl.status_connecting", "正在建立 HTTPS 加密連線…") }
            voiceDownloadStatusTv.text = String.format(Locale.US, "%s (%.1f / %.1f MB · %d%%)", label, doneMb, totMb, pct)
            voiceDownloadStatusTv.setTextColor(p.accentBg)
            return
        }

        val err = voice.lastError
        if (!err.isNullOrEmpty()) {
            voiceDownloadStatusTv.text = AppI18n.tf("ai.voice.dl_aborted", "下載中止：{err}（點擊按鈕即可重新下載）", "err" to err)
            voiceDownloadStatusTv.setTextColor(p.warnText)
            return
        }

        val showSuccessTint =
            currentPrefs.voiceEngineMode != KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM &&
                voice.statusLine.isNotEmpty() &&
                voice.lastSuccessPack != null
        voiceDownloadStatusTv.text = when {
            currentPrefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM ->
                SystemVoiceImeHelper.describeAvailability(activity)
            voice.statusLine.isNotEmpty() && voice.lastSuccessPack != null ->
                voice.statusLine
            voice.installedCount > 0 ->
                AppI18n.tf(
                    "ai.voice.ready_count",
                    "已就緒 {count}/2 款離線語音包（均已通過 SHA-512 驗證），飛航模式也能隨時離線語音輸入。",
                    "count" to voice.installedCount,
                )
            else ->
                AppI18n.t("ai.voice.default_offline_hint", "預設採用完全離線語音；未下載離線語音包前將禁止本機錄音，亦可自主依需求開啟系統／Google 語音服務。")
        }
        voiceDownloadStatusTv.setTextColor(
            if (showSuccessTint) p.candPrimaryText else p.appTextSecondary,
        )
    }

    private fun renderHandwritingDownloadState(hw: HandwritingDownloadState) {
        if (!::hwStatusPill.isInitialized) return
        val p = activePalette
        val downloaded = hw.modelDownloaded
        val inFlight = hw.inFlight
        val errorMsg = hw.lastError

        styleStatusPill(
            hwStatusPill,
            downloaded,
            AppI18n.t("common.downloaded", "已下載"),
            if (errorMsg != null) AppI18n.t("common.failed", "失敗") else AppI18n.t("common.not_downloaded", "未下載"),
        )
        hwProgressBar.visibility = if (inFlight) View.VISIBLE else View.GONE

        hwActionBtn.isEnabled = !inFlight
        hwActionBtn.alpha = if (inFlight) 0.55f else 1.0f
        hwActionBtn.text = when {
            inFlight -> AppI18n.t("hw.status.downloading", "正在下載離線繁體手寫模型 (~18 MB)…")
            downloaded -> AppI18n.t("ai.hw.btn_del", "刪除離線手寫模型檔案 (~18 MB)")
            else -> AppI18n.t("ai.hw.btn_dl", "下載離線繁體手寫模型 (~18 MB)")
        }
        hwActionBtn.setTextColor(if (downloaded && !inFlight) p.warnText else p.accentText)
        (hwActionBtn.background as? GradientDrawable)?.apply {
            setColor(if (downloaded && !inFlight) p.warnBg else p.accentBg)
            setStroke(if (downloaded && !inFlight) dp(1f) else 0, p.warnText)
        }

        hwStatusDetail.text = when {
            errorMsg != null -> AppI18n.tf("ai.hw.dl_failed", "下載失敗：{err}（再點一次重試）", "err" to errorMsg)
            inFlight -> hw.statusLine.ifEmpty { AppI18n.t("hw.status.downloading_zh", "正在下載繁體中文離線手寫模型 (~18 MB)…") }
            downloaded -> AppI18n.t("ai.hw.ready_desc", "繁體中文草書手寫模型 (zh-Hant-TW) 已就緒，飛航模式也能 100% 離線手寫。")
            !hw.statusChecked -> AppI18n.t("hw.status.checking", "正在檢查離線手寫模型狀態…")
            else -> AppI18n.t("ai.hw.missing_desc", "尚未下載繁體中文手寫模型（約 18 MB，僅需於設定頁下載一次即可永久離線）。")
        }
        hwStatusDetail.setTextColor(
            when {
                errorMsg != null -> p.warnText
                inFlight -> p.accentBg
                downloaded -> p.candPrimaryText
                else -> p.appTextSecondary
            },
        )
    }

    private fun renderTranslateDownloadState(tx: TranslateDownloadState) {
        if (!::translateLangListContainer.isInitialized) return
        val p = activePalette
        translateProgressBar.visibility = if (tx.isDownloading) View.VISIBLE else View.GONE

        val baseReady = ("zh" in tx.downloadedLangs && "en" in tx.downloadedLangs)
        val canRetryInit = !tx.modelsLoaded && !tx.lastError.isNullOrEmpty()
        translateQuickBtn.visibility = if (baseReady) View.GONE else View.VISIBLE
        translateQuickBtn.text = if (canRetryInit) {
            AppI18n.t("ai.tx.btn_retry_init", "重新初始化離線翻譯模組")
        } else {
            AppI18n.t("ai.tx.btn_quick_base", "一鍵下載 繁中 ＋ 英文 基礎離線翻譯包 (~60 MB)")
        }
        val quickEnabled = (tx.modelsLoaded || canRetryInit) && !tx.isDownloading
        translateQuickBtn.isEnabled = quickEnabled
        translateQuickBtn.alpha = if (quickEnabled) 1.0f else 0.55f

        when {
            tx.activeLangCode != null -> {
                translateStatusDetail.text = AppI18n.tf(
                    "ai.tx.downloading_lang",
                    "正在下載離線翻譯語言包：{lang} (~30 MB)…",
                    "lang" to TranslateLanguageCatalog.localizedDisplayName(tx.activeLangCode),
                )
                translateStatusDetail.setTextColor(p.accentBg)
            }
            !tx.lastError.isNullOrEmpty() -> {
                translateStatusDetail.text = AppI18n.tf("ai.tx.op_failed", "操作失敗：{err}", "err" to tx.lastError)
                translateStatusDetail.setTextColor(p.warnText)
            }
            !tx.modelsLoaded -> {
                translateStatusDetail.text = AppI18n.t("ai.tx.checking", "正在檢查已下載的離線翻譯語言包…")
                translateStatusDetail.setTextColor(p.appTextSecondary)
            }
            tx.downloadedLangs.isEmpty() -> {
                translateStatusDetail.text = AppI18n.t("ai.tx.empty", "尚未下載任何離線翻譯語言包（點上方一鍵下載「繁中＋英文」即可開始體驗）。")
                translateStatusDetail.setTextColor(p.appTextSecondary)
            }
            else -> {
                val names = tx.downloadedLangs.joinToString("、") { TranslateLanguageCatalog.localizedShortName(it) }
                translateStatusDetail.text = AppI18n.tf(
                    "ai.tx.ready_langs",
                    "已就緒離線語言（{count} 種）：{names}",
                    "count" to tx.downloadedLangs.size,
                    "names" to names,
                )
                translateStatusDetail.setTextColor(p.candPrimaryText)
            }
        }

        if (lastRenderedTranslateState == tx && lastRenderedTranslatePalette == p) {
            return
        }
        lastRenderedTranslateState = tx
        lastRenderedTranslatePalette = p

        translateLangListContainer.removeAllViews()
        for (lang in TranslateLanguageCatalog.SUPPORTED) {
            val isReady = lang.code in tx.downloadedLangs
            val isBusy = tx.activeLangCode == lang.code
            val locLangName = TranslateLanguageCatalog.localizedDisplayName(lang.code)
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(7f), dp(2f), dp(7f))
            }
            val titleTv = TextView(activity).apply {
                text = if (isReady) {
                    AppI18n.tf("ai.tx.lang_row_ready", "{lang}  (~{mb} MB)  · 已下載", "lang" to locLangName, "mb" to lang.approxMb)
                } else {
                    AppI18n.tf("ai.tx.lang_row", "{lang}  (~{mb} MB)", "lang" to locLangName, "mb" to lang.approxMb)
                }
                setTextColor(p.appTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = if (isReady) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val canTap = tx.modelsLoaded && !tx.isDownloading
            val btn = TextView(activity).apply {
                text = when {
                    isBusy -> AppI18n.t("common.downloading", "下載中…")
                    isReady -> AppI18n.t("ai.tx.btn_del", "刪除檔案")
                    else -> AppI18n.t("common.download", "下載")
                }
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8f).toFloat()
                    setColor(
                        when {
                            isBusy -> p.fnKeyBg
                            isReady -> p.warnBg
                            else -> p.accentBg
                        },
                    )
                }
                setTextColor(
                    when {
                        isBusy -> p.appTextSecondary
                        isReady -> p.warnText
                        else -> p.accentText
                    },
                )
                isEnabled = canTap
                alpha = if (canTap || isBusy) 1.0f else 0.55f
                setOnClickListener {
                    if (isReady) {
                        SettingsFeedbackGuard.showDialog(activity) {
                            AlertDialog.Builder(activity)
                                .setTitle(AppI18n.t("ai.tx.del_title", "刪除離線翻譯語言包？"))
                                .setMessage(
                                    AppI18n.tf(
                                        "ai.tx.del_msg",
                                        "即將刪除「{lang}」（約 {mb} MB）。\n\n刪除後將釋放約 {mb} MB 儲存空間，但該語言將暫時無法進行離線翻譯，日後需要時可隨時重新下載。\n\n確定要刪除嗎？",
                                        "lang" to locLangName,
                                        "mb" to lang.approxMb,
                                    ),
                                )
                                .setPositiveButton(AppI18n.t("common.confirm_delete", "確定刪除")) { _, _ ->
                                    downloadCoordinator.deleteTranslateLanguage(lang.code)
                                }
                                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                                .create()
                        }
                    } else {
                        // Direct foreground start — no redundant POST_NOTIFICATIONS prompt
                        downloadCoordinator.startSingleTranslateDownload(lang.code)
                    }
                }
            }
            row.addView(titleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            translateLangListContainer.addView(row)
        }
    }

    private fun handleVoicePackAction(pack: VoiceModelDownloader.Pack) {
        val voiceState = downloadCoordinator.currentState.voice
        if (voiceState.isBusy || TinyAsrPackDownloader.isDownloading()) {
            SettingsFeedbackGuard.showToast(activity, AppI18n.t("voice.dl_busy_wait", "目前已有語音包正在下載中，請稍候或先取消"), Toast.LENGTH_SHORT)
            return
        }
        val locPackName = pack.localizedDisplayName()
        if (voiceState.isPackInstalled(pack)) {
            val sizeMb = (pack.totalBytes / (1024.0 * 1024.0)).toInt()
            SettingsFeedbackGuard.showDialog(activity) {
                AlertDialog.Builder(activity)
                    .setTitle(AppI18n.t("ai.voice.del_title", "刪除離線語音包檔案？"))
                    .setMessage(
                        AppI18n.tf(
                            "ai.voice.del_msg",
                            "即將刪除「{name}」（約 {mb} MB）。\n\n刪除後將釋放約 {mb} MB 儲存空間；若本機已無其他離線語音包，鍵盤將鎖定本機錄音直到重新下載（或自主切換至系統／Google 語音服務）。\n\n確定要刪除嗎？",
                            "name" to locPackName,
                            "mb" to sizeMb,
                        ),
                    )
                    .setPositiveButton(AppI18n.t("common.confirm_delete", "確定刪除")) { _, _ ->
                        val ok = downloadCoordinator.deleteVoicePack(pack)
                        val msg = if (ok) {
                            AppI18n.tf("ai.voice.del_ok", "已刪除 {name} 檔案", "name" to locPackName)
                        } else {
                            AppI18n.tf("ai.voice.del_fail", "刪除 {name} 失敗，請稍後重試", "name" to locPackName)
                        }
                        SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_SHORT)
                    }
                    .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                    .create()
            }
            return
        }
        if (onRequestVoiceDownload != null) {
            onRequestVoiceDownload.invoke(pack)
        } else {
            val sizeMb = String.format(Locale.US, "%.0f", pack.totalBytes / (1024.0 * 1024.0))
            SettingsFeedbackGuard.showDialog(activity) {
                AlertDialog.Builder(activity)
                    .setTitle(AppI18n.t("ai.voice.dl_dlg_title", "下載離線語音模型包？"))
                    .setMessage(
                        AppI18n.tf(
                            "ai.voice.dl_dlg_msg",
                            "即將下載：{name}（{tier} · 約 {mb} MB，{lic}）\n{adv}\n\n• 來源：HuggingFace k2-fsa / sherpa-onnx 官方開源庫\n• 驗證：HTTPS ＋ 強制 512-bit SHA-512 完整性雜湊校驗（建議於 Wi-Fi 環境）",
                            "name" to locPackName,
                            "tier" to pack.localizedTierLabel(),
                            "mb" to sizeMb,
                            "lic" to pack.localizedLicenseLabel(),
                            "adv" to pack.localizedAdvantage(),
                        ),
                    )
                    .setPositiveButton(AppI18n.t("ai.voice.dl_dlg_start", "開始下載")) { _, _ ->
                        downloadCoordinator.startVoiceDownload(
                            pack = pack,
                            selectOnComplete = true,
                            notifyBackgroundProgress = true,
                        )
                    }
                    .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                    .create()
            }
        }
    }

    private fun handleHandwritingPackAction() {
        val hw = downloadCoordinator.currentState.handwriting
        if (hw.inFlight) {
            SettingsFeedbackGuard.showToast(activity, AppI18n.t("ai.hw.toast_busy", "正在下載中，請稍候…"), Toast.LENGTH_SHORT)
            return
        }
        if (hw.modelDownloaded) {
            SettingsFeedbackGuard.showDialog(activity) {
                AlertDialog.Builder(activity)
                    .setTitle(AppI18n.t("ai.hw.del_title", "刪除離線手寫模型檔案？"))
                    .setMessage(
                        AppI18n.t(
                            "ai.hw.del_msg",
                            "即將刪除繁體中文離線草書手寫模型（zh-Hant-TW，約 18 MB）。\n\n刪除後將釋放約 18 MB 儲存空間，但鍵盤將暫時無法使用離線手寫與全螢幕手寫，日後需重新下載。\n\n確定要刪除嗎？",
                        ),
                    )
                    .setPositiveButton(AppI18n.t("common.confirm_delete", "確定刪除")) { _, _ ->
                        downloadCoordinator.deleteHandwritingModel()
                    }
                    .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                    .create()
            }
        } else {
            // Direct foreground start — no redundant POST_NOTIFICATIONS prompt
            SettingsFeedbackGuard.showToast(activity, AppI18n.t("ai.hw.toast_start", "開始下載繁體中文離線手寫模型 (~18 MB)…"), Toast.LENGTH_SHORT)
            downloadCoordinator.startHandwritingDownload()
        }
    }

    private fun addModelStatusRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        onClick: (() -> Unit)? = null,
    ): TextView {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(11f), 0, dp(11f))
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }
        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val tView = TextView(activity).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sView = TextView(activity).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, 0)
        }
        val pill = TextView(activity).apply {
            text = AppI18n.t("common.checking", "檢查中")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        themeAppliers.add { p ->
            tView.setTextColor(p.appTextPrimary)
            sView.setTextColor(p.appTextSecondary)
        }
        textCol.addView(tView)
        textCol.addView(sView)
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
        parent.addView(AdvancedSectionUi.makeHairline(activity, themeAppliers))
        return pill
    }

    private fun styleStatusPill(pill: TextView, ready: Boolean, readyText: String, pendingText: String) {
        val p = activePalette
        pill.text = if (ready) readyText else pendingText
        pill.setTextColor(if (ready) p.candPrimaryText else p.warnText)
        (pill.background as? GradientDrawable)?.setColor(if (ready) p.candPrimaryBg else p.warnBg)
    }
}
