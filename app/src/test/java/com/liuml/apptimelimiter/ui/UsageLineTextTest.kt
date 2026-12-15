package com.liuml.apptimelimiter.ui

import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.RuleDecisionSnapshot
import com.liuml.apptimelimiter.core.RuleUsageMeasurement
import com.liuml.apptimelimiter.core.SessionPlanUsageInput
import com.liuml.apptimelimiter.core.UsageEmphasis
import com.liuml.apptimelimiter.core.UsageLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decision page must never turn "unknown" into a measured zero. */
class UsageLineTextTest {
    private val measuredKeys = listOf(
        SessionPlanUsagePolicy.KEY_TARGET,
        SessionPlanUsagePolicy.KEY_APPROVAL,
        SessionPlanUsagePolicy.KEY_DAILY,
        SessionPlanUsagePolicy.KEY_GROUP_DAILY,
        SessionPlanUsagePolicy.KEY_PER_LAUNCH,
        SessionPlanUsagePolicy.KEY_GROUP_PER_LAUNCH,
        SessionPlanUsagePolicy.KEY_DAILY_LAUNCH,
        SessionPlanUsagePolicy.KEY_COOLDOWN,
        SessionPlanUsagePolicy.KEY_SCHEDULE,
        SessionPlanUsagePolicy.KEY_NEXT_WINDOW,
    )

    @Test
    fun everyKnownKeyHasItsOwnResource() {
        val ids = measuredKeys.map(UsageLineText::stringId)
        assertTrue("all known keys must resolve", ids.all { it != 0 })
        assertEquals("no two keys may share one string", ids.size, ids.toSet().size)
        assertNotEquals(
            "the fallback row must differ from the measured rows",
            UsageLineText.stringId(UsageLine.KEY_UNAVAILABLE),
            UsageLineText.stringId(SessionPlanUsagePolicy.KEY_DAILY),
        )
    }

    @Test
    fun missingRowUsesTheMissingVariantNotTheMeasuredOne() {
        val missing = UsageLine.missing(SessionPlanUsagePolicy.KEY_DAILY)
        assertEquals("usage_line_daily_missing", UsageLineText.labelKey(missing))
        assertNotEquals(
            UsageLineText.stringId(SessionPlanUsagePolicy.KEY_DAILY),
            UsageLineText.stringId(UsageLineText.labelKey(missing)),
        )
        assertNotEquals(0, UsageLineText.stringId(UsageLineText.labelKey(missing)))
    }

    @Test
    fun missingRowCarriesNoArgumentsSoNoZeroIsFormatted() {
        val missing = UsageLine.missing(SessionPlanUsagePolicy.KEY_DAILY)
        assertTrue("a missing measurement must not have placeholder values", missing.args.isEmpty())
        assertEquals(UsageEmphasis.MISSING, missing.emphasis)
        assertTrue(missing.isMissing)
    }

    @Test
    fun missingRowWithoutOwnVariantFallsBackToUnavailable() {
        val missing = UsageLine.missing("usage_line_no_such_key")
        assertEquals("usage_line_no_such_key_missing", UsageLineText.labelKey(missing))
        assertEquals(0, UsageLineText.stringId(UsageLineText.labelKey(missing)))
        assertNotEquals(
            "the missing fallback must exist, or the panel renders the bare key",
            0,
            UsageLineText.stringId(UsageLineText.KEY_UNAVAILABLE_MISSING),
        )
        assertNotEquals(0, UsageLineText.stringId(UsageLine.KEY_UNAVAILABLE))
        assertNotEquals(
            "an unread measurement must not reuse the wording of 'no allowance applies'",
            UsageLineText.stringId(UsageLine.KEY_UNAVAILABLE),
            UsageLineText.stringId(UsageLineText.KEY_UNAVAILABLE_MISSING),
        )
    }

