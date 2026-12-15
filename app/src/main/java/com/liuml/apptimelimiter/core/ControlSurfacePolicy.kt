package com.liuml.apptimelimiter.core

/**
 * A control surface that wants to own the target activity's decor.
 *
 * The seven values are the ones the A2 audit actually finds in the target process today: the
 * pre-open decision gate, the restriction panel, the top warning banner, the full-screen warning
 * notice, the session-plan dialog, the embedded control panel, and the cross-process break page
 * hosted by 时停 itself.
 */
enum class ControlSurfaceKind {
    /** Decoration only: never exclusive, never the reason another surface is refused (INV-8). */
    TOP_BANNER,

    /** Full-screen warning, informational, but it does consume touch while it is up. */
    FULLSCREEN_NOTICE,

    /** Session-plan prompt inside the target decor. */
    SESSION_PLAN_DIALOG,

    /** Embedded control panel mounted into the target decor. */
    EMBEDDED_PANEL,

    /** 时停's own break page: not in the target decor, but it still owns the screen. */
    EXTERNAL_BREAK_PAGE,

    /** Pre-open decision gate (embedded or external). */
    DECISION_GATE,

    /** The real restriction page: the only surface allowed to settle a quota exit. */
    RESTRICTION_PAGE,
}

/**
 * Where a surface lives. Bands decide "may these two even be on screen together"; they are
 * deliberately coarser than [SurfacePriority], which only decides "who wins when they collide".
 */
enum class SurfaceBand {
    /** Target decor decoration; coexists with anything, and is the only band that degrades. */
    DECORATION,

    /** Occupies the target decor and consumes touch while mounted. */
    FULLSCREEN,

    /** Not in the target decor at all (无障碍覆盖层 / 时停 Activity); owns the screen explicitly. */
    CROSS_PROCESS,
}

/**
 * The single ordered priority table (A2 §1.3.1).
 *
 * Why a table and not numbers scattered at call sites: A2 R1/INV-3 found three surfaces each
 * calling `bringToFront()` on the shared host, so "who wins" was an accident of code paths. Here the
 * order lives in exactly one place, and every comparison goes through [preempts] / [rank].
 *
 * Order (lowest first) follows the behaviour the hook already has, so wiring it cannot introduce a
 * new winner: banner < full-screen notice < plan dialog < embedded panel < external break page <
 * decision gate < restriction page.
 */
object SurfacePriority {
    /** Bottom-to-top. Index is the rank; never compare ranks outside this object. */
    val ordered: List<ControlSurfaceKind> = listOf(
        ControlSurfaceKind.TOP_BANNER,
        ControlSurfaceKind.FULLSCREEN_NOTICE,
        ControlSurfaceKind.SESSION_PLAN_DIALOG,
        ControlSurfaceKind.EMBEDDED_PANEL,
        ControlSurfaceKind.EXTERNAL_BREAK_PAGE,
        ControlSurfaceKind.DECISION_GATE,
        ControlSurfaceKind.RESTRICTION_PAGE,
    )

    /** The only pair that may never share the screen (A2 R1 / INV-1). */
    private val hostilePairs: Set<Set<ControlSurfaceKind>> = setOf(
        setOf(ControlSurfaceKind.DECISION_GATE, ControlSurfaceKind.RESTRICTION_PAGE),
    )

    fun rank(kind: ControlSurfaceKind): Int = ordered.indexOf(kind)

    fun band(kind: ControlSurfaceKind): SurfaceBand = when (kind) {
        ControlSurfaceKind.TOP_BANNER -> SurfaceBand.DECORATION
        ControlSurfaceKind.EXTERNAL_BREAK_PAGE -> SurfaceBand.CROSS_PROCESS
        else -> SurfaceBand.FULLSCREEN
    }

    /** True for every surface that takes over the screen (everything except the banner). */
    fun occupiesScreen(kind: ControlSurfaceKind): Boolean = band(kind) != SurfaceBand.DECORATION

