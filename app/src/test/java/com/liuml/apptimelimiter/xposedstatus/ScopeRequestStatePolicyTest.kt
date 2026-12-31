package com.liuml.apptimelimiter.xposedstatus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-SCOPE：作用域申请的代次消耗与三态推导。
 *
 * 这组测试守的是两个曾经的现场缺陷：
 * 1. 申请还没批准就把代次记掉 → 之后每次自动同步都跳过 → 永远不再申请；
 * 2. 界面只有“未加入作用域”一种说法，看不出是“没申请过”还是“等你点通知”。
 */
class ScopeRequestStatePolicyTest {
    @Test
    fun revokedScopeNeedsDeliberateApprovalEvenWhenAnotherPackageChangesTheGeneration() {
        val desired = setOf("revoked", "firstTime", "current")
        val actual = setOf("current")
        val managed = setOf("revoked", "current", "removedRule")
        val revoked = ScopeAutoRequestPolicy.revokedPackages(desired, actual, managed, frameworkReadable = true)
        assertEquals(setOf("revoked"), revoked)
        assertEquals(
            setOf("firstTime"),
            ScopeAutoRequestPolicy.requestPackages(desired - actual, revoked, false, false),
        )
        assertEquals(
            setOf("revoked", "firstTime"),
            ScopeAutoRequestPolicy.requestPackages(desired - actual, revoked, false, true),
        )
    }

    @Test
    fun unavailableFrameworkDoesNotTreatCachedScopeAsARevocation() {
        assertEquals(
            emptySet<String>(),
            ScopeAutoRequestPolicy.revokedPackages(setOf("app"), emptySet(), setOf("app"), frameworkReadable = false),
        )
    }
    @Test
    fun aRecentRequestDoesNotSuppressReEnabledScope() {
        assertFalse(ScopeAutoRequestPolicy.isInRetryWindow("49:apps", "47:apps", 1_000L, 2_000L))
        assertFalse(ScopeAutoRequestPolicy.isInRetryWindow("49:apps", null, 1_000L, 2_000L))
    }

    @Test
    fun theSameGenerationSuppressesDuplicatesForTenMinutes() {
        assertTrue(ScopeAutoRequestPolicy.isInRetryWindow("49:apps", "49:apps", 1_000L, 600_999L))
        assertFalse(ScopeAutoRequestPolicy.isInRetryWindow("49:apps", "49:apps", 1_000L, 601_000L))
        assertFalse(ScopeAutoRequestPolicy.isInRetryWindow("49:apps", "49:apps", 2_000L, 1_000L))
    }

    @Test
    fun unapprovedRequestDoesNotConsumeTheAutoGeneration() {
        // 用户没点 LSPosed 通知：一个都没批，代次必须留着，下次自动同步还要重试。
        assertFalse(
            ScopeAutoRequestPolicy.shouldConsumeGeneration(
                automatic = true,
                approvedCount = 0,
                pendingCount = 3,
                errorMessage = null,
            ),
        )
        assertFalse(
            ScopeAutoRequestPolicy.shouldConsumeGeneration(
                automatic = true,
                approvedCount = 0,
                pendingCount = 0,
                errorMessage = null,
            ),
        )
    }

    @Test
    fun approvedRequestConsumesTheAutoGeneration() {
        assertTrue(
            ScopeAutoRequestPolicy.shouldConsumeGeneration(
                automatic = true,
                approvedCount = 3,
                pendingCount = 0,
                errorMessage = null,
            ),
        )
    }

    @Test
    fun partiallyApprovedRequestKeepsRetrying() {
        assertFalse(
            ScopeAutoRequestPolicy.shouldConsumeGeneration(
                automatic = true,
                approvedCount = 1,
                pendingCount = 2,
                errorMessage = null,
            ),
        )
    }

    @Test
    fun manualRequestNeverConsumesTheAutoGeneration() {
        // 人工申请永远不该替自动流程“记账”，否则下一次自动同步会被它连坐跳过。
        assertFalse(
            ScopeAutoRequestPolicy.shouldConsumeGeneration(
                automatic = false,
                approvedCount = 3,
                pendingCount = 0,
                errorMessage = null,
            ),
        )
    }

    @Test
    fun anErrorKeepsTheRequestRetryable() {
        assertFalse(
            ScopeAutoRequestPolicy.shouldConsumeGeneration(
                automatic = true,
                approvedCount = 3,
                pendingCount = 0,
                errorMessage = "Xposed service changed",
            ),
        )
    }

    @Test
    fun nothingPendingCarriesNoRequestState() {
        assertNull(ScopeRequestStatePolicy.resolve(0, 0, null, 0L))
        assertNull(ScopeRequestStatePolicy.resolve(0, 0, null, 123L))
    }

    @Test
    fun pendingWithoutAnyRequestIsNotRequested() {
        assertEquals(
            ScopeRequestState.NOT_REQUESTED,
            ScopeRequestStatePolicy.resolve(
                pendingCount = 2,
                failedCount = 0,
                lastError = null,
                lastRequestAtMillis = 0L,
            ),
        )
    }

    @Test
    fun anIssuedRequestAwaitsApproval() {
        assertEquals(
            ScopeRequestState.AWAITING_APPROVAL,
            ScopeRequestStatePolicy.resolve(
                pendingCount = 2,
                failedCount = 0,
                lastError = null,
                lastRequestAtMillis = 1_700_000_000_000L,
            ),
        )
    }

    @Test
    fun failureOutranksAwaitingApproval() {
        // 失败应用与 lastError 都必须压过“待批准”，否则用户会一直等一个已经失败的申请。
        assertEquals(
            ScopeRequestState.FAILED,
            ScopeRequestStatePolicy.resolve(2, 2, null, 1_700_000_000_000L),
        )
        assertEquals(
            ScopeRequestState.FAILED,
            ScopeRequestStatePolicy.resolve(0, 1, null, 0L),
        )
        assertEquals(
            ScopeRequestState.FAILED,
            ScopeRequestStatePolicy.resolve(2, 0, "Xposed service changed", 1_700_000_000_000L),
        )
    }
}
