package com.liuml.apptimelimiter.core

/**
 * Projection of "today's usage" into the world-readable mirror.
 *
 * The mirror is the only channel a hooked target process can read when the manager's provider is
 * unreachable (vendor ROMs refuse to cold-start another app's content provider), so the manager
 * projects the figure it already measured. It never invents one: when a measurement is missing,
 * stale, or from another day, the keys are removed instead of written as `0` — a zero would make a
 * degraded prompt claim "nothing used yet" and hand out a full quota.
 *
 * Keys live under [PREFIX_RUNTIME_USAGE] so they cannot collide with rule fields:
 * `runtime.usage.<pkg>.{today_used_ms,day,measured_at_ms}` and
 * `runtime.usage.group.<gid>.{today_used_ms,day,measured_at_ms}`.
 */
object MirrorUsagePolicy {

    const val PREFIX_RUNTIME_USAGE: String = "runtime.usage."

    const val SUFFIX_TODAY_USED_MS: String = "today_used_ms"
    const val SUFFIX_DAY: String = "day"
    const val SUFFIX_MEASURED_AT_MS: String = "measured_at_ms"

    /**
     * How old a same-day measurement may be and still count as "fresh".
     *
     * Ten minutes is well above the manager's statistics refresh cadence and well below "user
     * opened the app after a long pause", where a stale number would be worse than no number.
     */
    const val MAX_AGE_MILLIS: Long = 10L * 60L * 1_000L

    fun packagePrefix(packageName: String): String = "$PREFIX_RUNTIME_USAGE$packageName."

    fun groupPrefix(groupId: String): String = "${PREFIX_RUNTIME_USAGE}group.$groupId."

    /** True when every key this projection writes belongs to the usage namespace. */
    fun isUsageKey(key: String): Boolean =
        key.startsWith(PREFIX_RUNTIME_USAGE) &&
            (key.endsWith(".$SUFFIX_TODAY_USED_MS") ||
                key.endsWith(".$SUFFIX_DAY") ||
                key.endsWith(".$SUFFIX_MEASURED_AT_MS"))

    /**
     * A measurement is fresh only when it is from today and recent.
     *
     * Both [measuredAtMillis] and [nowWallMillis] are **wall-clock** milliseconds
     * (`System.currentTimeMillis()`). Never pass `elapsedRealtime()` here: it restarts on reboot, so
     * mixing the two makes every figure look decades old or centuries in the future.
     *
     * @param measuredDay the day the figure belongs to (ISO date); null when unknown.
     * @param measuredAtMillis when the figure was last updated; `<= 0` means unknown.
     * @param today ISO date of "now" in the same zone the figure was recorded with.
     */
    fun isFresh(
        measuredDay: String?,
        measuredAtMillis: Long,
        today: String,
        nowWallMillis: Long,
        maxAgeMillis: Long = MAX_AGE_MILLIS,
    ): Boolean {
        if (measuredDay.isNullOrBlank() || measuredDay != today) return false
        if (measuredAtMillis <= 0L) return false
        val age = nowWallMillis - measuredAtMillis
        if (age < 0L) return false
        return age <= maxAgeMillis
    }

    const val STATE_FRESH = "fresh"
    const val STATE_STALE = "stale"
    const val STATE_UNKNOWN = "unknown"

    /**
     * Classifies one mirror reading. `unknown` means "nobody told us yet" (keys absent, negative, or
     * never measured); `stale` means we had a figure but it is too old to trust.
     */
    fun stateOf(
        measuredDay: String,
        measuredAtMillis: Long,
        usedMillis: Long,
        today: String,
        nowWallMillis: Long,
        maxAgeMillis: Long = MAX_AGE_MILLIS,
    ): String = when {
        measuredDay.isEmpty() || usedMillis < 0L || measuredAtMillis <= 0L -> STATE_UNKNOWN
        isFresh(measuredDay, measuredAtMillis, today, nowWallMillis, maxAgeMillis) -> STATE_FRESH
        else -> STATE_STALE
    }

    /**
     * One line of usage context for the degraded prompt.
     *
     * A daily limit is only shown when a positive personal limit is supplied. Group totals may
     * be partial, so they must be shown as "used" only, never as "remaining".
     */
    fun summaryText(
        english: Boolean,
        state: String,
        usedMillis: Long,
        dailyLimitMillis: Long?,
    ): String {
        val limitText = dailyLimitMillis?.takeIf { it > 0L }?.let { formatMinutes(it) }
        if (state == STATE_FRESH && usedMillis >= 0L) {
            val usedText = formatMinutes(usedMillis)
            val remaining = dailyLimitMillis?.takeIf { it > 0L }
                ?.minus(usedMillis)
                ?.coerceAtLeast(0L)
                ?.let { formatMinutes(it) }
            return when {
                english && remaining != null -> "Used $usedText today, $remaining left."
                english -> "Used $usedText today."
                remaining != null -> "今日已用 $usedText，剩余 $remaining。"
                else -> "今日已用 $usedText。"
            }
        }
        val unavailableText = if (english) {
            "Usage tracking is temporarily unavailable. Pick how long this session may last."
        } else {
            "暂时读不到用量。请选择本次可以使用多久。"
        }
        if (limitText == null) return unavailableText
        val limitLine = if (english) "Daily limit: $limitText. " else "每日上限：$limitText。"
        return "$limitLine $unavailableText"
    }

    private fun formatMinutes(millis: Long): String {
        val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
        val hours = totalMinutes / 60L
        val rest = totalMinutes % 60L
        return when {
            hours > 0L && rest > 0L -> "${hours}h ${rest}m"
            hours > 0L -> "${hours}h"
            else -> "${rest}m"
        }
    }

}
