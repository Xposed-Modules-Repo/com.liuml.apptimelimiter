package com.liuml.apptimelimiter.security

import java.time.LocalDate

/**
 * 最近 N 天的家长验证账本汇总（只读统计）。
 *
 * 语义边界（别在这里改口径）：
 * - 这里**只**统计“申请解锁”和“批准并生效”的次数；每日上限（`dailyLimit()`）与配额滚日清零完全不受影响，
 *   账本窗口只影响界面展示，不参与任何放行判定。
 * - 天数以**写入当时的本地日期字符串**为准（`ParentAuthStore.dayAt` 用系统时区把墙上时间转成 `LocalDate`）。
 *   窗口归属因此与时区无关：时区变了，旧记录仍在它当时所属的那一天，不会被“平移”到相邻日期。
 * - 历史不完整时必须报“未知”而不是 0：`requestsStartDay` 为空表示这份安装从未记录过申请日（老数据），
 *   批准侧的已知下界取 `approvalsByDay` 里最早的日期（超 400 天被裁剪也属“更早未知”）。
 *   调用方据此显示 `≥N`，不得把未知当 0。
 */
object ParentAuthLedgerPolicy {

    /** 账本窗口长度：含今天在内的 31 个自然日。 */
    const val WINDOW_DAYS = 31

    /**
     * @param requests 窗口内申请解锁的次数（只统计已知日）
     * @param approvals 窗口内批准生效的次数（只统计已知日）
     * @param unknownRequestDays 窗口内“没有申请记录可依据”的天数
     * @param unknownApprovalDays 窗口内“没有批准记录可依据”的天数
     */
    data class Report(
        val windowDays: Int,
        val requests: Int,
        val approvals: Int,
        val unknownRequestDays: Int,
        val unknownApprovalDays: Int,
    ) {
        /** 至少有一天没法核对 → 界面必须写成 `≥N`。 */
        val requestsAreLowerBound: Boolean get() = unknownRequestDays > 0
        val approvalsAreLowerBound: Boolean get() = unknownApprovalDays > 0
    }

    /** 窗口内的自然日，老的在前、今天在最后（`windowDays` 天，含今天）。 */
    fun window(today: LocalDate, windowDays: Int = WINDOW_DAYS): List<LocalDate> {
        require(windowDays > 0) { "windowDays must be positive" }
        return (windowDays - 1 downTo 0).map { today.minusDays(it.toLong()) }
    }

    /** 汇总最近 [windowDays] 天；`today` 由调用方传入，便于测试跨月、跨年与时区切换。 */
    fun report(
        today: LocalDate,
        requestsByDay: Map<String, Int>,
        requestsStartDay: String?,
        approvalsByDay: Map<String, Int>,
        windowDays: Int = WINDOW_DAYS,
    ): Report {
        val requestStart = parseDay(requestsStartDay)
        val approvalStart = approvalsByDay.keys.mapNotNull(::parseDay).minOrNull()
        var requests = 0
        var approvals = 0
        var unknownRequestDays = 0
        var unknownApprovalDays = 0
        for (day in window(today, windowDays)) {
            val key = day.toString()
            // 未知优先：即使某天恰好有计数，只要它早于已知起点就不可能完整，仍按未知处理。
            if (requestStart == null || day < requestStart) {
                unknownRequestDays++
            } else {
                requests += requestsByDay[key]?.coerceAtLeast(0) ?: 0
            }
            if (approvalStart == null || day < approvalStart) {
                unknownApprovalDays++
            } else {
                approvals += approvalsByDay[key]?.coerceAtLeast(0) ?: 0
            }
        }
        return Report(windowDays, requests, approvals, unknownRequestDays, unknownApprovalDays)
    }

    /** 只接受 `LocalDate.toString()` 形态的键，坏数据视为“没有记录”，不抛。 */
    fun parseDay(key: String?): LocalDate? {
        if (key.isNullOrBlank()) return null
        return runCatching { LocalDate.parse(key) }.getOrNull()
    }
}
