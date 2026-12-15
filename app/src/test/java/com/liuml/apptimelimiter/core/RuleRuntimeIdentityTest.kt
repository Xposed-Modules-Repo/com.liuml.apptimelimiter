package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RuleRuntimeIdentityTest {
    @Test
    fun `fingerprint ignores entry order`() {
        assertEquals(
            RuleRuntimeIdentity.fingerprint(listOf("a" to "1", "b" to "2")),
            RuleRuntimeIdentity.fingerprint(listOf("b" to "2", "a" to "1")),
        )
    }

    /** Pinned outputs: changing the hash function must be a deliberate, reviewed decision. */
    @Test
    fun `fingerprint is stable for known input`() {
        assertEquals(
            -2193130349040115579L,
            RuleRuntimeIdentity.fingerprint(listOf("a" to "1", "b" to "2")),
        )
        assertEquals(
            2242955356604269032L,
            RuleRuntimeIdentity.fingerprint(listOf("name" to "时停")),
        )
    }

    @Test
    fun `version bump alone does not move the personal revision`() {
        val saved = rule()
        val rewritten = saved.copy(version = saved.version + 1, packageName = saved.packageName)

        assertEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(rewritten),
        )
    }

    @Test
    fun `quota and schedule edits move the personal revision`() {
        val saved = rule()

        assertNotEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(saved.copy(dailyLimitSeconds = saved.dailyLimitSeconds + 60)),
        )
        assertNotEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(saved.copy(scheduleEnabled = true)),
        )
    }

    @Test
    fun `group membership revision ignores rename and member order`() {
        val first = group()
        val renamed = first.copy(name = "下午", packageNames = setOf("app.b", "app.a"))

        assertEquals(
            RuleRuntimeIdentity.groupMembershipRevision(first),
            RuleRuntimeIdentity.groupMembershipRevision(renamed),
        )
        assertEquals(
            -6071214009430320481L,
            RuleRuntimeIdentity.groupMembershipRevision(first),
        )
        assertNotEquals(
            RuleRuntimeIdentity.groupMembershipRevision(first),
            RuleRuntimeIdentity.groupMembershipRevision(first.copy(packageNames = setOf("app.a"))),
        )
    }

    @Test
    fun `group revision moves when the member set changes`() {
        val first = group()

        assertNotEquals(
            RuleRuntimeIdentity.groupRevision(first),
            RuleRuntimeIdentity.groupRevision(first.copy(packageNames = setOf("app.a"))),
        )
    }

    // A-08 / REV-B1: the daily-reduction ladder is control semantics; where the ladder currently is
    // is calendar progress. Mixing them reset cooldowns and granted extensions at midnight.

    @Test
    fun `advancing the reduction calendar does not move the personal revision`() {
        val saved = rule(dailyReduction = plan())
        val nextDay = saved.copy(dailyReductionPlan = plan(checkpointDay = 20_270L, elapsedDays = 7L))

        assertEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(nextDay),
        )
        assertEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(saved.copy(dailyReductionPlan = plan(checkpointDay = -5L, elapsedDays = 0L))),
        )
    }

    @Test
    fun `the reduction reminder switch and plan id are not part of the revision`() {
        val saved = rule(dailyReduction = plan())

        assertEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(saved.copy(dailyReductionPlan = plan(notifyChanges = false))),
        )
        assertEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(saved.copy(dailyReductionPlan = plan(id = "other-plan"))),
        )
    }

    @Test
    fun `quota and pause edits of the reduction do move the revision`() {
        val saved = rule(dailyReduction = plan())

        assertNotEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(saved.copy(dailyReductionPlan = plan(targetSeconds = 900L))),
        )
        assertNotEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(
                saved.copy(dailyReductionPlan = plan(pauses = setOf(ReductionPause.MANUAL))),
            ),
        )
        assertNotEquals(
            RuleRuntimeIdentity.personalRevision(saved),
            RuleRuntimeIdentity.personalRevision(saved.copy(dailyReductionPlan = plan(startDay = 20_299L))),
        )
    }

    @Test
    fun `the storage encoding still carries the calendar progress`() {
        val plan = plan(checkpointDay = 20_270L, elapsedDays = 7L)

        // encode() is the persistence format: decode() must rebuild the plan, progress included.
        assertEquals(plan, DailyReductionPolicy.decode(DailyReductionPolicy.encode(plan)))
        // The identity encoding drops the progress, the id and the reminder switch — nothing else.
        assertEquals(
            listOf("3600", "1800", "600", "3", "20263", "2400", ""),
            DailyReductionPolicy.encodeSemantics(plan).split("|"),
        )
    }

    // A-11 / REV-B2: "which revision counts" has exactly one answer, and "unset" has two spellings.

    @Test
    fun `an uncarried revision falls back to the rule version`() {
        assertEquals(
            1_700_000_000_000L,
            RuleRuntimeIdentity.effectiveRuntimeRevision(RuleRuntimeIdentity.UNKNOWN_REVISION, 1_700_000_000_000L),
        )
    }

    @Test
    fun `a zero revision counts as uncarried because the old write side used it`() {
        assertEquals(
            1_700_000_000_000L,
            RuleRuntimeIdentity.effectiveRuntimeRevision(0L, 1_700_000_000_000L),
        )
        // The forwarding constant must keep the same value, or old readers keep writing 0.
        assertEquals(RuntimeChangePolicy.UNKNOWN_REVISION, RuleRuntimeIdentity.UNKNOWN_REVISION)
    }

    @Test
    fun `a real revision is returned unchanged`() {
        assertEquals(8_887L, RuleRuntimeIdentity.effectiveRuntimeRevision(8_887L, 1_700_000_000_000L))
        // Any negative hash is a real fingerprint: only the two sentinels mean "unset".
        assertEquals(-1L, RuleRuntimeIdentity.effectiveRuntimeRevision(-1L, 1_700_000_000_000L))
        assertEquals(
            -2193130349040115579L,
            RuleRuntimeIdentity.effectiveRuntimeRevision(-2193130349040115579L, 1L),
        )
    }

    @Test
    fun `effective revision is idempotent`() {
        val once = RuleRuntimeIdentity.effectiveRuntimeRevision(RuleRuntimeIdentity.UNKNOWN_REVISION, 42L)

        assertEquals(42L, once)
        assertEquals(once, RuleRuntimeIdentity.effectiveRuntimeRevision(once, 42L))
        assertEquals(42L, RuleRuntimeIdentity.effectiveRuntimeRevision(RuleRuntimeIdentity.UNKNOWN_REVISION, once))
    }

    private fun plan(
        id: String = "plan-1",
        targetSeconds: Long = 1_800L,
        startDay: Long = 20_263L,
        checkpointDay: Long = 20_263L,
        elapsedDays: Long = 0L,
        pauses: Set<ReductionPause> = emptySet(),
        notifyChanges: Boolean = true,
    ) = DailyReductionPlan(
        id = id,
        startSeconds = 3_600L,
        targetSeconds = targetSeconds,
        stepSeconds = 600L,
        intervalDays = 3,
        startDay = startDay,
        fallbackSeconds = 2_400L,
        checkpointDay = checkpointDay,
        elapsedDays = elapsedDays,
        pauses = pauses,
        notifyChanges = notifyChanges,
    )

    private fun rule(dailyReduction: DailyReductionPlan? = null) = AppRule(
        packageName = "app.a",
        enabled = true,
        dailyEnabled = true,
        dailyLimitSeconds = 600L,
        perLaunchEnabled = true,
        perLaunchLimitSeconds = 300L,
        dailyReductionPlan = dailyReduction,
        version = 1_700_000_000_000L,
    )

    private fun group() = AppGroup(
        id = "group-1",
        name = "上午",
        enabled = true,
        dailyEnabled = true,
        dailyLimitSeconds = 3_600L,
        packageNames = setOf("app.a", "app.b"),
    )
}
