package com.liuml.apptimelimiter.core

data class SharedGroupSessionRecord(
    val groupVersion: Long = Long.MIN_VALUE,
    val bootCount: Int = Int.MIN_VALUE,
    val sessionId: String = "",
    val usedMillis: Long = 0L,
    val activeOwnerId: String = "",
    val ownerLastSeenElapsedMillis: Long = 0L,
    val inactiveSinceElapsedMillis: Long = 0L,
    val handledSegmentIds: List<String> = emptyList(),
    /**
     * Identity of the member set that owns this session. The group version changes on every
     * edit (rename, toggles), so it must not end a running session; only a different member set
     * can, because the shared allowance is spent by those members.
     */
    val memberSetRevision: Long = Long.MIN_VALUE,
)

enum class SharedGroupSessionAction {
    ENTER,
    COMMIT,
    LEAVE,
}

/** Why a stored group session was discarded instead of being extended. */
enum class SharedGroupSessionRestart {
    /** The group now covers a different set of members, so the spent balance no longer applies. */
    MEMBER_SET_CHANGE,

    /** The record belongs to another boot, another owner shape, or has invalid timestamps. */
    STRUCTURE_CHANGED,

    /** Nobody held the session for at least the rest gap, so a new launch round begins. */
    EXPIRED,
}

data class SharedGroupSessionUpdate(
    val record: SharedGroupSessionRecord,
    val restarted: Boolean,
    val segmentAccepted: Boolean,
    val ownerTransferred: Boolean,
    val staleRequest: Boolean,
    val restartReason: SharedGroupSessionRestart? = null,
    val sharedLeaveOutcome: String? = null,
    // True only for a refresh of the previous owner, never acquisition from an empty round.
    val sameOwnerEnter: Boolean = false,
)

/**
 * Maintains one per-launch allowance across every member of an application group.
 *
 * The record is stored by the manager/provider, so changing from one member package to another
 * does not create another full allowance. Owner transfer is explicit: a frozen old process cannot
 * later append background time after a different member has taken over the foreground session.
 */
object SharedGroupSessionPolicy {
    const val MAX_HANDLED_SEGMENTS = 64
    const val DEFAULT_RESET_GAP_MILLIS = SessionRestPolicy.DEFAULT_REST_MILLIS

