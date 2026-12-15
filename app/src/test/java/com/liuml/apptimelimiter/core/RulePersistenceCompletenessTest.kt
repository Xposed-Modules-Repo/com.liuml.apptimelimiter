package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.backup.PortableBackupCodec
import com.liuml.apptimelimiter.backup.PortableBackupV1
import com.liuml.apptimelimiter.backup.PortableGlobalSettings
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import java.lang.reflect.Modifier
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the rule model against "field added, persistence forgotten".
 *
 * Every primary-constructor field of [AppRule] and [AppGroup] must appear in exactly one of
 * three registers:
 *
 * 1. [RuleRegisters.persisted] — a key `RuleRepository.writeRule` / `writeGroup` writes under the
 *    package or group prefix (source lines cited per entry).
 * 2. [RuleRegisters.runtime] — device bookkeeping that is written for diagnostics but deliberately
 *    kept out of the portable backup (`PortableBackupCodec.ruleToJson` excludes it; see T01's
 *    `runtimeRevision`).
 * 3. [RuleRegisters.memoryOnly] — never leaves memory at all.
 *
 * Adding a field without touching one of the registers turns these tests red, and the next section
 * explains that the same failure would have caught the dropped `daily_launch_limit_*` import.
 */
class RulePersistenceCompletenessTest {

    @Test
    fun everyRuleFieldIsRegisteredExactlyOnce() {
        val report = incompleteRegistrations(AppRule::class.java, RULE_REGISTERS)
        assertTrue(report.joinToString("\n"), report.isEmpty())
    }

    @Test
    fun everyGroupFieldIsRegisteredExactlyOnce() {
        val report = incompleteRegistrations(AppGroup::class.java, GROUP_REGISTERS)
        assertTrue(report.joinToString("\n"), report.isEmpty())
    }

    @Test
    fun noTwoFieldsShareOnePreferenceKey() {
        listOf("AppRule" to RULE_REGISTERS, "AppGroup" to GROUP_REGISTERS).forEach { (model, registers) ->
            val duplicated = registers.persisted.entries
                .groupBy { it.value }
                .filterValues { it.size > 1 }
                .map { (key, entries) -> "$model: 键 '$key' 被多个字段共用 -> ${entries.map { it.key }}" }
            assertTrue(duplicated.joinToString("\n"), duplicated.isEmpty())
        }
    }

    @Test
    fun portableBackupCarriesEveryRegisteredFieldInBothDirections() {
        val body = PortableBackupCodec.bodyToJson(backupWithEveryFieldSet())
        val ruleJson = body.getJSONArray("rules").getJSONObject(0)
        val groupJson = body.getJSONArray("groups").getJSONObject(0)

        assertEquals(RULE_REGISTERS.persisted.keys, ruleJson.keys().asSequence().toSet())
        assertEquals(GROUP_REGISTERS.persisted.keys, groupJson.keys().asSequence().toSet())
        RULE_REGISTERS.runtime.keys.forEach { assertFalse("$it 属运行时字段，不应进备份", ruleJson.has(it)) }
        GROUP_REGISTERS.runtime.keys.forEach { assertFalse("$it 属运行时字段，不应进备份", groupJson.has(it)) }
    }

    /**
     * Proves the guard fails rather than silently passing: dropping the `dailyLaunchLimit` entry —
     * the T01/T03 class of bug where a model field exists but no persistence path knows about it —
     * must produce one actionable line naming the field and pointing at the registers.
     */
    @Test
    fun anUnregisteredFieldIsReportedWithAnActionableMessage() {
        val broken = RULE_REGISTERS.copy(persisted = RULE_REGISTERS.persisted - "dailyLaunchLimit")
        val report = incompleteRegistrations(AppRule::class.java, broken)

        assertEquals(1, report.size)
        assertTrue(report.single().contains("dailyLaunchLimit"))
        assertTrue(report.single().contains("未登记"))
        assertTrue(report.single().contains("runtimeRevision"))
    }

