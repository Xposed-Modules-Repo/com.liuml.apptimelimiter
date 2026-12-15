package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeChangeOrderingPolicyTest {
    @Test fun `a saved rule commits the running segment before it resets`() {
        assertEquals(
            listOf(RuntimeStep.CommitSegment, RuntimeStep.ApplyRuntimeReset),
            RuntimeChangeOrderingPolicy.steps(RuntimeEvent.RULE_SAVED),
        )
    }

    @Test fun `midnight and mode hand-over reset exactly like a saved rule`() {
        val saved = RuntimeChangeOrderingPolicy.steps(RuntimeEvent.RULE_SAVED)

        assertEquals(saved, RuntimeChangeOrderingPolicy.steps(RuntimeEvent.DAY_ROLLOVER))
        assertEquals(saved, RuntimeChangeOrderingPolicy.steps(RuntimeEvent.MODE_SWITCH))
    }

    @Test fun `leaving or dying only closes the segment`() {
        val closed = listOf(RuntimeStep.CommitSegment)

        assertEquals(closed, RuntimeChangeOrderingPolicy.steps(RuntimeEvent.BACKGROUND_EXIT))
        assertEquals(closed, RuntimeChangeOrderingPolicy.steps(RuntimeEvent.PROCESS_EXIT))
    }

    @Test fun `entering the foreground never touches a running rule`() {
        assertEquals(
            emptyList<RuntimeStep>(),
            RuntimeChangeOrderingPolicy.steps(RuntimeEvent.FOREGROUND_ENTER),
        )
    }

    @Test fun `no step list pretends to persist what the commit already wrote`() {
        RuntimeEvent.values().forEach { event ->
            assertFalse(
                "$event must not emit a separate persist step",
                RuntimeStep.PersistState in RuntimeChangeOrderingPolicy.steps(event),
            )
        }
    }

    @Test fun `every event keeps the commit no later than the reset`() {
        RuntimeEvent.values().forEach { event ->
            val steps = RuntimeChangeOrderingPolicy.steps(event)

            assertTrue("$event must be ordered", RuntimeChangeOrderingPolicy.isOrdered(steps))
            assertTrue(
                "$event must honour its own contract",
                RuntimeChangeOrderingPolicy.violations(event, steps).isEmpty(),
            )
        }
    }

    @Test fun `a reset before the commit is reported, not accepted`() {
        val wrong = listOf(RuntimeStep.ApplyRuntimeReset, RuntimeStep.CommitSegment)

        assertFalse(RuntimeChangeOrderingPolicy.isOrdered(wrong))
        assertTrue(
            RuntimeChangeOrderingPolicy.violations(RuntimeEvent.RULE_SAVED, wrong)
                .any { it.startsWith("COMMIT_AFTER_RESET") },
        )
    }

    @Test fun `a rule change that forgot to reset is flagged`() {
        val missingReset = listOf(RuntimeStep.CommitSegment)

        assertTrue(
            RuntimeChangeOrderingPolicy.violations(RuntimeEvent.RULE_SAVED, missingReset)
                .any { it.startsWith("MISSING_RESET") },
        )
    }

    @Test fun `a segment close that resets anyway is flagged`() {
        val unexpected = listOf(RuntimeStep.CommitSegment, RuntimeStep.ApplyRuntimeReset)

        assertTrue(
            RuntimeChangeOrderingPolicy.violations(RuntimeEvent.BACKGROUND_EXIT, unexpected)
                .contains("UNEXPECTED_RESET event=BACKGROUND_EXIT"),
        )
    }

    @Test fun `resetting twice is flagged`() {
        val twice = listOf(
            RuntimeStep.CommitSegment,
            RuntimeStep.ApplyRuntimeReset,
            RuntimeStep.ApplyRuntimeReset,
        )

        assertTrue(
            RuntimeChangeOrderingPolicy.violations(RuntimeEvent.RULE_SAVED, twice)
                .contains("RESET_MORE_THAN_ONCE"),
        )
    }

    @Test fun `a recorder checks what actually ran, not the table`() {
        val recorder = RuntimeChangeOrderingPolicy.RuntimeStepRecorder(RuntimeEvent.RULE_SAVED)

        recorder.record(RuntimeStep.CommitSegment).record(RuntimeStep.ApplyRuntimeReset)

        assertEquals(
            listOf(RuntimeStep.CommitSegment, RuntimeStep.ApplyRuntimeReset),
            recorder.executed(),
        )
        assertTrue(recorder.violations().isEmpty())
    }

    @Test fun `a recorder catches a call site that reset first`() {
        val recorder = RuntimeChangeOrderingPolicy.RuntimeStepRecorder(RuntimeEvent.MODE_SWITCH)

        recorder.record(RuntimeStep.ApplyRuntimeReset).record(RuntimeStep.CommitSegment)

        assertEquals(
            listOf("COMMIT_AFTER_RESET"),
            recorder.violations(),
        )
    }
}
