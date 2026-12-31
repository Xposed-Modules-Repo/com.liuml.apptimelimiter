package com.liuml.apptimelimiter.statistics

import android.content.SharedPreferences
import com.liuml.apptimelimiter.core.ForceExitCooldown
import com.liuml.apptimelimiter.core.ForceExitReasonPolicy
import com.liuml.apptimelimiter.core.GateStage
import com.liuml.apptimelimiter.core.QuotaIncidentPolicy
import com.liuml.apptimelimiter.core.QuotaKind
import com.liuml.apptimelimiter.nonroot.NonRootBlockReason
import com.liuml.apptimelimiter.nonroot.NonRootLimitHitPolicy
import com.liuml.apptimelimiter.statistics.OrdinaryQuotaHitResult.ALREADY_RECORDED
import com.liuml.apptimelimiter.statistics.OrdinaryQuotaHitResult.FAILED
import com.liuml.apptimelimiter.statistics.OrdinaryQuotaHitResult.RECORDED
import java.lang.reflect.Proxy
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrdinaryQuotaHitRepositoryTest {
    private val app = "dev.test.a"
    private val other = "dev.test.b"

    @Test
    fun `personal round counts one duplicate and a second actual round counts separately`() {
        val store = Store()
        val repo = store.open()
        val first = hit(QuotaKind.APP_PER_LAUNCH, store.day, round = "first")
        val second = hit(QuotaKind.APP_PER_LAUNCH, store.day, round = "second")
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(app, store.day, first, emptySet()))
        assertEquals(ALREADY_RECORDED, repo.recordOrdinaryQuotaHit(app, store.day, first, emptySet()))
        assertEquals(RECORDED, store.open().recordOrdinaryQuotaHit(app, store.day, second, emptySet()))
        assertEquals(2, store.open().summaryToday(app).limitHitCount)
    }

    @Test
    fun `personal daily hit ignores later rounds and resets the next day`() {
        val store = Store()
        val repo = store.open()
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(app, store.day,
            hit(QuotaKind.APP_DAILY, store.day, "first"), emptySet()))
        assertEquals(ALREADY_RECORDED, repo.recordOrdinaryQuotaHit(app, store.day,
            hit(QuotaKind.APP_DAILY, store.day, "second"), emptySet()))
        val firstDay = store.day
        store.day = firstDay.plusDays(1)
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(app, store.day,
            hit(QuotaKind.APP_DAILY, store.day, "third"), emptySet()))
        assertEquals(1, repo.summaryForDay(app, firstDay).limitHitCount)
        assertEquals(1, repo.summaryToday(app).limitHitCount)
    }

    @Test
    fun `group round stays with first blocked member and next round can count for another member`() {
        val store = Store()
        val first = hit(QuotaKind.GROUP_PER_LAUNCH, store.day, "group-round-1")
        val second = hit(QuotaKind.GROUP_PER_LAUNCH, store.day, "group-round-2")
        assertEquals(RECORDED, store.open().recordOrdinaryQuotaHit(app, store.day, first, setOf(app, other)))
        // Membership changes and starting a new repository do not change a committed group identity.
        val repo = store.open()
        assertEquals(ALREADY_RECORDED, repo.recordOrdinaryQuotaHit(other, store.day, first, setOf(other)))
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(other, store.day, second, setOf(other)))
        assertEquals(1, repo.summaryToday(app).limitHitCount)
        assertEquals(1, repo.summaryToday(other).limitHitCount)
    }

    @Test
    fun `group daily shares one hit across members and rounds but counts again next day`() {
        val store = Store()
        val repo = store.open()
        val members = setOf(app, other)
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(app, store.day,
            hit(QuotaKind.GROUP_DAILY, store.day, "first"), members))
        assertEquals(ALREADY_RECORDED, repo.recordOrdinaryQuotaHit(other, store.day,
            hit(QuotaKind.GROUP_DAILY, store.day, "second"), members))
        assertEquals(0, repo.summaryToday(other).limitHitCount)
        store.day = store.day.plusDays(1)
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(other, store.day,
            hit(QuotaKind.GROUP_DAILY, store.day, "next day"), members))
        assertEquals(1, repo.summaryToday(other).limitHitCount)
    }

    @Test
    fun `a held single round does not count again across midnight`() {
        for (kind in listOf(QuotaKind.APP_PER_LAUNCH, QuotaKind.GROUP_PER_LAUNCH)) {
            val store = Store()
            val repo = store.open()
            val incident = hit(kind, store.day)
            assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(app, store.day, incident, setOf(app, other)))
            store.day = store.day.plusDays(1)
            val target = if (kind == QuotaKind.GROUP_PER_LAUNCH) other else app
            assertEquals(ALREADY_RECORDED, repo.recordOrdinaryQuotaHit(target, store.day, incident, setOf(app, other)))
            assertEquals(0, repo.summaryToday(target).limitHitCount)
        }
    }

    @Test
    fun `cooldown off deferred or started with duration and launch statistics off still records the hit`() {
        val actual = listOf(
            0L to false,
            60_000L to true,
            60_000L to false,
        ).map { (duration, extension) ->
            val cooldown = ForceExitReasonPolicy.decide(
                GateStage.HARD_GATE, true, duration, 0L, false, extension,
            )
            val store = Store()
            val repo = store.open()
            val quota = hit(QuotaKind.APP_PER_LAUNCH, store.day)
            val event = checkNotNull(NonRootLimitHitPolicy.incidentToRecord(NonRootBlockReason.QUOTA, quota, null))
            assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(app, store.day, event, emptySet()))
            val summary = repo.summaryToday(app)
            assertEquals(1, summary.limitHitCount)
            assertEquals(0, summary.launchCount)
            assertEquals(0L, summary.durationMillis)
            assertEquals(0, summary.hookVersionCode)
            assertFalse(store.disk.keys.any { it.startsWith("cooldown.") })
            cooldown
        }
        assertEquals(ForceExitCooldown.NoCooldown, actual[0])
        assertTrue(actual[1] is ForceExitCooldown.ClaimByHeld)
        assertTrue(actual[2] is ForceExitCooldown.ClaimCooldown)
    }

    @Test
    fun `legacy personal and group counts remain deduplicated after upgrade`() {
        val store = Store()
        val repo = store.open()
        val personal = hit(QuotaKind.APP_DAILY, store.day)
        val group = hit(QuotaKind.GROUP_PER_LAUNCH, store.day)
        for (incident in listOf(personal, group)) {
            assertTrue(repo.record(app, 0, 0, 1, 0, dayToken = store.day.toString(),
                eventId = "nonroot-limit:$app:$incident"))
        }
        val upgraded = store.open()
        assertEquals(ALREADY_RECORDED, upgraded.recordOrdinaryQuotaHit(app, store.day, personal, emptySet()))
        assertEquals(ALREADY_RECORDED, upgraded.recordOrdinaryQuotaHit(other, store.day, group, setOf(other)))
        assertEquals(2, upgraded.summaryToday(app).limitHitCount)
        assertEquals(0, upgraded.summaryToday(other).limitHitCount)
    }

    @Test
    fun `stage failure is never acknowledged and a cold retry records the same incident once`() {
        val store = Store()
        val repo = store.open()
        val incident = hit(QuotaKind.APP_PER_LAUNCH, store.day)
        store.failedPendingValue = true
        assertEquals(FAILED, repo.recordOrdinaryQuotaHit(app, store.day, incident, emptySet()))
        store.failedPendingValue = null
        assertEquals(FAILED, repo.recordOrdinaryQuotaHit(app, store.day, incident, emptySet()))
        val restarted = store.open()
        assertEquals(0, restarted.summaryToday(app).limitHitCount)
        assertEquals(RECORDED, restarted.recordOrdinaryQuotaHit(app, store.day, incident, emptySet()))
        assertEquals(ALREADY_RECORDED, restarted.recordOrdinaryQuotaHit(app, store.day, incident, emptySet()))
        assertEquals(1, restarted.summaryToday(app).limitHitCount)
    }

    @Test
    fun `apply failure replays staged group attribution before a different member retries`() {
        for (failureReachedDisk in listOf(false, true)) {
            val store = Store()
            val repo = store.open()
            val incident = hit(QuotaKind.GROUP_PER_LAUNCH, store.day)
            store.failedPendingValue = false
            store.persistFailedCommit = failureReachedDisk
            assertEquals(FAILED, repo.recordOrdinaryQuotaHit(app, store.day, incident, setOf(app, other)))
            assertEquals(!failureReachedDisk, store.disk["provider_outbox_pending"])
            store.failedPendingValue = null
            val restarted = store.open()
            assertEquals(ALREADY_RECORDED, restarted.recordOrdinaryQuotaHit(other, store.day, incident, setOf(app, other)))
            assertEquals(1, restarted.summaryToday(app).limitHitCount)
            assertEquals(0, restarted.summaryToday(other).limitHitCount)
        }
    }

    @Test
    fun `long incident identity records without truncating or colliding`() {
        val store = Store()
        val repo = store.open()
        val prefix = "group-launch|${"g".repeat(170)}|"
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(app, store.day, prefix + "r1", setOf(app, other)))
        assertEquals(ALREADY_RECORDED, repo.recordOrdinaryQuotaHit(other, store.day, prefix + "r1", setOf(app, other)))
        assertEquals(RECORDED, repo.recordOrdinaryQuotaHit(other, store.day, prefix + "r2", setOf(app, other)))
    }

    private fun hit(kind: QuotaKind, day: LocalDate, round: String = "round") = checkNotNull(
        QuotaIncidentPolicy.incidentId(app, "test-group", day.toString(), round, setOf(kind)),
    )

    private class Store {
        var day = LocalDate.of(2026, 12, 16)
        var failedPendingValue: Boolean? = null
        var persistFailedCommit = false
        val disk = mutableMapOf<String, Any?>()
        fun open() = UsageStatsRepository(preferences(disk.toMutableMap()), { day }, { 1L })

        private fun preferences(memory: MutableMap<String, Any?>): SharedPreferences {
            fun edit(): SharedPreferences.Editor {
                val updates = mutableMapOf<String, Any?>()
                return proxy(SharedPreferences.Editor::class.java) { self, name, args ->
                    when {
                        name == "remove" -> self.also { updates[args[0] as String] = null }
                        name.startsWith("put") -> self.also { updates[args[0] as String] = args[1] }
                        name == "commit" -> {
                            updates.forEach { (k, v) -> if (v == null) memory.remove(k) else memory[k] = v }
                            val failed = failedPendingValue != null && updates["provider_outbox_pending"] == failedPendingValue
                            if (!failed || persistFailedCommit) {
                                disk.clear()
                                disk.putAll(memory)
                            }
                            !failed
                        }
                        else -> error("Unexpected editor call $name")
                    }
                }
            }
            return proxy(SharedPreferences::class.java) { self, name, args ->
                when (name) {
                    "edit" -> edit()
                    "getAll" -> memory.toMap()
                    "contains" -> args[0] in memory
                    "equals" -> self === args[0]
                    "hashCode" -> System.identityHashCode(self)
                    else -> if (name.startsWith("get")) memory[args[0]] ?: args[1] else error(name)
                }
            }
        }

        private fun <T> proxy(type: Class<T>, call: (Any, String, Array<out Any?>) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                call(self, method.name, args ?: emptyArray())
            })!!
    }
}