    @Test
    fun aFieldRegisteredTwiceIsReported() {
        val overlapping = RULE_REGISTERS.copy(
            runtime = RULE_REGISTERS.runtime + ("dailyLaunchLimit" to "仅在内存中派生"),
        )
        val report = incompleteRegistrations(AppRule::class.java, overlapping)

        assertEquals(1, report.size)
        assertTrue(report.single().contains("dailyLaunchLimit"))
        assertTrue(report.single().contains("重复"))
    }

    @Test
    fun aStaleRegistrationForAnUnknownFieldIsReported() {
        val stale = GROUP_REGISTERS.copy(persisted = GROUP_REGISTERS.persisted + ("legacyField" to "legacy_key"))
        val report = incompleteRegistrations(AppGroup::class.java, stale)

        assertEquals(1, report.size)
        assertTrue(report.single().contains("legacyField"))
        assertTrue(report.single().contains("已不存在"))
    }

    private class RuleRegisters(
        /** Field name -> `RuleRepository` preference key suffix written under the prefix. */
        val persisted: Map<String, String>,
        /** Field name -> why it is device bookkeeping and therefore not portable. */
        val runtime: Map<String, String>,
        /** Field name -> why it never leaves memory. */
        val memoryOnly: Map<String, String>,
    ) {
        fun copy(
            persisted: Map<String, String> = this.persisted,
            runtime: Map<String, String> = this.runtime,
            memoryOnly: Map<String, String> = this.memoryOnly,
        ) = RuleRegisters(persisted, runtime, memoryOnly)
    }

    private fun incompleteRegistrations(model: Class<*>, registers: RuleRegisters): List<String> {
        val fields = constructorFieldNames(model)
        val buckets = listOf(
            "①RuleRepository 持久化键表" to registers.persisted.keys,
            "②PortableBackup 运行时排除集" to registers.runtime.keys,
            "③运行时/内存字段白名单" to registers.memoryOnly.keys,
        )
        val report = mutableListOf<String>()

        fields.sorted().filter { field ->
            buckets.count { (_, keys) -> field in keys } == 0
        }.forEach { field ->
            report += "字段 $field 未登记：请加进 ①②③ 之一" +
                "（参考 T01 的 runtimeRevision 与 T03 的 memberSetRevision）"
        }

        fields.sorted().filter { field ->
            buckets.count { (_, keys) -> field in keys } > 1
        }.forEach { field ->
            val owners = buckets.filter { (_, keys) -> field in keys }.map { it.first }
            report += "字段 $field 重复登记在 ${owners.joinToString(" / ")}：一个字段只能有一个归属"
        }

        (buckets.flatMap { it.second }.toSet() - fields).sorted().forEach { field ->
            report += "登记了已不存在的字段 $field：模型已改名或删除，请同步 ${model.simpleName} 的清单"
        }

        return report
    }

