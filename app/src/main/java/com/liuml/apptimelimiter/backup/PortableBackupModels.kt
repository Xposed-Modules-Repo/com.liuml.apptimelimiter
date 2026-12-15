package com.liuml.apptimelimiter.backup

import com.liuml.apptimelimiter.core.CooldownPolicy
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.core.PackageNamePolicy
import com.liuml.apptimelimiter.core.PomodoroConfig
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleCodec
import com.liuml.apptimelimiter.data.ScheduleWindow
import com.liuml.apptimelimiter.data.hasPersonalConfiguration

data class PortableGlobalSettings(
    val exitWarningEnabled: Boolean = true,
    val sessionReplanEnabled: Boolean? = null,
    val fullScreenExitWarningEnabled: Boolean = false,
    val exitWarningVibrationEnabled: Boolean = false,
    val usageMilestoneReminderEnabled: Boolean = false,
    val openUsageTipEnabled: Boolean = true,
    val languageMode: AppLanguageMode = AppLanguageMode.SYSTEM,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val themeColor: AppThemeColor = AppThemeColor.GREEN,
    val timeQuotesEnabled: Boolean = true,
    val builtInTimeQuotesEnabled: Boolean = true,
    val customTimeQuotes: List<String> = emptyList(),
    val automaticUpdateCheckEnabled: Boolean = true,
    val extensionEnabled: Boolean = true,
    val extensionSeconds: Long = RuleRepository.DEFAULT_EXTENSION_SECONDS,
    val extensionDailyLimit: Int = ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT,
    val extensionSessionLimit: Int = ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
    val extensionFreeDailyLimit: Int = ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT,
    val diagnosticsEnabled: Boolean = true,
    val usageStatsEnabled: Boolean = true,
    val pomodoroFocusMinutes: Int = 25,
    val pomodoroShortBreakMinutes: Int = 5,
    val pomodoroLongBreakMinutes: Int = 15,
    val pomodoroLongBreakInterval: Int = 4,
    val pomodoroExcludedPackages: Set<String> = emptySet(),
    /**
     * A-36: whether the document actually carried the pomodoro fields.
     *
     * Exports always serialize every field, so exports and in-memory drafts keep the default
     * `true`. The codec clears it when an older backup omits all five keys, and the import writer
     * then leaves the device's configured timer untouched instead of resetting it to the codec
     * defaults. It is never serialized: it describes the source document, not the configuration.
     */
    val pomodoroFieldsPresent: Boolean = true,
)

data class PortableBackupV1(
    val createdAtMillis: Long,
    val sourceVersionName: String,
    val sourceVersionCode: Int,
    val rules: List<AppRule>,
    val groups: List<AppGroup>,
    val settings: PortableGlobalSettings,
)

data class PortableBackupPreview(
    val backup: PortableBackupV1,
    val installedRuleCount: Int,
    val missingRulePackages: Set<String>,
    val existingRuleCount: Int,
    val existingGroupCount: Int,
    val currentFingerprint: String,
    val diff: PortableBackupDiff,
)

sealed interface PortableBackupValidationResult {
    data class Valid(val backup: PortableBackupV1) : PortableBackupValidationResult
    data class Invalid(val reason: String) : PortableBackupValidationResult
}

object PortableBackupPolicy {
    const val FORMAT = "com.liuml.apptimelimiter.portable-backup"
    const val SCHEMA_VERSION = 1
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
    const val MAX_RULES = 1_000
    const val MAX_QUOTES = 20
    const val MAX_QUOTE_LENGTH = 80

    /**
     * File-level trust: is this document a well-formed backup at all?
     *
     * Two levels exist on purpose and must not be merged again:
     * - [validate] (strict) answers "may we trust this file", and is what codec/WebDAV decoding uses;
     *   one bad rule rejects the document because a decoder cannot repair what it is reading.
     * - [validateForImport] answers "may we start a per-rule import", and leaves each rule's own
     *   problems to [ruleProblem] + [com.liuml.apptimelimiter.core.ImportDispositionPolicy], so one
     *   broken rule cannot cost the user the rest of the file.
     */
    fun validate(
        backup: PortableBackupV1,
        selfPackageName: String,
    ): PortableBackupValidationResult = validateInternal(backup, selfPackageName, perRuleFatal = true)

