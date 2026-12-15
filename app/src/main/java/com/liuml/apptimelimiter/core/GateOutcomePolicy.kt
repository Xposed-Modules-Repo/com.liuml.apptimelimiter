package com.liuml.apptimelimiter.core

/**
 * 判定顺序的唯一真源（S01–S17）。
 *
 * 阶段名与编号逐行对应 `docs/audit-20261119/A1-管控优先级-方案.md` §6.2 的表：Hook 的
 * `onActivityResumed` 每 resume 一次就跑一遍这张表，非 Root 的 `evaluateRule` 是同一张表的
 * 另一份实现。**这张表就是"为什么被拦"的唯一答案**，页面文案、账本归因、按钮可见性都应从
 * 这里派生，而不是各处自己再拼一套 if。
 *
 * 设计约束（照 §6.1）：
 * - 纯函数，无 Android 依赖，不读时钟、不读 SharedPreferences、不写日志；
 * - [GateDecision.Block.startsCooldown] **只在"因额度被强制退出"时为 true**（P0-1：启动次数
 *   耗尽、计划到期、时段退出都不起冷却）；
 * - 先决阶段（S01–S12）放行时给出 [GateNotice]，让页面能解释"这次为什么没判"（B01–B05 的
 *   目标态），而不是静默 return。
 */
enum class GateStage(
    /** §6.2 表里的阶段编号，诊断日志直接用它定位。 */
    val code: String,
) {
    /** S01 生命周期 / 重复 resume。 */
    LIFECYCLE_REENTRY("S01"),

    /** S02 读取规则（`readRule(reloadFallback = true)`）。 */
    RULE_READ("S02"),

    /** S03 刷新临时家长授权。 */
    PARENT_OVERRIDE_REFRESH("S03"),

    /** S04 模式让位（规则的保护模式不是 XPOSED）。 */
    MODE_YIELD("S04"),

    /** S05 番茄租约 + 专注阻断（先于 PIN 与所有额度）。 */
    POMODORO_LEASE("S05"),

    /** S06 统一决策页显示期间不判定。 */
    UNIFIED_GATE("S06"),

    /** S07 总开关。 */
    MASTER_SWITCH("S07"),

    /** S08 运行时重置（规则/分组/成员代次变化）。 */
    RUNTIME_RESET("S08"),

    /** S09 打开前门禁收尾。 */
    PRE_OPEN_COMPLETION("S09"),

    /** S10 休息后开启新的单次轮次。 */
    PER_LAUNCH_CYCLE_RESTART("S10"),

    /** S11 启动计数。 */
    LAUNCH_COUNT("S11"),

    /** S12 家长控制会话接管界面。 */
    PARENT_SESSION("S12"),

    /** S13 硬门禁（时段 → 冷却 → 额度 → 次数之外的额度类）。 */
    HARD_GATE("S13"),

    /** S14 每日启动次数前置闸（历史上跑在 gate 之后，B06 要求并进同一张表）。 */
    DAILY_LAUNCH_PRECHECK("S14"),

    /** S15 计时起点与剩余量。 */
    TIMING("S15"),

    /** S16 边界定时器（时段边界、午夜、组用量同步）。 */
    BOUNDARY_TIMERS("S16"),

    /** S17 使用计划挂起 / 恢复 / 到期。 */
    SESSION_PLAN("S17"),
    ;

    /** 只有这两个阶段会产出 `Block`；其余阶段最多给出"注意"。 */
    val isEnforcementStage: Boolean
        get() = this == HARD_GATE || this == DAILY_LAUNCH_PRECHECK
}

/**
 * 放行时的解释（B01–B05 的显式值）。
 *
 * 这些不是"拦截"，因此不占用 [LimitBlockReason]；但它们必须可区分——否则"这次没判"和
 * "这次判了但放行"在日志与页面里长得一样，真机只能靠猜。
 */
enum class GateNotice {
    /** S01 同一次 resume 已经处理过。 */
    DUPLICATE_RESUME,

    /** S02 规则刚被重新读取（本次不判定）。 */
    RULE_RELOADED,

    /** S03 这一轮刷新过临时家长授权。 */
    PARENT_OVERRIDE_REFRESHED,

    /** S04 规则让位给了另一种保护模式。 */
    MODE_YIELDED,

