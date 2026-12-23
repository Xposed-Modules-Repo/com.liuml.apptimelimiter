package com.liuml.apptimelimiter.core

import java.time.ZonedDateTime
import java.util.Collections
import java.util.Locale

/**
 * How loudly the decision page must draw one usage row.
 *
 * Three values only: `ui/SessionPlanPanel.kt` branches over them exhaustively, and this module owns
 * the wording rules while the UI owns the colours. An exhausted allowance is [WARNING] plus
 * [UsageLine.depleted], so a louder red needs an explicit UI change rather than a silent enum drift.
 */
enum class UsageEmphasis { NORMAL, WARNING, MISSING }

/**
 * One display row of the decision page.
 *
 * [labelKey] is a resource key, never a rendered sentence: the UI layer owns the wording in every
 * locale. [args] are already formatted values in placeholder order. A value the page could not
 * observe is passed as an empty string rather than a made-up number.
 */
data class UsageLine(
    val labelKey: String,
    val args: List<String> = emptyList(),
    val emphasis: UsageEmphasis = UsageEmphasis.NORMAL,
    /** True when the remaining allowance is zero, i.e. the row explains an active block. */
    val depleted: Boolean = false,
) {
    /** A row that exists only to say "this value is unknown"; never rendered as a zero. */
    val isMissing: Boolean get() = emphasis == UsageEmphasis.MISSING

    companion object {
        const val KEY_UNAVAILABLE = "usage_line_unavailable"

        fun missing(labelKey: String): UsageLine = UsageLine(labelKey, emptyList(), UsageEmphasis.MISSING)
    }
}

/**
 * Every value the decision page may know before it renders one usage row.
 *
 * Null means "not observed". It is never the same as a real zero: an unknown allowance is reported
 * as a missing row, never as an exhausted or an unlimited one.
 */
data class SessionPlanUsageInput(
    val appLabel: String? = null,
    val approvalMode: String? = null,
    val perLaunchUsedMillis: Long? = null,
    val perLaunchLimitMillis: Long? = null,
    val dailyUsedMillis: Long? = null,
    val dailyLimitMillis: Long? = null,
    val groupDailyUsedMillis: Long? = null,
    val groupDailyLimitMillis: Long? = null,
    val groupPerLaunchUsedMillis: Long? = null,
    val groupPerLaunchLimitMillis: Long? = null,
    val cooldownRemainingMillis: Long? = null,
    val nextAvailable: ZonedDateTime? = null,
)

/**
 * Builds the usage rows of the decision page from one [RuleDecisionSnapshot].
 *
 * The remaining allowance always comes from the snapshot itself: this policy never recomputes what
 * the gate already decided, so a page can never contradict the block it explains. Used and limit
 * values only fill the row; when even those are unknown the row is omitted instead of being
 * rendered with an invented number.
 */
object SessionPlanUsagePolicy {
    const val KEY_TARGET = "usage_line_target"
    const val KEY_APPROVAL = "usage_line_approval"
    const val KEY_DAILY = "usage_line_daily"
    const val KEY_GROUP_DAILY = "usage_line_group_daily"
    const val KEY_PER_LAUNCH = "usage_line_per_launch"
    const val KEY_GROUP_PER_LAUNCH = "usage_line_group_per_launch"
    const val KEY_DAILY_LAUNCH = "usage_line_daily_launch"
    const val KEY_COOLDOWN = "usage_line_cooldown"
    const val KEY_SCHEDULE = "usage_line_schedule"
    const val KEY_NEXT_WINDOW = "usage_line_next_window"

    /**
     * A settled fact, not a read failure: no allowance applies to this opening at all.
     *
     * It must never share wording with [UsageLine.KEY_UNAVAILABLE]. Saying "unavailable" here reads
     * like a measurement glitch on a page that otherwise lets the app through, which is the exact
     * fail-open reading this key exists to prevent.
     */
    const val KEY_NO_ALLOWANCE = "usage_line_no_allowance"

    /**
     * "Only the remaining amount is known", so the row must not print a used/limit fraction.
     *
     * A quota row normally reads `used of limit, remaining left`. When either the used value or the
     * limit was never read, that template would render empty slots ("Today:  used of , 10:00 left"),
     * which reads like a rendering bug on a page that is deciding whether to block. This key carries
     * the remaining amount alone (`%1$s`), and the wording lives in strings.xml.
     */
    const val KEY_QUOTA_REMAINING = "usage_line_quota_remaining"

    const val KEY_UNAVAILABLE = UsageLine.KEY_UNAVAILABLE

    /** Consumed share from which a row turns yellow. */
    private const val WARN_AT_PERCENT = 80L

