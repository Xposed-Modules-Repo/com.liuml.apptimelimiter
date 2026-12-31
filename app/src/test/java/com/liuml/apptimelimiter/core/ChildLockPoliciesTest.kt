package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildLockPoliciesTest {
    @Test fun grantCanUseAnAlreadyResumedActivityOnlyInItsOwnTask() {
        assertTrue(ParentControlSessionPolicy.isMatchingGrantedReturn(2196, 2196, resumedAndAlive = true))
        assertFalse(ParentControlSessionPolicy.isMatchingGrantedReturn(2196, 2197, resumedAndAlive = true))
        assertFalse(ParentControlSessionPolicy.isMatchingGrantedReturn(2196, 2196, resumedAndAlive = false))
        assertFalse(ParentControlSessionPolicy.isMatchingGrantedReturn(-1, -1, resumedAndAlive = true))
    }

    @Test fun sameBootWallJumpsCannotShortenOrExtendPinLockout() {
        val start = PinAttemptClock(10_000, 1_000_000, 1)
        val fifth = PinAttemptPolicy.evaluate(PinAttemptState(4), false, start).state
        for (wall in listOf(60_000L, 1_060_000L, 86_400_000L)) {
            val now = PinAttemptClock(10_001, wall, 1)
            for (matches in listOf(false, true)) {
                val attempted = PinAttemptPolicy.evaluate(fifth, matches, now)
                assertTrue(attempted.locked)
                assertFalse(attempted.accepted)
                assertEquals(5, attempted.state.failedAttempts)
                assertEquals(29_999L, attempted.remainingMillis)
                assertEquals(40_000L, attempted.state.lockoutUntilElapsedMillis)
            }
            val deadline = now.copy(elapsedMillis = 40_000)
            assertTrue(PinAttemptPolicy.evaluate(fifth, true, deadline).accepted)
        }
    }

    @Test fun monotonicLockoutKeepsEveryExistingPenaltyAndExactExpiry() {
        var state = PinAttemptState(4)
        var clock = PinAttemptClock(10_000, 1_000_000, 2)
        for (delay in listOf(30_000L, 60_000L, 300_000L, 900_000L)) {
            val failed = PinAttemptPolicy.evaluate(state, false, clock)
            assertEquals(delay, failed.remainingMillis)
            val justBefore = clock.copy(elapsedMillis = clock.elapsedMillis + delay - 1, wallMillis = clock.wallMillis + delay - 1)
            assertEquals(1L, PinAttemptPolicy.remainingMillis(failed.state, justBefore))
            state = failed.state
            clock = justBefore.copy(elapsedMillis = justBefore.elapsedMillis + 1, wallMillis = justBefore.wallMillis + 1)
            assertEquals(0L, PinAttemptPolicy.remainingMillis(state, clock))
        }
        assertEquals(PinAttemptState(), PinAttemptPolicy.evaluate(state, true, clock).state)
    }

    @Test fun legacyWallStateIsRebasedOnceThenResistsWallChanges() {
        val legacy = PinAttemptState(5, 1_030_000)
        val clock = PinAttemptClock(100, 1_010_000, 7)
        val migrated = PinAttemptPolicy.normalize(legacy, clock)
        assertEquals(20_100L, migrated.lockoutUntilElapsedMillis)
        assertEquals(7, migrated.lockoutBootCount)
        assertEquals(19_999L, PinAttemptPolicy.remainingMillis(migrated, PinAttemptClock(101, 5_000_000, 7)))
        assertEquals(0L, PinAttemptPolicy.remainingMillis(migrated, PinAttemptClock(20_100, 1, 7)))
    }

    @Test fun rebootIgnoresOldElapsedEvenWhenNewUptimeIsLarger() {
        val fifth = PinAttemptPolicy.evaluate(PinAttemptState(4), false, PinAttemptClock(100, 1_000_000, 1)).state
        val boot = PinAttemptClock(100_000, 1_010_000, 2)
        val restored = PinAttemptPolicy.normalize(fifth, boot)
        assertEquals(120_000L, restored.lockoutUntilElapsedMillis)
        assertEquals(20_000L, PinAttemptPolicy.remainingMillis(restored, boot))
        assertEquals(19_000L, PinAttemptPolicy.remainingMillis(restored, PinAttemptClock(101_000, 9_000_000, 2)))
        assertEquals(0L, PinAttemptPolicy.remainingMillis(fifth, boot.copy(wallMillis = 1_030_000)))
    }

    @Test fun rebootRollbackIsBoundedAndDoesNotRenewOnSameBootReads() {
        val fifth = PinAttemptPolicy.evaluate(PinAttemptState(4), false, PinAttemptClock(100, 1_000_000, 1)).state
        val boot = PinAttemptClock(10, 500_000, 2)
        val restored = PinAttemptPolicy.normalize(fifth, boot)
        assertEquals(30_000L, PinAttemptPolicy.remainingMillis(restored, boot))
        val next = PinAttemptClock(20_010, 400_000, 2)
        val persisted = PinAttemptPolicy.normalize(restored, next)
        assertEquals(10_000L, PinAttemptPolicy.remainingMillis(persisted, next))
        assertEquals(0L, PinAttemptPolicy.remainingMillis(persisted, next.copy(elapsedMillis = 30_010)))
    }

    @Test fun unknownBootAndElapsedRollbackCannotReuseStaleMonotonicDeadline() {
        val state = PinAttemptPolicy.evaluate(PinAttemptState(4), false, PinAttemptClock(10_000, 1_000_000, 1)).state
        assertEquals(20_000L, PinAttemptPolicy.remainingMillis(state, PinAttemptClock(100_000, 1_010_000, -1)))
        assertEquals(20_000L, PinAttemptPolicy.remainingMillis(state, PinAttemptClock(100, 1_010_000, 1)))
        val unknown = state.copy(lockoutBootCount = -1)
        assertEquals(20_000L, PinAttemptPolicy.remainingMillis(unknown, PinAttemptClock(100_000, 1_010_000, -1)))
    }

    @Test fun legacyExcessiveWallDeadlineIsBoundedByItsOriginalPenalty() {
        val restored = PinAttemptPolicy.normalize(PinAttemptState(5, Long.MAX_VALUE), PinAttemptClock(100, 1_000_000, 1))
        assertEquals(30_000L, PinAttemptPolicy.remainingMillis(restored, PinAttemptClock(100, 1_000_000, 1)))
        assertEquals(0L, PinAttemptPolicy.remainingMillis(restored, PinAttemptClock(30_100, 1_000_000, 1)))
    }

    @Test
    fun `parent authentication and override exclusively own temporary session ui`() {
        assertFalse(ParentControlSessionPolicy.ownsSessionUi(false, false, false))
        assertTrue(ParentControlSessionPolicy.ownsSessionUi(true, false, false))
        assertTrue(ParentControlSessionPolicy.ownsSessionUi(false, true, false))
        assertTrue(ParentControlSessionPolicy.ownsSessionUi(false, false, true))
    }

    @Test
    fun `confirmed restriction allows a PIN read only on return to the covered task`() {
        assertTrue(ParentControlSessionPolicy.isTaskRestrictionReturn(42, 42, true, "restriction:quota", "quota", "quota"))
        assertFalse(ParentControlSessionPolicy.isTaskRestrictionReturn(43, 42, true, "restriction:quota", "quota", "quota"))
        assertFalse(ParentControlSessionPolicy.isTaskRestrictionReturn(42, 42, false, "restriction:quota", "quota", "quota"))
        assertFalse(ParentControlSessionPolicy.isTaskRestrictionReturn(42, 42, true, "focus:quota", "quota", "quota"))
        assertFalse(ParentControlSessionPolicy.isTaskRestrictionReturn(42, 42, true, "restriction:quota", "quota", "old_quota"))
        assertFalse(ParentControlSessionPolicy.isTaskRestrictionReturn(-1, -1, true, "restriction:quota", "quota", "quota"))
    }

    @Test
    fun `foreground bootstrap accepts only matching configured caller`() {
        assertTrue(
            ParentAuthBootstrapPolicy.isAllowed(
                callingPackage = "app.target",
                requestedPackage = "app.target",
                ownPackage = "app.manager",
                configuredPackages = setOf("app.target"),
            ),
        )
        assertFalse(
            ParentAuthBootstrapPolicy.isAllowed(
                callingPackage = "app.attacker",
                requestedPackage = "app.target",
                ownPackage = "app.manager",
                configuredPackages = setOf("app.target"),
            ),
        )
        assertFalse(
            ParentAuthBootstrapPolicy.isAllowed(
                callingPackage = "app.target",
                requestedPackage = "app.target",
                ownPackage = "app.manager",
                configuredPackages = emptySet(),
            ),
        )
    }
    @Test
    fun `fifth failure starts escalating lockout`() {
        var state = PinAttemptState()
        repeat(4) {
            val decision = PinAttemptPolicy.evaluate(state, false, 1_000L)
            assertFalse(decision.locked)
            state = decision.state
        }
        val fifth = PinAttemptPolicy.evaluate(state, false, 1_000L)
        assertTrue(fifth.locked)
        assertEquals(30_000L, fifth.remainingMillis)

        val sixth = PinAttemptPolicy.evaluate(
            fifth.state.copy(lockoutUntilMillis = 0L),
            false,
            40_000L,
        )
        assertEquals(60_000L, sixth.remainingMillis)
        val seventh = PinAttemptPolicy.evaluate(
            sixth.state.copy(lockoutUntilMillis = 0L),
            false,
            110_000L,
        )
        assertEquals(5 * 60_000L, seventh.remainingMillis)
        val eighth = PinAttemptPolicy.evaluate(
            seventh.state.copy(lockoutUntilMillis = 0L),
            false,
            500_000L,
        )
        assertEquals(15 * 60_000L, eighth.remainingMillis)
    }

    @Test
    fun `success clears failures and active lockout rejects without increment`() {
        val locked = PinAttemptState(5, 40_000L)
        val duringLockout = PinAttemptPolicy.evaluate(locked, true, 10_000L)
        assertTrue(duringLockout.locked)
        assertEquals(locked, duringLockout.state)

        val success = PinAttemptPolicy.evaluate(locked.copy(lockoutUntilMillis = 0L), true, 50_000L)
        assertTrue(success.accepted)
        assertEquals(PinAttemptState(), success.state)
    }

    @Test
    fun `clock rollback cannot create an excessive lockout`() {
        val stored = PinAttemptState(failedAttempts = 8, lockoutUntilMillis = 86_400_000L)
        val normalized = PinAttemptPolicy.normalize(stored, nowMillis = 1_000L)
        assertEquals(901_000L, normalized.lockoutUntilMillis)
        assertEquals(15 * 60_000L, PinAttemptPolicy.remainingMillis(normalized, 1_000L))
    }

    @Test
    fun `temporary override survives target process recreation but remains generation bound`() {
        val identity = TemporaryOverrideIdentity("app.a", "session-a", 2L, 3L, 4L)
        val granted = TemporaryParentOverride(identity, 1_000L, 61_000L)
        assertTrue(TemporaryParentOverridePolicy.isValid(granted, identity, true, 2_000L))
        assertTrue(
            TemporaryParentOverridePolicy.isValid(
                granted,
                identity.copy(processSessionId = "session-b"),
                true,
                2_000L,
            ),
        )
        assertFalse(
            TemporaryParentOverridePolicy.isValid(
                granted,
                identity.copy(ruleVersion = 5L),
                true,
                2_000L,
            ),
        )
        assertTrue(TemporaryParentOverridePolicy.isValid(granted, identity, false, 2_000L))
        assertFalse(TemporaryParentOverridePolicy.isValid(granted, identity, true, 61_000L))
    }

    @Test
    fun `parent override duration is clamped to one through sixty minutes`() {
        assertEquals(5, ParentOverrideDurationPolicy.DEFAULT_MINUTES)
        assertEquals(1, ParentOverrideDurationPolicy.normalizeMinutes(0))
        assertEquals(60, ParentOverrideDurationPolicy.normalizeMinutes(61))
        assertEquals(60_000L, ParentOverrideDurationPolicy.durationMillis(1))
        assertEquals(3_600_000L, ParentOverrideDurationPolicy.durationMillis(60))
    }

    @Test
    fun `manager unlock expires only after background grace`() {
        assertTrue(ManagerUnlockSessionPolicy.remainsUnlocked(true, null, 100_000L))
        assertTrue(ManagerUnlockSessionPolicy.remainsUnlocked(true, 100_000L, 130_000L))
        assertFalse(ManagerUnlockSessionPolicy.remainsUnlocked(true, 100_000L, 130_001L))
    }
}
