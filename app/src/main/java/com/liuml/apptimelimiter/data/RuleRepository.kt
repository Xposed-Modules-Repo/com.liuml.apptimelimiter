package com.liuml.apptimelimiter.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.backup.PortableBackupPolicy
import com.liuml.apptimelimiter.backup.pomodoroConfigOrNull
import com.liuml.apptimelimiter.backup.PortableBackupDiffPolicy
import com.liuml.apptimelimiter.backup.PortableBackupV1
import com.liuml.apptimelimiter.backup.PortableBackupValidationResult
import com.liuml.apptimelimiter.backup.PortableGlobalSettings
import com.liuml.apptimelimiter.backup.PortableImportPolicy
import com.liuml.apptimelimiter.core.SharedCooldownClaim
import com.liuml.apptimelimiter.core.SharedCooldownPolicy
import com.liuml.apptimelimiter.core.SharedCooldownRecord
import com.liuml.apptimelimiter.core.CooldownClock
import com.liuml.apptimelimiter.core.SharedExtensionHandoffPolicy
import com.liuml.apptimelimiter.core.SharedExtensionIdentity
import com.liuml.apptimelimiter.core.SharedExtensionPageProof
import com.liuml.apptimelimiter.core.SharedExtensionRejected
import com.liuml.apptimelimiter.core.SharedExtensionSettlement
import com.liuml.apptimelimiter.core.SharedGroupSessionAction
import com.liuml.apptimelimiter.core.SharedGroupSessionPolicy
import com.liuml.apptimelimiter.core.SharedGroupSessionRecord
import com.liuml.apptimelimiter.core.SharedGroupSessionUpdate
import com.liuml.apptimelimiter.core.CooldownPolicy
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.core.ExtensionQuotaDecision
import com.liuml.apptimelimiter.core.ExtensionQuotaState
import com.liuml.apptimelimiter.core.ExtensionOpportunity
import com.liuml.apptimelimiter.core.LimitEnforcementPolicy
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.core.MirrorFieldPolicy
import com.liuml.apptimelimiter.core.MonotonicVersionPolicy
import com.liuml.apptimelimiter.core.RuleRuntimeIdentity
import com.liuml.apptimelimiter.core.SessionReplanPolicy
import com.liuml.apptimelimiter.core.PackageNamePolicy
import com.liuml.apptimelimiter.core.PersonalRuleDisableRequest
import com.liuml.apptimelimiter.core.PomodoroConfig
import com.liuml.apptimelimiter.core.ProtectionModePolicy
import com.liuml.apptimelimiter.core.TimeQuotePolicy
import com.liuml.apptimelimiter.core.ThemeColorPolicy
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.statistics.UsageStatsRepository
import com.liuml.apptimelimiter.core.GroupMembershipPolicy
import java.io.File
import java.util.UUID
import android.os.SystemClock
import com.liuml.apptimelimiter.core.DailyReductionPolicy
import com.liuml.apptimelimiter.core.DailyReductionPlan
import com.liuml.apptimelimiter.core.ReductionPause
import java.time.LocalDate

class RuleRepository(context: Context) {
    private val appContext = context.applicationContext
    private val devicePreferences = appContext.getSharedPreferences(
        DEVICE_SETTINGS_PREFS_NAME,
        Context.MODE_PRIVATE,
    )
    private val sharedPrefs by lazy(::openSharedPreferences)
    private val primaryPrefs = appContext.getSharedPreferences(
        PRIMARY_PREFS_NAME,
        Context.MODE_PRIVATE,
    )
    // Modern writes only to rules_manager. The LSPosed file is a projection.
    private val prefs = primaryPrefs

    @SuppressLint("WorldReadableFiles")
    private fun openSharedPreferences(): SharedPreferences = try {
        // LSPosed API 93+ redirects this to its protected cross-process preference area.
        // Hooked apps can then read rules with XSharedPreferences even if this app is stopped.
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
    } catch (_: SecurityException) {
        // Keeps the UI usable on unsupported frameworks; the ContentProvider remains available.
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Background startup only. No legacy preferences are consulted to create a fresh authority. */
    internal fun initializeModernStorage() = synchronized(STORAGE_LIFECYCLE_LOCK) {
        if (!primaryPrefs.getBoolean(KEY_PRIMARY_STORAGE_INITIALIZED, false)) {
            check(primaryPrefs.edit()
                .putBoolean(KEY_PRIMARY_STORAGE_INITIALIZED, true)
                .putBoolean(KEY_SHARED_STORAGE_INITIALIZED, true)
                .putLong(KEY_RULESET_GENERATION, MonotonicVersionPolicy.next(
                    primaryPrefs.getLong(KEY_RULESET_GENERATION, 0L), System.currentTimeMillis(),
                ))
                .commit()) { "authority_storage_initialization_failed" }
        }
    }

    fun getRule(packageName: String): AppRule = synchronized(STORAGE_LIFECYCLE_LOCK) { getRuleLocked(packageName) }

    internal fun readOnboardingRule(packageName: String): Pair<AppRule, AppGroup?> =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            getRuleLocked(packageName, reconcileCalendar = false) to groupForPackage(packageName)
        }

