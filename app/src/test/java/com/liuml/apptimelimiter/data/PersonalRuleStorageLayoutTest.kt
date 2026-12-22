package com.liuml.apptimelimiter.data

import java.io.File
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the personal-rule storage layout against silent drift.
 *
 * Adding a field to [AppRule] without giving it a prefs key (and writing that key in
 * `RuleRepository.writeRule`) is invisible at runtime: the rule saves, the UI shows the value,
 * and the hook simply never sees it. That happened once in this batch with `runtimeRevision`,
 * so both halves are pinned here.
 */
class PersonalRuleStorageLayoutTest {
    @Test
    fun everyModelFieldHasAStorageKey() {
        val declared = AppRule::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            .map { it.name }
            .toSet()

        assertEquals(
            "AppRule fields without a prefs key (add the field to FIELD_TO_KEY and write it " +
                "in RuleRepository.writeRule)",
            declared,
            FIELD_TO_KEY.keys + setOf("packageName", "version", "runtimeRevision"),
        )
    }

    @Test
    fun homeAndOnboardingShareTheCompletePersonalRuleWriter() {
        val source = repositorySource()
        val home = functionBody(source, "private fun saveLocked(")
        val onboarding = functionBody(source, "internal fun saveOnboardingRule(")
        val staging = functionBody(source, "private fun stagePersonalRule(")
        val stageCall = "stagePersonalRule(editor, prepared, existing.version)"
        assertTrue("首页保存必须使用共享写入", home.contains(stageCall))
        assertTrue("引导保存必须使用共享写入", onboarding.contains(stageCall))
        assertTrue("共享暂存必须写完整规则", staging.contains("writeRule(editor, prepared, version)"))
        assertTrue("共享暂存必须存运行修订号", staging.contains("RuleContract.KEY_RUNTIME_REVISION") &&
            staging.contains("RuleRuntimeIdentity.personalRevision(prepared)"))

        val body = functionBody(source, "private fun writeRule(")
        val written = Regex("""\$\{prefix\}([a-z0-9_]+)""")
            .findAll(body)
            .map { it.groupValues[1] }
            .toSet()

        assertEquals(
            "RuleRepository.writeRule must write exactly the mapped keys",
            FIELD_TO_KEY.values.toSet() + DERIVED_KEYS,
            written,
        )
    }

    @Test
    fun readPathReadsEveryMappedKey() {
        val source = repositorySource()
        val body = functionBody(source, "private fun getRuleLocked(")
        val read = Regex("""\$\{prefix\}([a-z0-9_]+)""")
            .findAll(body)
            .map { it.groupValues[1] }
            .toSet()

        val viaHelper = setOf("daily_reduction")
        val missing = FIELD_TO_KEY.values.toSet() - viaHelper - read
        assertTrue(
            "RuleRepository.getRuleLocked must read every mapped key, missing=$missing",
            missing.isEmpty(),
        )
    }

    private fun functionBody(source: String, signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("missing $signature in RuleRepository.kt", start >= 0)
        val next = source.indexOf("\n    private fun ", start + signature.length)
        return if (next >= 0) source.substring(start, next) else source.substring(start)
    }

    private fun repositorySource(): String {
        val candidates = listOf(
            File("src/main/java/com/liuml/apptimelimiter/data/RuleRepository.kt"),
            File("app/src/main/java/com/liuml/apptimelimiter/data/RuleRepository.kt"),
        )
        val file = candidates.firstOrNull(File::isFile)
        assertTrue("RuleRepository.kt not found from ${File(".").absolutePath}", file != null)
        return file!!.readText()
    }

    private companion object {
        val FIELD_TO_KEY = mapOf(
            "enabled" to "enabled",
            "sessionPlanningEnabled" to "session_planning_enabled",
            "preOpenWaitEnabled" to "pre_open_wait_enabled",
            "preOpenWaitSeconds" to "pre_open_wait_seconds",
            "preOpenWaitEscalationEnabled" to "pre_open_wait_escalation_enabled",
            "preOpenWaitStepSeconds" to "pre_open_wait_step_seconds",
            "preOpenWaitMaxSeconds" to "pre_open_wait_max_seconds",
            "preOpenSkipAllowed" to "pre_open_skip_allowed",
            "dailyEnabled" to "daily_enabled",
            "dailyLimitSeconds" to "daily_limit_seconds",
            "perLaunchEnabled" to "per_launch_enabled",
            "perLaunchLimitSeconds" to "per_launch_limit_seconds",
            "scheduleEnabled" to "schedule_enabled",
            "scheduleMode" to "schedule_mode",
            "scheduleWindows" to "schedule_windows",
            "cooldownEnabled" to "cooldown_enabled",
            "cooldownSeconds" to "cooldown_seconds",
            "dailyReductionPlan" to "daily_reduction",
            "allowOrdinaryExtension" to "allow_ordinary_extension",
            "dailyLaunchLimitEnabled" to "daily_launch_limit_enabled",
            "dailyLaunchLimit" to "daily_launch_limit",
        )
        val DERIVED_KEYS = setOf("limit_seconds", "mode", "version")
    }
}
