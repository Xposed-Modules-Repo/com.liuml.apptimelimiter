package com.liuml.apptimelimiter.data

enum class RuleMode {
    DAILY,
    PER_LAUNCH,
}

enum class ScheduleMode {
    ALLOW_ONLY,
    BLOCK_DURING,
}

enum class AppLanguageMode {
    SYSTEM,
    SIMPLIFIED_CHINESE,
    ENGLISH,
}

enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class AppThemeColor {
    GREEN,
    BLUE,
    PURPLE,
}

enum class NonRootCompatibilityMode {
    STANDARD,
    ENHANCED_EVENTS,
}

enum class ProtectionMode {
    XPOSED,
    ACCESSIBILITY,
    ;

    val usesNonRoot: Boolean
        get() = this != XPOSED

}

/**
 * Optional termination backend for the accessibility controller.  This is deliberately
 * separate from [ProtectionMode]: foreground tracking, timing and rule evaluation remain
 * owned by accessibility in every ordinary-protection configuration.
 */
enum class ForceStopEnhancement {
    NONE,
    ROOT,
    SHIZUKU,
}

enum class LimitEnforcementMode {
    FORCE_EXIT,
    EXTERNAL_BREAK_PAGE,
}

data class ScheduleWindow(
    val daysOfWeek: Set<Int>,
    val startMinute: Int,
    val endMinute: Int,
) {
    val crossesMidnight: Boolean get() = endMinute < startMinute

    fun isValid(): Boolean = daysOfWeek.isNotEmpty() &&
        daysOfWeek.all { it in 1..7 } &&
        startMinute in 0 until MINUTES_PER_DAY &&
        endMinute in 0 until MINUTES_PER_DAY &&
        startMinute != endMinute

    private companion object {
        const val MINUTES_PER_DAY = 24 * 60
    }
}

data class AppRule(
    val packageName: String,
    val enabled: Boolean = false,
    val sessionPlanningEnabled: Boolean = false,
    val preOpenWaitEnabled: Boolean = false,
    val preOpenWaitSeconds: Long = 0L,
    val preOpenWaitEscalationEnabled: Boolean = false,
    val preOpenWaitStepSeconds: Long = 5L,
    val preOpenWaitMaxSeconds: Long = 60L,
    val preOpenSkipAllowed: Boolean = true,
    val dailyEnabled: Boolean = false,
    val dailyLimitSeconds: Long = 30 * 60,
    val perLaunchEnabled: Boolean = false,
    val perLaunchLimitSeconds: Long = 30 * 60,
    val scheduleEnabled: Boolean = false,
    val scheduleMode: ScheduleMode = ScheduleMode.BLOCK_DURING,
    val scheduleWindows: List<ScheduleWindow> = emptyList(),
    val cooldownEnabled: Boolean = false,
    val cooldownSeconds: Long = 5 * 60L,
    val version: Long = 0,
    val dailyReductionPlan: com.liuml.apptimelimiter.core.DailyReductionPlan? = null,
    val allowOrdinaryExtension: Boolean = true,
    val dailyLaunchLimitEnabled: Boolean = false,
    val dailyLaunchLimit: Int = 5,
    /**
     * Fingerprint of the control-semantic fields, see
     * [com.liuml.apptimelimiter.core.RuleRuntimeIdentity]. Zero when the stored value is missing.
     */
    val runtimeRevision: Long = 0L,
) {
    val preOpenGateEnabled: Boolean get() = sessionPlanningEnabled || preOpenWaitEnabled
    val effectiveDailyLimitSeconds: Long get() = dailyReductionPlan?.let {
        runCatching { com.liuml.apptimelimiter.core.DailyReductionPolicy.view(it).limitSeconds }.getOrNull()
    } ?: dailyLimitSeconds
}

fun AppRule.hasPersonalConfiguration(): Boolean =
    enabled ||
        sessionPlanningEnabled ||
        preOpenWaitEnabled ||
        dailyEnabled ||
        perLaunchEnabled ||
        scheduleEnabled ||
        cooldownEnabled || dailyReductionPlan != null || !allowOrdinaryExtension
        || dailyLaunchLimitEnabled

data class InstalledApp(
    val label: String,
    val packageName: String,
    val isSystemApp: Boolean,
)

data class AppGroup(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val sessionPlanningEnabled: Boolean = false,
    val preOpenWaitEnabled: Boolean = false,
    val preOpenWaitSeconds: Long = 0L,
    val preOpenWaitEscalationEnabled: Boolean = false,
    val preOpenWaitStepSeconds: Long = 5L,
    val preOpenWaitMaxSeconds: Long = 60L,
    val preOpenSkipAllowed: Boolean = true,
    val dailyEnabled: Boolean = true,
    val dailyLimitSeconds: Long = 60L * 60L,
    val perLaunchEnabled: Boolean = false,
    val perLaunchLimitSeconds: Long = 30L * 60L,
    val scheduleEnabled: Boolean = false,
    val scheduleMode: ScheduleMode = ScheduleMode.BLOCK_DURING,
    val scheduleWindows: List<ScheduleWindow> = emptyList(),
    val cooldownEnabled: Boolean = false,
    val cooldownSeconds: Long = 5L * 60L,
    val packageNames: Set<String> = emptySet(),
    val version: Long = 0L,
) {
    val preOpenGateEnabled: Boolean get() = sessionPlanningEnabled || preOpenWaitEnabled
}

data class GlobalSettings(
    val childLockEnabled: Boolean = false,
    val exitWarningEnabled: Boolean = true,
    val sessionReplan: com.liuml.apptimelimiter.core.SessionReplanPolicy.Setting =
        com.liuml.apptimelimiter.core.SessionReplanPolicy.Setting(),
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
    val protectionMode: ProtectionMode = ProtectionMode.XPOSED,
    val protectionModeGeneration: Long = 1L,
    val nonRootCompatibilityMode: NonRootCompatibilityMode =
        NonRootCompatibilityMode.STANDARD,
    val extensionEnabled: Boolean = true,
    val extensionSeconds: Long = 5 * 60L,
    /** Global daily limit shared by all controlled apps. Retains legacy storage name. */
    val extensionDailyLimit: Int = 10,
    val extensionSessionLimit: Int = 3,
    val extensionFreeDailyLimit: Int = 3,
    val diagnosticsEnabled: Boolean = true,
    val launcherIconHidden: Boolean = false,
    val usageStatsEnabled: Boolean = true,
    val limitEnforcementMode: LimitEnforcementMode = LimitEnforcementMode.FORCE_EXIT,
    /** Device-local; never exported to rules or portable backups. */
    val xposedRootEnhancementEnabled: Boolean = false,
    /** Device-local; only applies while [protectionMode] is [ProtectionMode.ACCESSIBILITY]. */
    val accessibilityForceStopEnhancement: ForceStopEnhancement = ForceStopEnhancement.NONE,
    val pomodoroConfig: com.liuml.apptimelimiter.core.PomodoroConfig =
        com.liuml.apptimelimiter.core.PomodoroConfig(),
)