    private fun getRuleLocked(
        packageName: String, reconcileCalendar: Boolean = true, today: LocalDate = LocalDate.now(),
    ): AppRule {
        if (!PackageNamePolicy.isValid(packageName)) return AppRule(packageName = packageName)
        val prefix = prefix(packageName)
        val legacyEnabled = prefs.getBoolean("${prefix}enabled", false)
        val legacyLimitSeconds = prefs.getLong("${prefix}limit_seconds", DEFAULT_LIMIT_SECONDS)
            .coerceIn(MIN_LIMIT_SECONDS, MAX_LIMIT_SECONDS)
        val legacyMode = prefs.getString("${prefix}mode", RuleMode.DAILY.name)
            ?.let { runCatching { RuleMode.valueOf(it) }.getOrNull() }
            ?: RuleMode.DAILY
        val hasDualThresholdRule = prefs.contains("${prefix}daily_enabled") ||
            prefs.contains("${prefix}per_launch_enabled")
        val dailyEnabled = if (hasDualThresholdRule) {
            prefs.getBoolean("${prefix}daily_enabled", false)
        } else {
            legacyEnabled && legacyMode == RuleMode.DAILY
        }
        val perLaunchEnabled = if (hasDualThresholdRule) {
            prefs.getBoolean("${prefix}per_launch_enabled", false)
        } else {
            legacyEnabled && legacyMode == RuleMode.PER_LAUNCH
        }
        val scheduleWindows = ScheduleCodec.decode(
            prefs.getString("${prefix}schedule_windows", null),
        )
        val scheduleEnabled = prefs.getBoolean("${prefix}schedule_enabled", false) &&
            scheduleWindows.isNotEmpty()
        val cooldownEnabled = prefs.getBoolean("${prefix}cooldown_enabled", false) &&
            CooldownPolicy.canEnable(dailyEnabled, perLaunchEnabled)
        val sessionPlanningEnabled = prefs.getBoolean("${prefix}session_planning_enabled", false)
        val preOpenWaitEnabled = prefs.getBoolean("${prefix}pre_open_wait_enabled", false)
        val rule = AppRule(
            packageName = packageName,
            enabled = legacyEnabled && RuleActivationPolicy.shouldEnablePersonalRule(
                dailyEnabled = dailyEnabled,
                perLaunchEnabled = perLaunchEnabled,
                scheduleEnabled = scheduleEnabled,
                sessionPlanningEnabled = sessionPlanningEnabled,
                preOpenWaitEnabled = preOpenWaitEnabled,
                dailyLaunchLimitEnabled = prefs.getBoolean("${prefix}daily_launch_limit_enabled", false),
            ),
            sessionPlanningEnabled = sessionPlanningEnabled,
            preOpenWaitEnabled = preOpenWaitEnabled,
            preOpenWaitSeconds = prefs.getLong("${prefix}pre_open_wait_seconds", 0L).coerceIn(0L, 300L),
            preOpenWaitEscalationEnabled = prefs.getBoolean("${prefix}pre_open_wait_escalation_enabled", false),
            preOpenWaitStepSeconds = prefs.getLong("${prefix}pre_open_wait_step_seconds", 5L).coerceIn(0L, 300L),
            preOpenWaitMaxSeconds = prefs.getLong("${prefix}pre_open_wait_max_seconds", 60L).coerceIn(0L, 300L),
            preOpenSkipAllowed = prefs.getBoolean("${prefix}pre_open_skip_allowed", true),
            dailyEnabled = dailyEnabled,
            dailyLimitSeconds = prefs.getLong(
                "${prefix}daily_limit_seconds",
                legacyLimitSeconds,
            ).coerceIn(MIN_LIMIT_SECONDS, MAX_LIMIT_SECONDS),
            perLaunchEnabled = perLaunchEnabled,
            perLaunchLimitSeconds = prefs.getLong(
                "${prefix}per_launch_limit_seconds",
                legacyLimitSeconds,
            ).coerceIn(MIN_LIMIT_SECONDS, MAX_LIMIT_SECONDS),
            scheduleEnabled = scheduleEnabled,
            scheduleMode = prefs.getString(
                "${prefix}schedule_mode",
                ScheduleMode.BLOCK_DURING.name,
            )?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                ?: ScheduleMode.BLOCK_DURING,
            scheduleWindows = scheduleWindows,
            cooldownEnabled = cooldownEnabled,
            cooldownSeconds = prefs.getLong(
                "${prefix}cooldown_seconds",
                DEFAULT_COOLDOWN_SECONDS,
            ).coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS),
            version = prefs.getLong("${prefix}version", 0L),
            dailyReductionPlan = reductionPlan(packageName, dailyEnabled, groupForPackage(packageName) != null, today, reconcileCalendar),
            allowOrdinaryExtension = prefs.getBoolean("${prefix}allow_ordinary_extension", true),
            dailyLaunchLimitEnabled = prefs.getBoolean("${prefix}daily_launch_limit_enabled", false),
            dailyLaunchLimit = prefs.getInt("${prefix}daily_launch_limit", 5).coerceIn(1, 50),
        )
        return rule.copy(
            runtimeRevision = prefs.getLong("${prefix}${RuleContract.KEY_RUNTIME_REVISION}", 0L)
                .takeIf { it != 0L }
                ?: RuleRuntimeIdentity.personalRevision(rule),
        )
    }

    fun save(rule: AppRule): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        saveLocked(rule)
    }

    internal enum class PersonalDisableResult { APPLIED, STALE, CANCELLED, FAILED }

    // The displayed rule version binds the tap to the row. Membership changes retain a
    // version even after leaving a group, and a restored storage image has its own generation.
    internal fun personalDisableTarget(packageName: String, displayedVersion: Long) =
        PersonalRuleDisableRequest.Target(
            packageName, displayedVersion,
            prefs.getLong("$KEY_PACKAGE_GROUP_VERSION_PREFIX$packageName", 0L),
            rulesetGeneration(),
        )

    internal fun disablePersonalRule(
        request: PersonalRuleDisableRequest,
        privateLockEnabled: () -> Boolean,
    ): PersonalDisableResult = synchronized(STORAGE_LIFECYCLE_LOCK) {
        val packageName = request.target.packageName
        val current = getRuleLocked(packageName, reconcileCalendar = false)
        val grouped = prefs.getString("$KEY_PACKAGE_GROUP_PREFIX$packageName", null) != null
        if (!request.target.matches(personalDisableTarget(packageName, current.version), current.enabled, grouped)) {
            return@synchronized PersonalDisableResult.STALE
        }
        var allowed = false
        val written = saveLocked(current.copy(enabled = false), beforeCommit = {
            val lockRequiredNow = prefs.getBoolean(KEY_CHILD_LOCK_ENABLED, false) || privateLockEnabled()
            allowed = request.claimWrite(lockRequiredNow)
            allowed
        })
        when {
            written && allowed -> PersonalDisableResult.APPLIED
            !allowed -> PersonalDisableResult.CANCELLED
            else -> PersonalDisableResult.FAILED
        }
    }

    private fun validPersonalRule(rule: AppRule): Boolean =
        PackageNamePolicy.isValid(rule.packageName) && rule.packageName != appContext.packageName &&
            (rule.dailyReductionPlan?.let(DailyReductionPolicy::valid) != false)

    private fun normalizedRule(rule: AppRule, grouped: Boolean, today: LocalDate): AppRule =
        RuleConfiguration.normalize(rule,
            DailyReductionPolicy.decode(prefs.getString("${prefix(rule.packageName)}daily_reduction", null)),
            grouped, today)

    private fun saveLocked(rule: AppRule, beforeCommit: () -> Boolean = { true }): Boolean {
        if (!validPersonalRule(rule)) return false
        val grouped = groupForPackage(rule.packageName) != null
        val today = LocalDate.now()
        val prepared = normalizedRule(rule, grouped, today)
        val hasPersonalConfiguration = prepared.preOpenGateEnabled || prepared.dailyLaunchLimitEnabled ||
            prepared.dailyEnabled || prepared.perLaunchEnabled || prepared.scheduleEnabled || prepared.cooldownEnabled
        if (hasPersonalConfiguration && grouped) return false
        val existing = getRuleLocked(rule.packageName, reconcileCalendar = false, today = today)
        val packages = prefs.getStringSet(KEY_PACKAGES, emptySet()).orEmpty()
        if (rule.packageName in packages && RuleConfiguration.matches(prepared, existing)) return true
        val editor = prefs.edit()
        stagePersonalRule(editor, prepared, existing.version)
        if (!beforeCommit() || !editor.commit()) return false
        grantRuleAccess(rule.packageName)
        retryMirrorSync()
        com.liuml.apptimelimiter.ipc.XposedRootSchedule.refresh(appContext)
        return true
    }

    private fun stagePersonalRule(editor: SharedPreferences.Editor, prepared: AppRule, previousVersion: Long): Long {
        val version = MonotonicVersionPolicy.next(previousVersion, System.currentTimeMillis())
        val packages = prefs.getStringSet(KEY_PACKAGES, emptySet()).orEmpty() + prepared.packageName
        editor.putStringSet(KEY_PACKAGES, packages)
        writeRule(editor, prepared, version)
        editor.putLong("${prefix(prepared.packageName)}${RuleContract.KEY_RUNTIME_REVISION}",
            RuleRuntimeIdentity.personalRevision(prepared))
        return version
    }

    /** Commits the rule, wizard-owned global fields and resume receipt to one authority image. */
    internal fun saveOnboardingRule(
        draft: AppRule, baselineVersion: Long?, expectedModeGeneration: Long?, mode: ProtectionMode,
        globalDraft: OnboardingGlobalDraft?, operation: String, baselineGlobal: OnboardingGlobalDraft? = null,
    ): OnboardingSaveResult = synchronized(STORAGE_LIFECYCLE_LOCK) {
        if (!validPersonalRule(draft) || operation.isBlank() ||
            (draft.scheduleEnabled && (draft.scheduleWindows.isEmpty() || draft.scheduleWindows.any { !it.isValid() })))
            return@synchronized OnboardingSaveResult.INVALID_RULE
        if (groupForPackage(draft.packageName) != null) return@synchronized OnboardingSaveResult.GROUP_CONFLICT
        val currentSettings = getGlobalSettings()
        val today = LocalDate.now()
        val existing = getRuleLocked(draft.packageName, reconcileCalendar = false, today = today)
        val prepared = normalizedRule(draft, false, today)
        if (!prepared.enabled) return@synchronized OnboardingSaveResult.INVALID_RULE
        val same = RuleConfiguration.matches(prepared, existing)
        val receipt = prefs.getString(KEY_ONBOARDING_SAVE_RECEIPT, null)
        val recoverable = receipt == "$operation|${draft.packageName}|${existing.version}"
        val desired = globalDraft?.applyTo(currentSettings, mode) ?: currentSettings.copy(protectionMode = mode)
        if (!recoverable && !(same && desired == currentSettings) && (baselineVersion != existing.version ||
                expectedModeGeneration != currentSettings.protectionModeGeneration)) {
            return@synchronized if (baselineVersion != existing.version) OnboardingSaveResult.RULE_CONFLICT
                else OnboardingSaveResult.MODE_CONFLICT
        }
        // Existing configured installs change mode through the normal Settings path.
        if (currentSettings.protectionMode != mode &&
            (recoverable || prefs.contains(KEY_ONBOARDING_SAVE_RECEIPT) ||
                knownPackages().any { pkg -> RuleActivationPolicy.hasEffectiveRule(
                    getRuleLocked(pkg, reconcileCalendar = false, today = today), groupForPackage(pkg)) }))
            return@synchronized OnboardingSaveResult.MODE_CONFLICT
        if (!recoverable && globalDraft != null && desired != currentSettings &&
            OnboardingGlobalDraft.from(currentSettings) != baselineGlobal) return@synchronized OnboardingSaveResult.SETTINGS_CONFLICT
        if (!recoverable && (currentSettings.childLockEnabled ||
                com.liuml.apptimelimiter.security.ChildLockRepository(appContext).isEnabled())) {
            return@synchronized OnboardingSaveResult.CONTROL_LOCKED
        }
        if (recoverable) return@synchronized if (same && desired == currentSettings)
            OnboardingSaveResult.SAVED else OnboardingSaveResult.RULE_CONFLICT

        val previous = prefs.all
        val editor = prefs.edit()
        val version = if (same) existing.version else stagePersonalRule(editor, prepared, existing.version)
        if (desired != currentSettings) stageGlobalSettings(editor, desired)
        editor.putString(KEY_ONBOARDING_SAVE_RECEIPT, "$operation|${draft.packageName}|$version")
        if (!editor.commit()) {
            // A failed SharedPreferences commit can still change the process cache.
            // Restore the last authority image before returning a write failure.
            if (prefs.all != previous) prefs.edit().clear().also { copyPreferences(previous, it) }.commit()
            return@synchronized OnboardingSaveResult.STORAGE_FAILED
        }
        val read = getRuleLocked(draft.packageName, reconcileCalendar = false, today = today)
        val actualGlobal = getGlobalSettings()
        if (read.version != version || !read.enabled || !RuleConfiguration.matches(prepared, read) ||
            actualGlobal.protectionMode != mode ||
            (globalDraft != null && OnboardingGlobalDraft.from(actualGlobal) != OnboardingGlobalDraft.from(desired))) {
            return@synchronized OnboardingSaveResult.READBACK_FAILED
        }
        OnboardingSaveResult.SAVED
    }

    internal fun recoverOnboardingSave(
        draft: AppRule, mode: ProtectionMode, globalDraft: OnboardingGlobalDraft?, operation: String?,
    ): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        if (!onboardingSaveRecorded(operation, draft.packageName) || groupForPackage(draft.packageName) != null)
            return@synchronized false
        val today = LocalDate.now()
        val saved = getRuleLocked(draft.packageName, reconcileCalendar = false, today = today)
        val settings = getGlobalSettings()
        prefs.getString(KEY_ONBOARDING_SAVE_RECEIPT, null) == "$operation|${draft.packageName}|${saved.version}" &&
            saved.enabled && settings.protectionMode == mode &&
            (globalDraft == null || globalDraft.applyTo(settings, mode) == settings) &&
            RuleConfiguration.matches(normalizedRule(draft, false, today), saved)
    }

    internal fun onboardingSaveRecorded(operation: String?, packageName: String): Boolean =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            operation != null && prefs.getString(KEY_ONBOARDING_SAVE_RECEIPT, null)
                ?.startsWith("$operation|$packageName|") == true && PackageNamePolicy.isValid(packageName)
        }

    /** Packages that currently have an executable personal or group rule. */
    fun configuredPackages(): Set<String> = knownPackages()
            .asSequence()
            .filter(PackageNamePolicy::isValid)
            .filterNot { it == appContext.packageName }
            .filter { packageName ->
                RuleActivationPolicy.hasEffectiveRule(
                    rule = getRule(packageName),
                    assignedGroup = groupForPackage(packageName),
                )
            }
            .toSet()

    private fun knownPackages(): Set<String> = prefs.getStringSet(KEY_PACKAGES, emptySet())
        .orEmpty() + getGroups().flatMap(AppGroup::packageNames)

    fun rulesetGeneration(): Long = prefs.getLong(KEY_RULESET_GENERATION, 0L)

    private fun reconcileReduction(plan: DailyReductionPlan, daily: Boolean, grouped: Boolean): DailyReductionPlan =
        DailyReductionPolicy.forRule(plan, daily, grouped)

    private fun reductionPlan(pkg: String, daily: Boolean, grouped: Boolean, today: LocalDate, persist: Boolean): DailyReductionPlan? {
        val key = "${prefix(pkg)}daily_reduction"
        val saved = DailyReductionPolicy.decode(prefs.getString(key, null)) ?: return null
        val current = DailyReductionPolicy.forRule(saved, daily, grouped, today)
        if (persist && saved != current) {
            // The checkpoint and elapsed days are encoded together. A failed write must not
            // make the unrelated parts of the rule unreadable.
            val committed = prefs.edit().putString(key, DailyReductionPolicy.encode(current)).commit()
            if (!committed) {
                android.util.Log.e(
                    "RuleRepository",
                    "REDUCTION_BOOKKEEPING_COMMIT_FAILED pkg=$pkg savedDay=${saved.checkpointDay} " +
                        "currentDay=${current.checkpointDay} elapsed=${current.elapsedDays}",
                )
            }
            if (committed) makePreferencesReadable() // Calendar progress does not increment rule version.
        }
        return current
    }

    fun ordinaryExtensionAllowed(pkg: String): Boolean =
        getGlobalSettings().extensionEnabled && (groupForPackage(pkg) != null || getRule(pkg).allowOrdinaryExtension)

    /** Reconcile target-private confirmed progress after an offline period; never accept new parameters. */
    fun confirmReductionProgress(pkg: String, encoded: String, version: Long): DailyReductionPlan? =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            val rule = getRule(pkg)
            val current = rule.dailyReductionPlan ?: return@synchronized null
            val reported = DailyReductionPolicy.decode(encoded) ?: return@synchronized current
            if (rule.version != version || reported.checkpointDay > LocalDate.now().toEpochDay()) {
                return@synchronized current
            }
            val merged = DailyReductionPolicy.mergeConfirmedProgress(current, reported)
            if (merged != current) {
                val committed = prefs.edit()
                    .putString("${prefix(pkg)}daily_reduction", DailyReductionPolicy.encode(merged)).commit()
                if (!committed) return@synchronized current
                makePreferencesReadable()
            }
            merged
        }

    /** Persisted independently of usage statistics; clearing statistics cannot re-show a change. */
    fun claimReductionReminder(pkg: String): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        val rule = getRule(pkg)
        val p = rule.dailyReductionPlan ?: return@synchronized false
        if (!rule.dailyEnabled || !rule.enabled || groupForPackage(pkg) != null || !p.notifyChanges)
            return@synchronized false
        val view = DailyReductionPolicy.view(p)
        if (p.elapsedDays < p.intervalDays || view.limitSeconds >= p.startSeconds) return@synchronized false
        val key = "runtime.reduction.reminder.$pkg"
        val previous = prefs.getString(key, null)?.split('|')
        if (previous?.getOrNull(1) == LocalDate.now().toString()) return@synchronized false
        if (previous?.getOrNull(0) == p.id && view.limitSeconds >= (previous.getOrNull(2)?.toLongOrNull() ?: p.startSeconds))
            return@synchronized false
        val identity = "${p.id}|${LocalDate.now()}|${view.limitSeconds}"
        prefs.edit().putString(key, identity).commit()
    }

    /** Shared by the page and Provider; presentation cannot relax the execution gate. */
    fun extensionRequiresCooldown(packageName: String): Boolean {
        val group = groupForPackage(packageName)?.takeIf { it.enabled }
        val rule = getRule(packageName)
        return if (group != null) group.cooldownEnabled else rule.enabled && rule.cooldownEnabled
    }

    fun preOpenExtensionDenied(packageName: String, sessionId: String): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        val settings = getGlobalSettings()
        val mode = settings.protectionModeGeneration
        val group = groupForPackage(packageName)
        val boot = CooldownClock.bootCount(appContext)
        val activeGroup = group?.takeIf {
            it.enabled && it.perLaunchEnabled && settings.protectionMode == ProtectionMode.XPOSED &&
                groupExtensionSessionMatches(it, sessionId, boot)
        }

        // A peer shares a valid departure. Revalidate its source against the current app rule,
        // since a single app revision does not necessarily restart the group's clock.
        fun belongsToCurrentAuthority(key: String): Boolean {
            val source = key.substringBefore('|')
            return activeGroup != null && source in activeGroup.packageNames &&
                groupForPackage(source)?.id == activeGroup.id &&
                key == SharedExtensionDepartures.authorityKey(source, extensionAuthorityIdentity(source))
        }
        if (activeGroup != null && SharedExtensionDepartures.authorityKeys(sessionId, mode)
                .any(::belongsToCurrentAuthority)) return@synchronized true
        val db = com.liuml.apptimelimiter.security.ManagerControlDatabase.get(appContext)
        db.roundExtensionDenied(packageName, group?.id.orEmpty(), sessionId, boot, mode) ||
            (activeGroup != null && db.sharedExtensionDepartureKeys(activeGroup.id, sessionId, boot, mode)
                .any(::belongsToCurrentAuthority))
    }

    /** A verified exit is durable only for the exact authority that admitted the page. */
    internal fun persistSharedExtensionDeparture(page: SharedExtensionIdentity, mode: Long): Boolean =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            val group = groupForPackage(page.packageName) ?: return@synchronized false
            val settings = getGlobalSettings()
            val boot = CooldownClock.bootCount(appContext)
            check(boot >= 0) { "extension_boot_unavailable" }
            if (!group.enabled || !group.perLaunchEnabled || settings.protectionMode != ProtectionMode.XPOSED ||
                settings.protectionModeGeneration != mode ||
                !groupExtensionSessionMatches(group, page.round, boot) ||
                page.authorityIdentity != extensionAuthorityIdentity(page.packageName)) return@synchronized false
            com.liuml.apptimelimiter.security.ManagerControlDatabase.get(appContext)
                .saveSharedExtensionDeparture(group.id, page.round, boot, mode,
                    SharedExtensionDepartures.authorityKey(page.packageName, page.authorityIdentity))
            true
        }

    /** Reads remaining quota without consuming a slot. */
    fun previewExtension(packageName: String, sessionId: String): ExtensionQuotaDecision = synchronized(STORAGE_LIFECYCLE_LOCK) {
        check(prefs !in FAILED_EXTENSION_STORES) { "Extension storage unavailable" }
        val settings = getGlobalSettings()
        if (!ordinaryExtensionAllowed(packageName) || sessionId.isBlank() || preOpenExtensionDenied(packageName, sessionId)) {
            return@synchronized ExtensionQuotaDecision(false, false, ExtensionQuotaState(), 0, 0, 0)
        }
        val identity = groupForPackage(packageName)?.let { "group:${it.id}" } ?: "package:$packageName"
        val global = "runtime.extension.global.daily."
        val session = "runtime.extension.$identity.session."
        ExtensionQuotaPolicy.preview(
            ExtensionQuotaState(
                dayToken = prefs.getString(global + "day", "").orEmpty(),
                dailyUsedCount = prefs.getInt(global + "count", 0),
                sessionId = prefs.getString(session + "id", "").orEmpty(),
                sessionUsedCount = prefs.getInt(session + "count", 0),
            ), java.time.LocalDate.now().toString(), sessionId.take(160), settings.extensionDailyLimit, settings.extensionSessionLimit,
        )
    }

    /** Atomically consumes one ordinary delay for this app or its owning group's active session. */
    fun claimExtension(
        packageName: String,
        dayToken: String,
        sessionId: String = "",
        requestId: String = "",
        opportunityClaim: OpportunityClaim? = null,
    ): com.liuml.apptimelimiter.core.ExtensionQuotaDecision {
        val safeSession = sessionId.take(160)
        if (safeSession.isBlank()) throw IllegalArgumentException("missing_extension_session")
        val globalPrefix = "runtime.extension.global.daily."
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            val group = groupForPackage(packageName)
            val identity = group?.let { "group:${it.id}" } ?: "package:$packageName"
            val settings = getGlobalSettings()
            val activeGroupRound = group?.takeIf { it.perLaunchEnabled }?.let { getGroupPerLaunchSession(it.id).sessionId }
            if (!ordinaryExtensionAllowed(packageName) || preOpenExtensionDenied(packageName, safeSession) ||
                (opportunityClaim == null && activeGroupRound != null && activeGroupRound != safeSession &&
                    preOpenExtensionDenied(packageName, activeGroupRound))) {
                return ExtensionQuotaDecision(false, false, ExtensionQuotaState(), 0, 0, 0)
            }
            val sessionPrefix = "runtime.extension.$identity.session."
            check(prefs !in FAILED_EXTENSION_STORES) { "Extension storage unavailable" }
            val roundLedger = readOpportunityLedger(packageName)
            val roundRow = roundLedger.sessions.optJSONObject(safeSession)
            val opportunity = opportunityClaim?.let { request ->
                if (request.managerPageRequired) {
                    checkSharedManagerPresentation(packageName, request.owner, safeSession,
                        request.authorityIdentity, request.managerPageProof)
                }
                if (opportunityReceipt(packageName, safeSession, dayToken, requestId, request.bootCount) != null) {
                    return previewExtension(packageName, safeSession).copy(allowed = true)
                }
                check(request.authorityIdentity == extensionAuthorityIdentity(packageName) &&
                    dayToken == LocalDate.now().toString()) { "extension_authority_changed" }
                check(group == null || groupExtensionSessionMatches(group, safeSession, request.bootCount)) {
                    "extension_session_changed"
                }
                if (request.localChoice && prefs.getString(sessionPrefix + "id", "") == safeSession &&
                    prefs.getInt(sessionPrefix + "count", 0) > 0
                ) return previewExtension(packageName, safeSession).copy(allowed = false)
                val groupedHook = group != null && settings.protectionMode == ProtectionMode.XPOSED
                val sharedHandoff = roundRow?.optBoolean("shared_handoff") == true
                val independent = request.managerPageProof?.independent
                if (independent != null && (!sharedHandoff ||
                        !independent.claimIsCurrent(requestId, android.os.SystemClock.elapsedRealtime()))) {
                    throw SharedExtensionRejected("original_task_proof_expired")
                }
                if (sharedHandoff) {
                    if (roundRow?.optString("authority_lifetime") != SharedExtensionDepartures.authorityLifetime)
                        return previewExtension(packageName, safeSession).copy(allowed = false)
                    checkSharedExtensionOwner(group, packageName, request.owner, safeSession,
                        request.authorityIdentity, request.managerPageProof?.identity, requireSettled = independent != null)
                }
                val groupIdentity = group?.let { "${it.id}|${it.version}|${settings.protectionModeGeneration}" }
                val stored = roundRow?.takeIf {
                    it.optInt("boot", -1) == request.bootCount &&
                        (!groupedHook || (it.optString("entry_day") == dayToken &&
                            it.optString("entry_identity") == (if (sharedHandoff) groupIdentity else request.authorityIdentity))) &&
                        it.optBoolean("untimed") == (request.owner != null) &&
                        (request.owner == null || it.hasOwner(request.owner))
                }?.let(::decodeOpportunity)
                val now = SystemClock.elapsedRealtime()
                val reservedEntry = roundRow?.takeIf {
                    groupedHook && it.optBoolean("local_entry") && stored?.phase == ExtensionOpportunity.Phase.ENTRY &&
                        it.optString("entry_day") == dayToken && it.optString("entry_identity") == request.authorityIdentity &&
                        request.entryOpenedElapsed in it.optLong("touched") until stored.deadline &&
                        request.confirmedElapsed >= request.entryOpenedElapsed
                }
                val validLocal = request.localChoice && (if (groupedHook) reservedEntry != null else roundRow == null) &&
                    request.minutes in 1..request.maxMinutes && request.confirmedElapsed in 1..now &&
                    now - request.confirmedElapsed <= 45_000L
                if (!validLocal && (request.localChoice || stored == null || !stored.accepts(
                        request.confirmedElapsed, now, request.minutes, request.maxMinutes,
                    ))
                ) return previewExtension(packageName, safeSession).copy(allowed = false)
                if (validLocal && roundRow == null && roundLedger.sessions.length() >= 128) {
                    val stale = roundLedger.sessions.keys().asSequence().firstOrNull { key ->
                        val old = roundLedger.sessions.getJSONObject(key)
                        old.optInt("boot", -1) != request.bootCount ||
                            (old.optString("phase") == ExtensionOpportunity.Phase.CLOSED.name &&
                                maxOf(old.optLong("receipt_deadline"), old.optLong("touched")) + 86_400_000L < now)
                    } ?: return previewExtension(packageName, safeSession).copy(allowed = false)
                    roundLedger.sessions.remove(stale)
                }
                roundLedger
            }
            val grantPrefix = "runtime.extension.grant.$packageName."
            val grantIdentity = extensionGrantIdentity(
                packageName, opportunityClaim?.usageSessionId ?: safeSession, dayToken,
            )
            if (opportunityClaim == null && requestId.isNotBlank() && prefs.getString(grantPrefix + "identity", "") == grantIdentity &&
                prefs.getString(grantPrefix + "request", "") == requestId) {
                return previewExtension(packageName, safeSession).copy(allowed = true)
            }
            if (opportunityClaim == null) {
                val groupRound = group?.let { getGroupPerLaunchSession(it.id).sessionId }
                val claimedByV2 = roundRow?.blocksLegacyClaim() == true ||
                    (groupRound != null && roundLedger.sessions.optJSONObject(groupRound)?.blocksLegacyClaim() == true) ||
                    roundLedger.sessions.keys().asSequence().mapNotNull { roundLedger.sessions.optJSONObject(it) }.any {
                        it.blocksLegacyClaim() && it.optString("owner_package") == packageName &&
                            it.optString("owner_process") == safeSession
                    }
                if (claimedByV2) return previewExtension(packageName, safeSession).copy(allowed = false)
            }
            val decision = ExtensionQuotaPolicy.claimFree(
                state = ExtensionQuotaState(
                    dayToken = prefs.getString(globalPrefix + "day", "").orEmpty(),
                    dailyUsedCount = prefs.getInt(globalPrefix + "count", 0),
                    freeUsedCount = prefs.getInt(globalPrefix + "free_count", 0),
                    sessionId = prefs.getString(sessionPrefix + "id", "").orEmpty(),
                    sessionUsedCount = prefs.getInt(sessionPrefix + "count", 0),
                ),
                dayToken = dayToken.take(32),
                sessionId = safeSession,
                dailyLimit = settings.extensionDailyLimit,
                sessionLimit = settings.extensionSessionLimit,
                freeDailyLimit = settings.extensionFreeDailyLimit,
            )
            if (!decision.allowed) return decision
            // The granted window is written for every accepted claim: `requestId` is the
            // idempotency/audit key, not a precondition for recording what the user was granted.
            // Guarding the write on it left `grantedExtensionMillis()` at zero for the hook path,
            // so retries spent a second slot and the non-root link could not offset bought time.
            val editor = prefs.edit()
            val duration = opportunityClaim?.let { it.minutes * 60_000L } ?: settings.extensionSeconds * 1_000L
            val deadline = SystemClock.elapsedRealtime() + duration + (opportunityClaim?.ordinaryRemainingMillis ?: 0L)
            val previous = if (prefs.getString(grantPrefix + "identity", "") == grantIdentity)
                prefs.getLong(grantPrefix + "millis", 0L).coerceAtLeast(0) else 0L
            editor.putString(grantPrefix + "identity", grantIdentity)
                .putLong(grantPrefix + "millis", (previous + duration).coerceAtMost(86_400_000L))
            if (requestId.isNotBlank()) {
                editor.putString(grantPrefix + "request", requestId)
                    .putLong(grantPrefix + "request_millis", duration)
                    .putLong(grantPrefix + "request_deadline", deadline)
            } else {
                editor.remove(grantPrefix + "request")
            }
            if (opportunity != null) {
                opportunity.sessions.put(
                    safeSession, encodeOpportunity(ExtensionOpportunity(phase = ExtensionOpportunity.Phase.CLOSED,
                        untimedChoice = opportunityClaim?.owner != null))
                        .writeOwner(opportunityClaim?.owner)
                        .put("package", packageName).put("request", requestId)
                        .put("receipt_process", opportunityClaim?.owner?.processSession.orEmpty())
                        .put("receipt_incident", opportunityClaim?.owner?.incident.orEmpty())
                        .put("receipt_handoff", opportunityClaim?.managerPageProof?.identity?.handoffId.orEmpty())
                        .put("receipt_task", opportunityClaim?.managerPageProof?.identity?.originalTaskId ?: -1)
                        .put("boot", opportunityClaim?.bootCount).put("day", dayToken)
                        .put("touched", SystemClock.elapsedRealtime())
                        .put("receipt_millis", duration).put("receipt_deadline", deadline)
                        .put("receipt_authority", extensionAuthorityIdentity(packageName))
                        .put("receipt_group_id", groupForPackage(packageName)?.id.orEmpty())
                        .apply {
                            if (roundRow?.optBoolean("shared_handoff") == true) {
                                put("shared_handoff", true)
                                put("entry_identity", roundRow.optString("entry_identity"))
                                put("entry_day", roundRow.optString("entry_day"))
                            }
                        },
                )
                editor.putString(opportunity.key, opportunity.payload.toString())
            }
            editor.putString(globalPrefix + "day", decision.nextState.dayToken)
                .putInt(globalPrefix + "count", decision.nextState.dailyUsedCount)
                .putInt(globalPrefix + "free_count", decision.nextState.freeUsedCount)
                .putString(sessionPrefix + "id", decision.nextState.sessionId)
                .putInt(sessionPrefix + "count", decision.nextState.sessionUsedCount)
            if (!commitExtensionEdit(editor, opportunityClaim?.managerPageRequired == true,
                    opportunityClaim?.managerPageProof) {
                    opportunityClaim?.managerPageProof?.independent
                        ?.claimIsCurrent(requestId, android.os.SystemClock.elapsedRealtime()) != false
                }) {
                FAILED_EXTENSION_STORES.add(prefs)
                throw IllegalStateException("extension_quota_persist_failed")
            }
            runCatching { recordExtensionStatistic(packageName, decision.nextState.dayToken, identity, decision.nextState.dailyUsedCount) }
            return decision
        }
    }

    data class OpportunityClaim(
        val minutes: Int,
        val confirmedElapsed: Long,
        val maxMinutes: Int,
        val bootCount: Int,
        val authorityIdentity: String,
        val usageSessionId: String? = null,
        val owner: OpportunityOwner? = null,
        val localChoice: Boolean = false,
        val ordinaryRemainingMillis: Long = 0L,
        val entryOpenedElapsed: Long = 0L,
        val managerPageRequired: Boolean = false,
        val managerPageProof: SharedExtensionPageProof? = null,
    )

    data class OpportunityOwner(val packageName: String, val processSession: String, val incident: String)

    private fun org.json.JSONObject.hasOwner(owner: OpportunityOwner): Boolean =
        optString("owner_package") == owner.packageName &&
            optString("owner_process") == owner.processSession && optString("owner_incident") == owner.incident

    private fun org.json.JSONObject.writeOwner(owner: OpportunityOwner?): org.json.JSONObject = apply {
        if (owner != null) {
            put("owner_package", owner.packageName)
            put("owner_process", owner.processSession)
            put("owner_incident", owner.incident)
        }
    }

    fun extensionAuthorityIdentity(packageName: String): String =
        "${getRule(packageName).version}|${groupForPackage(packageName)?.version ?: 0L}|${getGlobalSettings().protectionModeGeneration}"

    private data class OpportunityLedger(
        val key: String, val payload: org.json.JSONObject, val sessions: org.json.JSONObject,
    )

    private fun readOpportunityLedger(packageName: String): OpportunityLedger {
        val group = groupForPackage(packageName)
        val owner = group?.let { "group:${it.id}" } ?: "package:$packageName"
        val key = "private.extension.opportunity.$owner"
        val payload = prefs.getString(key, null)?.let { org.json.JSONObject(it) }
            ?: org.json.JSONObject().put("sessions", org.json.JSONObject())
        return OpportunityLedger(key, payload, payload.getJSONObject("sessions"))
    }

    private fun decodeOpportunity(json: org.json.JSONObject): ExtensionOpportunity = ExtensionOpportunity(
        phase = ExtensionOpportunity.Phase.valueOf(json.getString("phase")),
        deadline = json.getLong("deadline"),
        minutes = json.getInt("minutes"),
        untimedChoice = json.optBoolean("untimed"),
        choosingSince = json.optLong("choosing_since"),
    )

    private fun encodeOpportunity(state: ExtensionOpportunity): org.json.JSONObject =
        org.json.JSONObject().put("phase", state.phase.name).put("deadline", state.deadline).put("minutes", state.minutes)
            .put("untimed", state.untimedChoice).put("choosing_since", state.choosingSince)

    fun groupExtensionSessionMatches(group: AppGroup, sessionId: String, boot: Int): Boolean =
        getGroupPerLaunchSession(group.id).let {
            boot >= 0 && it.bootCount == boot && it.groupVersion == group.version && it.sessionId == sessionId
        }

    private fun groupOpportunityOwnerIsCurrent(groupId: String, pkg: String, processSession: String): Boolean =
        getGroupPerLaunchSession(groupId).activeOwnerId.startsWith("$pkg|$processSession:")

    private fun commitExtensionEdit(
        editor: android.content.SharedPreferences.Editor, requireManagerPage: Boolean, proof: SharedExtensionPageProof?,
        stillEligible: () -> Boolean = { true },
    ): Boolean {
        if (!requireManagerPage) return editor.commit()
        return (proof ?: throw SharedExtensionRejected("manager_presentation_changed"))
            .commitIfPresented(stillEligible, editor::commit)
    }

    private fun checkSharedManagerPresentation(
        pkg: String, owner: OpportunityOwner?, round: String, authority: String, proof: SharedExtensionPageProof?,
    ) {
        if (owner == null || owner.packageName != pkg ||
            proof?.authorizes(pkg, owner.processSession, owner.incident, round, authority) != true) {
            throw SharedExtensionRejected("manager_presentation_changed")
        }
    }

    private fun checkSharedExtensionOwner(
        group: AppGroup?, pkg: String, owner: OpportunityOwner?, round: String,
        authority: String, visiblePage: SharedExtensionIdentity?, requireSettled: Boolean = false,
    ) {
        if (group?.enabled != true || !group.perLaunchEnabled || owner?.packageName != pkg ||
            getGlobalSettings().protectionMode != ProtectionMode.XPOSED) throw SharedExtensionRejected("authority_changed")
        val current = getGroupPerLaunchSession(group.id)
        if (current.memberSetRevision != RuleRuntimeIdentity.groupMembershipRevision(group)) {
            throw SharedExtensionRejected("membership_changed")
        }
        SharedExtensionHandoffPolicy.rejection(current, pkg, owner.processSession, owner.incident, round,
            authority, visiblePage, settledExtensionPages[group.id], requireSettled)?.let { throw SharedExtensionRejected(it) }
    }

    fun extensionOpportunity(
        pkg: String, sessionId: String, operation: String, selected: Int, now: Long,
        maxMinutes: Int, boot: Int, authorityIdentity: String,
        owner: OpportunityOwner? = null,
        existingOwnerOnly: Boolean = false,
        allowOwnerTransfer: Boolean = false,
        entryDeadline: Long = 0L,
        expectedDay: String = "",
        presentedAt: Long = 0L,
        sharedHandoff: Boolean = false,
        managerPageRequired: Boolean = false,
        managerPageProof: SharedExtensionPageProof? = null,
    ): ExtensionOpportunity = synchronized(STORAGE_LIFECYCLE_LOCK) {
        check(prefs !in FAILED_EXTENSION_STORES) { "Extension storage unavailable" }
        check(boot >= 0 && authorityIdentity == extensionAuthorityIdentity(pkg)) { "extension_authority_changed" }
        val group = groupForPackage(pkg)
        check(group == null || groupExtensionSessionMatches(group, sessionId, boot)) { "extension_session_changed" }
        if (sharedHandoff && operation !in setOf("close", "forfeit") && preOpenExtensionDenied(pkg, sessionId))
            return@synchronized ExtensionOpportunity(phase = ExtensionOpportunity.Phase.CLOSED)
        val ledger = readOpportunityLedger(pkg)
        val row = ledger.sessions.optJSONObject(sessionId)
        // If both departure stores failed before a process death, an old picker still cannot reopen.
        if (sharedHandoff && operation !in setOf("close", "forfeit") && row?.optBoolean("shared_handoff") == true &&
            row.optString("authority_lifetime") != SharedExtensionDepartures.authorityLifetime &&
            row.optString("phase") != ExtensionOpportunity.Phase.CLOSED.name)
            return@synchronized ExtensionOpportunity(phase = ExtensionOpportunity.Phase.CLOSED)
        val reserveLocal = operation == "reserve_local"
        val twoStepLocal = operation == "prepare_local" || operation == "start_local"
        // Pre-limit banners keep the quota deadline; a visible at-limit page starts here.
        val cutoff = if (entryDeadline == 0L) now + ExtensionOpportunity.ENTRY_MILLIS else entryDeadline
        val day = LocalDate.now().toString()
        fun closed() = ExtensionOpportunity(phase = ExtensionOpportunity.Phase.CLOSED)
        if (reserveLocal && (group?.enabled != true || !group.perLaunchEnabled || owner == null ||
                owner.packageName != pkg ||
                !getGroupPerLaunchSession(group.id).activeOwnerId.startsWith("$pkg|${owner.processSession}:") ||
                row != null || maxMinutes < 1 || expectedDay != day ||
                cutoff !in (now + 1)..(now + ExtensionOpportunity.ENTRY_MILLIS))) return@synchronized closed()
        if (twoStepLocal && (group?.enabled != true || !group.perLaunchEnabled || owner == null ||
                owner.packageName != pkg || expectedDay != day ||
                !getGroupPerLaunchSession(group.id).activeOwnerId.startsWith("$pkg|${owner.processSession}:") ||
                (row != null && (!row.optBoolean("local_entry") || !row.hasOwner(owner)))
            )) return@synchronized closed()
        if (row?.optBoolean("local_entry") == true && operation != "forfeit" && !twoStepLocal)
            return@synchronized closed()
        if (operation == "forfeit" && !sharedHandoff && row != null &&
            row.optString("owner_package").let { it.isNotEmpty() && it != pkg }) return@synchronized closed()
        if (operation == "forfeit" && row?.optBoolean("local_entry") == true &&
            (owner == null || !row.hasOwner(owner))) return@synchronized closed()
        if (existingOwnerOnly && (owner == null || row?.hasOwner(owner) != true)) {
            throw IllegalStateException("extension_owner_changed")
        }
        if (row != null && row.optInt("boot", -1) != boot) {
            return@synchronized ExtensionOpportunity(phase = ExtensionOpportunity.Phase.CLOSED)
        }
        val ownerChanged = row != null && owner != null && !row.hasOwner(owner)
        val groupClockIdentity = group?.let { "${it.id}|${it.version}|${getGlobalSettings().protectionModeGeneration}" }
        if (sharedHandoff) {
            if (managerPageRequired) checkSharedManagerPresentation(pkg, owner, sessionId, authorityIdentity, managerPageProof)
            val independent = managerPageProof?.independent
            if (independent?.entryIsCurrent(android.os.SystemClock.elapsedRealtime()) == false)
                throw SharedExtensionRejected("original_task_proof_expired")
            checkSharedExtensionOwner(group, pkg, owner, sessionId, authorityIdentity, managerPageProof?.identity,
                requireSettled = independent != null)
            if (ownerChanged && managerPageProof != null &&
                !groupOpportunityOwnerIsCurrent(checkNotNull(group).id, pkg, checkNotNull(owner).processSession)) {
                throw SharedExtensionRejected("opportunity_owner_changed")
            }
            if (row != null && (!row.optBoolean("shared_handoff") ||
                row.optString("entry_identity") != groupClockIdentity || row.optString("entry_day") != day)) {
                return@synchronized closed()
            }
        } else if (row?.optBoolean("shared_handoff") == true) {
            return@synchronized closed()
        }
        val groupedHook = group != null && getGlobalSettings().protectionMode == ProtectionMode.XPOSED
        if (groupedHook && !sharedHandoff && row != null && operation != "forfeit" &&
            (row.optString("entry_day") != day || row.optString("entry_identity") != authorityIdentity)
        ) return@synchronized closed()
        val compatibleTakeover = (sharedHandoff && ownerChanged && operation in setOf("read", "reserve")) ||
            (!groupedHook && ownerChanged && allowOwnerTransfer && operation in setOf("read", "visible", "reserve", "start_entry") &&
            row?.optString("owner_package") == owner?.packageName)
        val forfeiting = operation == "forfeit"
        if (!forfeiting && row != null &&
            (row.optBoolean("untimed") != (owner != null) || (ownerChanged && !compatibleTakeover))) {
            return@synchronized ExtensionOpportunity(phase = ExtensionOpportunity.Phase.CLOSED)
        }
        val previous = row?.let(::decodeOpportunity) ?: ExtensionOpportunity(untimedChoice = owner != null)
        val current = if (reserveLocal) previous.copy(phase = ExtensionOpportunity.Phase.ENTRY, deadline = cutoff)
            else previous.advance(operation, now, maxMinutes, selected,
                presentedAt.takeIf { operation != "open" || row?.optBoolean("presentation_clock") == true } ?: 0L)
        // Rendering a closed state after the deadline does not erase a confirmed in-flight tap.
        if ((forfeiting || compatibleTakeover || (operation != "read" && current != previous)) &&
            !(!previous.untimedChoice && previous.phase == ExtensionOpportunity.Phase.CHOOSING &&
                previous.deadline <= now && operation != "close" && !forfeiting)) {
            if (row == null && ledger.sessions.length() >= 128) {
                val stale = ledger.sessions.keys().asSequence().filter { key ->
                    val old = ledger.sessions.getJSONObject(key)
                    old.optInt("boot", -1) != boot ||
                        ((!old.optBoolean("untimed") || old.optString("phase") == ExtensionOpportunity.Phase.CLOSED.name) &&
                            maxOf(old.optLong("deadline"), old.optLong("receipt_deadline"), old.optLong("touched")) + 60_000L < now)
                }.minByOrNull { ledger.sessions.getJSONObject(it).optLong("touched") }
                    ?: return@synchronized ExtensionOpportunity(phase = ExtensionOpportunity.Phase.CLOSED)
                ledger.sessions.remove(stale)
            }
            val next = encodeOpportunity(current).writeOwner(owner).put("boot", boot).put("touched", now)
            if (groupedHook) next.put("entry_day", day)
                .put("entry_identity", if (sharedHandoff) groupClockIdentity else authorityIdentity)
            if (sharedHandoff) next.put("shared_handoff", true)
                .put("authority_lifetime", SharedExtensionDepartures.authorityLifetime)
            if (reserveLocal || twoStepLocal || row?.optBoolean("local_entry") == true) next.put("local_entry", true)
            if (operation == "start_entry" || row?.optBoolean("presentation_clock") == true)
                next.put("presentation_clock", true)
            if (twoStepLocal && current.phase == ExtensionOpportunity.Phase.ENTRY) {
                next.put("touched", current.deadline - ExtensionOpportunity.ENTRY_MILLIS)
            }
            if (forfeiting && row != null && !sharedHandoff) {
                for (key in listOf("owner_package", "owner_process", "owner_incident")) {
                    if (row.has(key)) next.put(key, row.get(key))
                }
            }
            if (forfeiting || row?.optBoolean("forfeited") == true) next.put("forfeited", true)
            if (row != null && current.phase == ExtensionOpportunity.Phase.CLOSED) {
                // A compatibility read may assume ownership after a successful claim.
                for (key in listOf("package", "request", "day", "receipt_millis", "receipt_deadline",
                     "receipt_authority", "receipt_group_id", "receipt_process", "receipt_incident",
                    "receipt_handoff", "receipt_task")) {
                    if (row.has(key)) next.put(key, row.get(key))
                }
            }
            ledger.sessions.put(sessionId, next)
            val editor = prefs.edit().putString(ledger.key, ledger.payload.toString())
            if (!commitExtensionEdit(editor, sharedHandoff && managerPageRequired, managerPageProof) {
                    managerPageProof?.independent?.entryIsCurrent(android.os.SystemClock.elapsedRealtime()) != false
                }) {
                FAILED_EXTENSION_STORES.add(prefs)
                throw IllegalStateException("extension_opportunity_persist_failed")
            }
        }
        current
    }

    private fun org.json.JSONObject.blocksLegacyClaim(): Boolean = optBoolean("untimed") || optBoolean("forfeited")

    fun opportunityReceipt(
        pkg: String, sessionId: String, day: String, requestId: String, boot: Int,
    ): ExtensionReceipt? = synchronized(STORAGE_LIFECYCLE_LOCK) {
        if (prefs in FAILED_EXTENSION_STORES || requestId.isBlank() || boot < 0) return@synchronized null
        val row = readOpportunityLedger(pkg).sessions.optJSONObject(sessionId)
            ?: return@synchronized null
        if (row.optString("package") != pkg || row.optString("request") != requestId ||
            row.optInt("boot", -1) != boot || row.optString("day") != day) return@synchronized null
        ExtensionReceipt(row.optLong("receipt_millis"), row.optLong("receipt_deadline"))
            .takeIf { it.durationMillis > 0L && it.deadlineElapsedMillis > 0L }
    }

    /** Reconcile a known submission. Never grant, transfer or mutate an opportunity. */
    internal fun currentSharedSubmissionReceipt(
        page: SharedExtensionIdentity, day: String, requestId: String, minutes: Int,
    ): ExtensionReceipt? = synchronized(STORAGE_LIFECYCLE_LOCK) {
        check(prefs !in FAILED_EXTENSION_STORES) { "Extension storage unavailable" }
        val pkg = page.packageName
        val boot = CooldownClock.bootCount(appContext)
        val group = groupForPackage(pkg) ?: return@synchronized null
        if (getGlobalSettings().protectionMode != ProtectionMode.XPOSED || !group.enabled || !group.perLaunchEnabled ||
            day != LocalDate.now().toString() || page.authorityIdentity != extensionAuthorityIdentity(pkg) ||
            !groupExtensionSessionMatches(group, page.round, boot)) return@synchronized null
        val row = readOpportunityLedger(pkg).sessions.optJSONObject(page.round) ?: return@synchronized null
        if (!row.optBoolean("shared_handoff") ||
            row.optString("phase") != ExtensionOpportunity.Phase.CLOSED.name ||
            row.optString("receipt_process") != page.processSession ||
            row.optString("receipt_incident") != page.incident ||
            row.optString("receipt_handoff") != page.handoffId ||
            row.optInt("receipt_task", -1) != page.originalTaskId ||
            row.optString("receipt_authority") != page.authorityIdentity ||
            row.optString("receipt_group_id") != group.id) return@synchronized null
        opportunityReceipt(pkg, page.round, day, requestId, boot)?.takeIf {
            it.durationMillis == minutes * 60_000L && it.deadlineElapsedMillis > SystemClock.elapsedRealtime()
        }
    }

    fun activeExtensionForRound(pkg: String, sessionId: String, boot: Int, now: Long): ExtensionReceipt? =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            if (boot < 0 || prefs in FAILED_EXTENSION_STORES) return@synchronized null
            val group = groupForPackage(pkg)
            if (group != null && !groupExtensionSessionMatches(group, sessionId, boot)) return@synchronized null
            val row = readOpportunityLedger(pkg).sessions.optJSONObject(sessionId) ?: return@synchronized null
            if (row.optInt("boot", -1) != boot || (group == null && row.optString("package") != pkg)) {
                return@synchronized null
            }
            val grantingPackage = row.optString("package")
            val recordedAuthority = row.optString("receipt_authority")
            if (recordedAuthority.isNotEmpty() &&
                (grantingPackage.isBlank() || recordedAuthority != extensionAuthorityIdentity(grantingPackage) ||
                    row.optString("receipt_group_id") != group?.id.orEmpty() ||
                    groupForPackage(grantingPackage)?.id.orEmpty() != group?.id.orEmpty())
            ) return@synchronized null
            // A shared receipt also continues the current opening for a peer. Keep this separate
            // from sameOpening: a peer did not make the original claim or acquire its admission.
            ExtensionReceipt(
                row.optLong("receipt_millis"), row.optLong("receipt_deadline"),
                sameOpening = grantingPackage == pkg && recordedAuthority.isNotEmpty(),
                sharedGroupOpening = grantingPackage != pkg && recordedAuthority.isNotEmpty() &&
                    group?.enabled == true && group.perLaunchEnabled,
            )
                .takeIf { it.durationMillis > 0L && it.deadlineElapsedMillis > now }
        }

    private fun extensionGrantIdentity(packageName: String, sessionId: String, day: String): String =
        "$day|$sessionId|${extensionAuthorityIdentity(packageName)}"

    data class ExtensionReceipt(
        val durationMillis: Long,
        val deadlineElapsedMillis: Long,
        val sameOpening: Boolean = false,
        val sharedGroupOpening: Boolean = false,
    )

    fun extensionReceipt(packageName: String, sessionId: String, day: String, requestId: String): ExtensionReceipt? =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            val prefix = "runtime.extension.grant.$packageName."
            if (prefs in FAILED_EXTENSION_STORES || requestId.isBlank() ||
                prefs.getString(prefix + "identity", "") != extensionGrantIdentity(packageName, sessionId, day) ||
                prefs.getString(prefix + "request", "") != requestId
            ) return@synchronized null
            ExtensionReceipt(prefs.getLong(prefix + "request_millis", 0L), prefs.getLong(prefix + "request_deadline", 0L))
                .takeIf { it.durationMillis > 0L && it.deadlineElapsedMillis > 0L }
        }

    fun grantedExtensionMillis(packageName: String, sessionId: String): Long = synchronized(STORAGE_LIFECYCLE_LOCK) {
        if (prefs in FAILED_EXTENSION_STORES) return@synchronized 0L
        val prefix = "runtime.extension.grant.$packageName."
        if (prefs.getString(prefix + "identity", "") !=
            extensionGrantIdentity(packageName, sessionId, java.time.LocalDate.now().toString())) 0L
        else prefs.getLong(prefix + "millis", 0L).coerceIn(0L, 86_400_000L)
    }

    private fun recordExtensionStatistic(
        packageName: String,
        dayToken: String,
        identity: String,
        ordinal: Int,
    ) {
        val day = runCatching { java.time.LocalDate.parse(dayToken) }.getOrNull() ?: return
        // Quota persistence is authoritative. A statistics write failure must never revoke a
        // granted extension, and its id makes a later retry idempotent.
        UsageStatsRepository(appContext).recordExtensionEvent(
            packageName = packageName,
            day = day,
            eventId = "${identity.take(90)}:$ordinal",
        )
    }

    fun extensionRemainingCount(packageName: String, dayToken: String): Int =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            val settings = getGlobalSettings()
            if (prefs in FAILED_EXTENSION_STORES || !ordinaryExtensionAllowed(packageName)) return@synchronized 0
            val currentDay = runCatching { java.time.LocalDate.parse(dayToken.take(32)).toString() }
                .getOrNull() ?: return@synchronized 0
            // This legacy field exposes only daily quota. Reuse the consuming policy's
            // highest-day handling without introducing a session limit or writing state.
            ExtensionQuotaPolicy.preview(
                state = ExtensionQuotaState(
                    dayToken = prefs.getString("runtime.extension.global.daily.day", "").orEmpty(),
                    dailyUsedCount = prefs.getInt("runtime.extension.global.daily.count", 0).coerceAtLeast(0),
                ),
                day = currentDay,
                session = "",
                dailyLimit = settings.extensionDailyLimit,
                sessionLimit = settings.extensionSessionLimit,
            ).remainingCount
        }

    fun exportPortableBackup(
        sourceVersionName: String,
        sourceVersionCode: Int,
        createdAtMillis: Long = System.currentTimeMillis(),
        includeInactiveRules: Boolean = false,
    ): PortableBackupV1 = synchronized(STORAGE_LIFECYCLE_LOCK) {
        exportPortableBackupLocked(sourceVersionName, sourceVersionCode, createdAtMillis, includeInactiveRules)
    }

    private fun exportPortableBackupLocked(
        sourceVersionName: String,
        sourceVersionCode: Int,
        createdAtMillis: Long,
        includeInactiveRules: Boolean,
    ): PortableBackupV1 {
        val portableRules = (knownPackages() + prefs.getStringSet(KEY_RETAINED_PORTABLE_PACKAGES, emptySet()).orEmpty())
            .asSequence()
            .filter(PackageNamePolicy::isValid)
            .filterNot { it == appContext.packageName }
            .map(::getRule)
            .filter { includeInactiveRules || it.hasPersonalConfiguration() }
            .sortedBy(AppRule::packageName)
            .toList()
        val settings = getGlobalSettings()
        return PortableBackupV1(
            createdAtMillis = createdAtMillis,
            sourceVersionName = sourceVersionName,
            sourceVersionCode = sourceVersionCode,
            rules = portableRules,
            groups = getGroups(),
            settings = PortableGlobalSettings(
                exitWarningEnabled = settings.exitWarningEnabled,
                sessionReplanEnabled = settings.sessionReplan.enabled,
                fullScreenExitWarningEnabled = settings.fullScreenExitWarningEnabled,
                exitWarningVibrationEnabled = settings.exitWarningVibrationEnabled,
                usageMilestoneReminderEnabled = settings.usageMilestoneReminderEnabled,
                openUsageTipEnabled = settings.openUsageTipEnabled,
                languageMode = settings.languageMode,
                themeMode = settings.themeMode,
                themeColor = settings.themeColor,
                timeQuotesEnabled = settings.timeQuotesEnabled,
                builtInTimeQuotesEnabled = settings.builtInTimeQuotesEnabled,
                customTimeQuotes = settings.customTimeQuotes,
                automaticUpdateCheckEnabled = settings.automaticUpdateCheckEnabled,
                extensionEnabled = settings.extensionEnabled,
                extensionSeconds = settings.extensionSeconds,
                extensionDailyLimit = settings.extensionDailyLimit,
                extensionSessionLimit = settings.extensionSessionLimit,
                extensionFreeDailyLimit = settings.extensionFreeDailyLimit,
                diagnosticsEnabled = settings.diagnosticsEnabled,
                usageStatsEnabled = settings.usageStatsEnabled,
                pomodoroFocusMinutes = settings.pomodoroConfig.focusMinutes,
                pomodoroShortBreakMinutes = settings.pomodoroConfig.shortBreakMinutes,
                pomodoroLongBreakMinutes = settings.pomodoroConfig.longBreakMinutes,
                pomodoroLongBreakInterval = settings.pomodoroConfig.longBreakInterval,
                pomodoroExcludedPackages = settings.pomodoroConfig.excludedPackages,
            ),
        )
    }

    /** Removes one retained app configuration, including membership in an imported group. */
    fun deletePortableConfiguration(packageName: String): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        deletePortableConfigurationLocked(packageName)
    }

    private fun deletePortableConfigurationLocked(packageName: String): Boolean {
        if (!PackageNamePolicy.isValid(packageName) || packageName == appContext.packageName) {
            return false
        }
        val group = groupForPackage(packageName)
        if (group != null && !saveGroup(group.copy(packageNames = group.packageNames - packageName))) {
            return false
        }
        // Saving an empty rule keeps a monotonic tombstone for already-running Hook processes,
        // while configuredPackages()/portable exports no longer treat it as active configuration.
        if (!save(AppRule(packageName = packageName))) return false
        // Dropping the package from the configured set is what actually unmanages it: the set is
        // the hook's target list, so leaving the tombstone in it kept deleted apps in scope.
        val packages = prefs.getStringSet(KEY_PACKAGES, emptySet()).orEmpty().toMutableSet()
        val retained = prefs.getStringSet(KEY_RETAINED_PORTABLE_PACKAGES, emptySet()).orEmpty()
        packages.remove(packageName)
        return prefs.edit()
            .putStringSet(KEY_PACKAGES, packages)
            .putStringSet(KEY_RETAINED_PORTABLE_PACKAGES, retained - packageName)
            .commit()
    }

    /**
     * Atomically replaces portable configuration while retaining device security and engine state.
     *
     * [installedPackages] is the launchable set the interactive import resolved. A rule for a
     * package outside it keeps its body (so a later install finds it) but stays out of
     * [KEY_PACKAGES] and gets no provider grant; `null` disables the filter for whole-configuration writers.
     */
    fun replacePortableConfiguration(
        backup: PortableBackupV1,
        installedPackages: Set<String>? = null,
    ): Boolean {
        val normalized = PortableBackupPolicy.normalize(backup)
        if (
            PortableBackupPolicy.validateForImport(normalized, appContext.packageName) !is
            PortableBackupValidationResult.Valid
        ) return false
        val plan = PortableImportPolicy.plan(normalized, appContext.packageName, installedPackages)
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            val current = getGlobalSettings()
            val previousGeneration = rulesetGeneration()
            val nextGeneration = MonotonicVersionPolicy.next(
                previousVersion = previousGeneration,
                wallClockMillis = System.currentTimeMillis(),
            )
            val nextModeGeneration = MonotonicVersionPolicy.next(
                previousVersion = current.protectionModeGeneration,
                wallClockMillis = System.currentTimeMillis(),
            )
            val groupMembers = plan.groups.flatMapTo(mutableSetOf(), AppGroup::packageNames)
            // What lands in KEY_PACKAGES (and therefore in scope) is exactly plan.appliedPackages.
            // The literal "this package is absent from the imported preferences" assertion lives in
            // the qa instrumented suite (R-INST); JVM tests assert on the plan because they cannot
            // read SharedPreferences.
            val packages = plan.appliedPackages
            val rulePackages = plan.rules.map(AppRule::packageName).toSet() + groupMembers
            val reminderReceipts = rulePackages.mapNotNull { pkg ->
                prefs.getString("runtime.reduction.reminder.$pkg", null)?.let { pkg to it }
            }
            val editor = prefs.edit().clear()
                .putBoolean(KEY_PRIMARY_STORAGE_INITIALIZED, true)
                .putBoolean(KEY_SHARED_STORAGE_INITIALIZED, true)
                .putLong(KEY_RULESET_GENERATION, nextGeneration)
                .putStringSet(KEY_PACKAGES, packages)
                // This index belongs to portable export/readback only. It must not alter scope or grants.
                .putStringSet(KEY_RETAINED_PORTABLE_PACKAGES,
                    plan.rules.mapTo(mutableSetOf(), AppRule::packageName) - packages)
                .putStringSet(KEY_GROUP_IDS, plan.groups.mapTo(mutableSetOf(), AppGroup::id))
            reminderReceipts.forEach { (pkg, receipt) -> editor.putString("runtime.reduction.reminder.$pkg", receipt) }

            plan.rules.forEach { rule ->
                writeRule(editor, rule.copy(dailyReductionPlan = rule.dailyReductionPlan?.let {
                    reconcileReduction(it, rule.dailyEnabled, rule.packageName in groupMembers)
                }), nextGeneration)
            }
            plan.groups.forEach { group ->
                writeGroup(editor, group, nextGeneration)
            }
            writePortableAndDeviceSettings(
                editor = editor,
                portable = normalized.settings,
                device = current,
                protectionModeGeneration = nextModeGeneration,
            )
            if (!editor.commit()) return false
            makePreferencesReadable()
            packages.forEach(::grantRuleAccess)
            return true
        }
    }

    /**
     * All portable writers (including initial storage setup, restore and deletes) use the same process-wide
     * lock. The manifest keeps the authority and its writers in the manager process. Never move
     * the rollback callback outside this lock: it must persist exactly the compared snapshot.
     * A stale preview or a failed rollback write must leave the configuration untouched.
     */
    fun compareAndReplacePortableConfiguration(
        backup: PortableBackupV1,
        expectedFingerprint: String,
        persistRollback: (PortableBackupV1) -> Unit,
    ): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        val normalized = PortableBackupPolicy.normalize(backup)
        if (PortableBackupPolicy.validate(normalized, appContext.packageName) !is PortableBackupValidationResult.Valid) {
            return@synchronized false
        }
        val current = exportPortableBackupLocked(
            BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, System.currentTimeMillis(),
            includeInactiveRules = true,
        )
        PortableBackupDiffPolicy.requireCurrent(expectedFingerprint, current)
        persistRollback(current)
        replacePortableConfiguration(normalized)
    }

    internal fun rawAuthoritativeSnapshot(): Map<String, *> = prefs.all.toMap()

    internal fun hookRuleSnapshot(): Map<String, *> = mirrorProjection(prefs.all)

    /** Serializes a snapshot/apply/recovery transaction with every authoritative rule writer. */
    internal fun <T> withAuthoritativeWriteLock(block: () -> T): T =
        synchronized(STORAGE_LIFECYCLE_LOCK) { block() }

    internal fun replaceRawAuthoritativeSnapshot(values: Map<String, *>): Boolean =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            val editor = prefs.edit().clear()
            copyPreferences(values, editor)
            val previousGeneration = values[KEY_RULESET_GENERATION] as? Long ?: 0L
            val nextGeneration = MonotonicVersionPolicy.next(
                previousVersion = previousGeneration,
                wallClockMillis = System.currentTimeMillis(),
            )
            val committed = editor
                .putBoolean(KEY_PRIMARY_STORAGE_INITIALIZED, true)
                .putBoolean(KEY_SHARED_STORAGE_INITIALIZED, true)
                .putLong(KEY_RULESET_GENERATION, nextGeneration)
                .commit()
            if (committed) {
                makePreferencesReadable()
                com.liuml.apptimelimiter.ipc.XposedRootSchedule.refresh(appContext)
            }
            committed
        }

    fun getGroups(): List<AppGroup> = prefs.getStringSet(KEY_GROUP_IDS, emptySet())
        .orEmpty()
        .mapNotNull(::getGroup)
        .sortedBy { it.name.lowercase() }

    fun getGroup(groupId: String): AppGroup? {
        if (groupId.isBlank()) return null
        val prefix = groupPrefix(groupId)
        if (!prefs.contains("${prefix}name")) return null
        val scheduleWindows = ScheduleCodec.decode(
            prefs.getString("${prefix}schedule_windows", null),
        )
        val dailyEnabled = prefs.getBoolean("${prefix}daily_enabled", true)
        val perLaunchEnabled = prefs.getBoolean("${prefix}per_launch_enabled", false)
        val scheduleEnabled = prefs.getBoolean("${prefix}schedule_enabled", false) &&
            scheduleWindows.isNotEmpty()
        val cooldownEnabled = prefs.getBoolean("${prefix}cooldown_enabled", false) &&
            CooldownPolicy.canEnable(dailyEnabled, perLaunchEnabled)
        return AppGroup(
            id = groupId,
            name = prefs.getString("${prefix}name", null)
                .orEmpty()
                .ifBlank { DEFAULT_GROUP_NAME }
                .take(MAX_GROUP_NAME_LENGTH),
            enabled = prefs.getBoolean("${prefix}enabled", true),
            sessionPlanningEnabled = prefs.getBoolean("${prefix}session_planning_enabled", false),
            preOpenWaitEnabled = prefs.getBoolean("${prefix}pre_open_wait_enabled", false),
            preOpenWaitSeconds = prefs.getLong("${prefix}pre_open_wait_seconds", 0L).coerceIn(0L, 300L),
            preOpenWaitEscalationEnabled = prefs.getBoolean("${prefix}pre_open_wait_escalation_enabled", false),
            preOpenWaitStepSeconds = prefs.getLong("${prefix}pre_open_wait_step_seconds", 5L).coerceIn(0L, 300L),
            preOpenWaitMaxSeconds = prefs.getLong("${prefix}pre_open_wait_max_seconds", 60L).coerceIn(0L, 300L),
            preOpenSkipAllowed = prefs.getBoolean("${prefix}pre_open_skip_allowed", true),
            // Groups created before multi-rule support only had a shared daily quota.
            dailyEnabled = dailyEnabled,
            dailyLimitSeconds = prefs.getLong(
                "${prefix}daily_limit_seconds",
                DEFAULT_GROUP_LIMIT_SECONDS,
            ).coerceIn(MIN_LIMIT_SECONDS, MAX_LIMIT_SECONDS),
            perLaunchEnabled = perLaunchEnabled,
            perLaunchLimitSeconds = prefs.getLong(
                "${prefix}per_launch_limit_seconds",
                DEFAULT_LIMIT_SECONDS,
            ).coerceIn(MIN_LIMIT_SECONDS, MAX_LIMIT_SECONDS),
            scheduleEnabled = scheduleEnabled,
            scheduleMode = prefs.getString(
                "${prefix}schedule_mode",
                ScheduleMode.BLOCK_DURING.name,
            )?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                ?: ScheduleMode.BLOCK_DURING,
            scheduleWindows = scheduleWindows,
            cooldownEnabled = cooldownEnabled,
            cooldownSeconds = prefs.getLong(
                "${prefix}cooldown_seconds",
                DEFAULT_COOLDOWN_SECONDS,
            ).coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS),
            packageNames = prefs.getStringSet("${prefix}packages", emptySet())
                .orEmpty()
                .filter(PackageNamePolicy::isValid)
                .filterNot { it == appContext.packageName }
                .take(MAX_GROUP_MEMBERS)
                .toSet(),
            version = prefs.getLong("${prefix}version", 0L),
        )
    }

    fun groupForPackage(packageName: String): AppGroup? {
        if (!PackageNamePolicy.isValid(packageName)) return null
        val groupId = prefs.getString("$KEY_PACKAGE_GROUP_PREFIX$packageName", null)
            ?: return null
        return getGroup(groupId)?.takeIf { packageName in it.packageNames }
    }

    fun newGroupId(): String = UUID.randomUUID().toString()

    /** Returns false when membership conflicts with another group or persistence fails. */
    fun saveGroup(group: AppGroup): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        saveGroupLocked(group)
    }

    private fun saveGroupLocked(group: AppGroup): Boolean {
        val groupId = group.id.trim()
        if (groupId.isBlank() || groupId.length > MAX_GROUP_ID_LENGTH ||
            groupId.any { !it.isLetterOrDigit() && it != '-' && it != '_' }
        ) return false
        if (
            group.packageNames.size > MAX_GROUP_MEMBERS ||
            group.packageNames.any {
                !PackageNamePolicy.isValid(it) || it == appContext.packageName
            }
        ) return false
        val members = group.packageNames
            .asSequence()
            .toSet()
        val hasConflict = GroupMembershipPolicy.hasConflict(
            targetGroupId = groupId,
            packageNames = members,
            assignedGroupByPackage = members.associateWith { packageName ->
                prefs.getString("$KEY_PACKAGE_GROUP_PREFIX$packageName", null)
            },
        )
        if (hasConflict) return false
        val scheduleWindows = group.scheduleWindows
            .filter(ScheduleWindow::isValid)
            .take(ScheduleCodec.MAX_WINDOWS)
        val scheduleEnabled = group.scheduleEnabled && scheduleWindows.isNotEmpty()
        val cooldownEnabled = group.cooldownEnabled &&
            CooldownPolicy.canEnable(group.dailyEnabled, group.perLaunchEnabled)
        val hasActiveRule = group.dailyEnabled || group.perLaunchEnabled || scheduleEnabled || group.preOpenGateEnabled
        val effectiveGroupEnabled = group.enabled && members.isNotEmpty() && hasActiveRule
        // Fingerprints of what will actually be stored, so a name or theme edit cannot look like a
        // control change to the Hook.
        val runtimeGroup = group.copy(
            enabled = effectiveGroupEnabled,
            scheduleEnabled = scheduleEnabled,
            scheduleWindows = scheduleWindows,
            cooldownEnabled = cooldownEnabled,
            packageNames = members,
        )

        val prefix = groupPrefix(groupId)
        val previousMembers = prefs.getStringSet("${prefix}packages", emptySet()).orEmpty()
        val previousVersion = prefs.getLong("${prefix}version", 0L)
        val nextVersion = MonotonicVersionPolicy.next(
            previousVersion = previousVersion,
            wallClockMillis = System.currentTimeMillis(),
        )
        val groupIds = prefs.getStringSet(KEY_GROUP_IDS, emptySet()).orEmpty().toMutableSet()
        if (groupId !in groupIds && groupIds.size >= MAX_GROUPS) return false
        groupIds.add(groupId)
        val configuredPackages = knownPackages().toMutableSet().apply { addAll(members) }
        val editor = prefs.edit()
            .putStringSet(KEY_GROUP_IDS, groupIds)
            .putStringSet(KEY_PACKAGES, configuredPackages)
            .putString("${prefix}name", group.name.trim().ifBlank { DEFAULT_GROUP_NAME }.take(MAX_GROUP_NAME_LENGTH))
            .putBoolean(
                "${prefix}enabled",
                effectiveGroupEnabled,
            )
            .putBoolean("${prefix}session_planning_enabled", group.sessionPlanningEnabled)
            .putBoolean("${prefix}pre_open_wait_enabled", group.preOpenWaitEnabled)
            .putLong("${prefix}pre_open_wait_seconds", group.preOpenWaitSeconds.coerceIn(0L, 300L))
            .putBoolean("${prefix}pre_open_wait_escalation_enabled", group.preOpenWaitEscalationEnabled)
            .putLong("${prefix}pre_open_wait_step_seconds", group.preOpenWaitStepSeconds.coerceIn(0L, 300L))
            .putLong("${prefix}pre_open_wait_max_seconds", group.preOpenWaitMaxSeconds.coerceIn(0L, 300L))
            .putBoolean("${prefix}pre_open_skip_allowed", group.preOpenSkipAllowed)
            .putBoolean("${prefix}daily_enabled", group.dailyEnabled)
            .putLong(
                "${prefix}daily_limit_seconds",
                group.dailyLimitSeconds.coerceIn(MIN_LIMIT_SECONDS, MAX_LIMIT_SECONDS),
            )
            .putBoolean("${prefix}per_launch_enabled", group.perLaunchEnabled)
            .putLong(
                "${prefix}per_launch_limit_seconds",
                group.perLaunchLimitSeconds.coerceIn(MIN_LIMIT_SECONDS, MAX_LIMIT_SECONDS),
            )
            .putBoolean("${prefix}schedule_enabled", scheduleEnabled)
            .putString("${prefix}schedule_mode", group.scheduleMode.name)
            .putString("${prefix}schedule_windows", ScheduleCodec.encode(scheduleWindows))
            .putBoolean("${prefix}cooldown_enabled", cooldownEnabled)
            .putLong(
                "${prefix}cooldown_seconds",
                group.cooldownSeconds.coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS),
            )
            .putStringSet("${prefix}packages", members)
            .putLong(
                "${prefix}${RuleContract.KEY_GROUP_RUNTIME_REVISION}",
                RuleRuntimeIdentity.groupRevision(runtimeGroup),
            )
            .putLong(
                "${prefix}${RuleContract.KEY_GROUP_MEMBERSHIP_REVISION}",
                RuleRuntimeIdentity.groupMembershipRevision(runtimeGroup),
            )
            .putLong("${prefix}version", nextVersion)
        if (!effectiveGroupEnabled || !cooldownEnabled) {
            removeGroupCooldownRuntime(editor, prefix)
        }
        if (!effectiveGroupEnabled || !group.perLaunchEnabled) {
            removeGroupSessionRuntime(editor, prefix)
        }
        previousMembers.filterNot { it in members }.forEach { packageName ->
            if (prefs.getString("$KEY_PACKAGE_GROUP_PREFIX$packageName", null) == groupId) {
                editor.remove("$KEY_PACKAGE_GROUP_PREFIX$packageName")
            }
            editor.putLong("$KEY_PACKAGE_GROUP_VERSION_PREFIX$packageName", nextVersion)
        }
        members.forEach { packageName ->
            editor.putString("$KEY_PACKAGE_GROUP_PREFIX$packageName", groupId)
            editor.putLong("$KEY_PACKAGE_GROUP_VERSION_PREFIX$packageName", nextVersion)
        }
        (previousMembers + members).forEach { pkg ->
            val old = getRule(pkg).dailyReductionPlan
            if (old != null) editor.putString("${prefix(pkg)}daily_reduction", DailyReductionPolicy.encode(
                reconcileReduction(old, getRule(pkg).dailyEnabled, pkg in members)))
        }
        val persisted = editor.commit()
        if (persisted) {
            members.forEach(::grantRuleAccess)
            makePreferencesReadable()
            com.liuml.apptimelimiter.ipc.XposedRootSchedule.refresh(appContext)
        }
        return persisted
    }

    fun getGroupCooldownRecord(groupId: String): SharedCooldownRecord = synchronized(GROUP_COOLDOWN_LOCK) {
        CooldownClock.requireOwner(appContext, prefs)
        if (groupId.isBlank()) return@synchronized SharedCooldownRecord()
        val prefix = groupPrefix(groupId)
        val stored = SharedCooldownRecord(
            startedAtMillis = prefs.getLong("${prefix}runtime_cooldown_started_at", 0L),
            endsAtMillis = prefs.getLong("${prefix}runtime_cooldown_ends_at", 0L),
            incidentId = prefs.getString("${prefix}runtime_cooldown_incident", null).orEmpty(),
            sourcePackage = prefs.getString(
                "${prefix}runtime_cooldown_source_package",
                null,
            ).orEmpty(),
            startedAtElapsedMillis = prefs.getLong("${prefix}runtime_cooldown_started_elapsed_at", 0L),
            endsAtElapsedMillis = prefs.getLong("${prefix}runtime_cooldown_ends_elapsed_at", 0L),
            bootCount = prefs.getInt("${prefix}runtime_cooldown_boot_count", -1),
        )
        val record = SharedCooldownPolicy.rebase(stored, System.currentTimeMillis(),
            SystemClock.elapsedRealtime(), CooldownClock.bootCount(appContext))
        if (record.copy(validatedBootCount = -1) != stored) {
            CooldownClock.commit(prefs, prefs.edit()
                .putLong("${prefix}runtime_cooldown_started_elapsed_at", record.startedAtElapsedMillis)
                .putLong("${prefix}runtime_cooldown_ends_elapsed_at", record.endsAtElapsedMillis)
                .putInt("${prefix}runtime_cooldown_boot_count", record.bootCount))
            makePreferencesReadable()
        }
        record
    }

    /**
     * Clears only the active runtime window after it has expired. The bounded incident history is
     * deliberately retained so the same exhausted daily/session event cannot restart cooldown.
     */
    fun consumeExpiredGroupCooldown(
        groupId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): SharedCooldownRecord? = synchronized(GROUP_COOLDOWN_LOCK) {
        val record = getGroupCooldownRecord(groupId)
        if (
            record.endsAtMillis <= 0L ||
            SharedCooldownPolicy.remainingMillisDual(
                record,
                nowMillis,
                SystemClock.elapsedRealtime(),
                CooldownClock.bootCount(appContext),
            ) > 0L
        ) {
            return@synchronized null
        }
        val editor = prefs.edit()
        removeGroupCooldownRuntime(editor, groupPrefix(groupId))
        CooldownClock.commit(prefs, editor)
        makePreferencesReadable()
        record
    }

    fun claimHookGroupCooldown(
        groupId: String,
        incidentId: String,
        sourcePackage: String,
        processSession: String,
        occurredAtMillis: Long,
        durationMillis: Long,
        nowMillis: Long,
        nowElapsedMillis: Long,
        visibleSharedPage: SharedExtensionIdentity? = null,
    ): SharedCooldownClaim? = synchronized(STORAGE_LIFECYCLE_LOCK) {
        val prefix = "group-launch|$groupId|"
        if (incidentId.startsWith(prefix)) {
            val round = incidentId.removePrefix(prefix)
            val group = groupForPackage(sourcePackage) ?: return@synchronized null
            val boot = CooldownClock.bootCount(appContext)
            if (group.id != groupId || !groupExtensionSessionMatches(group, round, boot) ||
                activeExtensionForRound(sourcePackage, round, boot, nowElapsedMillis) != null
            ) return@synchronized null
            if (processSession.isNotBlank() && !groupOpportunityOwnerIsCurrent(groupId, sourcePackage, processSession)) {
                // A natural end is reported by the original target only after the visible manager
                // page closes the shared offer. Do not start cooldown while that offer can grant time.
                val page = visibleSharedPage ?: return@synchronized null
                val owner = OpportunityOwner(sourcePackage, processSession, page.incident)
                val row = readOpportunityLedger(sourcePackage).sessions.optJSONObject(round) ?: return@synchronized null
                val scope = "$groupId|${group.version}|${getGlobalSettings().protectionModeGeneration}"
                if (!row.optBoolean("shared_handoff") || row.optInt("boot", -1) != boot ||
                    row.optString("entry_day") != LocalDate.now().toString() || row.optString("entry_identity") != scope ||
                    row.optString("phase") != ExtensionOpportunity.Phase.CLOSED.name || !row.hasOwner(owner) ||
                    getGroupPerLaunchSession(groupId).activeOwnerId.isNotEmpty()
                ) return@synchronized null
                try {
                    checkSharedExtensionOwner(group, sourcePackage, owner, round,
                        extensionAuthorityIdentity(sourcePackage), page)
                } catch (_: SharedExtensionRejected) {
                    return@synchronized null
                }
            }
        }
        claimGroupCooldown(groupId, incidentId, sourcePackage, occurredAtMillis, durationMillis, nowMillis, nowElapsedMillis)
    }

    fun claimGroupCooldown(
        groupId: String,
        incidentId: String,
        sourcePackage: String,
        occurredAtMillis: Long,
        durationMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        nowElapsedMillis: Long = SystemClock.elapsedRealtime(),
    ): SharedCooldownClaim = synchronized(GROUP_COOLDOWN_LOCK) {
        val cooldownBoot = CooldownClock.bootCount(appContext)
        check(durationMillis <= 0L || cooldownBoot >= 0) { "Cooldown boot identity unavailable" }
        val prefix = groupPrefix(groupId)
        val handledKey = "${prefix}runtime_cooldown_handled_incidents"
        val handled = prefs.getString(handledKey, null)
            .orEmpty()
            .lineSequence()
            .filter(String::isNotBlank)
            .toList()
        val claim = SharedCooldownPolicy.claim(
            existingRecord = getGroupCooldownRecord(groupId),
            handledIncidentIds = handled,
            incidentId = incidentId,
            sourcePackage = sourcePackage,
            occurredAtMillis = occurredAtMillis,
            durationMillis = durationMillis,
            nowMillis = nowMillis,
            nowElapsedMillis = nowElapsedMillis,
            nowBootCount = cooldownBoot,
        )
        val editor = prefs.edit()
            .putString(handledKey, claim.handledIncidentIds.joinToString("\n"))
        if (claim.record.endsAtMillis > 0L) {
            editor
                .putLong(
                    "${prefix}runtime_cooldown_started_at",
                    claim.record.startedAtMillis,
                )
                .putLong("${prefix}runtime_cooldown_ends_at", claim.record.endsAtMillis)
                .putLong("${prefix}runtime_cooldown_started_elapsed_at", claim.record.startedAtElapsedMillis)
                .putLong("${prefix}runtime_cooldown_ends_elapsed_at", claim.record.endsAtElapsedMillis)
                .putInt("${prefix}runtime_cooldown_boot_count", claim.record.bootCount)
                .putString("${prefix}runtime_cooldown_incident", claim.record.incidentId)
                .putString(
                    "${prefix}runtime_cooldown_source_package",
                    claim.record.sourcePackage,
                )
        } else {
            removeGroupCooldownRuntime(editor, prefix)
        }
        CooldownClock.commit(prefs, editor)
        makePreferencesReadable()
        claim
    }

    fun getGroupPerLaunchSession(groupId: String): SharedGroupSessionRecord {
        if (groupId.isBlank()) return SharedGroupSessionRecord()
        val prefix = groupPrefix(groupId)
        return SharedGroupSessionRecord(
            groupVersion = prefs.getLong("${prefix}runtime_session_group_version", Long.MIN_VALUE),
            memberSetRevision = prefs.getLong(
                "${prefix}runtime_session_member_revision",
                Long.MIN_VALUE,
            ),
            bootCount = prefs.getInt("${prefix}runtime_session_boot_count", Int.MIN_VALUE),
            sessionId = prefs.getString("${prefix}runtime_session_id", null).orEmpty(),
            usedMillis = prefs.getLong("${prefix}runtime_session_used_ms", 0L),
            activeOwnerId = prefs.getString("${prefix}runtime_session_owner", null).orEmpty(),
            ownerLastSeenElapsedMillis = prefs.getLong(
                "${prefix}runtime_session_owner_seen_elapsed_ms",
                0L,
            ),
            inactiveSinceElapsedMillis = prefs.getLong(
                "${prefix}runtime_session_inactive_elapsed_ms",
                0L,
            ),
            handledSegmentIds = prefs.getString(
                "${prefix}runtime_session_handled_segments",
                null,
            ).orEmpty().lineSequence().filter(String::isNotBlank).toList(),
        )
    }

    fun updateGroupPerLaunchSession(
        groupId: String,
        action: SharedGroupSessionAction,
        groupVersion: Long,
        bootCount: Int,
        ownerId: String,
        expectedSessionId: String,
        segmentId: String,
        segmentMillis: Long,
        nowElapsedMillis: Long,
        resetGapMillis: Long,
        settlementLaunch: SharedExtensionIdentity? = null,
    ): SharedGroupSessionUpdate = synchronized(STORAGE_LIFECYCLE_LOCK) {
        val prefix = groupPrefix(groupId)
        val memberSetRevision = getGroup(groupId)
            ?.let(RuleRuntimeIdentity::groupMembershipRevision)
            ?: Long.MIN_VALUE
        val before = getGroupPerLaunchSession(groupId)
        val update = SharedGroupSessionPolicy.update(
            existing = before,
            action = action,
            groupVersion = groupVersion,
            bootCount = bootCount,
            ownerId = ownerId,
            expectedSessionId = expectedSessionId,
            generatedSessionId = UUID.randomUUID().toString(),
            segmentId = segmentId,
            segmentMillis = segmentMillis,
            nowElapsedMillis = nowElapsedMillis,
            resetGapMillis = resetGapMillis,
            memberSetRevision = memberSetRevision,
        )
        val record = update.record
        check(
            prefs.edit()
                .putLong("${prefix}runtime_session_group_version", record.groupVersion)
                .putLong(
                    "${prefix}runtime_session_member_revision",
                    record.memberSetRevision,
                )
                .putInt("${prefix}runtime_session_boot_count", record.bootCount)
                .putString("${prefix}runtime_session_id", record.sessionId)
                .putLong("${prefix}runtime_session_used_ms", record.usedMillis)
                .putString("${prefix}runtime_session_owner", record.activeOwnerId)
                .putLong(
                    "${prefix}runtime_session_owner_seen_elapsed_ms",
                    record.ownerLastSeenElapsedMillis,
                )
                .putLong(
                    "${prefix}runtime_session_inactive_elapsed_ms",
                    record.inactiveSinceElapsedMillis,
                )
                .putString(
                    "${prefix}runtime_session_handled_segments",
                    record.handledSegmentIds.joinToString("\n"),
                )
                .commit(),
        ) { "Failed to persist group per-launch session" }
        val verified = settlementLaunch?.takeIf {
            val group = groupForPackage(it.packageName)
            group?.id == groupId && group.version == groupVersion && group.enabled && group.perLaunchEnabled &&
                getGlobalSettings().protectionMode == ProtectionMode.XPOSED &&
                it.authorityIdentity == extensionAuthorityIdentity(it.packageName)
        }
        val settled = SharedExtensionHandoffPolicy.afterUpdate(
            settledExtensionPages[groupId], verified, action, ownerId, expectedSessionId, before, update,
        )
        if (settled == null) settledExtensionPages.remove(groupId)
        else {
            settledExtensionPages[groupId] = settled
            if (settledExtensionPages.size > 128) settledExtensionPages.remove(settledExtensionPages.keys.first())
        }
        val sharedLeaveOutcome = when {
            settlementLaunch == null -> null
            verified == null -> "authority_changed"
            update.restarted || update.staleRequest -> "round_changed"
            ownerId != before.activeOwnerId -> "owner_changed"
            !update.segmentAccepted -> "segment_rejected"
            settled == null -> "scope_rejected"
            else -> "settled"
        }
        update.copy(sharedLeaveOutcome = sharedLeaveOutcome)
    }

    fun deleteGroup(groupId: String): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        deleteGroupLocked(groupId)
    }

    private fun deleteGroupLocked(groupId: String): Boolean {
        val existing = getGroup(groupId) ?: return true
        val prefix = groupPrefix(groupId)
        val groupIds = prefs.getStringSet(KEY_GROUP_IDS, emptySet()).orEmpty().toMutableSet()
            .apply { remove(groupId) }
        val removalVersion = MonotonicVersionPolicy.next(
            previousVersion = existing.version,
            wallClockMillis = System.currentTimeMillis(),
        )
        val editor = prefs.edit().putStringSet(KEY_GROUP_IDS, groupIds)
        existing.packageNames.forEach { packageName ->
            if (prefs.getString("$KEY_PACKAGE_GROUP_PREFIX$packageName", null) == groupId) {
                editor.remove("$KEY_PACKAGE_GROUP_PREFIX$packageName")
            }
            editor.putLong(
                "$KEY_PACKAGE_GROUP_VERSION_PREFIX$packageName",
                removalVersion,
            )
            getRule(packageName).dailyReductionPlan?.let { p ->
                editor.putString("${prefix(packageName)}daily_reduction", DailyReductionPolicy.encode(
                    reconcileReduction(p, getRule(packageName).dailyEnabled, false)))
            }
        }
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach(editor::remove)
        val persisted = editor.commit()
        if (persisted) {
            makePreferencesReadable()
            com.liuml.apptimelimiter.ipc.XposedRootSchedule.refresh(appContext)
        }
        return persisted
    }

    fun getGlobalSettings(): GlobalSettings {
        val protectionMode = readProtectionMode()
        val storedMode = prefs.getString(KEY_PROTECTION_MODE, null)
        val legacyRootEnabled = devicePreferences.getBoolean(KEY_ROOT_ENHANCEMENT_ENABLED, false)
        val legacyShizukuEnabled =
            storedMode == "ACCESSIBILITY_SHIZUKU" ||
                (storedMode == null && prefs.getBoolean(KEY_SHIZUKU_ENHANCEMENT_ENABLED, false))
        val accessibilityEnhancement = devicePreferences
            .getString(KEY_ACCESSIBILITY_FORCE_STOP_ENHANCEMENT, null)
            ?.let { runCatching { ForceStopEnhancement.valueOf(it) }.getOrNull() }
            ?: when {
                protectionMode == ProtectionMode.ACCESSIBILITY && legacyRootEnabled ->
                    ForceStopEnhancement.ROOT
                protectionMode == ProtectionMode.ACCESSIBILITY && legacyShizukuEnabled ->
                    ForceStopEnhancement.SHIZUKU
                else -> ForceStopEnhancement.NONE
            }
        return GlobalSettings(
        childLockEnabled = prefs.getBoolean(KEY_CHILD_LOCK_ENABLED, false),
        exitWarningEnabled = prefs.getBoolean(KEY_EXIT_WARNING_ENABLED, true),
        sessionReplan = readSessionReplan(),
        fullScreenExitWarningEnabled = prefs.getBoolean(
            KEY_FULL_SCREEN_EXIT_WARNING_ENABLED,
            false,
        ),
        exitWarningVibrationEnabled = prefs.getBoolean(
            KEY_EXIT_WARNING_VIBRATION_ENABLED,
            false,
        ),
        usageMilestoneReminderEnabled = prefs.getBoolean(
            KEY_USAGE_MILESTONE_REMINDER_ENABLED,
            false,
        ),
        openUsageTipEnabled = prefs.getBoolean("global.open_usage_tip_enabled", true),
        languageMode = prefs.getString(KEY_LANGUAGE_MODE, AppLanguageMode.SYSTEM.name)
            ?.let { runCatching { AppLanguageMode.valueOf(it) }.getOrNull() }
            ?: AppLanguageMode.SYSTEM,
        themeMode = prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.name)
            ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.SYSTEM,
        themeColor = ThemeColorPolicy.parse(prefs.getString(KEY_THEME_COLOR, null)),
        timeQuotesEnabled = prefs.getBoolean(KEY_TIME_QUOTES_ENABLED, true),
        builtInTimeQuotesEnabled = prefs.getBoolean(KEY_BUILT_IN_TIME_QUOTES_ENABLED, true),
        customTimeQuotes = TimeQuotePolicy.parseCustomQuotes(
            prefs.getString(KEY_CUSTOM_TIME_QUOTES, "").orEmpty(),
        ),
        automaticUpdateCheckEnabled = prefs.getBoolean(
            KEY_AUTOMATIC_UPDATE_CHECK_ENABLED,
            true,
        ),
        protectionMode = protectionMode,
        protectionModeGeneration = prefs.getLong(
            KEY_PROTECTION_MODE_GENERATION,
            DEFAULT_PROTECTION_MODE_GENERATION,
        ).coerceAtLeast(DEFAULT_PROTECTION_MODE_GENERATION),
        nonRootCompatibilityMode = prefs.getString(
            KEY_NON_ROOT_COMPATIBILITY_MODE,
            NonRootCompatibilityMode.STANDARD.name,
        )?.let {
            runCatching { NonRootCompatibilityMode.valueOf(it) }.getOrNull()
        } ?: NonRootCompatibilityMode.STANDARD,
        extensionEnabled = prefs.getBoolean(KEY_EXTENSION_ENABLED, true),
        extensionSeconds = prefs.getLong(KEY_EXTENSION_SECONDS, DEFAULT_EXTENSION_SECONDS)
            .coerceIn(MIN_EXTENSION_SECONDS, MAX_EXTENSION_SECONDS),
        extensionDailyLimit = ExtensionQuotaPolicy.normalizeDailyLimit(
            prefs.getLong(
                KEY_EXTENSION_DAILY_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT.toLong(),
            ),
        ),
        extensionSessionLimit = ExtensionQuotaPolicy.normalizeSessionLimit(
            prefs.getLong(KEY_EXTENSION_SESSION_LIMIT, ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT.toLong()).toInt(),
        ),
        extensionFreeDailyLimit = ExtensionQuotaPolicy.normalizeFreeDailyLimit(
            ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT,
            ExtensionQuotaPolicy.normalizeDailyLimit(
                prefs.getLong(KEY_EXTENSION_DAILY_LIMIT, ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT.toLong()),
            ),
        ),
        diagnosticsEnabled = prefs.getBoolean(KEY_DIAGNOSTICS_ENABLED, true),
        launcherIconHidden = prefs.getBoolean(KEY_LAUNCHER_ICON_HIDDEN, false),
        usageStatsEnabled = prefs.getBoolean(KEY_USAGE_STATS_ENABLED, true),
        limitEnforcementMode = LimitEnforcementPolicy.parseMode(
            prefs.getString(KEY_LIMIT_ENFORCEMENT_MODE, null),
        ),
        xposedRootEnhancementEnabled = devicePreferences.getBoolean(
            KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED,
            protectionMode == ProtectionMode.XPOSED && legacyRootEnabled,
        ),
        accessibilityForceStopEnhancement = accessibilityEnhancement,
        pomodoroConfig = runCatching {
            val json = org.json.JSONObject(prefs.getString("global.pomodoro_config", "{}"))
            com.liuml.apptimelimiter.core.PomodoroConfig(
                focusMinutes = json.optInt("focusMinutes", 25),
                shortBreakMinutes = json.optInt("shortBreakMinutes", 5),
                longBreakMinutes = json.optInt("longBreakMinutes", 15),
                longBreakInterval = json.optInt("longBreakInterval", 4),
                excludedPackages = json.optJSONArray("excludedPackages")?.let { array ->
                    (0 until array.length()).map { array.getString(it) }.toSet()
                }.orEmpty(),
            ).takeIf { it.isValid() }
        }.getOrNull() ?: com.liuml.apptimelimiter.core.PomodoroConfig(),
        )
    }

    fun saveGlobalSettings(settings: GlobalSettings): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        saveGlobalSettingsLocked(settings)
    }

    fun readSessionReplan(): SessionReplanPolicy.Setting =
        SessionReplanPolicy.read(prefs.all) ?: SessionReplanPolicy.Setting(enabled = false)

    private fun SharedPreferences.Editor.putSessionReplan(enabled: Boolean): SharedPreferences.Editor {
        val setting = SessionReplanPolicy.change(readSessionReplan(), enabled, System.currentTimeMillis())
        if (setting.revision > 0L) {
            putBoolean(SessionReplanPolicy.ENABLED_KEY, setting.enabled)
            putLong(SessionReplanPolicy.REVISION_KEY, setting.revision)
        }
        return this
    }

    private fun saveGlobalSettingsLocked(settings: GlobalSettings): Boolean {
        if (!settings.pomodoroConfig.isValid()) return false
        val persisted = stageGlobalSettings(prefs.edit(), settings).commit()
        if (persisted) {
            devicePreferences.edit()
                .putBoolean(KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED, settings.xposedRootEnhancementEnabled)
                .putString(KEY_ACCESSIBILITY_FORCE_STOP_ENHANCEMENT, settings.accessibilityForceStopEnhancement.name)
                .putBoolean(KEY_ROOT_ENHANCEMENT_ENABLED, if (settings.protectionMode == ProtectionMode.XPOSED) {
                    settings.xposedRootEnhancementEnabled
                } else settings.accessibilityForceStopEnhancement == ForceStopEnhancement.ROOT)
                .commit()
            makePreferencesReadable()
            com.liuml.apptimelimiter.ipc.XposedRootSchedule.refresh(appContext)
        }
        return persisted
    }

    private fun stageGlobalSettings(editor: SharedPreferences.Editor, settings: GlobalSettings): SharedPreferences.Editor {
        val previousMode = readProtectionMode()
        val previousGeneration = prefs.getLong(
            KEY_PROTECTION_MODE_GENERATION,
            DEFAULT_PROTECTION_MODE_GENERATION,
        ).coerceAtLeast(DEFAULT_PROTECTION_MODE_GENERATION)
        val protectionModeGeneration = ProtectionModePolicy.nextGeneration(
            previousMode = previousMode,
            requestedMode = settings.protectionMode,
            previousGeneration = maxOf(previousGeneration, settings.protectionModeGeneration),
            wallClockMillis = System.currentTimeMillis(),
        )
        return editor
            .putBoolean(KEY_CHILD_LOCK_ENABLED, settings.childLockEnabled)
            .putBoolean(KEY_EXIT_WARNING_ENABLED, settings.exitWarningEnabled)
            .putSessionReplan(settings.sessionReplan.enabled)
            .putBoolean(
                KEY_FULL_SCREEN_EXIT_WARNING_ENABLED,
                settings.fullScreenExitWarningEnabled,
            )
            .putBoolean(
                KEY_EXIT_WARNING_VIBRATION_ENABLED,
                settings.exitWarningVibrationEnabled,
            )
            .putBoolean(
                KEY_USAGE_MILESTONE_REMINDER_ENABLED,
                settings.usageMilestoneReminderEnabled,
            )
            .putString(KEY_LANGUAGE_MODE, settings.languageMode.name)
            .putBoolean("global.open_usage_tip_enabled", settings.openUsageTipEnabled)
            .putString(KEY_THEME_MODE, settings.themeMode.name)
            .putString(KEY_THEME_COLOR, settings.themeColor.name)
            .putBoolean(KEY_TIME_QUOTES_ENABLED, settings.timeQuotesEnabled)
            .putBoolean(
                KEY_BUILT_IN_TIME_QUOTES_ENABLED,
                settings.builtInTimeQuotesEnabled,
            )
            .putString(
                KEY_CUSTOM_TIME_QUOTES,
                TimeQuotePolicy.encode(settings.customTimeQuotes),
            )
            .putBoolean(
                KEY_AUTOMATIC_UPDATE_CHECK_ENABLED,
                settings.automaticUpdateCheckEnabled,
            )
            .putString(KEY_PROTECTION_MODE, settings.protectionMode.name)
            .putLong(KEY_PROTECTION_MODE_GENERATION, protectionModeGeneration)
            // Keep the previous booleans mirrored for downgrade compatibility. The enum remains
            // authoritative and prevents contradictory combinations in current code.
            .putBoolean(KEY_NON_ROOT_PROTECTION_ENABLED, settings.protectionMode.usesNonRoot)
            .putString(
                KEY_NON_ROOT_COMPATIBILITY_MODE,
                settings.nonRootCompatibilityMode.name,
            )
            .putBoolean(
                KEY_SHIZUKU_ENHANCEMENT_ENABLED,
                settings.protectionMode == ProtectionMode.ACCESSIBILITY &&
                    settings.accessibilityForceStopEnhancement == ForceStopEnhancement.SHIZUKU,
            )
            .putBoolean(KEY_EXTENSION_ENABLED, settings.extensionEnabled)
            .putLong(
                KEY_EXTENSION_SECONDS,
                settings.extensionSeconds.coerceIn(MIN_EXTENSION_SECONDS, MAX_EXTENSION_SECONDS),
            )
            .putLong(
                KEY_EXTENSION_DAILY_LIMIT,
                ExtensionQuotaPolicy.normalizeDailyLimit(settings.extensionDailyLimit).toLong(),
            )
            .putLong(KEY_EXTENSION_SESSION_LIMIT, ExtensionQuotaPolicy.normalizeSessionLimit(settings.extensionSessionLimit).toLong())
            .putLong(
                KEY_EXTENSION_FREE_DAILY_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT.toLong(),
            )
            .putBoolean(KEY_DIAGNOSTICS_ENABLED, settings.diagnosticsEnabled)
            .putBoolean(KEY_LAUNCHER_ICON_HIDDEN, settings.launcherIconHidden)
            .putBoolean(KEY_USAGE_STATS_ENABLED, settings.usageStatsEnabled)
            .putString(KEY_LIMIT_ENFORCEMENT_MODE, settings.limitEnforcementMode.name)
            .putString("global.pomodoro_config", encodePomodoroConfig(settings.pomodoroConfig))
    }

    private fun readProtectionMode(): ProtectionMode = ProtectionModePolicy.parse(
        storedValue = prefs.getString(KEY_PROTECTION_MODE, null),
        legacyNonRootEnabled = prefs.getBoolean(KEY_NON_ROOT_PROTECTION_ENABLED, false),
        legacyShizukuEnabled = prefs.getBoolean(KEY_SHIZUKU_ENHANCEMENT_ENABLED, false),
    )

    private fun writeRule(
        editor: SharedPreferences.Editor,
        rule: AppRule,
        version: Long,
    ) {
        val prefix = prefix(rule.packageName)
        val windows = rule.scheduleWindows.filter(ScheduleWindow::isValid).take(ScheduleCodec.MAX_WINDOWS)
        val scheduleEnabled = rule.scheduleEnabled && windows.isNotEmpty()
        val cooldownEnabled = rule.cooldownEnabled &&
            CooldownPolicy.canEnable(rule.dailyEnabled, rule.perLaunchEnabled)
        editor
            .putBoolean(
                "${prefix}enabled",
                rule.enabled && RuleActivationPolicy.shouldEnablePersonalRule(
                    dailyEnabled = rule.dailyEnabled,
                    perLaunchEnabled = rule.perLaunchEnabled,
                    scheduleEnabled = scheduleEnabled,
                    sessionPlanningEnabled = rule.sessionPlanningEnabled,
                    preOpenWaitEnabled = rule.preOpenWaitEnabled,
                    dailyLaunchLimitEnabled = rule.dailyLaunchLimitEnabled,
                ),
            )
            .putBoolean("${prefix}session_planning_enabled", rule.sessionPlanningEnabled)
            .putBoolean("${prefix}pre_open_wait_enabled", rule.preOpenWaitEnabled)
            .putLong("${prefix}pre_open_wait_seconds", rule.preOpenWaitSeconds.coerceIn(0L, 300L))
            .putBoolean("${prefix}pre_open_wait_escalation_enabled", rule.preOpenWaitEscalationEnabled)
            .putLong("${prefix}pre_open_wait_step_seconds", rule.preOpenWaitStepSeconds.coerceIn(0L, 300L))
            .putLong("${prefix}pre_open_wait_max_seconds", rule.preOpenWaitMaxSeconds.coerceIn(0L, 300L))
            .putBoolean("${prefix}pre_open_skip_allowed", rule.preOpenSkipAllowed)
            .putBoolean("${prefix}daily_launch_limit_enabled", rule.dailyLaunchLimitEnabled)
            .putInt("${prefix}daily_launch_limit", rule.dailyLaunchLimit.coerceIn(1, 50))
            .putBoolean("${prefix}daily_enabled", rule.dailyEnabled)
            .putLong("${prefix}daily_limit_seconds", rule.dailyLimitSeconds)
            .putString("${prefix}daily_reduction", DailyReductionPolicy.encode(rule.dailyReductionPlan))
            .putBoolean("${prefix}allow_ordinary_extension", rule.allowOrdinaryExtension)
            .putBoolean("${prefix}per_launch_enabled", rule.perLaunchEnabled)
            .putLong("${prefix}per_launch_limit_seconds", rule.perLaunchLimitSeconds)
            .putBoolean("${prefix}schedule_enabled", scheduleEnabled)
            .putString("${prefix}schedule_mode", rule.scheduleMode.name)
            .putString("${prefix}schedule_windows", ScheduleCodec.encode(windows))
            .putBoolean("${prefix}cooldown_enabled", cooldownEnabled)
            .putLong("${prefix}cooldown_seconds", rule.cooldownSeconds)
            .putLong("${prefix}limit_seconds", if (rule.dailyEnabled) rule.dailyLimitSeconds else rule.perLaunchLimitSeconds)
            .putString("${prefix}mode", if (rule.dailyEnabled) RuleMode.DAILY.name else RuleMode.PER_LAUNCH.name)
            .putLong("${prefix}version", version)
    }

    private fun writeGroup(
        editor: SharedPreferences.Editor,
        group: AppGroup,
        version: Long,
    ) {
        val prefix = groupPrefix(group.id)
        val windows = group.scheduleWindows.filter(ScheduleWindow::isValid).take(ScheduleCodec.MAX_WINDOWS)
        val scheduleEnabled = group.scheduleEnabled && windows.isNotEmpty()
        val cooldownEnabled = group.cooldownEnabled &&
            CooldownPolicy.canEnable(group.dailyEnabled, group.perLaunchEnabled)
        val effectiveEnabled = group.enabled && group.packageNames.isNotEmpty() &&
            (group.dailyEnabled || group.perLaunchEnabled || scheduleEnabled || group.preOpenGateEnabled)
        editor
            .putString("${prefix}name", group.name.trim().take(MAX_GROUP_NAME_LENGTH))
            .putBoolean("${prefix}enabled", effectiveEnabled)
            .putBoolean("${prefix}session_planning_enabled", group.sessionPlanningEnabled)
            .putBoolean("${prefix}pre_open_wait_enabled", group.preOpenWaitEnabled)
            .putLong("${prefix}pre_open_wait_seconds", group.preOpenWaitSeconds.coerceIn(0L, 300L))
            .putBoolean("${prefix}pre_open_wait_escalation_enabled", group.preOpenWaitEscalationEnabled)
            .putLong("${prefix}pre_open_wait_step_seconds", group.preOpenWaitStepSeconds.coerceIn(0L, 300L))
            .putLong("${prefix}pre_open_wait_max_seconds", group.preOpenWaitMaxSeconds.coerceIn(0L, 300L))
            .putBoolean("${prefix}pre_open_skip_allowed", group.preOpenSkipAllowed)
            .putBoolean("${prefix}daily_enabled", group.dailyEnabled)
            .putLong("${prefix}daily_limit_seconds", group.dailyLimitSeconds)
            .putBoolean("${prefix}per_launch_enabled", group.perLaunchEnabled)
            .putLong("${prefix}per_launch_limit_seconds", group.perLaunchLimitSeconds)
            .putBoolean("${prefix}schedule_enabled", scheduleEnabled)
            .putString("${prefix}schedule_mode", group.scheduleMode.name)
            .putString("${prefix}schedule_windows", ScheduleCodec.encode(windows))
            .putBoolean("${prefix}cooldown_enabled", cooldownEnabled)
            .putLong("${prefix}cooldown_seconds", group.cooldownSeconds)
            .putStringSet("${prefix}packages", group.packageNames)
            .putLong("${prefix}version", version)
        group.packageNames.forEach { packageName ->
            editor
                .putString("$KEY_PACKAGE_GROUP_PREFIX$packageName", group.id)
                .putLong("$KEY_PACKAGE_GROUP_VERSION_PREFIX$packageName", version)
        }
    }

    private fun writePortableAndDeviceSettings(
        editor: SharedPreferences.Editor,
        portable: PortableGlobalSettings,
        device: GlobalSettings,
        protectionModeGeneration: Long,
    ) {
        val out = editor
            .putBoolean(KEY_CHILD_LOCK_ENABLED, device.childLockEnabled)
            .putBoolean(KEY_EXIT_WARNING_ENABLED, portable.exitWarningEnabled)
            .putSessionReplan(portable.sessionReplanEnabled ?: device.sessionReplan.enabled)
            .putBoolean(KEY_FULL_SCREEN_EXIT_WARNING_ENABLED, portable.fullScreenExitWarningEnabled)
            .putBoolean(KEY_EXIT_WARNING_VIBRATION_ENABLED, portable.exitWarningVibrationEnabled)
            .putBoolean(
                KEY_USAGE_MILESTONE_REMINDER_ENABLED,
                portable.usageMilestoneReminderEnabled,
            )
            .putBoolean("global.open_usage_tip_enabled", portable.openUsageTipEnabled)
            .putString(KEY_LANGUAGE_MODE, portable.languageMode.name)
            .putString(KEY_THEME_MODE, portable.themeMode.name)
            .putString(KEY_THEME_COLOR, portable.themeColor.name)
            .putBoolean(KEY_TIME_QUOTES_ENABLED, portable.timeQuotesEnabled)
            .putBoolean(KEY_BUILT_IN_TIME_QUOTES_ENABLED, portable.builtInTimeQuotesEnabled)
            .putString(KEY_CUSTOM_TIME_QUOTES, TimeQuotePolicy.encode(portable.customTimeQuotes))
            .putBoolean(KEY_AUTOMATIC_UPDATE_CHECK_ENABLED, portable.automaticUpdateCheckEnabled)
            .putString(KEY_PROTECTION_MODE, device.protectionMode.name)
            .putLong(KEY_PROTECTION_MODE_GENERATION, protectionModeGeneration)
            .putBoolean(KEY_NON_ROOT_PROTECTION_ENABLED, device.protectionMode.usesNonRoot)
            .putString(KEY_NON_ROOT_COMPATIBILITY_MODE, device.nonRootCompatibilityMode.name)
            .putBoolean(
                KEY_SHIZUKU_ENHANCEMENT_ENABLED,
                device.protectionMode == ProtectionMode.ACCESSIBILITY &&
                    device.accessibilityForceStopEnhancement == ForceStopEnhancement.SHIZUKU,
            )
            .putLong(KEY_EXTENSION_SECONDS, portable.extensionSeconds.coerceIn(MIN_EXTENSION_SECONDS, MAX_EXTENSION_SECONDS))
            .putBoolean(KEY_EXTENSION_ENABLED, portable.extensionEnabled)
            .putLong(KEY_EXTENSION_DAILY_LIMIT, ExtensionQuotaPolicy.normalizeDailyLimit(portable.extensionDailyLimit).toLong())
            .putLong(KEY_EXTENSION_SESSION_LIMIT, ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT.toLong())
            .putLong(
                KEY_EXTENSION_FREE_DAILY_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT.toLong(),
            )
            .putBoolean(KEY_DIAGNOSTICS_ENABLED, portable.diagnosticsEnabled)
            .putBoolean(KEY_LAUNCHER_ICON_HIDDEN, device.launcherIconHidden)
            .putInt(KEY_MANAGER_UID, android.os.Process.myUid())
            .putBoolean(KEY_USAGE_STATS_ENABLED, portable.usageStatsEnabled)
            .putString(KEY_LIMIT_ENFORCEMENT_MODE, device.limitEnforcementMode.name)
        // A-36：导出永远写全字段；导入旧备份（未携带番茄钟）时不要用编解码默认值覆盖设备。
        val importedPomodoro = portable.pomodoroConfigOrNull()
        if (importedPomodoro != null) {
            out.putString(POMODORO_CONFIG_KEY, encodePomodoroConfig(importedPomodoro))
        } else {
            // editor 已 clear()，这里把导入前的值原样写回，保证"未携带 = 不改动"。
            prefs.getString(POMODORO_CONFIG_KEY, null)?.let { current ->
                out.putString(POMODORO_CONFIG_KEY, current)
            }
        }
    }

    private fun encodePomodoroConfig(config: com.liuml.apptimelimiter.core.PomodoroConfig): String =
        org.json.JSONObject()
            .put("focusMinutes", config.focusMinutes)
            .put("shortBreakMinutes", config.shortBreakMinutes)
            .put("longBreakMinutes", config.longBreakMinutes)
            .put("longBreakInterval", config.longBreakInterval)
            .put("excludedPackages", org.json.JSONArray(config.excludedPackages.sorted()))
            .toString()

    fun grantRuleAccess(packageName: String): Boolean {
        if (!PackageNamePolicy.isValid(packageName) || packageName == appContext.packageName) {
            return false
        }
        return runCatching {
            // A public URI can be accessible without Android recording an explicit grant.
            // Grant read access on a protected, data-free path so Android can retain visibility.
            val targetUid = appContext.packageManager.getApplicationInfo(packageName, 0).uid
            if (hasRuleVisibilityGrant(targetUid)) return@runCatching true
            appContext.grantUriPermission(
                packageName,
                RuleContract.VISIBILITY_URI,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            hasRuleVisibilityGrant(targetUid)
        }.getOrDefault(false)
    }

    /** Reconciles and verifies the legacy/Xposed mirror before an onboarding flow reports ready. */
    fun synchronizeAndVerifyRuleMirror(): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        if (!syncSharedMirrorLocked(primaryPrefs)) return@synchronized false
        // A4 P1-2：镜像只写白名单投影，比较也必须按投影比，否则每次保存都会走全量重写。
        val authoritative = mirrorProjection(primaryPrefs.all)
        val mirrored = runCatching { sharedPrefs.all }.getOrNull() ?: return@synchronized false
        authoritative == mirrored
    }

    internal fun isRuleMirrorCurrent(): Boolean = synchronized(STORAGE_LIFECYCLE_LOCK) {
        runCatching { mirrorProjection(primaryPrefs.all) == sharedPrefs.all }.getOrDefault(false)
    }

    fun verifyRuleProviderGrant(packageName: String): Boolean {
        if (!PackageNamePolicy.isValid(packageName) || packageName == appContext.packageName) {
            return false
        }
        val targetUid = runCatching {
            appContext.packageManager.getApplicationInfo(packageName, 0).uid
        }.getOrNull() ?: return false
        if (packageName !in configuredPackages()) return false
        return hasRuleVisibilityGrant(targetUid)
    }

    private fun hasRuleVisibilityGrant(targetUid: Int): Boolean =
        appContext.checkUriPermission(
            RuleContract.VISIBILITY_URI,
            -1,
            targetUid,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Re-offers provider access after upgrades, data migration, or a reboot that discarded an
     * older temporary grant. A target process can repeat the visibility bridge handshake after
     * each reboot; Context.grantUriPermission itself is not persistable.
     */
    fun reconcileRuleAccess(): RuleAccessReconciliation {
        val packages = configuredPackages().sorted()
        val notInstalled = packages.filter { packageName ->
            try {
                appContext.packageManager.getApplicationInfo(packageName, 0)
                false
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                true
            }
        }.toSet()
        val granted = packages.filterNot { it in notInstalled }.filter(::grantRuleAccess).toSet()
        return RuleAccessReconciliation(
            configuredPackages = packages.toSet(),
            grantedPackages = granted,
            notInstalledPackages = notInstalled,
        )
    }

    @Volatile
    private var mirrorSyncFailures = 0

    /** @return true when the XSharedPreferences mirror reflects the authoritative store. */
    private fun makePreferencesReadable(): Boolean {
        val synced = synchronized(STORAGE_LIFECYCLE_LOCK) {
            syncSharedMirrorLocked(primaryPrefs)
        }
        if (!synced) {
            mirrorSyncFailures += 1
            // The hooked processes read the mirror, not the manager store: a silent failure here
            // means they keep enforcing the previous rule set.
            android.util.Log.e(
                "RuleRepository",
                "MIRROR_WRITE_FAILED failures=$mirrorSyncFailures",
            )
        }
        return synced
    }

    /**
     * Re-projects the usage figures after the statistics writer persisted new data.
     *
     * Idempotent and best-effort: the mirror is derived state, so a failure here must never fail
     * the statistics write that triggered it. Callers are the statistics writer only — do not call
     * this from read paths or per-touch code, or the mirror becomes a write amplifier.
     */
    fun refreshUsageProjection(): Boolean = runCatching { makePreferencesReadable() }
        .getOrElse { failure ->
            android.util.Log.w(
                "RuleRepository",
                "USAGE_PROJECTION_FAILED=${failure.javaClass.simpleName}:${failure.message?.take(120)}",
            )
            false
        }

    /** Number of mirror writes that failed since this process started. */
    fun mirrorSyncFailureCount(): Int = mirrorSyncFailures

    /** Retries the mirror write after a failure; callers use this instead of assuming success. */
    fun retryMirrorSync(): Boolean {
        val synced = makePreferencesReadable()
        if (synced && mirrorSyncFailures > 0) {
            android.util.Log.i("RuleRepository", "MIRROR_WRITE_RECOVERED failures=$mirrorSyncFailures")
        }
        return synced
    }

    /**
     * A4 P1-2 收尾：把“被白名单拒绝且未登记”的键数发布给界面层。
     *
     * 数据层不直接写诊断：`DiagnosticsRepository` 的开关要读 `RuleRepository`，
     * 从镜像写入路径里构造它会绕回同一个构造函数（重入）。所以这里只发布数量，
     * 由 `MainActivity` 在 IO 线程落 `MIRROR_FIELDS_PRUNED`。
     */
    private fun publishMirrorPrune(count: Int) {
        val listener = mirrorPruneListener ?: return
        if (mirrorPruneListenerBusy) return
        mirrorPruneListenerBusy = true
        try {
            runCatching { listener(count) }
        } finally {
            mirrorPruneListenerBusy = false
        }
    }

    internal fun synchronizeAuthoritativeMirrorForRecovery(): Boolean =
        synchronized(STORAGE_LIFECYCLE_LOCK) {
            syncSharedMirrorLocked(primaryPrefs)
        }

    /**
     * A4 P1-2：世界可读镜像的投影。
     *
     * 只保留 [MirrorFieldPolicy] 允许的键，并附带 `mirror_schema`；`runtime.parent_auth.*`
     * 从本次起不再进镜像。`mirror_schema` 只写镜像、不写 `rules_manager`，所以比较时把它
     * 加在投影这一侧。
     */
    private fun mirrorProjection(values: Map<String, *>): Map<String, *> =
        MirrorFieldPolicy.project(values).toMutableMap().apply {
            put(MirrorFieldPolicy.KEY_MIRROR_SCHEMA, MirrorFieldPolicy.SCHEMA)
            // A target may request Root using this hint. The Provider still validates the
            // private settings, package, caller, versions and parent grant before execution.
            put(KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED, devicePreferences.getBoolean(
                KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED,
                devicePreferences.getBoolean(KEY_ROOT_ENHANCEMENT_ENABLED, false),
            ))
            (get(KEY_EXTENSION_SECONDS) as? Long)?.let {
                put(KEY_EXTENSION_SECONDS, it.coerceIn(MIN_EXTENSION_SECONDS, MAX_EXTENSION_SECONDS))
            }
            (get(KEY_EXTENSION_DAILY_LIMIT) as? Long)?.let {
                put(KEY_EXTENSION_DAILY_LIMIT, ExtensionQuotaPolicy.normalizeDailyLimit(it).toLong())
            }
            if (containsKey(KEY_EXTENSION_SESSION_LIMIT)) {
                put(KEY_EXTENSION_SESSION_LIMIT, ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT.toLong())
            }
        }

    /**
     * Projects "today's usage" into the mirror for packages we have a fresh measurement for.
     *
     * Called from every mirror sync, so it inherits the existing cadence: no timer, no polling.
     * Group totals are the **sum of module-measured member usage only**: the mirror carries no
     * system UsageStats figure, so it is not the provider's `max(system, module)` bound. Consumers
     * that show "remaining" must treat a group figure as partial (display used only).
     *
     * A package without a fresh figure gets its keys *removed* rather than written as `0` — the
     * hook must be able to tell "unknown" from "nothing used yet" (see [MirrorUsagePolicy]).
     */
    private fun refreshUsageMirrorLocked(source: SharedPreferences) {
        if (source !== primaryPrefs) return
        val measurementDay = java.time.LocalDate.now()
        val today = measurementDay.toString()
        val nowWall = System.currentTimeMillis()
        val stats = com.liuml.apptimelimiter.statistics.UsageStatsRepository(appContext)
        val packages = source.getStringSet(KEY_PACKAGES, emptySet()).orEmpty().toSortedSet()
        val editor = source.edit()
        var changed = false
        val freshDurations = LinkedHashMap<String, Pair<Long, Long>>() // pkg -> used, measuredAt
        packages.forEach { pkg ->
            val summary = runCatching { stats.controlUsageMirrorEntry(pkg, measurementDay, nowWall) }.getOrNull()
            val prefix = com.liuml.apptimelimiter.core.MirrorUsagePolicy.packagePrefix(pkg)
            val usedKey = prefix + com.liuml.apptimelimiter.core.MirrorUsagePolicy.SUFFIX_TODAY_USED_MS
            val dayKey = prefix + com.liuml.apptimelimiter.core.MirrorUsagePolicy.SUFFIX_DAY
            val atKey = prefix + com.liuml.apptimelimiter.core.MirrorUsagePolicy.SUFFIX_MEASURED_AT_MS
            if (summary != null) {
                val used = summary.durationMillis
                freshDurations[pkg] = used to summary.measuredAtMillis
                if (source.getLong(usedKey, Long.MIN_VALUE) != used) {
                    editor.putLong(usedKey, used); changed = true
                }
                if (source.getString(dayKey, null) != today) {
                    editor.putString(dayKey, today); changed = true
                }
                if (source.getLong(atKey, Long.MIN_VALUE) != summary.measuredAtMillis) {
                    editor.putLong(atKey, summary.measuredAtMillis); changed = true
                }
            } else if (source.contains(usedKey) || source.contains(dayKey) || source.contains(atKey)) {
                editor.remove(usedKey); editor.remove(dayKey); editor.remove(atKey); changed = true
            }
        }
        // Group totals follow the same rule but need every member to be fresh: a partial sum would
        // look authoritative while quietly under-reporting the group's real usage.
        source.getStringSet(KEY_GROUP_IDS, emptySet()).orEmpty().toSortedSet().forEach { groupId ->
            val members = packages.filter { pkg -> source.getString("$KEY_PACKAGE_GROUP_PREFIX$pkg", "") == groupId }
            val prefix = com.liuml.apptimelimiter.core.MirrorUsagePolicy.groupPrefix(groupId)
            val usedKey = prefix + com.liuml.apptimelimiter.core.MirrorUsagePolicy.SUFFIX_TODAY_USED_MS
            val dayKey = prefix + com.liuml.apptimelimiter.core.MirrorUsagePolicy.SUFFIX_DAY
            val atKey = prefix + com.liuml.apptimelimiter.core.MirrorUsagePolicy.SUFFIX_MEASURED_AT_MS
            val fresh = members.isNotEmpty() && members.all { it in freshDurations }
            if (fresh) {
                val used = members.sumOf { freshDurations.getValue(it).first }
                val measuredAt = members.minOf { freshDurations.getValue(it).second }
                if (source.getLong(usedKey, Long.MIN_VALUE) != used) {
                    editor.putLong(usedKey, used); changed = true
                }
                if (source.getString(dayKey, null) != today) {
                    editor.putString(dayKey, today); changed = true
                }
                if (source.getLong(atKey, Long.MIN_VALUE) != measuredAt) {
                    editor.putLong(atKey, measuredAt); changed = true
                }
            } else if (source.contains(usedKey) || source.contains(dayKey) || source.contains(atKey)) {
                editor.remove(usedKey); editor.remove(dayKey); editor.remove(atKey); changed = true
            }
        }
        if (changed) {
            editor.commit()
        }
    }

    private fun syncSharedMirrorLocked(source: SharedPreferences): Boolean {
        refreshUsageMirrorLocked(source)
        val projection = mirrorProjection(source.all)
        val prunedCount = MirrorFieldPolicy.unregisteredDeniedKeys(source.all).size
        val sharedSnapshot = runCatching { sharedPrefs.all }.getOrNull()
        if (sharedSnapshot == projection) {
            makeHookMirrorReadable()
            return true
        }
        val synchronized = runCatching {
            val editor = sharedPrefs.edit().clear()
            copyPreferences(projection, editor)
            editor.commit()
        }.getOrDefault(false)
        if (!synchronized) return false
        makeHookMirrorReadable()
        if (prunedCount > 0) publishMirrorPrune(prunedCount)
        return true
    }

    private fun makeHookMirrorReadable() {
        // XSharedPreferences reads the maintained rule mirror from hooked processes.
        // Re-apply permissions after every commit because Android may replace the XML file.
        val dataDir = File(appContext.applicationInfo.dataDir)
        val sharedPrefsDir = File(dataDir, "shared_prefs")
        val prefsFile = File(sharedPrefsDir, "$PREFS_NAME.xml")
        dataDir.setExecutable(true, false)
        sharedPrefsDir.setReadable(true, false)
        sharedPrefsDir.setExecutable(true, false)
        prefsFile.setReadable(true, false)
    }

    private fun copyPreferences(
        values: Map<String, *>,
        editor: SharedPreferences.Editor,
    ) {
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(
                    key,
                    value.filterIsInstance<String>().toSet(),
                )
            }
        }
    }

    private fun prefix(packageName: String) = "rule.$packageName."
    private fun groupPrefix(groupId: String) = "group.$groupId."

    private fun removeGroupCooldownRuntime(
        editor: SharedPreferences.Editor,
        prefix: String,
    ) {
        editor
            .remove("${prefix}runtime_cooldown_started_at")
            .remove("${prefix}runtime_cooldown_ends_at")
            .remove("${prefix}runtime_cooldown_incident")
            .remove("${prefix}runtime_cooldown_source_package")
            .remove("${prefix}runtime_cooldown_started_elapsed_at")
            .remove("${prefix}runtime_cooldown_ends_elapsed_at")
            .remove("${prefix}runtime_cooldown_boot_count")
    }

    private fun removeGroupSessionRuntime(
        editor: SharedPreferences.Editor,
        prefix: String,
    ) {
        editor
            .remove("${prefix}runtime_session_group_version")
            .remove("${prefix}runtime_session_member_revision")
            .remove("${prefix}runtime_session_boot_count")
            .remove("${prefix}runtime_session_id")
            .remove("${prefix}runtime_session_used_ms")
            .remove("${prefix}runtime_session_owner")
            .remove("${prefix}runtime_session_owner_seen_elapsed_ms")
            .remove("${prefix}runtime_session_inactive_elapsed_ms")
            .remove("${prefix}runtime_session_handled_segments")
    }

    companion object {
        private val FAILED_EXTENSION_STORES = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<SharedPreferences, Boolean>())
        private val GROUP_COOLDOWN_LOCK = Any()

        private val STORAGE_LIFECYCLE_LOCK = Any()
        // A manager restart loses visibility evidence. Never reconstruct it from persisted empty ownership.
        private val settledExtensionPages = LinkedHashMap<String, SharedExtensionSettlement>()

        /** 镜像裁剪计数订阅者（界面层注册）；数据层只发布，不直接写诊断。 */
        @Volatile private var mirrorPruneListener: ((Int) -> Unit)? = null
        @Volatile private var mirrorPruneListenerBusy = false

        /** 注册镜像裁剪订阅者；传 null 取消。重复注册覆盖旧值。 */
        fun observeMirrorPruneListener(listener: ((Int) -> Unit)?) {
            mirrorPruneListener = listener
        }
        private const val KEY_ONBOARDING_SAVE_RECEIPT = "onboarding.authority_receipt"
        private const val PRIMARY_PREFS_NAME = "rules_manager"
        private const val KEY_PRIMARY_STORAGE_INITIALIZED = "storage.primary_initialized"
        const val KEY_SHARED_STORAGE_INITIALIZED = "storage.initialized"
        const val KEY_RULESET_GENERATION = "storage.ruleset_generation"
        const val PREFS_NAME = "rules"
        const val KEY_PACKAGES = "configured_packages"
        private const val KEY_RETAINED_PORTABLE_PACKAGES = MirrorFieldPolicy.KEY_RETAINED_PORTABLE_PACKAGES

        /** True when this package already had a rule store before the current APK was installed. */
        internal fun hadPriorRuleStorage(context: Context): Boolean = runCatching {
            val app = context.applicationContext
            val primary = app.getSharedPreferences(
                PRIMARY_PREFS_NAME,
                Context.MODE_PRIVATE,
            )
            primary.getStringSet(KEY_PACKAGES, emptySet()).orEmpty().isNotEmpty() ||
                primary.getStringSet(KEY_GROUP_IDS, emptySet()).orEmpty().isNotEmpty()
        }.getOrDefault(false)
        const val KEY_GROUP_IDS = "group_ids"
        const val KEY_PACKAGE_GROUP_PREFIX = "package_group."
        const val KEY_PACKAGE_GROUP_VERSION_PREFIX = "package_group_version."
        const val DEFAULT_LIMIT_SECONDS = 30L * 60L
        const val MIN_LIMIT_SECONDS = 1L
        const val MAX_LIMIT_SECONDS = 24L * 60L * 60L
        const val DEFAULT_GROUP_LIMIT_SECONDS = 60L * 60L
        const val DEFAULT_GROUP_NAME = "应用分组"
        const val MAX_GROUP_NAME_LENGTH = 40
        const val MAX_GROUP_MEMBERS = 50
        const val MAX_GROUPS = 50
        const val MAX_GROUP_ID_LENGTH = 64
        const val KEY_EXIT_WARNING_ENABLED = "global.exit_warning_enabled"
        const val KEY_FULL_SCREEN_EXIT_WARNING_ENABLED =
            "global.full_screen_exit_warning_enabled"
        const val KEY_EXIT_WARNING_VIBRATION_ENABLED =
            "global.exit_warning_vibration_enabled"
        const val KEY_USAGE_MILESTONE_REMINDER_ENABLED =
            "global.usage_milestone_reminder_enabled"
        const val KEY_LANGUAGE_MODE = "global.language_mode"
        const val KEY_THEME_MODE = "global.theme_mode"
        const val KEY_THEME_COLOR = "global.theme_color"
        const val KEY_TIME_QUOTES_ENABLED = "global.time_quotes_enabled"
        const val KEY_BUILT_IN_TIME_QUOTES_ENABLED = "global.built_in_time_quotes_enabled"
        const val KEY_CUSTOM_TIME_QUOTES = "global.custom_time_quotes"
        const val KEY_AUTOMATIC_UPDATE_CHECK_ENABLED =
            "global.automatic_update_check_enabled"
        const val KEY_PROTECTION_MODE = "global.protection_mode"
        const val KEY_CHILD_LOCK_ENABLED = "global.child_lock_enabled"
        const val KEY_PROTECTION_MODE_GENERATION = "global.protection_mode_generation"
        const val KEY_NON_ROOT_PROTECTION_ENABLED =
            "global.non_root_protection_enabled"
        const val KEY_NON_ROOT_COMPATIBILITY_MODE =
            "global.non_root_compatibility_mode"
        const val KEY_SHIZUKU_ENHANCEMENT_ENABLED =
            "global.shizuku_enhancement_enabled"
        const val KEY_EXTENSION_ENABLED = "global.extension_enabled"
        const val KEY_EXTENSION_SECONDS = "global.extension_seconds"
        const val KEY_EXTENSION_DAILY_LIMIT = "global.extension_daily_limit"
        const val KEY_EXTENSION_SESSION_LIMIT = "global.extension_session_limit"
        const val KEY_EXTENSION_FREE_DAILY_LIMIT = "global.extension_free_daily_limit"
        const val KEY_DIAGNOSTICS_ENABLED = "global.diagnostics_enabled"
        const val KEY_LAUNCHER_ICON_HIDDEN = "global.launcher_icon_hidden"
        const val KEY_USAGE_STATS_ENABLED = "global.usage_stats_enabled"
        /**
         * A-36: portable-import target for the pomodoro configuration. One key holds all five
         * pomodoro fields, so a document that omits them must leave this key untouched.
         */
        const val POMODORO_CONFIG_KEY = "global.pomodoro_config"

        const val KEY_LIMIT_ENFORCEMENT_MODE = "global.limit_enforcement_mode"
        const val KEY_ROOT_ENHANCEMENT_ENABLED = "device.root_enhancement_enabled"

        /** Manager uid published for hooked processes: they cannot query the module package. */
        const val KEY_MANAGER_UID = "device.manager_uid"
        const val KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED =
            "device.xposed_root_enhancement_enabled"
        const val KEY_ACCESSIBILITY_FORCE_STOP_ENHANCEMENT =
            "device.accessibility_force_stop_enhancement"
        private const val DEVICE_SETTINGS_PREFS_NAME = "device_settings"
        const val DEFAULT_EXTENSION_SECONDS = 5L * 60L
        const val DEFAULT_COOLDOWN_SECONDS = 5L * 60L
        const val MIN_COOLDOWN_SECONDS = 60L
        const val MAX_COOLDOWN_SECONDS = 24L * 60L * 60L
        const val MIN_EXTENSION_SECONDS = 60L
        const val MAX_EXTENSION_SECONDS = 30L * 60L
        const val DEFAULT_PROTECTION_MODE_GENERATION = 1L
    }

}

data class RuleAccessReconciliation(
    val configuredPackages: Set<String>,
    val grantedPackages: Set<String>,
    val notInstalledPackages: Set<String> = emptySet(),
) {
    val failedPackages: Set<String>
        get() = configuredPackages - grantedPackages - notInstalledPackages
}
