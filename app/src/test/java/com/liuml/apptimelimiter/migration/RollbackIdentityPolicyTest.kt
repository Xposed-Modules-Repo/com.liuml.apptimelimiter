package com.liuml.apptimelimiter.migration

import com.liuml.apptimelimiter.core.ControlSessionToken
import com.liuml.apptimelimiter.core.ControlSessionTokenPolicy
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.RuleRepository
import org.junit.Assert.*
import org.junit.Test

class RollbackIdentityPolicyTest {
    private val generation = RuleRepository.KEY_RULESET_GENERATION
    private val mode = RuleRepository.KEY_PROTECTION_MODE_GENERATION
    private val rule = "rule.test.reader.version"
    private val group = "group.readers.version"
    private val membership = "package_group_version.test.reader"
    private val before = mapOf(
        generation to 100L, mode to 90L, rule to 200L, group to 300L, membership to 400L,
        RuleRepository.KEY_PACKAGES to setOf("test.reader"), RuleRepository.KEY_GROUP_IDS to setOf("readers"),
        "rule.test.reader.enabled" to true, "rule.test.reader.daily_limit_seconds" to 1800L,
        "group.readers.name" to "Readers", "group.readers.packages" to setOf("test.reader"),
        "package_group.test.reader" to "readers", "runtime.private.receipt" to "local-only",
    )

    @Test fun clockRollbackStillAdvancesEveryIdentityBeyondBothSnapshots() {
        val current = before + mapOf(generation to 500L, mode to 600L, rule to 700L, group to 800L, membership to 900L)
        val restored = RollbackIdentityPolicy.restore(before, current, 1L)
        listOf(generation, mode, rule, group, membership).forEach { assertEquals(901L, restored[it]) }
        before.filterKeys { it !in setOf(generation, mode, rule, group, membership) }
            .forEach { (key, value) -> assertEquals(value, restored[key]) }
    }

    @Test fun removedTargetsKeepTombstonesWithoutRestoringImportedContentOrMembership() {
        val current = mapOf(
            generation to 800L, "rule.test.added.enabled" to true, "rule.test.added.version" to 1000L,
            "group.added.name" to "Imported", "group.added.version" to 1100L,
            "group.added.packages" to setOf("test.added"), "package_group.test.added" to "added",
            "package_group_version.test.added" to 1200L,
        )
        val restored = RollbackIdentityPolicy.restore(before, current, 1L)
        listOf("rule.test.added.version", "group.added.version", "package_group_version.test.added")
            .forEach { assertEquals(1201L, restored[it]) }
        listOf("rule.test.added.enabled", "group.added.name", "group.added.packages", "package_group.test.added")
            .forEach { assertFalse(restored.containsKey(it)) }
        assertEquals(before[RuleRepository.KEY_PACKAGES], restored[RuleRepository.KEY_PACKAGES])
        assertEquals(before[RuleRepository.KEY_GROUP_IDS], restored[RuleRepository.KEY_GROUP_IDS])
    }

    @Test fun legacyEntriesAndGroupOnlyMembersAlsoReceiveVersions() {
        val legacy = mapOf("rule.test.legacy.enabled" to true, "group.legacy.name" to "Legacy",
            "group.legacy.packages" to setOf("test.member"))
        val restored = RollbackIdentityPolicy.restore(legacy, emptyMap<String, Any>(), 10L)
        listOf("rule.test.legacy.version", "group.legacy.version", "rule.test.member.version",
            "package_group_version.test.member").forEach { assertEquals(10L, restored[it]) }
    }

    @Test fun retryAfterCleanupFailureAdvancesAgain() {
        val first = RollbackIdentityPolicy.restore(before, before, 500L)
        val second = RollbackIdentityPolicy.restore(before, first, 1L)
        listOf(generation, mode, rule, group, membership).forEach { assertEquals(501L, second[it]) }
    }

    @Test fun exhaustedIdentityFailsWithoutChangingEitherSnapshot() {
        for (key in listOf(generation, mode, rule, group, membership)) {
            val current = before + (key to Long.MAX_VALUE)
            val original = current.toMap()
            val failure = assertThrows(IllegalStateException::class.java) {
                RollbackIdentityPolicy.restore(before, current, 1L)
            }
            assertEquals("rollback_version_exhausted", failure.message)
            assertEquals(original, current)
        }
    }

    @Test fun lastRepresentableIdentityDoesNotWrap() {
        val restored = RollbackIdentityPolicy.restore(before, before + (mode to Long.MAX_VALUE - 1L), 1L)
        assertEquals(Long.MAX_VALUE, restored[mode])
        assertEquals(Long.MAX_VALUE, restored[generation])
    }

    @Test fun corruptVersionIsRejectedInsteadOfResettingIdentity() {
        assertThrows(IllegalStateException::class.java) {
            RollbackIdentityPolicy.restore(before, before + (mode to "900"), 1L)
        }
    }

    @Test fun oldHookTokensCannotMatchOrAdoptRolledBackSession() {
        val attempted = before + mapOf(rule to 700L, group to 800L, mode to 900L)
        val restored = RollbackIdentityPolicy.restore(before, attempted, 1L)
        fun token(snapshot: Map<String, *>) = ControlSessionToken("test.reader", "readers", "session",
            snapshot[rule] as Long, snapshot[group] as Long, ProtectionMode.XPOSED, snapshot[mode] as Long, 1L)
        for (stale in listOf(token(before), token(attempted))) {
            assertFalse(ControlSessionTokenPolicy.matches(stale, token(restored)))
            assertFalse(ControlSessionTokenPolicy.canAdoptSessionForIncident(stale, "incident", token(restored), "incident"))
        }
    }
}
