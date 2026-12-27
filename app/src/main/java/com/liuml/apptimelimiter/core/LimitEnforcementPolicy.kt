package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.LimitEnforcementMode

enum class LimitBlockReason {
    SCHEDULE,
    COOLDOWN,
    QUOTA,
    DAILY_LAUNCH_LIMIT,
}

@Deprecated(
    "判定顺序已收敛到 GateOutcomePolicy（S01–S17）的 GateRequest；本类型只保留给旧调用点与展示。",
)
data class LimitGateSnapshot(
    val scheduleBlocked: Boolean,
    val cooldownRemainingMillis: Long,
    val quotaReached: Boolean,
    val dailyLaunchLimitReached: Boolean = false,
)

@Deprecated(
    "判定结论已收敛到 GateOutcomePolicy（S01–S17）的 GateDecision；本类型只保留给旧调用点与展示。",
)
data class LimitGateDecision(
    val blockingReason: LimitBlockReason?,
    val sessionPlanAllowed: Boolean,
    val startsCooldownWhenNewlyBlocked: Boolean,
)

/**
 * 旧的 gate 计算器。
 *
 * **判定顺序的唯一真源已经搬到 [GateOutcomePolicy]**（S01–S17，见
 * `docs/audit-20261119/A1-管控优先级-方案.md` §6.2）：它多了"这件事根本没轮到判定"的阶段、
 * 把启动次数并进同一张表，并且把"要不要起冷却"从 `reason == QUOTA` 升级成
 * [ForceExitReasonPolicy] 的三个条件。
 *
 * 本对象在批 1 接线（B1）之后**只作展示与兼容**：`LimitGateSnapshot`/`LimitGateDecision`
 * 仍被 Hook 与旧测试构造，语义保持不变；新代码一律走 [GateOutcomePolicy.decide] 与
 * [GateOutcomePolicy.cooldownClaim]，不要再往这里加分支。
 */
object LimitEnforcementPolicy {
    fun parseMode(raw: String?): LimitEnforcementMode =
        raw?.let { runCatching { LimitEnforcementMode.valueOf(it) }.getOrNull() }
            ?: LimitEnforcementMode.FORCE_EXIT

    @Deprecated("判定顺序已收敛到 GateOutcomePolicy（S01–S17）；这里只保留给旧调用点。")
    fun firstBlockingReason(
        scheduleBlocked: Boolean,
        cooldownActive: Boolean,
        quotaReached: Boolean,
    ): LimitBlockReason? = evaluate(
        LimitGateSnapshot(
            scheduleBlocked = scheduleBlocked,
            cooldownRemainingMillis = if (cooldownActive) 1L else 0L,
            quotaReached = quotaReached,
        ),
    ).blockingReason

    @Deprecated("判定顺序已收敛到 GateOutcomePolicy（S01–S17）；本函数只保留给旧调用点。")
    fun evaluate(snapshot: LimitGateSnapshot): LimitGateDecision {
        val reason = when {
            snapshot.scheduleBlocked -> LimitBlockReason.SCHEDULE
            snapshot.cooldownRemainingMillis > 0L -> LimitBlockReason.COOLDOWN
            snapshot.quotaReached -> LimitBlockReason.QUOTA
            snapshot.dailyLaunchLimitReached -> LimitBlockReason.DAILY_LAUNCH_LIMIT
            else -> null
        }
        return LimitGateDecision(
            blockingReason = reason,
            sessionPlanAllowed = reason == null,
            startsCooldownWhenNewlyBlocked = reason == LimitBlockReason.QUOTA,
        )
    }

    @Deprecated(
        "冷却认领已收敛到 GateOutcomePolicy.cooldownClaim / ForceExitReasonPolicy（额度 + 无窗口 + 无可买延时）。",
    )
    fun shouldStartCooldown(
        decision: LimitGateDecision,
        newlyBlocked: Boolean,
        configuredDurationMillis: Long,
        existingRemainingMillis: Long,
    ): Boolean =
        decision.startsCooldownWhenNewlyBlocked &&
            newlyBlocked &&
            configuredDurationMillis > 0L &&
            existingRemainingMillis <= 0L