    /**
     * Structure-only validation for the import path.
     *
     * A single broken rule must not reject the whole file: [com.liuml.apptimelimiter.core.ImportDispositionPolicy]
     * decides per candidate what to apply, keep or skip, and [ruleProblem] supplies the reason a rule
     * cannot be applied. Everything that cannot be decided per rule (file metadata, counts, duplicate
     * ids, group definitions, settings) is still fatal here.
     *
     * Duplicate group membership is also not fatal any more: it costs the offending package its
     * membership (and therefore its place in the scope), not the rest of the file.
     */
    fun validateForImport(
        backup: PortableBackupV1,
        selfPackageName: String,
    ): PortableBackupValidationResult = validateInternal(backup, selfPackageName, perRuleFatal = false)

    /** Why one rule cannot be applied, or `null` when it is a valid rule body. */
    fun ruleProblem(rule: AppRule, selfPackageName: String): String? {
        if (rule.dailyReductionPlan != null &&
            !com.liuml.apptimelimiter.core.DailyReductionPolicy.valid(rule.dailyReductionPlan)
        ) return "invalid_reduction"
        if (!PackageNamePolicy.isValid(rule.packageName) || rule.packageName == selfPackageName) {
            return "invalid_rule_package"
        }
        if (rule.dailyLimitSeconds !in RuleRepository.MIN_LIMIT_SECONDS..RuleRepository.MAX_LIMIT_SECONDS ||
            rule.perLaunchLimitSeconds !in RuleRepository.MIN_LIMIT_SECONDS..RuleRepository.MAX_LIMIT_SECONDS
        ) return "invalid_rule_limit"
        if (rule.cooldownSeconds !in RuleRepository.MIN_COOLDOWN_SECONDS..RuleRepository.MAX_COOLDOWN_SECONDS) {
            return "invalid_rule_cooldown"
        }
        if (rule.scheduleWindows.size > ScheduleCodec.MAX_WINDOWS || rule.scheduleWindows.any { !it.isValid() }) {
            return "invalid_rule_schedule"
        }
        if (rule.cooldownEnabled && !CooldownPolicy.canEnable(rule.dailyEnabled, rule.perLaunchEnabled)) {
            return "orphan_rule_cooldown"
        }
        return null
    }

    private fun validateInternal(
        backup: PortableBackupV1,
        selfPackageName: String,
        perRuleFatal: Boolean,
    ): PortableBackupValidationResult {
        if (backup.createdAtMillis <= 0L) return invalid("invalid_created_at")
        if (backup.sourceVersionName.isBlank() || backup.sourceVersionName.length > 80) {
            return invalid("invalid_source_version")
        }
        if (backup.sourceVersionCode < 0) return invalid("invalid_source_version_code")
        if (backup.rules.size > MAX_RULES) return invalid("too_many_rules")
        if (backup.groups.size > RuleRepository.MAX_GROUPS) return invalid("too_many_groups")
        if (backup.rules.map(AppRule::packageName).toSet().size != backup.rules.size) {
            return invalid("duplicate_rule_package")
        }
        if (backup.groups.map(AppGroup::id).toSet().size != backup.groups.size) {
            return invalid("duplicate_group_id")
        }
        if (perRuleFatal) {
            backup.rules.forEach { rule -> ruleProblem(rule, selfPackageName)?.let { return invalid(it) } }
        }
        val membership = mutableMapOf<String, String>()
        backup.groups.forEach { group ->
            if (!validGroupId(group.id)) return invalid("invalid_group_id")
            if (group.name.isBlank() || group.name.length > RuleRepository.MAX_GROUP_NAME_LENGTH) {
                return invalid("invalid_group_name")
            }
            if (group.packageNames.size > RuleRepository.MAX_GROUP_MEMBERS) {
                return invalid("too_many_group_members")
            }
            if (group.dailyLimitSeconds !in RuleRepository.MIN_LIMIT_SECONDS..RuleRepository.MAX_LIMIT_SECONDS ||
                group.perLaunchLimitSeconds !in RuleRepository.MIN_LIMIT_SECONDS..RuleRepository.MAX_LIMIT_SECONDS
            ) return invalid("invalid_group_limit")
            if (group.cooldownSeconds !in RuleRepository.MIN_COOLDOWN_SECONDS..RuleRepository.MAX_COOLDOWN_SECONDS) {
                return invalid("invalid_group_cooldown")
            }
            if (group.scheduleWindows.size > ScheduleCodec.MAX_WINDOWS || group.scheduleWindows.any { !it.isValid() }) {
                return invalid("invalid_group_schedule")
            }
            if (group.cooldownEnabled && !CooldownPolicy.canEnable(group.dailyEnabled, group.perLaunchEnabled)) {
                return invalid("orphan_group_cooldown")
            }
            group.packageNames.forEach { packageName ->
                if (!PackageNamePolicy.isValid(packageName) || packageName == selfPackageName) {
                    return invalid("invalid_group_package")
                }
                if (membership.put(packageName, group.id) != null && perRuleFatal) {
                    return invalid("duplicate_group_membership")
                }
            }
        }
        val settings = backup.settings
        if (settings.extensionSeconds !in RuleRepository.MIN_EXTENSION_SECONDS..RuleRepository.MAX_EXTENSION_SECONDS) {
            return invalid("invalid_extension")
        }
        // Schema v1 backups may still contain the former limits. Keep accepting those files.
        if (settings.extensionDailyLimit !in 1..LEGACY_MAX_EXTENSION_DAILY_LIMIT ||
            settings.extensionSessionLimit !in 1..LEGACY_MAX_EXTENSION_SESSION_LIMIT
        ) {
            return invalid("invalid_extension_daily_limit")
        }
        if (settings.customTimeQuotes.size > MAX_QUOTES ||
            settings.customTimeQuotes.any { it.isBlank() || it.length > MAX_QUOTE_LENGTH }
        ) return invalid("invalid_quotes")
        if (!settings.pomodoroConfig().isValid()) return invalid("invalid_pomodoro_config")
        return PortableBackupValidationResult.Valid(backup)
    }