    /** Ordinary protection's restriction snapshot owns exhaustion and the current cooldown. */
    fun restrictionLines(snapshot: RuleDecisionSnapshot, nextAvailable: ZonedDateTime?): List<UsageLine> {
        fun measuredRemaining(measurement: RuleUsageMeasurement?): Long? {
            val used = measurement?.usedMillis ?: return null
            val limit = measurement.limitMillis ?: return null
            return (limit - used).coerceAtLeast(0L)
        }

        val displaySnapshot = snapshot.copy(
            appDailyRemainingMillis = snapshot.appDailyRemainingMillis
                ?: measuredRemaining(snapshot.appDailyMeasurement),
            groupDailyRemainingMillis = snapshot.groupDailyRemainingMillis
                ?: measuredRemaining(snapshot.groupDailyMeasurement).takeUnless { snapshot.groupDailyUsagePending },
        )
        val rows = lines(displaySnapshot, SessionPlanUsageInput(nextAvailable = nextAvailable))
            .filterNot { (it.isMissing && !(snapshot.groupDailyUsagePending && it.labelKey == KEY_GROUP_DAILY)) ||
                it.labelKey == KEY_NO_ALLOWANCE }
        val sessionRemaining = if (snapshot.grouped) {
            snapshot.groupPerLaunchRemainingMillis
        } else {
            snapshot.appPerLaunchRemainingMillis
        }
        if (sessionRemaining != 0L) return rows

        // A verified exhausted session has zero remaining even without a measured used/limit pair.
        val exhausted = UsageLine(KEY_QUOTA_REMAINING, listOf(durationText(0L)), UsageEmphasis.WARNING, depleted = true)
        return (rows + exhausted).distinct()
    }

    /** Fixed order: target, daily, group daily, per launch, group per launch, launches, cooldown, schedule. */
    fun lines(snapshot: RuleDecisionSnapshot, input: SessionPlanUsageInput): List<UsageLine> {
        val lines = ArrayList<UsageLine>(8)

        input.appLabel?.takeIf(String::isNotBlank)?.let { lines += UsageLine(KEY_TARGET, listOf(it)) }
        input.approvalMode?.takeIf(String::isNotBlank)?.let { lines += UsageLine(KEY_APPROVAL, listOf(it)) }

        if (!snapshot.grouped) {
            quotaRow(
                SessionPlanUsagePolicy.KEY_DAILY,
                snapshot.appDailyRemainingMillis,
                input.dailyUsedMillis,
                input.dailyLimitMillis,
                snapshot.appDailyMeasurement,
            )?.let(lines::add)
        }
        if (snapshot.grouped && snapshot.groupDailyUsagePending && snapshot.groupDailyRemainingMillis != 0L) {
            lines += UsageLine.missing(KEY_GROUP_DAILY)
        } else quotaRow(
            KEY_GROUP_DAILY,
            snapshot.groupDailyRemainingMillis,
            input.groupDailyUsedMillis,
            input.groupDailyLimitMillis,
            snapshot.groupDailyMeasurement,
        )?.let(lines::add)
        if (!snapshot.grouped) {
            quotaRow(
                KEY_PER_LAUNCH,
                snapshot.appPerLaunchRemainingMillis,
                input.perLaunchUsedMillis,
                input.perLaunchLimitMillis,
                measurement = null,
            )?.let(lines::add)
        }
        quotaRow(
            KEY_GROUP_PER_LAUNCH,
            snapshot.groupPerLaunchRemainingMillis,
            input.groupPerLaunchUsedMillis,
            input.groupPerLaunchLimitMillis,
            measurement = null,
        )?.let(lines::add)

        if (!snapshot.grouped) {
            // A group member executes only its group rule, so a paused personal cap must stay off screen.
            launchRow(snapshot.dailyLaunchUsed, snapshot.dailyLaunchLimit)?.let(lines::add)
        }

        val cooldown = input.cooldownRemainingMillis ?: snapshot.cooldownRemainingMillis.takeIf { it > 0L }
        cooldown?.takeIf { it > 0L }?.let {
            lines += UsageLine(KEY_COOLDOWN, listOf(durationText(it)), UsageEmphasis.WARNING, depleted = true)
        }

        if (snapshot.scheduleBlocked) {
            lines += UsageLine(KEY_SCHEDULE, emptyList(), UsageEmphasis.WARNING, depleted = true)
            input.nextAvailable?.let { lines += UsageLine(KEY_NEXT_WINDOW, listOf(dateTimeText(it))) }
        }

        // A blank panel cannot tell "no allowance applies" from "the numbers could not be read", so
        // one row always says which of the two it is — and the two must not share wording. An
        // unreadable measurement is [UsageLine.missing]; everything else is the settled fact that
        // nothing limits this opening, which is reported by its own key instead of "unavailable".
        if (lines.isEmpty()) {
            // A per-launch cap whose used/limit were never read produces no row (see quotaRow), so
            // "empty" here must not be read as "nothing limits this opening": the cap is in force, we
            // just cannot describe it. Claiming otherwise is the fail-open reading this guard exists
            // to prevent.
            val personalPerLaunchUnread = !snapshot.grouped &&
                snapshot.appPerLaunchRemainingMillis != null &&
                (input.perLaunchUsedMillis == null || input.perLaunchLimitMillis == null)
            val groupPerLaunchUnread = snapshot.groupPerLaunchRemainingMillis != null &&
                (input.groupPerLaunchUsedMillis == null || input.groupPerLaunchLimitMillis == null)
            val unreadable = !snapshot.availabilityKnown ||
                (snapshot.dailyLaunchLimit != null && snapshot.dailyLaunchUsed == null) ||
                personalPerLaunchUnread ||
                groupPerLaunchUnread
            return listOf(if (unreadable) UsageLine.missing(KEY_UNAVAILABLE) else UsageLine(KEY_NO_ALLOWANCE))
        }
        return Collections.unmodifiableList(lines)
    }

