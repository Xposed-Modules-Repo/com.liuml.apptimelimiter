package com.liuml.apptimelimiter.core

/**
 * Keeps a verified display value through a short reporting gap on the same restriction page.
 * A sustained gap hides the row for that page identity. Never use this for rule evaluation.
 */
internal class RestrictionUsageDisplay<T : Any> {
    data class Scope(
        val day: String,
        val packageName: String,
        val groupId: String,
        val ruleVersion: Long,
        val groupVersion: Long,
        val allowanceIdentity: List<String>,
    )

    private var scope: Scope? = null
    private var lastVerified: T? = null
    private var missingSince: Long? = null
    private var hidden = false

    fun resolve(currentScope: Scope, nowElapsed: Long, verified: T?): T? {
        if (scope != currentScope) {
            clear()
            scope = currentScope
        }
        if (hidden) return null
        val gap = missingSince
        if (gap != null && nowElapsed - gap >= HOLD_MILLIS) {
            lastVerified = null
            hidden = true
            return null
        }
        if (verified != null) {
            lastVerified = verified
            missingSince = null
            return verified
        }
        if (lastVerified != null && gap == null) missingSince = nowElapsed
        return lastVerified
    }

    fun clear() {
        scope = null
        lastVerified = null
        missingSince = null
        hidden = false
    }

    companion object {
        internal const val HOLD_MILLIS = 4_000L
    }
}
