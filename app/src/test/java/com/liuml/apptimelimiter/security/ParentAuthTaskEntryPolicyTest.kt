package com.liuml.apptimelimiter.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentAuthTaskEntryPolicyTest {
    private val target = "test.target"
    private val uid = 10123
    private val managerUid = 10555

    @Test
    fun missingLaunchUidStillRequiresAndroidResultCallerWithInstalledUid() {
        val caller = ParentAuthTaskEntryPolicy.verifiedCaller(target, uid, -1, managerUid, requireLaunchUid = false)
        assertEquals(ParentAuthTaskEntryPolicy.Caller(target, uid), caller)
        assertTrue(ParentAuthTaskEntryPolicy.permitsConsumption(uid, target, caller))
        assertNull(ParentAuthTaskEntryPolicy.verifiedCaller(null, uid, -1, managerUid, requireLaunchUid = false))
        assertNull(ParentAuthTaskEntryPolicy.verifiedCaller(target, -1, -1, managerUid, requireLaunchUid = false))
        assertNull(ParentAuthTaskEntryPolicy.verifiedCaller(target, managerUid, -1, managerUid, requireLaunchUid = false))
    }

    @Test
    fun visibleLaunchUidMustMatchAndroidResultCallerUid() {
        assertEquals(ParentAuthTaskEntryPolicy.Caller(target, uid),
            ParentAuthTaskEntryPolicy.verifiedCaller(target, uid, uid, managerUid, requireLaunchUid = true))
        assertNull(ParentAuthTaskEntryPolicy.verifiedCaller(target, uid, uid + 1, managerUid, requireLaunchUid = true))
        assertNull(ParentAuthTaskEntryPolicy.verifiedCaller(target, uid, -1, managerUid, requireLaunchUid = true))
    }

    @Test
    fun proofMustMatchBothTargetAndOriginalUidAndCannotCrossIntoManagerPath() {
        assertFalse(ParentAuthTaskEntryPolicy.permitsConsumption(uid, target, null))
        assertFalse(ParentAuthTaskEntryPolicy.permitsConsumption(uid, target, ParentAuthTaskEntryPolicy.Caller("test.other", uid)))
        assertFalse(ParentAuthTaskEntryPolicy.permitsConsumption(uid, target, ParentAuthTaskEntryPolicy.Caller(target, uid + 1)))
        assertFalse(ParentAuthTaskEntryPolicy.permitsConsumption(null, target, ParentAuthTaskEntryPolicy.Caller(target, uid)))
        assertTrue(ParentAuthTaskEntryPolicy.permitsConsumption(null, target, null))
    }
}