    /** S05 番茄专注阻断（或租约未确认）。 */
    POMODORO_FOCUS,

    /** S06 统一决策页正在显示，门禁期间不判定（B01）。 */
    UNIFIED_GATE_DEFERRED,

    /** S07 规则未启用 / 没有规则。 */
    MASTER_DISABLED,

    /** S08 这一轮重置过运行时。 */
    RUNTIME_RESET,

    /** S09 打开前门禁刚收尾。 */
    PRE_OPEN_COMPLETED,

    /** S10 开启了新的单次轮次。 */
    PER_LAUNCH_CYCLE_RESTARTED,

    /** S11 记了一次启动计数。 */
    LAUNCH_COUNT_RECORDED,

    /** S12 家长会话接管（B02：显式挂起，而不是"跳过整段"）。 */
    PARENT_SESSION_SUSPENDED,

    /** S17 计划已到期且没有其它限制：静默退出，不记 limitHit、不起冷却。 */
    SESSION_PLAN_EXPIRED,

    /** S15/S16：没有阻断证据，交给计时与边界定时器。 */
    NO_BLOCKING_EVIDENCE,
}

/**
 * 一次判定的输入。
 *
 * 字段按 §6.2 表的"输入列"取，**不发明新输入**：先决阶段（S01–S12）用布尔事实，硬门禁（S13）
 * 与 `RuleDecisionSnapshot.gate` 同一组输入，S14 用启动次数三元组，S17 用计划状态。
 * 调用方负责把"这一刻的事实"翻译成这些字段，策略不读任何外部状态。
 */
data class GateRequest(
    /** S01 同一 Activity 的重复 resume（`ExitReentryPolicy` 已经判定为 IGNORE/REJECT）。 */
    val duplicateResume: Boolean = false,
    /** S02 `readRule(reloadFallback = true)` 是否拿到了可用规则。 */
    val ruleLoaded: Boolean = true,
    /** S03 `refreshTemporaryParentOverride` 这一轮改写过授权。 */
    val parentOverrideRefreshed: Boolean = false,
    /** S04 规则的保护模式不是当前宿主（模式让位）。 */
    val modeYielded: Boolean = false,
    /** S05 番茄租约有效且当前应用被专注名单阻断。 */
    val pomodoroFocusBlocked: Boolean = false,
    /** S06 统一决策页正在显示。 */
    val unifiedGateActive: Boolean = false,
    /** S07 `rule.enabled`。 */
    val masterEnabled: Boolean = true,
    /** S08 `applyRuntimeChange` 这一轮重置过运行时。 */
    val runtimeReset: Boolean = false,
    /** S09 打开前门禁刚刚收尾。 */
    val preOpenCompleted: Boolean = false,
    /** S10 休息结束，开启了新的单次轮次。 */
    val perLaunchCycleRestarted: Boolean = false,
    /** S11 这一轮记了一次启动计数。 */
    val launchCounted: Boolean = false,
    /** S12 家长控制会话正在接管界面。 */
    val parentSessionActive: Boolean = false,

    /** S13 时段阻断。 */
    val scheduleBlocked: Boolean = false,
    /** S13 已有冷却的剩余时长（毫秒；0 = 无冷却）。 */
    val cooldownRemainingMillis: Long = 0L,
    /** S13 已经到达的额度种类（与 `RuleDecisionSnapshot.reachedKinds` 同源）。 */
    val reachedKinds: Set<QuotaKind> = emptySet(),
    /** 组员只执行分组规则：个人每日 / 单次 / 启动次数一律不参与（T05）。 */
    val grouped: Boolean = false,

    /** S14 每日启动次数是否已达上限（调用方按 T05 已排除组员）。 */
    val dailyLaunchLimitReached: Boolean = false,
    /** S14 今日已用启动次数（`null` = 不可读，绝不等于 0）。 */
    val dailyLaunchUsed: Int? = null,
    /** S14 每日启动次数上限（`null` = 未配置）。 */
    val dailyLaunchLimit: Int? = null,

    /** S17 计划是否处于激活状态。 */
    val planActive: Boolean = false,
    /** S17 计划剩余时长（毫秒；`<= 0` 表示已到期）。 */
    val planRemainingMillis: Long = 0L,
)

