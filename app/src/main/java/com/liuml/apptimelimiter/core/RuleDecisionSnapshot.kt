package com.liuml.apptimelimiter.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

enum class RestrictionReason(val quotaKind: QuotaKind? = null) {
    SCHEDULE, COOLDOWN,
    APP_DAILY(QuotaKind.APP_DAILY), GROUP_DAILY(QuotaKind.GROUP_DAILY),
    APP_PER_LAUNCH(QuotaKind.APP_PER_LAUNCH), GROUP_PER_LAUNCH(QuotaKind.GROUP_PER_LAUNCH),
    APP_DAILY_LAUNCH_LIMIT(QuotaKind.APP_DAILY_LAUNCH),
    SESSION_PLAN,
}

/** Display evidence only; it never participates in gate or quota decisions. */
data class RuleUsageMeasurement(val usedMillis: Long?, val limitMillis: Long?) {
    init {
        require(usedMillis == null || usedMillis >= 0L)
        require(limitMillis == null || limitMillis > 0L)
    }

    companion object {
        fun fromProvider(usedMillis: Long, limitSeconds: Long, minSeconds: Long, maxSeconds: Long): RuleUsageMeasurement? {
            val used = usedMillis.takeIf { it >= 0L }
            val limit = limitSeconds.takeIf {
                it > 0L && it in minSeconds..maxSeconds && it <= Long.MAX_VALUE / 1000L
            }?.times(1000L)
            return if (used == null && limit == null) null else RuleUsageMeasurement(used, limit)
        }
    }
}

/** One evaluation's values, never a cache across callbacks or rule versions. Null means disabled. */
data class RuleDecisionSnapshot(
    val scheduleBlocked: Boolean = false,
    val cooldownRemainingMillis: Long = 0L,
    val appDailyRemainingMillis: Long? = null,
    val appPerLaunchRemainingMillis: Long? = null,
    val groupDailyRemainingMillis: Long? = null,
    val groupPerLaunchRemainingMillis: Long? = null,
    val planRemainingMillis: Long? = null,
    val grouped: Boolean = false,
    val availabilityKnown: Boolean = true,
    val appDailyMeasurement: RuleUsageMeasurement? = null,
    val groupDailyMeasurement: RuleUsageMeasurement? = null,
    val dailyLaunchLimitReached: Boolean = false,
    val dailyLaunchUsed: Int? = null,
    val dailyLaunchLimit: Int? = null,
    val groupDailyUsagePending: Boolean = false,
) {
    private fun quotaRemaining(reason: RestrictionReason): Long? = when (reason) {
        RestrictionReason.APP_DAILY -> appDailyRemainingMillis.takeUnless { grouped }
        RestrictionReason.APP_PER_LAUNCH -> appPerLaunchRemainingMillis.takeUnless { grouped }
        RestrictionReason.GROUP_DAILY -> groupDailyRemainingMillis
        RestrictionReason.GROUP_PER_LAUNCH -> groupPerLaunchRemainingMillis
        RestrictionReason.APP_DAILY_LAUNCH_LIMIT -> null
        else -> null
    }

    val reasons: List<RestrictionReason> = java.util.Collections.unmodifiableList(
        RestrictionReason.values().filter { reason ->
            when (reason) {
                RestrictionReason.SCHEDULE -> scheduleBlocked
                RestrictionReason.COOLDOWN -> cooldownRemainingMillis > 0L
                RestrictionReason.SESSION_PLAN -> planRemainingMillis?.let { it <= 0L } == true
                // A group member executes only its group rule; the personal launch count is paused
                // exactly like the personal daily allowance above.
                RestrictionReason.APP_DAILY_LAUNCH_LIMIT -> dailyLaunchLimitReached && !grouped
                else -> quotaRemaining(reason)?.let { it <= 0L } == true
            }
        },
    )
    /**
     * Single source for the block page title, the detail main reason and the ledger attribution.
     * Everything below (including [reachedKinds]) is derived from this object only.
     */
    val limitReason: LimitReason? = LimitReason.of(reasons)
    /** The first blocking reason in evaluation order. It is not necessarily the displayed one. */
    val firstReason: RestrictionReason? get() = reasons.firstOrNull()
    @Deprecated("Use firstReason or limitReason; the displayed reason is displayReason.",
        ReplaceWith("firstReason"))
    val primaryReason: RestrictionReason? get() = firstReason
    /** A cooldown expiry must not promise access while a daily allowance remains exhausted. */
    val displayReason: RestrictionReason? get() = limitReason?.primary
    val reachedKinds: Set<QuotaKind> get() = limitReason?.reachedKinds ?: emptySet()
    val gate: LimitGateDecision = LimitEnforcementPolicy.evaluate(
        LimitGateSnapshot(scheduleBlocked, cooldownRemainingMillis,
            reachedKinds.any { it != QuotaKind.APP_DAILY_LAUNCH },
            RestrictionReason.APP_DAILY_LAUNCH_LIMIT in reasons),
    )
    val quotaRemainingMillis: Long? = RestrictionReason.values().mapNotNull(::quotaRemaining).minOrNull()
    val nextThresholdMillis: Long? = if (firstReason != null) null else
            listOfNotNull(quotaRemainingMillis, planRemainingMillis).minOrNull()
    val planIsNextThreshold: Boolean = firstReason == null &&
        planRemainingMillis != null &&
        (quotaRemainingMillis == null || planRemainingMillis < checkNotNull(quotaRemainingMillis))
}

