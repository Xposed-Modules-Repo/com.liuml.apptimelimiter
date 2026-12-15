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
    fun evaluate(snapshot: NonRootRuleSnapshot): NonRootRuleDecision {
        val unified = RuleDecisionSnapshot(
            scheduleBlocked = snapshot.scheduleBlocked,
            cooldownRemainingMillis = snapshot.cooldownRemainingMillis,
            appDailyRemainingMillis = remaining(snapshot.appDailyLimitMillis, snapshot.appDailyUsedMillis)
                .takeIf { snapshot.appDailyEnabled },
            appPerLaunchRemainingMillis = remaining(snapshot.appPerSessionLimitMillis, snapshot.sessionUsedMillis)
                .let { maxOf(it, snapshot.activeExtensionRemainingMillis.takeUnless { snapshot.grouped } ?: 0L) }
                .takeIf { snapshot.appPerSessionEnabled },
            groupDailyRemainingMillis = remaining(snapshot.groupDailyLimitMillis, snapshot.groupDailyUsedMillis)
                .takeIf { snapshot.groupDailyEnabled },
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
                reachedKinds = unified.reachedKinds,
                grouped = unified.grouped,
                dailyLaunchLimitReached = unified.dailyLaunchLimitReached,
                dailyLaunchUsed = unified.dailyLaunchUsed,
                dailyLaunchLimit = unified.dailyLaunchLimit,
                planRemainingMillis = unified.planRemainingMillis ?: 0L,
            )
        )
        val blockingReason = when ((gateDecision as? GateDecision.Block)?.reason) {
            LimitBlockReason.SCHEDULE -> NonRootBlockReason.SCHEDULE
            LimitBlockReason.COOLDOWN -> NonRootBlockReason.COOLDOWN
            LimitBlockReason.QUOTA -> NonRootBlockReason.QUOTA
            LimitBlockReason.DAILY_LAUNCH_LIMIT -> NonRootBlockReason.DAILY_LAUNCH_LIMIT
            null -> if (unified.primaryReason != null) NonRootBlockReason.SESSION_PLAN else null
        }
        return NonRootRuleDecision(
            blockingReason = blockingReason,
            reachedKinds = unified.reachedKinds,
            nextThresholdMillis = unified.nextThresholdMillis,
            sessionPlanAllowed = blockingReason == null,
            sessionPlanIsNextThreshold = unified.planIsNextThreshold,
            restrictionSnapshot = unified,
        )
    }

    private fun remaining(limitMillis: Long, usedMillis: Long): Long =
        QuotaBoundaryPolicy.normalizeRemainingMillis(limitMillis - usedMillis)
}

object NonRootLimitHitPolicy {
    fun shouldRecord(
        reason: NonRootBlockReason,
        quotaIncidentIsNew: Boolean,
        scheduleIncidentIsNew: Boolean,
    ): Boolean = when (reason) {
        NonRootBlockReason.QUOTA -> quotaIncidentIsNew
        NonRootBlockReason.SCHEDULE -> scheduleIncidentIsNew
        NonRootBlockReason.COOLDOWN,
        NonRootBlockReason.SESSION_PLAN,
        -> false
        NonRootBlockReason.DAILY_LAUNCH_LIMIT -> quotaIncidentIsNew
    }
}
