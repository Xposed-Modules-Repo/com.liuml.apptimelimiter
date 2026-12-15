package com.liuml.apptimelimiter.ui

import android.content.Context
import android.os.Bundle
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ipc.PreOpenGateSnapshot

/**
 * Both hosts render exactly this ticket snapshot and forward the same finite actions.
 *
 * Usage sentences reach the panel **already formatted**. This factory runs inside the target
 * application's process, where the module's string ids do not exist, so the panel must never see a
 * `labelKey` it could try to resolve — one `getString` there crashed the host app. The manager
 * finishes the sentences ([PreOpenGateSnapshot.usageTexts]) and the panel only colours them.
 *
 * A provider that predates that contract sends plain sentences ([PreOpenGateSnapshot.usageLines]),
 * which are safe for the same reason: they contain no resource ids. Both are used only when there
 * are no finished rows; an old manager therefore keeps its wording instead of a blank block.
 */
object PreOpenPanelFactory {
    fun create(context: Context, ticket: Bundle, colors: TargetUiColors, english: Boolean,
        submit: (String, Long) -> Unit, exit: () -> Unit): SessionPlanPanel {
        val snapshot = PreOpenGateSnapshot.fromBundle(ticket)
        val planning = ticket.getBoolean(RuleContract.KEY_PRE_OPEN_GATE_PLANNING_ENABLED)
        val created = ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED)
        val wait = ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS).coerceIn(0L, 300L)
        return SessionPlanPanel(context = context, colors = colors, english = english,
            copy = panelCopy(
                snapshot = snapshot,
                english = english,
                planning = planning,
                targetPackageName = ticket.getString("package").orEmpty(),
            ), quote = null, includeDebugChoice = false,
            maxAllowedMillis = ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, -1L).takeIf { it >= 0L },
            onStart = { duration ->
                val cap = ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, -1L)
                val action = if (ticket.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 1) >= 2 &&
                    cap in 1L..59_999L && duration == cap) "USE_REMAINDER" else "CONFIRM"
                submit(action, duration)
            }, onSkip = { submit("SKIP", 0L) },
            onExit = exit, onClose = exit, waitSeconds = wait,
            allowSkip = ticket.getBoolean(RuleContract.KEY_PRE_OPEN_GATE_ALLOW_SKIP),
            planningEnabled = planning, waitDeadlineElapsed = created + wait * 1000L)
    }

    /**
     * Builds the copy both hosts hand to [SessionPlanPanel].
     *
     * Free of Android types on purpose: a JVM test can then prove that the provider's structured
     * rows arrive unchanged, without a device or Robolectric.
     */
    internal fun panelCopy(
        snapshot: PreOpenGateSnapshot,
        english: Boolean,
        planning: Boolean,
        targetPackageName: String,
        /**
         * Opt-in only. No provider sets this today: the in-tree hosts always send the structured
         * arrays, and an old provider cannot mark itself without an `ipc` field, so nothing in the
         * app decides to synthesise sentences on its own.
         */
        legacySentencesAllowed: Boolean = false,
    ): SessionPlanPanelCopy {
        val sentencesOnly = legacySentencesAllowed && snapshot.usageTexts.isEmpty()
        val usageLines = when {
            snapshot.usageTexts.isNotEmpty() -> emptyList()
            sentencesOnly -> legacyUsageLines(snapshot, english)
            // A structured provider that somehow shipped no finished text: its own legacy sentences
            // are still safe, and a literal keeps the block non-empty without touching resources.
            snapshot.usageRows.isNotEmpty() -> legacyUsageLines(snapshot, english).ifEmpty {
                listOf(if (english) "Usage unavailable" else "用量暂不可读")
            }
            else -> listOf(if (english) "Usage unavailable" else "用量暂不可读")
        }
        return copy(english, planning, snapshot.appLabel, targetPackageName, usageLines, snapshot.usageTexts)
    }

    internal fun copy(
        english: Boolean,
        planning: Boolean,
        appLabel: String,
        targetPackageName: String,
        usageLines: List<String>,
        usageTexts: List<com.liuml.apptimelimiter.core.UsageRowWirePolicy.TextRow> = emptyList(),
    ) = SessionPlanPanelCopy(
        eyebrow = if (english) "TIME STOP · BEFORE OPENING" else "时停 · 打开前决策",
        title = "",
        description = "",
        skipLabel = if (planning) { if (english) "Continue without plan" else "不计划，继续" }
            else if (english) "Continue" else "继续打开",
        targetPackageName = targetPackageName,
        usageLines = usageLines,
        usageTexts = usageTexts,
        appLabel = appLabel,
    )

    /**
     * Sentences for a provider that predates the structured rows **and** marks itself as legacy.
     * Rendering still happens inside the panel, so this stays a plain list of strings.
     */
    @Suppress("DEPRECATION")
    private fun legacyUsageLines(snapshot: PreOpenGateSnapshot, english: Boolean): List<String> =
        snapshot.usageLines(english)

    fun exitOnlyFeedback(code: String?, english: Boolean): String = when (code) {
        "QUOTA_EXHAUSTED" -> feedback(code, english)
        "STATE_CHANGED", "EXPIRED" ->
            if (english) "This opening decision is no longer valid. Close this screen."
            else "本次打开前决策已失效，请关闭此页面。"
        else -> if (english) "Time Stop could not verify this session. Close this screen."
            else "时停暂时无法校验本次使用，请关闭此页面。"
    }

    fun feedback(code: String?, english: Boolean): String = when (code) {
        "WAIT_PENDING" -> if (english) "Please finish the waiting period." else "等待尚未结束，请稍候。"
        "QUOTA_EXHAUSTED" -> if (english) "No allowance or launch slot remains." else "可用额度或启动名额不足。"
        "STATE_CHANGED" -> if (english) "Rules or page ownership changed. Reopen this app to refresh." else "规则或页面状态已变化，请重新进入应用。"
        "EXPIRED" -> if (english) "This decision expired. Reopen this app." else "本次决策已过期，请重新进入应用。"
        else -> if (english) "Control channel unavailable. Retry or close this app." else "管控通道暂不可用，请重试或退出应用。"
    }
}
