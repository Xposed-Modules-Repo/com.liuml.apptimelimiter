package com.liuml.apptimelimiter.core

/**
 * Display-only snapshot shared by every control surface. Null is unavailable, never zero.
 *
 * The class itself is still constructed by the block pages, the hook and the accessibility
 * coordinator, so it stays as a plain data holder. Its string-building [lines] entry point is the
 * retired path: [SessionPlanUsagePolicy] now produces the decision panel rows from resource keys
 * and never concatenates Chinese or English sentences in `core`. Existing callers keep working
 * until the UI session finishes the wiring; new callers must not use it.
 */
data class ControlUsageSnapshot(
    val sourceName: String? = null,
    val usedMillis: Long? = null,
    val remainingMillis: Long? = null,
    val launchUsed: Int? = null,
    val launchLimit: Int? = null,
    val measuredAtMillis: Long? = null,
) {
    @Deprecated(
        message = "Rendering lives in the UI now: use SessionPlanUsagePolicy.lines(...) and map the " +
            "labelKey through strings.xml instead of concatenating sentences in core.",
    )
    fun lines(english: Boolean, restriction: Boolean = true): List<String> {
        val unavailable = if (english) "Unavailable" else "暂不可用"
        fun duration(value: Long?): String = value?.takeIf { it >= 0L }?.let {
            val seconds = it / 1000L
            if (english) "${seconds / 60L}m ${seconds % 60L}s" else "${seconds / 60L}分${seconds % 60L}秒"
        } ?: unavailable
        // A null limit means the daily launch cap is off; keep the count and drop the dangling slash.
        val measuredAt = measuredAtMillis?.takeIf { it > 0L }?.let {
            val time = java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT))
            if (english) " (as of $time)" else "（截至 $time）"
        }.orEmpty()
        val launchText = when {
            launchUsed == null -> unavailable
            launchLimit == null -> if (english) "$launchUsed (no cap)" else "$launchUsed 次（不限）"
            else -> "$launchUsed / $launchLimit"
        }
        return listOfNotNull(
            if (english) "Rule: ${sourceName?.let { "Group · $it" } ?: "Personal"}"
                else "规则：${sourceName?.let { "分组 · $it" } ?: "个人"}",
            (if (english) "Used today: ${duration(usedMillis)}$measuredAt" else "今日已用：${duration(usedMillis)}$measuredAt")
                .takeIf { !restriction || usedMillis?.let { it >= 0L } == true },
            (if (!restriction) {
                if (english) "Remaining: ${duration(remainingMillis)}" else "有效剩余：${duration(remainingMillis)}"
            } else if (english) "Allowance left: ${duration(remainingMillis)}" else "额度剩余：${duration(remainingMillis)}")
                .takeIf { !restriction || remainingMillis?.let { it >= 0L } == true },
            (if (english) "Daily launches: $launchText" else "今日启动：$launchText")
                .takeIf { !restriction || launchUsed?.let { it >= 0 } == true },
        )
    }
}