    /**
     * Reads constructor parameters through `componentN()` so no `kotlin-reflect` dependency and no
     * `@JvmField`/visibility change is needed. The count check keeps non-constructor backing fields
     * from quietly joining the model.
     */
    private fun constructorFieldNames(model: Class<*>): Set<String> {
        val components = model.declaredMethods.count {
            it.parameterCount == 0 && it.name.matches(COMPONENT_PATTERN)
        }
        val fields = model.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) || it.name.contains('$') }
            .map { it.name }
        assertEquals(
            "${model.simpleName} 的构造参数与字段数量不一致，反射结果不可信",
            components,
            fields.size,
        )
        return fields.toSet()
    }

    private fun backupWithEveryFieldSet(): PortableBackupV1 {
        val today = LocalDate.now()
        val plan = DailyReductionPolicy.create(7200, 1800, 300, 1, today, 7200, today)
        val rule = AppRule(
            packageName = "com.example.rule",
            enabled = true,
            sessionPlanningEnabled = true,
            preOpenWaitEnabled = true,
            preOpenWaitSeconds = 30L,
            preOpenWaitEscalationEnabled = true,
            preOpenWaitStepSeconds = 15L,
            preOpenWaitMaxSeconds = 90L,
            preOpenSkipAllowed = false,
            dailyEnabled = true,
            dailyLimitSeconds = 3600L,
            perLaunchEnabled = true,
            perLaunchLimitSeconds = 1800L,
            scheduleEnabled = true,
            scheduleMode = ScheduleMode.ALLOW_ONLY,
            scheduleWindows = listOf(ScheduleWindow(setOf(1, 2), 60, 120)),
            cooldownEnabled = true,
            cooldownSeconds = 600L,
            version = 7L,
            dailyReductionPlan = plan,
            allowOrdinaryExtension = false,
            dailyLaunchLimitEnabled = true,
            dailyLaunchLimit = 9,
            runtimeRevision = 42L,
        )
        val group = AppGroup(
            id = "group-1",
            name = "Group",
            enabled = true,
            sessionPlanningEnabled = true,
            preOpenWaitEnabled = true,
            preOpenWaitSeconds = 1L,
            preOpenWaitEscalationEnabled = true,
            preOpenWaitStepSeconds = 2L,
            preOpenWaitMaxSeconds = 3L,
            preOpenSkipAllowed = false,
            dailyEnabled = false,
            dailyLimitSeconds = 1200L,
            perLaunchEnabled = true,
            perLaunchLimitSeconds = 600L,
            scheduleEnabled = true,
            scheduleMode = ScheduleMode.ALLOW_ONLY,
            scheduleWindows = listOf(ScheduleWindow(setOf(3), 30, 60)),
            cooldownEnabled = true,
            cooldownSeconds = 300L,
            packageNames = setOf("com.example.rule"),
            version = 11L,
        )
        return PortableBackupV1(
            createdAtMillis = 1L,
            sourceVersionName = "test",
            sourceVersionCode = 1,
            rules = listOf(rule),
            groups = listOf(group),
            settings = PortableGlobalSettings(),
        )
    }

    private companion object {
        val COMPONENT_PATTERN = Regex("component\\d+")

        /** Source: `data/RuleRepository.kt:1481` (prefix) and `:1486-1521` (writeRule body). */
        val RULE_REGISTERS = RuleRegisters(
            persisted = linkedMapOf(
                "packageName" to "<prefix>",
                "enabled" to "enabled",
                "sessionPlanningEnabled" to "session_planning_enabled",
                "preOpenWaitEnabled" to "pre_open_wait_enabled",
                "preOpenWaitSeconds" to "pre_open_wait_seconds",
                "preOpenWaitEscalationEnabled" to "pre_open_wait_escalation_enabled",
                "preOpenWaitStepSeconds" to "pre_open_wait_step_seconds",
                "preOpenWaitMaxSeconds" to "pre_open_wait_max_seconds",
                "preOpenSkipAllowed" to "pre_open_skip_allowed",
                "dailyLaunchLimitEnabled" to "daily_launch_limit_enabled",
                "dailyLaunchLimit" to "daily_launch_limit",
                "dailyEnabled" to "daily_enabled",
                "dailyLimitSeconds" to "daily_limit_seconds",
                "dailyReductionPlan" to "daily_reduction",
                "allowOrdinaryExtension" to "allow_ordinary_extension",
                "perLaunchEnabled" to "per_launch_enabled",
                "perLaunchLimitSeconds" to "per_launch_limit_seconds",
                "scheduleEnabled" to "schedule_enabled",
                "scheduleMode" to "schedule_mode",
                "scheduleWindows" to "schedule_windows",
                "cooldownEnabled" to "cooldown_enabled",
                "cooldownSeconds" to "cooldown_seconds",
            ),
            runtime = linkedMapOf(
                "version" to "存储代次，写入 <prefix>version 但不进便携备份",
                "runtimeRevision" to "管控语义指纹，保存时重算，不进便携备份（见 T01）",
            ),
            memoryOnly = emptyMap(),
        )

        /** Source: `data/RuleRepository.kt:1528` (prefix) and `:1535-1555` (writeGroup body). */
        val GROUP_REGISTERS = RuleRegisters(
            persisted = linkedMapOf(
                "id" to "<prefix>",
                "name" to "name",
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
                "packageNames" to "packages",
            ),
            runtime = linkedMapOf(
                "version" to "存储代次，写入 <prefix>version 但不进便携备份",
            ),
            memoryOnly = emptyMap(),
        )
    }
}
