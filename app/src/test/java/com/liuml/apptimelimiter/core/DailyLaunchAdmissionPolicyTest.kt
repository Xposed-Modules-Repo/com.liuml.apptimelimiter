package com.liuml.apptimelimiter.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyLaunchAdmissionPolicyTest {
    private val day = LocalDate.of(2026, 12, 16)
    private val policy = DailyLaunchAdmissionPolicy

    @Test fun hookUnknownFinishesAsTemporary() = unknownFinishesAsTemporary()

    @Test fun ordinaryUnknownFinishesAsTemporary() = unknownFinishesAsTemporary()

    private fun unknownFinishesAsTemporary() {
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Retry(150), policy.decide(null, 1))
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Retry(350), policy.decide(null, 2))
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Temporary(DailyLaunchAdmissionPolicy.TemporaryCause.UNCONFIRMED),
            policy.decide(null, 3))
    }

    @Test fun undeliveredFirstRequestCanCommitOnRetry() {
        val requestId = "opening:001"
        assertTrue(policy.decide(null, 1) is DailyLaunchAdmissionPolicy.Decision.Retry)
        val committed = commit(null, requestId, 2, 250L)
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Admitted(false), policy.decide(reply(committed, 2), 2))
        assertEquals(1, committed.state.used)
    }

    @Test fun lostReplyAfterLastSlotIsRecoveredBySameRequestBeforeQuotaCheck() {
        val requestId = "opening:001"
        val committed = commit(null, requestId, 1)
        assertTrue(policy.decide(null, 1) is DailyLaunchAdmissionPolicy.Decision.Retry)
        val recovered = commit(committed.state, requestId, 1, 250L)
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Admitted(true), policy.decide(reply(recovered, 1), 2))
        assertEquals(committed.state, recovered.state)
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Exhausted(1, 1),
            denial(committed.state, "opening:002", 1, 2))
    }

    @Test fun liveReservationsAreTemporaryAndExpiredReservationsLeaveAFreeSlot() {
        val state = DailyLaunchQuotaPolicy.State(day, 0, mapOf("opening:002" to 100L))
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Retry(150), denial(state, "opening:001", 1, 1))
        assertEquals(DailyLaunchAdmissionPolicy.Decision.Temporary(DailyLaunchAdmissionPolicy.TemporaryCause.RESERVATIONS_FULL),
            denial(state, "opening:001", 1, 3))
        assertEquals(1, commit(state, "opening:001", 1, 120_100L).state.used)
    }

    @Test fun ordinaryCorruptReadCannotPreemptAdmissionAsExhausted() {
        assertEquals(false, DailyLaunchCountPolicy.reached(true, DailyLaunchCountPolicy.UNKNOWN, 1))
        assertEquals(true, DailyLaunchCountPolicy.reached(true, 1, 1))
    }

    @Test fun corruptAndLegacyAmbiguousReceiptsCannotBeUsedAsExhaustion() {
        val temporary = DailyLaunchAdmissionPolicy.Decision.Temporary(DailyLaunchAdmissionPolicy.TemporaryCause.UNCONFIRMED)
        assertEquals(temporary, policy.decide(DailyLaunchAdmissionPolicy.Reply(false, -1, 5, "state_corrupt"), 3))
        assertEquals(temporary, policy.decide(DailyLaunchAdmissionPolicy.Reply(false, 4, 5, "daily_launch_limit"), 3))
        assertEquals(temporary, policy.decide(DailyLaunchAdmissionPolicy.Reply(false, 5, 5, ""), 3))
        assertEquals(temporary, policy.decide(DailyLaunchAdmissionPolicy.Reply(true, -1, 5, ""), 3))
    }

    @Test fun inactiveRuleCallerMismatchAndChangedContextStopWithoutRetry() {
        listOf("launch_limit_inactive", "caller_mismatch", "launch_context_changed").forEach { reason ->
            assertEquals(DailyLaunchAdmissionPolicy.Decision.Invalidated(reason),
                policy.decide(DailyLaunchAdmissionPolicy.Reply(false, -1, -1, reason), 1))
        }
    }

    @Test fun priorDayCountDoesNotMakeThisDayExhausted() {
        assertEquals(1, commit(DailyLaunchQuotaPolicy.State(day.minusDays(1), 5), "opening:001", 1).state.used)
    }

    private fun commit(state: DailyLaunchQuotaPolicy.State?, id: String, limit: Int, time: Long = 100L):
        DailyLaunchQuotaPolicy.Decision.Committed {
        val reserved = DailyLaunchQuotaPolicy.reserve(state, day, time, id, limit, distinguishReservations = true)
            as DailyLaunchQuotaPolicy.Decision.Reserved
        return DailyLaunchQuotaPolicy.commit(reserved.state, day, time, id, limit)
            as DailyLaunchQuotaPolicy.Decision.Committed
    }

    private fun reply(result: DailyLaunchQuotaPolicy.Decision.Committed, limit: Int) =
        DailyLaunchAdmissionPolicy.Reply(true, result.state.used, limit, if (result.duplicate) "duplicate" else "")

    private fun denial(state: DailyLaunchQuotaPolicy.State, id: String, limit: Int, attempt: Int):
        DailyLaunchAdmissionPolicy.Decision {
        val denied = DailyLaunchQuotaPolicy.reserve(state, day, 100L, id, limit, distinguishReservations = true)
            as DailyLaunchQuotaPolicy.Decision.Denied
        return policy.decide(DailyLaunchAdmissionPolicy.Reply(false, denied.used ?: -1, limit, denied.reason), attempt)
    }
}
