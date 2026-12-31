package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ForceStopEnhancement
import com.liuml.apptimelimiter.data.ProtectionMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionExecutionPolicyTest {
    @Test
    fun managerOffersCloseOnlyForItsConfirmedTaskAndChosenExecutor() {
        val offer = ProtectionExecutionPolicy::canOfferManagedTaskClose
        val ordinary = ProtectionMode.ACCESSIBILITY
        assertFalse(offer(ordinary, ForceStopEnhancement.NONE, true, true))
        assertFalse(offer(ordinary, ForceStopEnhancement.ROOT, false, true))
        assertTrue(offer(ordinary, ForceStopEnhancement.ROOT, true, false))
        assertFalse(offer(ordinary, ForceStopEnhancement.SHIZUKU, true, false))
        assertFalse(offer(ordinary, ForceStopEnhancement.SHIZUKU, false, true))
        assertTrue(offer(ordinary, ForceStopEnhancement.SHIZUKU, true, true))
        assertFalse(offer(ProtectionMode.XPOSED, ForceStopEnhancement.ROOT, true, true))
    }

    @Test
    fun `LSPosed and non root execution are mutually exclusive`() {
        assertTrue(ProtectionExecutionPolicy.hookMayExecute(ProtectionMode.XPOSED))
        assertFalse(ProtectionExecutionPolicy.nonRootMayExecute(ProtectionMode.XPOSED))

        listOf(ProtectionMode.ACCESSIBILITY).forEach { mode ->
            assertFalse(ProtectionExecutionPolicy.hookMayExecute(mode))
            assertFalse(ProtectionExecutionPolicy.acceptHookSideEffect(mode))
            assertFalse(
                ProtectionExecutionPolicy.acceptUsageReport(
                    mode = mode,
                    trustedManagerRequest = false,
                ),
            )
            assertTrue(
                ProtectionExecutionPolicy.acceptUsageReport(
                    mode = mode,
                    trustedManagerRequest = true,
                ),
            )
            assertTrue(ProtectionExecutionPolicy.nonRootMayExecute(mode))
            assertFalse(
                ProtectionExecutionPolicy.ruleSnapshotMayExecute(
                    mode,
                    trustedNonRootRequest = false,
                ),
            )
            assertTrue(
                ProtectionExecutionPolicy.ruleSnapshotMayExecute(
                    mode,
                    trustedNonRootRequest = true,
                ),
            )
        }
        assertFalse(
            ProtectionExecutionPolicy.ruleSnapshotMayExecute(
                ProtectionMode.XPOSED,
                trustedNonRootRequest = true,
            ),
        )
        assertTrue(
            ProtectionExecutionPolicy.acceptUsageReport(
                mode = ProtectionMode.XPOSED,
                trustedManagerRequest = false,
            ),
        )
    }
}