    fun normalize(
        backup: PortableBackupV1,
        preserveLegacyExtensionLimits: Boolean = false,
    ): PortableBackupV1 = backup.copy(
        rules = backup.rules.sortedBy(AppRule::packageName).map { it.copy(version = 0L) },
        groups = backup.groups.sortedBy(AppGroup::id).map { group ->
            group.copy(packageNames = group.packageNames.toSortedSet(), version = 0L)
        },
        settings = backup.settings.pomodoroConfig().normalized().let { pomodoro -> backup.settings.copy(
            extensionDailyLimit = if (preserveLegacyExtensionLimits) backup.settings.extensionDailyLimit
                else ExtensionQuotaPolicy.normalizeDailyLimit(backup.settings.extensionDailyLimit),
            extensionSessionLimit = if (preserveLegacyExtensionLimits) backup.settings.extensionSessionLimit
                else ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
            customTimeQuotes = backup.settings.customTimeQuotes
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .take(MAX_QUOTES),
            pomodoroFocusMinutes = pomodoro.focusMinutes,
            pomodoroShortBreakMinutes = pomodoro.shortBreakMinutes,
            pomodoroLongBreakMinutes = pomodoro.longBreakMinutes,
            pomodoroLongBreakInterval = pomodoro.longBreakInterval,
            pomodoroExcludedPackages = pomodoro.excludedPackages,
        ) },
    )

    private const val LEGACY_MAX_EXTENSION_DAILY_LIMIT = 50
    private const val LEGACY_MAX_EXTENSION_SESSION_LIMIT = 10

    private fun validGroupId(value: String): Boolean =
        value.isNotBlank() && value.length <= RuleRepository.MAX_GROUP_ID_LENGTH &&
            value.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private fun invalid(reason: String) = PortableBackupValidationResult.Invalid(reason)
}

/**
 * A-36 decision point: `null` means "this document carried no pomodoro settings", so an import
 * must keep the device's existing `global.pomodoro_config` instead of writing codec defaults.
 * Exports and drafts always answer with a config ([pomodoroFieldsPresent] defaults to `true`).
 */
internal fun PortableGlobalSettings.pomodoroConfigOrNull(): PomodoroConfig? =
    if (pomodoroFieldsPresent) pomodoroConfig() else null

internal fun PortableGlobalSettings.pomodoroConfig() = PomodoroConfig(
    pomodoroFocusMinutes,
    pomodoroShortBreakMinutes,
    pomodoroLongBreakMinutes,
    pomodoroLongBreakInterval,
    pomodoroExcludedPackages,
)

internal fun scheduleWindow(
    days: Set<Int>,
    startMinute: Int,
    endMinute: Int,
): ScheduleWindow = ScheduleWindow(days, startMinute, endMinute)

internal fun scheduleMode(value: String): ScheduleMode =
    runCatching { ScheduleMode.valueOf(value) }.getOrDefault(ScheduleMode.BLOCK_DURING)
