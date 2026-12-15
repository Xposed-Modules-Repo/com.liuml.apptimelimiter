package com.liuml.apptimelimiter.backup

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T39: the import applies one rule at a time instead of accepting or refusing the whole file.
 *
 * `KEY_PACKAGES` and the provider grant are written from [PortableImportPolicy.Plan.appliedPackages],
 * so the assertions here are exactly the two rules the task cares about:
 * a package that is not installed keeps its body but is never in scope (F22), and one broken rule
 * no longer poisons the rest of the file (F23).
 */
class PortableImportDispositionTest {

    private fun rule(
        packageName: String,
        dailySeconds: Long = 3600L,
        perLaunchSeconds: Long = 600L,
    ) = AppRule(
        packageName = packageName,
        enabled = true,
        dailyEnabled = true,
        dailyLimitSeconds = dailySeconds,
        perLaunchEnabled = false,
        perLaunchLimitSeconds = perLaunchSeconds,
    )

    private fun backup(rules: List<AppRule>, groups: List<AppGroup> = emptyList()) =
        PortableBackupV1(1L, "test", 64, rules, groups, PortableGlobalSettings())

    @Test
    fun uninstalledRuleKeepsItsBodyButNeverJoinsTheAppliedSet() {
        val plan = PortableImportPolicy.plan(
            backup(listOf(rule("app.installed"), rule("app.missing"))),
            "manager.app",
            setOf("app.installed"),
        )

        assertEquals(setOf("app.installed"), plan.appliedPackages)
        assertEquals(setOf("app.missing"), plan.keptUninstalled)
        assertTrue(plan.skipped.isEmpty())
        assertEquals(
            listOf("app.installed", "app.missing"),
            plan.rules.map { it.packageName }.sorted(),
        )
        assertEquals(listOf("app.missing"), plan.rules.filter { it.packageName !in plan.appliedPackages }
            .map { it.packageName })
    }

    @Test
    fun oneBrokenRuleDoesNotPoisonTheRestOfTheImport() {
        val plan = PortableImportPolicy.plan(
            backup(listOf(rule("app.good"), rule("app.broken", dailySeconds = 0L))),
            "manager.app",
            setOf("app.good", "app.broken"),
        )

        assertEquals(setOf("app.good"), plan.appliedPackages)
        assertEquals(setOf("app.broken"), plan.skipped)
        assertEquals(listOf("app.good"), plan.rules.map { it.packageName })
        assertTrue(PortableBackupPolicy.validateForImport(
            backup(listOf(rule("app.good"), rule("app.broken", dailySeconds = 0L))),
            "manager.app",
        ) is PortableBackupValidationResult.Valid)
    }

    @Test
    fun aRuleInTwoGroupsLosesItsMembershipInsteadOfTheWholeFile() {
        val groups = listOf(
            AppGroup(id = "g1", name = "One", packageNames = setOf("app.a", "app.b")),
            AppGroup(id = "g2", name = "Two", packageNames = setOf("app.a")),
        )
        val plan = PortableImportPolicy.plan(
            backup(listOf(rule("app.a"), rule("app.b")), groups),
            "manager.app",
            setOf("app.a", "app.b"),
        )

        assertEquals(setOf("app.b"), plan.appliedPackages)
        assertEquals(setOf("app.a"), plan.skipped)
        assertTrue(plan.groups.none { "app.a" in it.packageNames })
        assertTrue(plan.groups.any { "app.b" in it.packageNames })
    }

    @Test
    fun aGroupWhoseMembersAreAllUninstalledIsDropped() {
        val groups = listOf(
            AppGroup(id = "g1", name = "Missing", packageNames = setOf("app.missing")),
            AppGroup(id = "g2", name = "Empty"),
        )
        val plan = PortableImportPolicy.plan(
            backup(listOf(rule("app.missing")), groups),
            "manager.app",
            emptySet(),
        )

        assertEquals(setOf("g2"), plan.groups.map { it.id }.toSet())
        assertTrue(plan.appliedPackages.isEmpty())
        assertEquals(setOf("app.missing"), plan.keptUninstalled)
    }

    @Test
    fun anUninstalledGroupMemberNeverReachesTheScopeThroughItsGroup() {
        val groups = listOf(AppGroup(id = "g1", name = "Mixed", packageNames = setOf("app.here", "app.gone")))
        val plan = PortableImportPolicy.plan(
            backup(emptyList(), groups),
            "manager.app",
            setOf("app.here"),
        )

        assertEquals(setOf("app.here"), plan.appliedPackages)
        assertEquals(setOf("app.gone"), plan.keptUninstalled)
        assertEquals(setOf("app.here"), plan.groups.single().packageNames)
        assertEquals(setOf("app.here"), plan.rules.map { it.packageName }.toSet())
    }

    @Test
    fun theReadBackConfigurationIsBuiltFromTheFilteredRulesOnly() {
        val source = backup(
            listOf(rule("app.good"), rule("app.broken", dailySeconds = 0L), rule("app.missing")),
        )
        val configuration = PortableImportPolicy.appliedConfiguration(
            source,
            "manager.app",
            setOf("app.good", "app.broken"),
        )

        assertEquals(listOf("app.good", "app.missing"), configuration.rules.map { it.packageName }.sorted())
    }
}
