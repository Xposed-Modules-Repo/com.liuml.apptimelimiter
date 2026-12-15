package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SessionPlanUsagePolicyTest {
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun lines(snapshot: RuleDecisionSnapshot, input: SessionPlanUsageInput = SessionPlanUsageInput()) =
        SessionPlanUsagePolicy.lines(snapshot, input)

    private fun keys(snapshot: RuleDecisionSnapshot, input: SessionPlanUsageInput = SessionPlanUsageInput()) =
        lines(snapshot, input).map { it.labelKey }

    @Test fun `personal only renders the personal rows in order`() {
        val snapshot = RuleDecisionSnapshot(
            appDailyRemainingMillis = 600_000L,
            appPerLaunchRemainingMillis = 1_200_000L,
        )
        val input = SessionPlanUsageInput(
            dailyUsedMillis = 300_000L,
            dailyLimitMillis = 900_000L,
            perLaunchUsedMillis = 600_000L,
            perLaunchLimitMillis = 1_800_000L,
        )

        val lines = lines(snapshot, input)

        assertEquals(
            listOf(SessionPlanUsagePolicy.KEY_DAILY, SessionPlanUsagePolicy.KEY_PER_LAUNCH),
            lines.map { it.labelKey },
        )
        assertEquals(listOf("5:00", "15:00", "10:00"), lines[0].args)
        assertEquals(listOf("10:00", "30:00", "20:00"), lines[1].args)
        assertTrue(lines.all { it.emphasis == UsageEmphasis.NORMAL })
    }

    @Test fun `group only renders the group rows`() {
        val snapshot = RuleDecisionSnapshot(
            grouped = true,
            groupDailyRemainingMillis = 3_480_000L,
            groupPerLaunchRemainingMillis = 120_000L,
        )
        val input = SessionPlanUsageInput(
            groupDailyUsedMillis = 120_000L,
            groupDailyLimitMillis = 3_600_000L,
            groupPerLaunchUsedMillis = 60_000L,
            groupPerLaunchLimitMillis = 180_000L,
        )

        val lines = lines(snapshot, input)

        assertEquals(
            listOf(SessionPlanUsagePolicy.KEY_GROUP_DAILY, SessionPlanUsagePolicy.KEY_GROUP_PER_LAUNCH),
            lines.map { it.labelKey },
        )
        assertEquals(listOf("2:00", "1:00:00", "58:00"), lines[0].args)
    }

    @Test fun `both scopes present never mixes a paused personal row into a group rule`() {
        val snapshot = RuleDecisionSnapshot(
            grouped = true,
            appDailyRemainingMillis = 1L,
            appPerLaunchRemainingMillis = 1L,
            groupDailyRemainingMillis = 600_000L,
            groupPerLaunchRemainingMillis = 600_000L,
        )
        val input = SessionPlanUsageInput(
            dailyUsedMillis = 899_999L,
            dailyLimitMillis = 900_000L,
            perLaunchUsedMillis = 1_799_999L,
            perLaunchLimitMillis = 1_800_000L,
            groupDailyUsedMillis = 0L,
            groupDailyLimitMillis = 600_000L,
            // The scoping claim needs the group rows to be renderable on their own terms: a
            // per-launch row with unknown used/limit produces no row at all (see quotaRow), and an
            // empty fixture would make this test assert the absence of a number instead of the
            // absence of a personal row.
            groupPerLaunchUsedMillis = 1_200_000L,
            groupPerLaunchLimitMillis = 1_800_000L,
        )

        val lines = lines(snapshot, input)

        assertEquals(
            listOf(SessionPlanUsagePolicy.KEY_GROUP_DAILY, SessionPlanUsagePolicy.KEY_GROUP_PER_LAUNCH),
            lines.map { it.labelKey },
        )
        assertTrue(lines.none { it.labelKey == SessionPlanUsagePolicy.KEY_DAILY })
        assertTrue(lines.none { it.labelKey == SessionPlanUsagePolicy.KEY_PER_LAUNCH })
    }

    @Test fun `exhausted allowance is loud and marked depleted`() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0L)

        val line = lines(snapshot, SessionPlanUsageInput(dailyUsedMillis = 900_000L, dailyLimitMillis = 900_000L)).single()

        assertEquals(SessionPlanUsagePolicy.KEY_DAILY, line.labelKey)
        assertEquals(UsageEmphasis.WARNING, line.emphasis)
        assertTrue(line.depleted)
        assertEquals("0:00", line.args.last())
    }

    @Test fun `eighty percent consumed turns the row yellow`() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 180_000L)

        val line = lines(snapshot, SessionPlanUsageInput(dailyUsedMillis = 720_000L, dailyLimitMillis = 900_000L)).single()

        assertEquals(UsageEmphasis.WARNING, line.emphasis)
        assertFalse(line.depleted)
    }

    @Test fun `cooldown is critical and reports the remaining wait`() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 125_000L)

        val line = lines(snapshot).single()

        assertEquals(SessionPlanUsagePolicy.KEY_COOLDOWN, line.labelKey)
        assertEquals(UsageEmphasis.WARNING, line.emphasis)
        assertTrue(line.depleted)
        assertEquals(listOf("2:05"), line.args)
    }

    @Test fun `blocked schedule is critical and names the next opening`() {
        val snapshot = RuleDecisionSnapshot(scheduleBlocked = true)
        val next = ZonedDateTime.of(2026, 11, 20, 9, 0, 0, 0, zone)

        val lines = lines(snapshot, SessionPlanUsageInput(nextAvailable = next))

        assertEquals(
            listOf(SessionPlanUsagePolicy.KEY_SCHEDULE, SessionPlanUsagePolicy.KEY_NEXT_WINDOW),
            lines.map { it.labelKey },
        )
        assertEquals(UsageEmphasis.WARNING, lines[0].emphasis)
        assertTrue(lines[0].depleted)
        assertEquals(listOf("2026-11-20 09:00"), lines[1].args)
    }

    @Test fun `unknown allowance yields no row instead of a zero`() {
        // The launch cap is known, the daily allowance is not: only the known row appears, and no
        // zero is invented for the missing one.
        val snapshot = RuleDecisionSnapshot(dailyLaunchLimit = 10, dailyLaunchUsed = 3)

        val rows = lines(snapshot)

        assertEquals(listOf(SessionPlanUsagePolicy.KEY_DAILY_LAUNCH), rows.map { it.labelKey })
    }

    @Test fun `empty configuration states no allowance instead of unread data`() {
        // Nothing configured is a settled fact about this opening, not a failed read. Reporting it as
        // "unavailable" made a pass-through page look like a broken measurement.
        val row = lines(RuleDecisionSnapshot()).single()

        assertEquals(SessionPlanUsagePolicy.KEY_NO_ALLOWANCE, row.labelKey)
        assertFalse(row.isMissing)
        assertEquals(UsageEmphasis.NORMAL, row.emphasis)
        assertTrue(row.args.isEmpty())
    }

    @Test fun `unreadable allowance stays missing and never claims no allowance`() {
        val row = lines(RuleDecisionSnapshot(availabilityKnown = false)).single()

        assertEquals(UsageLine.KEY_UNAVAILABLE, row.labelKey)
        assertTrue(row.isMissing)
        assertEquals(UsageEmphasis.MISSING, row.emphasis)
        assertNotEquals(SessionPlanUsagePolicy.KEY_NO_ALLOWANCE, row.labelKey)
    }

    @Test fun `unread launch count is missing rather than no allowance`() {
        // A configured launch cap whose used count was never read is a read failure, not "nothing
        // limits this opening": the panel must not describe it as an unconfigured page.
        val row = lines(RuleDecisionSnapshot(dailyLaunchLimit = 10)).single()

        assertEquals(UsageLine.KEY_UNAVAILABLE, row.labelKey)
        assertTrue(row.isMissing)
    }

    @Test fun `unknown used value still shows the authoritative remaining`() {
        // The gate said 10:00 left; the page has no used/limit pair. Nothing is invented for the
        // "used" column, and the remaining value is not recomputed either.
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 600_000L)

        val line = lines(snapshot).single()

        // Half a fraction ("Today:  used of , 10:00 left") is worse than a remaining-only sentence.
        assertEquals(SessionPlanUsagePolicy.KEY_QUOTA_REMAINING, line.labelKey)
        assertEquals(listOf("10:00"), line.args)
        assertEquals(UsageEmphasis.NORMAL, line.emphasis)
    }

    @Test fun `a half known quota never renders an empty fraction`() {
        // Known limit, unknown used: the row must not print "  used of 20:00, 10:00 left".
        val line = lines(
            RuleDecisionSnapshot(appDailyRemainingMillis = 600_000L),
            SessionPlanUsageInput(dailyLimitMillis = 1_200_000L),
        ).single()

        assertEquals(SessionPlanUsagePolicy.KEY_QUOTA_REMAINING, line.labelKey)
        assertEquals(listOf("10:00"), line.args)
    }

    @Test fun `a known used and limit pair keeps the full sentence`() {
        val line = lines(
            RuleDecisionSnapshot(appDailyRemainingMillis = 600_000L),
            SessionPlanUsageInput(dailyUsedMillis = 600_000L, dailyLimitMillis = 1_200_000L),
        ).single()

        assertEquals(SessionPlanUsagePolicy.KEY_DAILY, line.labelKey)
        assertEquals(listOf("10:00", "20:00", "10:00"), line.args)
    }

    @Test fun `group member never shows the paused personal launch cap`() {
        val snapshot = RuleDecisionSnapshot(
            groupDailyRemainingMillis = 600_000L,
            grouped = true,
            dailyLaunchUsed = 5,
            dailyLaunchLimit = 5,
        )

        val rows = lines(
            snapshot,
            SessionPlanUsageInput(groupDailyUsedMillis = 0L, groupDailyLimitMillis = 600_000L),
        )

        assertEquals(listOf(SessionPlanUsagePolicy.KEY_GROUP_DAILY), rows.map { it.labelKey })
    }

    @Test fun `launch cap escalates from normal to warn to critical`() {
        fun emphasis(used: Int) = lines(RuleDecisionSnapshot(dailyLaunchLimit = 10, dailyLaunchUsed = used)).single().emphasis

        assertEquals(UsageEmphasis.NORMAL, emphasis(3))
        assertEquals(UsageEmphasis.WARNING, emphasis(8))
        assertEquals(UsageEmphasis.WARNING, emphasis(10))
        assertEquals(listOf("8", "10"), lines(RuleDecisionSnapshot(dailyLaunchLimit = 10, dailyLaunchUsed = 8)).single().args)
    }

    @Test fun `target and approval rows appear only when known`() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 60_000L)

        assertTrue(keys(snapshot).none { it == SessionPlanUsagePolicy.KEY_TARGET })
        val withTarget = keys(
            snapshot,
            SessionPlanUsageInput(
                appLabel = "微信",
                approvalMode = "pin",
                dailyUsedMillis = 0L,
                dailyLimitMillis = 60_000L,
            ),
        )
        assertEquals(
            listOf(SessionPlanUsagePolicy.KEY_TARGET, SessionPlanUsagePolicy.KEY_APPROVAL, SessionPlanUsagePolicy.KEY_DAILY),
            withTarget,
        )
    }

    @Test fun `ordinary protection shows zero after session exhaustion without a usage fraction`() {
        val snapshots = listOf(
            RuleDecisionSnapshot(appPerLaunchRemainingMillis = 0L),
            RuleDecisionSnapshot(grouped = true, groupPerLaunchRemainingMillis = 0L),
        )
        for (snapshot in snapshots) {
            val row = SessionPlanUsagePolicy.restrictionLines(snapshot, null).single()
            assertEquals(SessionPlanUsagePolicy.KEY_QUOTA_REMAINING, row.labelKey)
            assertEquals(listOf("0:00"), row.args)
            assertTrue(row.depleted)
        }
    }

    @Test fun `ordinary protection omits unknown amounts while retaining cooldown`() {
        val snapshot = RuleDecisionSnapshot(
            cooldownRemainingMillis = 12_000L,
            availabilityKnown = false,
            appDailyMeasurement = RuleUsageMeasurement(usedMillis = null, limitMillis = 13_000L),
        )
        assertEquals(
            listOf(UsageLine(SessionPlanUsagePolicy.KEY_COOLDOWN, listOf("0:12"), UsageEmphasis.WARNING, depleted = true)),
            SessionPlanUsagePolicy.restrictionLines(snapshot, null),
        )
    }

    @Test fun `ordinary protection shows measured daily balance and separate exhausted session`() {
        val snapshot = RuleDecisionSnapshot(
            appPerLaunchRemainingMillis = 0L,
            appDailyMeasurement = RuleUsageMeasurement(usedMillis = 20_000L, limitMillis = 60_000L),
            cooldownRemainingMillis = 30_000L,
        )
        val rows = SessionPlanUsagePolicy.restrictionLines(snapshot, null).associateBy { it.labelKey }
        assertEquals(listOf("0:20", "1:00", "0:40"), rows[SessionPlanUsagePolicy.KEY_DAILY]?.args)
        assertEquals(listOf("0:00"), rows[SessionPlanUsagePolicy.KEY_QUOTA_REMAINING]?.args)
        assertEquals(listOf("0:30"), rows[SessionPlanUsagePolicy.KEY_COOLDOWN]?.args)
    }

    @Test fun `duration text is locale neutral`() {
        assertEquals("0:00", SessionPlanUsagePolicy.durationText(0L))
        assertEquals("0:59", SessionPlanUsagePolicy.durationText(59_000L))
        assertEquals("59:59", SessionPlanUsagePolicy.durationText(3_599_000L))
        assertEquals("1:00:00", SessionPlanUsagePolicy.durationText(3_600_000L))
        assertEquals("0:00", SessionPlanUsagePolicy.durationText(-5_000L))
    }

    @Test fun `lines cannot be mutated by consumers`() {
        val result = lines(RuleDecisionSnapshot(appDailyRemainingMillis = 60_000L))

        assertFalse(runCatching { (result as MutableList<UsageLine>).clear() }.isSuccess)
        assertEquals(1, result.size)
    }
}
