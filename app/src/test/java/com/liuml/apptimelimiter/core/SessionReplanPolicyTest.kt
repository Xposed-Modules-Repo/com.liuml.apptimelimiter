package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionReplanPolicyTest {
    @Test fun unsetInstallationDefaultsOnAndIncompleteSnapshotDoesNot() {
        assertEquals(SessionReplanPolicy.Setting(), SessionReplanPolicy.read(emptyMap<String, Any>()))
        assertEquals(null, SessionReplanPolicy.read(mapOf(SessionReplanPolicy.ENABLED_KEY to true)))
    }

    @Test fun onlyChangingTheSwitchAdvancesItsRevision() {
        val off = SessionReplanPolicy.Setting(false, 20L)
        assertEquals(off, SessionReplanPolicy.change(off, false, 50L))
        assertEquals(SessionReplanPolicy.Setting(true, 21L), SessionReplanPolicy.change(off, true, 10L))
    }

    @Test fun synchronizedOffSurvivesAnOlderEnabledSnapshot() {
        val off = SessionReplanPolicy.Setting(false, 20L)
        assertEquals(off, SessionReplanPolicy.newest(SessionReplanPolicy.Setting(true, 10L), off))
        assertEquals(SessionReplanPolicy.Setting(true, 30L),
            SessionReplanPolicy.newest(SessionReplanPolicy.Setting(true, 30L), off))
    }

    @Test fun unknownSettingCannotEnableReplanAndEqualRevisionPrefersOff() {
        val off = SessionReplanPolicy.Setting(false, 0L)
        assertEquals(null, SessionReplanPolicy.newest(null, null))
        assertEquals(off, SessionReplanPolicy.newest(SessionReplanPolicy.Setting(true, 0L), off))
    }
}
