package com.liuml.apptimelimiter.core

/** Wire-independent checks shared by the manager's SQLite gate operations. */
object PreOpenGateTransactionPolicy {
    const val PROTOCOL_VERSION = 2
    const val TICKET_TTL_MILLIS = 600_000L
    const val MAX_PLAN_MILLIS = 3_600_000L
    const val MAX_REQUESTS_PER_TICKET = 32
    const val MAX_TICKETS = 512
    const val MAX_TICKETS_PER_APP = 64

    data class Identity(
        val packageName: String,
        val sessionId: String,
        val ruleVersion: Long,
        val groupId: String,
        val groupVersion: Long,
        val modeGeneration: Long,
        val protectionMode: String,
    )

    fun validRequestId(value: String): Boolean = value.length in 8..128 &&
        value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-_:" }

    fun validAction(value: String): Boolean = value in setOf("CONFIRM", "USE_REMAINDER", "SKIP", "CANCEL")

    /** Project the rest boundary without claiming/resetting the coordinator's shared session. */
    fun groupUsedMillisAtEntry(record: SharedGroupSessionRecord, version: Long, boot: Int,
        now: Long, resetGap: Long): Long {
        if (record.groupVersion != version || record.bootCount != boot || record.sessionId.isBlank() ||
            record.ownerLastSeenElapsedMillis > now || record.inactiveSinceElapsedMillis > now) return 0L
        val inactiveAt = maxOf(record.inactiveSinceElapsedMillis, record.ownerLastSeenElapsedMillis)
        if (record.activeOwnerId.isBlank() && inactiveAt > 0L && now - inactiveAt >= resetGap.coerceAtLeast(1L)) return 0L
        return record.usedMillis.coerceAtLeast(0L)
    }

    fun live(created: Long, expires: Long, now: Long, boot: Int, currentBoot: Int): Boolean =
        boot >= 0 && boot == currentBoot && created >= 0L && now >= created &&
            expires > created && now < expires

    /** Null means no enabled time cap; zero means an exhausted authoritative quota. */
    fun effectiveCap(authoritative: Long?, clientCap: Long?): Long =
        minOf(MAX_PLAN_MILLIS, authoritative?.coerceAtLeast(0L) ?: MAX_PLAN_MILLIS,
            clientCap?.coerceAtLeast(0L) ?: MAX_PLAN_MILLIS)

    fun actionResult(action: String, duration: Long, planning: Boolean, allowSkip: Boolean,
        waitComplete: Boolean, authoritativeCap: Long?, clientCap: Long?): ControlActionResult {
        if (!validAction(action)) return ControlActionResult.UNAVAILABLE
        if (action == "CANCEL") return ControlActionResult.SUCCESS
        if (!waitComplete) return ControlActionResult.WAIT_PENDING
        val cap = effectiveCap(authoritativeCap, clientCap)
        if (cap <= 0L) return ControlActionResult.QUOTA_EXHAUSTED
        if (action == "SKIP") return if (allowSkip) ControlActionResult.SUCCESS else ControlActionResult.STATE_CHANGED
        if (action == "USE_REMAINDER") return when {
            !planning -> ControlActionResult.STATE_CHANGED
            authoritativeCap == null -> ControlActionResult.UNAVAILABLE
            else -> ControlActionResult.SUCCESS
        }
        if (!planning || duration <= 0L || duration > MAX_PLAN_MILLIS) return ControlActionResult.STATE_CHANGED
        if (duration > cap) return ControlActionResult.QUOTA_EXHAUSTED
        // Keep the normal one-minute lower bound, but admit a genuinely smaller remaining quota.
        if (duration < minOf(60_000L, cap)) return ControlActionResult.STATE_CHANGED
        return ControlActionResult.SUCCESS
    }
}
