package com.liuml.apptimelimiter.update

/**
 * 自动更新检查节流策略。
 *
 * 管理端每次回到前台都会走到 [shouldCheck]，因此这里必须自带间隔：一次成功的检查之后
 * 24 小时内不再请求 GitHub；连续失败按 15 分钟 → 1 小时 → 6 小时 → 24 小时退避，
 * 避免离线或限流时被反复拉起。
 *
 * 版本比较统一使用 `BuildConfig.VERSION_NAME` / `BuildConfig.VERSION_CODE`（见 UpdateChecker），
 * 不再维护独立的版本常量，避免灰度升级时出现“自己比自己新”的误判。
 */
object AutomaticUpdatePolicy {

    /** 一次成功检查后的最小间隔。 */
    const val CHECK_INTERVAL_MILLIS: Long = 24L * 60L * 60L * 1000L

    private const val FIRST_RETRY_MILLIS: Long = 15L * 60L * 1000L
    private const val SECOND_RETRY_MILLIS: Long = 60L * 60L * 1000L
    private const val THIRD_RETRY_MILLIS: Long = 6L * 60L * 60L * 1000L

    /** 连续失败 [consecutiveFailures] 次之后，距离上一次尝试需要等待的时间。 */
    fun intervalMillis(consecutiveFailures: Int): Long = when {
        consecutiveFailures <= 0 -> CHECK_INTERVAL_MILLIS
        consecutiveFailures == 1 -> FIRST_RETRY_MILLIS
        consecutiveFailures == 2 -> SECOND_RETRY_MILLIS
        consecutiveFailures == 3 -> THIRD_RETRY_MILLIS
        else -> CHECK_INTERVAL_MILLIS
    }

    fun shouldCheck(
        enabled: Boolean,
        nowMillis: Long,
        lastCheckAtMillis: Long,
        consecutiveFailures: Int = 0,
    ): Boolean {
        if (!enabled || nowMillis <= 0L) return false
        if (lastCheckAtMillis <= 0L) return true
        // 时钟回拨或从别的设备恢复备份时，上次尝试时间会落在“未来”。
        // 此时按“立即检查”处理，否则设备要等到时钟追平才可能再检查。
        if (lastCheckAtMillis > nowMillis) return true
        return nowMillis - lastCheckAtMillis >= intervalMillis(consecutiveFailures)
    }

    fun shouldPrompt(
        releaseVersion: String,
        nowMillis: Long,
        lastPromptedVersion: String?,
        lastPromptedAtMillis: Long,
    ): Boolean {
        if (releaseVersion.isBlank() || nowMillis <= 0L) return false
        if (releaseVersion != lastPromptedVersion) return true
        if (lastPromptedAtMillis <= 0L) return true
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val promptedDay = java.time.Instant.ofEpochMilli(lastPromptedAtMillis).atZone(zone).toLocalDate()
        return today.isAfter(promptedDay)
    }
}
