package com.liuml.apptimelimiter.core

import java.util.Collections

/**
 * One mounted control surface, identified by the host that mounted it and the instance that is
 * showing it.
 *
 * A2 R1: two hosts (`controlHost` and `TargetPreOpenController`) each kept their own set of mounted
 * surfaces, so both could believe they were alone and two full-screen panels could exist at once.
 * Capacity therefore belongs to the process, not to the host: [ownerId] is a diagnostic label, never
 * a capacity key, and the only identity that matters for mounting/retiring is [instanceId].
 *
 * [instanceId] must be unique per mount and short-lived (a counter or a fresh UUID per mount). It is
 * how the registry tells "the same mount asked twice" from "another panel of the same kind", and how
 * a late teardown callback is rejected instead of resurrecting a dead panel.
 */
data class SurfaceClaim(
    val kind: ControlSurfaceKind,
    val ownerId: String,
    val instanceId: String,
    val request: SurfaceRequest = SurfaceRequest(kind = kind),
    val mountedAtElapsedMillis: Long = 0L,
) {
    init {
        require(ownerId.isNotBlank()) { "ownerId must name the host; it is a label, not a capacity key" }
        require(instanceId.isNotBlank()) { "instanceId must distinguish every mount" }
    }
}

/** Why the arbiter had to take the screen away from somebody. */
enum class ArbiterPreemptCause(val diagnostic: String) {
    /** A2 R1: the decision gate and the restriction page may never coexist (see `SurfacePriority.areHostile`). */
    HOSTILE_PAIR("hostile_pair"),

    /** A higher-ranked surface needs the whole screen (see `SurfacePriority.ordered`). */
    HIGHER_PRIORITY("higher_priority"),

    /**
     * Another host wants to mount the same kind that is already up. Keeping both would show two
     * panels with the same job, so the incumbent goes — its content is stale by definition, because
     * only one gate/restriction decision can be current at a time.
     */
    DUPLICATE_KIND("duplicate_kind"),
}

/** Why the arbiter refused to mount anything. */
enum class ArbiterRefusalReason(val diagnostic: String) {
    SAME_OR_LOWER_PRIORITY("same_or_lower_priority"),
    PREEMPT_NOT_ALLOWED("preempt_not_allowed"),

    /**
     * A panel that is being taken down is still on screen: `finish()`/`dismiss()` is asynchronous, so
     * mounting the replacement immediately would show two full-screen surfaces for a frame — exactly
     * the flicker A2 R1 reports. The caller waits for the teardown callback, then retries.
     */
    TEARDOWN_PENDING("teardown_pending"),

    /** The instance was retired earlier; a late callback must never bring it back. */
    STALE_INSTANCE("stale_instance"),
}

/** Result of asking the arbiter whether a claim may be mounted. */
sealed interface ArbiterOutcome {
    /** Mount [claim]. [fullScreen] may be false when a decoration was degraded. */
    data class Admitted(
        val claim: SurfaceClaim,
        val fullScreen: Boolean = true,
        val alreadyMounted: Boolean = false,
        val degradedFromFullScreen: Boolean = false,
    ) : ArbiterOutcome

    /** Mount [claim] after taking the screen away from [victims]; the caller must retire them. */
    data class Preempted(
        val claim: SurfaceClaim,
        val victims: List<SurfaceClaim>,
        val cause: ArbiterPreemptCause,
    ) : ArbiterOutcome {
        init {
            require(victims.isNotEmpty()) { "a preemption without victims is an admission" }
        }
    }

    /** Do not mount [claim]; [holders] is what stands in the way (diagnostics only). */
    data class Refused(
        val reason: ArbiterRefusalReason,
        val holders: List<SurfaceClaim> = emptyList(),
    ) : ArbiterOutcome {
        val diagnostic: String
            get() = buildString {
                append(reason.diagnostic)
                if (holders.isNotEmpty()) {
                    append(";holders=")
                    append(holders.joinToString(",") { "${it.ownerId}:${it.kind.name}" })
                }
            }
    }
}

/**
 * Pure arbitration over a list of mounted claims.
 *
 * This is deliberately a thin layer over [ControlSurfacePolicy]: the policy owns the ordering table
 * and the hostile pair, while this object owns the facts the policy cannot know — instance identity,
 * retired instances, and a teardown that is still in flight. Nothing here destroys a surface; it only
 * names what must be destroyed.
 */
object ControlSurfaceArbiter {