/**
 * Why the app becomes usable again at [AvailabilityForecast.availableAt].
 *
 * [messageKey] is the stable hand-off to the UI: the page looks the key up in `strings.xml` and
 * fills in the instant, so no surface has to `when`-switch on this enum and core never owns copy.
 */
enum class AvailabilityReason(val messageKey: String) {
    /** A cooling-off period is running; the allowance itself is already back. */
    COOLDOWN("availability_cooldown"),

    /** The daily (or group daily / daily open) bucket is spent and only the next day clears it. */
    DAILY_RESET("availability_daily_reset"),

    /** The per-launch allowance is spent; the session reset clears it. */
    SESSION_RESET("availability_session_reset"),

    /** Every allowance is available, but the schedule window is closed right now. */
    SCHEDULE("availability_schedule"),
}

/** [availableAt] plus the single blocker that keeps the app closed until then. */
data class AvailabilityForecast(
    val availableAt: ZonedDateTime,
    val reason: AvailabilityReason,
) {
    /** Same key as [reason], exposed here so the page can read "time + key" from one object. */
    val messageKey: String get() = reason.messageKey
}

object RuleAvailabilityPolicy {
    /**
     * A forecast with no further usage. Unknown session/plan reset must never promise a time.
     *
     * [cooldownEndsAtMillis] is the absolute end of the running cooling-off period when the caller
     * has one; it wins over `now + cooldownRemainingMillis` whenever it is later, because a stale
     * snapshot must not promise a reopening the cooldown does not allow (BUG-5).
     */
    fun nextAvailable(
        snapshot: RuleDecisionSnapshot,
        now: ZonedDateTime,
        schedules: List<ScheduleConstraint>,
        sessionResetAt: ZonedDateTime? = null,
        dailyDay: LocalDate? = null,
        cooldownEndsAtMillis: Long? = null,
    ): ZonedDateTime? = forecast(snapshot, now, schedules, sessionResetAt, dailyDay, cooldownEndsAtMillis)?.availableAt

