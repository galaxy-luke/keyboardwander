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
import com.keyboardwander.ipc.EncryptedUserDb
import com.keyboardwander.ipc.KeyboardWanderBackupCodec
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
) {
    companion object {
        const val REQ_EXPORT_BACKUP = 4101
        const val REQ_IMPORT_BACKUP = 4102
    }

    private lateinit var statusBadgeTv: TextView
    private lateinit var shortcutListContainer: LinearLayout
    private lateinit var boostSearchEt: EditText
    private lateinit var boostListContainer: LinearLayout
    private lateinit var backupStatusTv: TextView
    private val groupChipViews = ArrayList<Pair<String, TextView>>()
    private val boostNsChipViews = ArrayList<Pair<String, TextView>>()
    private var selectedGroup: String = EncryptedUserDb.GROUP_ALL
    private var selectedBoostNs: String = "all"
    private var pendingExportPassword: String? = null

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    private val strokePx: Float
        get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.85f, activity.resources.displayMetrics)

    fun buildInto(parent: LinearLayout) {
        // Section Header
        val icon = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(18f), paletteProvider().accentBg, strokePx)
        val titleTv = TextView(activity).apply {
            text = "加密個人字典 ＆ 換機備份 (.keyboardwanderbak)"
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
            text = "SQLCipher AES-256 金庫載入中…"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val vaultDesc = TextView(activity).apply {
            text = "個人學習詞頻與快捷字典全程以 SQLCipher AES-256 加密存放於裝置憑證加密區 (CE)，金鑰由硬體 KeyStore (StrongBox/TEE) 保護，絕不產生明文快照，密碼與無痕欄自動凍結。"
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
        for ((code, label) in EncryptedUserDb.ALL_GROUPS) {
            val chip = TextView(activity).apply {
                text = label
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
            hint = "快捷碼（例：addr、myid、tel）"
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        val expansionEt = EditText(activity).apply {
            hint = "展開完整片語（例：台北市信義區市府路1號）"
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
        }
        val addBtn = TextView(activity).apply {
            text = "新增至加密個人字典"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                val trig = triggerEt.text.toString().trim()
                val exp = expansionEt.text.toString().trim()
                if (trig.isEmpty() || exp.isEmpty()) {
                    Toast.makeText(activity, "請填寫快捷碼與展開片語", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                ioExecutor.execute {
                    val ok = EncryptedUserDb.upsertShortcut(activity, selectedGroup, trig, exp)
                    activity.runOnUiThread {
                        if (ok) {
                            triggerEt.setText("")
                            expansionEt.setText("")
                            refresh()
                            Toast.makeText(activity, "已加密寫入：$trig → $exp", Toast.LENGTH_SHORT).show()
                        } else {
                            val err = EncryptedUserDb.lastError()
                            val msg = if (err != null) "寫入失敗：$err" else "寫入失敗（請確認裝置已解鎖）"
                            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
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

        // Learned Words Inspector (single-entry forget, FLAG_SECURE UI only)
        val boostTitleTv = TextView(activity).apply {
            text = "已學詞彙檢視（單筆忘記）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(6f))
        }
        themeAppliers.add { p -> boostTitleTv.setTextColor(p.appTextPrimary) }
        parent.addView(boostTitleTv)

        val boostNsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6f))
        }
        for ((code, label) in listOf("all" to "全部", "zh" to "注音", "ctx" to "習慣聯想", "py" to "拼音")) {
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
            hint = "搜尋已學字詞或讀音（可留空顯示前 30 筆）"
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
        val searchBtn = makeActionButton("查詢", accent = false) {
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

        boostListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (boostListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            boostListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        // Clear Learned Frequencies Button
        parent.addView(makeActionButton("清除所有自動學習詞頻（保留個人字典）", accent = false) {
            AlertDialog.Builder(activity)
                .setTitle("清除自動學習詞頻？")
                .setMessage("將清除所有已記憶的選字偏好（不會刪除上方手動新增的快捷字典）。")
                .setPositiveButton("確定清除") { _, _ ->
                    ioExecutor.execute {
                        EncryptedUserDb.clearBoosts(activity)
                        activity.runOnUiThread {
                            refresh()
                            Toast.makeText(activity, "已清除自動學習詞頻", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        })

        // Zero-Account .keyboardwanderbak Backup / Restore Card
        backupStatusTv = TextView(activity).apply {
            text = "零帳號換機備份：採 libsodium Argon2id + XChaCha20-Poly1305 端對端加密，可匯出至檔案管理員或雲端硬碟自行保管，絕不索取 Google 帳號權限。"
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
        val exportBtn = makeActionButton("匯出加密備份 (.keyboardwanderbak)", accent = true) {
            promptExportPasswordAndLaunchSaf()
        }
        val importBtn = makeActionButton("匯入還原備份", accent = false) {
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
            val entries = EncryptedUserDb.queryBoosts(
                context = activity,
                nsFilter = nsFilter,
                searchQuery = query,
                limit = 30,
            )
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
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
                    text = "目前無符合條件的自動學習紀錄。"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                },
            )
            return
        }
        val nsLabel = mapOf("zh" to "注音", "py" to "拼音", "ctx1" to "聯想1", "ctx2" to "聯想2")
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
                text = "${item.phrase}（${item.count} 次）  ·  $displayKey"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(p.appTextPrimary)
                setPadding(dp(8f), 0, dp(8f), 0)
            }
            val forgetBtn = TextView(activity).apply {
                text = "忘記"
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
                                SettingsFeedbackGuard.showToast(activity, "已忘記：${item.phrase}")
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
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                statusBadgeTv.text = when {
                    status.mounted ->
                        "SQLCipher AES-256 · ${status.hardwareTier} 已掛載 · 學習詞頻 ${status.boostCount} 筆 · 個人字典 ${status.shortcutCount} 筆"
                    status.errorDetail != null ->
                        "金庫初始化異常：${status.errorDetail}"
                    else ->
                        "裝置鎖定中（離線裝甲唯讀態）"
                }
                renderShortcutList(list)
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
                    text = "此分類尚無個人快捷片語（新增後，打字輸入快捷碼即自動出現在候選列首位）"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(p.appTextSecondary)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                },
            )
            return
        }
        val groupLabelMap = EncryptedUserDb.ALL_GROUPS.toMap()
        for (sc in items.take(25)) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6f), 0, dp(6f))
            }
            val groupPill = TextView(activity).apply {
                text = groupLabelMap[sc.group] ?: "所有"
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
                text = "刪除"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextSecondary)
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                setOnClickListener {
                    ioExecutor.execute {
                        EncryptedUserDb.deleteShortcut(activity, sc.group, sc.trigger)
                        activity.runOnUiThread { refresh() }
                    }
                }
            }
            row.addView(groupPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(bodyTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            shortcutListContainer.addView(row)
        }
    }

    private fun promptExportPasswordAndLaunchSaf() {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(4f))
        }
        val pw1 = EditText(activity).apply {
            hint = "設定備份加密密碼（至少 8 碼）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        val pw2 = EditText(activity).apply {
            hint = "再次輸入確認密碼"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        box.addView(pw1)
        box.addView(pw2)

        AlertDialog.Builder(activity)
            .setTitle("匯出 .keyboardwanderbak 加密備份")
            .setMessage("密碼不會儲存在任何伺服器；若忘記密碼將無法解密還原。")
            .setView(box)
            .setPositiveButton("選擇儲存位置") { _, _ ->
                val p1 = pw1.text.toString()
                val p2 = pw2.text.toString()
                if (p1.length < 8) {
                    Toast.makeText(activity, "備份密碼至少需要 8 個字元", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (p1 != p2) {
                    Toast.makeText(activity, "兩次輸入的密碼不一致", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                pendingExportPassword = p1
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
                    pendingExportPassword = null
                    Toast.makeText(activity, "無法開啟系統檔案選擇器", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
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
            Toast.makeText(activity, "無法開啟系統檔案選擇器", Toast.LENGTH_SHORT).show()
        }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_EXPORT_BACKUP && requestCode != REQ_IMPORT_BACKUP) return false
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) {
            pendingExportPassword = null
            return true
        }
        if (requestCode == REQ_EXPORT_BACKUP) {
            val pw = pendingExportPassword
            pendingExportPassword = null
            if (pw.isNullOrEmpty()) return true
            performEncryptedExport(uri, pw)
        } else {
            promptImportPasswordAndRestore(uri)
        }
        return true
    }

    private fun performEncryptedExport(uri: Uri, password: String) {
        backupStatusTv.text = "正在以 Argon2id + XChaCha20-Poly1305 加密備份中…"
        ioExecutor.execute {
            val resultMsg = runCatching {
                val snap = KeyboardWanderBackupCodec.captureFromDevice(activity)
                val plain = KeyboardWanderBackupCodec.encodeToUtf8(snap)
                val encrypted = try {
                    NativeCrypto.encryptBackup(plain, password)
                } finally {
                    plain.fill(0)
                } ?: throw IllegalStateException("libsodium 加密失敗")
                activity.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(encrypted)
                    out.flush()
                } ?: throw IllegalStateException("無法寫入選擇的檔案")
                "備份成功 (${encrypted.size / 1024} KB · 詞頻 ${snap.boosts.size} 筆 · 個人字典 ${snap.shortcuts.size} 筆)"
            }.getOrElse { e -> "備份失敗：${e.message}" }
            activity.runOnUiThread {
                backupStatusTv.text = resultMsg
                Toast.makeText(activity, resultMsg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun promptImportPasswordAndRestore(uri: Uri) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(4f))
        }
        val pwEt = EditText(activity).apply {
            hint = "輸入備份解密密碼"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        box.addView(pwEt)

        AlertDialog.Builder(activity)
            .setTitle("匯入還原 .keyboardwanderbak 備份")
            .setMessage("將驗證加密簽章並合併還原設定、學習詞頻、個人字典、釘選剪貼與信箱歷史。")
            .setView(box)
            .setPositiveButton("開始解密還原") { _, _ ->
                val pw = pwEt.text.toString()
                if (pw.isEmpty()) {
                    Toast.makeText(activity, "請輸入備份密碼", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                backupStatusTv.text = "正在執行 Argon2id 解密與驗證完整性…"
                ioExecutor.execute {
                    val result = runCatching {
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
                                    throw IllegalStateException("備份檔超過安全大小上限 (33 MB)")
                                }
                                out.write(buf, 0, n)
                            }
                            out.toByteArray()
                        } ?: throw IllegalStateException("無法讀取備份檔")
                        val plain = NativeCrypto.decryptBackup(blob, pw)
                            ?: throw IllegalStateException("密碼錯誤或檔案已損毀／遭竄改")
                        val snap = try {
                            KeyboardWanderBackupCodec.decodeFromUtf8(plain)
                        } finally {
                            plain.fill(0)
                        } ?: throw IllegalStateException("備份格式不相容")
                        val restored = KeyboardWanderBackupCodec.restoreToDevice(activity, snap, replaceExisting = false)
                        if (!restored) {
                            throw IllegalStateException("加密個人資料庫寫入失敗（請確認裝置已解鎖）")
                        }
                        "還原成功（詞頻 ${snap.boosts.size} 筆 · 個人字典 ${snap.shortcuts.size} 筆 · 釘選 ${snap.pinnedClips.size} 筆）"
                    }
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        val msg = result.getOrElse { e -> "還原失敗：${e.message}" }
                        backupStatusTv.text = msg
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                        if (result.isSuccess) {
                            refresh()
                            onRestoredCallback()
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
