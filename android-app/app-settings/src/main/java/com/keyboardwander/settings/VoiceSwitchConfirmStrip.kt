package com.keyboardwander.settings

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.OfflineModelRegistry

/**
 * Shared explicit voice-engine active-status & "確定啟用" confirmation bar reused by both
 * [BasicSettingsSection] and [OfflineAiModelsSection] so users always have unambiguous
 * active status and an explicit confirmation button when switching voice engines.
 */
internal class VoiceSwitchConfirmStrip(
    context: Context,
    private val onCancel: () -> Unit,
    private val onConfirm: (Int) -> Unit,
) : LinearLayout(context) {

    companion object {
        fun showAlreadyActiveToast(context: Context, mode: Int) {
            SettingsFeedbackGuard.showToast(
                context,
                AppI18n.tf(
                    "voice.strip.already_active",
                    "目前已在「{label}」使用中",
                    "label" to OfflineModelRegistry.engineConfirmLabel(mode),
                ),
                Toast.LENGTH_SHORT,
            )
        }

        fun showConfirmedToast(context: Context, mode: Int) {
            SettingsFeedbackGuard.showToast(
                context,
                AppI18n.tf(
                    "voice.strip.confirmed",
                    "已確定啟用：{label}",
                    "label" to OfflineModelRegistry.engineConfirmLabel(mode),
                ),
                Toast.LENGTH_SHORT,
            )
        }
    }

    private var stagedMode: Int? = null
    private val statusTv: TextView
    private val btnRow: LinearLayout
    private val cancelBtn: TextView
    private val confirmBtn: TextView

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
        background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }

        statusTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        addView(statusTv)

        btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        cancelBtn = TextView(context).apply {
            text = AppI18n.t("common.cancel", "取消")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { onCancel() }
        }
        confirmBtn = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener {
                stagedMode?.let(onConfirm)
            }
        }
        btnRow.addView(cancelBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.7f).apply { marginEnd = dp(8f) })
        btnRow.addView(confirmBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.5f))
        addView(
            btnRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) },
        )
    }

    fun render(activeEngineMode: Int, activeReady: Boolean, stagedEngineMode: Int?, p: ImeThemePalette) {
        stagedMode = stagedEngineMode?.takeIf { it != activeEngineMode }

        val pending = stagedMode
        if (pending == null) {
            btnRow.visibility = View.GONE
            if (activeReady) {
                statusTv.text = AppI18n.tf(
                    "voice.strip.active_ok",
                    "✓ 目前已確定啟用：{label}",
                    "label" to OfflineModelRegistry.engineConfirmLabel(activeEngineMode),
                )
                statusTv.setTextColor(p.candPrimaryText)
                (background as? GradientDrawable)?.apply {
                    setColor(p.candPrimaryBg)
                    setStroke(dp(1f), p.appBorder)
                }
            } else {
                statusTv.text = AppI18n.tf(
                    "voice.strip.active_missing",
                    "⚠ 目前設定：{label}（尚未下載，請先下載或切換其他引擎）",
                    "label" to OfflineModelRegistry.engineConfirmLabel(activeEngineMode),
                )
                statusTv.setTextColor(p.warnText)
                (background as? GradientDrawable)?.apply {
                    setColor(p.warnBg)
                    setStroke(dp(1f), p.warnText)
                }
            }
        } else {
            val targetName = OfflineModelRegistry.engineConfirmLabel(pending)
            statusTv.text = AppI18n.tf(
                "voice.strip.pending",
                "待切換為：{target}（尚未套用，請按下方確定啟用）",
                "target" to targetName,
            )
            statusTv.setTextColor(p.appTextPrimary)
            btnRow.visibility = View.VISIBLE
            confirmBtn.text = AppI18n.tf(
                "voice.strip.confirm_btn",
                "確定啟用「{short}」",
                "short" to OfflineModelRegistry.engineShortLabel(pending),
            )
            (background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1.6f), p.accentBg)
            }
            cancelBtn.setTextColor(p.appTextPrimary)
            (cancelBtn.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            confirmBtn.setTextColor(p.accentText)
            (confirmBtn.background as? GradientDrawable)?.apply {
                setColor(p.accentBg)
                setStroke(0, Color.TRANSPARENT)
            }
        }
    }
}
