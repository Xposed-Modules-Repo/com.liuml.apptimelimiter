package com.liuml.apptimelimiter.core

data class UsageReminderDisplay(
    val appLabel: String,
    val todayMillis: Long?,
    val snapshot: RuleDecisionSnapshot,
    val pinRemainingMillis: Long? = null,
)

/** Display only: consumes the same immutable balances used by enforcement. */
object UsageReminderTextPolicy {
    fun milestone(appLabel: String, index: Int, snapshot: RuleDecisionSnapshot,
        scheduleRemainingMillis: Long?, english: Boolean): String {
        val minutes = index * 30
        val title = if (english) "$appLabel · Used $minutes min today" else "$appLabel · 今日累计使用 $minutes 分钟"
        if (!snapshot.availabilityKnown || snapshot.firstReason != null) return title
        val candidates = buildList {
            if (snapshot.grouped) {
                add(Triple(snapshot.groupDailyRemainingMillis, "分组共享额度还剩", "Shared group daily allowance"))
                add(Triple(snapshot.groupPerLaunchRemainingMillis, "分组本轮还可用", "Shared group session allowance"))
            } else {
                add(Triple(snapshot.appDailyRemainingMillis, "今日额度还剩", "Daily allowance"))
                add(Triple(snapshot.appPerLaunchRemainingMillis, "本轮还可用", "Session allowance"))
            }
            add(Triple(snapshot.planRemainingMillis, "本次计划还剩", "Current plan"))
        }
        val (remaining, zh, en) = candidates.filter { (value) ->
            value != null && value > 0L && !QuotaDisplayPolicy.isUnlimited(value)
        }.minByOrNull { checkNotNull(it.first) } ?: return title
        val millis = checkNotNull(remaining)
        if (scheduleRemainingMillis != null && scheduleRemainingMillis <= millis) return title
        val time = duration(millis, english)
        return title + "\n" + if (english) "$en: $time left" else "$zh $time"
    }

    fun message(data: UsageReminderDisplay, english: Boolean): String = buildList {
        data.todayMillis?.takeIf { it >= 0L }?.let {
            add(if (english) "${data.appLabel} · Used today: ${duration(it, true)}"
                else "${data.appLabel} · 今日累计使用 ${duration(it, false)}")
        }
        fun balance(zh: String, en: String, value: Long?) {
            // A sentinel balance (no ceiling / granted grace window) is not a quota: print nothing
            // instead of "24 hours left", which the parent reads as a real, day-long allowance.
            value?.takeIf { it >= 0L && !QuotaDisplayPolicy.isUnlimited(it) }?.let {
                add(if (it == 0L) { if (english) "$en: exhausted" else "$zh：已用完" }
                    else if (english) "$en: ${duration(it, true)} left" else "$zh：还剩 ${duration(it, false)}")
            }
        }
        if (data.pinRemainingMillis != null) {
            balance("临时放行有效时间", "Temporary access", data.pinRemainingMillis)
        } else with(data.snapshot) {
            if (grouped) {
                balance("分组本轮共享额度", "Shared group session allowance", groupPerLaunchRemainingMillis)
                balance("分组今日共享额度", "Shared group daily allowance", groupDailyRemainingMillis)
            } else {
                fun tighter(app: Long?, group: Long?): Pair<Long?, Boolean> =
                    if (group != null && (app == null || group < app)) group to true else app to false
                val session = tighter(appPerLaunchRemainingMillis, groupPerLaunchRemainingMillis)
                val daily = tighter(appDailyRemainingMillis, groupDailyRemainingMillis)
                balance(if (session.second) "分组本轮共享额度" else "本轮可用时间", if (session.second) "Shared group session allowance" else "Session allowance", session.first)
                balance(if (daily.second) "分组今日共享额度" else "今日可用额度", if (daily.second) "Shared group daily allowance" else "Daily allowance", daily.first)
            }
            balance("本次计划时间", "Current plan", planRemainingMillis)
        }
    }.joinToString("\n")

    private fun duration(value: Long, english: Boolean): String = QuotaDisplayPolicy.duration(value, english)
}
