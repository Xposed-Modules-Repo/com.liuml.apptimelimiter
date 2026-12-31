package com.liuml.apptimelimiter.core

import java.util.concurrent.atomic.AtomicReference

/** One foreground request for the app-list switch. No manager session or target allowance is an input. */
internal class PersonalRuleDisableRequest(
    val target: Target,
    val requiresPin: Boolean,
) {
    data class Target(
        val packageName: String,
        val ruleVersion: Long,
        val groupVersion: Long,
        val rulesetGeneration: Long,
    ) {
        fun matches(current: Target, enabled: Boolean, grouped: Boolean): Boolean =
            this == current && enabled && !grouped
    }

    private enum class State { DIRECT, WAITING_FOR_PIN, PIN_VERIFIED, FINISHED }

    private val state = AtomicReference(if (requiresPin) State.WAITING_FOR_PIN else State.DIRECT)

    fun acceptVerifiedPin(): Boolean = state.compareAndSet(State.WAITING_FOR_PIN, State.PIN_VERIFIED)

    fun cancel() {
        state.set(State.FINISHED)
    }

    /** Called under the rules storage lock immediately before the commit. */
    fun claimWrite(lockRequiredNow: Boolean): Boolean {
        val expected = if (requiresPin) State.PIN_VERIFIED else State.DIRECT
        if (lockRequiredNow && !requiresPin) {
            cancel()
            return false
        }
        return state.compareAndSet(expected, State.FINISHED)
    }
}
