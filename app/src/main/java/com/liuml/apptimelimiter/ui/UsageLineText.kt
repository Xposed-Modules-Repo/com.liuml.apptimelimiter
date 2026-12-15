package com.liuml.apptimelimiter.ui

import com.liuml.apptimelimiter.R
import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.UsageEmphasis
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.core.UsageRowWirePolicy

/**
 * Resource-key mapping for one [UsageLine], kept free of Android views so it can be unit tested.
 *
 * The UI never formats numbers itself: [UsageLine.args] arrive already formatted, and a missing
 * measurement arrives without arguments at all, so "unknown" can never be rendered as `0`.
 */
object UsageLineText {
    /**
     * How a row must look. Kept separate from [UsageEmphasis] because an exhausted allowance
     * ([UsageLine.depleted]) is a block, not a louder warning — the two must never share a style.
     */
    enum class Style { NORMAL, WARNING, DEPLETED, MISSING }

    fun style(line: UsageLine): Style = when {
        line.isMissing -> Style.MISSING
        line.depleted -> Style.DEPLETED
        line.emphasis == UsageEmphasis.WARNING -> Style.WARNING
        else -> Style.NORMAL
    }

    /** Depleted rows are also bold, so the difference survives a monochrome or colour-blind view. */
    fun isBold(line: UsageLine): Boolean = line.depleted && !line.isMissing

    /** Same mapping for a row whose sentence the manager already finished. */
    fun style(row: UsageRowWirePolicy.TextRow): Style = when {
        row.missing -> Style.MISSING
        row.depleted -> Style.DEPLETED
        row.emphasis == UsageEmphasis.WARNING -> Style.WARNING
        else -> Style.NORMAL
    }

    fun isBold(row: UsageRowWirePolicy.TextRow): Boolean = row.depleted && !row.missing

    /** Last resort for a missing row: the panel must never render an empty line. */
    val KEY_UNAVAILABLE_MISSING: String = missingKey(UsageLine.KEY_UNAVAILABLE)

    /** Gate-only rows the provider adds itself; literals keep `ui` free of an `ipc` dependency. */
    const val KEY_GATE_SUCCESS: String = "usage_line_gate_success"
    const val KEY_GATE_WAIT: String = "usage_line_gate_wait"

    /** Dedicated "quota left" row: one argument, the remaining duration. */
    const val KEY_QUOTA_REMAINING: String = "usage_line_quota_remaining"

    /** A missing row reads from its own `_missing` variant first, then falls back to "unavailable". */
    fun labelKey(line: UsageLine): String =
        if (line.isMissing) missingKey(line.labelKey) else line.labelKey

    fun missingKey(labelKey: String): String = "${labelKey}_missing"

    /** 0 means "no such resource"; callers must show the key itself rather than an empty row. */
    fun stringId(key: String): Int = when (key) {
        SessionPlanUsagePolicy.KEY_TARGET -> R.string.usage_line_target
        SessionPlanUsagePolicy.KEY_APPROVAL -> R.string.usage_line_approval
        SessionPlanUsagePolicy.KEY_DAILY -> R.string.usage_line_daily
        SessionPlanUsagePolicy.KEY_GROUP_DAILY -> R.string.usage_line_group_daily
        SessionPlanUsagePolicy.KEY_PER_LAUNCH -> R.string.usage_line_per_launch
        SessionPlanUsagePolicy.KEY_GROUP_PER_LAUNCH -> R.string.usage_line_group_per_launch
        SessionPlanUsagePolicy.KEY_DAILY_LAUNCH -> R.string.usage_line_daily_launch
        SessionPlanUsagePolicy.KEY_COOLDOWN -> R.string.usage_line_cooldown
        SessionPlanUsagePolicy.KEY_SCHEDULE -> R.string.usage_line_schedule
        SessionPlanUsagePolicy.KEY_NEXT_WINDOW -> R.string.usage_line_next_window
        SessionPlanUsagePolicy.KEY_NO_ALLOWANCE -> R.string.usage_line_no_allowance
        KEY_QUOTA_REMAINING -> R.string.usage_line_quota_remaining
        UsageLine.KEY_UNAVAILABLE -> R.string.usage_line_unavailable
        KEY_UNAVAILABLE_MISSING -> R.string.usage_line_unavailable_missing
        missingKey(SessionPlanUsagePolicy.KEY_DAILY) -> R.string.usage_line_daily_missing
        missingKey(SessionPlanUsagePolicy.KEY_GROUP_DAILY) -> R.string.usage_line_group_daily_missing
        missingKey(SessionPlanUsagePolicy.KEY_PER_LAUNCH) -> R.string.usage_line_per_launch_missing
        missingKey(SessionPlanUsagePolicy.KEY_GROUP_PER_LAUNCH) -> R.string.usage_line_group_per_launch_missing
        missingKey(SessionPlanUsagePolicy.KEY_DAILY_LAUNCH) -> R.string.usage_line_daily_launch_missing
        missingKey(SessionPlanUsagePolicy.KEY_NEXT_WINDOW) -> R.string.usage_line_next_window_missing
        missingKey(SessionPlanUsagePolicy.KEY_TARGET) -> R.string.usage_line_target_missing
        missingKey(SessionPlanUsagePolicy.KEY_APPROVAL) -> R.string.usage_line_approval_missing
        missingKey(SessionPlanUsagePolicy.KEY_SCHEDULE) -> R.string.usage_line_schedule_missing
        missingKey(SessionPlanUsagePolicy.KEY_COOLDOWN) -> R.string.usage_line_cooldown_missing
        missingKey(KEY_QUOTA_REMAINING) -> R.string.usage_line_quota_remaining_missing
        KEY_GATE_SUCCESS -> R.string.usage_line_gate_success
        KEY_GATE_WAIT -> R.string.usage_line_gate_wait
        else -> 0
    }

    /**
     * Formats [line] with [resources]; a key without any string stays visible as the key so a
     * half-landed translation is noticed instead of silently rendering an empty row.
     *
     * **Never call this from a target application's process.** These are the module APK's string
     * ids, and the target's `Resources` does not contain them: the lookup throws
     * `Resources$NotFoundException` and the crash lands on the host app (Douyin died this way
     * while the manager process was alive). Inside a target process use pre-formatted
     * [com.liuml.apptimelimiter.core.UsageRowWirePolicy.TextRow] values, or [formatSafe] when a
     * resource lookup is unavoidable.
     */
    fun format(resources: android.content.res.Resources, line: UsageLine): String {
        val key = labelKey(line)
        val id = stringId(key).takeIf { it != 0 }
            ?: stringId(KEY_UNAVAILABLE_MISSING).takeIf { it != 0 && line.isMissing }
            ?: stringId(UsageLine.KEY_UNAVAILABLE)
        if (id == 0) return key
        return if (line.args.isEmpty()) {
            resources.getString(id)
        } else {
            resources.getString(id, *line.args.toTypedArray())
        }
    }

    /**
     * [format] with the failure contained. A missing resource must never propagate into the host
     * application; the key text is ugly but keeps the process alive.
     */
    fun formatSafe(resources: android.content.res.Resources, line: UsageLine): String =
        safeText(fallback = labelKey(line)) { format(resources, line) }

    /** Pure failure branch: testable without an Android `Resources` instance. */
    internal fun safeText(fallback: String, formatted: () -> String): String =
        runCatching(formatted).getOrElse { fallback }
}