    /**
     * Same contract as [nextAvailable] plus the reason, so the page can say "usable after the
     * cooling-off period" instead of only "available at 07:00".
     *
     * All active blockers must clear: the result is the latest of them, and the reason is the
     * blocker that ends last. When the schedule is what still blocks at that moment the reason
     * becomes [AvailabilityReason.SCHEDULE], because the window — not the allowance — is the
     * remaining obstacle. Ties are resolved in declaration order: COOLDOWN, DAILY_RESET,
     * SESSION_RESET.
     *
     * Candidate set = next schedule window / next-day reset of the daily allowance / the session
     * reset instant / the absolute cooldown end / the next-day reset of the daily open limit. The
     * latest one wins and, by construction, every known blocker has cleared at that instant. A
     * blocker that cannot be modelled yields `null` instead of a guess.
     */
    fun forecast(
        snapshot: RuleDecisionSnapshot,
        now: ZonedDateTime,
        schedules: List<ScheduleConstraint>,
        sessionResetAt: ZonedDateTime? = null,
        dailyDay: LocalDate? = null,
        cooldownEndsAtMillis: Long? = null,
    ): AvailabilityForecast? {
        val reasons = snapshot.reasons
        if (!snapshot.availabilityKnown) return null
        if (RestrictionReason.SESSION_PLAN in reasons) return null
        val sessionBlocked = reasons.any {
            it == RestrictionReason.APP_PER_LAUNCH || it == RestrictionReason.GROUP_PER_LAUNCH
        }
        if (sessionBlocked && sessionResetAt == null) return null
        var candidate = now
        var reason = AvailabilityReason.COOLDOWN
        var blockerKnown = false
        if (snapshot.cooldownRemainingMillis > 0L) {
            candidate = runCatching { now.plusNanos(Math.multiplyExact(snapshot.cooldownRemainingMillis, 1_000_000L)) }
                .getOrNull() ?: return null
            reason = AvailabilityReason.COOLDOWN
            blockerKnown = true
        }
        cooldownEndsAtMillis?.let { endMillis ->
            val absoluteEnd = runCatching { Instant.ofEpochMilli(endMillis).atZone(now.zone) }.getOrNull()
                ?: return null
            if (!blockerKnown || absoluteEnd.isAfter(candidate)) {
                candidate = absoluteEnd
                reason = AvailabilityReason.COOLDOWN
                blockerKnown = true
            }
        }
        if (reasons.any {
                it == RestrictionReason.APP_DAILY || it == RestrictionReason.GROUP_DAILY ||
                    it == RestrictionReason.APP_DAILY_LAUNCH_LIMIT
            } || (snapshot.dailyLaunchLimitReached && !snapshot.grouped)) {
            // Advance from the day the stored bucket belongs to. After a clock rollback the bucket
            // day is later than "now", and now.plusDays(1) would promise the reset a day too early.
            // The daily open limit is a real blocker until the same midnight, so it shares this
            // candidate (a group member's personal limit is paused and must not appear here).
            val bucketDay = dailyDay?.takeIf { it.isAfter(now.toLocalDate()) } ?: now.toLocalDate()
            val midnight = bucketDay.plusDays(1).atStartOfDay(now.zone)
            if (midnight.isAfter(candidate)) {
                candidate = midnight
                reason = AvailabilityReason.DAILY_RESET
                blockerKnown = true
            }
        }
        if (sessionBlocked) {
            val reset = checkNotNull(sessionResetAt)
            if (reset.isAfter(candidate)) {
                candidate = reset
                reason = AvailabilityReason.SESSION_RESET
                blockerKnown = true
            }
        }
        // Re-evaluate at the latest reset, not at the original schedule transition.
        val schedule = ScheduleEvaluator.evaluateAll(schedules, candidate)
        if (snapshot.scheduleBlocked && schedules.isEmpty()) return null
        if (schedule.allowed) return if (blockerKnown) AvailabilityForecast(candidate, reason) else null
        // Keep the availability contract explicit even if transition semantics change later.
        val opening = schedule.nextTransition?.takeIf {
            ScheduleEvaluator.evaluateAll(schedules, it).allowed
        } ?: return null
        return AvailabilityForecast(opening, AvailabilityReason.SCHEDULE)
    }
}

