package com.liuml.apptimelimiter.core

/**
 * 为什么此刻不能提供延时。每个值都是用户真能遇到的状态；[diagnostic] 冻结，只进日志不进 UI 文案。
 */
enum class ExtensionOfferBlockReason(val diagnostic: String) {
    /** 规则/分组根本没开延时，或单次延时长度为 0。 */
    NOT_CONFIGURED("not_configured"),

    /** 时段已关闭该应用：延时不能突破时段。 */
    SCHEDULE_BLOCKED("schedule_blocked"),

    /** 本次会话计划正在运行，时间由计划分配。 */
    PLAN_ACTIVE("plan_active"),

    /** 冷却进行中，且该规则配置了"延时需先完成冷却"。 */
    COOLDOWN_ACTIVE("cooldown_active"),

    /** 今日延时累计已达上限（`usedTodayMillis >= maxDailyExtensionMillis`）。 */
    DAILY_CAP_REACHED("daily_cap_reached"),

    /** 次数已用完（`remainingCount == 0`）。 */
    COUNT_EXHAUSTED("count_exhausted"),

    /** 次数不可读**且**今日已无额度：两件事都不成立，不能承诺任何延时。 */
    COUNT_UNKNOWN_WITHOUT_DAY_REMAINING("count_unknown_without_day_remaining"),
}

/**
 * 此刻能提供多少延时。
 *
 * 两个字段的"可信度"不同，别混用：
 * - [Available.remainingMillis] 一定是可承诺的具体时长（已按今日上限收敛）；
 * - [Available.remainingCount] 是 `null` 时表示**次数不可读**，不是"次数无限"——调用方不得把它
 *   渲染成"还剩 ∞ 次"，也不得据此判断"还有次数"。
 */
sealed interface ExtensionOffer {
    data class Available(
        /** 这一次最多能加多少毫秒：`min(单次延时, 今日剩余上限)`。 */
        val remainingMillis: Long,
        /** 今日还剩几次；`null` = 不可读，绝不等于"无限"。 */
        val remainingCount: Int?,
    ) : ExtensionOffer

    data class Unavailable(val reason: ExtensionOfferBlockReason) : ExtensionOffer
}

/**
 * "现在还能不能延时、能延多久"的唯一口径（方案 §10.5.1 边界 1/2）。
 *
 * 两个查询刻意分开，不用同一个布尔背两种语义：
 * - [offer] 是**承诺口径**：能承诺多少就写多少；次数不可读时 `remainingCount = null`，不假装知道。
 * - [purchasable] 是**冷却延迟口径**（`GateOutcomePolicy.cooldownClaim` 的 `extensionPurchasable`）：
 *   只要今日还有额度可买，即使次数不可读也算"还能买"——把未知当 0 会让冷却在用户明明还能延时
 *   的时候起来（§10.5.1 明确要求未知视为可买）。
 *
 * 与 [ExtensionClaimPolicy] 的关系：本对象回答"按钮该不该亮、亮着能加多久"，`claim` 回答
 * "管理端答复回来那一刻还准不准"。两者判定顺序一致（未配置 → 时段 → 计划 → 冷却 → 额度），
 * 交叉测试 `stillAvailableThenClaimNeverDisagrees` 钉住"这里说能买，那里就不会说没配额"。
 */
object ExtensionOfferPolicy {

    /**
     * @param extensionConfigured 规则/分组是否开启延时。
     * @param extensionMillis 单次延时长度（毫秒）；`<= 0` 视为未配置。
     * @param usedTodayMillis 今日已用掉的延时总长（不是用量）。
     * @param maxDailyExtensionMillis 今日延时累计上限；`<= 0` 表示不设日上限。
     * @param remainingCount 今日剩余次数；`null` 表示不可读（**不是** 0，也不是无限）。
     * @param cooldownRemainingMillis 现有冷却剩余；0 = 无冷却。
     * @param scheduleAllowed 当前时段是否允许。
     * @param planActive 会话计划是否正在运行。
     * @param extensionRequiresCooldown 该规则是否要求"先完成冷却才能延时"；默认 false（冷却不拦延时）。
     */
    fun offer(
        extensionConfigured: Boolean,
        extensionMillis: Long,
        usedTodayMillis: Long,
        maxDailyExtensionMillis: Long,
        remainingCount: Int?,
        cooldownRemainingMillis: Long,
        scheduleAllowed: Boolean,
        planActive: Boolean,
        extensionRequiresCooldown: Boolean = false,
    ): ExtensionOffer {
        if (!extensionConfigured || extensionMillis <= 0L) {
            return ExtensionOffer.Unavailable(ExtensionOfferBlockReason.NOT_CONFIGURED)
        }
        if (!scheduleAllowed) {
            return ExtensionOffer.Unavailable(ExtensionOfferBlockReason.SCHEDULE_BLOCKED)
        }
        if (planActive) {
            return ExtensionOffer.Unavailable(ExtensionOfferBlockReason.PLAN_ACTIVE)
        }
        if (extensionRequiresCooldown && cooldownRemainingMillis > 0L) {
            return ExtensionOffer.Unavailable(ExtensionOfferBlockReason.COOLDOWN_ACTIVE)
        }
        val usedToday = usedTodayMillis.coerceAtLeast(0L)
        val dayRemaining =
            if (maxDailyExtensionMillis <= 0L) extensionMillis
            else (maxDailyExtensionMillis - usedToday).coerceAtLeast(0L)
        if (dayRemaining <= 0L) {
            // 次数不可读时把"读不到"说出来，别让用户以为是日上限到了。
            val reason =
                if (remainingCount == null) ExtensionOfferBlockReason.COUNT_UNKNOWN_WITHOUT_DAY_REMAINING
                else ExtensionOfferBlockReason.DAILY_CAP_REACHED
            return ExtensionOffer.Unavailable(reason)
        }
        if (remainingCount != null && remainingCount <= 0) {
            return ExtensionOffer.Unavailable(ExtensionOfferBlockReason.COUNT_EXHAUSTED)
        }
        return ExtensionOffer.Available(
            remainingMillis = minOf(extensionMillis, dayRemaining),
            remainingCount = remainingCount,
        )
    }

    /**
     * 冷却延迟判定用的"还能买吗"（§10.5.1 边界 1）。
     *
     * 注意语义差别：次数不可读时这里返回 `true`（用户可能还能买），而 [offer] 的
     * `remainingCount` 仍是 `null`（不承诺具体次数）。两件事分开表达，是为了让冷却既不误伤、
     * 也不把未知当无限次。
     */
    fun purchasable(
        extensionConfigured: Boolean,
        extensionMillis: Long,
        usedTodayMillis: Long,
        maxDailyExtensionMillis: Long,
        remainingCount: Int?,
        cooldownRemainingMillis: Long,
        scheduleAllowed: Boolean,
        planActive: Boolean,
        extensionRequiresCooldown: Boolean = false,
    ): Boolean = offer(
        extensionConfigured = extensionConfigured,
        extensionMillis = extensionMillis,
        usedTodayMillis = usedTodayMillis,
        maxDailyExtensionMillis = maxDailyExtensionMillis,
        remainingCount = remainingCount,
        cooldownRemainingMillis = cooldownRemainingMillis,
        scheduleAllowed = scheduleAllowed,
        planActive = planActive,
        extensionRequiresCooldown = extensionRequiresCooldown,
    ) is ExtensionOffer.Available
}