/**
 * 判定结果。
 *
 * [Block.startsCooldown] 是"这次是否**允许**起冷却"，不是"冷却已经起来了"：
 * 真正认领还要过 [ForceExitReasonPolicy]（活动延时窗口 / 仍可买延时都会推迟，§10.5）。
 */
sealed interface GateDecision {
    /** 没有任何阶段要求拦截，也没有需要解释的注意。 */
    data object Allow : GateDecision

    /** 放行，但有一个值得解释的原因（先决阶段早退、计划静默到期等）。 */
    data class AllowWithNotice(val reason: GateNotice) : GateDecision

    /** 拦截。 */
    data class Block(
        /** 做出这个决定的阶段（`S13` 或 `S14`）。 */
        val stage: GateStage,
        /** 唯一"为什么被拦"的原因，页面与账本都从它派生。 */
        val reason: LimitBlockReason,
        /** 这次是否允许起冷却：只有额度（QUOTA）为 true。 */
        val startsCooldown: Boolean,
        /** 是否记一次 limitHit（计划静默到期不算，见 B5）。 */
        val limitHitEligible: Boolean = true,
        /** gate 之后还能不能进使用计划（§7 的 `sessionPlanAllowed`）。 */
        val sessionPlanAllowed: Boolean = false,
    ) : GateDecision
}

/**
 * 冻结期冷却认领（§6.5 B1 + §10.5）。
 *
 * 三个条件缺一不可：因额度被强制退出、此刻没有活动延时窗口、也没有可买的延时。
 * 两个"不认领"的原因分开记（[ForceExitDeferReason]），窗口优先于可买。
 */
sealed interface CooldownClaim {
    /** 不起冷却（次数/时段/计划退出、已有冷却、冷却没配置）。 */
    data object None : CooldownClaim

    /** 有理由推迟：不写 `handled`，当天还能再起一次。 */
    data class Hold(val reason: ForceExitDeferReason, val capped: Boolean = false) : CooldownClaim

    /** 认领冷却。 */
    data class Claim(val durationMillis: Long) : CooldownClaim
}

object GateOutcomePolicy {
    /**
     * 按 S01–S17 的顺序判定。顺序不可换：先决阶段（S01–S12）先于任何额度判断，因为"这次根本
     * 没轮到判定"必须能和"判了但没到限"区分开。
     *
     * 方案 §6.1 里写的 `resolve(...) → GateOutcome` 已并入这里的 `decide(...) → GateDecision`：
     * 不另建 `GateOutcome` 类型，避免两个同义名字各自演化（原 `sessionPlanAllowed` /
     * `limitHitEligible` 两个字段落在 [GateDecision.Block] 上）。
     */
    fun decide(request: GateRequest): GateDecision = when {
        request.duplicateResume -> GateDecision.AllowWithNotice(GateNotice.DUPLICATE_RESUME)
        !request.ruleLoaded -> GateDecision.AllowWithNotice(GateNotice.RULE_RELOADED)
        request.parentOverrideRefreshed -> GateDecision.AllowWithNotice(GateNotice.PARENT_OVERRIDE_REFRESHED)
        request.modeYielded -> GateDecision.AllowWithNotice(GateNotice.MODE_YIELDED)
        request.pomodoroFocusBlocked -> GateDecision.AllowWithNotice(GateNotice.POMODORO_FOCUS)
        request.unifiedGateActive -> GateDecision.AllowWithNotice(GateNotice.UNIFIED_GATE_DEFERRED)
        !request.masterEnabled -> GateDecision.AllowWithNotice(GateNotice.MASTER_DISABLED)
        request.runtimeReset -> GateDecision.AllowWithNotice(GateNotice.RUNTIME_RESET)
        request.preOpenCompleted -> GateDecision.AllowWithNotice(GateNotice.PRE_OPEN_COMPLETED)
        request.perLaunchCycleRestarted -> GateDecision.AllowWithNotice(GateNotice.PER_LAUNCH_CYCLE_RESTARTED)
        request.launchCounted -> GateDecision.AllowWithNotice(GateNotice.LAUNCH_COUNT_RECORDED)
        request.parentSessionActive -> GateDecision.AllowWithNotice(GateNotice.PARENT_SESSION_SUSPENDED)
        request.scheduleBlocked -> block(GateStage.HARD_GATE, LimitBlockReason.SCHEDULE)
        request.cooldownRemainingMillis > 0L -> block(GateStage.HARD_GATE, LimitBlockReason.COOLDOWN)
        quotaReached(request) -> block(GateStage.HARD_GATE, LimitBlockReason.QUOTA)
        openLimitReached(request) -> block(GateStage.DAILY_LAUNCH_PRECHECK, LimitBlockReason.DAILY_LAUNCH_LIMIT)
        planExpired(request) -> GateDecision.AllowWithNotice(GateNotice.SESSION_PLAN_EXPIRED)
        else -> GateDecision.AllowWithNotice(GateNotice.NO_BLOCKING_EVIDENCE)
    }

