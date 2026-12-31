package com.liuml.apptimelimiter.nonroot

import com.liuml.apptimelimiter.core.GateDecision
import com.liuml.apptimelimiter.core.GateOutcomePolicy
import com.liuml.apptimelimiter.core.GateRequest
import com.liuml.apptimelimiter.core.LimitBlockReason
import com.liuml.apptimelimiter.core.QuotaBoundaryPolicy
import com.liuml.apptimelimiter.core.QuotaKind
import com.liuml.apptimelimiter.core.RuleDecisionSnapshot

enum class NonRootBlockReason {
    SCHEDULE,
    COOLDOWN,
    QUOTA,
    DAILY_LAUNCH_LIMIT,
    SESSION_PLAN,
}

data class NonRootRuleSnapshot(
    val scheduleBlocked: Boolean,
    val cooldownRemainingMillis: Long,
    val appDailyEnabled: Boolean,
    val appDailyUsedMillis: Long,
    val appDailyLimitMillis: Long,
    val appPerSessionEnabled: Boolean,
    val appPerSessionLimitMillis: Long,
    val groupDailyEnabled: Boolean,
    val groupDailyUsedMillis: Long,
    val groupDailyLimitMillis: Long,
    val groupPerSessionEnabled: Boolean,
    val groupPerSessionLimitMillis: Long,
    val sessionUsedMillis: Long,
    val groupSessionUsedMillis: Long = sessionUsedMillis,
    val planActive: Boolean,
    val planRemainingMillis: Long,
    val grouped: Boolean = false,
    val dailyLaunchLimitReached: Boolean = false,
    val dailyLaunchUsed: Int? = null,
    val dailyLaunchLimit: Int? = null,
    val activeExtensionRemainingMillis: Long = 0L,
    val groupDailyUsageComplete: Boolean = true,
)

data class NonRootRuleDecision(
    val blockingReason: NonRootBlockReason?,
    val reachedKinds: Set<QuotaKind>,
    val nextThresholdMillis: Long?,
    val sessionPlanAllowed: Boolean,
    val sessionPlanIsNextThreshold: Boolean,
    val restrictionSnapshot: RuleDecisionSnapshot = RuleDecisionSnapshot(),
) {
    val persistentReason: LimitBlockReason?
        get() = when (blockingReason) {
            NonRootBlockReason.SCHEDULE -> LimitBlockReason.SCHEDULE
            NonRootBlockReason.COOLDOWN -> LimitBlockReason.COOLDOWN
            NonRootBlockReason.QUOTA -> LimitBlockReason.QUOTA
            NonRootBlockReason.DAILY_LAUNCH_LIMIT -> LimitBlockReason.DAILY_LAUNCH_LIMIT
            NonRootBlockReason.SESSION_PLAN, null -> null
        }
}

