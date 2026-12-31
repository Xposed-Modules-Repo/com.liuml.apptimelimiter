package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalRuleDisableRequestTest {
    private val target = PersonalRuleDisableRequest.Target("test.first", 10L, 20L, 30L)

    @Test fun lockedRequestRequiresItsOwnVerification() {
        val first = PersonalRuleDisableRequest(target, requiresPin = true)
        val second = PersonalRuleDisableRequest(target, requiresPin = true)
        assertTrue(first.acceptVerifiedPin())
        assertFalse(second.claimWrite(lockRequiredNow = true))
        assertTrue(first.claimWrite(lockRequiredNow = true))
        assertFalse(second.claimWrite(lockRequiredNow = true))
    }

    @Test fun newRequestDoesNotInheritCompletedVerification() {
        val first = PersonalRuleDisableRequest(target, requiresPin = true)
        assertTrue(first.acceptVerifiedPin())
        assertTrue(first.claimWrite(lockRequiredNow = true))
        val next = PersonalRuleDisableRequest(target, requiresPin = true)
        assertFalse(next.claimWrite(lockRequiredNow = true))
        assertTrue(next.acceptVerifiedPin())
        assertTrue(next.claimWrite(lockRequiredNow = true))
    }

    @Test fun verifiedRequestCanClaimTheWriteOnlyOnce() {
        val request = PersonalRuleDisableRequest(target, requiresPin = true)
        assertTrue(request.acceptVerifiedPin())
        assertFalse(request.acceptVerifiedPin())
        assertTrue(request.claimWrite(lockRequiredNow = true))
        assertFalse(request.claimWrite(lockRequiredNow = true))
        assertFalse(request.acceptVerifiedPin())
    }

    @Test fun cancelledRequestRejectsLateVerification() {
        val request = PersonalRuleDisableRequest(target, requiresPin = true)
        request.cancel()
        assertFalse(request.acceptVerifiedPin())
        assertFalse(request.claimWrite(lockRequiredNow = true))
    }

    @Test fun cancellationAfterVerificationStillBlocksCommit() {
        val request = PersonalRuleDisableRequest(target, requiresPin = true)
        assertTrue(request.acceptVerifiedPin())
        request.cancel()
        assertFalse(request.claimWrite(lockRequiredNow = true))
    }

    @Test fun lockEnabledBeforeCommitCancelsTheDirectRequest() {
        val request = PersonalRuleDisableRequest(target, requiresPin = false)
        assertFalse(request.claimWrite(lockRequiredNow = true))
        assertFalse(request.claimWrite(lockRequiredNow = false))
    }

    @Test fun unlockedDirectRequestClaimsOneWrite() {
        val request = PersonalRuleDisableRequest(target, requiresPin = false)
        assertTrue(request.claimWrite(lockRequiredNow = false))
        assertFalse(request.claimWrite(lockRequiredNow = false))
    }

    @Test fun snapshotRequiresSameTargetRevisionAndRuleset() {
        assertTrue(target.matches(target, enabled = true, grouped = false))
        assertFalse(target.matches(target.copy(packageName = "test.second"), enabled = true, grouped = false))
        assertFalse(target.matches(target.copy(ruleVersion = 11L), enabled = true, grouped = false))
        assertFalse(target.matches(target.copy(groupVersion = 21L), enabled = true, grouped = false))
        assertFalse(target.matches(target.copy(rulesetGeneration = 31L), enabled = true, grouped = false))
        assertFalse(target.matches(target, enabled = true, grouped = true))
        assertFalse(target.matches(target, enabled = false, grouped = false))
    }
}