    /** True when [incoming] outranks [incumbent]; equal ranks never preempt (unique ranks). */
    fun preempts(incoming: ControlSurfaceKind, incumbent: ControlSurfaceKind): Boolean =
        rank(incoming) > rank(incumbent)

    /** A2 R1: the decision gate and the restriction page are mutually exclusive, full stop. */
    fun areHostile(first: ControlSurfaceKind, second: ControlSurfaceKind): Boolean =
        setOf(first, second) in hostilePairs
}

/**
 * One "may I mount?" request. Everything the decision needs is explicit so the caller cannot smuggle
 * a policy change through a code path.
 *
 * [preempts] is the caller's permission to evict, not a statement about rank: a surface that must
 * never disturb what is already up (a decoration, or a caller in a degraded mode) passes `false` and
 * gets a [SurfaceDecision.Reject] instead of a silent takeover.
 */
data class SurfaceRequest(
    val kind: ControlSurfaceKind,
    val fullScreen: Boolean = SurfacePriority.occupiesScreen(kind),
    val consumesTouch: Boolean = SurfacePriority.occupiesScreen(kind),
    val preempts: Boolean = true,
)

/** Why a surface was refused; the string is what goes into `CONTROL_SURFACE_DENIED`. */
enum class SurfaceRejectReason(val diagnostic: String) {
    /** Something equal or higher is already mounted; the newcomer waits for a natural event. */
    SAME_OR_LOWER_PRIORITY("same_or_lower_priority"),

    /** Taking over would be required, but this request is not allowed to evict anything. */
    PREEMPT_NOT_ALLOWED("preempt_not_allowed"),
}

/** Why a mounted surface was evicted; kept separate so the log says whose fault it was. */
enum class SurfacePreemptCause(val diagnostic: String) {
    /** A2 R1 / INV-1: the gate and the restriction page may not coexist. */
    HOSTILE_PAIR("hostile_pair"),

    /** A strictly higher-priority surface needs the screen. */
    HIGHER_PRIORITY("higher_priority"),
}

sealed interface SurfaceDecision {
    /**
     * Mount (or keep) the request.
     *
     * [alreadyMounted] marks the idempotent repeat: the surface is already the owner, so the caller
     * must reuse the existing host instead of adding a second view (A2 §1.3.3 "同 owner 重挂").
     *
     * [degradedFromFullScreen] marks A2 R3 / INV-8: a full-screen request arrived while an exclusive
     * surface holds the screen, so it is admitted as a non-full-screen strip. It is **not** rejected
     * and it must not swallow touches.
     */
    data class Admit(
        val fullScreen: Boolean = true,
        val alreadyMounted: Boolean = false,
        val degradedFromFullScreen: Boolean = false,
    ) : SurfaceDecision

    /**
     * Evict [victims] first, then mount the request.
     *
     * Every victim must be invalidated **exactly once** before the new surface mounts (A2 INV-6):
     * cancel its ticket/callback, clear the host slot, and never replay the decision it came from.
     * A preempted surface that is simply re-requested would fight the newcomer forever, which is the
     * "抢占风暴" the audit warns about.
     */
    data class Preempt(
        val victims: Set<ControlSurfaceKind>,
        val cause: SurfacePreemptCause,
    ) : SurfaceDecision

    /** Do not mount. [holders] names who is in the way, for the diagnostic line. */
    data class Reject(
        val reason: SurfaceRejectReason,
        val holders: Set<ControlSurfaceKind> = emptySet(),
    ) : SurfaceDecision {
        val diagnostic: String
            get() = if (holders.isEmpty()) {
                reason.diagnostic
            } else {
                reason.diagnostic + ";holders=" + holders.joinToString(",") { it.name }
            }
    }
}

