package com.liuml.apptimelimiter.backup

import com.liuml.apptimelimiter.core.DailyReductionPolicy
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PortableImportPolicyTest {
    private val today = LocalDate.of(2026, 11, 17)
    private fun backup(rules: List<AppRule> = emptyList(), groups: List<AppGroup> = emptyList()) =
        PortableBackupV1(1L, "test", 1, rules, groups, PortableGlobalSettings(extensionFreeDailyLimit = ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT))

    @Test fun groupOnlyImportMatchesRepositoryReadbackWithoutInventingPersonalLimits() {
        val target = backup(groups = listOf(AppGroup("readers", " Readers ", packageNames = setOf("test.reader"))))
        val actual = backup(rules = listOf(AppRule("test.reader")),
            groups = listOf(AppGroup("readers", "Readers", packageNames = setOf("test.reader"))))
        assertEquals(PortableImportPolicy.recoveryFingerprint(actual),
            PortableImportPolicy.recoveryFingerprint(PortableImportPolicy.appliedConfiguration(target, today)))
        assertFalse(PortableImportPolicy.appliedConfiguration(target, today).rules.single().enabled)
    }

    @Test fun expectedFreeCountMatchesAuthorityForCustomDailyLimits() {
        for (dailyLimit in listOf(1, 4, 10)) {
            val target = backup().copy(settings = PortableGlobalSettings(
                extensionDailyLimit = dailyLimit,
                extensionFreeDailyLimit = ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT,
            ))
            val readBack = target.copy(settings = target.settings.copy(extensionFreeDailyLimit = dailyLimit))
            val expected = PortableImportPolicy.appliedConfiguration(target, today)
            assertEquals(dailyLimit, expected.settings.extensionFreeDailyLimit)
            assertEquals(PortableImportPolicy.recoveryFingerprint(readBack), PortableImportPolicy.recoveryFingerprint(expected))
            assertNotEquals(PortableImportPolicy.recoveryFingerprint(target), PortableImportPolicy.recoveryFingerprint(expected))
        }
    }

    @Test fun calendarAdvanceDoesNotPreventRecoveryButPlanEditsStillConflict() {
        val plan = DailyReductionPolicy.create(1800, 600, 60, 1, today, 1800, today)
        val original = backup(listOf(AppRule("test.reader", enabled = true, dailyEnabled = true, dailyReductionPlan = plan)))
        val advanced = original.copy(rules = original.rules.map { it.copy(
            dailyReductionPlan = DailyReductionPolicy.advance(plan, today.plusDays(3))) })
        assertEquals(PortableImportPolicy.recoveryFingerprint(original), PortableImportPolicy.recoveryFingerprint(advanced))
        val edited = advanced.copy(rules = advanced.rules.map { it.copy(dailyLimitSeconds = 300) })
        assertNotEquals(PortableImportPolicy.recoveryFingerprint(original), PortableImportPolicy.recoveryFingerprint(edited))
        val planEdit = original.copy(rules = original.rules.map { it.copy(dailyReductionPlan = plan.copy(stepSeconds = 120)) })
        assertNotEquals(PortableImportPolicy.recoveryFingerprint(original), PortableImportPolicy.recoveryFingerprint(planEdit))
    }

    @Test fun readbackMustNotTreatLostDailyLaunchFieldsAsSuccess() {
        val target = backup(listOf(AppRule("test.reader", dailyEnabled = true,
            dailyLaunchLimitEnabled = true, dailyLaunchLimit = 7)))
        val expected = PortableImportPolicy.appliedConfiguration(target, today)
        val brokenWriter = target.copy(rules = target.rules.map { it.copy(dailyLaunchLimitEnabled = false, dailyLaunchLimit = 5) })
        assertNotEquals(PortableImportPolicy.recoveryFingerprint(expected), PortableImportPolicy.recoveryFingerprint(brokenWriter))
    }
}
