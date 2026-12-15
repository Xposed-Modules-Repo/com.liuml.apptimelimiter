package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.app.Dialog
import com.liuml.apptimelimiter.core.MirrorUsagePolicy
import com.liuml.apptimelimiter.ui.PlanPopup
import com.liuml.apptimelimiter.ui.PreOpenPanelFactory
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import com.liuml.apptimelimiter.ui.TargetUiColors

/** Same opening decision UI, backed by local rules and the usage mirror while IPC is unavailable. */
object DegradedSessionPlanDialog {
    fun show(
        activity: Activity,
        colors: TargetUiColors,
        english: Boolean,
        maxAllowedMillis: Long?,
        usageState: String,
        usedMillis: Long,
        dailyLimitMillis: Long?,
        waitSeconds: Long,
        planningEnabled: Boolean,
        allowSkip: Boolean,
        feedback: String?,
        onStart: (Long) -> Unit,
        onWithoutPlan: () -> Unit,
        onExit: () -> Unit,
    ): Dialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        return runCatching {
            val appLabel = runCatching {
                activity.applicationInfo.loadLabel(activity.packageManager).toString()
            }.getOrDefault(activity.packageName)
            val copy = PreOpenPanelFactory.copy(
                english, planningEnabled, appLabel, activity.packageName,
                listOf(MirrorUsagePolicy.summaryText(english, usageState, usedMillis, dailyLimitMillis)),
            )
            var dialog: Dialog? = null
            fun finish(action: () -> Unit) {
                dialog?.dismiss()
                action()
            }
            val panel = SessionPlanPanel(
                activity, colors, english, copy, quote = null, includeDebugChoice = false,
                maxAllowedMillis = maxAllowedMillis,
                onStart = { millis -> finish { onStart(millis) } },
                onSkip = { finish(onWithoutPlan) },
                onExit = { finish(onExit) },
                onClose = { finish(onExit) },
                waitSeconds = waitSeconds,
                allowSkip = allowSkip,
                planningEnabled = planningEnabled,
            )
            panel.setActionState(busy = false, feedback = feedback)
            dialog = PlanPopup.show(activity, panel, colors)
            dialog
        }.getOrNull()
    }
}
