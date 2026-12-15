package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleActivationPolicyTest {
    @Test
    fun `master disable preserves feature settings without executing them`() {
        for (feature in 1..63) {
            val rule = AppRule(packageName = "app.target", enabled = false,
                sessionPlanningEnabled = feature and 1 != 0,
                preOpenWaitEnabled = feature and 2 != 0,
                dailyLaunchLimitEnabled = feature and 4 != 0,
                dailyEnabled = feature and 8 != 0,
                perLaunchEnabled = feature and 16 != 0,
                scheduleEnabled = feature and 32 != 0)
            assertFalse(RuleActivationPolicy.hasEffectiveRule(rule, null))
            assertTrue(RuleActivationPolicy.hasEffectiveRule(rule.copy(enabled = true), null))
            assertTrue(DesiredScopePolicy.compute(listOf(rule), emptyList(), "app.manager").isEmpty())
        }
    }

    @Test
    fun `pre-open decision alone enables the personal rule`() {
        assertTrue(RuleActivationPolicy.shouldEnablePersonalRule(
            dailyEnabled = false,
            perLaunchEnabled = false,
            scheduleEnabled = false,
            sessionPlanningEnabled = false,
            preOpenWaitEnabled = true,
            dailyLaunchLimitEnabled = false,
        ))
        assertTrue(RuleActivationPolicy.shouldEnablePersonalRule(
            dailyEnabled = false,
            perLaunchEnabled = false,
            scheduleEnabled = false,
            sessionPlanningEnabled = true,
            preOpenWaitEnabled = false,
            dailyLaunchLimitEnabled = false,
        ))
        assertFalse(RuleActivationPolicy.shouldEnablePersonalRule(false, false, false, false, false, false))
    }

    @Test
    fun `disabled personal quota fields do not remain executable`() {
        val rule = AppRule(
            packageName = "app.target",
            enabled = false,
            dailyEnabled = true,
            perLaunchEnabled = true,
        )

        assertFalse(RuleActivationPolicy.hasEffectiveRule(rule, null))
    }

    @Test
    fun `session planning alone remains executable`() {
        val rule = AppRule(packageName = "app.target", enabled = true, sessionPlanningEnabled = true)

        assertTrue(RuleActivationPolicy.hasEffectiveRule(rule, null))
    }

    @Test
    fun `daily launch cap alone activates only the personal rule`() {
        val rule = AppRule(packageName = "app.target", enabled = true, dailyLaunchLimitEnabled = true)
        assertTrue(RuleActivationPolicy.shouldEnablePersonalRule(
            false, false, false, false, false, dailyLaunchLimitEnabled = true,
        ))
        assertTrue(RuleActivationPolicy.hasEffectiveRule(rule, null))
        val assignedDisabledGroup = AppGroup(
            id = "g", name = "Group", enabled = false, packageNames = setOf(rule.packageName),
        )
        assertFalse(RuleActivationPolicy.hasEffectiveRule(rule, assignedDisabledGroup))
    }

    @Test
    fun `assigned group suppresses a legacy personal rule even when group is disabled`() {
        val rule = AppRule(packageName = "app.target", enabled = true, dailyEnabled = true)
        val group = AppGroup(
            id = "group",
            name = "Group",
            enabled = false,
            packageNames = setOf(rule.packageName),
        )

        assertFalse(RuleActivationPolicy.hasEffectiveRule(rule, group))
    }

    @Test
    fun `active group rule manages its member`() {
        val rule = AppRule(packageName = "app.target")
        val group = AppGroup(
            id = "group",
            name = "Group",
            enabled = true,
            dailyEnabled = true,
            packageNames = setOf(rule.packageName),
        )

        assertTrue(RuleActivationPolicy.hasEffectiveRule(rule, group))
    }
}
