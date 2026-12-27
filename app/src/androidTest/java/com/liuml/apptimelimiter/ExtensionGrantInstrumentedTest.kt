package com.liuml.apptimelimiter

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.ipc.RuleContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * A-01 regression: a granted delay must be persisted by the provider, and retrying the same tap
 * must not spend a second slot. Runs inside the target app UID so the provider accepts the call.
 */
@RunWith(AndroidJUnit4::class)
class ExtensionGrantInstrumentedTest {
    private val packageName = "com.example.extensiongrant"
    private val sessionId = "test-${java.util.UUID.randomUUID()}"
    private lateinit var repository: RuleRepository
    private var original: AppRule? = null
    private lateinit var originalSettings: com.liuml.apptimelimiter.data.GlobalSettings
    private var configuredBefore = false
    private lateinit var quotaPrefs: android.content.SharedPreferences
    private var savedDay: String? = null
    private var savedDaily: Int? = null
    private var savedFree: Int? = null
    private val quotaPrefix = "runtime.extension.global.daily."

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        repository = RuleRepository(context)
        quotaPrefs = context.getSharedPreferences("rules_manager", android.content.Context.MODE_PRIVATE)
        savedDay = quotaPrefs.getString(quotaPrefix + "day", null)
        savedDaily = quotaPrefs.all[quotaPrefix + "count"] as? Int
        savedFree = quotaPrefs.all[quotaPrefix + "free_count"] as? Int
        check(quotaPrefs.edit().remove(quotaPrefix + "day").remove(quotaPrefix + "count")
            .remove(quotaPrefix + "free_count").commit())
        configuredBefore = repository.configuredPackages().contains(packageName)
        original = if (configuredBefore) repository.getRule(packageName) else null
        originalSettings = repository.getGlobalSettings()
        repository.save(
            AppRule(
                packageName = packageName,
                enabled = true,
                perLaunchEnabled = true,
                allowOrdinaryExtension = true,
            ),
        )
        repository.saveGlobalSettings(
            originalSettings.copy(
                extensionEnabled = true,
                extensionSeconds = 300L,
                extensionDailyLimit = 5,
                extensionSessionLimit = 5,
                extensionFreeDailyLimit = 0,
                protectionMode = com.liuml.apptimelimiter.data.ProtectionMode.XPOSED,
            ),
        )
    }

    @After
    fun tearDown() {
        val saved = original
        if (configuredBefore && saved != null) {
            repository.save(saved)
        } else {
            repository.deletePortableConfiguration(packageName)
        }
        repository.saveGlobalSettings(originalSettings)
        val edit = quotaPrefs.edit().putString(quotaPrefix + "day", savedDay)
        savedDaily?.let { edit.putInt(quotaPrefix + "count", it) } ?: edit.remove(quotaPrefix + "count")
        savedFree?.let { edit.putInt(quotaPrefix + "free_count", it) } ?: edit.remove(quotaPrefix + "free_count")
        check(edit.commit())
    }

    @Test
    fun aGrantedDelayIsPersistedAndTheSameRequestDoesNotSpendASecondSlot() {
        val first = claim("a01-request-1")
        assertTrue("first claim must be allowed: $first", first)
        val grantedAfterFirst = repository.grantedExtensionMillis(packageName, sessionId)
        assertTrue("grant must be persisted, was $grantedAfterFirst", grantedAfterFirst > 0L)

        val second = claim("a01-request-1")
        assertTrue("retry of the same tap must still report success: $second", second)
        assertEquals(
            "retrying the same request must not add a second window",
            grantedAfterFirst,
            repository.grantedExtensionMillis(packageName, sessionId),
        )
    }

    @Test
    fun legacyClaimWithoutRequestIdPersistsTimeWithoutAReadableDeadline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val day = LocalDate.now().toString()
        val boot = android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        assertTrue(boot >= 0)
        assertTrue(repository.claimExtension(packageName, day, sessionId).allowed)
        assertEquals(300_000L, repository.grantedExtensionMillis(packageName, sessionId))
        assertEquals(null, repository.activeExtensionForRound(packageName, sessionId, boot, android.os.SystemClock.elapsedRealtime()))
        assertEquals(null, repository.extensionReceipt(packageName, sessionId, day, "missing-request"))
        assertEquals(0L, repository.grantedExtensionMillis(packageName, "other-round"))
    }

    @Test
    fun sameRoundCannotSpendTwoSlotsAndOriginalReceiptSurvives() {
        val first = claimReply("a03-first")!!
        val second = claimReply("a03-second")!!
        val replay = claimReply("a03-first", receiptOnly = true)!!
        assertTrue(first.allowed && !second.allowed && replay.allowed)
        assertTrue(replay.deadline > android.os.SystemClock.elapsedRealtime())
        assertEquals(300_000L, replay.grantedMillis)
        assertTrue(claimReply("unknown", receiptOnly = true)?.allowed == false)
        assertEquals(first.remaining, second.remaining)
        assertEquals(second.remaining, replay.remaining)
        assertEquals(300_000L, repository.grantedExtensionMillis(packageName, sessionId))
    }

    @Test
    fun selectedMinutesAndDeadlineAreReturnedUnchangedOnDuplicateSubmission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val boot = android.provider.Settings.Global.getInt(
            context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
        )
        val now = android.os.SystemClock.elapsedRealtime()
        val identity = repository.extensionAuthorityIdentity(packageName)
        for ((operation, elapsed) in listOf(
            "visible" to now - 3, "open" to now - 2, "opened_visible" to now - 1, "select" to now,
        )) {
            repository.extensionOpportunity(packageName, sessionId, operation, 4, elapsed, 5, boot, identity)
        }
        val day = LocalDate.now().toString()
        fun submit(request: String, minutes: Int) = context.contentResolver.call(
            RuleContract.CONTENT_URI, RuleContract.METHOD_CLAIM_EXTENSION, packageName,
            Bundle().apply {
                putString(RuleContract.KEY_DAY_TOKEN, day)
                putString(RuleContract.KEY_EXTENSION_SESSION_ID, sessionId)
                putString(RuleContract.KEY_EXTENSION_REQUEST_ID, request)
                putInt(RuleContract.KEY_EXTENSION_MINUTES, minutes)
                putLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, now)
            },
        )!!
        val first = submit("selected-first", 4)
        val replay = submit("selected-first", 2)
        val second = submit("selected-distinct", 2)
        assertTrue(first.getBoolean(RuleContract.KEY_EXTENSION_ALLOWED))
        assertTrue(replay.getBoolean(RuleContract.KEY_EXTENSION_ALLOWED))
        assertTrue(!second.getBoolean(RuleContract.KEY_EXTENSION_ALLOWED))
        assertEquals(240_000L, replay.getLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS))
        assertEquals(first.getLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE),
            replay.getLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE))
        assertEquals(4, repository.extensionRemainingCount(packageName, day))
    }

    @Test
    fun untimedRoundRejectsStaleOwnerAndLegacyBeforeGrantingExactlyOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val boot = android.provider.Settings.Global.getInt(
            context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
        )
        val now = android.os.SystemClock.elapsedRealtime()
        val day = LocalDate.now().toString()
        val identity = repository.extensionAuthorityIdentity(packageName)
        val original = RuleRepository.OpportunityOwner(packageName, "old-process", "limit-incident")
        val replacement = original.copy(processSession = "replacement")
        repository.extensionOpportunity(packageName, sessionId, "visible", 1, now - 30_000L, 5, boot, identity, original)
        repository.extensionOpportunity(packageName, sessionId, "open", 1, now - 29_000L, 5, boot, identity, original)
        val restored = repository.extensionOpportunity(
            packageName, sessionId, "read", 1, now, 5, boot, identity, replacement, allowOwnerTransfer = true,
        )
        assertEquals(com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.CHOOSING, restored.phase)
        assertEquals(0L, restored.deadline)
        assertTrue(!repository.claimExtension(packageName, day, sessionId, "legacy").allowed)
        assertTrue(!repository.claimExtension(
            packageName, day, sessionId, "old", RuleRepository.OpportunityClaim(2, now, 5, boot, identity, owner = original),
        ).allowed)
        val claim = RuleRepository.OpportunityClaim(2, now, 5, boot, identity, owner = replacement)
        assertTrue(repository.claimExtension(packageName, day, sessionId, "new", claim).allowed)
        val receipt = repository.opportunityReceipt(packageName, sessionId, day, "new", boot)
        assertEquals(120_000L, receipt?.durationMillis)
        assertTrue(repository.claimExtension(packageName, day, sessionId, "new", claim).allowed)
        assertEquals(receipt, repository.opportunityReceipt(packageName, sessionId, day, "new", boot))
        assertEquals(4, repository.extensionRemainingCount(packageName, day))
    }

    @Test
    fun groupMemberCannotClaimWithoutTheSharedEntry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val boot = android.provider.Settings.Global.getInt(
            context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
        )
        val groupId = "qa-extension-${java.util.UUID.randomUUID()}"
        val other = "com.example.extensiongrant.other"
        val now = android.os.SystemClock.elapsedRealtime()
        val day = LocalDate.now().toString()
        assertTrue(repository.saveGroup(com.liuml.apptimelimiter.data.AppGroup(
            groupId, "QA 延时组", dailyEnabled = false, perLaunchEnabled = true,
            packageNames = setOf(packageName, other),
        )))
        try {
            val group = requireNotNull(repository.getGroup(groupId))
            val round = repository.updateGroupPerLaunchSession(
                groupId, com.liuml.apptimelimiter.core.SharedGroupSessionAction.ENTER,
                group.version, boot, "$packageName|target-process:1", "", "", 0L, now, 30_000L,
            ).record.sessionId
            assertTrue(round.isNotBlank())
            val owner = RuleRepository.OpportunityOwner(packageName, "target-process", "group-launch|$groupId|$round")
            val claim = RuleRepository.OpportunityClaim(1, now, 5, boot,
                repository.extensionAuthorityIdentity(packageName), owner = owner, localChoice = true)
            assertTrue("A group claim needs a previously granted entry",
                !repository.claimExtension(packageName, day, round, "unreserved", claim).allowed)
            assertEquals(5, repository.extensionRemainingCount(packageName, day))

            val phase = com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.ENTRY
            val closed = com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.CLOSED
            val repoB = RuleRepository(context)
            val ownerB = RuleRepository.OpportunityOwner(other, "other-process", owner.incident)
            fun reserve(repo: RuleRepository, who: RuleRepository.OpportunityOwner, at: Long,
                targetRound: String = round, expectedDay: String = day,
            ) = repo.extensionOpportunity(who.packageName, targetRound, "reserve_local", 1, at,
                5, boot, repo.extensionAuthorityIdentity(who.packageName), who,
                entryDeadline = at + 4_000L, expectedDay = expectedDay).phase

            assertEquals(closed, reserve(repository, owner, now, expectedDay = LocalDate.now().minusDays(1).toString()))
            val entry = repository.extensionOpportunity(packageName, round, "reserve_local", 1, now,
                5, boot, repository.extensionAuthorityIdentity(packageName), owner, expectedDay = day)
            assertEquals(phase, entry.phase)
            assertEquals(now + 5_000L, entry.deadline)
            assertEquals(closed, reserve(repository, owner, now + 1L))
            assertEquals(closed, reserve(repoB, ownerB, now + 2L))
            assertEquals(closed, repoB.extensionOpportunity(other, round, "visible", 1, now + 2L,
                5, boot, repoB.extensionAuthorityIdentity(other), ownerB).phase)
            repoB.extensionOpportunity(other, round, "forfeit", 1, now + 2L,
                5, boot, repoB.extensionAuthorityIdentity(other), ownerB)
            assertTrue(!repository.claimExtension(packageName, day, round, "not-opened", claim).allowed)

            val validClaim = claim.copy(confirmedElapsed = android.os.SystemClock.elapsedRealtime(), entryOpenedElapsed = now)
            assertTrue(repository.claimExtension(packageName, day, round, "original", validClaim).allowed)
            val receipt = requireNotNull(repository.opportunityReceipt(packageName, round, day, "original", boot))
            assertEquals(60_000L, receipt.durationMillis)
            assertTrue(repository.claimExtension(packageName, day, round, "original", validClaim).allowed)
            assertEquals(receipt, repository.opportunityReceipt(packageName, round, day, "original", boot))
            assertEquals(4, repository.extensionRemainingCount(packageName, day))

            fun transition(action: com.liuml.apptimelimiter.core.SharedGroupSessionAction,
                packageProcess: String, at: Long,
            ) = repository.updateGroupPerLaunchSession(groupId, action, group.version, boot,
                packageProcess, round, "", 0L, at, 30_000L).record.sessionId

            val bOwnerId = "$other|other-process:1"
            assertEquals(round, transition(com.liuml.apptimelimiter.core.SharedGroupSessionAction.ENTER,
                bOwnerId, now + 5_000L))
            assertEquals(closed, reserve(repoB, ownerB, now + 5_000L))
            assertEquals(round, transition(com.liuml.apptimelimiter.core.SharedGroupSessionAction.LEAVE,
                bOwnerId, now + 5_100L))
            val nextRound = transition(com.liuml.apptimelimiter.core.SharedGroupSessionAction.ENTER,
                bOwnerId, now + 40_000L)
            assertTrue(round != nextRound)
            val nextOwner = ownerB.copy(incident = "group-launch|$groupId|$nextRound")
            fun change(operation: String, at: Long, shownAt: Long = 0L,
                who: RuleRepository.OpportunityOwner = nextOwner,
            ) = repoB.extensionOpportunity(who.packageName, nextRound, operation, 1, at,
                5, boot, repoB.extensionAuthorityIdentity(who.packageName), who,
                expectedDay = day, presentedAt = shownAt)
            val reserved = change("prepare_local", now + 40_000L)
            assertEquals(com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.RESERVED, reserved.phase)
            assertEquals(0L, reserved.deadline)
            assertEquals(reserved, change("prepare_local", now + 46_000L))
            assertEquals(closed, change("start_local", now + 46_000L, now + 46_000L,
                owner.copy(incident = nextOwner.incident)).phase)
            val started = change("start_local", now + 46_050L, now + 46_000L)
            assertEquals(phase, started.phase)
            assertEquals(now + 51_000L, started.deadline)
            assertEquals(started, change("start_local", now + 47_000L, now + 47_000L))
        } finally {
            repository.deleteGroup(groupId)
        }
    }

    @Test
    fun sharedEntryHandoffKeepsDeadlineAndReceiptAndFencesOldMember() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val boot = com.liuml.apptimelimiter.core.CooldownClock.bootCount(context)
        val groupId = "qa-handoff-${java.util.UUID.randomUUID()}"
        val peer = "com.example.extensiongrant.peer"
        val day = LocalDate.now().toString()
        val now = android.os.SystemClock.elapsedRealtime() - 100L
        val wall = System.currentTimeMillis()
        assertTrue(repository.saveGroup(com.liuml.apptimelimiter.data.AppGroup(
            groupId, "QA shared entry", dailyEnabled = false, perLaunchEnabled = true,
            packageNames = setOf(packageName, peer),
        )))
        try {
            val repoB = RuleRepository(context)
            val version = requireNotNull(repository.getGroup(groupId)).version
            fun enter(pkg: String, process: String, at: Long, expected: String = "") =
                repository.updateGroupPerLaunchSession(groupId,
                    com.liuml.apptimelimiter.core.SharedGroupSessionAction.ENTER, version, boot,
                    "$pkg|$process:1", expected, "", 0L, at, 30_000L).record.sessionId
            val round = enter(packageName, "a", now)
            val incident = "group-launch|$groupId|$round"
            val a = RuleRepository.OpportunityOwner(packageName, "a", incident)
            val b = RuleRepository.OpportunityOwner(peer, "b", incident)
            fun action(repo: RuleRepository, owner: RuleRepository.OpportunityOwner, op: String, at: Long,
                presentedAt: Long = 0L) = repo.extensionOpportunity(owner.packageName, round, op, 1, at, 5,
                boot, repo.extensionAuthorityIdentity(owner.packageName), owner,
                presentedAt = presentedAt, sharedHandoff = true)
            fun cooldown(owner: RuleRepository.OpportunityOwner, elapsed: Long) =
                repository.claimHookGroupCooldown(groupId, incident, owner.packageName, owner.processSession,
                    wall, 5_000L, wall, elapsed)

            action(repository, a, "reserve", now)
            val opened = action(repository, a, "start_entry", now + 1, now + 1)
            assertEquals(now + 5_001L, opened.deadline)
            assertEquals(round, enter(peer, "b", now + 2, round))
            assertTrue(runCatching { action(repository, a, "close", now + 3) }.isFailure)
            assertNull(cooldown(a, now + 3))
            assertEquals(opened, action(repoB, b, "read", now + 3))
            val selected = action(repoB, b, "open", now + 4, now + 4)
            assertEquals(com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.CHOOSING, selected.phase)
            val claim = RuleRepository.OpportunityClaim(1, now + 5, 5, boot,
                repoB.extensionAuthorityIdentity(peer), owner = b)
            assertTrue(repoB.claimExtension(peer, day, round, "handoff-claim", claim).allowed)
            val receipt = requireNotNull(repoB.opportunityReceipt(peer, round, day, "handoff-claim", boot))

            assertEquals(round, enter(packageName, "a", now + 6, round))
            assertEquals(receipt.copy(sharedGroupOpening = true),
                repository.activeExtensionForRound(packageName, round, boot, now + 7))
            assertEquals(receipt.copy(sameOpening = true),
                repoB.activeExtensionForRound(peer, round, boot, now + 7))
            assertNull(repository.activeExtensionForRound("com.example.extensiongrant.stranger", round, boot, now + 7))
            assertNull(repository.activeExtensionForRound(packageName, "wrong-round", boot, now + 7))
            assertNull(repository.activeExtensionForRound(packageName, round, boot + 1, now + 7))
            assertNull(repository.activeExtensionForRound(packageName, round, boot, receipt.deadlineElapsedMillis))
            assertNull(cooldown(a, now + 7))
            assertEquals(4, repository.extensionRemainingCount(packageName, day))
            assertTrue(requireNotNull(cooldown(a, receipt.deadlineElapsedMillis)).cooldownStarted)
            val group = requireNotNull(repository.getGroup(groupId))
            assertTrue(repository.saveGroup(group.copy(packageNames = setOf(peer))))
            assertNull(repository.activeExtensionForRound(packageName, round, boot, now + 7))
            assertNull(repoB.activeExtensionForRound(peer, round, boot, now + 7))
        } finally {
            repository.deleteGroup(groupId)
        }
    }

    @Test
    fun localRoundNeedsNoVisibleProviderRowAndKeepsItsFirstReceipt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val boot = android.provider.Settings.Global.getInt(
            context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
        )
        val day = LocalDate.now().toString()
        val now = android.os.SystemClock.elapsedRealtime()
        val identity = repository.extensionAuthorityIdentity(packageName)
        val owner = RuleRepository.OpportunityOwner(packageName, "target-process", "app-launch|$packageName|$sessionId")
        val claim = RuleRepository.OpportunityClaim(2, now, 5, boot, identity, owner = owner, localChoice = true)

        assertTrue(!repository.claimExtension(packageName, day, sessionId, "future",
            claim.copy(confirmedElapsed = now + 60_000)).allowed)
        assertEquals(5, repository.extensionRemainingCount(packageName, day))
        assertTrue(repository.claimExtension(packageName, day, sessionId, "first", claim).allowed)
        val first = requireNotNull(repository.opportunityReceipt(packageName, sessionId, day, "first", boot))
        assertEquals(120_000L, first.durationMillis)
        assertTrue(repository.claimExtension(packageName, day, sessionId, "first", claim.copy(minutes = 1)).allowed)
        assertEquals(first, repository.opportunityReceipt(packageName, sessionId, day, "first", boot))
        assertTrue(!repository.claimExtension(packageName, day, sessionId, "second", claim).allowed)
        assertTrue(!repository.claimExtension(packageName, day, sessionId, "legacy").allowed)
        assertEquals(4, repository.extensionRemainingCount(packageName, day))
    }

    @Test
    fun explicitExitClosesAnUnopenedRoundWithoutSpendingADailySlot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val boot = android.provider.Settings.Global.getInt(
            context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
        )
        val day = LocalDate.now().toString()
        val now = android.os.SystemClock.elapsedRealtime()
        val identity = repository.extensionAuthorityIdentity(packageName)
        val owner = RuleRepository.OpportunityOwner(packageName, "target-process", "app-launch|$packageName|$sessionId")
        val claim = RuleRepository.OpportunityClaim(2, now, 5, boot, identity, owner = owner, localChoice = true)
        repository.extensionOpportunity(packageName, sessionId, "forfeit", 1, now, 5, boot, identity)

        val reloaded = RuleRepository(context)
        assertEquals(com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.CLOSED,
            reloaded.extensionOpportunity(packageName, sessionId, "visible", 1, now, 5, boot, identity, owner).phase)
        assertTrue(!reloaded.claimExtension(packageName, day, sessionId, "stale-modern", claim).allowed)
        assertTrue(!reloaded.claimExtension(packageName, day, sessionId, "stale-legacy").allowed)
        assertEquals(5, reloaded.extensionRemainingCount(packageName, day))
        assertTrue(reloaded.claimExtension(packageName, day, "$sessionId-next", "next-round", claim).allowed)
        val receipt = requireNotNull(reloaded.opportunityReceipt(packageName, "$sessionId-next", day, "next-round", boot))
        reloaded.extensionOpportunity(packageName, "$sessionId-next", "forfeit", 1, now, 5, boot, identity)
        assertEquals(receipt, reloaded.opportunityReceipt(packageName, "$sessionId-next", day, "next-round", boot))
        assertEquals(4, reloaded.extensionRemainingCount(packageName, day))
    }

    @Test
    fun aRefusedClaimDoesNotSpendASlot() {
        val firstRemaining = claimRemaining("a02-seed")
        assertTrue("seed claim must be accepted", firstRemaining >= 0)

        val everyDay = (1..7).toSet()
        val blocked = repository.getRule(packageName).copy(
            scheduleEnabled = true,
            scheduleMode = com.liuml.apptimelimiter.data.ScheduleMode.BLOCK_DURING,
            scheduleWindows = listOf(
                com.liuml.apptimelimiter.data.ScheduleWindow(everyDay, 0, 720),
                com.liuml.apptimelimiter.data.ScheduleWindow(everyDay, 720, 0),
            ),
        )
        assertTrue("closed schedule must be saved", repository.save(blocked))
        assertTrue("closed schedule must be active", repository.getRule(packageName).let { it.enabled && it.scheduleEnabled })
        val beforeRefusal = repository.extensionRemainingCount(packageName, LocalDate.now().toString())
        val refused = claimReply("a02-blocked")
        assertTrue("the provider must refuse while the schedule is closed", refused == null || !refused.allowed)
        assertEquals("a refused claim must not cost one slot", beforeRefusal,
            repository.extensionRemainingCount(packageName, LocalDate.now().toString()))
    }

    private fun claim(requestId: String): Boolean {
        return claimReply(requestId)?.allowed == true
    }

    private fun claimRemaining(requestId: String): Int =
        claimReply(requestId)?.remaining ?: -1

    private fun claimReply(requestId: String, receiptOnly: Boolean = false): ClaimReply? {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val reply = context.contentResolver.call(
            RuleContract.CONTENT_URI,
            RuleContract.METHOD_CLAIM_EXTENSION,
            packageName,
            Bundle().apply {
                putString(RuleContract.KEY_DAY_TOKEN, LocalDate.now().toString())
                putString(RuleContract.KEY_EXTENSION_SESSION_ID, sessionId)
                putString("extension_request_id", requestId)
                putBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY, receiptOnly)
            },
        ) ?: return null
        if (!reply.getBoolean(RuleContract.KEY_OK, false)) return null
        return ClaimReply(
            allowed = reply.getBoolean(RuleContract.KEY_EXTENSION_ALLOWED, false),
            remaining = reply.getInt(RuleContract.KEY_EXTENSION_REMAINING_COUNT, -1),
            deadline = reply.getLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE),
            grantedMillis = reply.getLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS),
        )
    }

    private data class ClaimReply(val allowed: Boolean, val remaining: Int, val deadline: Long, val grantedMillis: Long)
}