object NonRootRuleEvaluator {
    fun evaluate(snapshot: NonRootRuleSnapshot, checkDailyLaunch: Boolean = true): NonRootRuleDecision {
        val unified = RuleDecisionSnapshot(
            scheduleBlocked = snapshot.scheduleBlocked,
            cooldownRemainingMillis = snapshot.cooldownRemainingMillis,
            appDailyRemainingMillis = remaining(snapshot.appDailyLimitMillis, snapshot.appDailyUsedMillis)
                .takeIf { snapshot.appDailyEnabled },
            appPerLaunchRemainingMillis = remaining(snapshot.appPerSessionLimitMillis, snapshot.sessionUsedMillis)
                .let { maxOf(it, snapshot.activeExtensionRemainingMillis.takeUnless { snapshot.grouped } ?: 0L) }
                .takeIf { snapshot.appPerSessionEnabled },
            groupDailyRemainingMillis = remaining(snapshot.groupDailyLimitMillis, snapshot.groupDailyUsedMillis)
                .takeIf { snapshot.groupDailyEnabled && (snapshot.groupDailyUsageComplete || it == 0L) },
            groupDailyUsagePending = snapshot.groupDailyEnabled && !snapshot.groupDailyUsageComplete &&
                snapshot.groupDailyUsedMillis < snapshot.groupDailyLimitMillis,
            availabilityKnown = !snapshot.groupDailyEnabled || snapshot.groupDailyUsageComplete ||
                snapshot.groupDailyUsedMillis >= snapshot.groupDailyLimitMillis,
            groupPerLaunchRemainingMillis = remaining(snapshot.groupPerSessionLimitMillis, snapshot.groupSessionUsedMillis)
                .let { maxOf(it, snapshot.activeExtensionRemainingMillis.takeIf { snapshot.grouped } ?: 0L) }
                .takeIf { snapshot.groupPerSessionEnabled },
            planRemainingMillis = snapshot.planRemainingMillis.takeIf { snapshot.planActive },
            grouped = snapshot.grouped,
            dailyLaunchLimitReached = snapshot.dailyLaunchLimitReached,
            dailyLaunchUsed = snapshot.dailyLaunchUsed,
            dailyLaunchLimit = snapshot.dailyLaunchLimit,
        )
        // S01–S17 come from one policy; this evaluator only maps the verdict.
        val gateDecision = GateOutcomePolicy.decide(
            GateRequest(
                ruleLoaded = true,
                scheduleBlocked = unified.scheduleBlocked,
                cooldownRemainingMillis = unified.cooldownRemainingMillis,
                reachedKinds = if (checkDailyLaunch) unified.reachedKinds else unified.reachedKinds - QuotaKind.APP_DAILY_LAUNCH,
                grouped = unified.grouped,
                dailyLaunchLimitReached = checkDailyLaunch && unified.dailyLaunchLimitReached,
                dailyLaunchUsed = unified.dailyLaunchUsed.takeIf { checkDailyLaunch },
                dailyLaunchLimit = unified.dailyLaunchLimit.takeIf { checkDailyLaunch },
                planRemainingMillis = unified.planRemainingMillis ?: 0L,
            )
        )
        val blockingReason = when ((gateDecision as? GateDecision.Block)?.reason) {
            LimitBlockReason.SCHEDULE -> NonRootBlockReason.SCHEDULE
            LimitBlockReason.COOLDOWN -> NonRootBlockReason.COOLDOWN
            LimitBlockReason.QUOTA -> NonRootBlockReason.QUOTA
            LimitBlockReason.DAILY_LAUNCH_LIMIT -> NonRootBlockReason.DAILY_LAUNCH_LIMIT
            null -> if (snapshot.planActive && snapshot.planRemainingMillis <= 0L) NonRootBlockReason.SESSION_PLAN else null
        }
        // Keep full launch-count evidence for an independent hard block. It still informs
        // extension eligibility and display when a schedule, cooldown or quota already blocks.
        val visible = if (!checkDailyLaunch && unified.dailyLaunchLimitReached &&
            (blockingReason == null || blockingReason == NonRootBlockReason.SESSION_PLAN)
        ) unified.copy(dailyLaunchLimitReached = false) else unified
        return NonRootRuleDecision(
            blockingReason = blockingReason,
            reachedKinds = visible.reachedKinds,
            nextThresholdMillis = visible.nextThresholdMillis,
            sessionPlanAllowed = blockingReason == null,
            sessionPlanIsNextThreshold = visible.planIsNextThreshold,
            restrictionSnapshot = visible,
        )
    }

    private fun remaining(limitMillis: Long, usedMillis: Long): Long =
        QuotaBoundaryPolicy.normalizeRemainingMillis(limitMillis - usedMillis)
}

object NonRootLimitHitPolicy {
    fun incidentToRecord(
        reason: NonRootBlockReason,
        quotaIncidentId: String,
        newScheduleIncidentToken: String?,
    ): String? = when (reason) {
        NonRootBlockReason.QUOTA -> quotaIncidentId.takeIf(String::isNotBlank)
        NonRootBlockReason.SCHEDULE -> newScheduleIncidentToken?.takeIf(String::isNotBlank)
        NonRootBlockReason.COOLDOWN,
        NonRootBlockReason.SESSION_PLAN,
        NonRootBlockReason.DAILY_LAUNCH_LIMIT,
        -> null
    }
}
