package com.liuml.apptimelimiter.core

object OpenUsageTipPolicy {
    const val DEDUP_MILLIS = 30_000L
    const val DISPLAY_MILLIS = 5_000L
    const val HOST_SETTLE_MILLIS = 650L
    fun mayShow(now: Long, last: Long?): Boolean =
        last == null || (now >= last && now - last >= DEDUP_MILLIS)

    fun message(label: String, todayMillis: Long?, remainingMillis: Long?, pin: Boolean, english: Boolean): String {
        fun duration(value: Long): String = QuotaDisplayPolicy.duration(value, english)
        val parts = mutableListOf<String>()
        todayMillis?.takeIf { it >= 0L }?.let {
            parts += if (english) "$label: ${duration(it)} used today" else "今天已使用 $label ${duration(it)}"
        }
        // Same contract as UsageReminderTextPolicy: a sentinel ceiling yields no segment at all.
        remainingMillis?.takeIf { it > 0L && !QuotaDisplayPolicy.isUnlimited(it) }?.let {
            parts += if (english) "${if (pin) "PIN allowance" else "Available time"}: ${duration(it)} left"
                else "${if (pin) "临时放行" else "可用时间"}剩余 ${duration(it)}"
        }
        return parts.joinToString(" · ")
    }
}
