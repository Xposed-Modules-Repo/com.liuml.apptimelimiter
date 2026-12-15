package com.liuml.apptimelimiter.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * REV-C4 / A-25: the focus block page cannot be closed to the hook path, so the only remaining
 * guard is caller attestation. These cases pin the three answers that matter: the hooked target
 * app and our own accessibility service get in, everything else does not.
 */
class FocusBlockCallPolicyTest {
    private val self = "com.liuml.apptimelimiter"

    @Test
    fun `the hooked target package may open its own focus page`() {
        assertTrue(FocusBlockCallPolicy.isTrusted("com.example.game", "com.example.game", self))
    }

    @Test
    fun `our own accessibility fallback may open the page in process`() {
        assertTrue(FocusBlockCallPolicy.isTrusted(self, "com.example.game", self))
    }

    @Test
    fun `a shell or unrelated caller is refused even for a known target`() {
        assertFalse(FocusBlockCallPolicy.isTrusted("com.android.shell", "com.example.game", self))
        assertFalse(FocusBlockCallPolicy.isTrusted("com.example.other", "com.example.game", self))
    }

    @Test
    fun `a target cannot borrow the trust of another target`() {
        assertFalse(FocusBlockCallPolicy.isTrusted("com.example.game", "com.example.video", self))
    }

    @Test
    fun `an unattested caller falls back to trust but is recorded`() {
        assertTrue(FocusBlockCallPolicy.isTrusted(null, "com.example.game", self))
        assertTrue(FocusBlockCallPolicy.isUnattested(null))
        assertTrue(FocusBlockCallPolicy.isUnattested(""))
        assertFalse(FocusBlockCallPolicy.isUnattested("com.example.game"))
    }
}