    @Test
    fun bareUnavailableRowKeepsItsOwnWording() {
        // Core no longer emits this bare row (an unconfigured page says "no allowance" instead), but
        // the formatter's fallback chain and tickets minted before that split can still carry it.
        val row = UsageLine(UsageLine.KEY_UNAVAILABLE)
        assertEquals(UsageLine.KEY_UNAVAILABLE, UsageLineText.labelKey(row))
        assertNotEquals(
            "a bare unavailable row must not claim the read failed",
            UsageEmphasis.MISSING,
            row.emphasis,
        )
        assertNotEquals(
            UsageLineText.stringId(UsageLine.KEY_UNAVAILABLE),
            UsageLineText.stringId(UsageLineText.KEY_UNAVAILABLE_MISSING),
        )
    }

    /**
     * "Nothing is limited right now" and "the numbers could not be read" used to share one key, so a
     * pass-through page read like a broken measurement. Core now decides with two different keys and
     * the panel must keep them apart: one is a normal row, the other is [UsageLineText.Style.MISSING].
     */
    @Test
    fun emptyEvaluationSaysNoAllowanceWhileUnreadDataSaysUnavailable() {
        val settled = SessionPlanUsagePolicy
            .lines(RuleDecisionSnapshot(), SessionPlanUsageInput())
            .single()
        assertEquals(SessionPlanUsagePolicy.KEY_NO_ALLOWANCE, settled.labelKey)
        assertFalse("no allowance is a fact, not a failed read", settled.isMissing)
        assertEquals(UsageLineText.Style.NORMAL, UsageLineText.style(settled))
        assertNotEquals(0, UsageLineText.stringId(settled.labelKey))

        val unreadable = SessionPlanUsagePolicy
            .lines(RuleDecisionSnapshot(availabilityKnown = false), SessionPlanUsageInput())
            .single()
        assertEquals(UsageLine.KEY_UNAVAILABLE, unreadable.labelKey)
        assertTrue(unreadable.isMissing)
        assertEquals("usage_line_unavailable_missing", UsageLineText.labelKey(unreadable))
        assertEquals(UsageLineText.Style.MISSING, UsageLineText.style(unreadable))

        assertNotEquals(
            "the two meanings must never share wording",
            UsageLineText.stringId(settled.labelKey),
            UsageLineText.stringId(UsageLineText.labelKey(unreadable)),
        )
    }

    @Test
    fun unknownKeyIsNotMapped() {
        assertEquals(0, UsageLineText.stringId("usage_line_bogus"))
    }

    @Test
    fun measuredRowKeepsItsArguments() {
        val row = UsageLine(
            labelKey = SessionPlanUsagePolicy.KEY_DAILY,
            args = listOf("10:00", "30:00", "20:00"),
            emphasis = UsageEmphasis.WARNING,
        )
        assertEquals(SessionPlanUsagePolicy.KEY_DAILY, UsageLineText.labelKey(row))
        assertEquals(3, row.args.size)
        assertNotEquals(0, UsageLineText.stringId(UsageLineText.labelKey(row)))
    }

    @Test
    fun exhaustedRowIsStyledApartFromAWarningRow() {
        // core marks an exhausted allowance (used up / cooling down / outside the window) as
        // WARNING + depleted. If the panel keyed off emphasis alone, "no time left" would look
        // exactly like "20% left" and the block would go unnoticed.
        val warning = UsageLine(SessionPlanUsagePolicy.KEY_DAILY, emphasis = UsageEmphasis.WARNING)
        val exhausted = UsageLine(
            SessionPlanUsagePolicy.KEY_DAILY,
            emphasis = UsageEmphasis.WARNING,
            depleted = true,
        )
        assertEquals(UsageLineText.Style.WARNING, UsageLineText.style(warning))
        assertEquals(UsageLineText.Style.DEPLETED, UsageLineText.style(exhausted))
        assertNotEquals(UsageLineText.style(warning), UsageLineText.style(exhausted))
        assertFalse("a warning row keeps the regular weight", UsageLineText.isBold(warning))
        assertTrue("an exhausted row is bold, so it reads without colour", UsageLineText.isBold(exhausted))
    }

