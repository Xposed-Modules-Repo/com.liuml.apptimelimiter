package com.liuml.apptimelimiter.security

import com.liuml.apptimelimiter.security.ControlActivityEntryPolicy.Reason
import com.liuml.apptimelimiter.security.ControlActivityEntryPolicy.Request
import com.liuml.apptimelimiter.security.ControlActivityEntryPolicy.Token
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-SEC-1：六个 exported 管控页的调用方判定。
 *
 * 这些页面必须保持 exported（Hook 在目标应用进程里拉起），所以“谁能拉起”只能靠这里判定。
 * 任何一项变成放行，等于把家长验证页重新交给任意应用。
 */
class ControlActivityEntryPolicyTest {

    @Test
    fun taskPageAdmitsTheConfiguredResultCallerForItsOwnPackage() {
        assertTrue(ControlActivityEntryPolicy.allowsTaskResultCaller(
            "com.example.child", "com.example.child", "com.example.manager", setOf("com.example.child"),
        ))
    }

    @Test
    fun taskPageRejectsMissingMismatchedUnconfiguredAndManagerResultCallers() {
        val target = "com.example.child"
        val manager = "com.example.manager"
        val configured = setOf(target, manager, "com.example.other")
        assertFalse(ControlActivityEntryPolicy.allowsTaskResultCaller(null, target, manager, configured))
        assertFalse(ControlActivityEntryPolicy.allowsTaskResultCaller("com.example.other", target, manager, configured))
        assertFalse(ControlActivityEntryPolicy.allowsTaskResultCaller(target, target, manager, emptySet()))
        assertFalse(ControlActivityEntryPolicy.allowsTaskResultCaller(manager, manager, manager, configured))
    }

    private val selfUid = 10_000
    private val managedUid = 10_123
    private val strangerUid = 10_999

    private fun request(
        callerUid: Int,
        callerPackages: Set<String> = emptySet(),
        managedPackages: Set<String> = setOf("com.example.child"),
        targetPackage: String? = null,
        token: Token? = null,
        nowMillis: Long = 5_000L,
        restoring: Boolean = false,
    ) = Request(
        selfUid = selfUid,
        callerUid = callerUid,
        callerPackages = callerPackages,
        managedPackages = managedPackages,
        intentTargetPackage = targetPackage,
        token = token,
        nowElapsedMillis = nowMillis,
        restoring = restoring,
    )

    @Test
    fun theManagerProcessItselfIsAllowed() {
        val reason = ControlActivityEntryPolicy.decide(request(callerUid = selfUid))
        assertEquals(Reason.SELF, reason)
        assertTrue(ControlActivityEntryPolicy.isAllowed(reason))
    }

    @Test
    fun aManagedApplicationWithNoTokenIsAllowedBecauseTheHookRunsInItsProcess() {
        val reason = ControlActivityEntryPolicy.decide(
            request(
                callerUid = managedUid,
                callerPackages = setOf("com.example.child"),
                targetPackage = "com.example.child",
            ),
        )
        assertEquals(Reason.MANAGED_CALLER, reason)
        assertTrue(ControlActivityEntryPolicy.isAllowed(reason))
    }

    @Test
    fun aManagedApplicationMayNotOpenThePageForAnotherPackage() {
        val reason = ControlActivityEntryPolicy.decide(
            request(
                callerUid = managedUid,
                callerPackages = setOf("com.example.child"),
                targetPackage = "com.example.victim",
            ),
        )
        assertEquals(Reason.PACKAGE_MISMATCH, reason)
        assertFalse(ControlActivityEntryPolicy.isAllowed(reason))
    }

    @Test
    fun anUnrelatedApplicationWithoutATokenIsRejected() {
        val reason = ControlActivityEntryPolicy.decide(
            request(callerUid = strangerUid, callerPackages = setOf("com.example.phisher")),
        )
        assertEquals(Reason.NO_TOKEN, reason)
        assertFalse(ControlActivityEntryPolicy.isAllowed(reason))
    }

    @Test
    fun aValidTokenAllowsAnUnmanagedCallerOnce() {
        val token = Token(callerUid = strangerUid, targetPackage = "com.example.child", deadlineElapsedMillis = 9_000L, consumed = false)
        val reason = ControlActivityEntryPolicy.decide(
            request(
                callerUid = strangerUid,
                callerPackages = setOf("com.example.helper"),
                targetPackage = "com.example.child",
                token = token,
            ),
        )
        assertEquals(Reason.TOKEN, reason)
        assertTrue(ControlActivityEntryPolicy.isAllowed(reason))
    }

    @Test
    fun anExpiredTokenIsRejected() {
        val token = Token(callerUid = strangerUid, targetPackage = null, deadlineElapsedMillis = 4_000L, consumed = false)
        val reason = ControlActivityEntryPolicy.decide(
            request(callerUid = strangerUid, callerPackages = setOf("com.example.helper"), token = token, nowMillis = 5_000L),
        )
        assertEquals(Reason.EXPIRED, reason)
        assertFalse(ControlActivityEntryPolicy.isAllowed(reason))
    }

    @Test
    fun aConsumedTokenIsRejected() {
        val token = Token(callerUid = strangerUid, targetPackage = null, deadlineElapsedMillis = 9_000L, consumed = true)
        val reason = ControlActivityEntryPolicy.decide(
            request(callerUid = strangerUid, callerPackages = setOf("com.example.helper"), token = token),
        )
        assertEquals(Reason.CONSUMED, reason)
        assertFalse(ControlActivityEntryPolicy.isAllowed(reason))
    }

    @Test
    fun aTokenIssuedForAnotherUidOrPackageIsRejected() {
        val otherUid = Token(callerUid = 10_777, targetPackage = null, deadlineElapsedMillis = 9_000L, consumed = false)
        assertEquals(
            Reason.PACKAGE_MISMATCH,
            ControlActivityEntryPolicy.decide(request(callerUid = strangerUid, callerPackages = setOf("com.example.helper"), token = otherUid)),
        )

        val otherPackage = Token(callerUid = strangerUid, targetPackage = "com.example.child", deadlineElapsedMillis = 9_000L, consumed = false)
        assertEquals(
            Reason.PACKAGE_MISMATCH,
            ControlActivityEntryPolicy.decide(
                request(
                    callerUid = strangerUid,
                    callerPackages = setOf("com.example.helper"),
                    targetPackage = "com.example.other",
                    token = otherPackage,
                ),
            ),
        )
    }

    @Test
    fun anUnknownCallerIsRejectedUnlessTheActivityIsBeingRestored() {
        val live = ControlActivityEntryPolicy.decide(request(callerUid = -1))
        assertEquals(Reason.UNKNOWN_CALLER, live)
        assertFalse(ControlActivityEntryPolicy.isAllowed(live))

        val restored = ControlActivityEntryPolicy.decide(request(callerUid = -1, restoring = true))
        assertEquals(Reason.RESTORED, restored)
        assertTrue(ControlActivityEntryPolicy.isAllowed(restored))
    }

    @Test
    fun theDiagnosticNeverCarriesTheTokenOrItsSignature() {
        val message = ControlActivityEntryPolicy.diagnosticMessage(
            activity = "ParentUnlockActivity",
            reason = Reason.NO_TOKEN,
            callerUid = strangerUid,
            callerPackages = setOf("com.example.phisher"),
        )
        assertEquals(
            "activity=ParentUnlockActivity reason=no_token caller=10999 packages=com.example.phisher",
            message,
        )
    }
}
