package com.liuml.apptimelimiter.core

/** A host handoff preserves the wait. One verified bridge may give authority a bounded follow-up. */
internal object PreOpenProviderWait {
    private const val TIMEOUT_MILLIS = 8_000L
    private const val BRIDGE_START_DELAY_MILLIS = 350L
    private const val AUTHORITY_AFTER_BRIDGE_MILLIS = 5_000L
    private const val EARLY_BOOT_MILLIS = 120_000L
    private const val EARLY_BOOT_WAIT_MILLIS = 30_000L
    private const val EARLY_BOOT_RETRY_MILLIS = 2_000L

    fun useEarlyBootBudget(now: Long, initialTicket: Boolean, providerKnownUnavailable: Boolean): Boolean =
        initialTicket && providerKnownUnavailable && now in 0L..EARLY_BOOT_MILLIS

    fun bridgeDelay(deadline: Long, now: Long): Long? =
        BRIDGE_START_DELAY_MILLIS.takeIf { remaining(deadline, now) > it }

    fun deadline(currentDeadline: Long, now: Long, earlyBoot: Boolean = false): Long =
        if (currentDeadline > 0L) currentDeadline
        else now + if (earlyBoot) EARLY_BOOT_WAIT_MILLIS else TIMEOUT_MILLIS

    fun remaining(deadline: Long, now: Long): Long = (deadline - now).coerceAtLeast(0L)

    /** Only a user-submitted request can be looked up again within the same rest interval. */
    fun recoverSubmittedDecision(submitted: Boolean, departedAt: Long, now: Long, restMillis: Long): Boolean =
        submitted && departedAt > 0L && now >= departedAt &&
            !SessionRestPolicy.completed(departedAt, now, restMillis)

    /** An ambiguous first issue can be retried with the same token. Only authority can admit it. */
    fun retryableReply(code: String?, reason: String?, initialTicket: Boolean): Boolean =
        code == "UNAVAILABLE" && (initialTicket || reason == "authority_not_ready" || reason == "migration_not_ready")

    /** The watchdog may start the bridge after the first request. Its callback has that head start. */
    fun deadlineAfterBridge(initialDeadline: Long, now: Long): Long {
        if (initialDeadline == 0L || now > initialDeadline + BRIDGE_START_DELAY_MILLIS) {
            return initialDeadline
        }
        return maxOf(initialDeadline, now + AUTHORITY_AFTER_BRIDGE_MILLIS)
    }

    /** Two timed retries and one bridge-triggered retry share the current authority deadline. */
    fun retryDelay(retries: Int, deadline: Long, now: Long, bridgeReady: Boolean,
        earlyBoot: Boolean = false): Long? {
        val delay = if (bridgeReady) 0L else when (retries) {
            0 -> 450L
            1 -> 1_250L
            else -> if (earlyBoot) EARLY_BOOT_RETRY_MILLIS else return null
        }
        return delay.takeIf {
            (earlyBoot || retries < (if (bridgeReady) 3 else 2)) && remaining(deadline, now) > it
        }
    }
}
