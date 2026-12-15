package com.liuml.apptimelimiter.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-2 签发端的纯判定矩阵：谁能拿到管控页入口令牌。
 *
 * 令牌只是“证明这次 intent 是管理端为该 uid + 目标包当场签的”，不能扩大允许集合，
 * 所以签发条件必须比闸门更严：本进程不发、未管理的不发、目标包不在管理集合也不发。
 */
class ControlEntryTokenIssuerTest {

    private val selfUid = 10001
    private val managed = setOf("com.managed.one", "com.managed.two")

    private fun decide(
        callerUid: Int = 10002,
        callerPackages: Set<String> = setOf("com.managed.one"),
        targetPackage: String? = null,
    ) = ControlEntryTokenIssuer.decide(
        callerUid = callerUid,
        callerPackages = callerPackages,
        managedPackages = managed,
        targetPackage = targetPackage,
        selfUid = selfUid,
    )

    @Test
    fun theManagerProcessCannotMintATokenForItself() {
        val decision = decide(callerUid = selfUid)
        assertEquals(ControlEntryTokenIssuer.Rejection.SELF_CALLER, decision.rejection)
        assertFalse(decision.mayIssue)
    }

    @Test
    fun anUnmanagedCallerCannotMintAToken() {
        val decision = decide(callerPackages = setOf("com.example.stranger"))
        assertEquals(ControlEntryTokenIssuer.Rejection.UNMANAGED_CALLER, decision.rejection)
        assertFalse(decision.mayIssue)
    }

    @Test
    fun aCallerWithoutAnyResolvablePackageIsUnknown() {
        assertEquals(
            ControlEntryTokenIssuer.Rejection.UNKNOWN_CALLER,
            decide(callerPackages = emptySet()).rejection,
        )
        assertEquals(
            ControlEntryTokenIssuer.Rejection.UNKNOWN_CALLER,
            decide(callerUid = -1, callerPackages = setOf("com.managed.one")).rejection,
        )
    }

    @Test
    fun aManagedCallerMayMintForItself() {
        val decision = decide()
        assertEquals(ControlEntryTokenIssuer.Rejection.NONE, decision.rejection)
        assertTrue(decision.mayIssue)
    }

    @Test
    fun aBlankTargetMeansTheCallerItself() {
        assertTrue(decide(targetPackage = "   ").mayIssue)
    }

    @Test
    fun aManagedCallerMayNotMintForAPackageOutsideTheManagedSet() {
        val decision = decide(targetPackage = "com.example.stranger")
        assertEquals(ControlEntryTokenIssuer.Rejection.INVALID_TARGET, decision.rejection)
        assertFalse(decision.mayIssue)
    }

    @Test
    fun aManagedCallerMayMintForAnotherManagedPackage() {
        assertTrue(decide(targetPackage = "com.managed.two").mayIssue)
    }

    @Test
    fun aSharedUidWithOneManagedPackageStillQualifies() {
        // 多包同 uid（共享 uid / 工作资料）时，只要有一个包在管理集合里就算已管控调用方。
        assertTrue(decide(callerPackages = setOf("com.example.sibling", "com.managed.one")).mayIssue)
    }

    @Test
    fun aVerdictIsNeverAcceptedWithoutATokenBody() {
        // 判定通过但没有令牌体（签发失败）不能算 accepted，否则闸门会拿到空令牌再被拒。
        assertFalse(ControlEntryTokenIssuer.Verdict(ControlEntryTokenIssuer.Rejection.NONE).accepted)
        assertFalse(
            ControlEntryTokenIssuer.Verdict(ControlEntryTokenIssuer.Rejection.NONE, issued = "  ").accepted,
        )
        assertTrue(
            ControlEntryTokenIssuer.Verdict(ControlEntryTokenIssuer.Rejection.NONE, issued = "v1.body").accepted,
        )
        assertFalse(
            ControlEntryTokenIssuer.Verdict(ControlEntryTokenIssuer.Rejection.UNMANAGED_CALLER, issued = "v1.body")
                .accepted,
        )
    }

    @Test
    fun rejectionWiresAreStableDiagnosticStrings() {
        assertEquals("self_caller", ControlEntryTokenIssuer.Rejection.SELF_CALLER.wire)
        assertEquals("unknown_caller", ControlEntryTokenIssuer.Rejection.UNKNOWN_CALLER.wire)
        assertEquals("unmanaged_caller", ControlEntryTokenIssuer.Rejection.UNMANAGED_CALLER.wire)
        assertEquals("invalid_target", ControlEntryTokenIssuer.Rejection.INVALID_TARGET.wire)
        assertEquals("issue_failed", ControlEntryTokenIssuer.Rejection.ISSUE_FAILED.wire)
    }
}
