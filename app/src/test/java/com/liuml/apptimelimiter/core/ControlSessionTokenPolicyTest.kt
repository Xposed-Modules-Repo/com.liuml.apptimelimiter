package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlSessionTokenPolicyTest {
    private fun token(sessionId: String = "session") = ControlSessionToken(
        packageName = "com.example.app",
        groupId = "group-1",
        sessionId = sessionId,
        ruleVersion = 2L,
        groupVersion = 3L,
        protectionMode = ProtectionMode.ACCESSIBILITY,
        modeGeneration = 4L,
        foregroundGeneration = 5L,
    )

    @Test
    fun equalTokensMatch() {
        assertTrue(ControlSessionTokenPolicy.matches(token(), token()))
    }

    @Test
    fun changedSessionDoesNotMatch() {
        assertFalse(ControlSessionTokenPolicy.matches(token(), token("new")))
    }

    @Test
    fun sameIncidentCanAdoptNewProcessSession() {
        assertTrue(
            ControlSessionTokenPolicy.canAdoptSessionForIncident(
                current = token(),
                currentIncident = "quota:42",
                candidate = token("new-process"),
                candidateIncident = "quota:42",
            ),
        )
    }

    @Test
    fun adoptionRejectsDifferentIncidentOrControlIdentity() {
        assertFalse(
            ControlSessionTokenPolicy.canAdoptSessionForIncident(
                token(), "quota:42", token("new-process"), "quota:43",
            ),
        )
        assertFalse(
            ControlSessionTokenPolicy.canAdoptSessionForIncident(
                token(), "quota:42", token("new-process").copy(ruleVersion = 99L), "quota:42",
            ),
        )
        assertFalse(
            ControlSessionTokenPolicy.canAdoptSessionForIncident(
                token(), "quota:42", token("new-process").copy(packageName = "com.example.other"), "quota:42",
            ),
        )
        assertFalse(
            ControlSessionTokenPolicy.canAdoptSessionForIncident(
                token(), "quota:42", token("new-process").copy(foregroundGeneration = 99L), "quota:42",
            ),
        )
    }

    @Test
    fun blankIdentityIsRejected() {
        assertFalse(
            ControlSessionTokenPolicy.isStructurallyValid(token("") ),
        )
    }
}
