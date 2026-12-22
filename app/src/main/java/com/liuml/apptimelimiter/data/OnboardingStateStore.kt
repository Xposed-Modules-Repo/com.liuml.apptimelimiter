package com.liuml.apptimelimiter.data

import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy

import com.liuml.apptimelimiter.core.DailyReductionPolicy
import com.liuml.apptimelimiter.core.OnboardingPhase
import com.liuml.apptimelimiter.core.OnboardingEntryMode
import com.liuml.apptimelimiter.core.OnboardingStatus
import com.liuml.apptimelimiter.core.OnboardingStep
import org.json.JSONArray
import org.json.JSONObject

data class OnboardingGlobalDraft(
    val extensionEnabled: Boolean,
    val extensionSeconds: Long,
    val extensionDailyLimit: Int,
    val extensionSessionLimit: Int,
    val exitWarningEnabled: Boolean,
    val fullScreenExitWarningEnabled: Boolean,
    val exitWarningVibrationEnabled: Boolean,
    val usageMilestoneReminderEnabled: Boolean,
    val limitEnforcementMode: LimitEnforcementMode,
) {
    internal fun applyTo(settings: GlobalSettings, mode: ProtectionMode) = settings.copy(
        protectionMode = mode,
        extensionEnabled = extensionEnabled,
        extensionSeconds = extensionSeconds.coerceIn(RuleRepository.MIN_EXTENSION_SECONDS, RuleRepository.MAX_EXTENSION_SECONDS),
        extensionDailyLimit = ExtensionQuotaPolicy.normalizeDailyLimit(extensionDailyLimit),
        extensionSessionLimit = ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
        exitWarningEnabled = exitWarningEnabled,
        fullScreenExitWarningEnabled = fullScreenExitWarningEnabled,
        exitWarningVibrationEnabled = exitWarningVibrationEnabled,
        usageMilestoneReminderEnabled = usageMilestoneReminderEnabled,
        limitEnforcementMode = limitEnforcementMode,
    )

    companion object {
        fun from(settings: GlobalSettings) = OnboardingGlobalDraft(
            extensionEnabled = settings.extensionEnabled,
            extensionSeconds = settings.extensionSeconds,
            extensionDailyLimit = settings.extensionDailyLimit,
            extensionSessionLimit = settings.extensionSessionLimit,
            exitWarningEnabled = settings.exitWarningEnabled,
            fullScreenExitWarningEnabled = settings.fullScreenExitWarningEnabled,
            exitWarningVibrationEnabled = settings.exitWarningVibrationEnabled,
            usageMilestoneReminderEnabled = settings.usageMilestoneReminderEnabled,
            limitEnforcementMode = settings.limitEnforcementMode,
        )
    }
}

data class OnboardingState(
    val schemaVersion: Int = ONBOARDING_SCHEMA_VERSION,
    val status: OnboardingStatus = OnboardingStatus.IN_PROGRESS,
    val step: OnboardingStep = OnboardingStep.WELCOME,
    val selectedMode: ProtectionMode? = null,
    val targetPackageName: String? = null,
    val ruleDraft: AppRule? = null,
    val globalDraft: OnboardingGlobalDraft? = null,
    val completedPhases: Set<OnboardingPhase> = emptySet(),
    val recentErrorSummary: String? = null,
    val compatibilityBranch: Boolean = false,
    val globalDraftConfirmed: Boolean = false,
    val entryMode: OnboardingEntryMode? = null,
    val sessionGeneration: Long = 0L,
    val baselineRuleVersion: Long? = null,
    val baselineModeGeneration: Long? = null,
    val baselineGlobal: OnboardingGlobalDraft? = null,
    val saveOperation: String? = null,
)

internal const val ONBOARDING_SCHEMA_VERSION = 2

