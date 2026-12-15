package com.liuml.apptimelimiter.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A4 §7：旧 SP 回收判定。
 *
 * 这些用例守的是“宁可留下过期文件，也不能删掉还没进 DB 的计数”：任何一种不确定
 * （指纹缺失、指纹不符、DB 为空）都必须保留旧文件。
 */
class LegacyPreferenceReclaimPolicyTest {

    private val legacy = mapOf<String, Any>(
        "parent_auth.daily.unlock_count" to 3,
        "parent_auth.override.remaining_ms" to 60_000L,
        "parent_auth.session.ids" to linkedSetOf("b", "a"),
    )

    @Test
    fun digestIgnoresInsertionOrder() {
        val reversed = linkedMapOf<String, Any>()
        legacy.entries.reversed().forEach { (key, value) -> reversed[key] = value }

        assertEquals(
            LegacyPreferenceReclaimPolicy.digest(legacy),
            LegacyPreferenceReclaimPolicy.digest(reversed),
        )
    }

    @Test
    fun digestIgnoresSetIterationOrder() {
        val one = mapOf<String, Any>("ids" to linkedSetOf("a", "b", "c"))
        val other = mapOf<String, Any>("ids" to linkedSetOf("c", "a", "b"))

        assertEquals(
            LegacyPreferenceReclaimPolicy.digest(one),
            LegacyPreferenceReclaimPolicy.digest(other),
        )
    }

    @Test
    fun digestSeparatesTypesAndValues() {
        val digests = listOf(
            mapOf<String, Any>("k" to 1),
            mapOf<String, Any>("k" to 1L),
            mapOf<String, Any>("k" to "1"),
            mapOf<String, Any>("k" to true),
            mapOf<String, Any>("k" to 2),
        ).map { LegacyPreferenceReclaimPolicy.digest(it) }

        assertEquals("同内容必须稳定", 1, digests.take(1).toSet().size)
        assertEquals("不同类型/值的指纹不得相撞：$digests", digests.size, digests.toSet().size)
    }

    @Test
    fun contentMatchesRequiresEveryLegacyKey() {
        assertTrue(LegacyPreferenceReclaimPolicy.contentMatches(legacy + ("extra.in.db" to 1), legacy))
        assertFalse(LegacyPreferenceReclaimPolicy.contentMatches(legacy - "parent_auth.daily.unlock_count", legacy))
        assertFalse(
            "值被改动也算不匹配",
            LegacyPreferenceReclaimPolicy.contentMatches(
                legacy + ("parent_auth.daily.unlock_count" to 4),
                legacy,
            ),
        )
    }

    @Test
    fun contentMatchAgainstAnEmptyLegacyIsNotATrivialSuccess() {
        // 旧 SP 为空时 `all { }` 恒真，会让人误以为“已迁移完成”；这里必须显式返回 false。
        assertFalse(LegacyPreferenceReclaimPolicy.contentMatches(emptyMap<String, Any>(), emptyMap<String, Any>()))
    }

    @Test
    fun emptyLegacyPreferencesNeedNoWork() {
        assertEquals(
            LegacyPreferenceReclaimPolicy.Decision.NOTHING_TO_DO,
            LegacyPreferenceReclaimPolicy.decide(
                storedDigest = null,
                currentDigest = "",
                legacyEmpty = true,
                databaseEmpty = false,
                contentMatches = false,
            ),
        )
    }

    @Test
    fun anEmptyDatabaseKeepsTheLegacyFile() {
        // DB 被重建/清空而旧 SP 还在，正是“回填旧值”的事故现场，绝不能删。
        assertEquals(
            LegacyPreferenceReclaimPolicy.Decision.DATABASE_EMPTY,
            LegacyPreferenceReclaimPolicy.decide(
                storedDigest = LegacyPreferenceReclaimPolicy.digest(legacy),
                currentDigest = LegacyPreferenceReclaimPolicy.digest(legacy),
                legacyEmpty = false,
                databaseEmpty = true,
                contentMatches = true,
            ),
        )
    }

    @Test
    fun contentMismatchOutranksAMissingDigest() {
        assertEquals(
            LegacyPreferenceReclaimPolicy.Decision.DIGEST_MISMATCH,
            LegacyPreferenceReclaimPolicy.decide(
                storedDigest = null,
                currentDigest = LegacyPreferenceReclaimPolicy.digest(legacy),
                legacyEmpty = false,
                databaseEmpty = false,
                contentMatches = false,
            ),
        )
    }

    @Test
    fun aMissingDigestBackfillsInsteadOfDeleting() {
        // 从旧版本升上来没有指纹：写一份，下次启动再校验，本次不删。
        assertEquals(
            LegacyPreferenceReclaimPolicy.Decision.DIGEST_MISSING,
            LegacyPreferenceReclaimPolicy.decide(
                storedDigest = null,
                currentDigest = LegacyPreferenceReclaimPolicy.digest(legacy),
                legacyEmpty = false,
                databaseEmpty = false,
                contentMatches = true,
            ),
        )
    }

    @Test
    fun aStaleDigestIsRejected() {
        val current = LegacyPreferenceReclaimPolicy.digest(legacy)
        assertNotEquals(current, "0".repeat(64))
        assertEquals(
            LegacyPreferenceReclaimPolicy.Decision.DIGEST_MISMATCH,
            LegacyPreferenceReclaimPolicy.decide(
                storedDigest = "0".repeat(64),
                currentDigest = current,
                legacyEmpty = false,
                databaseEmpty = false,
                contentMatches = true,
            ),
        )
    }

    @Test
    fun matchingDigestAndContentAllowsTheReclaim() {
        val current = LegacyPreferenceReclaimPolicy.digest(legacy)
        assertEquals(
            LegacyPreferenceReclaimPolicy.Decision.RECLAIM,
            LegacyPreferenceReclaimPolicy.decide(
                storedDigest = current,
                currentDigest = current,
                legacyEmpty = false,
                databaseEmpty = false,
                contentMatches = true,
            ),
        )
    }

    @Test
    fun theDiagnosticCarriesNoValuesOrKeys() {
        val message = LegacyPreferenceReclaimPolicy.diagnosticMessage("parent_auth_runtime", "clear_failed")

        assertEquals("namespace=parent_auth_runtime reason=clear_failed action=keep_legacy_prefs", message)
        // 只带 namespace 与原因码：键名、计数、令牌都不许进日志。
        assertFalse(message.contains("unlock_count"))
        assertFalse(message.contains("60000"))
        assertFalse(message.contains("ids"))
    }
}
