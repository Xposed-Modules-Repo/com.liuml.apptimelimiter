package com.liuml.apptimelimiter.core

/**
 * Decides what a rule refresh does to the runtime state of the current target process.
 *
 * Before this existed, every rule write bumped [com.liuml.apptimelimiter.data.AppRule.version] and
 * the Hook reset the per-launch cycle, the granted extension and the shared group session on any
 * change, including theme, reminder or quote edits. The decision is kept pure so the "commit the
 * running segment first" and "reset only on control-semantic changes" rules are unit tested without
 * an Android runtime.
 */
object RuntimeChangePolicy {
    /**
     * Forwards [RuleRuntimeIdentity.UNKNOWN_REVISION]; the constant owns nothing here any more.
     * 未携带 = `UNKNOWN_REVISION` 或 `0L`（0 是历史写侧遗留），见
     * [RuleRuntimeIdentity.effectiveRuntimeRevision].
     */
    const val UNKNOWN_REVISION = RuleRuntimeIdentity.UNKNOWN_REVISION

    data class Decision(
        /** The running foreground segment must be committed before the reset below. */
        val commitSegmentFirst: Boolean,
        /** Per-launch cycle, granted extension and day token must be cleared. */
        val resetRuntime: Boolean,
        /** The shared group session must be dropped and reopened. */
        val resetGroupSession: Boolean,
        val runtimeRevisionChanged: Boolean,
        val groupRevisionChanged: Boolean,
        val memberSetChanged: Boolean,
    )

    fun decide(
        previousRuntimeRevision: Long,
        currentRuntimeRevision: Long,
        previousGroupRevision: Long,
        currentGroupRevision: Long,
        previousMembershipRevision: Long,
        currentMembershipRevision: Long,
        previousGroupId: String,
        currentGroupId: String,
        segmentActive: Boolean,
    ): Decision {
        val runtimeChanged = previousRuntimeRevision != currentRuntimeRevision
        val groupChanged = previousGroupRevision != currentGroupRevision
        val membershipChanged = previousMembershipRevision != currentMembershipRevision
        val groupSwitched = previousGroupId != currentGroupId
        val resetRuntime = runtimeChanged || groupChanged || membershipChanged || groupSwitched
        return Decision(
            // Committing an already-committed segment would stop the clock twice and count the same
            // usage again, so the caller must only pass segmentActive while a segment is running.
            commitSegmentFirst = segmentActive && resetRuntime,
            resetRuntime = resetRuntime,
            resetGroupSession = groupSwitched || membershipChanged,
            runtimeRevisionChanged = runtimeChanged,
            groupRevisionChanged = groupChanged,
            memberSetChanged = membershipChanged,
        )
    }
}