/** Actual JSON/persistence transaction used by the repository, injectable without Android. */
internal class OnboardingStateStore(
    private val readRaw: () -> String?,
    private val writeRaw: (String) -> Boolean,
    private val hadPriorRules: () -> Boolean,
    private val storageIdentity: Any,
) {
    fun loadOrStart(): OnboardingState = synchronized(LOCK) {
        readState()?.let { return@synchronized it }
        val initial = OnboardingState(compatibilityBranch = hadPriorRules())
        if (write(initial)) initial else repair("onboarding_state_initialization_failed")
    }

    fun load(): OnboardingState? = synchronized(LOCK) { readState() }

    fun save(state: OnboardingState): Boolean = synchronized(LOCK) {
        val current = readState()
        if (current?.sessionGeneration == INVALID_SESSION || state.sessionGeneration == INVALID_SESSION) return@synchronized false
        if (current != null && current.sessionGeneration != state.sessionGeneration) return@synchronized false
        // A late autosave cannot erase the operation prepared on step seven.
        if (current?.step == OnboardingStep.VERIFY && current.saveOperation != null &&
            state.step != OnboardingStep.MODE && current.targetPackageName == state.targetPackageName &&
            state.saveOperation == null) return@synchronized false
        if (current?.status == OnboardingStatus.COMPLETED && state.status != OnboardingStatus.COMPLETED) return@synchronized true
        write(state.copy(schemaVersion = SCHEMA_VERSION, recentErrorSummary = state.recentErrorSummary?.take(MAX_ERROR_LENGTH)))
    }

    fun markCompleted(state: OnboardingState): Boolean = save(state.copy(
        status = OnboardingStatus.COMPLETED, step = OnboardingStep.VERIFY, recentErrorSummary = null,
    ))

    fun reopen(): OnboardingState? = synchronized(LOCK) {
        val current = readState() ?: loadOrStart()
        if (current.sessionGeneration == INVALID_SESSION || current.sessionGeneration == Long.MAX_VALUE) return@synchronized null
        val reopened = current.copy(
            schemaVersion = SCHEMA_VERSION, status = OnboardingStatus.IN_PROGRESS, step = OnboardingStep.WELCOME,
            recentErrorSummary = null, targetPackageName = null, ruleDraft = null, globalDraft = null,
            globalDraftConfirmed = false, completedPhases = emptySet(), entryMode = null, selectedMode = null,
            sessionGeneration = current.sessionGeneration + 1L,
            baselineRuleVersion = null, baselineModeGeneration = null, baselineGlobal = null, saveOperation = null,
        )
        reopened.takeIf(::write)
    }

    private fun repair(reason: String) = OnboardingState(
        status = OnboardingStatus.NEEDS_REPAIR, recentErrorSummary = reason, sessionGeneration = INVALID_SESSION,
    )

    private fun readState(): OnboardingState? {
        // A failed SharedPreferences commit may have changed its memory cache. Keep the last
        // confirmed image until a successful retry; never mistake that cache for durable success.
        val raw = try {
            if (unconfirmed.containsKey(storageIdentity)) unconfirmed[storageIdentity] else readRaw()
        } catch (_: Exception) { return repair("onboarding_state_read_failed") }
        if (raw == null) return null
        return try {
            val json = JSONObject(raw)
            if (json.optInt("schemaVersion", 1) !in 1..SCHEMA_VERSION) repair("unsupported_onboarding_schema")
            else decode(json)
        } catch (_: Exception) { repair("onboarding_state_corrupt") }
    }

    private fun write(state: OnboardingState): Boolean {
        val previous = try {
            if (unconfirmed.containsKey(storageIdentity)) unconfirmed[storageIdentity] else readRaw()
        } catch (_: Exception) { return false }
        val success = runCatching { writeRaw(encode(state).toString()) }.getOrDefault(false)
        if (success) unconfirmed.remove(storageIdentity) else unconfirmed[storageIdentity] = previous
        return success
    }

    private fun encode(state: OnboardingState): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("sessionGeneration", state.sessionGeneration)
        put("status", state.status.name)
        put("step", state.step.name)
        put("selectedMode", state.selectedMode?.name)
        put("targetPackageName", state.targetPackageName)
        put("ruleDraft", state.ruleDraft?.let(::encodeRule))
        put("globalDraft", state.globalDraft?.let(::encodeGlobal))
        put("completedPhases", JSONArray(state.completedPhases.map(OnboardingPhase::name)))
        put("recentErrorSummary", state.recentErrorSummary?.take(MAX_ERROR_LENGTH))
        put("compatibilityBranch", state.compatibilityBranch)
        put("globalDraftConfirmed", state.globalDraftConfirmed)
        put("entryMode", state.entryMode?.name)
        put("baselineRuleVersion", state.baselineRuleVersion)
        put("baselineModeGeneration", state.baselineModeGeneration)
        put("baselineGlobal", state.baselineGlobal?.let(::encodeGlobal))
        put("saveOperation", state.saveOperation)
    }

    private fun decode(json: JSONObject): OnboardingState {
        val version = json.optInt("schemaVersion", 1)
        require(version in 1..SCHEMA_VERSION) { "unsupported_onboarding_schema" }
        return OnboardingState(
            schemaVersion = SCHEMA_VERSION,
            sessionGeneration = json.optLong("sessionGeneration", 0L).also { require(it >= 0L) },
            baselineRuleVersion = json.optLong("baselineRuleVersion", -1L).takeIf { it >= 0L },
            baselineModeGeneration = json.optLong("baselineModeGeneration", -1L).takeIf { it >= 0L },
            baselineGlobal = json.optJSONObject("baselineGlobal")?.let(::decodeGlobal),
            saveOperation = json.optString("saveOperation").takeIf { it.matches(Regex("[a-f0-9-]{36}")) },
            status = enumValue(json.optString("status"), OnboardingStatus.IN_PROGRESS),
            step = enumValue(json.optString("step"), OnboardingStep.WELCOME),
            selectedMode = json.optString("selectedMode").takeIf(String::isNotBlank)
                ?.let { runCatching { ProtectionMode.valueOf(it) }.getOrNull() },
            targetPackageName = json.optString("targetPackageName").takeIf { !json.isNull("targetPackageName") && it.isNotBlank() },
            ruleDraft = json.optJSONObject("ruleDraft")?.let(::decodeRule),
            globalDraft = json.optJSONObject("globalDraft")?.let(::decodeGlobal),
            completedPhases = json.optJSONArray("completedPhases")?.let { values ->
                (0 until values.length()).mapNotNull { index ->
                    runCatching { OnboardingPhase.valueOf(values.getString(index)) }.getOrNull()
                }.toSet()
            }.orEmpty(),
            recentErrorSummary = json.optString("recentErrorSummary")
                .takeIf { !json.isNull("recentErrorSummary") && it.isNotBlank() }?.take(MAX_ERROR_LENGTH),
            compatibilityBranch = json.optBoolean("compatibilityBranch", false),
            globalDraftConfirmed = json.optBoolean("globalDraftConfirmed", false),
            entryMode = json.optString("entryMode").takeIf(String::isNotBlank)
                ?.let { runCatching { OnboardingEntryMode.valueOf(it) }.getOrNull() },
        )
    }

    private fun encodeRule(rule: AppRule): JSONObject = JSONObject().apply {
        put("packageName", rule.packageName)
        put("enabled", rule.enabled)
        put("sessionPlanningEnabled", rule.sessionPlanningEnabled)
        put("preOpenWaitEnabled", rule.preOpenWaitEnabled)
        put("preOpenWaitSeconds", rule.preOpenWaitSeconds)
        put("preOpenWaitEscalationEnabled", rule.preOpenWaitEscalationEnabled)
        put("preOpenWaitStepSeconds", rule.preOpenWaitStepSeconds)
        put("preOpenWaitMaxSeconds", rule.preOpenWaitMaxSeconds)
        put("preOpenSkipAllowed", rule.preOpenSkipAllowed)
        put("dailyEnabled", rule.dailyEnabled)
        put("dailyLimitSeconds", rule.dailyLimitSeconds)
        put("perLaunchEnabled", rule.perLaunchEnabled)
        put("perLaunchLimitSeconds", rule.perLaunchLimitSeconds)
        put("scheduleEnabled", rule.scheduleEnabled)
        put("scheduleMode", rule.scheduleMode.name)
        put("scheduleWindows", ScheduleCodec.encode(rule.scheduleWindows))
        put("cooldownEnabled", rule.cooldownEnabled)
        put("cooldownSeconds", rule.cooldownSeconds)
        put("dailyReductionPlan", DailyReductionPolicy.encode(rule.dailyReductionPlan))
        put("allowOrdinaryExtension", rule.allowOrdinaryExtension)
        put("dailyLaunchLimitEnabled", rule.dailyLaunchLimitEnabled)
        put("dailyLaunchLimit", rule.dailyLaunchLimit)
    }

    private fun decodeRule(json: JSONObject): AppRule = AppRule(
        packageName = json.optString("packageName"),
        enabled = json.optBoolean("enabled"),
        sessionPlanningEnabled = json.optBoolean("sessionPlanningEnabled"),
        preOpenWaitEnabled = json.optBoolean("preOpenWaitEnabled"),
        preOpenWaitSeconds = json.optLong("preOpenWaitSeconds", 0L),
        preOpenWaitEscalationEnabled = json.optBoolean("preOpenWaitEscalationEnabled"),
        preOpenWaitStepSeconds = json.optLong("preOpenWaitStepSeconds", 5L),
        preOpenWaitMaxSeconds = json.optLong("preOpenWaitMaxSeconds", 60L),
        preOpenSkipAllowed = json.optBoolean("preOpenSkipAllowed", true),
        dailyEnabled = json.optBoolean("dailyEnabled"),
        dailyLimitSeconds = json.optLong("dailyLimitSeconds", AppRule("").dailyLimitSeconds),
        perLaunchEnabled = json.optBoolean("perLaunchEnabled"),
        perLaunchLimitSeconds = json.optLong("perLaunchLimitSeconds", AppRule("").dailyLimitSeconds),
        scheduleEnabled = json.optBoolean("scheduleEnabled"),
        scheduleMode = enumValue(json.optString("scheduleMode"), ScheduleMode.BLOCK_DURING),
        scheduleWindows = ScheduleCodec.decode(json.optString("scheduleWindows")),
        cooldownEnabled = json.optBoolean("cooldownEnabled"),
        cooldownSeconds = json.optLong("cooldownSeconds", 5 * 60L),
        dailyReductionPlan = DailyReductionPolicy.decode(json.optString("dailyReductionPlan")),
        allowOrdinaryExtension = json.optBoolean("allowOrdinaryExtension", true),
        dailyLaunchLimitEnabled = json.optBoolean("dailyLaunchLimitEnabled"),
        dailyLaunchLimit = json.optInt("dailyLaunchLimit", 5),
    )

    private fun encodeGlobal(value: OnboardingGlobalDraft): JSONObject = JSONObject().apply {
        put("extensionEnabled", value.extensionEnabled)
        put("extensionSeconds", value.extensionSeconds.coerceIn(RuleRepository.MIN_EXTENSION_SECONDS, RuleRepository.MAX_EXTENSION_SECONDS))
        put("extensionDailyLimit", ExtensionQuotaPolicy.normalizeDailyLimit(value.extensionDailyLimit))
        put("extensionSessionLimit", ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT)
        put("exitWarningEnabled", value.exitWarningEnabled)
        put("fullScreenExitWarningEnabled", value.fullScreenExitWarningEnabled)
        put("exitWarningVibrationEnabled", value.exitWarningVibrationEnabled)
        put("usageMilestoneReminderEnabled", value.usageMilestoneReminderEnabled)
        put("limitEnforcementMode", value.limitEnforcementMode.name)
    }

    private fun decodeGlobal(json: JSONObject): OnboardingGlobalDraft = OnboardingGlobalDraft(
        extensionEnabled = json.optBoolean("extensionEnabled", true),
        extensionSeconds = json.optLong("extensionSeconds", RuleRepository.DEFAULT_EXTENSION_SECONDS)
            .coerceIn(RuleRepository.MIN_EXTENSION_SECONDS, RuleRepository.MAX_EXTENSION_SECONDS),
        extensionDailyLimit = ExtensionQuotaPolicy.normalizeDailyLimit(
            json.optLong("extensionDailyLimit", ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT.toLong()),
        ),
        extensionSessionLimit = ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
        exitWarningEnabled = json.optBoolean("exitWarningEnabled", true),
        fullScreenExitWarningEnabled = json.optBoolean("fullScreenExitWarningEnabled"),
        exitWarningVibrationEnabled = json.optBoolean("exitWarningVibrationEnabled"),
        usageMilestoneReminderEnabled = json.optBoolean("usageMilestoneReminderEnabled"),
        limitEnforcementMode = enumValue(
            json.optString("limitEnforcementMode"),
            LimitEnforcementMode.FORCE_EXIT,
        ),
    )

    private inline fun <reified T : Enum<T>> enumValue(value: String, fallback: T): T =
        runCatching { enumValueOf<T>(value) }.getOrDefault(fallback)

    private companion object {
        const val SCHEMA_VERSION = ONBOARDING_SCHEMA_VERSION
        const val MAX_ERROR_LENGTH = 240
        const val INVALID_SESSION = -1L
        val LOCK = Any()
        val unconfirmed = java.util.WeakHashMap<Any, String?>()
    }
}
