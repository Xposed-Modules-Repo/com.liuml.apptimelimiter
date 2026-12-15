package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExtensionSemanticsPolicyTest {

    private val now = 1_800_000_000_000L
    private val base = 3_600_000L
    private val grant = 600_000L
    private val grantedWindowEnd = now + grant

    private fun grantedBudget(usedMillis: Long = 0L) = ExtensionBudget(
        baseMillis = base,
        grantedMillis = grant,
        usedMillis = usedMillis,
        activeWindowEndsAtMillis = grantedWindowEnd,
        dayToken = TODAY,
    )

    /** The Hook used to keep the grant separate, the controller used to fold it into the base. */
    @Test
    fun oneBudgetOneAnswerWhicheverModeBuiltIt() {
        val keptSeparate = ExtensionBudget(
            baseMillis = base,
            grantedMillis = grant,
            usedMillis = 600_000L,
            activeWindowEndsAtMillis = grantedWindowEnd,
            dayToken = TODAY,
        )
        val alreadyFolded = ExtensionBudget(
            baseMillis = base + grant,
            grantedMillis = 0L,
            usedMillis = 600_000L,
            activeWindowEndsAtMillis = grantedWindowEnd,
            dayToken = TODAY,
        )

        assertEquals(3_600_000L, ExtensionSemanticsPolicy.remainingMillis(keptSeparate, now))
        assertEquals(
            ExtensionSemanticsPolicy.remainingMillis(keptSeparate, now),
            ExtensionSemanticsPolicy.remainingMillis(alreadyFolded, now),
        )
    }

    @Test
    fun grantedZeroDegeneratesToTheBaseAllowance() {
        val budget = ExtensionBudget(baseMillis = base, grantedMillis = 0L, usedMillis = 600_000L)

        assertEquals(3_000_000L, ExtensionSemanticsPolicy.remainingMillis(budget, now))
    }

    @Test
    fun theActiveWindowAddsTheGrantToTheAllowance() {
        assertEquals(1_200_000L, ExtensionSemanticsPolicy.remainingMillis(grantedBudget(usedMillis = 3_000_000L), now))
    }

    @Test
    fun usedBeyondTheWholeAllowanceIsZeroNotNegative() {
        assertEquals(0L, ExtensionSemanticsPolicy.remainingMillis(grantedBudget(usedMillis = 4_200_000L), now))
        assertEquals(0L, ExtensionSemanticsPolicy.remainingMillis(grantedBudget(usedMillis = 5_000_000L), now))
    }

    @Test
    fun anExpiredWindowFallsBackToTheBaseAllowance() {
        val leftover = ExtensionSemanticsPolicy.remainingMillis(grantedBudget(usedMillis = 600_000L), grantedWindowEnd)

        assertEquals(3_000_000L, leftover)
        assertEquals(
            "an expired grant may not keep paying for allowance",
            3_000_000L,
            ExtensionSemanticsPolicy.remainingMillis(grantedBudget(usedMillis = 600_000L), grantedWindowEnd + 1),
        )
    }

    @Test
    fun aGrantWithoutAnAbsoluteDeadlineIsNotSpendable() {
        val inMemoryOnly = ExtensionBudget(
            baseMillis = base,
            grantedMillis = grant,
            usedMillis = 600_000L,
            activeWindowEndsAtMillis = null,
            dayToken = TODAY,
        )

        assertEquals(3_000_000L, ExtensionSemanticsPolicy.remainingMillis(inMemoryOnly, now))
    }

    @Test
    fun aLaterDayStartsWithoutTheGrant() {
        val nextDay = ExtensionSemanticsPolicy.rollToDay(grantedBudget(usedMillis = 600_000L), NEXT_DAY)

        assertEquals(NEXT_DAY, nextDay.dayToken)
        assertEquals(0L, nextDay.grantedMillis)
        assertNull(nextDay.activeWindowEndsAtMillis)
        assertEquals(3_000_000L, ExtensionSemanticsPolicy.remainingMillis(nextDay, now))
    }

    @Test
    fun aRolledBackDayAlsoVoidsTheGrant() {
        val previousDay = ExtensionSemanticsPolicy.rollToDay(grantedBudget(usedMillis = 600_000L), PREVIOUS_DAY)

        assertEquals(PREVIOUS_DAY, previousDay.dayToken)
        assertEquals(0L, previousDay.grantedMillis)
        assertEquals(3_000_000L, ExtensionSemanticsPolicy.remainingMillis(previousDay, now))
        assertNotEquals(
            "a clock moved backwards must not hand out the grant again",
            3_600_000L,
            ExtensionSemanticsPolicy.remainingMillis(previousDay, now),
        )
    }

    @Test
    fun theSameDayKeepsTheGrant() {
        val budget = grantedBudget(usedMillis = 600_000L)

        assertEquals(budget, ExtensionSemanticsPolicy.rollToDay(budget, TODAY))
        assertEquals(3_600_000L, ExtensionSemanticsPolicy.remainingMillis(ExtensionSemanticsPolicy.rollToDay(budget, TODAY), now))
    }

    @Test
    fun anUnknownDayTokenCannotVoidAKnownGrant() {
        val budget = grantedBudget(usedMillis = 600_000L)

        assertEquals(
            "an unknown current day proves nothing, so the stored day keeps its grant",
            budget,
            ExtensionSemanticsPolicy.rollToDay(budget, ExtensionBudget.NO_DAY_TOKEN),
        )

        val unknownStoredDay = budget.copy(dayToken = ExtensionBudget.NO_DAY_TOKEN)
        val rolled = ExtensionSemanticsPolicy.rollToDay(unknownStoredDay, TODAY)
        assertEquals(unknownStoredDay, rolled)
        assertEquals(grant, rolled.grantedMillis)
    }

    @Test
    fun theDeadlineIsOnlyReportedForAnActiveAbsoluteWindow() {
        assertEquals(grantedWindowEnd, ExtensionSemanticsPolicy.effectiveDeadline(grantedBudget(), now))
        assertNull(ExtensionSemanticsPolicy.effectiveDeadline(grantedBudget(), grantedWindowEnd))
        assertNull(ExtensionSemanticsPolicy.effectiveDeadline(grantedBudget(), grantedWindowEnd + 1))
        assertNull(
            ExtensionSemanticsPolicy.effectiveDeadline(
                grantedBudget().copy(activeWindowEndsAtMillis = null),
                now,
            ),
        )
        assertNull(
            ExtensionSemanticsPolicy.effectiveDeadline(
                ExtensionBudget(baseMillis = base, grantedMillis = 0L, activeWindowEndsAtMillis = grantedWindowEnd),
                now,
            ),
        )
    }

    /** A-06: storage without a window means "no deadline was ever stored", not "lost deadline". */
    @Test
    fun aMissingStoredWindowMeansPermanentInsteadOfUnspendable() {
        val fromStorage = ExtensionSemanticsPolicy.budgetFromStored(
            baseMillis = base,
            grantedMillis = grant,
            usedMillis = 0L,
            storedWindowEndsAtMillis = null,
            dayToken = TODAY,
        )

        assertEquals(ExtensionSemanticsPolicy.PERMANENT_WINDOW_MILLIS, fromStorage.activeWindowEndsAtMillis)
        assertEquals(base + grant, ExtensionSemanticsPolicy.remainingMillis(fromStorage, now))
        assertEquals(base + grant, ExtensionSemanticsPolicy.limitMillis(fromStorage, now))
        // A grant that really lost its deadline is still refused; the mapping only fills in an
        // absent window, it never resurrects a stale one.
        assertEquals(base, ExtensionSemanticsPolicy.remainingMillis(grantedBudget().copy(activeWindowEndsAtMillis = null), now))
    }

    @Test
    fun aStoredWindowIsCarriedThroughUnchanged() {
        val fromStorage = ExtensionSemanticsPolicy.budgetFromStored(
            baseMillis = base,
            grantedMillis = grant,
            usedMillis = 0L,
            storedWindowEndsAtMillis = grantedWindowEnd,
            dayToken = TODAY,
        )

        assertEquals(grantedWindowEnd, fromStorage.activeWindowEndsAtMillis)
        assertEquals(base + grant, ExtensionSemanticsPolicy.limitMillis(fromStorage, now))
        assertEquals(base, ExtensionSemanticsPolicy.limitMillis(fromStorage, grantedWindowEnd))
    }

    /** The formula the Hook used to inline: `(base + granted).coerceAtMost(Long.MAX_VALUE / 2)`. */
    @Test
    fun theLimitAgreesWithTheFormulaTheHookAlwaysUsed() {
        val cases = listOf(
            0L to 0L,
            1L to 0L,
            base to grant,
            1_800_000L to 600_000L,
            Long.MAX_VALUE / 4L to Long.MAX_VALUE / 4L,
            Long.MAX_VALUE / 2L to 1L,
            ExtensionSemanticsPolicy.MAX_LIMIT_MILLIS - 1L to 1L,
        )

        cases.forEach { (baseMillis, grantedMillis) ->
            val budget = ExtensionSemanticsPolicy.budgetFromStored(
                baseMillis = baseMillis,
                grantedMillis = grantedMillis,
                usedMillis = 0L,
                storedWindowEndsAtMillis = null,
                dayToken = TODAY,
            )
            val hookFormula = (baseMillis + grantedMillis).coerceAtMost(ExtensionSemanticsPolicy.MAX_LIMIT_MILLIS)

            assertEquals("base=$baseMillis grant=$grantedMillis", hookFormula, ExtensionSemanticsPolicy.limitMillis(budget, now))
        }
    }

    @Test
    fun anOverflowingSumSaturatesInsteadOfWrappingNegative() {
        val budget = ExtensionSemanticsPolicy.budgetFromStored(
            baseMillis = Long.MAX_VALUE - 1L,
            grantedMillis = Long.MAX_VALUE - 1L,
            usedMillis = 0L,
            storedWindowEndsAtMillis = null,
            dayToken = TODAY,
        )

        assertEquals(ExtensionSemanticsPolicy.MAX_LIMIT_MILLIS, ExtensionSemanticsPolicy.limitMillis(budget, now))
        // The remaining allowance saturates at Long.MAX_VALUE (UsageMath) and must stay non-negative.
        assertEquals(Long.MAX_VALUE, ExtensionSemanticsPolicy.remainingMillis(budget, now))
    }

    @Test
    fun anActiveGraceIsPermanentExactlyAsTheHookTreatedIt() {
        val budget = ExtensionSemanticsPolicy.budgetFromStored(
            baseMillis = base,
            grantedMillis = grant,
            usedMillis = 0L,
            storedWindowEndsAtMillis = grantedWindowEnd,
            dayToken = TODAY,
        )

        assertEquals(
            ExtensionSemanticsPolicy.MAX_LIMIT_MILLIS,
            ExtensionSemanticsPolicy.limitMillis(budget, grantedWindowEnd + 1, graceActive = true),
        )
        // Without the grace flag the stored window still governs the answer.
        assertEquals(base, ExtensionSemanticsPolicy.limitMillis(budget, grantedWindowEnd + 1))
    }

    @Test
    fun thePermanentWindowNeverExpiresButStillRespectsTheDay() {
        val permanent = ExtensionSemanticsPolicy.budgetFromStored(
            baseMillis = base,
            grantedMillis = grant,
            usedMillis = 0L,
            storedWindowEndsAtMillis = null,
            dayToken = TODAY,
        )

        assertEquals(base + grant, ExtensionSemanticsPolicy.remainingMillis(permanent, Long.MAX_VALUE - 1))
        assertEquals(
            base,
            ExtensionSemanticsPolicy.remainingMillis(
                ExtensionSemanticsPolicy.rollToDay(permanent, NEXT_DAY),
                now,
            ),
        )
    }

    private companion object {
        const val TODAY = 2026323
        const val NEXT_DAY = 2026324
        const val PREVIOUS_DAY = 2026322
    }
}