    /**
     * Decides whether [claim] may be mounted given what is already up.
     *
     * Order of the checks is the contract:
     * 1. the same instance already mounted → admitted, marked `alreadyMounted` (idempotent);
     * 2. the instance was retired → refused (`STALE_INSTANCE`), never resurrected;
     * 3. another instance of the same kind is up → preempt it (`DUPLICATE_KIND`);
     * 4. anything that occupies the screen is in teardown → refused (`TEARDOWN_PENDING`);
     * 5. otherwise the ordering table of [ControlSurfacePolicy] decides.
     */
    fun decide(
        mounted: List<SurfaceClaim>,
        pendingTeardown: List<SurfaceClaim>,
        retiredInstanceIds: Set<String>,
        claim: SurfaceClaim,
    ): ArbiterOutcome {
        val sameInstance = mounted.firstOrNull { it.instanceId == claim.instanceId }
        if (sameInstance != null) {
            return ArbiterOutcome.Admitted(
                claim = sameInstance,
                fullScreen = sameInstance.request.fullScreen,
                alreadyMounted = true,
            )
        }
        if (claim.instanceId in retiredInstanceIds) {
            return ArbiterOutcome.Refused(ArbiterRefusalReason.STALE_INSTANCE)
        }

        val duplicateKind = mounted.filter { it.kind == claim.kind && it.instanceId != claim.instanceId }
        if (duplicateKind.isNotEmpty()) {
            return ArbiterOutcome.Preempted(claim, duplicateKind, ArbiterPreemptCause.DUPLICATE_KIND)
        }

        if (claim.request.consumesTouch && pendingTeardown.isNotEmpty()) {
            return ArbiterOutcome.Refused(ArbiterRefusalReason.TEARDOWN_PENDING, pendingTeardown)
        }

        return when (val decision = ControlSurfacePolicy.decide(mounted.map { it.kind }.toSet(), claim.request)) {
            is SurfaceDecision.Admit -> ArbiterOutcome.Admitted(
                claim = claim,
                fullScreen = decision.fullScreen,
                degradedFromFullScreen = decision.degradedFromFullScreen,
            )

            is SurfaceDecision.Preempt -> ArbiterOutcome.Preempted(
                claim = claim,
                victims = claimsOf(mounted, decision.victims),
                cause = when (decision.cause) {
                    SurfacePreemptCause.HOSTILE_PAIR -> ArbiterPreemptCause.HOSTILE_PAIR
                    SurfacePreemptCause.HIGHER_PRIORITY -> ArbiterPreemptCause.HIGHER_PRIORITY
                },
            )

            is SurfaceDecision.Reject -> ArbiterOutcome.Refused(
                reason = when (decision.reason) {
                    SurfaceRejectReason.SAME_OR_LOWER_PRIORITY -> ArbiterRefusalReason.SAME_OR_LOWER_PRIORITY
                    SurfaceRejectReason.PREEMPT_NOT_ALLOWED -> ArbiterRefusalReason.PREEMPT_NOT_ALLOWED
                },
                holders = claimsOf(mounted, decision.holders),
            )
        }
    }

    private fun claimsOf(mounted: List<SurfaceClaim>, kinds: Set<ControlSurfaceKind>): List<SurfaceClaim> =
        Collections.unmodifiableList(mounted.filter { it.kind in kinds })
}

/**
 * Process-wide contract for "at most one full-screen surface".
 *
 * Whoever mounts a control surface goes through [request]; nothing keeps its own registry. The
 * registry never closes anything — the owner named in the returned victims does that, and only the
 * owner may mount or retire its own instances.
 */
interface SurfaceRegistry {

    /** Currently mounted claims, oldest first. */
    fun mounted(): List<SurfaceClaim>

    /** Claims that were preempted and are still being taken down. */
    fun pendingTeardown(): List<SurfaceClaim>

    /** True while [instanceId] is mounted or still pending teardown; a late callback checks this. */
    fun holds(instanceId: String): Boolean

    /**
     * Ask to mount [claim]. The implementation must apply the returned decision atomically:
     * on `Admitted` the claim becomes mounted (unless `alreadyMounted`), on `Preempted` the victims
     * leave the mounted set and enter teardown, on `Refused` nothing changes.
     */
    fun request(claim: SurfaceClaim): ArbiterOutcome

    /**
     * Report that the surface behind [instanceId] is gone (or that a pending teardown finished).
     * Returns true only if the registry knew it; afterwards the id is retired and cannot mount again.
     */
    fun retire(instanceId: String): Boolean
}

/**
 * Single-threaded in-memory [SurfaceRegistry] used by tests and as the reference behaviour for the
 * real one. Not thread-safe: the host calls it from the main thread only.
 */
class InMemorySurfaceRegistry : SurfaceRegistry {

    private val mounted = mutableListOf<SurfaceClaim>()
    private val pending = mutableListOf<SurfaceClaim>()
    private val retired = LinkedHashSet<String>()

    override fun mounted(): List<SurfaceClaim> = Collections.unmodifiableList(mounted.toList())

    override fun pendingTeardown(): List<SurfaceClaim> = Collections.unmodifiableList(pending.toList())

    override fun holds(instanceId: String): Boolean =
        mounted.any { it.instanceId == instanceId } || pending.any { it.instanceId == instanceId }

    override fun request(claim: SurfaceClaim): ArbiterOutcome {
        val outcome = ControlSurfaceArbiter.decide(mounted, pending, retired, claim)
        when (outcome) {
            is ArbiterOutcome.Admitted -> if (!outcome.alreadyMounted) mounted += outcome.claim

            is ArbiterOutcome.Preempted -> {
                val victimIds = outcome.victims.map { it.instanceId }.toSet()
                mounted.removeAll { it.instanceId in victimIds }
                pending += outcome.victims.filter { it.instanceId !in pending.map { p -> p.instanceId } }
                retired += victimIds
                mounted += outcome.claim
            }

            is ArbiterOutcome.Refused -> Unit
        }
        return outcome
    }

    override fun retire(instanceId: String): Boolean {
        val wasMounted = mounted.removeAll { it.instanceId == instanceId }
        val wasPending = pending.removeAll { it.instanceId == instanceId }
        if (!wasMounted && !wasPending) return false
        retired += instanceId
        return true
    }
}
