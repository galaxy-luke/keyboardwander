package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.coreffi.NativeCrypto
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.EncryptedUserDb
import com.keyboardwander.ipc.KeyboardWanderBackupCodec
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

/**
 * Modular Settings section for:
 *  1. SQLCipher (AES-256) Encrypted UserDb status & Personal Shortcut Dictionary (grouped by language)
 *  2. Zero-Account .keyboardwanderbak Encrypted Backup & Restore (Argon2id + XChaCha20-Poly1305 via libsodium)
 *     using Android SAF (ACTION_CREATE_DOCUMENT / ACTION_OPEN_DOCUMENT) with FLAG_SECURE active.
 */
class EncryptedVaultSection(
    private val activity: Activity,
    private val ioExecutor: ExecutorService,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val paletteProvider: () -> ImeThemePalette,
    private val onRestoredCallback: () -> Unit,
    private val initialAutoLearnEnabled: Boolean = true,
    private val onMutatePrefs: (((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit)? = null,
) {
    companion object {
        const val REQ_EXPORT_BACKUP = 4101
        const val REQ_IMPORT_BACKUP = 4102
        const val REQ_IMPORT_EXTERNAL_DICT = 4103
    }

    private lateinit var statusBadgeTv: TextView
    private lateinit var shortcutListContainer: LinearLayout
    private lateinit var userPhraseSearchEt: EditText
    private lateinit var userPhraseListContainer: LinearLayout
    private lateinit var boostSearchEt: EditText
    private lateinit var boostCountSummaryTv: TextView
    private lateinit var boostListScroll: android.widget.ScrollView
    private lateinit var boostListContainer: LinearLayout
    private lateinit var backupStatusTv: TextView
    private lateinit var externalImportStatusTv: TextView
    private lateinit var autoLearnSwitch: KeyboardWanderToggleSwitch
    private var syncingAutoLearnSwitch = false
    @Volatile private var cachedDataTxtReadingsRef: java.lang.ref.SoftReference<Map<String, String>>? = null
    private val externalImportBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val groupChipViews = ArrayList<Pair<String, TextView>>()
    private val boostNsChipViews = ArrayList<Pair<String, TextView>>()
    private var selectedGroup: String = EncryptedUserDb.GROUP_ALL
    private var selectedBoostNs: String = "all"

    private fun extractPasswordUtf8Bytes(et: EditText): Pair<Int, ByteArray> {
        val editable = et.text ?: return 0 to ByteArray(0)
        val charLen = editable.length
        if (charLen == 0) return 0 to ByteArray(0)
        val chars = CharArray(charLen) { i -> editable[i] }
        editable.clear()
        val byteBuf = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(chars))
        return try {
            chars.fill('\u0000')
            val out = ByteArray(byteBuf.remaining())
            byteBuf.get(out)
            charLen to out
        } finally {
            if (byteBuf.hasArray()) {
                byteBuf.array().fill(0)
            }
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    private val strokePx: Float
        get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.85f, activity.resources.displayMetrics)

    fun buildInto(parent: LinearLayout) {
        // Section Header
        val icon = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(18f), paletteProvider().accentBg, strokePx)
        val titleTv = TextView(activity).apply {
            text = AppI18n.t("vault.title", "加密個人字典 ＆ 換機備份 (.keyboardwanderbak)")
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(8f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(22f), 0, dp(10f))
        }
        themeAppliers.add { p ->
            icon.setIconColor(p.accentBg)
            titleTv.setTextColor(p.appTextPrimary)
        }
        parent.addView(titleTv)

        // Vault Status Card
        val statusCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
            background = GradientDrawable().apply { cornerRadius = dp(13f).toFloat() }
        }
        statusBadgeTv = TextView(activity).apply {
            text = AppI18n.t("vault.loading", "SQLCipher AES-256 金庫載入中…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val vaultDesc = TextView(activity).apply {
            text = AppI18n.t(
                "vault.desc",
                "個人學習詞頻與快捷字典全程以 SQLCipher AES-256 加密存放於裝置憑證加密區 (CE)，金鑰由硬體 KeyStore (StrongBox/TEE) 保護，絕不產生明文快照，密碼與無痕欄自動凍結。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(5f), 0, 0)
        }
        statusCard.addView(statusBadgeTv)
        statusCard.addView(vaultDesc)
        themeAppliers.add { p ->
            statusBadgeTv.setTextColor(p.candPrimaryText)
            vaultDesc.setTextColor(p.appTextPrimary)
            (statusCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            statusCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            },
        )

        // Language Group Selector Pills
        val groupRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, dp(8f))
        }
        for ((code, _) in EncryptedUserDb.ALL_GROUPS) {
            val chip = TextView(activity).apply {
                text = EncryptedUserDb.localizedGroupLabel(code)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                setOnClickListener {
                    selectedGroup = code
                    styleGroupChips()
                    refresh()
                }
            }
            groupChipViews.add(code to chip)
            groupRow.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6f)
                },
            )
        }
        themeAppliers.add { styleGroupChips() }
        parent.addView(groupRow)

        // Add Personal Shortcut Row
        val inputCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val triggerEt = EditText(activity).apply {
            hint = AppI18n.t("vault.sc.trigger_hint", "快捷碼（例：addr、myid、tel）")
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        val expansionEt = EditText(activity).apply {
            hint = AppI18n.t("vault.sc.expansion_hint", "展開完整片語（例：台北市信義區市府路1號）")
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        val addBtn = TextView(activity).apply {
            text = AppI18n.t("vault.sc.btn_add", "新增至加密個人字典")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                val trig = triggerEt.text.toString().trim()
                val exp = expansionEt.text.toString().trim()
                if (trig.isEmpty() || exp.isEmpty()) {
                    SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.sc.toast_empty", "請填寫快捷碼與展開片語"), Toast.LENGTH_SHORT)
                    return@setOnClickListener
                }
                ioExecutor.execute {
                    val ok = EncryptedUserDb.upsertShortcut(activity, selectedGroup, trig, exp)
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        if (ok) {
                            triggerEt.setText("")
                            expansionEt.setText("")
                            refresh()
                            SettingsFeedbackGuard.showToast(activity, AppI18n.tf("vault.sc.toast_added", "已加密寫入：{trig} → {exp}", "trig" to trig, "exp" to exp), Toast.LENGTH_SHORT)
                        } else {
                            val err = EncryptedUserDb.lastError()
                            val msg = if (err != null) {
                                AppI18n.tf("vault.err.write_detail", "寫入失敗：{err}", "err" to err)
                            } else {
                                AppI18n.t("vault.err.write_locked", "寫入失敗（請確認裝置已解鎖）")
                            }
                            SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                        }
                    }
                }
            }
        }
        inputCard.addView(
            triggerEt,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )
        inputCard.addView(
            expansionEt,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )
        inputCard.addView(addBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        themeAppliers.add { p ->
            (inputCard.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            for (et in listOf(triggerEt, expansionEt)) {
                et.setTextColor(p.appTextPrimary)
                et.setHintTextColor(p.appTextSecondary)
                (et.background as? GradientDrawable)?.apply {
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
            addBtn.setTextColor(p.accentText)
            (addBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        }
        parent.addView(
            inputCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Personal Shortcuts List Container
        shortcutListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (shortcutListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            shortcutListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Personal User Phrases (participate directly in McBopomofo full-sentence decoding)
        val phraseTitleTv = TextView(activity).apply {
            text = AppI18n.t("vault.phrase.title", "個人自造詞庫（參與整句自動選字 · 上限 10,000 筆）")
            tag = "個人自造詞庫"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(6f))
        }
        themeAppliers.add { p -> phraseTitleTv.setTextColor(p.appTextPrimary) }
        parent.addView(phraseTitleTv)

        // Auto-Learn Dictionary & Voice Correction toggle card (SQLCipher CE only)
        val autoLearnCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val autoLearnHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
        }
        val autoLearnTitleTv = TextView(activity).apply {
            text = AppI18n.t("vault.autolearn.title", "自動收錄常用詞與語音糾錯")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        autoLearnSwitch = KeyboardWanderToggleSwitch(activity).apply {
            isChecked = initialAutoLearnEnabled
            setOnCheckedChangeListener { _, checked ->
                if (syncingAutoLearnSwitch) return@setOnCheckedChangeListener
                val mutator = onMutatePrefs
                if (mutator != null) {
                    mutator { cur -> cur.copy(autoLearnDictEnabled = checked) }
                } else {
                    val appCtx = activity.applicationContext
                    ioExecutor.execute {
                        KeyboardWanderPrefs.updateAtomic(appCtx) { cur ->
                            cur.copy(autoLearnDictEnabled = checked)
                        }
                    }
                }
            }
        }
        autoLearnHeader.setOnClickListener { autoLearnSwitch.toggle() }
        autoLearnHeader.addView(
            autoLearnTitleTv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        autoLearnHeader.addView(
            autoLearnSwitch,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(10f) },
        )
        val autoLearnDescTv = TextView(activity).apply {
            text = AppI18n.t(
                "vault.autolearn.desc",
                "打字重複輸入滿 3 次自動收錄至「自動」詞庫；語音上屏後 12 秒內退格改打並重複 2 次自動學會糾錯規則（可於「離線 AI 模型 → 語音口說標點與自訂關聯」管理）。全程僅存於本機 SQLCipher 加密庫（密碼／裝甲／隱身態一律凍結）。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, dp(6f))
        }
        val clearAutoBtn = makeActionButton(AppI18n.t("vault.autolearn.btn_clear", "清除自動收錄詞"), accent = false) {
            ioExecutor.execute {
                val deleted = EncryptedUserDb.clearAutoUserPhrases(activity)
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    refresh()
                    SettingsFeedbackGuard.showToast(
                        activity,
                        if (deleted > 0) {
                            AppI18n.tf("vault.autolearn.cleared", "已清除 {count} 筆自動收錄詞", "count" to deleted)
                        } else {
                            AppI18n.t("vault.autolearn.none", "目前沒有自動收錄詞")
                        },
                    )
                }
            }
        }
        autoLearnCard.addView(autoLearnHeader)
        autoLearnCard.addView(autoLearnDescTv)
        autoLearnCard.addView(
            clearAutoBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        themeAppliers.add { p ->
            (autoLearnCard.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            autoLearnTitleTv.setTextColor(p.appTextPrimary)
            autoLearnDescTv.setTextColor(p.appTextSecondary)
            autoLearnSwitch.applyTheme(p)
            clearAutoBtn.setTextColor(p.appTextPrimary)
            (clearAutoBtn.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            autoLearnCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        val phraseInputCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val phraseWordEt = EditText(activity).apply {
            hint = AppI18n.t("vault.phrase.word_hint", "詞彙（例：鍵盤漫遊）")
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        val phraseReadingEt = EditText(activity).apply {
            hint = AppI18n.t("vault.phrase.reading_hint", "注音（空白或 - 分隔，可留空自動補音）")
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        val addPhraseBtn = makeActionButton(AppI18n.t("vault.phrase.btn_add", "加入整句個人詞庫"), accent = true) {
            val rawWord = phraseWordEt.text.toString().trim()
            val rawRead = phraseReadingEt.text.toString().trim()
            if (rawWord.isEmpty()) {
                SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.phrase.toast_empty", "請填寫詞彙"), Toast.LENGTH_SHORT)
                return@makeActionButton
            }
            ioExecutor.execute {
                val resolvedReading = if (rawRead.isEmpty()) {
                    val map = loadDataTxtReadings()
                    ExternalDictImporter.inferAutoReading(rawWord) { map[it].orEmpty() }
                } else {
                    ExternalDictImporter.normalizeBopomofoReading(rawRead)
                }
                if (resolvedReading.isNullOrEmpty()) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            SettingsFeedbackGuard.showToast(
                                activity,
                                AppI18n.t("vault.phrase.toast_bad_reading", "注音格式無效或無法自動補音，請手動填寫正確台灣注音。"),
                                Toast.LENGTH_LONG,
                            )
                        }
                    }
                    return@execute
                }
                val ok = EncryptedUserDb.upsertUserPhrase(
                    context = activity,
                    rawPhrase = rawWord,
                    rawReading = resolvedReading,
                    weight = 100,
                    source = EncryptedUserDb.SOURCE_MANUAL,
                )
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (ok) {
                        phraseWordEt.setText("")
                        phraseReadingEt.setText("")
                        refresh()
                        SettingsFeedbackGuard.showToast(
                            activity,
                            AppI18n.tf("vault.phrase.toast_added", "已加入：{word} ({reading})", "word" to rawWord, "reading" to resolvedReading),
                        )
                    } else {
                        SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.phrase.toast_write_fail", "寫入失敗（請確認詞彙不含空白且裝置已解鎖）"), Toast.LENGTH_LONG)
                    }
                }
            }
        }
        phraseInputCard.addView(
            phraseWordEt,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )
        phraseInputCard.addView(
            phraseReadingEt,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )
        phraseInputCard.addView(addPhraseBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        themeAppliers.add { p ->
            (phraseInputCard.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            for (et in listOf(phraseWordEt, phraseReadingEt)) {
                et.setTextColor(p.appTextPrimary)
                et.setHintTextColor(p.appTextSecondary)
                (et.background as? GradientDrawable)?.apply {
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
        }
        parent.addView(
            phraseInputCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )

        val phraseSearchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6f))
        }
        userPhraseSearchEt = EditText(activity).apply {
            hint = AppI18n.t("vault.phrase.search_hint", "搜尋個人自造詞或注音（留空顯示前 30 筆）")
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        themeAppliers.add { p ->
            userPhraseSearchEt.setTextColor(p.appTextPrimary)
            userPhraseSearchEt.setHintTextColor(p.appTextSecondary)
            (userPhraseSearchEt.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        val phraseSearchBtn = makeActionButton(AppI18n.t("common.search", "查詢"), accent = false) {
            refreshUserPhraseInspector()
        }
        phraseSearchRow.addView(
            userPhraseSearchEt,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        phraseSearchRow.addView(
            phraseSearchBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        parent.addView(phraseSearchRow)

        userPhraseListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (userPhraseListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            userPhraseListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // External Plain-Text Dictionary Import (strictly separate from encrypted .keyboardwanderbak restore)
        val externalCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val externalTitleTv = TextView(activity).apply {
            text = AppI18n.t("vault.ext.title", "匯入外部個人詞庫（純文字自動偵測）")
            tag = "匯入外部個人詞庫"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        externalImportStatusTv = TextView(activity).apply {
            text = AppI18n.t(
                "vault.ext.desc",
                "免密碼、與加密換機備份分流。僅在記憶體內解析公開純文字格式（kw-dict-v1 CSV/TSV/JSON、新酷音/自然 CSV、小麥/微軟 TXT、Rime YAML/userdb、Gboard ZIP、Apple plist），匯入後立即加密存入 SQLCipher，絕不讀取 SQLite 或閉源二進位檔。",
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, dp(8f))
        }
        val externalImportBtn = makeActionButton(AppI18n.t("vault.ext.btn_import", "選擇外部詞庫檔匯入（自動偵測）"), accent = true) {
            launchExternalDictSafPicker()
        }
        val externalActionsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, 0)
        }
        val specBtn = makeActionButton(AppI18n.t("vault.ext.btn_spec", "檢視 CSV / JSON 規範"), accent = false) {
            showExternalFormatSpecDialog()
        }
        val clearExtBtn = makeActionButton(AppI18n.t("vault.ext.btn_clear", "清除外部匯入詞"), accent = false) {
            confirmClearExternalPhrases()
        }
        externalActionsRow.addView(
            specBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        externalActionsRow.addView(
            clearExtBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        externalCard.addView(externalTitleTv)
        externalCard.addView(externalImportStatusTv)
        externalCard.addView(externalImportBtn)
        externalCard.addView(externalActionsRow)
        themeAppliers.add { p ->
            externalTitleTv.setTextColor(p.candPrimaryText)
            externalImportStatusTv.setTextColor(p.appTextPrimary)
            (externalCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            externalCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Learned Words Inspector (top 300 inline preview + independent horizontal 20/page viewer)
        val boostHeaderRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(6f))
        }
        val boostTitleTv = TextView(activity).apply {
            text = AppI18n.t("vault.boost.title", "已學詞彙檢視（前 300 筆 · 單筆忘記）")
            tag = "已學詞彙檢視"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val viewAllBoostsBtn = TextView(activity).apply {
            text = AppI18n.t("vault.boost.btn_view_all", "檢視全部 ▸")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                val intent = Intent(activity, LearnedVocabActivity::class.java).apply {
                    putExtra(LearnedVocabActivity.EXTRA_NS_FILTER, selectedBoostNs)
                    putExtra(
                        LearnedVocabActivity.EXTRA_SEARCH_QUERY,
                        if (::boostSearchEt.isInitialized) boostSearchEt.text.toString().trim() else "",
                    )
                }
                activity.startActivity(intent)
            }
        }
        themeAppliers.add { p ->
            boostTitleTv.setTextColor(p.appTextPrimary)
            viewAllBoostsBtn.setTextColor(p.accentText)
            (viewAllBoostsBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        }
        boostHeaderRow.addView(boostTitleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        boostHeaderRow.addView(viewAllBoostsBtn)
        parent.addView(boostHeaderRow)

        val boostNsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6f))
        }
        for ((code, label) in listOf(
            "all" to AppI18n.t("vault.ns.all", "全部"),
            "zh" to AppI18n.t("vault.ns.zh", "注音"),
            "ctx" to AppI18n.t("vault.ns.ctx", "習慣聯想"),
            "py" to AppI18n.t("vault.ns.py", "拼音"),
        )) {
            val chip = TextView(activity).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8f), dp(5f), dp(8f), dp(5f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                setOnClickListener {
                    selectedBoostNs = code
                    styleBoostNsChips()
                    refreshBoostInspector()
                }
            }
            boostNsChipViews.add(code to chip)
            boostNsRow.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6f)
                },
            )
        }
        themeAppliers.add { styleBoostNsChips() }
        parent.addView(boostNsRow)

        val boostSearchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6f))
        }
        boostSearchEt = EditText(activity).apply {
            hint = AppI18n.t("vault.boost.search_hint", "搜尋已學字詞或讀音（可留空顯示前 300 筆）")
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        themeAppliers.add { p ->
            boostSearchEt.setTextColor(p.appTextPrimary)
            boostSearchEt.setHintTextColor(p.appTextSecondary)
            (boostSearchEt.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        val searchBtn = makeActionButton(AppI18n.t("common.search", "查詢"), accent = false) {
            refreshBoostInspector()
        }
        boostSearchRow.addView(
            boostSearchEt,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        boostSearchRow.addView(
            searchBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        parent.addView(boostSearchRow)

        boostCountSummaryTv = TextView(activity).apply {
            text = AppI18n.t("vault.boost.loading", "載入已學詞彙中…")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2f), 0, dp(2f), dp(4f))
        }
        themeAppliers.add { p -> boostCountSummaryTv.setTextColor(p.appTextSecondary) }
        parent.addView(boostCountSummaryTv)

        boostListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }
        boostListScroll = object : android.widget.ScrollView(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = dp(320f)
                val constrained = View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, constrained)
            }

            override fun onTouchEvent(ev: android.view.MotionEvent?): Boolean {
                if (ev != null && (canScrollVertically(1) || canScrollVertically(-1))) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            isVerticalScrollBarEnabled = true
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            addView(
                boostListContainer,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        themeAppliers.add { p ->
            (boostListScroll.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            boostListScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Clear Learned Frequencies Button
        parent.addView(makeActionButton(AppI18n.t("vault.boost.btn_clear_all", "清除所有自動學習詞頻（保留個人字典）"), accent = false) {
            SettingsFeedbackGuard.showDialog(activity) {
                AlertDialog.Builder(activity)
                    .setTitle(AppI18n.t("vault.boost.clear_dlg_title", "清除自動學習詞頻？"))
                    .setMessage(AppI18n.t("vault.boost.clear_dlg_msg", "將清除所有已記憶的選字偏好（不會刪除上方手動新增的快捷字典）。"))
                    .setPositiveButton(AppI18n.t("vault.boost.clear_dlg_ok", "確定清除")) { _, _ ->
                        ioExecutor.execute {
                            EncryptedUserDb.clearBoosts(activity)
                            activity.runOnUiThread {
                                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                refresh()
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    AppI18n.t("vault.boost.toast_cleared", "已清除自動學習詞頻"),
                                )
                            }
                        }
                    }
                    .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                    .create()
            }
        })

        // Zero-Account .keyboardwanderbak Backup / Restore Card
        backupStatusTv = TextView(activity).apply {
            text = AppI18n.t(
                "vault.backup.desc",
                "零帳號換機備份：採 libsodium Argon2id + XChaCha20-Poly1305 端對端加密，可匯出至檔案管理員或雲端硬碟自行保管，絕不索取 Google 帳號權限。",
            )
            tag = "零帳號換機備份"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(8f), 0, dp(8f))
        }
        themeAppliers.add { p -> backupStatusTv.setTextColor(p.appTextSecondary) }
        parent.addView(backupStatusTv)

        val backupRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val exportBtn = makeActionButton(AppI18n.t("vault.backup.btn_export", "匯出加密備份 (.keyboardwanderbak)"), accent = true) {
            launchExportSafPicker()
        }
        val importBtn = makeActionButton(AppI18n.t("vault.backup.btn_import", "匯入還原備份"), accent = false) {
            launchImportSafPicker()
        }
        backupRow.addView(
            exportBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        backupRow.addView(
            importBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        parent.addView(
            backupRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )
    }

    private fun makeActionButton(label: String, accent: Boolean, onClick: () -> Unit): TextView {
        val btn = TextView(activity).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            setOnClickListener { onClick() }
        }
        themeAppliers.add { p ->
            btn.setTextColor(if (accent) p.accentText else p.appTextPrimary)
            (btn.background as? GradientDrawable)?.apply {
                setColor(if (accent) p.accentBg else p.appSurface)
                setStroke(if (accent) 0 else dp(1f), p.appBorder)
            }
        }
        return btn
    }

    private fun styleGroupChips() {
        val p = paletteProvider()
        for ((code, chip) in groupChipViews) {
            val active = code == selectedGroup
            chip.setTextColor(if (active) p.accentText else p.appTextSecondary)
            (chip.background as? GradientDrawable)?.apply {
                setColor(if (active) p.accentBg else p.appSurface)
                setStroke(if (active) 0 else dp(1f), p.appBorder)
            }
        }
    }

    private fun styleBoostNsChips() {
        val p = paletteProvider()
        for ((code, chip) in boostNsChipViews) {
            val active = code == selectedBoostNs
            chip.setTextColor(if (active) p.accentText else p.appTextSecondary)
            (chip.background as? GradientDrawable)?.apply {
                setColor(if (active) p.accentBg else p.appSurface)
                setStroke(if (active) 0 else dp(1f), p.appBorder)
            }
        }
    }

    private fun refreshBoostInspector() {
        if (!::boostListContainer.isInitialized) return
        val query = if (::boostSearchEt.isInitialized) boostSearchEt.text.toString() else ""
        val nsFilter = if (selectedBoostNs == "all") null else selectedBoostNs
        ioExecutor.execute {
            val totalCount = EncryptedUserDb.countBoosts(
                context = activity,
                nsFilter = nsFilter,
                searchQuery = query,
            )
            val entries = EncryptedUserDb.queryBoosts(
                context = activity,
                nsFilter = nsFilter,
                searchQuery = query,
                limit = 300,
                offset = 0,
            )
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (::boostCountSummaryTv.isInitialized) {
                    boostCountSummaryTv.text = when {
                        totalCount == 0 -> AppI18n.t("vault.boost.empty", "目前無符合條件的自動學習紀錄。")
                        totalCount > entries.size ->
                            AppI18n.tf(
                                "vault.boost.summary_partial",
                                "顯示前 {shown} 筆（共 {total} 筆；點右上「檢視全部 ▸」以每頁 20 筆左右滑動瀏覽全部）",
                                "shown" to entries.size,
                                "total" to totalCount,
                            )
                        else ->
                            AppI18n.tf(
                                "vault.boost.summary_all",
                                "共 {total} 筆（點右上「檢視全部 ▸」可採每頁 20 筆左右滑動檢視）",
                                "total" to totalCount,
                            )
                    }
                }
                renderBoostList(entries)
            }
        }
    }

    private fun renderBoostList(items: List<EncryptedUserDb.BoostEntry>) {
        if (!::boostListContainer.isInitialized) return
        boostListContainer.removeAllViews()
        val p = paletteProvider()
        if (items.isEmpty()) {
            boostListContainer.addView(
                TextView(activity).apply {
                    text = AppI18n.t("vault.boost.empty", "目前無符合條件的自動學習紀錄。")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                },
            )
            return
        }
        val nsLabel = mapOf(
            "zh" to AppI18n.t("vault.ns.zh", "注音"),
            "zh_syl" to AppI18n.t("vault.ns.zh_syl", "單字"),
            "zh_ctx" to AppI18n.t("vault.ns.zh_ctx", "連字"),
            "py" to AppI18n.t("vault.ns.py", "拼音"),
            "ctx1" to AppI18n.t("vault.ns.ctx1", "聯想1"),
            "ctx2" to AppI18n.t("vault.ns.ctx2", "聯想2"),
        )
        for (item in items) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5f), 0, dp(5f))
            }
            val pill = TextView(activity).apply {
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
            val tv = TextView(activity).apply {
                text = AppI18n.tf("vault.boost.item_row", "{phrase}（{count} 次）  ·  {key}", "phrase" to item.phrase, "count" to item.count, "key" to displayKey)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(p.appTextPrimary)
                setPadding(dp(8f), 0, dp(8f), 0)
            }
            val forgetBtn = TextView(activity).apply {
                text = AppI18n.t("vault.boost.btn_forget", "忘記")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextSecondary)
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                setOnClickListener {
                    ioExecutor.execute {
                        val removed = EncryptedUserDb.deleteBoost(activity, item.ns, item.key, item.phrase)
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (removed) {
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    AppI18n.tf("vault.boost.toast_forgot", "已忘記：{phrase}", "phrase" to item.phrase),
                                )
                            }
                            refresh()
                        }
                    }
                }
            }
            row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(forgetBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            boostListContainer.addView(row)
        }
    }

    private fun loadDataTxtReadings(): Map<String, String> {
        cachedDataTxtReadingsRef?.get()?.let { return it }
        val loaded = runCatching {
            activity.assets.open("dicts/data.txt").use { input ->
                ExternalDictImporter.loadCharReadingMapFromDataTxt(input)
            }
        }.getOrDefault(emptyMap())
        if (loaded.isNotEmpty()) {
            cachedDataTxtReadingsRef = java.lang.ref.SoftReference(loaded)
        }
        return loaded
    }

    private fun refreshUserPhraseInspector() {
        if (!::userPhraseListContainer.isInitialized) return
        val query = if (::userPhraseSearchEt.isInitialized) userPhraseSearchEt.text.toString() else ""
        ioExecutor.execute {
            val entries = EncryptedUserDb.queryUserPhrases(
                context = activity,
                searchQuery = query,
                limit = 30,
            )
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                renderUserPhraseList(entries)
            }
        }
    }

    private fun renderUserPhraseList(items: List<EncryptedUserDb.UserPhraseEntry>) {
        if (!::userPhraseListContainer.isInitialized) return
        userPhraseListContainer.removeAllViews()
        val p = paletteProvider()
        if (items.isEmpty()) {
            userPhraseListContainer.addView(
                TextView(activity).apply {
                    text = AppI18n.t("vault.phrase.empty", "目前無符合條件的個人自造詞（新增或匯入後，將直接參與整句自動選字）。")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                },
            )
            return
        }
        for (item in items) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5f), 0, dp(5f))
            }
            val pill = TextView(activity).apply {
                text = when (item.source) {
                    EncryptedUserDb.SOURCE_EXTERNAL -> AppI18n.t("vault.src.external", "外部")
                    EncryptedUserDb.SOURCE_AUTO -> AppI18n.t("vault.src.auto", "自動")
                    else -> AppI18n.t("vault.src.manual", "手動")
                }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.candPrimaryText)
                setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                background = GradientDrawable().apply {
                    setColor(p.candPrimaryBg)
                    cornerRadius = dp(6f).toFloat()
                }
            }
            val tv = TextView(activity).apply {
                text = "${item.phrase}  ·  ${item.reading}（${item.weight}）"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(p.appTextPrimary)
                setPadding(dp(8f), 0, dp(8f), 0)
            }
            val delBtn = TextView(activity).apply {
                text = AppI18n.t("common.delete", "刪除")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextSecondary)
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                setOnClickListener {
                    ioExecutor.execute {
                        val removed = EncryptedUserDb.deleteUserPhrase(activity, item.phrase, item.reading)
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (removed) {
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    AppI18n.tf("vault.phrase.toast_deleted", "已刪除：{phrase}", "phrase" to item.phrase),
                                )
                            }
                            refresh()
                        }
                    }
                }
            }
            row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            userPhraseListContainer.addView(row)
        }
    }

    fun refresh() {
        if (!::statusBadgeTv.isInitialized) return
        ioExecutor.execute {
            val groupFilter = if (selectedGroup == EncryptedUserDb.GROUP_ALL) null else selectedGroup
            val (status, rawList) = EncryptedUserDb.loadVaultSnapshot(activity, groupFilter = groupFilter)
            val list = if (selectedGroup == EncryptedUserDb.GROUP_ALL) {
                rawList.filter { it.group != EncryptedUserDb.GROUP_VOICE_PUNCT }
            } else {
                rawList
            }
            val autoLearnOn = KeyboardWanderPrefs.load(activity).autoLearnDictEnabled
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (::autoLearnSwitch.isInitialized && autoLearnSwitch.isChecked != autoLearnOn) {
                    syncingAutoLearnSwitch = true
                    autoLearnSwitch.isChecked = autoLearnOn
                    syncingAutoLearnSwitch = false
                }
                statusBadgeTv.text = when {
                    status.mounted ->
                        AppI18n.tf(
                            "vault.status.mounted",
                            "SQLCipher AES-256 · {tier} 已掛載 · 個人詞庫 {phrases} 筆 · 學習詞頻 {boosts} 筆 · 快捷片語 {shortcuts} 筆",
                            "tier" to status.hardwareTier,
                            "phrases" to status.userPhraseCount,
                            "boosts" to status.boostCount,
                            "shortcuts" to status.shortcutCount,
                        )
                    status.errorDetail != null ->
                        AppI18n.tf("vault.status.error", "金庫初始化異常：{err}", "err" to status.errorDetail.orEmpty())
                    else ->
                        AppI18n.t("vault.status.locked", "裝置鎖定中（離線裝甲唯讀態）")
                }
                renderShortcutList(list)
                refreshUserPhraseInspector()
                refreshBoostInspector()
            }
        }
    }

    private fun renderShortcutList(items: List<EncryptedUserDb.ShortcutEntry>) {
        if (!::shortcutListContainer.isInitialized) return
        shortcutListContainer.removeAllViews()
        val p = paletteProvider()
        if (items.isEmpty()) {
            shortcutListContainer.addView(
                TextView(activity).apply {
                    text = AppI18n.t("vault.sc.empty", "此分類尚無個人快捷片語（新增後，打字輸入快捷碼即自動出現在候選列首位）")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                },
            )
            return
        }
        for (sc in items.take(25)) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6f), 0, dp(6f))
            }
            val groupPill = TextView(activity).apply {
                text = EncryptedUserDb.localizedGroupLabel(sc.group)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.candPrimaryText)
                setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
                background = GradientDrawable().apply {
                    setColor(p.candPrimaryBg)
                    cornerRadius = dp(6f).toFloat()
                }
            }
            val bodyTv = TextView(activity).apply {
                text = "${sc.trigger}  →  ${sc.expansion}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(p.appTextPrimary)
                setPadding(dp(8f), 0, dp(8f), 0)
            }
            val delBtn = TextView(activity).apply {
                text = AppI18n.t("common.delete", "刪除")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextSecondary)
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                setOnClickListener {
                    ioExecutor.execute {
                        EncryptedUserDb.deleteShortcut(activity, sc.group, sc.trigger)
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            refresh()
                        }
                    }
                }
            }
            row.addView(groupPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(bodyTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            shortcutListContainer.addView(row)
        }
    }

    private fun launchExportSafPicker() {
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "Keyboard-Wander_Backup_$stamp.keyboardwanderbak")
        }
        runCatching {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQ_EXPORT_BACKUP)
        }.onFailure {
            SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.err.no_picker", "無法開啟系統檔案選擇器"))
        }
    }

    private fun promptExportPasswordAndWrite(uri: Uri) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(4f))
        }
        val pw1 = EditText(activity).apply {
            hint = AppI18n.t("vault.backup.pw1_hint", "設定備份加密密碼（至少 8 碼）")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        val pw2 = EditText(activity).apply {
            hint = AppI18n.t("vault.backup.pw2_hint", "再次輸入確認密碼")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        box.addView(pw1)
        box.addView(pw2)

        var exportStarted = false
        SettingsFeedbackGuard.showDialog(activity, onDismiss = {
            pw1.text?.clear()
            pw2.text?.clear()
            if (!exportStarted) {
                ioExecutor.execute {
                    runCatching {
                        android.provider.DocumentsContract.deleteDocument(activity.contentResolver, uri)
                    }
                }
            }
        }) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("vault.backup.export_title", "匯出 .keyboardwanderbak 加密備份"))
                .setMessage(AppI18n.t("vault.backup.export_msg", "密碼不會儲存在任何伺服器；若忘記密碼將無法解密還原。"))
                .setView(box)
                .setPositiveButton(AppI18n.t("vault.backup.btn_export", "匯出加密備份 (.keyboardwanderbak)")) { _, _ ->
                    val (len1, p1Bytes) = extractPasswordUtf8Bytes(pw1)
                    val (_, p2Bytes) = extractPasswordUtf8Bytes(pw2)
                    val matches = p1Bytes.contentEquals(p2Bytes)
                    p2Bytes.fill(0)
                    if (len1 < 8) {
                        p1Bytes.fill(0)
                        SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.backup.toast_pw_short", "備份密碼至少需要 8 個字元"))
                        return@setPositiveButton
                    }
                    if (!matches) {
                        p1Bytes.fill(0)
                        SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.backup.toast_pw_mismatch", "兩次輸入的密碼不一致"))
                        return@setPositiveButton
                    }
                    exportStarted = true
                    performEncryptedExport(uri, p1Bytes)
                }
                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                .create()
        }
    }

    private fun launchImportSafPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQ_IMPORT_BACKUP)
        }.onFailure {
            SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.err.no_picker", "無法開啟系統檔案選擇器"), Toast.LENGTH_SHORT)
        }
    }

    private fun launchExternalDictSafPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQ_IMPORT_EXTERNAL_DICT)
        }.onFailure {
            SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.err.no_picker", "無法開啟系統檔案選擇器"), Toast.LENGTH_SHORT)
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        return runCatching {
            activity.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    private fun setExternalImportStatus(msg: String) {
        if (::externalImportStatusTv.isInitialized) {
            externalImportStatusTv.text = msg
        }
    }

    private fun parseAndPreviewExternalDict(uri: Uri) {
        if (!externalImportBusy.compareAndSet(false, true)) {
            SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.ext.toast_busy", "正在處理外部詞庫匯入中，請稍候…"))
            return
        }
        setExternalImportStatus(AppI18n.t("vault.ext.status_parsing", "正在記憶體內偵測格式並驗證詞條…"))
        ioExecutor.execute {
            val result = runCatching {
                val fileName = resolveDisplayName(uri)
                val bytes = activity.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > ExternalDictImporter.MAX_FILE_BYTES) {
                            throw IllegalStateException(AppI18n.t("vault.ext.err_size", "檔案超過安全大小上限 (5 MB)"))
                        }
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: throw IllegalStateException(AppI18n.t("overlay.err.read_failed", "無法讀取選取檔案"))
                val readingMap = loadDataTxtReadings()
                ExternalDictImporter.parseBytes(
                    bytes = bytes,
                    fileName = fileName,
                    readingLookup = { ch -> readingMap[ch].orEmpty() },
                )
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) {
                    externalImportBusy.set(false)
                    return@runOnUiThread
                }
                result.onFailure { e ->
                    externalImportBusy.set(false)
                    val msg = AppI18n.tf("overlay.err.import_failed", "匯入失敗：{msg}", "msg" to (e.message ?: e.javaClass.simpleName))
                    setExternalImportStatus(msg)
                    SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                }.onSuccess { parsed ->
                    when (parsed) {
                        is ExternalDictImporter.ParseResult.Failure -> {
                            externalImportBusy.set(false)
                            setExternalImportStatus(AppI18n.tf("vault.ext.status_rejected", "已拒收：{reason}", "reason" to parsed.reason))
                            SettingsFeedbackGuard.showToast(activity, parsed.reason, Toast.LENGTH_LONG)
                        }
                        is ExternalDictImporter.ParseResult.Success -> {
                            showExternalImportConfirmDialog(parsed.preview)
                        }
                    }
                }
            }
        }
    }

    private fun showExternalImportConfirmDialog(preview: ExternalDictImporter.ImportPreview) {
        val summary = buildString {
            append(
                AppI18n.tf(
                    "vault.ext.prev_format",
                    "偵測格式：{fmt}",
                    "fmt" to ExternalDictImporter.localizedFormatName(preview.detectedFormat),
                ),
            ).append('\n')
            append(AppI18n.tf("vault.ext.prev_phrases", "有效自造詞：{count} 筆", "count" to preview.phrases.size)).append('\n')
            append(AppI18n.tf("vault.ext.prev_shortcuts", "有效快捷片語：{count} 筆", "count" to preview.shortcuts.size)).append('\n')
            if (preview.skippedCount > 0) {
                append(AppI18n.tf("vault.ext.prev_skipped", "已略過：{count} 筆", "count" to preview.skippedCount)).append('\n')
            }
            for (w in preview.warnings) {
                append("• ").append(w).append('\n')
            }
            append('\n').append(AppI18n.t("vault.ext.prev_sample_hdr", "前 5 筆預覽：")).append('\n')
            var shown = 0
            for (p in preview.phrases) {
                if (shown >= 5) break
                append("  ")
                    .append(AppI18n.tf("vault.ext.prev_word_tag", "詞 {word}", "word" to p.phrase))
                    .append(" → ").append(p.reading)
                    .append(" (").append(p.weight).append(")\n")
                shown++
            }
            for (s in preview.shortcuts) {
                if (shown >= 5) break
                append("  ")
                    .append(AppI18n.tf("vault.ext.prev_sc_tag", "捷徑 {trig}", "trig" to s.trigger))
                    .append(" → ").append(s.expansion).append('\n')
                shown++
            }
        }.trimEnd()

        var committed = false
        fun commit(replaceExternal: Boolean) {
            committed = true
            setExternalImportStatus(AppI18n.t("vault.ext.status_saving", "正在加密寫入 SQLCipher 個人詞庫…"))
            ioExecutor.execute {
                val counts = try {
                    EncryptedUserDb.importExternalBatch(
                        context = activity,
                        phrases = preview.phrases,
                        shortcuts = preview.shortcuts,
                        replaceExternalPhrases = replaceExternal,
                    )
                } finally {
                    externalImportBusy.set(false)
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (counts == null) {
                        val msg = AppI18n.t("vault.err.write_locked", "寫入失敗（請確認裝置已解鎖）")
                        setExternalImportStatus(msg)
                        SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                    } else {
                        val modeLabel = if (replaceExternal) {
                            AppI18n.t("vault.ext.mode_replace", "覆蓋舊外部詞")
                        } else {
                            AppI18n.t("vault.ext.mode_merge", "合併匯入")
                        }
                        val msg = AppI18n.tf(
                            "vault.ext.status_done",
                            "{mode} 完成：自造詞 {phrases} 筆 · 快捷片語 {shortcuts} 筆（將於下次喚出鍵盤自動生效）",
                            "mode" to modeLabel,
                            "phrases" to counts.first,
                            "shortcuts" to counts.second,
                        )
                        setExternalImportStatus(msg)
                        SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                        refresh()
                    }
                }
            }
        }

        val dialog = SettingsFeedbackGuard.showDialog(
            activity = activity,
            onDismiss = {
                if (!committed) {
                    externalImportBusy.set(false)
                    setExternalImportStatus(AppI18n.t("vault.ext.status_cancelled", "已取消匯入（未修改現有詞庫）。"))
                }
            },
        ) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("vault.ext.dlg_title", "確認匯入外部詞庫"))
                .setMessage(summary)
                .setPositiveButton(AppI18n.t("vault.ext.mode_merge", "合併匯入")) { _, _ -> commit(replaceExternal = false) }
                .setNeutralButton(AppI18n.t("vault.ext.mode_replace", "覆蓋舊外部詞")) { _, _ -> commit(replaceExternal = true) }
                .setNegativeButton(AppI18n.t("common.cancel", "取消")) { _, _ ->
                    setExternalImportStatus(AppI18n.t("vault.ext.status_cancelled", "已取消匯入（未修改現有詞庫）。"))
                }
                .create()
        }
        if (dialog == null) {
            externalImportBusy.set(false)
        }
    }

    private fun showExternalFormatSpecDialog() {
        val body = buildString {
            append(
                AppI18n.t(
                    "vault.ext.spec_body",
                    "建議使用 UTF-8 編碼之 kw-dict-v1 純文字格式（CSV / TSV 或 JSON）。\n本 App 自動接受：kw-dict-v1、新酷音 user_dict.csv、自然 CSV、小麥/微軟 TXT、Rime YAML/userdb、Gboard ZIP、Apple plist。\n基於合規與資安原則，不支援閉源二進位或外部 SQLite (.db / .czy / .scel / .upt)。",
                ),
            ).append("\n\n")
            append(AppI18n.t("vault.ext.spec_csv_hdr", "【CSV 範本】")).append('\n').append(ExternalDictImporter.SAMPLE_CSV_SPEC).append("\n\n")
            append(AppI18n.t("vault.ext.spec_json_hdr", "【JSON 範本】")).append('\n').append(ExternalDictImporter.SAMPLE_JSON_SPEC)
        }
        SettingsFeedbackGuard.showDialog(activity) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("vault.ext.spec_title", "kw-dict-v1 外部詞庫格式規範"))
                .setMessage(body)
                .setPositiveButton(AppI18n.t("common.understand", "了解"), null)
                .create()
        }
    }

    private fun confirmClearExternalPhrases() {
        SettingsFeedbackGuard.showDialog(activity) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("vault.ext.clear_title", "清除外部匯入詞？"))
                .setMessage(AppI18n.t("vault.ext.clear_msg", "將僅刪除來源標記為「外部」的自造詞（保留手動新增的詞彙、快捷片語與自動學習詞頻）。"))
                .setPositiveButton(AppI18n.t("vault.boost.clear_dlg_ok", "確定清除")) { _, _ ->
                    ioExecutor.execute {
                        val deleted = EncryptedUserDb.clearExternalUserPhrases(activity)
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            val msg = AppI18n.tf("vault.ext.cleared", "已清除 {count} 筆外部匯入自造詞", "count" to deleted)
                            setExternalImportStatus(msg)
                            SettingsFeedbackGuard.showToast(activity, msg)
                            refresh()
                        }
                    }
                }
                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                .create()
        }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_EXPORT_BACKUP &&
            requestCode != REQ_IMPORT_BACKUP &&
            requestCode != REQ_IMPORT_EXTERNAL_DICT
        ) return false
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) {
            return true
        }
        when (requestCode) {
            REQ_EXPORT_BACKUP -> promptExportPasswordAndWrite(uri)
            REQ_IMPORT_BACKUP -> promptImportPasswordAndRestore(uri)
            REQ_IMPORT_EXTERNAL_DICT -> parseAndPreviewExternalDict(uri)
        }
        return true
    }

    private fun performEncryptedExport(uri: Uri, passwordBytes: ByteArray) {
        backupStatusTv.text = AppI18n.t("vault.backup.status_encrypting", "正在以 Argon2id + XChaCha20-Poly1305 加密備份中…")
        try {
            ioExecutor.execute {
                val resultMsg = try {
                    runCatching {
                        val snap = KeyboardWanderBackupCodec.captureFromDevice(activity)
                        val plain = KeyboardWanderBackupCodec.encodeToUtf8(snap)
                        val encrypted = try {
                            NativeCrypto.encryptBackup(plain, passwordBytes)
                        } finally {
                            plain.fill(0)
                        } ?: throw IllegalStateException(AppI18n.t("vault.backup.err_encrypt", "libsodium 加密失敗"))
                        activity.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(encrypted)
                            out.flush()
                        } ?: throw IllegalStateException(AppI18n.t("vault.backup.err_write_file", "無法寫入選擇的檔案"))
                        AppI18n.tf(
                            "vault.backup.status_exported",
                            "備份成功 ({kb} KB · 自造詞 {phrases} 筆 · 詞頻 {boosts} 筆 · 快捷片語 {shortcuts} 筆)",
                            "kb" to (encrypted.size / 1024),
                            "phrases" to snap.userPhrases.size,
                            "boosts" to snap.boosts.size,
                            "shortcuts" to snap.shortcuts.size,
                        )
                    }.getOrElse { e ->
                        AppI18n.tf("vault.backup.err_export", "備份失敗：{msg}", "msg" to (e.message ?: ""))
                    }
                } finally {
                    passwordBytes.fill(0)
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    backupStatusTv.text = resultMsg
                    SettingsFeedbackGuard.showToast(activity, resultMsg, Toast.LENGTH_LONG)
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            passwordBytes.fill(0)
            val msg = AppI18n.tf("vault.backup.err_export", "備份失敗：{msg}", "msg" to (e.message ?: ""))
            backupStatusTv.text = msg
            SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
        }
    }

    private fun promptImportPasswordAndRestore(uri: Uri) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(4f))
        }
        val pwEt = EditText(activity).apply {
            hint = AppI18n.t("vault.backup.pw_import_hint", "輸入備份解密密碼")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        box.addView(pwEt)

        SettingsFeedbackGuard.showDialog(activity, onDismiss = {
            pwEt.text?.clear()
        }) {
            AlertDialog.Builder(activity)
                .setTitle(AppI18n.t("vault.backup.import_title", "匯入還原 .keyboardwanderbak 備份"))
                .setMessage(AppI18n.t("vault.backup.import_msg", "將驗證加密簽章並合併還原設定、學習詞頻、個人字典、釘選剪貼與信箱歷史。"))
                .setView(box)
                .setPositiveButton(AppI18n.t("vault.backup.btn_decrypt", "開始解密還原")) { _, _ ->
                    val (pwLen, pwBytes) = extractPasswordUtf8Bytes(pwEt)
                    if (pwLen == 0) {
                        pwBytes.fill(0)
                        SettingsFeedbackGuard.showToast(activity, AppI18n.t("vault.backup.toast_enter_pw", "請輸入備份密碼"))
                        return@setPositiveButton
                    }
                    backupStatusTv.text = AppI18n.t("vault.backup.status_decrypting", "正在執行 Argon2id 解密與驗證完整性…")
                    try {
                        ioExecutor.execute {
                            val result = try {
                                runCatching {
                                    val maxBlobBytes = 33 * 1024 * 1024
                                    val blob = activity.contentResolver.openInputStream(uri)?.use { input ->
                                        val out = java.io.ByteArrayOutputStream()
                                        val buf = ByteArray(16 * 1024)
                                        var total = 0
                                        while (true) {
                                            val n = input.read(buf)
                                            if (n <= 0) break
                                            total += n
                                            if (total > maxBlobBytes) {
                                                throw IllegalStateException(AppI18n.t("vault.backup.err_size", "備份檔超過安全大小上限 (33 MB)"))
                                            }
                                            out.write(buf, 0, n)
                                        }
                                        out.toByteArray()
                                    } ?: throw IllegalStateException(AppI18n.t("vault.backup.err_read", "無法讀取備份檔"))
                                    val plain = NativeCrypto.decryptBackup(blob, pwBytes)
                                        ?: throw IllegalStateException(AppI18n.t("vault.backup.err_wrong_pw", "密碼錯誤或檔案已損毀／遭竄改"))
                                    val snap = try {
                                        KeyboardWanderBackupCodec.decodeFromUtf8(plain)
                                    } finally {
                                        plain.fill(0)
                                    } ?: throw IllegalStateException(AppI18n.t("vault.backup.err_bad_format", "備份格式不相容"))
                                    val restored = KeyboardWanderBackupCodec.restoreToDevice(activity, snap, replaceExisting = false)
                                    if (!restored) {
                                        throw IllegalStateException(AppI18n.t("vault.backup.err_db_write", "加密個人資料庫寫入失敗（請確認裝置已解鎖）"))
                                    }
                                    AppI18n.tf(
                                        "vault.backup.status_restored",
                                        "還原成功（自造詞 {phrases} 筆 · 詞頻 {boosts} 筆 · 快捷片語 {shortcuts} 筆 · 釘選 {pins} 筆）",
                                        "phrases" to snap.userPhrases.size,
                                        "boosts" to snap.boosts.size,
                                        "shortcuts" to snap.shortcuts.size,
                                        "pins" to snap.pinnedClips.size,
                                    )
                                }
                            } finally {
                                pwBytes.fill(0)
                            }
                            activity.runOnUiThread {
                                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                val msg = result.getOrElse { e ->
                                    AppI18n.tf("vault.backup.err_restore", "還原失敗：{msg}", "msg" to (e.message ?: ""))
                                }
                                backupStatusTv.text = msg
                                SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                                if (result.isSuccess) {
                                    refresh()
                                    onRestoredCallback()
                                }
                            }
                        }
                    } catch (e: java.util.concurrent.RejectedExecutionException) {
                        pwBytes.fill(0)
                        val msg = AppI18n.tf("vault.backup.err_restore", "還原失敗：{msg}", "msg" to (e.message ?: ""))
                        backupStatusTv.text = msg
                        SettingsFeedbackGuard.showToast(activity, msg, Toast.LENGTH_LONG)
                    }
                }
                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                .create()
        }
    }
}