    fun shouldInstallMediaHooks(
        mode: LimitEnforcementMode,
        preOpenGateEnabled: Boolean = false,
    ): Boolean = mode == LimitEnforcementMode.EXTERNAL_BREAK_PAGE || preOpenGateEnabled
}

object ActivityCallbackPolicy {
    fun isCurrent(
        capturedGeneration: Long,
        currentGeneration: Long,
        hostIsCurrent: Boolean,
        hostIsUsable: Boolean,
        exitScheduled: Boolean,
    ): Boolean =
        capturedGeneration == currentGeneration &&
            hostIsCurrent &&
            hostIsUsable &&
            !exitScheduled
}

enum class ExitActivityResumeAction {
    IGNORE_DUPLICATE,
    CONTINUE,
    REJECT_REENTRY,
}

enum class ExitRecoveryAction {
    NO_OP,
    CLEAR_ONLY,
    RECHECK_RESUMED_ACTIVITY,
}

/**
 * Keeps a system app from reopening an untracked Activity while its previous task is being
 * dismissed. System apps are intentionally not process-killed, so lifecycle registration must
 * happen before the pending-exit guard is evaluated.
 */
object ExitReentryPolicy {
    enum class TaskResume { UNCHANGED, REJECT_EXITING_TASK, RECHECK_NEW_TASK }

    fun onTaskScopedExitResume(
        activeExitTaskId: Int?,
        resumedTaskId: Int,
        guardedUntilElapsed: Long?,
        nowElapsed: Long,
    ): TaskResume = when {
        // An unknown task ID cannot release the existing exit hold.
        resumedTaskId < 0 -> TaskResume.UNCHANGED
        activeExitTaskId == resumedTaskId || (guardedUntilElapsed != null && nowElapsed < guardedUntilElapsed) ->
            TaskResume.REJECT_EXITING_TASK
        activeExitTaskId != null -> TaskResume.RECHECK_NEW_TASK
        else -> TaskResume.UNCHANGED
    }

    fun onActivityResumed(
        exitScheduled: Boolean,
        newlyRegistered: Boolean,
    ): ExitActivityResumeAction = when {
        !newlyRegistered -> ExitActivityResumeAction.IGNORE_DUPLICATE
        exitScheduled -> ExitActivityResumeAction.REJECT_REENTRY
        else -> ExitActivityResumeAction.CONTINUE
    }

    fun onRecoveryWindowElapsed(
        exitScheduled: Boolean,
        hasResumedActivity: Boolean,
    ): ExitRecoveryAction = when {
        !exitScheduled -> ExitRecoveryAction.NO_OP
        hasResumedActivity -> ExitRecoveryAction.RECHECK_RESUMED_ACTIVITY
        else -> ExitRecoveryAction.CLEAR_ONLY
    }
}

object RestPagePolicy {
    data class QuotaState(
        val reason: LimitBlockReason,
        val cooldownEndsAtMillis: Long,
    )

    fun quotaState(
        claimedCooldownEndsAtMillis: Long,
        nowMillis: Long,
    ): QuotaState = if (claimedCooldownEndsAtMillis > nowMillis) {
        QuotaState(LimitBlockReason.COOLDOWN, claimedCooldownEndsAtMillis)
    } else {
        QuotaState(LimitBlockReason.QUOTA, 0L)
    }

    fun shouldStartNewPerLaunchCycle(
        mode: LimitEnforcementMode,
        previousReason: LimitBlockReason?,
        cooldownEndsAtMillis: Long,
        nowMillis: Long,
        reachedKinds: Set<QuotaKind>,
    ): Boolean =
        mode == LimitEnforcementMode.EXTERNAL_BREAK_PAGE &&
            previousReason == LimitBlockReason.COOLDOWN &&
            cooldownEndsAtMillis > 0L &&
            nowMillis >= cooldownEndsAtMillis &&
            reachedKinds.any {
                it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH
            }
}
