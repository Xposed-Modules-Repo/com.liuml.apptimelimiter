package com.liuml.apptimelimiter.ipc

import com.liuml.apptimelimiter.core.DailyLaunchAdmissionPolicy as Admission
import com.liuml.apptimelimiter.data.ProtectionMode
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DailyLaunchTransportFaultTest {
    private val day = LocalDate.of(2026, 12, 16)
    private fun scope(mode: ProtectionMode) = DailyLaunchTransportScope(
        DailyLaunchTransportFault.TARGET, mode, day, 42L, 77L, 92L, "original-request", 3_000L,
    )

    private fun arm(phase: DailyLaunchTransportFault.Phase, mode: ProtectionMode) =
        DailyLaunchTransportFault.Arm(phase, mode, day, 42L, 77L, 92L, 6, 50_000L)

    @Test fun beforeDispatchNeverInvokesTheLedgerAndSameIdRetries() {
        for (mode in ProtectionMode.entries) {
            val fault = DailyLaunchTransportFault()
            val request = scope(mode)
            val config = arm(DailyLaunchTransportFault.Phase.BEFORE_DISPATCH, mode)
            var markerPresent = true
            fun claim() = fault.claim(request, 6, 1_000L, { config.takeIf { markerPresent } }, {
                markerPresent = false
                true
            })
            var calls = 0
            var drops = 0
            fun ledger() = Admission.Reply(true, ++calls, 1, "")
            val first = requireNotNull(claim())
            val reply = fault.dispatch(first, ::ledger, { error("No ledger response should be observed") },
                { _, result -> assertNull(result); drops++ })
            assertNull(reply)
            assertEquals(0, calls)
            assertEquals(1, drops)
            assertEquals(Admission.Decision.Retry(150L), Admission.decide(reply, 1))
            assertNull(fault.takeRetry(request.copy(requestId = "different-request"), 1_150L))
            assertNull(fault.takeRetry(request.copy(modeGeneration = 78L), 1_150L))
            assertEquals(first, fault.takeRetry(request, 1_150L))
            val retry = fault.dispatch(claim(), ::ledger, { false }, { _, _ -> fail("Dropped a second reply") })
            assertEquals(Admission.Decision.Admitted(false), Admission.decide(retry, 2))
            assertEquals(1, calls)
        }
    }

    @Test fun afterCommitDropsOnlyFreshCommittedReplyAndKeepsAnExactReceipt() {
        for (mode in ProtectionMode.entries) {
            val fault = DailyLaunchTransportFault()
            val request = scope(mode)
            val configured = arm(DailyLaunchTransportFault.Phase.AFTER_COMMIT, mode)
            val first = fault.claim(request, 6, 1_000L, { configured }, { true })
            val receipts = mutableSetOf<String>()
            fun ledger(): Admission.Reply {
                val added = receipts.add(request.requestId)
                return Admission.Reply(true, receipts.size, 1, if (added) "" else "duplicate")
            }
            val reply = fault.dispatch(first, ::ledger, { it.reason.isEmpty() && request.requestId in receipts },
                { _, result -> assertEquals(1, result!!.used) })
            assertNull(reply)
            assertEquals(setOf(request.requestId), receipts)
            assertEquals(Admission.Decision.Retry(150L), Admission.decide(reply, 1))
            assertNotNull(fault.takeRetry(request, 1_150L))
            assertEquals(Admission.Decision.Admitted(true), Admission.decide(ledger(), 2))
            assertNull(fault.takeRetry(request, 1_350L))
            assertEquals(1, receipts.size)
        }
    }

    @Test fun noMarkerOrRejectedClaimDoesNotChangeTheReturnValue() {
        val fault = DailyLaunchTransportFault()
        val request = scope(ProtectionMode.ACCESSIBILITY)
        val config = arm(DailyLaunchTransportFault.Phase.AFTER_COMMIT, request.mode)
        val denied = Admission.Reply(false, 1, 1, "daily_launch_limit")
        val duplicate = Admission.Reply(true, 1, 1, "duplicate")
        assertNull(fault.claim(request, 6, 1_000L, { null }, { error("No file to remove") }))
        assertEquals(denied, fault.dispatch(null, { denied }, { error("No fault armed") }, { _, _ -> fail() }))
        for (reply in listOf(denied, duplicate)) {
            val first = requireNotNull(fault.claim(request, 6, 1_000L, { config }, { true }))
            assertEquals(reply, fault.dispatch(first, { reply }, { it.accepted && it.reason.isEmpty() },
                { _, _ -> fail("Denial/replay must pass through") }))
            assertNull(fault.takeRetry(request, 1_150L))
        }
    }

    @Test fun onlyCurrentFixtureScopeCanConsumeMarker() {
        val fault = DailyLaunchTransportFault()
        val x = scope(ProtectionMode.XPOSED)
        val config = arm(DailyLaunchTransportFault.Phase.AFTER_COMMIT, x.mode)
        for (request in listOf(x.copy(packageName = "other"), x.copy(mode = ProtectionMode.ACCESSIBILITY),
            x.copy(day = day.plusDays(1)), x.copy(ruleVersion = 43L), x.copy(modeGeneration = 78L),
            x.copy(rulesetGeneration = 93L), x.copy(deadlineElapsed = 1_000L))) {
            assertNull(fault.claim(request, 6, 1_000L, { config }, { error("Out-of-scope file use") }))
        }
        assertNull(fault.claim(x, 7, 1_000L, { config }, { error("Wrong boot") }))
        assertNull(fault.claim(x, 6, 1_000L, { config.copy(expiresElapsed = 1_000L) }, { error("Expired") }))
        assertNull(fault.claim(x, 6, 1_000L, { config.copy(expiresElapsed = 200_000L) }, { error("Unbounded") }))
        assertNull(fault.claim(x, 6, 1_000L, { config }, { false }))
        val first = requireNotNull(fault.claim(x, 6, 1_000L, { config }, { true }))
        assertNull(fault.claim(x, 6, 1_001L, { config }, { error("Already claimed") }))
        fault.dispatch(first, { 1 }, { true }, { _, _ -> })
        assertNull(fault.takeRetry(x, 3_000L))
    }

    @Test fun markerRequiresExactFieldsAndRecognizedEnums() {
        assertEquals(arm(DailyLaunchTransportFault.Phase.BEFORE_DISPATCH, ProtectionMode.XPOSED),
            DailyLaunchTransportFault.Arm.parse("BEFORE_DISPATCH XPOSED 2026-12-16 42 77 92 6 50000"))
        assertNull(DailyLaunchTransportFault.Arm.parse("before"))
        assertNull(DailyLaunchTransportFault.Arm.parse("RELEASE XPOSED 2026-12-16 42 77 92 6 50000"))
        assertNull(DailyLaunchTransportFault.Arm.parse("BEFORE_DISPATCH XPOSED 2026-12-16 42 77 92 6 50000 extra"))
    }
}