/**
 * Decides which control surface owns the target decor. Pure: no views, no Android types, no clocks.
 *
 * Three invariants (A2 §1.1), all expiring through tests in `ControlSurfacePolicyTest`:
 *
 * 1. **INV-1**: the decision gate and the restriction page are never mounted at the same time. The
 *    newcomer takes over (the blocking evidence is newer than the page it replaces) and the evicted
 *    one is invalidated once — [SurfaceDecision.Preempt].
 * 2. **INV-8**: the top banner never participates in exclusion. While any full-screen surface is
 *    mounted, a banner request is admitted **degraded** to a non-full-screen strip rather than
 *    rejected or allowed to cover the panel (A2 R3: a full-screen banner keeps eating touches while
 *    the user cannot see it).
 * 3. **Idempotency**: repeating the same request returns [SurfaceDecision.Admit] with
 *    `alreadyMounted = true`, so a 1-second re-check cannot stack a second view.
 *
 * Deliberately *not* modelled here: whether the surface actually became visible (that is
 * `BannerOcclusionPolicy` / the visibility receipts), and how the host stores the owner (that is the
 * coordinator's field, A2 §1.3.2).
 */
object ControlSurfacePolicy {

    fun decide(current: Set<ControlSurfaceKind>, request: SurfaceRequest): SurfaceDecision {
        // Idempotent repeat: same kind, same owner, nothing to evict (A2 §1.3.3).
        if (request.kind in current) {
            return SurfaceDecision.Admit(
                fullScreen = request.fullScreen,
                alreadyMounted = true,
                degradedFromFullScreen = false,
            )
        }

        val screenOwners = current.filter { SurfacePriority.occupiesScreen(it) }.toSet()

        // Decorations never fight and are never refused; they only lose their full-screen claim
        // while an exclusive surface is up (INV-8).
        if (!request.consumesTouch) {
            val degrade = request.fullScreen && screenOwners.isNotEmpty()
            return SurfaceDecision.Admit(
                fullScreen = request.fullScreen && !degrade,
                degradedFromFullScreen = degrade,
            )
        }

        // A2 R1: the hostile pair overrides rank in both directions.
        val hostile = screenOwners.firstOrNull { SurfacePriority.areHostile(request.kind, it) }
        if (hostile != null) {
            return if (request.preempts) {
                SurfaceDecision.Preempt(setOf(hostile), SurfacePreemptCause.HOSTILE_PAIR)
            } else {
                SurfaceDecision.Reject(SurfaceRejectReason.PREEMPT_NOT_ALLOWED, setOf(hostile))
            }
        }

        val blockers = screenOwners.filter { !SurfacePriority.preempts(request.kind, it) }.toSet()
        if (blockers.isNotEmpty()) {
            // Equal or higher rank already owns the screen: wait for a natural event, do not retry
            // in a loop (A2 §1.3.3 "不重试").
            return SurfaceDecision.Reject(SurfaceRejectReason.SAME_OR_LOWER_PRIORITY, blockers)
        }

        if (screenOwners.isEmpty()) {
            return SurfaceDecision.Admit(fullScreen = request.fullScreen)
        }

        return if (request.preempts) {
            SurfaceDecision.Preempt(screenOwners, SurfacePreemptCause.HIGHER_PRIORITY)
        } else {
            SurfaceDecision.Reject(SurfaceRejectReason.PREEMPT_NOT_ALLOWED, screenOwners)
        }
    }

    /**
     * The owner set after [decision] is honoured, so callers never hand-roll the state update.
     *
     * Keeping this next to [decide] is what makes INV-1 checkable: no sequence of requests can leave
     * both the gate and the restriction page in the returned set.
     */
    fun applyAfterDecision(
        current: Set<ControlSurfaceKind>,
        request: SurfaceRequest,
        decision: SurfaceDecision,
    ): Set<ControlSurfaceKind> = when (decision) {
        is SurfaceDecision.Admit -> current + request.kind
        is SurfaceDecision.Preempt -> (current - decision.victims) + request.kind
        is SurfaceDecision.Reject -> current
    }
}
