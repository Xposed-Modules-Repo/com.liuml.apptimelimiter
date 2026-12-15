package com.liuml.apptimelimiter.core

/**
 * 额度强制退出时要不要认领冷却（§10.5 = A′ + ②）。
 *
 * 规则一句话：**冷却只在"因额度被强制退出、此刻没有活动延时窗口、也没有可买的延时"时认领**，
 * 三个条件缺一不可。三条派生结论（都要写进 `CONTROL_LOGIC.md`）：
 * 1. 冷却触发条件从"额度退出必有"变成"额度退出 且 没有窗口 且 没有可买延时"；
 * 2. "当日延时额度用尽"因此是冷却的**入口之一**，不是空转；
 * 3. 时段退出、启动次数耗尽、计划到期一律 [ForceExitCooldown.NoCooldown]——它们是限制，不是
 *    需要冷静期的"超额"（P0-1）。AGENTS 的"计划到期不得增加限制触发次数或启动冷却"就是这条。
 */
enum class ForceExitDeferReason(
    /** 诊断事件里的 `reason=` 值，冻结：现场 grep 直接靠它。 */
    val diagnostic: String,
) {
    /** 有活动延时窗口：窗口内退出不认领，窗口结束后那次退出才认领（§10.5 C1c）。 */
    ACTIVE_EXTENSION("active_extension"),

    /** 没有窗口，但还能买延时：第一次推迟并记一次计数，第二次强制认领（§10.5.1 边界）。 */
    EXTENSION_AVAILABLE("extension_available"),
}

/** [ForceExitReasonPolicy] 的四种输出，一一对应 §10.5 的四行。 */
sealed interface ForceExitCooldown {
    /** 认领冷却，写 `handled`。 */
    data class ClaimCooldown(
        val durationMillis: Long,
        /**
         * 这次认领是"计数不可读推迟过一次之后"的强制认领：诊断里 `capped=1`，
         * 与第一次的 `capped=0` 区分开。**必须是独立字段**，不许只在 message 里拼字符串。
         */
        val cappedByHeldCounter: Boolean = false,
    ) : ForceExitCooldown

    /** 有活动延迟窗口：完全不调用认领、不写 `handled`。 */
    data class DeferCooldown(val reason: ForceExitDeferReason) : ForceExitCooldown

    /** 无窗口但可买延时：不认领、不写 `handled`，但要落一次"已推迟"计数（上限 1）。 */
    data class ClaimByHeld(val reason: ForceExitDeferReason, val capped: Boolean = false) : ForceExitCooldown

    /** 根本不该起冷却。 */
    data object NoCooldown : ForceExitCooldown
}

object ForceExitReasonPolicy {
    /**
     * @param blockStage 做出拦截决定的阶段：只有 S13 硬门禁的额度退出才可能认领冷却。
     * @param startsCooldown [GateDecision.Block.startsCooldown]，即"这次是否允许起冷却"。
     * @param configuredDurationMillis 规则配置的冷却时长（`<= 0` = 冷却关闭）。
     * @param existingRemainingMillis 已有冷却的剩余时长（`> 0` = 已经跑着，不必再认领）。
     * @param extensionWindowActive 活动延时窗口（谓词：`elapsedRealtime() < extensionGraceUntil`）。
     * @param extensionPurchasable [ExtensionOfferPolicy.stillAvailable] 的结果，与按钮 `enabled` 同源。
     * @param unknownHeldToday 当天是否已经因为"次数不可读"推迟过一次（上限 1）。
     */
    fun decide(
        blockStage: GateStage?,
        startsCooldown: Boolean,
        configuredDurationMillis: Long,
        existingRemainingMillis: Long,
        extensionWindowActive: Boolean,
        extensionPurchasable: Boolean,
        unknownHeldToday: Boolean = false,
    ): ForceExitCooldown = when {
        !startsCooldown -> ForceExitCooldown.NoCooldown
        blockStage != GateStage.HARD_GATE -> ForceExitCooldown.NoCooldown
        existingRemainingMillis > 0L -> ForceExitCooldown.NoCooldown
        configuredDurationMillis <= 0L -> ForceExitCooldown.NoCooldown
        // 窗口优先于"可买"：同一次退出只出一条诊断，先报窗口。
        extensionWindowActive -> ForceExitCooldown.DeferCooldown(ForceExitDeferReason.ACTIVE_EXTENSION)
        extensionPurchasable && unknownHeldToday ->
            ForceExitCooldown.ClaimCooldown(configuredDurationMillis, cappedByHeldCounter = true)
        extensionPurchasable -> ForceExitCooldown.ClaimByHeld(ForceExitDeferReason.EXTENSION_AVAILABLE)
        else -> ForceExitCooldown.ClaimCooldown(configuredDurationMillis)
    }

    /** 便捷入口：直接把 gate 的结论喂进来。 */
    fun decide(
        decision: GateDecision.Block,
        configuredDurationMillis: Long,
        existingRemainingMillis: Long,
        extensionWindowActive: Boolean,
        extensionPurchasable: Boolean,
        unknownHeldToday: Boolean = false,
    ): ForceExitCooldown = decide(
        blockStage = decision.stage,
        startsCooldown = decision.startsCooldown,
        configuredDurationMillis = configuredDurationMillis,
        existingRemainingMillis = existingRemainingMillis,
        extensionWindowActive = extensionWindowActive,
        extensionPurchasable = extensionPurchasable,
        unknownHeldToday = unknownHeldToday,
    )

    /** 只有真正认领时才写冷却记录；推迟/不认领都不写 `handled`。 */
    fun claimsCooldown(outcome: ForceExitCooldown): Boolean = outcome is ForceExitCooldown.ClaimCooldown

    /**
     * 是否要落一次"已推迟"计数。推迟的两种原因都要落：
     * 计数只在"次数不可读"这一条路径上兜底，窗口推迟不需要计数（窗口本身有绝对截止）。
     */
    fun persistsHeldCounter(outcome: ForceExitCooldown): Boolean =
        outcome is ForceExitCooldown.ClaimByHeld ||
            (outcome is ForceExitCooldown.DeferCooldown &&
                outcome.reason == ForceExitDeferReason.EXTENSION_AVAILABLE)

    /** 认领时长（不认领时为 0，供调用方记 `COOLDOWN_STARTED duration=`）。 */
    fun claimedDurationMillis(outcome: ForceExitCooldown): Long =
        (outcome as? ForceExitCooldown.ClaimCooldown)?.durationMillis ?: 0L
}
