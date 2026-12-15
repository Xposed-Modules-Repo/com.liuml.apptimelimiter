package com.liuml.apptimelimiter.core

/**
 * The runtime changes whose side effects must happen in a fixed order.
 *
 * 待接（T-EVT）：目前只有 [RuntimeEvent.RULE_SAVED] 有派发点（`AppTimeLimitHook.kt:4460`）。
 * 其余事件的值与步表都已定稿，但还没有调用方；接线前不要假设它们会到达策略。
 */
enum class RuntimeEvent {
    /** A freshly saved rule (or group) reached a running Hook process. */
    RULE_SAVED,

    /** The target app came to the foreground and a new segment may start. 待接（T-EVT-4）。 */
    FOREGROUND_ENTER,

    /** The target app left the foreground; its segment must be closed. 待接（T-EVT-3）。 */
    BACKGROUND_EXIT,

    /** The target process is going away; whatever it used must be written down. 待接（T-EVT-3）。 */
    PROCESS_EXIT,

    /** The wall clock crossed midnight while the process stayed alive. 待接（T-EVT-1）。 */
    DAY_ROLLOVER,

    /** The protection mode generation changed (XPOSED/ACCESSIBILITY hand-over). 待接（T-EVT-2）。 */
    MODE_SWITCH,
}

/** The side effects, in the only order that cannot lose or double-count usage. */
enum class RuntimeStep {
    /** Close and record the running foreground segment for the rule that was in force. */
    CommitSegment,

    /** Clear per-launch cycle, granted extension and day token. */
    ApplyRuntimeReset,

    /**
     * No longer part of any ordered step list.
     *
     * Persistence is not a separate step: [CommitSegment] already writes the segment it just closed,
     * and rule state is persisted by the repository that delivered it. The constant stays only so the
     * Hook's existing `when` keeps compiling; it is unreachable from [RuntimeChangeOrderingPolicy].
     */
    @Deprecated("Persistence is part of CommitSegment; no ordered step list emits this value.")
    PersistState,
}

/**
 * Turns "what happened" into "which side effects, in which order", and checks a *recorded* execution
 * against the invariant.
 *
 * The invariant this table exists for: [RuntimeStep.CommitSegment] must never run after
 * [RuntimeStep.ApplyRuntimeReset]. A reset clears the per-launch cycle and the granted extension, and
 * committing afterwards would charge that cleared state — or stop a clock that the reset already
 * stopped, counting the same usage twice. Callers may skip the whole list (an unchanged runtime
 * revision needs nothing), but they must never reorder it.
 */
object RuntimeChangeOrderingPolicy {
    private val RULE_CHANGED = listOf(
        RuntimeStep.CommitSegment,
        RuntimeStep.ApplyRuntimeReset,
    )
    private val SEGMENT_CLOSED = listOf(RuntimeStep.CommitSegment)
    private val SEGMENT_OPENED = emptyList<RuntimeStep>()

    fun steps(event: RuntimeEvent): List<RuntimeStep> = when (event) {
        RuntimeEvent.RULE_SAVED -> RULE_CHANGED
        RuntimeEvent.DAY_ROLLOVER -> RULE_CHANGED
        RuntimeEvent.MODE_SWITCH -> RULE_CHANGED
        RuntimeEvent.BACKGROUND_EXIT -> SEGMENT_CLOSED
        RuntimeEvent.PROCESS_EXIT -> SEGMENT_CLOSED
        RuntimeEvent.FOREGROUND_ENTER -> SEGMENT_OPENED
    }

    /** True when [steps] keeps every commit at or before the first runtime reset. */
    fun isOrdered(steps: List<RuntimeStep>): Boolean {
        val firstReset = steps.indexOf(RuntimeStep.ApplyRuntimeReset)
        if (firstReset < 0) return true
        return steps.withIndex().none { (index, step) ->
            step == RuntimeStep.CommitSegment && index > firstReset
        }
    }

    /**
     * Empty when the *executed* steps honoured [event]'s contract; otherwise the violated
     * expectations, ready for a diagnostic log.
     *
     * Pass what actually ran — never `steps(event)` itself, which would only compare the table with
     * itself. Use [RuntimeStepRecorder] to collect the real sequence.
     */
    fun violations(event: RuntimeEvent, executed: List<RuntimeStep>): List<String> {
        val problems = ArrayList<String>(2)
        if (!isOrdered(executed)) problems += "COMMIT_AFTER_RESET"
        if (executed.count { it == RuntimeStep.ApplyRuntimeReset } > 1) problems += "RESET_MORE_THAN_ONCE"
        val resetsRuntime = event == RuntimeEvent.RULE_SAVED ||
            event == RuntimeEvent.DAY_ROLLOVER ||
            event == RuntimeEvent.MODE_SWITCH
        if (resetsRuntime && RuntimeStep.ApplyRuntimeReset !in executed) {
            problems += "MISSING_RESET expected=ApplyRuntimeReset event=$event"
        }
        if (!resetsRuntime && RuntimeStep.ApplyRuntimeReset in executed) {
            problems += "UNEXPECTED_RESET event=$event"
        }
        return problems
    }

    /** Records the steps a call site actually executed, so [violations] has something real to check. */
    class RuntimeStepRecorder(val event: RuntimeEvent) {
        private val executed = ArrayList<RuntimeStep>(2)

        fun record(step: RuntimeStep): RuntimeStepRecorder {
            executed += step
            return this
        }

        fun executed(): List<RuntimeStep> = java.util.Collections.unmodifiableList(ArrayList(executed))

        fun violations(): List<String> = RuntimeChangeOrderingPolicy.violations(event, executed)
    }
}
