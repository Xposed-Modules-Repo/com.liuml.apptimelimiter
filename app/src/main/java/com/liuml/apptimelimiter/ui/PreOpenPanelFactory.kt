package com.liuml.apptimelimiter.ui

import android.content.Context
import android.os.Bundle
import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.UsageEmphasis
import com.liuml.apptimelimiter.core.UsageRowWirePolicy
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ipc.PreOpenGateSnapshot

/**
 * Both protection modes render this snapshot and forward the same finite actions.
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
        submit: (String, Long) -> Unit, exit: () -> Unit, retryUsage: () -> Unit, fullPage: Boolean = false): SessionPlanPanel {
        val snapshot = PreOpenGateSnapshot.fromBundle(ticket)
        val pending = isUsagePending(ticket)
        val planning = ticket.getBoolean(RuleContract.KEY_PRE_OPEN_GATE_PLANNING_ENABLED)
        val created = ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED)
        val wait = ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS).coerceIn(0L, 300L)
        val cap = ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, -1L)
            .takeIf { it >= 0L && !pending }
        return SessionPlanPanel(context = context, colors = colors, english = english,
            copy = panelCopy(
                snapshot = snapshot,
                english = english,
                planning = planning,
                targetPackageName = ticket.getString("package").orEmpty(),
                usagePending = pending,
            ), quote = null, includeDebugChoice = false,
            maxAllowedMillis = cap,
            onStart = { duration ->
                val action = if (ticket.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 1) >= 2 &&
                    cap != null && cap in 1L..59_999L && duration == cap) "USE_REMAINDER" else "CONFIRM"
                submit(action, duration)
            }, onSkip = { submit("SKIP", 0L) },
            onExit = exit, onClose = exit, waitSeconds = wait,
            allowSkip = ticket.getBoolean(RuleContract.KEY_PRE_OPEN_GATE_ALLOW_SKIP),
            planningEnabled = planning, waitDeadlineElapsed = created + wait * 1000L,
            groupUsagePending = pending, onRetryGroupUsage = retryUsage, fullPage = fullPage,
            extensionChoiceEnabled = ticket.takeIf { it.containsKey(RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED) }
                ?.getBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED)).apply { setActionState(false) }
    }

    internal fun isUsagePending(ticket: Bundle?): Boolean =
        ticket?.getBoolean(RuleContract.KEY_GROUP_USAGE_PENDING) == true

    /** A rejection may carry only the pending bit. Preserve the lease and wait when updating it. */
    internal fun awaitingUsage(ticket: Bundle): Bundle = Bundle(ticket).apply {
        putBoolean(RuleContract.KEY_GROUP_USAGE_PENDING, true)
    }

    /** A read must never transfer ownership or extend this opening's wait. */
    internal fun isSameOpening(previous: Bundle, fresh: Bundle): Boolean =
        previous.getString("package") == fresh.getString("package") &&
            previous.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) == fresh.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) &&
            previous.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID) == fresh.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID) &&
            previous.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 1) == fresh.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 1) &&
            previous.getLong(RuleContract.KEY_GATE_OWNER_GENERATION) == fresh.getLong(RuleContract.KEY_GATE_OWNER_GENERATION) &&
            previous.getLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED) == fresh.getLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED) &&
            previous.getLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS) == fresh.getLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS)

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
        usagePending: Boolean = false,
    ): SessionPlanPanelCopy {
        if (usagePending) {
            val rows = if (snapshot.usageRows.size == snapshot.usageTexts.size) {
                snapshot.usageRows.zip(snapshot.usageTexts).filter { (row, _) ->
                    row.labelKey in setOf(SessionPlanUsagePolicy.KEY_DAILY_LAUNCH,
                        RuleContract.USAGE_LINE_GATE_SUCCESS, RuleContract.USAGE_LINE_GATE_WAIT)
                }.map { it.second }
            } else emptyList()
            val pendingRow = UsageRowWirePolicy.TextRow(
                if (english) "Today's group usage is unavailable" else "分组今日用量暂不可用",
                UsageEmphasis.NORMAL, depleted = false, missing = true,
            )
            return copy(english, planning, snapshot.appLabel, targetPackageName, emptyList(), listOf(pendingRow) + rows)
        }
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

    fun feedback(code: String?, english: Boolean, groupUsagePending: Boolean = false): String =
        if (code == "UNAVAILABLE" && groupUsagePending) {
            if (english) "Today's group usage is unverified. Retry or exit the app."
            else "分组今日用量待确认，请重试或退出应用。"
        } else when (code) {
        "WAIT_PENDING" -> if (english) "Please finish the waiting period." else "等待尚未结束，请稍候。"
        "QUOTA_EXHAUSTED" -> if (english) "No allowance or launch slot remains." else "可用额度或启动名额不足。"
        "STATE_CHANGED" -> if (english) "Rules or page ownership changed. Reopen this app to refresh." else "规则或页面状态已变化，请重新进入应用。"
        "EXPIRED" -> if (english) "This decision expired. Reopen this app." else "本次决策已过期，请重新进入应用。"
        else -> if (english) "Control channel unavailable. Retry or close this app." else "管控通道暂不可用，请重试或退出应用。"
    }
}