    fun update(
        existing: SharedGroupSessionRecord,
        action: SharedGroupSessionAction,
        groupVersion: Long,
        bootCount: Int,
        ownerId: String,
        expectedSessionId: String,
        generatedSessionId: String,
        segmentId: String,
        segmentMillis: Long,
        nowElapsedMillis: Long,
        resetGapMillis: Long,
        memberSetRevision: Long = Long.MIN_VALUE,
    ): SharedGroupSessionUpdate {
        val now = nowElapsedMillis.coerceAtLeast(0L)
        val safeGap = resetGapMillis.coerceAtLeast(1L)
        // A record written before member revisions existed keeps its usage: adopting the current
        // member set is cheaper than restarting a session that is still spending the same balance.
        val membershipChanged = existing.memberSetRevision != Long.MIN_VALUE &&
            existing.memberSetRevision != memberSetRevision
        val structurallyValid = existing.bootCount == bootCount &&
            existing.sessionId.isNotBlank() &&
            existing.ownerLastSeenElapsedMillis <= now &&
            existing.inactiveSinceElapsedMillis <= now
        // A process can be killed or frozen before it sends LEAVE. Treat the last owner heartbeat
        // as the inactivity boundary too, otherwise a dead owner would keep the group session alive
        // forever and every later member would inherit stale usage.
        val inactiveAt = maxOf(
            existing.inactiveSinceElapsedMillis,
            existing.ownerLastSeenElapsedMillis,
        )
        val expired = inactiveAt > 0L &&
            now - inactiveAt >= safeGap &&
            (
                existing.activeOwnerId.isBlank() ||
                    (
                        action == SharedGroupSessionAction.ENTER &&
                            existing.activeOwnerId != ownerId
                        )
                )
        // A member-set change always wins over expiry: the balance belongs to the previous member
        // set, so a session that is both stale by gap and about to change members must restart as a
        // member switch, never be reported as a quiet expiry.
        val restartReason = when {
            membershipChanged -> SharedGroupSessionRestart.MEMBER_SET_CHANGE
            !structurallyValid -> SharedGroupSessionRestart.STRUCTURE_CHANGED
            expired -> SharedGroupSessionRestart.EXPIRED
            else -> null
        }
        val needsRestart = restartReason != null
        var record = if (needsRestart) {
            SharedGroupSessionRecord(
                groupVersion = groupVersion,
                memberSetRevision = memberSetRevision,
                bootCount = bootCount,
                sessionId = generatedSessionId,
            )
        } else {
            existing.copy(
                groupVersion = groupVersion,
                memberSetRevision = memberSetRevision,
                usedMillis = existing.usedMillis.coerceAtLeast(0L),
                handledSegmentIds = existing.handledSegmentIds
                    .asSequence()
                    .filter(String::isNotBlank)
                    .distinct()
                    .toList()
                    .takeLast(MAX_HANDLED_SEGMENTS),
            )
        }

        if (action != SharedGroupSessionAction.ENTER) {
            val stale = expectedSessionId.isBlank() || expectedSessionId != record.sessionId
            if (stale) {
                return SharedGroupSessionUpdate(
                    record = record,
                    restarted = needsRestart,
                    segmentAccepted = false,
                    ownerTransferred = false,
                    staleRequest = true,
                    restartReason = restartReason,
                )
            }
        }

        val transferred = action == SharedGroupSessionAction.ENTER &&
            record.activeOwnerId.isNotBlank() &&
            record.activeOwnerId != ownerId
        if (action == SharedGroupSessionAction.ENTER) {
            record = record.copy(
                activeOwnerId = ownerId,
                ownerLastSeenElapsedMillis = now,
                inactiveSinceElapsedMillis = 0L,
            )
        }

        val safeSegmentId = segmentId.takeIf(String::isNotBlank)
        val duplicateSegment = safeSegmentId != null &&
            safeSegmentId in record.handledSegmentIds
        val canCommit = action != SharedGroupSessionAction.ENTER && !duplicateSegment
        if (canCommit) {
            val increment = segmentMillis.coerceAtLeast(0L)
            val newUsed = if (increment > Long.MAX_VALUE - record.usedMillis) {
                Long.MAX_VALUE
            } else {
                record.usedMillis + increment
            }
            val handled = record.handledSegmentIds.toMutableList()
            safeSegmentId?.let {
                handled.remove(it)
                handled.add(it)
                while (handled.size > MAX_HANDLED_SEGMENTS) handled.removeAt(0)
            }
            record = record.copy(
                usedMillis = newUsed,
                // A previous member can finish its foreground segment after the next member has
                // already entered. Count that segment, but never let the old owner extend the new
                // owner's heartbeat or clear its ownership.
                ownerLastSeenElapsedMillis = if (record.activeOwnerId == ownerId) {
                    now
                } else {
                    record.ownerLastSeenElapsedMillis
                },
                handledSegmentIds = handled,
            )
        }

        if (action == SharedGroupSessionAction.LEAVE && record.activeOwnerId == ownerId) {
            record = record.copy(
                activeOwnerId = "",
                ownerLastSeenElapsedMillis = now,
                inactiveSinceElapsedMillis = now,
            )
        }
        return SharedGroupSessionUpdate(
            record = record,
            restarted = needsRestart,
            segmentAccepted = canCommit,
            ownerTransferred = transferred,
            staleRequest = false,
            restartReason = restartReason,
            sameOwnerEnter = action == SharedGroupSessionAction.ENTER && !needsRestart &&
                bootCount >= 0 && ownerId.isNotBlank() && existing.activeOwnerId == ownerId &&
                expectedSessionId == existing.sessionId && groupVersion == existing.groupVersion &&
                memberSetRevision == existing.memberSetRevision,
        )
    }
}

object QuotaBoundaryPolicy {
    const val TOLERANCE_MILLIS = 250L

    fun normalizeRemainingMillis(remainingMillis: Long): Long =
        remainingMillis.coerceAtLeast(0L).let {
            if (it <= TOLERANCE_MILLIS) 0L else it
        }
}
