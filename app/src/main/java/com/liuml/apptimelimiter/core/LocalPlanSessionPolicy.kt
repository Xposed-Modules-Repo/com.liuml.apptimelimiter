package com.liuml.apptimelimiter.core

/** In-memory selection receipt, never a quota grant. The caller serializes access on main. */
internal class LocalPlanSessionPolicy(
    val createdElapsed: Long,
    private val maxPlanMillis: Long?,
    private val allowSkip: Boolean,
    private val waitMillis: Long = 0L,
    private val planningEnabled: Boolean = true,
    private val extensionEnabled: Boolean? = null,
) {
    data class Result(
        val ok: Boolean,
        val reason: String,
        val owner: Long,
        val completedAction: String? = null,
        val planMillis: Long = 0L,
        val deliver: Boolean = false,
        val extensionChoice: Boolean? = null,
    )

    private data class Receipt(val owner: Long, val requestId: String, val action: String, val millis: Long,
        val extensionChoice: Boolean?)
    val expiresElapsed: Long = Math.addExact(createdElapsed, TTL_MILLIS)
    private var owner = 0L
    private var receipt: Receipt? = null
    private var receiptDelivered = false
    private var invalidReason: String? = null

    fun invalidate() { invalidReason = "state_changed" }
    fun deliverySucceeded() { if (receipt != null) receiptDelivered = true }
    fun deliveryFailed() {
        receiptDelivered = false
        invalidReason = "delivery_failed"
    }

    // The original session may no longer accept selections. A successful earlier delivery can
    // still be acknowledged, with no new owner, delivery or transition, to the matching caller.
    fun deliveredAction(expectedOwner: Long, requestId: String, expectedAction: String): String? =
        receipt?.takeIf { receiptDelivered }?.takeIf {
            it.owner == expectedOwner && it.requestId == requestId && it.action == expectedAction
        }?.action

    /** Ends only an unfinished presentation; submitted receipts remain terminal. */
    fun dismissPresentation(): Boolean {
        if (invalidReason != null || receipt != null) return false
        invalidReason = "presentation_closed"
        return true
    }

    fun read(now: Long, current: Boolean): Result {
        if (invalidReason == null) {
            if (now < createdElapsed || now >= expiresElapsed) invalidReason = "expired"
            else if (!current) invalidReason = "state_changed"
        }
        return result(invalidReason == null, invalidReason ?: if (receipt == null) "ready" else "submitted")
    }

    fun claim(now: Long, current: Boolean): Result {
        val state = read(now, current)
        // A completed selection is recoverable but cannot acquire another owner.
        if (!state.ok || receipt != null) return state
        if (owner == Long.MAX_VALUE) return result(false, "unavailable")
        owner++
        return result(true, "ready")
    }

    fun edit(expectedOwner: Long, now: Long, current: Boolean): Result {
        val state = read(now, current)
        if (!state.ok) return state
        if (expectedOwner <= 0L || expectedOwner != owner) return result(false, "owner_changed")
        if (receipt != null) return result(false, "completed")
        return state
    }

    fun submit(expectedOwner: Long, requestId: String, action: String, millis: Long,
        now: Long, current: Boolean, extensionChoice: Boolean? = null): Result {
        val state = read(now, current)
        if (!state.ok) return state
        if (expectedOwner <= 0L || expectedOwner != owner) return result(false, "owner_changed")
        if (!validRequestId(requestId) || action !in ACTIONS) return result(false, "invalid_request")
        val requestedChoice = extensionChoice.takeIf { planningEnabled && extensionEnabled != null && action != "EXIT" }
        val requested = Receipt(expectedOwner, requestId, action, millis, requestedChoice)
        receipt?.let {
            return if (it == requested) result(true, "submitted")
            else result(false, "completed")
        }
        if (action != "EXIT" && now - createdElapsed < waitMillis) return result(false, "wait_pending")
        val valid = when (action) {
            "CONFIRM" -> planningEnabled && millis in 1L..MAX_PLAN_MILLIS && (maxPlanMillis == null || millis <= maxPlanMillis)
            "SKIP" -> allowSkip && millis == 0L
            "EXIT" -> millis == 0L
            else -> false
        }
        if (!valid) return result(false, "invalid_selection")
        // Store before invoking the host: a reentrant call or lost reply cannot dispatch twice.
        receipt = requested
        return result(true, "submitted", deliver = true)
    }

    private fun result(ok: Boolean, reason: String, deliver: Boolean = false) = Result(
        ok, reason, owner, receipt?.action,
        receipt?.takeIf { it.action == "CONFIRM" }?.millis ?: 0L, deliver,
        receipt?.extensionChoice?.let { it && extensionEnabled == true },
    )

    companion object {
        const val TTL_MILLIS = 600_000L
        const val MAX_PLAN_MILLIS = 3_600_000L
        private val ACTIONS = setOf("CONFIRM", "SKIP", "EXIT")
        fun validRequestId(value: String): Boolean = value.length in 8..128 &&
            value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-_:" }
    }
}
