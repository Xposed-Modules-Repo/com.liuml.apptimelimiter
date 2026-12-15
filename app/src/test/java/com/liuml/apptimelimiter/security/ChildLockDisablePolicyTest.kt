package com.liuml.apptimelimiter.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-35: disabling the Control Lock must be private-first and fail closed.
 *
 * The old branch wrote `childLockEnabled = false` to the public settings and only then cleared the
 * private authority; `ParentAuthStore.initialize()` can throw `parent_auth_restore_failed`, which
 * crashed the manager and would have left "public says off, private still usable" behind.
 */
class ChildLockDisablePolicyTest {
    @Test fun privateCleanupFailureLeavesThePublicSettingEnabled() {
        val decision = ChildLockDisablePolicy.finish(
            parentAuthError = IllegalStateException("parent_auth_restore_failed"),
            pinCleared = false,
            settingsSaved = false,
        )

        assertEquals(ChildLockDisablePolicy.Failure.PARENT_AUTH_RESTORE_FAILED, decision.failure)
        assertTrue(decision.publicSettingUnchanged)
        assertFalse(decision.succeeded)
        assertEquals(ChildLockDisablePolicy.EVENT_DISABLE_FAILED, decision.diagnosticEvent)
        assertTrue(decision.diagnosticMessage.contains("parent_auth_restore_failed"))
        assertTrue(decision.diagnosticMessage.contains("stage=parent_auth"))
    }

    @Test fun pinClearFailureAlsoFailsClosed() {
        val decision = ChildLockDisablePolicy.finish(null, pinCleared = false, settingsSaved = false)

        assertEquals(ChildLockDisablePolicy.Failure.PIN_CLEAR_FAILED, decision.failure)
        assertTrue(decision.publicSettingUnchanged)
        assertEquals(ChildLockDisablePolicy.EVENT_DISABLE_FAILED, decision.diagnosticEvent)
    }

    @Test fun rejectedSettingsWriteIsReportedAsTheSettingsStage() {
        val decision = ChildLockDisablePolicy.finish(null, pinCleared = true, settingsSaved = false)

        assertEquals(ChildLockDisablePolicy.Failure.SETTINGS_SAVE_FAILED, decision.failure)
        assertTrue(decision.publicSettingUnchanged)
        assertTrue(decision.diagnosticMessage.contains("stage=settings"))
    }

    @Test fun onlyAFullSuccessTurnsTheLockOff() {
        val decision = ChildLockDisablePolicy.finish(null, pinCleared = true, settingsSaved = true)

        assertTrue(decision.succeeded)
        assertFalse(decision.publicSettingUnchanged)
        assertEquals(ChildLockDisablePolicy.EVENT_DISABLED, decision.diagnosticEvent)
        assertEquals("source=settings", decision.diagnosticMessage)
    }

    @Test fun privateCleanupIsOrderedBeforeThePublicWrite() {
        assertEquals(ChildLockDisablePolicy.Step.CLEAR_PARENT_AUTH, ChildLockDisablePolicy.ORDER.first())
        assertEquals(ChildLockDisablePolicy.Step.WRITE_PUBLIC_DISABLED, ChildLockDisablePolicy.ORDER.last())
        assertTrue(ChildLockDisablePolicy.mayWritePublicSetting(null, pinCleared = true))
        assertFalse(ChildLockDisablePolicy.mayWritePublicSetting(RuntimeException("x"), pinCleared = true))
    }

    @Test fun reasonIsSingleLineAndBounded() {
        val reason = ChildLockDisablePolicy.reason(RuntimeException("line1\nline2\r\n" + "x".repeat(400)))

        assertFalse(reason.contains('\n'))
        assertFalse(reason.contains('\r'))
        assertTrue(reason.length <= 120)
        assertTrue(reason.startsWith("line1 line2"))
        assertEquals("unknown", ChildLockDisablePolicy.reason(null))
    }
}