    /** `m:ss` or `h:mm:ss`; locale independent so tests and screenshots never depend on the device. */
    fun durationText(millis: Long): String {
        val totalSeconds = millis.coerceAtLeast(0L) / 1000L
        val seconds = totalSeconds % 60L
        val minutes = (totalSeconds / 60L) % 60L
        val hours = totalSeconds / 3600L
        return if (hours > 0L) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
        }
    }

    /** Local wall-clock time of the next opening, `yyyy-MM-dd HH:mm`. No locale-specific wording. */
    fun dateTimeText(at: ZonedDateTime): String = String.format(
        Locale.ROOT,
        "%04d-%02d-%02d %02d:%02d",
        at.year,
        at.monthValue,
        at.dayOfMonth,
        at.hour,
        at.minute,
    )

    private fun quotaRow(
        labelKey: String,
        remainingMillis: Long?,
        usedMillis: Long?,
        limitMillis: Long?,
        measurement: RuleUsageMeasurement?,
    ): UsageLine? {
        // A null remaining allowance means the cap does not apply to this evaluation (degraded rule,
        // group member, or a disabled capability): there is nothing truthful to show.
        if (remainingMillis == null) return null
        val remaining = remainingMillis.coerceAtLeast(0L)
        val limit = limitMillis ?: measurement?.limitMillis
        // Never derive "used" from `limit - remaining`: the difference is a bound, not a measurement,
        // and printing it would present a number the page never read as a settled fact.
        val used = usedMillis ?: measurement?.usedMillis
        if (used == null || limit == null) {
            // Half a fraction is worse than none: say how much is left and stop there.
            //
            // Only the daily buckets may degrade this way. Their sentence reads "today: used of
            // limit, remaining left", so dropping the fraction leaves a true statement about today.
            // A per-launch row speaks about *this session*; a remaining-only variant would silently
            // change which fact is on screen, so unknown inputs there mean no row at all (the old
            // behaviour) instead of a row that answers a different question.
            if (labelKey != KEY_DAILY && labelKey != KEY_GROUP_DAILY && labelKey != KEY_QUOTA_REMAINING) {
                return null
            }
            return UsageLine(
                labelKey = KEY_QUOTA_REMAINING,
                args = Collections.unmodifiableList(listOf(durationText(remaining))),
                emphasis = emphasisFor(remaining, null),
                depleted = remaining <= 0L,
            )
        }
        return UsageLine(
            labelKey = labelKey,
            args = Collections.unmodifiableList(
                listOf(
                    used?.let(::durationText).orEmpty(),
                    limit?.let(::durationText).orEmpty(),
                    durationText(remaining),
                ),
            ),
            emphasis = emphasisFor(remaining, limit),
            depleted = remaining <= 0L,
        )
    }

    private fun launchRow(used: Int?, limit: Int?): UsageLine? {
        if (used == null || limit == null || limit <= 0) return null
        val emphasis = when {
            used >= limit -> UsageEmphasis.WARNING
            used.toLong() * 100L >= limit.toLong() * WARN_AT_PERCENT -> UsageEmphasis.WARNING
            else -> UsageEmphasis.NORMAL
        }
        return UsageLine(
            KEY_DAILY_LAUNCH,
            Collections.unmodifiableList(listOf(used.toString(), limit.toString())),
            emphasis,
            depleted = used >= limit,
        )
    }

    private fun emphasisFor(remainingMillis: Long, limitMillis: Long?): UsageEmphasis {
        if (remainingMillis <= 0L) return UsageEmphasis.WARNING
        if (limitMillis == null || limitMillis <= 0L) return UsageEmphasis.NORMAL
        val consumed = limitMillis - remainingMillis
        if (consumed <= 0L) return UsageEmphasis.NORMAL
        return if (consumed * 100L >= limitMillis * WARN_AT_PERCENT) UsageEmphasis.WARNING else UsageEmphasis.NORMAL
    }
}
