package com.liuml.apptimelimiter.core

/** Selects a display-only boundary. The enforcement timers own actual expiry. */
internal object LimitTipPolicy {
    const val LEAD_MILLIS = 30_000L
    const val MIN_REMAINING_MILLIS = 5_000L
    const val DISPLAY_MILLIS = 3_000L

    data class Boundary(val reason: RestrictionReason, val remainingMillis: Long) {
        fun text(english: Boolean): String {
            val seconds = (remainingMillis + 999L) / 1_000L
            if (reason == RestrictionReason.SCHEDULE) {
                return if (english) "Blocked period starts in ${seconds}s" else "${seconds} 秒后进入禁止时段"
            }
            val label = when (reason) {
                RestrictionReason.APP_DAILY -> if (english) "Daily allowance" else "今日额度还剩"
                RestrictionReason.GROUP_DAILY -> if (english) "Shared daily allowance" else "分组今日额度还剩"
                RestrictionReason.APP_PER_LAUNCH -> if (english) "Current session" else "本轮还可用"
                RestrictionReason.GROUP_PER_LAUNCH -> if (english) "Shared session" else "分组本轮还可用"
                else -> if (english) "Current plan" else "本次计划还剩"
            }
            return if (english) "$label · ${seconds}s left" else "$label $seconds 秒"
        }
    }

    fun earliest(snapshot: RuleDecisionSnapshot, untilBlocked: Long?): Boundary? {
        if (snapshot.firstReason != null) return null
        val candidates = buildList {
            fun addBoundary(reason: RestrictionReason, value: Long?) {
                if (value != null) add(Boundary(reason, value))
            }
            addBoundary(RestrictionReason.SCHEDULE, untilBlocked)
            if (snapshot.grouped) {
                addBoundary(RestrictionReason.GROUP_DAILY, snapshot.groupDailyRemainingMillis)
                addBoundary(RestrictionReason.GROUP_PER_LAUNCH, snapshot.groupPerLaunchRemainingMillis)
            } else {
                addBoundary(RestrictionReason.APP_DAILY, snapshot.appDailyRemainingMillis)
                addBoundary(RestrictionReason.APP_PER_LAUNCH, snapshot.appPerLaunchRemainingMillis)
            }
            addBoundary(RestrictionReason.SESSION_PLAN, snapshot.planRemainingMillis)
        }
        return candidates.minByOrNull(Boundary::remainingMillis)
    }
}