object RestrictionReasonText {
    fun label(reason: RestrictionReason, english: Boolean): String = if (english) when (reason) {
        RestrictionReason.SCHEDULE -> "Outside available hours"
        RestrictionReason.COOLDOWN -> "Cooldown is active"
        RestrictionReason.APP_DAILY -> "App daily allowance exhausted"
        RestrictionReason.GROUP_DAILY -> "Group daily allowance exhausted"
        RestrictionReason.APP_PER_LAUNCH -> "App session allowance exhausted"
        RestrictionReason.GROUP_PER_LAUNCH -> "Group session allowance exhausted"
        RestrictionReason.APP_DAILY_LAUNCH_LIMIT -> "Daily open limit reached"
        RestrictionReason.SESSION_PLAN -> "This session's plan has ended"
    } else when (reason) {
        RestrictionReason.SCHEDULE -> "当前不在可用时段"
        RestrictionReason.COOLDOWN -> "冷却尚未结束"
        RestrictionReason.APP_DAILY -> "个人每日额度已耗尽"
        RestrictionReason.GROUP_DAILY -> "分组每日共享额度已耗尽"
        RestrictionReason.APP_PER_LAUNCH -> "个人单次额度已耗尽"
        RestrictionReason.GROUP_PER_LAUNCH -> "分组单次共享额度已耗尽"
        RestrictionReason.APP_DAILY_LAUNCH_LIMIT -> "今日启动次数已达到上限"
        RestrictionReason.SESSION_PLAN -> "本次使用计划已到期"
    }

    fun details(snapshot: RuleDecisionSnapshot, english: Boolean): String = buildList {
        // The block page title, this list's first line and the ledger attribution all come from
        // the same LimitReason, so a page can never show two competing main reasons.
        snapshot.limitReason?.let { limit ->
            add((if (english) "Main reason: " else "主要原因：") + label(limit.primary, english))
            limit.alsoActive.forEach {
                add((if (english) "Also active: " else "同时生效：") + label(it, english))
            }
        }
        if (!snapshot.grouped) snapshot.appDailyMeasurement?.let {
            add(measurementText(it, if (english) "App daily (system recorded)" else "个人每日（系统记录）", english))
        }
        snapshot.groupDailyMeasurement?.let {
            add(measurementText(it, if (english) "Group daily (shared total)" else "分组每日（共享累计）", english))
        }
        if (snapshot.cooldownRemainingMillis > 0L) {
            add((if (english) "Cooldown remaining: " else "剩余冷却：") + duration(snapshot.cooldownRemainingMillis, english))
        }
        // A paused personal launch counter must not reappear as evidence on a group member's page.
        // An unknown count produces no line at all: printing "unavailable" inside a counter row
        // reads like an allowance the page failed to compute (BUG-3 on the device report), and
        // a row is only evidence when both halves of the fraction are known.
        val launchUsed = snapshot.dailyLaunchUsed
        if (snapshot.dailyLaunchLimit != null && launchUsed != null && !snapshot.grouped) {
            add(if (english) "Daily opens: $launchUsed/${snapshot.dailyLaunchLimit}"
            else "今日启动次数：$launchUsed/${snapshot.dailyLaunchLimit} 次")
        }
    }.joinToString("\n")

    private fun measurementText(measurement: RuleUsageMeasurement, name: String, english: Boolean): String {
        val values = listOfNotNull(
            measurement.usedMillis?.let { (if (english) "used " else "已用 ") + duration(it, english) },
            measurement.limitMillis?.let { (if (english) "allowance " else "额度 ") + duration(it, english) },
        )
        return "$name: ${values.joinToString(" / ")}"
    }

    private fun duration(millis: Long, english: Boolean): String {
        val seconds = millis / 1000L + if (millis % 1000L > 0L) 1L else 0L
        val hours = seconds / 3600L
        val minutes = seconds % 3600L / 60L
        val remainder = seconds % 60L
        return if (english) {
            if (hours > 0L) "${hours}h ${minutes}m ${remainder}s" else "${minutes}m ${remainder}s"
        } else {
            if (hours > 0L) "${hours}小时${minutes}分${remainder}秒" else "${minutes}分${remainder}秒"
        }
    }
}