    @Test
    fun missingBeatsDepletedSoUnknownNeverLooksLikeExhausted() {
        val missing = UsageLine.missing(SessionPlanUsagePolicy.KEY_DAILY)
        assertEquals(UsageLineText.Style.MISSING, UsageLineText.style(missing))
        assertFalse("a missing row must not claim the allowance is spent", UsageLineText.isBold(missing))
    }

    /**
     * Guards the contract that let us drop a separate CRITICAL emphasis: the three hard blocks —
     * allowance exhausted, cooling down, outside the allowed window — must arrive from core as
     * `depleted = true` on a plain WARNING row. If somebody re-introduces a louder enum value or
     * forgets to set the flag, the panel silently paints an active block like a soft warning.
     */
    @Test
    fun everyHardBlockRowComingFromCoreIsDepleted() {
        val minute = 60_000L
        val exhausted = SessionPlanUsagePolicy.lines(
            RuleDecisionSnapshot(
                appDailyRemainingMillis = 0L,
                appDailyMeasurement = RuleUsageMeasurement(usedMillis = 30 * minute, limitMillis = 30 * minute),
            ),
            SessionPlanUsageInput(appLabel = "Demo"),
        ).single { it.labelKey == SessionPlanUsagePolicy.KEY_DAILY }

        val cooling = SessionPlanUsagePolicy.lines(
            RuleDecisionSnapshot(cooldownRemainingMillis = 5 * minute),
            SessionPlanUsageInput(),
        ).single { it.labelKey == SessionPlanUsagePolicy.KEY_COOLDOWN }

        val outsideWindow = SessionPlanUsagePolicy.lines(
            RuleDecisionSnapshot(scheduleBlocked = true),
            SessionPlanUsageInput(),
        ).single { it.labelKey == SessionPlanUsagePolicy.KEY_SCHEDULE }

        listOf(exhausted, cooling, outsideWindow).forEach { row ->
            assertTrue("${row.labelKey} explains an active block and must stay depleted", row.depleted)
            assertEquals("${row.labelKey} must not invent a new emphasis", UsageEmphasis.WARNING, row.emphasis)
            assertFalse("${row.labelKey} is a measured block, not an unread value", row.isMissing)
            assertEquals(UsageLineText.Style.DEPLETED, UsageLineText.style(row))
            assertTrue(UsageLineText.isBold(row))
            assertNotEquals(
                "${row.labelKey} must render wording, not its bare key",
                0,
                UsageLineText.stringId(UsageLineText.labelKey(row)),
            )
        }
    }

    /** The same policy must still produce a plain yellow row when time merely runs low. */
    @Test
    fun coreWarningRowThatIsNotDepletedStaysAWarning() {
        val minute = 60_000L
        val nearlyUsedUp = SessionPlanUsagePolicy.lines(
            RuleDecisionSnapshot(
                appDailyRemainingMillis = 3 * minute,
                appDailyMeasurement = RuleUsageMeasurement(usedMillis = 27 * minute, limitMillis = 30 * minute),
            ),
            SessionPlanUsageInput(),
        ).single { it.labelKey == SessionPlanUsagePolicy.KEY_DAILY }

        assertEquals(UsageEmphasis.WARNING, nearlyUsedUp.emphasis)
        assertFalse("20% left is not a block", nearlyUsedUp.depleted)
        assertEquals(UsageLineText.Style.WARNING, UsageLineText.style(nearlyUsedUp))
        assertFalse(UsageLineText.isBold(nearlyUsedUp))
    }

    @Test
    fun aFailedLookupFallsBackToTheKeyInsteadOfThrowing() {
        // The target process resolves module string ids with the target app's Resources, where the
        // lookup throws Resources$NotFoundException. That exception once killed the host process;
        // the open row must degrade to the key text instead of propagating.
        val text = UsageLineText.safeText(fallback = "usage_line_daily") {
            throw android.content.res.Resources.NotFoundException("String resource ID #0x7f0e00c9")
        }
        assertEquals("usage_line_daily", text)
    }

    @Test
    fun aSucceedingLookupKeepsItsSentence() {
        assertEquals("今日剩余 1 小时", UsageLineText.safeText(fallback = "usage_line_daily") { "今日剩余 1 小时" })
    }
}