    /**
     * 额度是否到限。启动次数不算"额度"：它有自己的阶段（S14）与自己的冷却语义。
     * 组员态下个人额度已经暂停，调用方传 `reachedKinds` 时本就该是空的（T05）——这里再做一次
     * 防御，避免组员的个人额度因为上报口径漂移而复活。
     */
    fun quotaReached(request: GateRequest): Boolean =
        request.reachedKinds.any { it != QuotaKind.APP_DAILY_LAUNCH }

    /** S14：每日启动次数是否到限。组员只有分组规则，个人启动上限一律不生效（T05）。 */
    fun openLimitReached(request: GateRequest): Boolean {
        if (request.grouped) return false
        if (QuotaKind.APP_DAILY_LAUNCH in request.reachedKinds) return true
        if (request.dailyLaunchLimitReached) return true
        val used = request.dailyLaunchUsed ?: return false
        val limit = request.dailyLaunchLimit ?: return false
        // 上限 <= 0 是"没配置"而不是"已经用完"，否则 0/0 会把所有人拦在门外。
        if (limit <= 0) return false
        return used >= limit
    }

    /** S17：计划激活且剩余量归零即为到期。 */
    fun planExpired(request: GateRequest): Boolean =
        request.planActive && request.planRemainingMillis <= 0L

    /**
     * 冻结期冷却认领的单一入口（§6.5 B1 的 `cooldownClaim`）。
     *
     * 与 [ForceExitReasonPolicy.decide] 同源：本函数只负责"这个 reason 是不是额度退出"和把结果
     * 翻译成 [CooldownClaim]，判定细节不在这里复制第二份。
     *
     * `extensionPurchasable` 的取值必须来自 [ExtensionOfferPolicy.purchasable]（"现在还能不能买"
     * 的唯一判据），不要在调用点自己拼 `remainingCount > 0`——次数不可读时那样写会让冷却误起。
     */
    fun cooldownClaim(
        reason: LimitBlockReason?,
        newlyBlocked: Boolean,
        configuredDurationMillis: Long,
        existingRemainingMillis: Long,
        extensionWindowActive: Boolean,
        extensionPurchasable: Boolean,
        unknownHeldToday: Boolean = false,
    ): CooldownClaim {
        val quotaExit = reason == LimitBlockReason.QUOTA
        val outcome = ForceExitReasonPolicy.decide(
            blockStage = if (quotaExit) GateStage.HARD_GATE else null,
            startsCooldown = newlyBlocked && quotaExit,
            configuredDurationMillis = configuredDurationMillis,
            existingRemainingMillis = existingRemainingMillis,
            extensionWindowActive = extensionWindowActive,
            extensionPurchasable = extensionPurchasable,
            unknownHeldToday = unknownHeldToday,
        )
        return when (outcome) {
            ForceExitCooldown.NoCooldown -> CooldownClaim.None
            is ForceExitCooldown.DeferCooldown -> CooldownClaim.Hold(outcome.reason, capped = false)
            is ForceExitCooldown.ClaimByHeld -> CooldownClaim.Hold(outcome.reason, capped = outcome.capped)
            is ForceExitCooldown.ClaimCooldown -> CooldownClaim.Claim(outcome.durationMillis)
        }
    }

    private fun block(stage: GateStage, reason: LimitBlockReason): GateDecision.Block =
        GateDecision.Block(
            stage = stage,
            reason = reason,
            startsCooldown = reason == LimitBlockReason.QUOTA,
            limitHitEligible = true,
            sessionPlanAllowed = false,
        )
}
