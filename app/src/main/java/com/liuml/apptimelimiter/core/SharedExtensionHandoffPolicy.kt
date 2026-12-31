package com.liuml.apptimelimiter.core

import java.util.concurrent.atomic.AtomicReference

/** Identity of one restriction opening. It grants nothing until both boundaries prove it. */
data class SharedExtensionIdentity(
    val packageName: String,
    val processSession: String,
    val incident: String,
    val round: String,
    val authorityIdentity: String,
    val originalTaskId: Int,
    val handoffId: String,
) {
    fun matchesTargetCaller(pid: Int, taskId: Int): Boolean =
        pid > 0 && originalTaskId >= 0 && taskId == originalTaskId &&
            processSession.substringBefore('-').toIntOrNull() == pid
}

/** One dispatched opening. A target pause proves departure, never the manager's presentation. */
internal data class SharedExtensionDepartureCandidate(
    val identity: SharedExtensionIdentity,
    val groupId: String,
    val ownerCycle: Long,
    val visibilityDeadline: Long,
) {
    /**
     * A transient resume may refresh the existing owner. Only the exact opening can survive
     * that acknowledged refresh; it still needs a later real pause and manager presentation.
     */
    fun survivesSameOwnerEnter(
        resumedTask: Int, currentGroup: String, previousRound: String, currentRound: String,
        currentIncident: String?, currentCycle: Long, authority: String, nowElapsed: Long,
        sameOwnerVerified: Boolean,
    ): Boolean = sameOwnerVerified && previousRound == identity.round &&
        authority == identity.authorityIdentity &&
        rejection(resumedTask, currentGroup, currentRound, currentIncident, currentCycle, nowElapsed) == null

    fun rejection(
        departedTask: Int, currentGroup: String, currentRound: String, currentIncident: String?,
        currentCycle: Long, pausedAt: Long,
    ): String? = when {
        departedTask < 0 || departedTask != identity.originalTaskId -> "task_changed"
        groupId != currentGroup || currentRound != identity.round -> "round_changed"
        currentCycle != ownerCycle || currentIncident != identity.incident -> "restriction_changed"
        pausedAt <= 0L || pausedAt >= visibilityDeadline -> "pause_outside_opening"
        else -> null
    }
}

internal data class SharedExtensionSettlement(
    private val launch: SharedExtensionIdentity,
    private val scope: SharedGroupSessionRecord,
) {
    fun matches(current: SharedGroupSessionRecord, visiblePage: SharedExtensionIdentity, authority: String): Boolean =
        launch == visiblePage && launch.authorityIdentity == authority && stillSettled(current)

    fun stillSettled(current: SharedGroupSessionRecord): Boolean =
        current.activeOwnerId.isEmpty() && scope.sessionId == current.sessionId && scope.bootCount == current.bootCount &&
            scope.groupVersion == current.groupVersion && scope.memberSetRevision == current.memberSetRevision &&
            scope.inactiveSinceElapsedMillis == current.inactiveSinceElapsedMillis
}

internal object SharedExtensionHandoffPolicy {
    fun afterUpdate(
        previous: SharedExtensionSettlement?, launch: SharedExtensionIdentity?, action: SharedGroupSessionAction,
        ownerId: String, expectedRound: String, before: SharedGroupSessionRecord, update: SharedGroupSessionUpdate,
    ): SharedExtensionSettlement? =
        settle(launch, action, ownerId, expectedRound, before, update)
            ?: previous?.takeIf {
                before.activeOwnerId.isEmpty() && !update.restarted && it.stillSettled(before) && it.stillSettled(update.record)
            }

    fun settle(
        launch: SharedExtensionIdentity?, action: SharedGroupSessionAction, ownerId: String,
        expectedRound: String, before: SharedGroupSessionRecord, update: SharedGroupSessionUpdate,
    ): SharedExtensionSettlement? {
        val after = update.record
        if (launch == null || action != SharedGroupSessionAction.LEAVE || update.restarted ||
            update.staleRequest || !update.segmentAccepted || ownerId != before.activeOwnerId ||
            !ownerId.startsWith("${launch.packageName}|${launch.processSession}:") ||
            before.sessionId != launch.round || expectedRound != launch.round || after.sessionId != launch.round ||
            before.bootCount < 0 || before.bootCount != after.bootCount ||
            before.groupVersion != after.groupVersion || before.memberSetRevision != after.memberSetRevision ||
            after.activeOwnerId.isNotEmpty() || after.inactiveSinceElapsedMillis <= 0L) return null
        return SharedExtensionSettlement(launch, after)
    }

    /** A real active owner still controls transfers. Empty ownership requires the exact settled page. */
    fun rejection(
        current: SharedGroupSessionRecord, pkg: String, process: String, incident: String, round: String,
        authority: String, visiblePage: SharedExtensionIdentity?, settlement: SharedExtensionSettlement?,
        requireSettled: Boolean = false,
    ): String? {
        if (current.activeOwnerId.startsWith("$pkg|$process:")) return if (requireSettled) "leave_not_verified" else null
        if (current.activeOwnerId.isNotEmpty()) return "other_active_owner"
        if (visiblePage == null) return "visible_page_unverified"
        if (settlement == null) return "leave_not_verified"
        if (visiblePage.packageName != pkg || visiblePage.processSession != process ||
            visiblePage.incident != incident || visiblePage.round != round ||
            !settlement.matches(current, visiblePage, authority)) return "settlement_mismatch"
        return null
    }
}

/** A manager presentation expires on pause/replacement even when the Hook still owns the clock. */
class SharedExtensionPageProof internal constructor(
    val identity: SharedExtensionIdentity,
    internal val stamp: String,
    internal val independent: IndependentExtensionPresentation?,
    private val binderAlive: () -> Boolean,
) {
    internal constructor(identity: SharedExtensionIdentity, stamp: String, binderAlive: () -> Boolean) :
        this(identity, stamp, null, binderAlive)

    private enum class WriteState { OPEN, ADMITTED, REVOKED }
    private val writeState = AtomicReference(WriteState.OPEN)

    internal fun isLive(): Boolean = writeState.get() != WriteState.REVOKED && binderAlive()

    internal fun authorizes(pkg: String, process: String, incident: String, round: String, authority: String): Boolean =
        isLive() && identity.packageName == pkg && identity.processSession == process &&
            identity.incident == incident && identity.round == round && identity.authorityIdentity == authority

    // Take admission once all preferences edits are staged. Revocation and admission are
    // ordered by this CAS. An admitted write can finish its disk I/O after the page pauses.
    // revoke() never waits for that I/O or takes the repository's storage lock.
    internal fun commitIfPresented(stillEligible: () -> Boolean = { true }, write: () -> Boolean): Boolean {
        if (!binderAlive() || !writeState.compareAndSet(WriteState.OPEN, WriteState.ADMITTED)) {
            throw SharedExtensionRejected("manager_presentation_changed")
        }
        return try {
            if (!stillEligible()) throw SharedExtensionRejected("original_task_proof_expired")
            write()
        } finally {
            writeState.compareAndSet(WriteState.ADMITTED, WriteState.OPEN)
        }
    }

    internal fun revoke() { writeState.getAndSet(WriteState.REVOKED) }
}

internal class SharedExtensionRejected(val reason: String) : IllegalStateException(reason)
