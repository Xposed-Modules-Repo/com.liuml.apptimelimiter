package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPreOpenAuthorityPolicyTest {
    @Test fun trustedPersonalSnapshotCanHandleFixedWaitAndKnownDailyUsage() {
        assertFalse(LocalPreOpenAuthorityPolicy.requiresAuthority(true, false, false, false, true, true))
        assertFalse(LocalPreOpenAuthorityPolicy.requiresAuthority(true, false, false, false, false, false))
    }

    @Test fun missingRuleOrDailyMeasurementRequiresAuthority() {
        assertTrue(LocalPreOpenAuthorityPolicy.requiresAuthority(false, false, false, false, false, true))
        assertTrue(LocalPreOpenAuthorityPolicy.requiresAuthority(true, false, false, false, true, false))
    }

    @Test fun sharedQuotasLaunchCapsAndDynamicWaitRequireAuthority() {
        assertTrue(LocalPreOpenAuthorityPolicy.requiresAuthority(true, true, false, false, false, true))
        assertTrue(LocalPreOpenAuthorityPolicy.requiresAuthority(true, false, true, false, false, true))
        assertTrue(LocalPreOpenAuthorityPolicy.requiresAuthority(true, false, false, true, false, true))
    }
}
