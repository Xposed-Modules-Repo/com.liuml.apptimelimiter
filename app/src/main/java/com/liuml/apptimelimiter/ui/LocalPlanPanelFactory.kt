package com.liuml.apptimelimiter.ui

import android.content.Context
import android.os.Bundle
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode

/** Shared content for both hosts of an existing session's local replanning choice. */
object LocalPlanPanelFactory {
    fun colors(context: Context, snapshot: Bundle): TargetUiColors {
        val theme = runCatching { AppThemeMode.valueOf(snapshot.getString("themeMode").orEmpty()) }.getOrDefault(AppThemeMode.SYSTEM)
        val color = runCatching { AppThemeColor.valueOf(snapshot.getString("themeColor").orEmpty()) }.getOrDefault(AppThemeColor.GREEN)
        return TargetUiPalette.resolve(context, theme, color)
    }

    fun create(
        context: Context,
        snapshot: Bundle,
        onClose: () -> Unit,
        submit: (String, Long) -> Unit,
    ): SessionPlanPanel {
        val english = snapshot.getBoolean("english")
        val replan = snapshot.getBoolean("replan", true)
        return SessionPlanPanel(context, colors(context, snapshot), english,
            SessionPlanPanelCopy(
                eyebrow = if (english) "TIME STOP · THIS SESSION" else "时停 · 本次使用",
                title = if (english) "Replan this session" else "重新制定本次计划",
                description = snapshot.getString("feedback")
                    ?: if (english) "Your current plan is paused. The current allowance is checked again when you return."
                    else "原计划已暂停，返回目标应用时会再次核对当前额度。",
                skipLabel = if (replan) {
                    if (english) "Keep original plan" else "保留原计划"
                } else {
                    if (english) "Continue without a plan" else "不计划，继续"
                },
                targetPackageName = snapshot.getString("package"),
                usageLines = snapshot.getStringArrayList("usageLines").orEmpty(),
            ), quote = snapshot.getString("quote"), includeDebugChoice = false,
            maxAllowedMillis = snapshot.getLong("maxPlanMillis", -1L).takeIf { it >= 0L },
            onStart = { submit("CONFIRM", it) }, onSkip = { submit("SKIP", 0L) },
            onExit = { submit("EXIT", 0L) }, onClose = onClose,
            waitSeconds = 0L, allowSkip = snapshot.getBoolean("allowSkip"), planningEnabled = true,
            fullPage = false, limitSliderToAllowance = replan).also {
                it.restoreDraft(snapshot.getLong("draftMillis", -1L).takeIf { value -> value > 0L })
            }
    }
}
