package com.liuml.apptimelimiter.ipc

import android.app.AppOpsManager
import android.content.ContentProvider
import android.content.Context
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Base64
import android.util.Log
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.core.ControlActionResult
import com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy
import com.liuml.apptimelimiter.core.QuotaKind
import com.liuml.apptimelimiter.core.PreOpenGateTransactionPolicy as GatePolicy
import com.liuml.apptimelimiter.core.BreakSessionPolicy
import com.liuml.apptimelimiter.core.PackageNamePolicy
import com.liuml.apptimelimiter.core.ParentOverrideDurationPolicy
import com.liuml.apptimelimiter.core.ProtectionExecutionPolicy
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.core.RuleDecisionSnapshot
import com.liuml.apptimelimiter.core.RuleRuntimeIdentity
import com.liuml.apptimelimiter.core.RuntimeChangePolicy
import com.liuml.apptimelimiter.core.SessionPlanUsageInput
import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.core.UsageRowWirePolicy
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.security.ControlEntryTokenIssuer
import com.liuml.apptimelimiter.localization.SupportedLanguage
import com.liuml.apptimelimiter.ui.UsageLineText
import com.liuml.apptimelimiter.core.RestrictionPagePresentationPolicy
import com.liuml.apptimelimiter.core.TemporaryOverrideIdentity
import com.liuml.apptimelimiter.core.GroupUsagePolicy
import com.liuml.apptimelimiter.statistics.SharedGroupUsageReader
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.LimitBlockActivity
import com.liuml.apptimelimiter.core.SharedExtensionIdentity
import com.liuml.apptimelimiter.core.SharedExtensionPageProof
import com.liuml.apptimelimiter.core.SharedExtensionRejected
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.core.SharedCooldownClaimStatus
import com.liuml.apptimelimiter.core.SharedGroupSessionAction
import com.liuml.apptimelimiter.core.SharedGroupSessionPolicy
import com.liuml.apptimelimiter.core.TimeQuotePolicy
import com.liuml.apptimelimiter.core.UsageReportingPolicy
import com.liuml.apptimelimiter.core.UsageMilestonePolicy
import com.liuml.apptimelimiter.data.LimitEnforcementMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.ScheduleCodec
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.core.RestrictionExecutionResult
import com.liuml.apptimelimiter.core.RestrictionRequest
import com.liuml.apptimelimiter.statistics.UsageStatsRepository
import com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository
import com.liuml.apptimelimiter.nonroot.RootExecutor
import com.liuml.apptimelimiter.security.ChildLockRepository
import com.liuml.apptimelimiter.security.ParentAuthStatus
import com.liuml.apptimelimiter.security.ParentAuthStore
import com.liuml.apptimelimiter.security.ControlRuntimeStore
import com.liuml.apptimelimiter.security.ManagerControlDatabase
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository
import com.liuml.apptimelimiter.core.PomodoroPolicy
import com.liuml.apptimelimiter.core.ControlRuntimeState
import com.liuml.apptimelimiter.core.ControlSessionToken
import java.time.LocalDate
import java.security.SecureRandom
import java.util.concurrent.Executors

class RuleProvider : ContentProvider() {
    private val resumeEvidence by lazy {
        val ctx = requireNotNull(context)
        com.liuml.apptimelimiter.security.ControlResumeEvidence(
            ctx.getSharedPreferences("control_resume_private", Context.MODE_PRIVATE),
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1))
    }
    private val controlRuntime by lazy {
        val ctx = requireNotNull(context)
        ControlRuntimeStore(ManagerControlDatabase.get(ctx),
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1))
    }
    private val openTipTimes = linkedMapOf<String, Long>()
    @Volatile private var deviceUsageStatsRepository: DeviceUsageStatsRepository? = null
    private val usageRefreshExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "time-stop-usage-refresh").apply { isDaemon = true }
    }
    private val usageCacheLock = Any()
    private var usageRefreshInFlight = false
    private var lastUsageRefreshAttemptElapsedMillis = Long.MIN_VALUE
    private var usageSnapshot: SystemUsageSnapshot? = null
    private var lastCompleteUsageSnapshot: SystemUsageSnapshot? = null
    private var usageCacheGeneration = 0L
    private val warningVibrationLock = Any()
    private val lastWarningVibrationByPackage = mutableMapOf<String, Long>()
    private val breakSessionLock = Any()
    private val restrictionUiLock = Any()
    private val rewardedAdPendingLock = Any()
    private val secureRandom = SecureRandom()

    private fun runtimeToken(repository: RuleRepository, pkg: String, session: String): ControlSessionToken {
        val settings = repository.getGlobalSettings()
        val group = repository.groupForPackage(pkg)
        return ControlSessionToken(pkg, group?.id.orEmpty(), session, repository.getRule(pkg).version,
            group?.version ?: 0L, settings.protectionMode, settings.protectionModeGeneration, 0L)
    }

    private fun hasForegroundEvidence(ctx: Context, pkg: String, ownRequest: Boolean, request: Bundle?): Boolean =
        foregroundEvidenceFailure(ctx, pkg, ownRequest, request) == null

    private fun foregroundEvidenceFailure(ctx: Context, pkg: String, ownRequest: Boolean, request: Bundle?): String? {
        val callerUid = Binder.getCallingUid()
        val callerPid = Binder.getCallingPid()
        val session = request?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
        val cleared = Binder.clearCallingIdentity()
        return try {
            when {
                ctx.getSystemService(android.os.PowerManager::class.java)?.isInteractive != true -> "screen_unconfirmed"
                ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != false -> "keyguard_unconfirmed"
                ownRequest -> "accessibility_resume_unconfirmed".takeUnless {
                    com.liuml.apptimelimiter.security.ControlResumeEvidence.accessibilityMatches(pkg, session, SystemClock.elapsedRealtime())
                }
                else -> "resume_capability_unconfirmed".takeUnless {
                    resumeEvidence.matches(session, pkg, callerUid, callerPid,
                        request?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty())
                }
            }
        } finally { Binder.restoreCallingIdentity(cleared) }
    }

    override fun onCreate(): Boolean {
        // Provider and Application share one asynchronous startup; neither migrates on main.
        context?.let { com.liuml.apptimelimiter.AuthorityStartup.ensureStarted(it) }
        return true
    }

    private fun initializeControlAuthority(ctx: Context): Boolean {
        com.liuml.apptimelimiter.AuthorityStartup.ensureStarted(ctx)
        // A cold provider start runs migration and prefs loading in the background. Returning
        // UNAVAILABLE immediately makes the first pre-open gate of a freshly started target fail
        // closed, which the user sees as the app closing itself. Wait briefly on this binder
        // thread (never the main thread) so a cold start still answers the gate.
        if (!com.liuml.apptimelimiter.AuthorityStartup.isReady &&
            !com.liuml.apptimelimiter.AuthorityStartup.awaitReady(ctx, AUTHORITY_READY_WAIT_MILLIS)
        ) return false
        if (deviceUsageStatsRepository == null) deviceUsageStatsRepository = DeviceUsageStatsRepository(ctx)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        com.liuml.apptimelimiter.HeadlessRootExit.beginWork().use {
            if (BuildConfig.DEBUG && method == RuleContract.METHOD_RECORD_DAILY_LAUNCH &&
                arg == "dev.timestop.scheduleqa"
            ) {
                val ctx = requireNotNull(context)
                DailyLaunchTransportQa.dispatch(ctx,
                    scope = { dailyLaunchTransportScope(ctx, arg, extras) },
                    hasCommittedReceipt = { request ->
                        ManagerControlDatabase.get(ctx).hasDailyLaunchAdmission(arg, request.day, request.requestId)
                    },
                    normalCall = { dispatchCall(method, arg, extras) },
                )
            } else dispatchCall(method, arg, extras)
        }

    private fun dispatchCall(method: String, arg: String?, extras: Bundle?): Bundle? {
        return runCatching {
            if (!initializeControlAuthority(requireNotNull(context))) return gateResponse(ControlActionResult.UNAVAILABLE).apply {
                putString("reason", "authority_not_ready")
            }
            if (method in atomicControlMethods) {
                ManagerControlDatabase.get(requireNotNull(context)).refreshDiagnosticsSetting()
                ParentAuthStore.atomicOperation({ result: Bundle? -> result?.getBoolean(RuleContract.KEY_OK, false) == true }) {
                    callInternal(method, arg, extras)
                }
            } else callInternal(method, arg, extras)
        }.getOrElse { error ->
            context?.let { appContext ->
                runCatching {
                    DiagnosticsRepository(appContext).append(
                        level = "ERROR",
                        packageName = arg.orEmpty().take(160),
                        event = "IPC_CALL_FAILED",
                        message = "method=${method.take(80)}, exception=${error.javaClass.simpleName}",
                    )
                }
            }
            if (method in preOpenProtocolMethods || extras?.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 0) == 2)
                gateResponse(ControlActionResult.UNAVAILABLE) else denied("provider_exception")
        }.also {
            context?.let { ctx -> runCatching { ManagerControlDatabase.get(ctx).drainPinStatistics(ctx) } }
        }
    }

    private val atomicControlMethods = setOf(
        RuleContract.METHOD_CREATE_PARENT_AUTH_CHALLENGE, RuleContract.METHOD_CONSUME_PARENT_AUTH_CHALLENGE,
        RuleContract.METHOD_COMPLETE_PARENT_AUTH_CHALLENGE, RuleContract.METHOD_MARK_PARENT_AUTH_VERIFIED_FOR_AD,
        RuleContract.METHOD_MARK_PARENT_AUTH_AD_REWARDED, RuleContract.METHOD_GET_PARENT_AUTH_STATUS,
        RuleContract.METHOD_HAS_PARENT_OVERRIDE, RuleContract.METHOD_ACTIVATE_PARENT_OVERRIDE,
        RuleContract.METHOD_REVOKE_PARENT_OVERRIDE, RuleContract.METHOD_CLAIM_RESTRICTION_UI,
        RuleContract.METHOD_ENTER_CONTROL_RESTRICTION, RuleContract.METHOD_FINISH_CONTROL_RESTRICTION,
        RuleContract.METHOD_TRANSITION_CONTROL_RUNTIME, RuleContract.METHOD_RELEASE_RESTRICTION_UI,
        RuleContract.METHOD_RECORD_DAILY_LAUNCH,
        RuleContract.METHOD_CREATE_PRE_OPEN_GATE,
        RuleContract.METHOD_COMPLETE_PRE_OPEN_GATE,
        RuleContract.METHOD_CANCEL_PRE_OPEN_GATE,
    )

    private fun callInternal(method: String, arg: String?, extras: Bundle?): Bundle? {
        val appContext = context ?: return Bundle().apply { putBoolean(RuleContract.KEY_OK, false) }
        if (!com.liuml.apptimelimiter.AuthorityStartup.isReady) return denied("authority_not_ready")
        val ruleRepository = RuleRepository(appContext)
        return when (method) {
            RuleContract.METHOD_REPORT_CONTROL_SURFACE -> {
                val pkg = arg.orEmpty()
                val session = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
                // Capture the remote Binder identity before reading manager-private evidence.
                val callerUid = Binder.getCallingUid()
                val callerPid = Binder.getCallingPid()
                val capability = extras?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty()
                if (callerUid == Process.myUid() || !PackageNamePolicy.isValid(pkg) ||
                    !isCallerAllowed(pkg) || !isConfiguredPackage(ruleRepository, pkg) ||
                    session.length !in 8..128 || session.any { it.isISOControl() } ||
                    capability.length !in 32..128 || extras?.containsKey("visible") != true)
                    return denied("invalid_control_surface")
                val rule = ruleRepository.getRule(pkg)
                val group = ruleRepository.groupForPackage(pkg)
                val settings = ruleRepository.getGlobalSettings()
                if (settings.protectionMode != ProtectionMode.XPOSED ||
                    extras.getLong(RuleContract.KEY_VERSION, -1L) != rule.version ||
                    extras.getLong(RuleContract.KEY_GROUP_VERSION, -1L) != (group?.version ?: 0L) ||
                    extras.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, -1L) != settings.protectionModeGeneration ||
                    (extras.containsKey(RuleContract.KEY_GROUP_ID) && extras.getString(RuleContract.KEY_GROUP_ID).orEmpty() != group?.id.orEmpty()))
                    return denied("stale_control_identity")
                val cleared = Binder.clearCallingIdentity()
                val accepted = try {
                    // Registration and the report cannot cross: an old process/session may not
                    // renew after a newer registration replaces it. Hide also needs ownership,
                    // but must remain usable after Pause/lock, so it does not require focus.
                    val boot = Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
                    if (boot < 0) false else reportAuthenticatedControlSurface(resumeEvidence,
                        pkg, session, callerUid, callerPid, capability) {
                            com.liuml.apptimelimiter.statistics.ControlUsageLedger(appContext).report(
                                pkg, session, extras.getBoolean("visible"), SystemClock.elapsedRealtime(), System.currentTimeMillis(), boot)
                    }
                } finally { Binder.restoreCallingIdentity(cleared) }
                if (!accepted) return denied("control_surface_rejected")
                synchronized(usageCacheLock) {
                    usageCacheGeneration++
                    usageSnapshot = null
                    lastCompleteUsageSnapshot = null
                    deviceUsageStatsRepository = null
                    lastUsageRefreshAttemptElapsedMillis = Long.MIN_VALUE
                }
                Bundle().apply { putBoolean(RuleContract.KEY_OK, true) }
            }
            RuleContract.METHOD_ENSURE_RULE_ACCESS -> {
                val packageName = arg.orEmpty()
                if (!PackageNamePolicy.isValid(packageName)) return denied("invalid_package")
                if (!isCallerAllowed(packageName)) return denied("caller_mismatch")
                if (!isConfiguredPackage(ruleRepository, packageName)) {
                    return denied("rule_not_configured")
                }
                val identity = Binder.clearCallingIdentity()
                val granted = try {
                    ruleRepository.grantRuleAccess(packageName)
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
                if (!granted) return denied("grant_failed")
                val settings = ruleRepository.getGlobalSettings()
                diagnosticParentAuth(
                    appContext,
                    settings.diagnosticsEnabled,
                    packageName,
                    "RULE_PROVIDER_ACCESS_REPAIRED",
                    "temporary_grant=true",
                )
                Bundle().apply { putBoolean(RuleContract.KEY_OK, true) }
            }
            RuleContract.METHOD_GET_RULE -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                val rule = ruleRepository.getRule(packageName)
                val assignedGroup = ruleRepository.groupForPackage(packageName)
                val group = assignedGroup
                    ?.takeIf { it.enabled && it.packageNames.isNotEmpty() }
                val personalRuleActive = assignedGroup == null && rule.enabled
                val settings = ruleRepository.getGlobalSettings()
                val trustedNonRootRequest =
                    Binder.getCallingUid() == Process.myUid() &&
                        extras?.getBoolean(
                            RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT,
                            false,
                        ) == true
                val ruleSnapshotMayExecute = ProtectionExecutionPolicy.ruleSnapshotMayExecute(
                    mode = settings.protectionMode,
                    trustedNonRootRequest = trustedNonRootRequest,
                )
                val pomodoroOverlay = readPomodoroOverlay {
                    val identity = Binder.clearCallingIdentity()
                    try {
                        val state = PomodoroRuntimeRepository(appContext).state()
                        state to PomodoroSnapshotCodec.encode(state, packageName)
                    } finally {
                        Binder.restoreCallingIdentity(identity)
                    }
                }
                val pomodoroBlocked = pomodoroOverlay?.first?.let { state ->
                    PomodoroPolicy.blocksApps(state, packageName, RuleActivationPolicy.hasEffectiveRule(rule, assignedGroup))
                } == true
                val expiredGroupCooldown = assignedGroup?.let {
                    ruleRepository.consumeExpiredGroupCooldown(it.id)
                }
                if (expiredGroupCooldown != null && settings.diagnosticsEnabled) {
                    DiagnosticsRepository(appContext).append(
                        level = "INFO",
                        packageName = expiredGroupCooldown.sourcePackage.ifBlank { packageName },
                        event = "GROUP_COOLDOWN_EXPIRED",
                        message = "group=${assignedGroup?.id}, incident=${expiredGroupCooldown.incidentId}, endedAt=${expiredGroupCooldown.endsAtMillis}",
                    )
                }
                val systemUsageRepository = deviceUsageStatsRepository
                    ?: DeviceUsageStatsRepository(appContext).also {
                        deviceUsageStatsRepository = it
                    }
                val trackedPackages = buildSet {
                    if (personalRuleActive && rule.dailyEnabled) add(packageName)
                    if (group?.dailyEnabled == true) addAll(group.packageNames)
                }
                val hasUsageAccess = trackedPackages.isNotEmpty() && systemUsageRepository.hasUsageAccess()
                val freshGroupUsageRequested = group?.dailyEnabled == true &&
                    extras?.getBoolean(RuleContract.KEY_REQUEST_FRESH_GROUP_USAGE) == true
                val usageLookup = if (hasUsageAccess && !freshGroupUsageRequested) {
                    lookupSystemUsage(
                        repository = ruleRepository,
                        requiredPackages = trackedPackages,
                        group = group,
                    )
                } else {
                    SystemUsageLookup.EMPTY
                }
                val systemTodayUsedMillis = if (
                    personalRuleActive &&
                    rule.dailyEnabled &&
                    usageLookup.available
                ) {
                    // Authoritative today total for this package: the larger of system UsageStats
                    // and the module's own accounting (only this package is queried, so the group
                    // branch's broader lookup is not repeated).
                    UsageStatsRepository(appContext).authoritativePersonalDurationForDay(
                        packageName = packageName,
                        date = LocalDate.now(),
                        systemMillis = usageLookup.durations[packageName] ?: 0L,
                    )
                } else {
                    -1L
                }
                val usageDay = LocalDate.now()
                val moduleGroupDurations = if (group?.dailyEnabled == true && settings.usageStatsEnabled && !freshGroupUsageRequested) runCatching {
                    UsageStatsRepository(appContext).recordedDurationsForDay(group.packageNames, usageDay)
                }.getOrDefault(emptyMap()) else emptyMap()
                val freshGroupMeasuredAt = SystemClock.elapsedRealtime()
                val groupUsage = group?.takeIf { it.dailyEnabled }?.let { activeGroup ->
                    if (freshGroupUsageRequested) {
                        val caller = Binder.clearCallingIdentity()
                        try {
                            return@let SharedGroupUsageReader.read(appContext, activeGroup.packageNames, usageDay, settings.usageStatsEnabled)
                        } finally {
                            Binder.restoreCallingIdentity(caller)
                        }
                    }
                    val sameDay = usageLookup.day == usageDay && usageLookup.zone == java.time.ZoneId.systemDefault().id
                    GroupUsagePolicy.coverage(activeGroup.packageNames,
                        usageLookup.durations.takeIf { sameDay && !usageLookup.refreshPending }.orEmpty(),
                        moduleGroupDurations.takeIf { LocalDate.now() == usageDay }.orEmpty(),
                        (usageLookup.olderDurations + usageLookup.durations.takeIf { usageLookup.refreshPending }.orEmpty())
                            .takeIf { sameDay }.orEmpty())
                }
                val groupTodayUsedMillis = groupUsage?.lowerBoundMillis ?: -1L
                val groupMeasuredAtElapsedMillis = when {
                    freshGroupUsageRequested -> freshGroupMeasuredAt
                    moduleGroupDurations.isNotEmpty() -> SystemClock.elapsedRealtime()
                    usageLookup.durations.isEmpty() ->
                        usageLookup.olderMeasuredAtElapsedMillis ?: usageLookup.measuredAtElapsedMillis
                    else -> usageLookup.measuredAtElapsedMillis
                }
                val groupCooldownRecord = group
                    ?.takeIf { it.cooldownEnabled }
                    ?.let { ruleRepository.getGroupCooldownRecord(it.id) }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_CONTROL_PRESENTATION,
                        com.liuml.apptimelimiter.data.ControlPresentationPreferences(appContext).get(packageName).name)
                    putString(RuleContract.KEY_PROTECTION_MODE, settings.protectionMode.name)
                    putLong(
                        RuleContract.KEY_PROTECTION_MODE_GENERATION,
                        settings.protectionModeGeneration,
                    )
                    putBoolean(RuleContract.KEY_POMODORO_BLOCKED, pomodoroBlocked)
                    // An absent snapshot is unknown. A successful inactive read has active=false.
                    pomodoroOverlay?.let { (state, encoded) ->
                        putString(RuleContract.KEY_POMODORO_SNAPSHOT, encoded)
                        putString(RuleContract.KEY_POMODORO_PHASE, state.phase.name)
                        putLong(RuleContract.KEY_POMODORO_GENERATION, state.generation)
                        putString(RuleContract.KEY_POMODORO_RUN_ID, state.runId)
                        putLong(RuleContract.KEY_POMODORO_END_ELAPSED, state.phaseEndElapsed)
                        putLong(RuleContract.KEY_POMODORO_END_WALL, state.phaseEndWall)
                    }
                    putBoolean(
                        RuleContract.KEY_ENABLED,
                        ruleSnapshotMayExecute &&
                            if (personalRuleActive) {
                                rule.enabled
                            } else group != null,
                    )
                    putBoolean(
                        RuleContract.KEY_SESSION_PLANNING_ENABLED,
                        ruleSnapshotMayExecute &&
                            if (personalRuleActive) rule.sessionPlanningEnabled else group?.sessionPlanningEnabled == true,
                    )
                    putBoolean(
                        RuleContract.KEY_PRE_OPEN_WAIT_ENABLED,
                        ruleSnapshotMayExecute &&
                            if (personalRuleActive) rule.preOpenWaitEnabled else group?.preOpenWaitEnabled == true,
                    )
                    putLong(
                        RuleContract.KEY_PRE_OPEN_WAIT_SECONDS,
                        if (personalRuleActive) rule.preOpenWaitSeconds else group?.preOpenWaitSeconds ?: 0L,
                    )
                    putBoolean(
                        RuleContract.KEY_PRE_OPEN_WAIT_ESCALATION_ENABLED,
                        if (personalRuleActive) rule.preOpenWaitEscalationEnabled else group?.preOpenWaitEscalationEnabled == true,
                    )
                    putLong(
                        RuleContract.KEY_PRE_OPEN_WAIT_STEP_SECONDS,
                        if (personalRuleActive) rule.preOpenWaitStepSeconds else group?.preOpenWaitStepSeconds ?: 5L,
                    )
                    putLong(
                        RuleContract.KEY_PRE_OPEN_WAIT_MAX_SECONDS,
                        if (personalRuleActive) rule.preOpenWaitMaxSeconds else group?.preOpenWaitMaxSeconds ?: 60L,
                    )
                    putBoolean(
                        RuleContract.KEY_PRE_OPEN_SKIP_ALLOWED,
                        if (personalRuleActive) rule.preOpenSkipAllowed else group?.preOpenSkipAllowed ?: true,
                    )
                    putBoolean(RuleContract.KEY_DAILY_LAUNCH_LIMIT_ENABLED,
                        ruleSnapshotMayExecute && personalRuleActive && rule.dailyLaunchLimitEnabled)
                    putInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, rule.dailyLaunchLimit.coerceIn(1, 50))
                    putInt(RuleContract.KEY_DAILY_LAUNCH_USED,
                        if (personalRuleActive && rule.dailyLaunchLimitEnabled) {
                            ManagerControlDatabase.get(appContext).dailyLaunchCount(packageName, LocalDate.now())
                        } else 0)
                    putBoolean(
                        RuleContract.KEY_DAILY_ENABLED,
                        ruleSnapshotMayExecute &&
                            personalRuleActive && rule.dailyEnabled,
                    )
                    putLong(RuleContract.KEY_DAILY_LIMIT_SECONDS, rule.effectiveDailyLimitSeconds)
                    putString("daily_reduction", com.liuml.apptimelimiter.core.DailyReductionPolicy.encode(rule.dailyReductionPlan))
                    putBoolean(
                        RuleContract.KEY_PER_LAUNCH_ENABLED,
                        ruleSnapshotMayExecute &&
                            personalRuleActive && rule.perLaunchEnabled,
                    )
                    putLong(RuleContract.KEY_PER_LAUNCH_LIMIT_SECONDS, rule.perLaunchLimitSeconds)
                    putBoolean(
                        RuleContract.KEY_SCHEDULE_ENABLED,
                        ruleSnapshotMayExecute &&
                            personalRuleActive && rule.scheduleEnabled,
                    )
                    putString(RuleContract.KEY_SCHEDULE_MODE, rule.scheduleMode.name)
                    putString(
                        RuleContract.KEY_SCHEDULE_WINDOWS,
                        ScheduleCodec.encode(rule.scheduleWindows),
                    )
                    putBoolean(
                        RuleContract.KEY_COOLDOWN_ENABLED,
                        ruleSnapshotMayExecute &&
                            personalRuleActive && rule.cooldownEnabled,
                    )
                    putLong(RuleContract.KEY_COOLDOWN_SECONDS, rule.cooldownSeconds)
                    putLong(RuleContract.KEY_VERSION, rule.version)
                    putLong(
                        RuleContract.KEY_RUNTIME_REVISION,
                        rule.runtimeRevision.takeIf { it != 0L }
                            ?: RuleRuntimeIdentity.personalRevision(rule),
                    )
                    putLong(
                        RuleContract.KEY_RULESET_GENERATION,
                        ruleRepository.rulesetGeneration(),
                    )
                    putBoolean(RuleContract.KEY_EXIT_WARNING_ENABLED, settings.exitWarningEnabled)
                    putBoolean(RuleContract.KEY_SESSION_REPLAN_ENABLED, settings.sessionReplan.enabled)
                    putLong(RuleContract.KEY_SESSION_REPLAN_REVISION, settings.sessionReplan.revision)
                    putBoolean(
                        RuleContract.KEY_USAGE_MILESTONE_REMINDER_ENABLED,
                        settings.usageMilestoneReminderEnabled,
                    )
                    putBoolean(
                        RuleContract.KEY_CHILD_LOCK_ENABLED,
                        settings.childLockEnabled && ChildLockRepository(appContext).isEnabled(),
                    )
                    putBoolean(
                        RuleContract.KEY_FULL_SCREEN_EXIT_WARNING_ENABLED,
                        settings.fullScreenExitWarningEnabled,
                    )
                    putBoolean(
                        RuleContract.KEY_EXIT_WARNING_VIBRATION_ENABLED,
                        settings.exitWarningVibrationEnabled,
                    )
                    putString(RuleContract.KEY_LANGUAGE_MODE, settings.languageMode.name)
                    putString(RuleContract.KEY_THEME_MODE, settings.themeMode.name)
                    putString(RuleContract.KEY_THEME_COLOR, settings.themeColor.name)
                    putBoolean(
                        RuleContract.KEY_TIME_QUOTES_ENABLED,
                        settings.timeQuotesEnabled,
                    )
                    putBoolean(
                        RuleContract.KEY_BUILT_IN_TIME_QUOTES_ENABLED,
                        settings.builtInTimeQuotesEnabled,
                    )
                    putString(
                        RuleContract.KEY_CUSTOM_TIME_QUOTES,
                        TimeQuotePolicy.encode(settings.customTimeQuotes),
                    )
                    putBoolean(RuleContract.KEY_EXTENSION_ENABLED, ruleRepository.ordinaryExtensionAllowed(packageName))
                    putLong(RuleContract.KEY_EXTENSION_SECONDS, settings.extensionSeconds)
                    putInt(RuleContract.KEY_EXTENSION_DAILY_LIMIT, settings.extensionDailyLimit)
                    putInt(RuleContract.KEY_EXTENSION_SESSION_LIMIT, settings.extensionSessionLimit)
                    putInt(RuleContract.KEY_EXTENSION_FREE_DAILY_LIMIT, settings.extensionFreeDailyLimit)
                    putInt(
                        RuleContract.KEY_EXTENSION_REMAINING_COUNT,
                        ruleRepository.extensionRemainingCount(packageName, LocalDate.now().toString()),
                    )
                    putBoolean(RuleContract.KEY_DIAGNOSTICS_ENABLED, settings.diagnosticsEnabled)
                    putBoolean(RuleContract.KEY_USAGE_STATS_ENABLED, settings.usageStatsEnabled)
                    putString(
                        RuleContract.KEY_LIMIT_ENFORCEMENT_MODE,
                        settings.limitEnforcementMode.name,
                    )
                    // Device-local setting. It is returned only through the caller-validated
                    // provider response and is never written to the world-readable rules mirror.
                    putBoolean(
                        RuleContract.KEY_ROOT_ENHANCEMENT_ENABLED,
                        settings.protectionMode == ProtectionMode.XPOSED &&
                            settings.xposedRootEnhancementEnabled,
                    )
                    putLong(RuleContract.KEY_SYSTEM_TODAY_USED_MS, systemTodayUsedMillis)
                    putLong(
                        RuleContract.KEY_SYSTEM_USAGE_MEASURED_AT_ELAPSED_MS,
                        usageLookup.measuredAtElapsedMillis,
                    )
                    putBoolean(RuleContract.KEY_SYSTEM_USAGE_PENDING, usageLookup.refreshPending)
                    putBoolean(
                        RuleContract.KEY_GROUP_ENABLED,
                        ruleSnapshotMayExecute &&
                            group != null,
                    )
                    putString(RuleContract.KEY_GROUP_ID, assignedGroup?.id.orEmpty())
                    putString(RuleContract.KEY_GROUP_NAME, assignedGroup?.name.orEmpty())
                    putBoolean(
                        RuleContract.KEY_GROUP_DAILY_ENABLED,
                        ruleSnapshotMayExecute && group?.dailyEnabled == true,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_DAILY_LIMIT_SECONDS,
                        group?.dailyLimitSeconds ?: RuleRepository.DEFAULT_GROUP_LIMIT_SECONDS,
                    )
                    putLong(RuleContract.KEY_GROUP_TODAY_USED_MS, groupTodayUsedMillis)
                    putBoolean(RuleContract.KEY_GROUP_USAGE_VERIFIED, groupUsage?.complete == true)
                    putBoolean(RuleContract.KEY_GROUP_USAGE_PENDING, groupUsage?.complete == false)
                    putBoolean(RuleContract.KEY_GROUP_USAGE_FRESH_READ, freshGroupUsageRequested && groupUsage?.complete == true)
                    putBoolean(
                        RuleContract.KEY_GROUP_PER_LAUNCH_ENABLED,
                        ruleSnapshotMayExecute && group?.perLaunchEnabled == true,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_PER_LAUNCH_LIMIT_SECONDS,
                        group?.perLaunchLimitSeconds ?: RuleRepository.DEFAULT_LIMIT_SECONDS,
                    )
                    putBoolean(
                        RuleContract.KEY_GROUP_SCHEDULE_ENABLED,
                        ruleSnapshotMayExecute && group?.scheduleEnabled == true,
                    )
                    putString(
                        RuleContract.KEY_GROUP_SCHEDULE_MODE,
                        group?.scheduleMode?.name.orEmpty(),
                    )
                    putString(
                        RuleContract.KEY_GROUP_SCHEDULE_WINDOWS,
                        ScheduleCodec.encode(group?.scheduleWindows.orEmpty()),
                    )
                    putBoolean(
                        RuleContract.KEY_GROUP_COOLDOWN_ENABLED,
                        ruleSnapshotMayExecute && group?.cooldownEnabled == true,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_COOLDOWN_SECONDS,
                        group?.cooldownSeconds ?: RuleRepository.DEFAULT_COOLDOWN_SECONDS,
                    )
                    putLong(RuleContract.KEY_GROUP_VERSION, group?.version ?: 0L)
                    putLong(
                        RuleContract.KEY_GROUP_RUNTIME_REVISION,
                        group?.let(RuleRuntimeIdentity::groupRevision) ?: 0L,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_MEMBERSHIP_REVISION,
                        group?.let(RuleRuntimeIdentity::groupMembershipRevision) ?: 0L,
                    )
                    putString(RuleContract.KEY_GROUP_DAY_TOKEN, usageDay.toString())
                    putLong(
                        RuleContract.KEY_GROUP_MEASURED_AT_ELAPSED_MS,
                        groupMeasuredAtElapsedMillis,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_COOLDOWN_STARTED_AT_MS,
                        groupCooldownRecord?.startedAtMillis ?: 0L,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_COOLDOWN_ENDS_AT_MS,
                        groupCooldownRecord?.endsAtMillis ?: 0L,
                    )
                    putLong("group_cooldown_ends_elapsed_ms", groupCooldownRecord?.endsAtElapsedMillis ?: 0L)
                    putInt("group_cooldown_boot_count", groupCooldownRecord?.bootCount ?: -1)
                    putString(
                        RuleContract.KEY_GROUP_COOLDOWN_INCIDENT_ID,
                        groupCooldownRecord?.incidentId.orEmpty(),
                    )
                    putString(
                        RuleContract.KEY_GROUP_COOLDOWN_SOURCE_PACKAGE,
                        groupCooldownRecord?.sourcePackage.orEmpty(),
                    )
                }.also {
                    if (Binder.getCallingUid() != Process.myUid() &&
                        settings.protectionMode == ProtectionMode.XPOSED &&
                        ruleSnapshotMayExecute && (personalRuleActive || group != null)) {
                        com.liuml.apptimelimiter.data.OnboardingTargetContact.record(packageName, rule.version,
                            group?.version ?: 0L, settings.protectionModeGeneration)
                    }
                }
            }

            RuleContract.METHOD_CLAIM_GROUP_COOLDOWN -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied()
                if (
                    !ProtectionExecutionPolicy.acceptHookSideEffect(
                        ruleRepository.getGlobalSettings().protectionMode,
                    )
                ) {
                    return denied()
                }
                val group = ruleRepository.groupForPackage(packageName)
                    ?.takeIf { it.enabled && packageName in it.packageNames }
                    ?: return denied()
                val requestedGroupId = extras?.getString(RuleContract.KEY_GROUP_ID).orEmpty()
                val incidentId = extras?.getString(RuleContract.KEY_INCIDENT_ID)
                    .orEmpty()
                    .take(MAX_INCIDENT_ID_LENGTH)
                if (
                    requestedGroupId != group.id ||
                    incidentId.isBlank() ||
                    incidentId.any { it == '\n' || it == '\r' }
                ) return denied()
                val nowMillis = System.currentTimeMillis()
                val nowElapsedMillis = SystemClock.elapsedRealtime()
                val occurredAtMillis = extras?.getLong(
                    RuleContract.KEY_INCIDENT_OCCURRED_AT_MS,
                    nowMillis,
                ) ?: nowMillis
                val processSession = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
                val visibleSharedPage = if (group.perLaunchEnabled && Binder.getCallingUid() != Process.myUid() &&
                    incidentId.startsWith("group-launch|${group.id}|")) {
                    LimitBlockActivity.verifiedSharedPage(packageName)?.let { proof ->
                        proof.identity.takeIf {
                            incidentId == "group-launch|${group.id}|${it.round}" &&
                                it.matchesTargetCaller(Binder.getCallingPid(), extras?.getInt(TargetTaskExitBridge.TASK_ID, -1) ?: -1) &&
                                verifiedSharedExtensionPageProof(ruleRepository, packageName, processSession, it.incident, it.round) === proof
                        }
                    }
                } else null
                val claim = runCatching {
                    ruleRepository.claimHookGroupCooldown(
                        groupId = group.id,
                        incidentId = incidentId,
                        sourcePackage = packageName,
                        processSession = processSession,
                        occurredAtMillis = occurredAtMillis,
                        durationMillis = if (group.cooldownEnabled) {
                            group.cooldownSeconds.coerceIn(
                                RuleRepository.MIN_COOLDOWN_SECONDS,
                                RuleRepository.MAX_COOLDOWN_SECONDS,
                            ) * 1000L
                        } else {
                            0L
                        },
                        nowMillis = nowMillis,
                        nowElapsedMillis = nowElapsedMillis,
                        visibleSharedPage = visibleSharedPage,
                    )
                }.getOrElse { return denied() } ?: return Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_EVENT, "GROUP_COOLDOWN_DEFERRED")
                }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putBoolean(RuleContract.KEY_INCIDENT_NEW, claim.isNewIncident)
                    putBoolean(
                        RuleContract.KEY_GROUP_COOLDOWN_STARTED,
                        claim.cooldownStarted,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_COOLDOWN_STARTED_AT_MS,
                        claim.record.startedAtMillis,
                    )
                    putLong(
                        RuleContract.KEY_GROUP_COOLDOWN_ENDS_AT_MS,
                        claim.record.endsAtMillis,
                    )
                    putLong("group_cooldown_ends_elapsed_ms", claim.record.endsAtElapsedMillis)
                    putInt("group_cooldown_boot_count", claim.record.bootCount)
                    putString(
                        RuleContract.KEY_GROUP_COOLDOWN_INCIDENT_ID,
                        claim.record.incidentId,
                    )
                    putString(
                        RuleContract.KEY_GROUP_COOLDOWN_SOURCE_PACKAGE,
                        claim.record.sourcePackage,
                    )
                    putString(
                        RuleContract.KEY_EVENT,
                        when (claim.status) {
                            SharedCooldownClaimStatus.STARTED -> "GROUP_COOLDOWN_STARTED"
                            SharedCooldownClaimStatus.ABSORBED_BY_ACTIVE ->
                                "GROUP_COOLDOWN_REUSED"
                            SharedCooldownClaimStatus.ALREADY_HANDLED ->
                                "QUOTA_INCIDENT_DUPLICATE"
                            SharedCooldownClaimStatus.HANDLED_WITHOUT_COOLDOWN ->
                                "GROUP_QUOTA_INCIDENT_RECORDED"
                        },
                    )
                }
            }

            RuleContract.METHOD_GET_RESTRICTION_SNAPSHOT -> {
                val packageName = arg.orEmpty()
                if (!PackageNamePolicy.isValid(packageName)) return denied("invalid_package")
                if (!isCallerAllowed(packageName)) return denied("caller_mismatch")
                val rule = ruleRepository.getRule(packageName)
                val group = ruleRepository.groupForPackage(packageName)
                val cooldown = group?.let { ruleRepository.getGroupCooldownRecord(it.id) }
                val incidentId = cooldown?.incidentId.orEmpty()
                // An LSPosed hook keeps its cooldown inside the target process, which this channel
                // cannot read. Only application-level facts owned by the manager (non-root cooldown
                // records) can travel here; the hook still relies on its intent extras otherwise.
                val appCooldown = if (
                    ruleRepository.getGlobalSettings().protectionMode == ProtectionMode.ACCESSIBILITY
                ) {
                    com.liuml.apptimelimiter.nonroot.NonRootRuntimeStore(appContext)
                        .getAppCooldown(packageName)
                } else {
                    null
                }
                val appIncidentId = appCooldown?.incidentId.orEmpty()
                val snapshotReachedKinds = buildList {
                    addAll(reachedKindsForIncident(incidentId))
                    addAll(reachedKindsForIncident(appIncidentId))
                }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putInt(
                        RuleContract.KEY_CONTROL_PROTOCOL_VERSION,
                        GatePolicy.PROTOCOL_VERSION,
                    )
                    putLong(RuleContract.KEY_VERSION, rule.version)
                    putLong(RuleContract.KEY_GROUP_VERSION, group?.version ?: 0L)
                    putLong(
                        RuleContract.KEY_RUNTIME_REVISION,
                        rule.runtimeRevision
                            .takeIf { it != RuntimeChangePolicy.UNKNOWN_REVISION }
                            ?: RuleRuntimeIdentity.personalRevision(rule),
                    )
                    putLong(
                        RuleContract.KEY_GROUP_RUNTIME_REVISION,
                        group?.let(RuleRuntimeIdentity::groupRevision) ?: 0L,
                    )
                    putLong(
                        RuleContract.KEY_SNAPSHOT_COOLDOWN_ENDS_AT_MS,
                        maxOf(cooldown?.endsAtMillis ?: 0L, appCooldown?.endsAtMillis ?: 0L),
                    )
                    putString(RuleContract.KEY_SNAPSHOT_INCIDENT_ID, incidentId)
                    putString(RuleContract.KEY_SNAPSHOT_APP_INCIDENT_ID, appIncidentId)
                    putString(
                        RuleContract.KEY_SNAPSHOT_REACHED_KINDS,
                        snapshotReachedKinds.joinToString(",") { it.name },
                    )
                    putString(
                        RuleContract.KEY_SNAPSHOT_APP_REACHED_KINDS,
                        reachedKindsForIncident(appIncidentId).joinToString(",") { it.name },
                    )
                    // The page used to build these rows itself, which meant the gate page and the
                    // restriction page could disagree about the same numbers. They now travel with
                    // the snapshot; a failure here only leaves the page on its own computation.
                    val usageRows = runCatching {
                        val authority = gateAuthority(appContext, ruleRepository, packageName, "")
                        val grouped = authority.identity.groupId.isNotBlank()
                        val usageDecision = RuleDecisionSnapshot(
                            grouped = grouped,
                            appDailyRemainingMillis = authority.maxPlanMillis.takeUnless { grouped },
                            groupDailyRemainingMillis = authority.groupDailyRemainingMillis,
                            groupDailyUsagePending = authority.groupUsagePending,
                            dailyLaunchUsed = authority.launches,
                            dailyLaunchLimit = authority.launchLimit,
                        )
                        val nowMillis = System.currentTimeMillis()
                        val cooldownEnd = maxOf(cooldown?.endsAtMillis ?: 0L, appCooldown?.endsAtMillis ?: 0L)
                        val cooldownRemaining = (cooldownEnd - nowMillis).takeIf { it > 0L }
                        val input = SessionPlanUsageInput(
                            appLabel = authority.appLabel,
                            dailyUsedMillis = authority.usedMillis.takeUnless { grouped },
                            groupDailyUsedMillis = authority.usedMillis.takeIf { grouped },
                            cooldownRemainingMillis = cooldownRemaining,
                            nextAvailable = cooldownRemaining?.let {
                                java.time.ZonedDateTime.now().plus(java.time.Duration.ofMillis(it))
                            },
                        )
                        SessionPlanUsagePolicy.lines(usageDecision, input)
                    }.getOrDefault(emptyList())
                    putUsageRows(this, usageRows, appContext)
                }
            }
            RuleContract.METHOD_EXTENSION_OPPORTUNITY -> {
                val pkg = arg.orEmpty()
                val own = Binder.getCallingUid() == Process.myUid()
                if (!PackageNamePolicy.isValid(pkg) || (!own && !isCallerAllowed(pkg))) return denied("caller_mismatch")
                if (!isConfiguredPackage(ruleRepository, pkg)) return denied("rule_not_configured")
                if (!own && !ProtectionExecutionPolicy.acceptHookSideEffect(ruleRepository.getGlobalSettings().protectionMode))
                    return denied("inactive_protection_mode")
                val session = extras?.getString(RuleContract.KEY_EXTENSION_SESSION_ID).orEmpty()
                if (!validExtensionIdentifier(session, 160)) return denied("invalid_session")
                val operation = extras?.getString(RuleContract.KEY_EXTENSION_ACTION).orEmpty()
                if (operation == "pre_open_opt_out") {
                    val settings = ruleRepository.getGlobalSettings()
                    val boot = Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
                    val rule = ruleRepository.getRule(pkg)
                    if (own || settings.protectionMode != ProtectionMode.XPOSED || !rule.enabled ||
                        ruleRepository.groupForPackage(pkg) != null || boot < 0 ||
                        extras?.getInt(RuleContract.KEY_EXTENSION_BOOT, -1) != boot ||
                        extras?.getLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION, -1L) != settings.protectionModeGeneration)
                        return denied("stale_session")
                    ManagerControlDatabase.get(appContext).saveRoundExtensionDenial(pkg, "", session, boot,
                        settings.protectionModeGeneration)
                    return Bundle().apply { putBoolean(RuleContract.KEY_OK, true) }
                }
                if (operation !in setOf("close", "forfeit") && ruleRepository.preOpenExtensionDenied(pkg, session))
                    return denied("extension_opportunity_unavailable")
                if (operation !in setOf("read", "visible", "open", "opened_visible", "select", "close", "forfeit", "reserve", "start_entry", "reserve_local", "prepare_local", "start_local"))
                    return denied("invalid_extension_action")
                if (operation == "forfeit" && !own && !ruleRepository.groupExtensionSessionMatches(
                        ruleRepository.groupForPackage(pkg) ?: return denied("extension_session_changed"),
                        session, Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1),
                    )) return denied("extension_session_changed")
                val managerSession = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
                val incident = extras?.getString(RuleContract.KEY_INCIDENT_ID).orEmpty()
                val untimed = extras?.getInt(RuleContract.KEY_EXTENSION_FLOW_VERSION) == RuleContract.EXTENSION_FLOW_VERSION_UNTIMED
                if (untimed && (!validExtensionIdentifier(managerSession, 160) || !validExtensionIdentifier(incident, 240)))
                    return denied("missing_control_identity")
                val groupedHook = hasSharedHookExtension(ruleRepository, pkg)
                if (own && groupedHook && !untimed) return denied("invalid_extension_request")
                val sharedHandoff = untimed && groupedHook &&
                    (own || extras?.getBoolean(RuleContract.KEY_EXTENSION_SHARED_HANDOFF) == true)
                if (sharedHandoff && !own && !hasForegroundEvidence(appContext, pkg, false, extras)) {
                    sharedExtensionRejection(appContext, pkg, operation, "foreground_unverified")
                    return denied("stale_session")
                }
                val reserveLocal = operation in setOf("reserve_local", "prepare_local", "start_local")
                val owner = if (untimed || reserveLocal ||
                    (operation == "forfeit" && validExtensionIdentifier(managerSession, 160) &&
                        validExtensionIdentifier(incident, 240))
                ) RuleRepository.OpportunityOwner(pkg, managerSession, incident) else null
                if (reserveLocal) {
                    val group = ruleRepository.groupForPackage(pkg) ?: return denied("extension_session_changed")
                    if (own || !validExtensionIdentifier(managerSession, 160) ||
                        incident != "group-launch|${group.id}|$session" ||
                        !hasForegroundEvidence(appContext, pkg, false, extras)
                    ) return denied("stale_session")
                }
                val managerOwnsVisible = !own || (validExtensionIdentifier(managerSession, 160) &&
                    controlRuntime.read(runtimeToken(ruleRepository, pkg, managerSession), SystemClock.elapsedRealtime())
                        ?.let { it.state == ControlRuntimeState.RESTRICTION_VISIBLE && it.incident == incident } == true)
                if (!managerOwnsVisible && !(untimed && operation == "close")) {
                    if (sharedHandoff) sharedExtensionRejection(appContext, pkg, operation, "runtime_not_visible")
                    return denied("stale_session")
                }
                val managerPageRequired = own && sharedHandoff
                val managerPageProof = if (managerPageRequired)
                    managerSharedExtensionPage(ruleRepository, pkg, managerSession, incident, session, extras) else null
                if (managerPageRequired && managerPageProof == null) {
                    sharedExtensionRejection(appContext, pkg, operation, "manager_presentation_changed")
                    return denied("stale_session")
                }
                val authority = extensionOpportunityAuthority(appContext, ruleRepository, pkg, session, incident)
                if (authority.usageUnavailable && operation in setOf("read", "reserve", "start_entry", "prepare_local", "start_local")) {
                    if (sharedHandoff) sharedExtensionRejection(appContext, pkg, operation, "usage_unavailable")
                    return denied(if (authority.groupUsagePending) "group_usage_pending" else "extension_opportunity_unavailable")
                }
                if (sharedHandoff && authority.maxMinutes <= 0 && operation in setOf("read", "reserve", "start_entry", "open", "select"))
                    sharedExtensionRejection(appContext, pkg, operation, "authority_no_minutes")
                if ((reserveLocal || (operation == "forfeit" && extras?.containsKey(RuleContract.KEY_EXTENSION_BOOT) == true)) &&
                    (extras?.getInt(RuleContract.KEY_EXTENSION_BOOT, -1) != authority.boot ||
                        extras?.getString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY) != authority.identity ||
                        extras?.getString(RuleContract.KEY_DAY_TOKEN) != LocalDate.now().toString())
                ) return denied("stale_session")
                val state = runCatching {
                    ruleRepository.extensionOpportunity(
                        pkg, session, operation, extras?.getInt(RuleContract.KEY_EXTENSION_MINUTES, 1) ?: 1,
                        SystemClock.elapsedRealtime(), authority.maxMinutes, authority.boot, authority.identity, owner,
                        existingOwnerOnly = untimed && operation == "close" && !managerOwnsVisible,
                        allowOwnerTransfer = untimed && own && managerOwnsVisible,
                        entryDeadline = extras?.getLong(RuleContract.KEY_EXTENSION_DEADLINE) ?: 0L,
                        expectedDay = extras?.getString(RuleContract.KEY_DAY_TOKEN).orEmpty(),
                        presentedAt = extras?.getLong(RuleContract.KEY_EXTENSION_PRESENTED_ELAPSED) ?: 0L,
                        sharedHandoff = sharedHandoff,
                        managerPageRequired = managerPageRequired,
                        managerPageProof = managerPageProof,
                    )
                }.getOrElse { failure ->
                    if (sharedHandoff) sharedExtensionRejection(appContext, pkg, operation,
                        (failure as? SharedExtensionRejected)?.reason ?: sharedFailureReason(failure))
                    return denied(if (failure is SharedExtensionRejected || failure.message == "extension_owner_changed") "stale_session"
                        else "extension_opportunity_unavailable")
                }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_EXTENSION_PHASE, state.phase.name)
                    putLong(RuleContract.KEY_EXTENSION_DEADLINE, state.deadline)
                    putInt(RuleContract.KEY_EXTENSION_MINUTES, state.minutes)
                    putInt(RuleContract.KEY_EXTENSION_MAX_MINUTES, authority.maxMinutes)
                }
            }

            RuleContract.METHOD_CLAIM_EXTENSION -> {
                val packageName = arg.orEmpty()
                if (!PackageNamePolicy.isValid(packageName)) return denied("invalid_package")
                if (!isCallerAllowed(packageName)) return denied("caller_mismatch")
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied("rule_not_configured")
                if (!ProtectionExecutionPolicy.acceptHookSideEffect(
                        ruleRepository.getGlobalSettings().protectionMode,
                    )
                ) return denied("inactive_protection_mode")
                val flow = extras?.getInt(RuleContract.KEY_EXTENSION_FLOW_VERSION) ?: 0
                if (Binder.getCallingUid() == Process.myUid() && hasSharedHookExtension(ruleRepository, packageName) &&
                    extras?.getBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY) != true
                ) return denied("invalid_extension_request")
                if (flow == RuleContract.EXTENSION_FLOW_VERSION_LOCAL &&
                    extras?.getBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY) != true &&
                    extras?.containsKey(RuleContract.KEY_EXTENSION_MINUTES) != true
                ) return denied("invalid_extension_request")
                if (extras?.containsKey(RuleContract.KEY_EXTENSION_MINUTES) == true &&
                    !extras.getBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY)
                ) {
                    return claimExtensionOpportunity(appContext, ruleRepository, packageName, extras) {
                        !extras.getBoolean(RuleContract.KEY_EXTENSION_SHARED_HANDOFF) ||
                            hasForegroundEvidence(appContext, packageName, false, extras)
                    }
                }
                if (extras?.getBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY) == true) {
                    val day = extras.getString(RuleContract.KEY_DAY_TOKEN).orEmpty()
                    val session = extras.getString(RuleContract.KEY_EXTENSION_SESSION_ID).orEmpty()
                    val request = extras.getString("extension_request_id").orEmpty()
                    if ((flow != RuleContract.EXTENSION_FLOW_VERSION_LOCAL && day != LocalDate.now().toString()) ||
                        runCatching { LocalDate.parse(day) }.getOrNull() == null || session.isBlank() || session.length > 160 ||
                        request.isBlank() || request.length > 96
                    ) return denied("invalid_extension_receipt")
                    val boot = Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
                    if (ruleRepository.preOpenExtensionDenied(packageName, session))
                        return denied("extension_opportunity_unavailable")
                    val receipt = runCatching { ruleRepository.opportunityReceipt(packageName, session, day, request, boot) }
                        .getOrNull() ?: if (flow == RuleContract.EXTENSION_FLOW_VERSION_LOCAL) null
                            else ruleRepository.extensionReceipt(packageName, session, day, request)
                    return Bundle().apply {
                        putBoolean(RuleContract.KEY_OK, true)
                        putBoolean(RuleContract.KEY_EXTENSION_ALLOWED, receipt != null)
                        putInt(RuleContract.KEY_EXTENSION_REMAINING_COUNT,
                            ruleRepository.previewExtension(packageName, session).remainingCount)
                        if (receipt != null) {
                            putLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE, receipt.deadlineElapsedMillis)
                            putLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS, receipt.durationMillis)
                        }
                    }
                }
                // A claimed extension must satisfy the same checks as a freshly requested one:
                // the caller may have kept an old snapshot while the rule moved into a blocked
                // window or into a cooling-off period.
                val claimRule = ruleRepository.getRule(packageName)
                val claimGroup = ruleRepository.groupForPackage(packageName)?.takeIf { it.enabled }
                val claimConstraints = buildList {
                    if (claimGroup == null && claimRule.enabled && claimRule.scheduleEnabled) {
                        add(com.liuml.apptimelimiter.core.ScheduleConstraint(claimRule.scheduleMode, claimRule.scheduleWindows))
                    }
                    if (claimGroup?.scheduleEnabled == true) {
                        add(com.liuml.apptimelimiter.core.ScheduleConstraint(claimGroup.scheduleMode, claimGroup.scheduleWindows))
                    }
                }
                if (!com.liuml.apptimelimiter.core.ScheduleEvaluator.evaluateAll(
                        claimConstraints,
                        java.time.ZonedDateTime.now(),
                    ).allowed
                ) return denied("schedule_blocked")
                val claimSettings = ruleRepository.getGlobalSettings()
                val claimBoot = Settings.Global.getInt(
                    appContext.contentResolver, Settings.Global.BOOT_COUNT, -1,
                )
                val claimNow = System.currentTimeMillis()
                val claimElapsed = SystemClock.elapsedRealtime()
                val claimGroupCoolingMillis = if (claimGroup != null) {
                    com.liuml.apptimelimiter.core.SharedCooldownPolicy.remainingMillisDual(
                        ruleRepository.getGroupCooldownRecord(claimGroup.id),
                        claimNow, claimElapsed, claimBoot,
                    )
                } else {
                    0L
                }
                val claimNonRootCoolingMillis = if (
                    claimGroup == null && claimSettings.protectionMode == ProtectionMode.ACCESSIBILITY
                ) {
                    com.liuml.apptimelimiter.core.SharedCooldownPolicy.remainingMillisDual(
                        com.liuml.apptimelimiter.nonroot.NonRootRuntimeStore(appContext)
                            .getAppCooldown(packageName),
                        claimNow, claimElapsed, claimBoot,
                    )
                } else {
                    0L
                }
                val claimCooldownMillis = maxOf(claimGroupCoolingMillis, claimNonRootCoolingMillis)
                if (!ruleRepository.ordinaryExtensionAllowed(packageName)) {
                    return Bundle().apply {
                        putBoolean(RuleContract.KEY_OK, true)
                        putBoolean(RuleContract.KEY_EXTENSION_ALLOWED, false)
                        putBoolean(RuleContract.KEY_EXTENSION_REQUIRES_AD, false)
                        putInt(RuleContract.KEY_EXTENSION_REMAINING_COUNT, 0)
                    }
                }
                val dayToken = extras?.getString(RuleContract.KEY_DAY_TOKEN).orEmpty()
                val sessionId = extras?.getString(RuleContract.KEY_EXTENSION_SESSION_ID).orEmpty()
                if (dayToken != LocalDate.now().toString() || dayToken.length > 32 || dayToken.any { it == '\n' || it == '\r' } ||
                    sessionId.isBlank() || sessionId.length > 160 || sessionId.any { it == '\n' || it == '\r' }) {
                    return denied("invalid_day_token")
                }
                // Re-check the claim before consuming a slot: the manager answered seconds after the
                // tap, and the window may have closed (schedule, cooldown) or a concurrent tap may
                // have granted the same window. `claimExtension` below is what spends the slot, so a
                // refusal here never costs the user one.
                val claimDay = runCatching { LocalDate.parse(dayToken) }.getOrNull()
                    ?.let { date -> date.year * 1000 + date.dayOfYear }
                val claimDecision = com.liuml.apptimelimiter.core.ExtensionClaimPolicy.claim(
                    com.liuml.apptimelimiter.core.ExtensionClaimInput(
                        extensionConfigured = true,
                        dayToken = LocalDate.now().let { date -> date.year * 1000 + date.dayOfYear },
                        claimedDayToken = claimDay,
                        scheduleAllowed = true,
                        cooldownRemainingMillis = claimCooldownMillis,
                        extensionRequiresCooldown = ruleRepository.extensionRequiresCooldown(packageName),
                        requestedMillis = (claimSettings.extensionSeconds * 1_000L).coerceAtLeast(0L),
                    ),
                )
                if (claimDecision is com.liuml.apptimelimiter.core.ExtensionClaimResult.Denied) {
                    return when (claimDecision.reason) {
                        com.liuml.apptimelimiter.core.ExtensionDenialReason.ALREADY_GRANTED ->
                            Bundle().apply {
                                putBoolean(RuleContract.KEY_OK, true)
                                putBoolean(RuleContract.KEY_EXTENSION_ALLOWED, true)
                                putBoolean(RuleContract.KEY_EXTENSION_REQUIRES_AD, false)
                                putInt(
                                    RuleContract.KEY_EXTENSION_REMAINING_COUNT,
                                    ruleRepository.previewExtension(packageName, sessionId)?.remainingCount ?: -1,
                                )
                            }
                        com.liuml.apptimelimiter.core.ExtensionDenialReason.SCHEDULE_BLOCKED ->
                            denied("schedule_blocked")
                        com.liuml.apptimelimiter.core.ExtensionDenialReason.COOLDOWN_ACTIVE ->
                            denied("cooldown_required")
                        com.liuml.apptimelimiter.core.ExtensionDenialReason.DAILY_LAUNCH_LIMIT_REACHED ->
                            denied("daily_launch_limit_reached")
                        com.liuml.apptimelimiter.core.ExtensionDenialReason.DAY_CHANGED ->
                            denied("invalid_day_token")
                        com.liuml.apptimelimiter.core.ExtensionDenialReason.QUOTA_EXHAUSTED ->
                            denied("extension_limit_reached")
                        com.liuml.apptimelimiter.core.ExtensionDenialReason.NOT_CONFIGURED ->
                            denied("extension_not_configured")
                    }
                }
                // The claim id lets the repository collapse a retry of the same tap: without it the
                // retry path spent a second daily slot and never recorded the granted window.
                val requestId = extras?.getString("extension_request_id").orEmpty()
                    .takeIf { it.length <= 96 && it.none { ch -> ch == '\n' || ch == '\r' } }
                    .orEmpty()
                if (claimGroup?.dailyEnabled == true &&
                    ruleRepository.extensionReceipt(packageName, sessionId, dayToken, requestId) == null) {
                    groupExtensionDenial(appContext, claimGroup, claimSettings)?.let { return denied(it) }
                }
                val decision = runCatching {
                    ruleRepository.claimExtension(packageName, dayToken, sessionId, requestId)
                }.getOrNull() ?: return denied("extension_quota_persist_failed")
                if (ruleRepository.getGlobalSettings().diagnosticsEnabled) {
                    DiagnosticsRepository(appContext).append(
                        level = "INFO",
                        packageName = packageName,
                        event = "GROUP_DELAY_COUNT_UPDATED",
                        message = "day=$dayToken allowed=${decision.allowed} remaining=${decision.remainingCount}",
                    )
                }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putBoolean(RuleContract.KEY_EXTENSION_ALLOWED, decision.allowed)
                    putBoolean(RuleContract.KEY_EXTENSION_REQUIRES_AD, decision.requiresAd)
                    putInt(RuleContract.KEY_EXTENSION_REMAINING_COUNT, decision.remainingCount)
                    if (decision.allowed) {
                        ruleRepository.extensionReceipt(packageName, sessionId, dayToken, requestId)?.let { receipt ->
                            putLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE, receipt.deadlineElapsedMillis)
                            putLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS, receipt.durationMillis)
                        }
                    }
                }
            }

            "request_free_extension", "get_free_extension" -> {
                val pkg = arg.orEmpty()
                val own = Binder.getCallingUid() == Process.myUid()
                if (!PackageNamePolicy.isValid(pkg) || (!own && !isCallerAllowed(pkg))) return denied("caller_mismatch")
                if (!isConfiguredPackage(ruleRepository, pkg)) return denied("rule_not_configured")
                val session = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
                if (session.isBlank() || session.length > 160) return denied("invalid_session")
                if (method == "get_free_extension") {
                    val round = extras?.getString(RuleContract.KEY_EXTENSION_SESSION_ID).orEmpty()
                    if (validExtensionIdentifier(round, 160)) {
                        return Bundle().apply {
                            putBoolean(RuleContract.KEY_OK, true)
                            val boot = Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
                            ruleRepository.activeExtensionForRound(pkg, round, boot, SystemClock.elapsedRealtime())?.let {
                                putLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS, it.durationMillis)
                                putLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE, it.deadlineElapsedMillis)
                                putBoolean(RuleContract.KEY_EXTENSION_RECEIPT_SAME_OPENING, it.sameOpening)
                                putBoolean(RuleContract.KEY_EXTENSION_RECEIPT_SHARED_GROUP_OPENING, it.sharedGroupOpening)
                            }
                        }
                    }
                }
                if (method == "request_free_extension") {
                    if (!own) return denied("manager_only")
                    if (hasSharedHookExtension(ruleRepository, pkg) &&
                        (extras?.containsKey(RuleContract.KEY_EXTENSION_MINUTES) != true ||
                            extras.containsKey(RuleContract.KEY_EXTENSION_WARNING_OPENED_AT))
                    ) return denied("invalid_extension_request")
                    if (extras?.containsKey(RuleContract.KEY_EXTENSION_MINUTES) == true) {
                        if (extras.containsKey(RuleContract.KEY_EXTENSION_WARNING_OPENED_AT)) {
                            val settings = ruleRepository.getGlobalSettings()
                            val saved = com.liuml.apptimelimiter.nonroot.NonRootRuntimeStore(appContext).loadSession(pkg)
                            val round = extras.getString(RuleContract.KEY_EXTENSION_SESSION_ID)
                            val group = ruleRepository.groupForPackage(pkg)
                            return claimExtensionOpportunity(appContext, ruleRepository, pkg, extras, session,
                                managerWarning = true) {
                                settings.protectionMode == ProtectionMode.ACCESSIBILITY && saved != null &&
                                    saved.sessionId == session && !saved.planActive &&
                                    saved.protectionModeGeneration == settings.protectionModeGeneration &&
                                    saved.foregroundStartedAtElapsedMillis == 0L && saved.launchRecorded &&
                                    saved.backgroundedAtElapsedMillis == extras.getLong(RuleContract.KEY_EXTENSION_WARNING_OPENED_AT) &&
                                    (group != null || round == session)
                            }
                        }
                        return claimExtensionOpportunity(appContext, ruleRepository, pkg, extras, session,
                            managerRestriction = true) {
                            controlRuntime.read(runtimeToken(ruleRepository, pkg, session), SystemClock.elapsedRealtime())
                                ?.let { it.state == ControlRuntimeState.RESTRICTION_VISIBLE &&
                                    it.incident == extras.getString(RuleContract.KEY_INCIDENT_ID) } == true
                        }
                    }
                    val id = runtimeToken(ruleRepository, pkg, session)
                    val record = controlRuntime.read(id, SystemClock.elapsedRealtime())
                    if (record == null || record.state != ControlRuntimeState.RESTRICTION_VISIBLE ||
                        record.incident != extras?.getString(RuleContract.KEY_INCIDENT_ID)) return denied("stale_session")
                    val rule = ruleRepository.getRule(pkg)
                    val group = ruleRepository.groupForPackage(pkg)?.takeIf { it.enabled }
                    val incidentRound = record.incident.takeIf {
                        it.startsWith("app-launch|") || it.startsWith("group-launch|")
                    }?.substringAfterLast('|').orEmpty()
                    if (ruleRepository.preOpenExtensionDenied(pkg, incidentRound.ifBlank { session }))
                        return denied("extension_opportunity_unavailable")
                    val constraints = buildList {
                        if (group == null && rule.enabled && rule.scheduleEnabled) add(com.liuml.apptimelimiter.core.ScheduleConstraint(rule.scheduleMode, rule.scheduleWindows))
                        if (group?.scheduleEnabled == true) add(com.liuml.apptimelimiter.core.ScheduleConstraint(group.scheduleMode, group.scheduleWindows))
                    }
                    if (!com.liuml.apptimelimiter.core.ScheduleEvaluator.evaluateAll(constraints, java.time.ZonedDateTime.now()).allowed)
                        return denied("schedule_blocked")
                    // A delay does not erase a cooling-off period, unlike an authenticated PIN allowance.
                    // Only a window that is running right now counts: a rule that merely enables cooling
                    // must stay extendable, otherwise every delay on such a rule is refused forever.
                    val settings = ruleRepository.getGlobalSettings()
                    val boot = Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
                    val now = System.currentTimeMillis()
                    val elapsed = SystemClock.elapsedRealtime()
                    val groupCoolingMillis = if (group != null) {
                        com.liuml.apptimelimiter.core.SharedCooldownPolicy.remainingMillisDual(
                            ruleRepository.getGroupCooldownRecord(group.id), now, elapsed, boot,
                        )
                    } else {
                        0L
                    }
                    // LSPosed keeps an app's own cooling window inside the target process; that window is
                    // enforced by the hook before the page and the action are shown.
                    val nonRootCoolingMillis = if (
                        group == null && settings.protectionMode == ProtectionMode.ACCESSIBILITY
                    ) {
                        com.liuml.apptimelimiter.core.SharedCooldownPolicy.remainingMillisDual(
                            com.liuml.apptimelimiter.nonroot.NonRootRuntimeStore(appContext).getAppCooldown(pkg),
                            now, elapsed, boot,
                        )
                    } else {
                        0L
                    }
                    val request = extras?.getString("extension_request_id").orEmpty()
                    if (request.isBlank() || request.length > 100) return denied("invalid_request")
                    val claimDay = LocalDate.now().let { date -> date.year * 1000 + date.dayOfYear }
                    val claimDecision = com.liuml.apptimelimiter.core.ExtensionClaimPolicy.claim(
                        com.liuml.apptimelimiter.core.ExtensionClaimInput(
                            extensionConfigured = true,
                            dayToken = claimDay,
                            claimedDayToken = claimDay,
                            scheduleAllowed = true,
                            cooldownRemainingMillis = maxOf(groupCoolingMillis, nonRootCoolingMillis),
                            extensionRequiresCooldown = ruleRepository.extensionRequiresCooldown(pkg),
                            requestedMillis = (settings.extensionSeconds * 1_000L).coerceAtLeast(0L),
                            dailyLaunchBlocked = group == null && rule.enabled && rule.dailyLaunchLimitEnabled &&
                                record.incident == "app-open|$pkg|${LocalDate.now()}",
                        ),
                    )
                    if (claimDecision is com.liuml.apptimelimiter.core.ExtensionClaimResult.Denied) {
                        return when (claimDecision.reason) {
                            com.liuml.apptimelimiter.core.ExtensionDenialReason.ALREADY_GRANTED ->
                                Bundle().apply {
                                    putBoolean(RuleContract.KEY_OK, true)
                                    putLong(
                                        "extension_total_millis",
                                        ruleRepository.grantedExtensionMillis(pkg, session),
                                    )
                                }
                            com.liuml.apptimelimiter.core.ExtensionDenialReason.SCHEDULE_BLOCKED ->
                                denied("schedule_blocked")
                            com.liuml.apptimelimiter.core.ExtensionDenialReason.COOLDOWN_ACTIVE ->
                                denied("cooldown_required")
                            com.liuml.apptimelimiter.core.ExtensionDenialReason.DAILY_LAUNCH_LIMIT_REACHED ->
                                denied("daily_launch_limit_reached")
                            com.liuml.apptimelimiter.core.ExtensionDenialReason.DAY_CHANGED ->
                                denied("invalid_day_token")
                            else -> denied("extension_limit_reached")
                        }
                    }
                    val day = LocalDate.now().toString()
                    if (group?.dailyEnabled == true && ruleRepository.extensionReceipt(pkg, session, day, request) == null) {
                        groupExtensionDenial(appContext, group, settings)?.let { return denied(it) }
                    }
                    val claim = ruleRepository.claimExtension(pkg, day, session, request)
                    if (!claim.allowed) return denied("extension_limit_reached")
                }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putLong("extension_total_millis", ruleRepository.grantedExtensionMillis(pkg, session))
                }
            }

            RuleContract.METHOD_RECORD_DAILY_LAUNCH -> {
                val pkg = arg.orEmpty()
                val request = validateDailyLaunch(ruleRepository, pkg, extras)
                request.denial?.let { return denied(it) }
                val result = ManagerControlDatabase.get(appContext).recordDailyLaunch(
                    pkg, request.day, request.nowElapsed, request.id, request.limit)
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, result.accepted)
                    putInt(RuleContract.KEY_DAILY_LAUNCH_USED, result.used)
                    putInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, result.limit)
                    putString("reason", result.reason)
                }
            }

            RuleContract.METHOD_ISSUE_CONTROL_ENTRY_TOKEN -> {
                // SEC-2：只有已配置管理的调用方（Hook 所在的被管控进程）能拿到入口令牌。
                val callerUid = Binder.getCallingUid()
                val verdict = ControlEntryTokenIssuer.issue(
                    context = appContext,
                    callerUid = callerUid,
                    callerPackages = runCatching {
                        appContext.packageManager.getPackagesForUid(callerUid)?.toSet().orEmpty()
                    }.getOrDefault(emptySet()),
                    managedPackages = ruleRepository.configuredPackages(),
                    targetPackage = arg?.takeIf { it.isNotBlank() },
                    selfUid = Process.myUid(),
                    nowElapsedMillis = SystemClock.elapsedRealtime(),
                )
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, verdict.accepted)
                    putString("reason", verdict.rejection.wire)
                    putString(RuleContract.KEY_CONTROL_ENTRY_TOKEN, verdict.issued.orEmpty())
                    putLong(RuleContract.KEY_CONTROL_ENTRY_DEADLINE_ELAPSED, verdict.deadlineElapsedMillis)
                }
            }

            RuleContract.METHOD_GET_CONTROL_CAPABILITIES,
            RuleContract.METHOD_CREATE_PRE_OPEN_GATE,
            RuleContract.METHOD_GET_PRE_OPEN_GATE,
            RuleContract.METHOD_CLAIM_PRE_OPEN_GATE,
            RuleContract.METHOD_SUBMIT_PRE_OPEN_GATE,
            RuleContract.METHOD_QUERY_PRE_OPEN_GATE_RESULT,
            RuleContract.METHOD_COMPLETE_PRE_OPEN_GATE,
            RuleContract.METHOD_CANCEL_PRE_OPEN_GATE,
            RuleContract.METHOD_CONSUME_PRE_OPEN_GATE -> handlePreOpenGate(method, arg, extras, appContext, ruleRepository)

            "confirm_daily_reduction_progress" -> {
                val pkg = arg.orEmpty()
                if (!PackageNamePolicy.isValid(pkg) || !isCallerAllowed(pkg) ||
                    !isConfiguredPackage(ruleRepository, pkg)) return denied("caller_mismatch")
                val plan = ruleRepository.confirmReductionProgress(pkg,
                    extras?.getString("daily_reduction").orEmpty(), extras?.getLong("rule_version", -1L) ?: -1L)
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, plan != null)
                    putString("daily_reduction", com.liuml.apptimelimiter.core.DailyReductionPolicy.encode(plan))
                }
            }
            "claim_daily_reduction_reminder" -> {
                val pkg = arg.orEmpty()
                if (!PackageNamePolicy.isValid(pkg) || !isCallerAllowed(pkg)) return denied("caller_mismatch")
                if (!isConfiguredPackage(ruleRepository, pkg)) return denied("rule_not_configured")
                Bundle().apply { putBoolean(RuleContract.KEY_OK, ruleRepository.claimReductionReminder(pkg)) }
            }

            RuleContract.METHOD_CHECK_REWARDED_AD_ELIGIBILITY,
            RuleContract.METHOD_CLAIM_REWARDED_AD,
            RuleContract.METHOD_CONSUME_REWARDED_AD,
            RuleContract.METHOD_RESET_REWARDED_AD_SESSION,
            RuleContract.METHOD_MARK_PARENT_AUTH_VERIFIED_FOR_AD,
            RuleContract.METHOD_MARK_PARENT_AUTH_AD_REWARDED -> denied("ads_disabled")

            RuleContract.METHOD_SYNC_GROUP_PER_LAUNCH_SESSION -> {
                val packageName = arg.orEmpty()
                if (!PackageNamePolicy.isValid(packageName)) return denied("invalid_package")
                if (!isCallerAllowed(packageName)) return denied("caller_mismatch")
                val settings = ruleRepository.getGlobalSettings()
                if (
                    !ProtectionExecutionPolicy.acceptHookSideEffect(settings.protectionMode)
                ) {
                    return denied("inactive_protection_mode")
                }
                val request = extras ?: return denied("missing_group_session_request")
                val groupId = request.getString(RuleContract.KEY_GROUP_ID).orEmpty()
                val group = ruleRepository.groupForPackage(packageName)
                    ?.takeIf {
                        it.id == groupId && it.enabled && it.perLaunchEnabled &&
                            packageName in it.packageNames
                    }
                    ?: return denied("group_session_not_configured")
                val action = request.getString(RuleContract.KEY_GROUP_SESSION_ACTION)
                    ?.let { runCatching { SharedGroupSessionAction.valueOf(it) }.getOrNull() }
                    ?: return denied("invalid_group_session_action")
                val ownerId = request.getString(RuleContract.KEY_GROUP_SESSION_OWNER_ID)
                    .orEmpty().take(MAX_SESSION_ID_LENGTH)
                val expectedSessionId = request.getString(RuleContract.KEY_GROUP_SESSION_ID)
                    .orEmpty().take(MAX_SESSION_ID_LENGTH)
                val segmentId = request.getString(RuleContract.KEY_GROUP_SESSION_SEGMENT_ID)
                    .orEmpty().take(MAX_SESSION_ID_LENGTH)
                if (
                    ownerId.isBlank() || !ownerId.startsWith("$packageName|") ||
                    ownerId.hasLineBreak() ||
                    expectedSessionId.hasLineBreak() || segmentId.hasLineBreak()
                ) return denied("invalid_group_session_fields")
                val segmentMillis = request.getLong(RuleContract.KEY_DURATION_MS, 0L)
                    .coerceIn(0L, MAX_GROUP_SESSION_SEGMENT_MILLIS)
                val resetGapMillis = com.liuml.apptimelimiter.core.SessionRestPolicy.intervalMillis(
                    group.cooldownEnabled,
                    group.cooldownSeconds.coerceIn(
                        RuleRepository.MIN_COOLDOWN_SECONDS,
                        RuleRepository.MAX_COOLDOWN_SECONDS,
                    ) * 1_000L,
                )
                val bootCount = Settings.Global.getInt(
                    appContext.contentResolver,
                    Settings.Global.BOOT_COUNT,
                    -1,
                )
                var sharedLeaveTransport = "no_candidate"
                val settlementLaunch = if (action == SharedGroupSessionAction.LEAVE &&
                    Binder.getCallingUid() != Process.myUid()) {
                    val process = request.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
                    val incident = request.getString(RuleContract.KEY_INCIDENT_ID).orEmpty()
                    val handoff = request.getString(LimitBlockActivity.EXTRA_SHARED_EXTENSION_LAUNCH).orEmpty()
                    val task = request.getInt(TargetTaskExitBridge.TASK_ID, -1)
                    val authority = "${request.getLong(RuleContract.KEY_VERSION, -1)}|" +
                        "${request.getLong(RuleContract.KEY_GROUP_VERSION, -1)}|" +
                        request.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, -1)
                    val candidate = SharedExtensionIdentity(packageName, process, incident, expectedSessionId, authority, task, handoff)
                    sharedLeaveTransport = when {
                        handoff.isBlank() -> "no_candidate"
                        !validExtensionIdentifier(process, 160) || !validExtensionIdentifier(incident, 240) ||
                            !validExtensionIdentifier(expectedSessionId, 160) || !validExtensionIdentifier(handoff, 64) -> "invalid_identity"
                        !candidate.matchesTargetCaller(Binder.getCallingPid(), task) -> "caller_task_or_pid_mismatch"
                        !ownerId.startsWith("$packageName|$process:") -> "owner_identity_mismatch"
                        else -> "authenticated"
                    }
                    candidate.takeIf { sharedLeaveTransport == "authenticated" }
                } else null
                val update = runCatching {
                    ruleRepository.updateGroupPerLaunchSession(
                        groupId = group.id,
                        action = action,
                        groupVersion = group.version,
                        bootCount = bootCount,
                        ownerId = ownerId,
                        expectedSessionId = expectedSessionId,
                        segmentId = segmentId,
                        segmentMillis = segmentMillis,
                        nowElapsedMillis = SystemClock.elapsedRealtime(),
                        resetGapMillis = resetGapMillis,
                        settlementLaunch = settlementLaunch,
                    )
                }.getOrElse { error ->
                    diagnosticParentAuth(
                        appContext,
                        ruleRepository.getGlobalSettings().diagnosticsEnabled,
                        packageName,
                        "GROUP_SESSION_SYNC_FAILED",
                        "action=$action error=${error.javaClass.simpleName}",
                    )
                    return denied("group_session_persist_failed")
                }
                val event = when {
                    update.staleRequest -> "GROUP_SESSION_STALE_UPDATE"
                    update.restarted -> "GROUP_SESSION_STARTED"
                    update.ownerTransferred -> "GROUP_SESSION_HANDOFF"
                    action == SharedGroupSessionAction.LEAVE -> "GROUP_SESSION_PAUSED"
                    else -> "GROUP_SESSION_SYNCED"
                }
                if (
                    update.restarted || update.ownerTransferred || update.staleRequest ||
                    action == SharedGroupSessionAction.LEAVE
                ) {
                    diagnosticParentAuth(
                        appContext,
                        ruleRepository.getGlobalSettings().diagnosticsEnabled,
                        packageName,
                        event,
                        "group=${group.id} session=${update.record.sessionId.take(48)} " +
                            "used=${update.record.usedMillis} action=$action " +
                            "accepted=${update.segmentAccepted}" +
                            if (action == SharedGroupSessionAction.LEAVE) {
                                " sharedLeave=${update.sharedLeaveOutcome ?: sharedLeaveTransport}"
                            } else "",
                    )
                }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_EVENT, event)
                    putString(RuleContract.KEY_GROUP_SESSION_ID, update.record.sessionId)
                    putBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_DENIED,
                        ruleRepository.preOpenExtensionDenied(packageName, update.record.sessionId))
                    putLong(RuleContract.KEY_GROUP_SESSION_USED_MS, update.record.usedMillis)
                    putBoolean(RuleContract.KEY_GROUP_SESSION_RESTARTED, update.restarted)
                    putBoolean(
                        RuleContract.KEY_GROUP_SESSION_OWNER_TRANSFERRED,
                        update.ownerTransferred,
                    )
                    // The regular ENTER result is unchanged. A client may retain a pending
                    // departure only on an explicit receipt for the same rule, group and owner.
                    if (update.sameOwnerEnter &&
                        request.getLong(RuleContract.KEY_GROUP_VERSION, -1L) == group.version &&
                        request.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, -1L) ==
                            settings.protectionModeGeneration &&
                        request.getLong(RuleContract.KEY_VERSION, -1L) == ruleRepository.getRule(packageName).version
                    ) putBoolean(RuleContract.KEY_GROUP_SESSION_SAME_OWNER_ENTER, true)
                    putBoolean(
                        RuleContract.KEY_GROUP_SESSION_SEGMENT_ACCEPTED,
                        update.segmentAccepted,
                    )
                    putBoolean(
                        RuleContract.KEY_GROUP_SESSION_STALE_REQUEST,
                        update.staleRequest,
                    )
                }
            }

            RuleContract.METHOD_CREATE_BREAK_SESSION -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied()
                val settings = ruleRepository.getGlobalSettings()
                val nonRootRequest = extras?.getBoolean(
                    RuleContract.KEY_BREAK_SESSION_NON_ROOT,
                    false,
                ) == true
                if (nonRootRequest) {
                    if (
                        Binder.getCallingUid() != Process.myUid() ||
                        !ProtectionExecutionPolicy.nonRootMayExecute(settings.protectionMode)
                    ) return denied()
                } else if (
                    !ProtectionExecutionPolicy.acceptHookSideEffect(settings.protectionMode) ||
                    settings.limitEnforcementMode != LimitEnforcementMode.EXTERNAL_BREAK_PAGE
                ) {
                    return denied()
                }
                val nowMillis = System.currentTimeMillis()
                val nowElapsedMillis = SystemClock.elapsedRealtime()
                val token = generateBreakSessionToken()
                val expiresAtMillis = synchronized(breakSessionLock) {
                    val prefs = appContext.getSharedPreferences(
                        BREAK_SESSION_PREFS,
                        android.content.Context.MODE_PRIVATE,
                    )
                    val updated = BreakSessionPolicy.issue(
                        existing = BreakSessionPolicy.decode(
                            prefs.getString(KEY_BREAK_SESSION_RECORDS, null),
                        ),
                        token = token,
                        targetPackage = packageName,
                        nowMillis = nowMillis,
                        nowElapsedMillis = nowElapsedMillis,
                    )
                    if (
                        !prefs.edit()
                            .putString(
                                KEY_BREAK_SESSION_RECORDS,
                                BreakSessionPolicy.encode(updated),
                            )
                            .commit()
                    ) return denied()
                    updated.lastOrNull { it.token == token }?.expiresAtMillis ?: 0L
                }
                if (expiresAtMillis <= nowMillis) return denied()
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_BREAK_SESSION_TOKEN, token)
                    putLong(
                        RuleContract.KEY_BREAK_SESSION_EXPIRES_AT_MS,
                        expiresAtMillis,
                    )
                }
            }

            RuleContract.METHOD_CONSUME_BREAK_SESSION -> {
                if (Binder.getCallingUid() != Process.myUid()) return denied()
                val packageName = arg.orEmpty()
                val token = extras?.getString(RuleContract.KEY_BREAK_SESSION_TOKEN)
                    .orEmpty()
                    .take(MAX_BREAK_SESSION_TOKEN_LENGTH)
                if (packageName.isBlank() || token.isBlank()) return denied()
                val accepted = synchronized(breakSessionLock) {
                    val prefs = appContext.getSharedPreferences(
                        BREAK_SESSION_PREFS,
                        android.content.Context.MODE_PRIVATE,
                    )
                    val consumed = BreakSessionPolicy.consume(
                        existing = BreakSessionPolicy.decode(
                            prefs.getString(KEY_BREAK_SESSION_RECORDS, null),
                        ),
                        token = token,
                        targetPackage = packageName,
                        nowMillis = System.currentTimeMillis(),
                        nowElapsedMillis = SystemClock.elapsedRealtime(),
                    )
                    val persisted = prefs.edit()
                        .putString(
                            KEY_BREAK_SESSION_RECORDS,
                            BreakSessionPolicy.encode(consumed.records),
                        )
                        .commit()
                    consumed.accepted && persisted
                }
                Bundle().apply { putBoolean(RuleContract.KEY_OK, accepted) }
            }

            RuleContract.METHOD_CLAIM_RESTRICTION_UI -> {
                val packageName = arg.orEmpty()
                if (Binder.getCallingUid() != Process.myUid()) return denied("manager_only")
                if (!PackageNamePolicy.isValid(packageName)) return denied("invalid_package")
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied("rule_not_configured")
                val incidentId = extras?.getString(RuleContract.KEY_INCIDENT_ID).orEmpty()
                if (!isValidRestrictionUiIncident(incidentId)) return denied("invalid_incident")
                val session = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
                if (session.isBlank() || session.length > MAX_SESSION_ID_LENGTH) return denied("missing_control_session")
                val identity = runtimeToken(ruleRepository, packageName, session)
                if (extras?.getLong(RuleContract.KEY_VERSION, Long.MIN_VALUE) != identity.ruleVersion ||
                    extras?.getLong(RuleContract.KEY_GROUP_VERSION, Long.MIN_VALUE) != identity.groupVersion ||
                    extras?.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, Long.MIN_VALUE) != identity.modeGeneration)
                    return denied(RuleContract.REASON_STALE_CONTROL_IDENTITY)
                val now = SystemClock.elapsedRealtime()
                val record = controlRuntime.claim(identity, incidentId, now)
                    ?: controlRuntime.adoptSessionForIncident(identity, incidentId, now)
                    ?: run {
                        // A duplicate claim must be explainable from logcat: which slot is held,
                        // by which process, and whether its lease already ran out.
                        android.util.Log.w(
                            "RuleProvider",
                            "claim_lease_state " + controlRuntime.leaseState(packageName, now),
                        )
                        return denied("restriction_ui_active")
                    }
                if (record.state == ControlRuntimeState.LIMIT_CLAIMED &&
                    !controlRuntime.transition(identity, record.incident, ControlRuntimeState.EXECUTING_RESTRICTION, now)) return denied("runtime_persist_failed")
                if (record.state == ControlRuntimeState.OVERRIDE_ACTIVE && record.incident == incidentId &&
                    identity.protectionMode == ProtectionMode.XPOSED
                ) {
                    // A natural deadline does not release the persisted UI owner. Only the same
                    // session/incident may re-enter, and only after checking the durable allowance.
                    val allowanceExists = ParentAuthStore.hasPackageAllowance(packageName, identity.ruleVersion,
                        identity.groupVersion, identity.modeGeneration, now)
                    if (allowanceExists == false) {
                        if (!controlRuntime.reenterRestrictionAfterOverride(identity, record.incident, now, allowanceExists))
                            return denied("runtime_persist_failed")
                        ParentAuthStore.retireChallengesForEndedOverride(
                            TemporaryOverrideIdentity(packageName, identity.sessionId, identity.ruleVersion,
                                identity.groupVersion, identity.modeGeneration), record.incident,
                        )
                        diagnosticParentAuth(appContext, ruleRepository.getGlobalSettings().diagnosticsEnabled,
                            packageName, "PARENT_AUTH_RESTRICTION_REENTERED", "reason=allowance_ended")
                    }
                }
                val current = controlRuntime.read(identity, now) ?: return denied("runtime_unavailable")
                if (current.state == ControlRuntimeState.EXECUTING_RESTRICTION &&
                    !controlRuntime.transition(identity, record.incident, ControlRuntimeState.RESTRICTION_VISIBLE, now)) return denied("runtime_persist_failed")
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_INCIDENT_ID, record.incident)
                    putString(RuleContract.KEY_RESTRICTION_UI_STATE, controlRuntime.read(identity, now)?.state?.name)
                }
            }

            RuleContract.METHOD_REGISTER_CONTROL_RESUME -> {
                val pkg = arg.orEmpty()
                if (!PackageNamePolicy.isValid(pkg) || !isCallerAllowed(pkg) || !isConfiguredPackage(ruleRepository, pkg) ||
                    Binder.getCallingUid() == Process.myUid() || ruleRepository.getGlobalSettings().protectionMode != ProtectionMode.XPOSED) return denied("caller_mismatch")
                val capability = resumeEvidence.register(extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty(),
                    pkg, Binder.getCallingUid(), Binder.getCallingPid(), SystemClock.elapsedRealtime()) ?: return denied("resume_registration_failed")
                Bundle().apply { putBoolean(RuleContract.KEY_OK, true); putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, capability) }
            }

            RuleContract.METHOD_ENTER_CONTROL_RESTRICTION -> {
                val pkg = arg.orEmpty()
                if (!PackageNamePolicy.isValid(pkg) || !isCallerAllowed(pkg) || !isConfiguredPackage(ruleRepository, pkg)) return denied("caller_mismatch")
                val request = extras ?: return denied("missing_control_identity")
                val identity = runtimeToken(ruleRepository, pkg, request.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty())
                if (identity.sessionId.length > MAX_SESSION_ID_LENGTH ||
                    request.getLong(RuleContract.KEY_VERSION, Long.MIN_VALUE) != identity.ruleVersion ||
                    request.getLong(RuleContract.KEY_GROUP_VERSION, Long.MIN_VALUE) != identity.groupVersion ||
                    request.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, Long.MIN_VALUE) != identity.modeGeneration ||
                    (Binder.getCallingUid() != Process.myUid() && identity.protectionMode != ProtectionMode.XPOSED)) return denied("stale_control_identity")
                val now = SystemClock.elapsedRealtime()
                val overrideIdentity = TemporaryOverrideIdentity(pkg, identity.sessionId, identity.ruleVersion, identity.groupVersion, identity.modeGeneration)
                if (ParentAuthStore.hasAllowance(overrideIdentity, now)) return denied("parent_allowance_exists")
                val record = controlRuntime.claim(identity, request.getString(RuleContract.KEY_INCIDENT_ID).orEmpty(), now,
                    replaceSession = hasForegroundEvidence(appContext, pkg, Binder.getCallingUid() == Process.myUid(), request))
                    ?: return denied("control_session_owned")
                val accepted = record.state == ControlRuntimeState.RESTRICTION_VISIBLE ||
                    controlRuntime.transition(identity, record.incident, ControlRuntimeState.EXECUTING_RESTRICTION, now)
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, accepted)
                    putString(RuleContract.KEY_INCIDENT_ID, record.incident)
                    putString(RuleContract.KEY_CONTROL_RUNTIME_STATE, controlRuntime.read(identity, now)?.state?.name)
                }
            }

            RuleContract.METHOD_FINISH_CONTROL_RESTRICTION -> {
                val pkg = arg.orEmpty()
                if (!PackageNamePolicy.isValid(pkg) || !isCallerAllowed(pkg)) return denied("caller_mismatch")
                val identity = runtimeToken(ruleRepository, pkg, extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty())
                val now = SystemClock.elapsedRealtime()
                val record = controlRuntime.read(identity, now) ?: return denied("control_session_missing")
                if (record.state != ControlRuntimeState.EXECUTING_RESTRICTION) return denied("control_session_not_executing")
                Bundle().apply { putBoolean(RuleContract.KEY_OK,
                    controlRuntime.transition(identity, record.incident, ControlRuntimeState.CANCELLED, now)) }
            }

            RuleContract.METHOD_TRANSITION_CONTROL_RUNTIME -> {
                if (Binder.getCallingUid() != Process.myUid()) return denied("manager_only")
                val pkg = arg.orEmpty()
                if (!isConfiguredPackage(ruleRepository, pkg)) return denied("rule_not_configured")
                val request = extras ?: return denied("missing_control_identity")
                val identity = runtimeToken(ruleRepository, pkg, request.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty())
                if (request.getLong(RuleContract.KEY_VERSION, Long.MIN_VALUE) != identity.ruleVersion ||
                    request.getLong(RuleContract.KEY_GROUP_VERSION, Long.MIN_VALUE) != identity.groupVersion ||
                    request.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, Long.MIN_VALUE) != identity.modeGeneration) return denied("stale_control_identity")
                val next = runCatching { ControlRuntimeState.valueOf(request.getString(RuleContract.KEY_CONTROL_RUNTIME_STATE).orEmpty()) }.getOrNull()
                    ?: return denied("invalid_control_state")
                if (next !in setOf(ControlRuntimeState.WAITING_AD, ControlRuntimeState.EXECUTING_RESTRICTION,
                        ControlRuntimeState.RESTRICTION_VISIBLE, ControlRuntimeState.CANCELLED)) return denied("state_not_ui_owned")
                val accepted = controlRuntime.transition(identity, request.getString(RuleContract.KEY_INCIDENT_ID).orEmpty(), next, SystemClock.elapsedRealtime())
                Bundle().apply { putBoolean(RuleContract.KEY_OK, accepted) }
            }

            RuleContract.METHOD_RELEASE_RESTRICTION_UI -> {
                val packageName = arg.orEmpty()
                if (Binder.getCallingUid() != Process.myUid()) return denied("manager_only")
                if (!PackageNamePolicy.isValid(packageName)) return denied("invalid_package")
                val incidentId = extras?.getString(RuleContract.KEY_INCIDENT_ID).orEmpty()
                if (!isValidRestrictionUiIncident(incidentId)) return denied("invalid_incident")
                val identity = runtimeToken(ruleRepository, packageName, extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty())
                val current = controlRuntime.read(identity, SystemClock.elapsedRealtime())
                // Finishing the page after PIN/ad handoff must not cancel a pending activation.
                val released = current?.incident == incidentId && (current.state == ControlRuntimeState.OVERRIDE_PENDING ||
                    current.state == ControlRuntimeState.OVERRIDE_ACTIVE || controlRuntime.transition(identity, incidentId,
                    ControlRuntimeState.CANCELLED, SystemClock.elapsedRealtime()))
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, released)
                    putString(RuleContract.KEY_RESTRICTION_UI_STATE, "CANCELLED")
                }
            }

            RuleContract.METHOD_CREATE_PARENT_AUTH_CHALLENGE -> {
                val packageName = arg.orEmpty()
                if (!PackageNamePolicy.isValid(packageName)) return denied("invalid_package")
                val callerUid = Binder.getCallingUid()
                val ownRequest = callerUid == Process.myUid()
                val taskEntry = extras?.getBoolean(RuleContract.KEY_PARENT_AUTH_TASK_ENTRY) == true
                if (ownRequest && taskEntry) return denied("invalid_task_entry")
                if (!ownRequest && !isCallerAllowed(packageName)) {
                    return denied("caller_mismatch")
                }
                if (!isConfiguredPackage(ruleRepository, packageName)) {
                    return denied("rule_not_configured")
                }
                val settings = ruleRepository.getGlobalSettings()
                if (!ownRequest && settings.protectionMode.usesNonRoot) {
                    return denied("hook_not_controller")
                }
                if (!settings.childLockEnabled) return denied("child_lock_disabled")
                if (!ChildLockRepository(appContext).isEnabled()) {
                    return denied("child_lock_pin_missing")
                }
                val sessionId = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID)
                    .orEmpty().take(MAX_SESSION_ID_LENGTH)
                val incidentId = extras?.getString(RuleContract.KEY_INCIDENT_ID)
                    .orEmpty().take(MAX_INCIDENT_ID_LENGTH)
                val reason = extras?.getString(RuleContract.KEY_PARENT_AUTH_REASON)
                    .orEmpty().take(MAX_AUTH_REASON_LENGTH)
                if (
                    sessionId.isBlank() || incidentId.isBlank() || reason.isBlank() ||
                    sessionId.hasLineBreak() || incidentId.hasLineBreak() || reason.hasLineBreak()
                ) return denied("invalid_challenge_fields")
                val rule = ruleRepository.getRule(packageName)
                val groupVersion = ruleRepository.groupForPackage(packageName)?.version ?: 0L
                val identity = TemporaryOverrideIdentity(
                    packageName = packageName,
                    processSessionId = sessionId,
                    ruleVersion = rule.version,
                    groupVersion = groupVersion,
                    protectionModeGeneration = settings.protectionModeGeneration,
                )
                val nowMillis = System.currentTimeMillis()
                val nowElapsed = SystemClock.elapsedRealtime()
                when (ParentAuthStore.quotaAvailableForNewChallenge(nowMillis, nowElapsed)) {
                    false -> return denied("parent_daily_limit_reached")
                    null -> return denied("parent_quota_unavailable")
                    true -> Unit
                }
                val token = generateBreakSessionToken()
                val runtimeIdentity = runtimeToken(ruleRepository, packageName, sessionId)
                val fromVisibleRestriction = extras?.containsKey(RuleContract.KEY_PARENT_RESTRICTION_PAGE_PROOF) == true
                val runtime = if (fromVisibleRestriction && extras != null) {
                    val proof = extras.getString(RuleContract.KEY_PARENT_RESTRICTION_PAGE_PROOF).orEmpty()
                    val pageIncident = extras.getString(RuleContract.KEY_PARENT_RESTRICTION_PAGE_INCIDENT).orEmpty()
                    if (!ownRequest || runtimeIdentity.protectionMode != ProtectionMode.XPOSED ||
                        runtimeIdentity.ruleVersion != identity.ruleVersion ||
                        runtimeIdentity.groupVersion != identity.groupVersion ||
                        runtimeIdentity.modeGeneration != identity.protectionModeGeneration ||
                        proof.length != 36 || !isValidRestrictionUiIncident(pageIncident) ||
                        !com.liuml.apptimelimiter.LimitBlockActivity.matchesParentRestrictionPage(
                            proof, runtimeIdentity, pageIncident,
                        )
                    ) return denied("parent_restriction_page_unconfirmed")
                    val checkedAt = SystemClock.elapsedRealtime()
                    val pageOwner = controlRuntime.read(runtimeIdentity, checkedAt)
                        ?.takeIf { it.incident == pageIncident }
                        ?: return denied("parent_restriction_owner_changed")
                    if (pageOwner.state == ControlRuntimeState.OVERRIDE_PENDING) {
                        // This CREATE is already serialized with activation and challenge completion.
                        // Check the package scope, even if a grant is tied to a different session.
                        val allowance = ParentAuthStore.hasPackageAllowance(packageName, runtimeIdentity.ruleVersion,
                            runtimeIdentity.groupVersion, runtimeIdentity.modeGeneration, checkedAt, requireConfirmedEnd = true)
                        if (allowance != false) return denied("parent_allowance_not_ended")
                        if (!controlRuntime.transition(runtimeIdentity, pageIncident,
                                ControlRuntimeState.EXECUTING_RESTRICTION, checkedAt) ||
                            !controlRuntime.transition(runtimeIdentity, pageIncident,
                                ControlRuntimeState.RESTRICTION_VISIBLE, checkedAt)
                        ) return denied("runtime_auth_transition_failed")
                    }
                    pageOwner
                } else controlRuntime.claim(runtimeIdentity, incidentId, SystemClock.elapsedRealtime())
                    ?: return denied("control_session_owned")
                if (!controlRuntime.transition(runtimeIdentity, runtime.incident,
                        ControlRuntimeState.WAITING_PARENT_AUTH, SystemClock.elapsedRealtime())) {
                    diagnosticParentAuth(appContext, settings.diagnosticsEnabled, packageName,
                        "PARENT_AUTH_TRANSITION_REJECTED", "state=${runtime.state.name}; sameIncident=${runtime.incident == incidentId}")
                    return denied("runtime_auth_transition_failed")
                }
                if (fromVisibleRestriction && runtimeToken(ruleRepository, packageName, sessionId) != runtimeIdentity)
                    return denied(RuleContract.REASON_STALE_CONTROL_IDENTITY)
                val challenge = ParentAuthStore.issue(
                    token = token,
                    identity = identity,
                    incidentId = runtime.incident,
                    reason = reason,
                    nowMillis = nowMillis,
                    taskCallerUid = callerUid.takeIf { taskEntry },
                )
                diagnosticParentAuth(
                    appContext,
                    settings.diagnosticsEnabled,
                    packageName,
                    "PARENT_AUTH_CHALLENGE_STARTED",
                    "reason=$reason, incident=${incidentId.take(80)}",
                )
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_PARENT_AUTH_TOKEN, token)
                    putLong(RuleContract.KEY_BREAK_SESSION_EXPIRES_AT_MS, challenge.expiresAtMillis)
                }
            }

            RuleContract.METHOD_CONSUME_PARENT_AUTH_CHALLENGE -> {
                if (Binder.getCallingUid() != Process.myUid()) return denied()
                val token = extras?.getString(RuleContract.KEY_PARENT_AUTH_TOKEN)
                    .orEmpty().take(MAX_BREAK_SESSION_TOKEN_LENGTH)
                // Only the manager PIN Activity can submit provenance it obtained from Android.
                val taskCaller = if (extras?.getBoolean(RuleContract.KEY_PARENT_AUTH_TASK_ENTRY) == true) {
                    val callerPackage = extras.getString(RuleContract.KEY_PARENT_AUTH_TASK_CALLER_PACKAGE)
                        ?.takeIf(PackageNamePolicy::isValid) ?: return denied("task_entry_caller_invalid")
                    val uid = extras.getInt(RuleContract.KEY_PARENT_AUTH_TASK_CALLER_UID, -1)
                    if (uid < 0 || uid == Process.myUid()) return denied("task_entry_caller_invalid")
                    com.liuml.apptimelimiter.security.ParentAuthTaskEntryPolicy.Caller(callerPackage, uid)
                } else null
                val challenge = ParentAuthStore.consumeForUi(token, System.currentTimeMillis(), taskCaller) { pending ->
                    val identity = pending.identity
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val settings = ruleRepository.getGlobalSettings()
                    val runtime = controlRuntime.read(
                        runtimeToken(ruleRepository, identity.packageName, identity.processSessionId), nowElapsed,
                    )
                    nowElapsed in pending.createdAtElapsedMillis until pending.expiresAtElapsedMillis &&
                        !settings.protectionMode.usesNonRoot && settings.childLockEnabled &&
                        ChildLockRepository(appContext).isEnabled() &&
                        settings.protectionModeGeneration == identity.protectionModeGeneration &&
                        isConfiguredPackage(ruleRepository, identity.packageName) &&
                        ruleRepository.getRule(identity.packageName).version == identity.ruleVersion &&
                        (ruleRepository.groupForPackage(identity.packageName)?.version ?: 0L) == identity.groupVersion &&
                        runtime?.incident == pending.incidentId && runtime.state == ControlRuntimeState.WAITING_PARENT_AUTH
                }
                    ?: return denied()
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putString(RuleContract.KEY_PARENT_AUTH_TOKEN, challenge.token)
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, challenge.identity.processSessionId)
                    putString(RuleContract.KEY_INCIDENT_ID, challenge.incidentId)
                    putString(RuleContract.KEY_PARENT_AUTH_REASON, challenge.reason)
                    putString("target_package", challenge.identity.packageName)
                    putLong(
                        RuleContract.KEY_BREAK_SESSION_EXPIRES_AT_MS,
                        challenge.expiresAtMillis,
                    )
                }
            }

            RuleContract.METHOD_COMPLETE_PARENT_AUTH_CHALLENGE -> {
                if (Binder.getCallingUid() != Process.myUid()) return denied()
                val token = extras?.getString(RuleContract.KEY_PARENT_AUTH_TOKEN)
                    .orEmpty().take(MAX_BREAK_SESSION_TOKEN_LENGTH)
                val granted = extras?.getBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, false) == true
                val requestedMinutes = extras?.getInt(
                    RuleContract.KEY_PARENT_OVERRIDE_DURATION_MINUTES,
                    ParentOverrideDurationPolicy.DEFAULT_MINUTES,
                ) ?: ParentOverrideDurationPolicy.DEFAULT_MINUTES
                val durationMinutes = ParentOverrideDurationPolicy.normalizeMinutes(requestedMinutes)
                val completed = ParentAuthStore.complete(
                    token = token,
                    granted = granted,
                    durationMillis = ParentOverrideDurationPolicy.durationMillis(durationMinutes),
                    nowMillis = System.currentTimeMillis(),
                    nowElapsedMillis = SystemClock.elapsedRealtime(),
                    isIdentityCurrent = { identity ->
                        val currentSettings = ruleRepository.getGlobalSettings()
                        currentSettings.childLockEnabled &&
                            ChildLockRepository(appContext).isEnabled() &&
                            isConfiguredPackage(ruleRepository, identity.packageName) &&
                            identity.protectionModeGeneration == currentSettings.protectionModeGeneration &&
                            identity.ruleVersion == ruleRepository.getRule(identity.packageName).version &&
                            identity.groupVersion == (ruleRepository.groupForPackage(identity.packageName)?.version ?: 0L) &&
                            ParentAuthStore.challenge(token)?.let { challenge ->
                                val runtimeIdentity = runtimeToken(ruleRepository, identity.packageName, identity.processSessionId)
                                val runtime = controlRuntime.read(runtimeIdentity, SystemClock.elapsedRealtime())
                                runtime?.incident == challenge.incidentId &&
                                    (runtime.state in setOf(ControlRuntimeState.OVERRIDE_PENDING, ControlRuntimeState.OVERRIDE_ACTIVE) ||
                                        controlRuntime.transition(runtimeIdentity, challenge.incidentId,
                                            ControlRuntimeState.OVERRIDE_PENDING, SystemClock.elapsedRealtime()))
                            } == true
                    },
                    deferActivation = true,
                )
                    ?: return denied(if (granted && ParentAuthStore.quotaExhausted(
                        System.currentTimeMillis(), SystemClock.elapsedRealtime()))
                        "parent_daily_limit_reached" else "parent_auth_completion_failed")
                if (!granted && !controlRuntime.transition(
                        runtimeToken(ruleRepository, completed.challenge.identity.packageName,
                            completed.challenge.identity.processSessionId), completed.challenge.incidentId,
                        ControlRuntimeState.EXECUTING_RESTRICTION, SystemClock.elapsedRealtime())) {
                    return denied("runtime_auth_denial_transition_failed")
                }
                val settings = ruleRepository.getGlobalSettings()
                diagnosticParentAuth(
                    appContext,
                    settings.diagnosticsEnabled,
                    completed.challenge.identity.packageName,
                    if (granted) "PARENT_AUTH_SUCCEEDED" else "PARENT_AUTH_FAILED",
                    "reason=${completed.challenge.reason}, incident=${completed.challenge.incidentId.take(80)}, " +
                        "durationMinutes=${if (granted) durationMinutes else 0}",
                )
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    completed.parentOverride?.let { parentOverride ->
                        putInt(
                            RuleContract.KEY_PARENT_OVERRIDE_DURATION_MINUTES,
                            durationMinutes,
                        )
                        putLong(
                            RuleContract.KEY_PARENT_OVERRIDE_GRANTED_AT_ELAPSED_MS,
                            parentOverride.grantedAtElapsedMillis,
                        )
                        putLong(
                            RuleContract.KEY_PARENT_OVERRIDE_EXPIRES_AT_ELAPSED_MS,
                            parentOverride.expiresAtElapsedMillis,
                        )
                    }
                }
            }

            RuleContract.METHOD_GET_PARENT_AUTH_STATUS -> {
                val packageName = arg.orEmpty()
                val ownRequest = Binder.getCallingUid() == Process.myUid()
                if (!ownRequest && !isCallerAllowed(packageName)) return denied()
                val token = extras?.getString(RuleContract.KEY_PARENT_AUTH_TOKEN)
                    .orEmpty().take(MAX_BREAK_SESSION_TOKEN_LENGTH)
                val sessionId = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID)
                    .orEmpty().take(MAX_SESSION_ID_LENGTH)
                val status = ParentAuthStore.status(
                    token,
                    packageName,
                    sessionId,
                    System.currentTimeMillis(),
                )
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, status != ParentAuthStatus.INVALID)
                    putString(RuleContract.KEY_PARENT_AUTH_STATUS, status.name)
                }
            }

            RuleContract.METHOD_HAS_PARENT_OVERRIDE, RuleContract.METHOD_ACTIVATE_PARENT_OVERRIDE -> {
                val packageName = arg.orEmpty()
                val ownRequest = Binder.getCallingUid() == Process.myUid()
                if (!ownRequest && !isCallerAllowed(packageName)) return denied()
                if (!ruleRepository.getGlobalSettings().childLockEnabled ||
                    !ChildLockRepository(appContext).isEnabled()) return denied()
                val identity = currentOverrideIdentity(ruleRepository, packageName, extras)
                    ?: return denied()
                val interactive = runCatching {
                    appContext.getSystemService(android.os.PowerManager::class.java)?.isInteractive
                }.getOrNull() == true
                val nowElapsedMillis = SystemClock.elapsedRealtime()
                val activation = method == RuleContract.METHOD_ACTIVATE_PARENT_OVERRIDE
                val runtimeToken = runtimeToken(ruleRepository, packageName, identity.processSessionId)
                val record = controlRuntime.read(runtimeToken, nowElapsedMillis)
                val expectedBinding = if (extras?.containsKey(RuleContract.KEY_PARENT_ACTIVATION_BINDING) == true) {
                    extras.getString(RuleContract.KEY_PARENT_ACTIVATION_BINDING)
                        ?.takeIf { it.length == 36 && !ownRequest } ?: return denied("parent_pending_mismatch")
                } else null
                val existing = ParentAuthStore.getOverride(identity, interactive, System.currentTimeMillis(), nowElapsedMillis)
                if (expectedBinding != null) {
                    val reservation = ParentAuthStore.pendingOverride(identity, nowElapsedMillis)
                        ?.takeIf { record?.state == ControlRuntimeState.OVERRIDE_PENDING }
                    val allowance = if (activation) reservation ?: existing else existing
                    // Provider dispatch holds the parent authority monitor and SQLite transaction
                    // through this comparison, the runtime transition and quota activation.
                    if (allowance == null || allowance.identity != identity || allowance.activationBinding != expectedBinding)
                        return denied("parent_pending_mismatch")
                    if (activation && existing != null &&
                        foregroundEvidenceFailure(appContext, packageName, ownRequest, extras) != null)
                        return denied("parent_foreground_unconfirmed")
                }
                var activationFailure: String? = null
                val parentOverride = if (activation) {
                    if (existing != null) existing else {
                        activationFailure = if (!interactive) "screen_unconfirmed"
                            else foregroundEvidenceFailure(appContext, packageName, ownRequest, extras)
                        if (activationFailure != null) null else {
                            if (record == null || record.state !in setOf(ControlRuntimeState.OVERRIDE_PENDING, ControlRuntimeState.OVERRIDE_ACTIVE)) return denied("inactive_control_session")
                            val activationNow = if (expectedBinding != null) SystemClock.elapsedRealtime() else nowElapsedMillis
                            // Gate, fixed deadline, quota and outbox commit together at the Provider boundary.
                            if (!controlRuntime.transition(runtimeToken, record.incident, ControlRuntimeState.OVERRIDE_ACTIVE, activationNow)) return denied("runtime_persist_failed")
                            ParentAuthStore.activateOverride(identity, interactive, activationNow, foregroundVerified = true)
                                ?: return denied("parent_activation_failed")
                        }
                    }
                } else existing
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, true)
                    putBoolean(
                        RuleContract.KEY_PARENT_AUTH_GRANTED,
                        parentOverride != null,
                    )
                    val pending = ParentAuthStore.pendingOverride(identity, nowElapsedMillis)
                        ?.takeIf { record?.state in setOf(ControlRuntimeState.OVERRIDE_PENDING, ControlRuntimeState.OVERRIDE_ACTIVE) }
                    putBoolean(RuleContract.KEY_PARENT_OVERRIDE_PENDING, pending != null)
                    if (pending != null) activationFailure?.let { putString(RuleContract.KEY_MESSAGE, it) }
                    putLong("parent_pending_created_elapsed_ms", pending?.grantedAtElapsedMillis ?: 0L)
                    if (!ownRequest && pending != null && pending.activationBinding.isNotBlank()) {
                        putString(RuleContract.KEY_PARENT_ACTIVATION_BINDING, pending.activationBinding)
                        putLong(RuleContract.KEY_PARENT_PENDING_DEADLINE, pending.expiresAtElapsedMillis)
                    }
                    parentOverride?.let {
                        if (expectedBinding != null) putString(RuleContract.KEY_PARENT_ACTIVATION_BINDING, it.activationBinding)
                        putLong(
                            RuleContract.KEY_PARENT_OVERRIDE_GRANTED_AT_ELAPSED_MS,
                            it.grantedAtElapsedMillis,
                        )
                        putLong(
                            RuleContract.KEY_PARENT_OVERRIDE_EXPIRES_AT_ELAPSED_MS,
                            it.expiresAtElapsedMillis,
                        )
                        putLong(
                            RuleContract.KEY_PARENT_OVERRIDE_REMAINING_MS,
                            (it.expiresAtElapsedMillis - nowElapsedMillis).coerceAtLeast(0L),
                        )
                    }
                }
            }

            RuleContract.METHOD_CLAIM_OPEN_USAGE_TIP -> {
                val packageName = arg.orEmpty()
                if (Binder.getCallingUid() != Process.myUid() && !isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName) ||
                    !ruleRepository.getGlobalSettings().openUsageTipEnabled) return denied()
                val claimed = synchronized(openTipTimes) {
                    val now = SystemClock.elapsedRealtime()
                    if (!com.liuml.apptimelimiter.core.OpenUsageTipPolicy.mayShow(now, openTipTimes[packageName])) false
                    else {
                        openTipTimes[packageName] = now
                        while (openTipTimes.size > 128) openTipTimes.remove(openTipTimes.keys.first())
                        true
                    }
                }
                Bundle().apply { putBoolean(RuleContract.KEY_OK, claimed) }
            }

            RuleContract.METHOD_REVOKE_PARENT_OVERRIDE -> {
                val packageName = arg.orEmpty()
                val ownRequest = Binder.getCallingUid() == Process.myUid()
                if (!ownRequest && !isCallerAllowed(packageName)) return denied()
                val sessionId = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID)
                    .orEmpty().take(MAX_SESSION_ID_LENGTH)
                if (sessionId.isBlank()) return denied()
                val revoked = ParentAuthStore.revoke(packageName, sessionId)
                if (revoked) {
                    diagnosticParentAuth(
                        appContext,
                        ruleRepository.getGlobalSettings().diagnosticsEnabled,
                        packageName,
                        "TEMPORARY_OVERRIDE_REVOKED",
                        "session=${sessionId.take(40)}",
                    )
                }
                Bundle().apply { putBoolean(RuleContract.KEY_OK, true) }
            }

            RuleContract.METHOD_APPEND_LOG -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied()
                if (!ruleRepository.getGlobalSettings().diagnosticsEnabled) {
                    return Bundle().apply { putBoolean(RuleContract.KEY_OK, true) }
                }
                DiagnosticsRepository(appContext).append(
                    level = extras?.getString(RuleContract.KEY_LEVEL)
                        .orEmpty()
                        .uppercase()
                        .takeIf { it in ALLOWED_LOG_LEVELS }
                        ?: "INFO",
                    packageName = packageName,
                    event = extras?.getString(RuleContract.KEY_EVENT)
                        .orEmpty()
                        .ifBlank { "UNKNOWN" }
                        .take(MAX_EVENT_LENGTH),
                    message = extras?.getString(RuleContract.KEY_MESSAGE)
                        .orEmpty()
                        .take(MAX_MESSAGE_LENGTH),
                )
                Bundle().apply { putBoolean(RuleContract.KEY_OK, true) }
            }

            RuleContract.METHOD_RECORD_USAGE,
            RuleContract.METHOD_RECORD_USAGE_BATCH -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied()
                val settings = ruleRepository.getGlobalSettings()
                val groupDailyEnabled = ruleRepository.groupForPackage(packageName)
                    ?.let { it.enabled && packageName in it.packageNames && it.dailyEnabled }
                    ?: false
                val durationAllowed = UsageReportingPolicy.shouldReportDuration(
                    usageStatsEnabled = settings.usageStatsEnabled,
                    groupDailyEnabled = groupDailyEnabled,
                )
                val hookVersionCode = extras?.getInt(
                    RuleContract.KEY_HOOK_VERSION_CODE,
                    0,
                )?.coerceIn(0, MAX_HOOK_VERSION_CODE) ?: 0
                if (
                    !ProtectionExecutionPolicy.acceptUsageReport(
                        mode = settings.protectionMode,
                        trustedManagerRequest = Binder.getCallingUid() == Process.myUid(),
                    )
                ) return denied()
                val durationMillis = if (durationAllowed) {
                        (extras?.getLong(RuleContract.KEY_DURATION_MS, 0L) ?: 0L)
                            .coerceIn(0L, MAX_REPORTED_DURATION_MS)
                    } else {
                        0L
                    }
                val launchIncrement = if (settings.usageStatsEnabled) {
                        (extras?.getInt(RuleContract.KEY_LAUNCH_INCREMENT, 0) ?: 0)
                            .coerceIn(0, MAX_COUNTER_INCREMENT)
                    } else {
                        0
                    }
                val limitHitIncrement = if (settings.usageStatsEnabled) {
                        extras?.getInt(
                            RuleContract.KEY_LIMIT_HIT_INCREMENT,
                            0,
                        )?.coerceIn(0, MAX_COUNTER_INCREMENT) ?: 0
                    } else {
                        0
                    }
                val reminderIncrement = if (settings.usageStatsEnabled) {
                        extras?.getInt(RuleContract.KEY_REMINDER_INCREMENT, 0)
                            ?.coerceIn(0, 1) ?: 0
                    } else {
                        0
                    }
                val hookModeGeneration = extras?.getLong(
                        RuleContract.KEY_HOOK_MODE_GENERATION,
                        0L,
                    )?.coerceAtLeast(0L) ?: 0L
                val usageRepository = UsageStatsRepository(appContext)
                if (method == RuleContract.METHOD_RECORD_USAGE_BATCH) {
                    if (extras == null || extras.getInt(RuleContract.KEY_USAGE_BATCH_PROTOCOL) != 1 ||
                        extras.containsKey(RuleContract.KEY_USAGE_EVENT_ID)
                    ) return denied("invalid_usage_batch_protocol")
                    val stream = extras.getString(RuleContract.KEY_USAGE_BATCH_STREAM).orEmpty()
                    val sequence = extras.getLong(RuleContract.KEY_USAGE_BATCH_SEQUENCE)
                    val result = usageRepository.recordUsageBatch(
                        packageName, extras.getString(RuleContract.KEY_DAY_TOKEN).orEmpty(),
                        stream, sequence, durationMillis, launchIncrement, limitHitIncrement,
                        reminderIncrement,
                    )
                    return Bundle().apply {
                        putBoolean(RuleContract.KEY_OK, result.settlesDelivery)
                        putInt(RuleContract.KEY_USAGE_BATCH_PROTOCOL, 1)
                        putString(RuleContract.KEY_DAY_TOKEN, extras.getString(RuleContract.KEY_DAY_TOKEN))
                        putString(RuleContract.KEY_USAGE_BATCH_STREAM, stream)
                        putLong(RuleContract.KEY_USAGE_BATCH_SEQUENCE, sequence)
                        putString(RuleContract.KEY_USAGE_BATCH_STATUS, result.status.name)
                        result.retentionFloor?.let { putLong(RuleContract.KEY_USAGE_BATCH_RETENTION_FLOOR, it) }
                    }
                }
                val persisted = usageRepository.record(
                    packageName = packageName,
                    durationMillis = durationMillis,
                    launchIncrement = launchIncrement,
                    limitHitIncrement = limitHitIncrement,
                    reminderIncrement = reminderIncrement,
                    hookVersionCode = hookVersionCode,
                    hookModeGeneration = hookModeGeneration,
                    dayToken = extras?.getString(RuleContract.KEY_DAY_TOKEN),
                    eventId = extras?.getString(RuleContract.KEY_USAGE_EVENT_ID),
                )
                if (persisted && hookVersionCode > 0) {
                    appContext.contentResolver.notifyChange(
                        RuleContract.HOOK_STATUS_URI,
                        null,
                    )
                }
                Bundle().apply { putBoolean(RuleContract.KEY_OK, persisted) }
            }

            RuleContract.METHOD_CLAIM_USAGE_MILESTONE_REMINDER -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied()
                val settings = ruleRepository.getGlobalSettings()
                if (!settings.usageMilestoneReminderEnabled) return denied()
                val day = extras?.getString(RuleContract.KEY_DAY_TOKEN)
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?: return denied()
                // Delayed callbacks crossing midnight must not create yesterday's reminder.
                if (day != LocalDate.now()) return denied()
                val index = extras?.getInt(RuleContract.KEY_USAGE_MILESTONE_INDEX, 0) ?: 0
                if (!UsageMilestonePolicy.isValidMilestoneIndex(index)) return denied()
                val phase = extras?.getString(RuleContract.KEY_USAGE_MILESTONE_PHASE)
                val callerUid = Binder.getCallingUid()
                if (phase == "reserve" && callerUid != Process.myUid() &&
                    settings.protectionMode != ProtectionMode.XPOSED) return denied()
                val owner = extras?.getString(RuleContract.KEY_USAGE_MILESTONE_OWNER)
                if (phase != null && (owner.isNullOrBlank() || owner.length > 120)) return denied()
                val repository = UsageStatsRepository(appContext)
                val persisted = if (phase == null) repository.claimUsageMilestoneReminder(packageName, day, index)
                    else repository.reserveUsageMilestone(packageName, day, index,
                        "$callerUid:$owner", phase, SystemClock.elapsedRealtime())
                if (persisted && settings.diagnosticsEnabled && (phase == null || phase == "confirm")) {
                    DiagnosticsRepository(appContext).append(
                        "INFO",
                        packageName,
                        "USAGE_MILESTONE_REMINDER_RECORDED",
                        "day=$day,milestone=$index",
                    )
                }
                Bundle().apply { putBoolean(RuleContract.KEY_OK, persisted) }
            }

            RuleContract.METHOD_REPORT_HOOK_STATUS -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied()
                val hookVersionCode = extras?.getInt(
                    RuleContract.KEY_HOOK_VERSION_CODE,
                    0,
                )?.coerceIn(1, MAX_HOOK_VERSION_CODE) ?: return denied()
                val modeGeneration = extras.getLong(
                    RuleContract.KEY_HOOK_MODE_GENERATION,
                    0L,
                ).coerceAtLeast(0L)
                val negotiated = extras.containsKey(RuleContract.KEY_USAGE_BATCH_PROTOCOL)
                if (negotiated) {
                    if (extras.getInt(RuleContract.KEY_USAGE_BATCH_PROTOCOL) != 1 ||
                        !extras.containsKey(RuleContract.KEY_HOOK_MODE_GENERATION)
                    ) return denied("invalid_hook_protocol")
                    val settings = ruleRepository.getGlobalSettings()
                    if (!com.liuml.apptimelimiter.statistics.UsageReportStreamPolicy.acceptsLiveHeartbeat(
                            settings.protectionMode, settings.protectionModeGeneration, modeGeneration)
                    ) return denied("stale_hook_status")
                }
                val persisted = UsageStatsRepository(appContext).recordHookHeartbeat(
                    packageName = packageName,
                    hookVersionCode = hookVersionCode,
                    hookModeGeneration = modeGeneration,
                    preserveNewerGeneration = negotiated,
                )
                if (persisted) {
                    appContext.contentResolver.notifyChange(RuleContract.HOOK_STATUS_URI, null)
                }
                Bundle().apply {
                    putBoolean(RuleContract.KEY_OK, persisted)
                    if (persisted && negotiated) {
                        putInt(RuleContract.KEY_HOOK_STATUS_ACK_PROTOCOL, 1)
                        putLong(RuleContract.KEY_HOOK_MODE_GENERATION, modeGeneration)
                    }
                }
            }

            RuleContract.METHOD_VIBRATE_WARNING -> {
                val packageName = arg.orEmpty()
                if (!isCallerAllowed(packageName)) return denied()
                if (!isConfiguredPackage(ruleRepository, packageName)) return denied()
                val settings = ruleRepository.getGlobalSettings()
                if (
                    !ProtectionExecutionPolicy.acceptHookSideEffect(settings.protectionMode) ||
                    !settings.exitWarningVibrationEnabled
                ) {
                    return Bundle().apply { putBoolean(RuleContract.KEY_OK, false) }
                }
                Bundle().apply {
                    putBoolean(
                        RuleContract.KEY_OK,
                        vibrateWarning(appContext, packageName),
                    )
                }
            }

            RuleContract.METHOD_ROOT_FORCE_STOP_SELF -> {
                rootForceStopSelf(appContext, ruleRepository, arg, extras)
            }

            else -> super.call(method, arg, extras)
        }
    }

    private val preOpenProtocolMethods = setOf(RuleContract.METHOD_GET_CONTROL_CAPABILITIES,
        RuleContract.METHOD_CREATE_PRE_OPEN_GATE, RuleContract.METHOD_GET_PRE_OPEN_GATE,
        RuleContract.METHOD_COMPLETE_PRE_OPEN_GATE, RuleContract.METHOD_CANCEL_PRE_OPEN_GATE,
        RuleContract.METHOD_CONSUME_PRE_OPEN_GATE,
        RuleContract.METHOD_CLAIM_PRE_OPEN_GATE, RuleContract.METHOD_SUBMIT_PRE_OPEN_GATE,
        RuleContract.METHOD_QUERY_PRE_OPEN_GATE_RESULT)

    private data class GateAuthority(
        val identity: GatePolicy.Identity,
        val waitConfig: PreOpenDecisionGatePolicy.Config,
        val launchLimit: Int?,
        val maxPlanMillis: Long?,
        val usedMillis: Long?,
        val launches: Int?,
        val appLabel: String,
        val groupName: String?,
        val targetUid: Int,
        val boot: Int,
        val failure: ControlActionResult?,
        val groupUsagePending: Boolean = false,
        val groupDailyRemainingMillis: Long? = null,
        val extensionEnabled: Boolean = false,
    )

    private fun gateResponse(code: ControlActionResult, ticket: Bundle? = null): Bundle = (ticket ?: Bundle()).apply {
        putBoolean(RuleContract.KEY_OK, code == ControlActionResult.SUCCESS)
        putInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, GatePolicy.PROTOCOL_VERSION)
        putString(RuleContract.KEY_GATE_RESULT_CODE, code.name)
    }

    private fun gateRequestIdentity(extras: Bundle?, pkg: String): GatePolicy.Identity? {
        extras ?: return null
        if (!extras.containsKey(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION) ||
            !extras.containsKey(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION) ||
            !extras.containsKey(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION) ||
            !extras.containsKey(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID)) return null
        return GatePolicy.Identity(pkg, extras.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID) ?: return null,
            extras.getLong(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION),
            extras.getString(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID).orEmpty(),
            extras.getLong(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION),
            extras.getLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION),
            extras.getString(RuleContract.KEY_PROTECTION_MODE) ?: return null)
    }

    private fun gateRequestMatchesLease(extras: Bundle?, record: ManagerControlDatabase.PreOpenGateRecord): Boolean =
        extras?.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 0) == GatePolicy.PROTOCOL_VERSION &&
            extras.getInt(RuleContract.KEY_GATE_BOOT_COUNT, -1) == record.bootCount &&
            extras.getLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED, -1L) == record.createdElapsed &&
            extras.getLong(RuleContract.KEY_GATE_EXPIRES_ELAPSED, -1L) == record.expiresElapsed

    private fun handlePreOpenGate(method: String, arg: String?, extras: Bundle?, ctx: Context,
        repository: RuleRepository): Bundle {
        val manager = Binder.getCallingUid() == Process.myUid()
        val callerUid = Binder.getCallingUid()
        val pkgArg = arg.orEmpty()
        if (method == RuleContract.METHOD_GET_CONTROL_CAPABILITIES) {
            if (!PackageNamePolicy.isValid(pkgArg) || !isCallerAllowed(pkgArg)) return gateResponse(ControlActionResult.UNAVAILABLE)
            return gateResponse(ControlActionResult.SUCCESS)
        }
        val db = ManagerControlDatabase.get(ctx)
        val token = extras?.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN).orEmpty()
        if (token.length !in 32..64) return gateResponse(ControlActionResult.UNAVAILABLE)
        if (method == RuleContract.METHOD_COMPLETE_PRE_OPEN_GATE && !manager) return denied("manager_only")
        if (method == RuleContract.METHOD_CREATE_PRE_OPEN_GATE) {
            val session = extras?.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID).orEmpty()
            if (!PackageNamePolicy.isValid(pkgArg) || !isCallerAllowed(pkgArg) || session.length !in 8..128 ||
                session.any { it.isISOControl() }) return gateResponse(ControlActionResult.UNAVAILABLE)
            val protocol = extras?.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 1) ?: 1
            if (protocol !in 1..GatePolicy.PROTOCOL_VERSION) return gateResponse(ControlActionResult.UNAVAILABLE)
            val authority = gateAuthority(ctx, repository, pkgArg, session)
            authority.failure?.let { return gateResponse(it) }
            val nonRoot = manager && extras?.getBoolean(RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT, false) == true
            if (!ProtectionExecutionPolicy.ruleSnapshotMayExecute(ProtectionMode.valueOf(authority.identity.protectionMode), nonRoot))
                return gateResponse(ControlActionResult.STATE_CHANGED)
            val i = authority.identity
            val requestedCap = extras?.getLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, -1L)?.takeIf { it >= 0L }
            val cap = GatePolicy.effectiveCap(authority.maxPlanMillis, requestedCap)
            if (cap <= 0L) return gateResponse(ControlActionResult.QUOTA_EXHAUSTED)
            val requestedRound = extras?.getString(RuleContract.KEY_PRE_OPEN_EXTENSION_ROUND)
            val extensionRound = if (protocol >= 2 && requestedRound != null) {
                val round = requestedRound.ifBlank {
                    if (i.groupId.isEmpty()) session else repository.getGroupPerLaunchSession(i.groupId).sessionId
                }
                round.takeIf { validExtensionIdentifier(it, 160) && it.none(Char::isISOControl) }.orEmpty()
            } else ""
            if (extensionRound.isNotEmpty() && !gateExtensionRoundCurrent(repository, i, extensionRound, authority.boot))
                return gateResponse(ControlActionResult.STATE_CHANGED)
            val record = ManagerControlDatabase.PreOpenGateRecord(token, pkgArg, session, i.groupId, i.ruleVersion,
                i.groupVersion, i.modeGeneration, 0L, authority.waitConfig.sessionPlanningEnabled,
                authority.waitConfig.allowSkip || !authority.waitConfig.sessionPlanningEnabled, cap, authority.launchLimit,
                SystemClock.elapsedRealtime(), protocolVersion = protocol, targetUid = authority.targetUid,
                bootCount = authority.boot, protectionMode = i.protectionMode, extensionRound = extensionRound)
            val issue = db.transaction {
                val stored = if (protocol >= 2) db.preOpenGateRecord(token) else null
                when {
                    stored == null -> db.issuePreOpenGateResult(record, authority.waitConfig)
                    stored.identity != record.identity || stored.targetUid != record.targetUid ||
                        stored.protocolVersion != protocol || stored.extensionRound != record.extensionRound -> ManagerControlDatabase.PreOpenGateResult(ControlActionResult.STATE_CHANGED)
                    else -> db.preOpenGate(token, record.createdElapsed, record.bootCount)
                        ?.let { ManagerControlDatabase.PreOpenGateResult(ControlActionResult.SUCCESS, it) }
                        ?: ManagerControlDatabase.PreOpenGateResult(ControlActionResult.EXPIRED)
                }
            }
            if (issue.code != ControlActionResult.SUCCESS) {
                return gateResponse(issue.code).apply {
                    putInt(RuleContract.KEY_DAILY_LAUNCH_USED, db.dailyLaunchCount(pkgArg, LocalDate.now()))
                    putInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, authority.launchLimit ?: -1)
                }
            }
            val issued = issue.record ?: return gateResponse(ControlActionResult.UNAVAILABLE)
            return gateTicket(issued, authority, db, ctx)
        }
        val record = db.preOpenGateRecord(token) ?: return gateResponse(ControlActionResult.EXPIRED)
        // A target must bind arg to the same package as the opaque ticket, including shared UIDs.
        if (!manager && (pkgArg != record.packageName || !isCallerAllowed(pkgArg) ||
                (record.targetUid >= 0 && callerUid != record.targetUid)))
            return gateResponse(ControlActionResult.UNAVAILABLE)
        if (manager && pkgArg.isNotBlank() && pkgArg != record.packageName) return gateResponse(ControlActionResult.UNAVAILABLE)
        val authority = gateAuthority(ctx, repository, record.packageName, record.sessionId)
        if (record.targetUid >= 0 && authority.targetUid != record.targetUid) return gateResponse(ControlActionResult.STATE_CHANGED)
        if (record.identity != authority.identity) return gateResponse(ControlActionResult.STATE_CHANGED)
        val now = SystemClock.elapsedRealtime()
        val currentRecord = db.transaction { db.preOpenGate(token, SystemClock.elapsedRealtime(), authority.boot) }
            ?: return gateResponse(ControlActionResult.EXPIRED)
        if (method == RuleContract.METHOD_GET_PRE_OPEN_GATE) {
            // Completed admissions still need to be observable. A pending ticket whose current
            // hard constraints changed goes back through the opening rules.
            if (currentRecord.completedAction == null && authority.failure in
                setOf(ControlActionResult.STATE_CHANGED, ControlActionResult.QUOTA_EXHAUSTED)
            ) return gateResponse(ControlActionResult.STATE_CHANGED)
            return gateTicket(currentRecord, authority, db, ctx)
        }
        if (!manager && authority.identity.protectionMode != ProtectionMode.XPOSED.name)
            return gateResponse(ControlActionResult.STATE_CHANGED)
        if (method == RuleContract.METHOD_COMPLETE_PRE_OPEN_GATE) {
            if (record.protocolVersion >= 2) return gateResponse(ControlActionResult.STATE_CHANGED)
            val action = extras?.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).orEmpty()
            if (action != "CANCEL") authority.failure?.let { return gateResponse(it) }
            if (authority.groupUsagePending && action in setOf("CONFIRM", "USE_REMAINDER")) {
                return gateResponse(ControlActionResult.UNAVAILABLE).apply { putBoolean(RuleContract.KEY_GROUP_USAGE_PENDING, true) }
            }
            val i = authority.identity
            val completed = db.completePreOpenGate(token, action,
                extras?.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, 0L) ?: 0L,
                i.ruleVersion, i.groupId, i.groupVersion, i.modeGeneration, now, authority.maxPlanMillis, authority.boot)
                ?: return gateResponse(ControlActionResult.STATE_CHANGED)
            return gateTicket(completed, authority, db, ctx)
        }
        if (method == RuleContract.METHOD_CANCEL_PRE_OPEN_GATE) {
            // V1 retains token-only cancellation. A manager Activity is also a disposable
            // V2 container and must not cancel an owner claimed by a newer Activity.
            if (record.protocolVersion >= 2 &&
                (!gateRequestMatchesLease(extras, record) || gateRequestIdentity(extras, record.packageName) != record.identity ||
                    extras?.getLong(RuleContract.KEY_GATE_OWNER_GENERATION, -1L) != record.ownerGeneration))
                return gateResponse(ControlActionResult.STATE_CHANGED)
            if (!db.cancelPreOpenGate(token, record.packageName, now,
                    expectedOwnerGeneration = if (record.protocolVersion >= 2) record.ownerGeneration else null))
                return gateResponse(ControlActionResult.STATE_CHANGED)
            return gateTicket(requireNotNull(db.preOpenGateRecord(token)), authority, db, ctx)
        }
        if (method == RuleContract.METHOD_CONSUME_PRE_OPEN_GATE && record.protocolVersion < 2) {
            val consumed = db.transaction {
                db.consumePreOpenGateResult(token, record.packageName, SystemClock.elapsedRealtime(), authority.boot)
            }
                ?: return gateResponse(ControlActionResult.UNAVAILABLE)
            return gateTicket(consumed, authority, db, ctx)
        }
        if (!gateRequestMatchesLease(extras, record)) return gateResponse(ControlActionResult.STATE_CHANGED)
        val requested = gateRequestIdentity(extras, record.packageName) ?: return gateResponse(ControlActionResult.STATE_CHANGED)
        var resultAuthority = authority
        // Sample deadlines after obtaining the transaction monitor, not before a possibly
        // long-running concurrent operation. Submission also refreshes quota inside this lock.
        val result = db.transaction {
            if (method == RuleContract.METHOD_SUBMIT_PRE_OPEN_GATE)
                resultAuthority = gateAuthority(ctx, repository, record.packageName, record.sessionId)
            if (!gateIdentityIsCurrent(repository, record.identity) || resultAuthority.targetUid != record.targetUid)
                return@transaction ManagerControlDatabase.PreOpenGateResult(ControlActionResult.STATE_CHANGED)
            val transactionNow = SystemClock.elapsedRealtime()
            when (method) {
            RuleContract.METHOD_CLAIM_PRE_OPEN_GATE -> db.claimPreOpenGate(token, callerUid, manager,
                requested, resultAuthority.identity, transactionNow, resultAuthority.boot)
            RuleContract.METHOD_SUBMIT_PRE_OPEN_GATE -> {
                val action = extras?.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).orEmpty()
                if (currentRecord.completedAction == null && action != "CANCEL" && record.extensionRound.isNotEmpty() &&
                    !gateExtensionRoundCurrent(repository, record.identity, record.extensionRound, resultAuthority.boot))
                    return@transaction ManagerControlDatabase.PreOpenGateResult(ControlActionResult.STATE_CHANGED)
                db.submitPreOpenGate(token, callerUid, manager,
                requested, resultAuthority.identity, extras?.getLong(RuleContract.KEY_GATE_OWNER_GENERATION, -1L) ?: -1L,
                extras?.getString(RuleContract.KEY_GATE_REQUEST_ID).orEmpty(),
                extras?.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).orEmpty(),
                extras?.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, 0L) ?: 0L,
                resultAuthority.maxPlanMillis, resultAuthority.failure, transactionNow, resultAuthority.boot,
                groupUsagePending = resultAuthority.groupUsagePending,
                extensionChoice = extras?.takeIf { it.containsKey(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE) }
                    ?.getBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE),
                extensionEnabled = resultAuthority.extensionEnabled && !db.roundExtensionDenied(record.packageName,
                    record.groupId, record.extensionRound, record.bootCount, record.protectionModeGeneration))
            }
            RuleContract.METHOD_QUERY_PRE_OPEN_GATE_RESULT -> db.queryPreOpenGateResult(token, callerUid, manager,
                requested, resultAuthority.identity, extras?.getString(RuleContract.KEY_GATE_REQUEST_ID).orEmpty(), transactionNow, resultAuthority.boot)
            RuleContract.METHOD_CONSUME_PRE_OPEN_GATE -> {
                if (extras?.getLong(RuleContract.KEY_GATE_OWNER_GENERATION, -1L) != db.preOpenGateRecord(token)?.ownerGeneration)
                    return@transaction ManagerControlDatabase.PreOpenGateResult(ControlActionResult.STATE_CHANGED)
                db.queryPreOpenGateResult(token, callerUid, manager, requested, resultAuthority.identity, "", transactionNow, resultAuthority.boot)
            }
            else -> ManagerControlDatabase.PreOpenGateResult(ControlActionResult.UNAVAILABLE)
            }
        }
        return gateResponse(result.code, result.record?.let { gateTicket(it, resultAuthority, db, ctx) }).apply {
            putString(RuleContract.KEY_GATE_REQUEST_ID, extras?.getString(RuleContract.KEY_GATE_REQUEST_ID).orEmpty())
            putBoolean(RuleContract.KEY_GROUP_USAGE_PENDING, resultAuthority.groupUsagePending)
        }
    }

    private fun gateExtensionRoundCurrent(repository: RuleRepository, identity: GatePolicy.Identity,
        round: String, boot: Int): Boolean {
        if (identity.groupId.isEmpty()) return identity.protectionMode == ProtectionMode.XPOSED.name ||
            round == identity.sessionId
        val group = repository.groupForPackage(identity.packageName) ?: return false
        return group.id == identity.groupId && if (group.perLaunchEnabled) {
            repository.groupExtensionSessionMatches(group, round, boot)
        } else round == identity.sessionId
    }

    private fun gateIdentityIsCurrent(repository: RuleRepository, identity: GatePolicy.Identity): Boolean {
        val group = repository.groupForPackage(identity.packageName)?.takeIf { it.enabled && identity.packageName in it.packageNames }
        val settings = repository.getGlobalSettings()
        return repository.getRule(identity.packageName).version == identity.ruleVersion &&
            group?.id.orEmpty() == identity.groupId && (group?.version ?: 0L) == identity.groupVersion &&
            settings.protectionModeGeneration == identity.modeGeneration && settings.protectionMode.name == identity.protectionMode
    }

    private fun gateTicket(record: ManagerControlDatabase.PreOpenGateRecord, authority: GateAuthority,
        db: ManagerControlDatabase, context: Context): Bundle = Bundle().apply {
        putBoolean(RuleContract.KEY_OK, true)
        putInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, record.protocolVersion)
        putString(RuleContract.KEY_GATE_RESULT_CODE, ControlActionResult.SUCCESS.name)
        putString("package", record.packageName)
        putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, record.token)
        putString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID, record.sessionId)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION, record.ruleVersion)
        putString(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID, record.groupId)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION, record.groupVersion)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION, record.protectionModeGeneration)
        putString(RuleContract.KEY_PROTECTION_MODE, record.protectionMode)
        putLong(RuleContract.KEY_GATE_OWNER_GENERATION, record.ownerGeneration)
        putInt(RuleContract.KEY_GATE_BOOT_COUNT, record.bootCount)
        putLong(RuleContract.KEY_GATE_EXPIRES_ELAPSED, record.expiresElapsed)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED, record.createdElapsed)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS, record.waitSeconds)
        putBoolean(RuleContract.KEY_PRE_OPEN_GATE_PLANNING_ENABLED, record.planningEnabled)
        putBoolean(RuleContract.KEY_PRE_OPEN_GATE_ALLOW_SKIP, record.allowSkip)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, GatePolicy.effectiveCap(authority.maxPlanMillis, record.maxPlanMillis))
        if (record.protocolVersion >= 2 && record.extensionRound.isNotEmpty()) {
            putBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED, authority.extensionEnabled &&
                !db.roundExtensionDenied(record.packageName, record.groupId, record.extensionRound,
                    record.bootCount, record.protectionModeGeneration))
            putString(RuleContract.KEY_PRE_OPEN_EXTENSION_ROUND, record.extensionRound)
            record.extensionChoice?.let { putBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE, it) }
        }
        putString(RuleContract.KEY_PRE_OPEN_GATE_ACTION, record.completedAction)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, record.planMillis)
        putString(RuleContract.KEY_GATE_APP_LABEL, authority.appLabel)
        putString(RuleContract.KEY_GROUP_NAME, authority.groupName)
        putBoolean(RuleContract.KEY_GROUP_USAGE_PENDING, authority.groupUsagePending)
        putLong(RuleContract.KEY_GATE_USED_MILLIS, authority.usedMillis ?: -1L)
        putLong(RuleContract.KEY_GATE_REMAINING_MILLIS, authority.maxPlanMillis.takeUnless { authority.groupUsagePending } ?: -1L)
        val dailyLaunches = authority.launchLimit?.let {
            db.dailyLaunchCount(record.packageName, LocalDate.now())
        } ?: authority.launches
        putInt(RuleContract.KEY_DAILY_LAUNCH_USED, dailyLaunches ?: -1)
        putInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, authority.launchLimit ?: -1)
        val successCount = db.completedPreOpenGateCount(record.packageName, LocalDate.now())
        putLong(RuleContract.KEY_GATE_DAILY_SUCCESS_COUNT, successCount)
        putUsageRows(this, gateUsageRows(record, authority, dailyLaunches, successCount), context)
    }

    /**
     * Structured usage rows for the decision page.
     *
     * The ticket only supplies measured numbers; [SessionPlanUsagePolicy] turns them into rows and
     * the UI renders the wording, so this provider never concatenates a sentence. A value the gate
     * could not read stays absent instead of being reported as zero.
     */
    private fun gateUsageRows(
        record: ManagerControlDatabase.PreOpenGateRecord,
        authority: GateAuthority,
        dailyLaunchUsed: Int?,
        successCount: Long,
    ): List<UsageLine> {
        val grouped = record.groupId.isNotBlank()
        val remaining = authority.maxPlanMillis.takeUnless { authority.groupUsagePending }
        val decision = RuleDecisionSnapshot(
            grouped = grouped,
            appDailyRemainingMillis = if (grouped) null else remaining,
            groupDailyRemainingMillis = authority.groupDailyRemainingMillis,
            groupDailyUsagePending = authority.groupUsagePending,
            dailyLaunchUsed = dailyLaunchUsed,
            dailyLaunchLimit = authority.launchLimit,
        )
        val input = SessionPlanUsageInput(
            appLabel = authority.appLabel,
            dailyUsedMillis = authority.usedMillis.takeUnless { grouped },
            groupDailyUsedMillis = authority.usedMillis.takeIf { grouped },
        )
        val rows = SessionPlanUsagePolicy.lines(decision, input).toMutableList()
        // Gate-only rows: the decision page also reports the day's successful entries and the wait
        // this opening served. Both come from the ticket itself, never from the caller.
        rows += UsageLine(RuleContract.USAGE_LINE_GATE_SUCCESS, listOf(successCount.toString()))
        record.waitSeconds.takeIf { it > 0L }?.let {
            rows += UsageLine(RuleContract.USAGE_LINE_GATE_WAIT, listOf(it.toString()))
        }
        return rows
    }

    /**
     * Writes rows as parallel arrays: resource keys, a flattened argument list plus per-row counts,
     * and the emphasis ordinal / depletion flag arrays. Nothing but primitives and strings crosses
     * the binder, so a row can never arrive half-deserialized.
     *
     * A row this contract cannot express drops the whole set: rendering a shortened list would
     * mislabel which number belongs to which sentence. The drop is recorded as an incident so the
     * manager can see it instead of showing an empty block silently.
     */
    private fun putUsageRows(into: Bundle, rows: List<UsageLine>, context: Context) {
        if (rows.isEmpty()) return
        val encoded = UsageRowWirePolicy.encode(rows)
        if (encoded == null) {
            val reason = if (rows.any { it.labelKey.isBlank() }) "blank_key" else "too_many_args"
            Log.w("RuleProvider", "USAGE_ROWS_DROPPED reason=$reason")
            return
        }
        into.putStringArrayList(RuleContract.KEY_GATE_USAGE_LABEL_KEYS, ArrayList(encoded.labelKeys))
        into.putStringArrayList(RuleContract.KEY_GATE_USAGE_ARGS, ArrayList(encoded.args))
        into.putIntArray(RuleContract.KEY_GATE_USAGE_ARG_COUNTS, encoded.argCounts.toIntArray())
        into.putIntArray(RuleContract.KEY_GATE_USAGE_EMPHASIS, encoded.emphasis.toIntArray())
        into.putBooleanArray(RuleContract.KEY_GATE_USAGE_DEPLETED, encoded.depleted.toBooleanArray())
        // The target process cannot resolve these string ids: its Resources belong to the target
        // APK. Finish the sentences here, where the module's own resources are available, so the
        // panel only ever renders text it received.
        val resources = gateResources(context) ?: return
        val encodedText = UsageRowWirePolicy.encodeText(rows) { line -> UsageLineText.formatSafe(resources, line) }
        if (encodedText == null) {
            Log.w("RuleProvider", "USAGE_ROWS_DROPPED reason=blank_text")
            return
        }
        into.putStringArrayList(RuleContract.KEY_GATE_USAGE_TEXTS, ArrayList(encodedText.texts))
        into.putIntArray(
            RuleContract.KEY_GATE_USAGE_TEXT_EMPHASIS,
            encodedText.emphasis.toIntArray(),
        )
        into.putBooleanArray(
            RuleContract.KEY_GATE_USAGE_TEXT_DEPLETED,
            encodedText.depleted.toBooleanArray(),
        )
        into.putBooleanArray(
            RuleContract.KEY_GATE_USAGE_TEXT_MISSING,
            encodedText.missing.toBooleanArray(),
        )
    }

    /** Module-owned resources in the rule language; null only when locale wrapping fails. */
    private fun gateResources(context: Context): android.content.res.Resources? = runCatching {
        val language = AppLocaleController.resolvedLanguage(
            context,
            RuleRepository(context).getGlobalSettings().languageMode,
        )
        val mode = if (language == SupportedLanguage.ENGLISH) AppLanguageMode.ENGLISH
        else AppLanguageMode.SIMPLIFIED_CHINESE
        AppLocaleController.wrap(context, mode).resources
    }.getOrNull()

    private data class ExtensionOpportunityAuthority(
        val maxMinutes: Int, val identity: String, val boot: Int,
        val usageUnavailable: Boolean = false, val groupUsagePending: Boolean = false,
    )

    private fun validExtensionIdentifier(value: String, maxLength: Int): Boolean =
        value.isNotBlank() && value.length <= maxLength && value.none { it == '\n' || it == '\r' }

    private fun extensionOpportunityAuthority(
        ctx: Context, repository: RuleRepository, pkg: String, session: String, incident: String,
        ordinaryRemainingMillis: Long = 0L,
    ): ExtensionOpportunityAuthority {
        val callingIdentity = Binder.clearCallingIdentity()
        try {
            val identity = repository.extensionAuthorityIdentity(pkg)
            val boot = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
            fun snapshot(minutes: Int) = ExtensionOpportunityAuthority(minutes, identity, boot)
            val rule = repository.getRule(pkg)
            val assigned = repository.groupForPackage(pkg)
            val group = assigned?.takeIf { it.enabled && pkg in it.packageNames }
            val settings = repository.getGlobalSettings()
            val now = java.time.ZonedDateTime.now()
            val day = now.toLocalDate()
            if (boot < 0 || !repository.ordinaryExtensionAllowed(pkg) ||
                !RuleActivationPolicy.hasEffectiveRule(rule, assigned) ||
                (group != null && !repository.groupExtensionSessionMatches(group, session, boot)) ||
                (group == null && rule.enabled && rule.dailyLaunchLimitEnabled && incident == "app-open|$pkg|$day")
            ) return snapshot(0)
            val quota = repository.previewExtension(pkg, session) ?: return snapshot(0)
            if (!quota.allowed) return snapshot(0)
            var maximumSeconds = settings.extensionSeconds
            if (group?.scheduleEnabled ?: rule.scheduleEnabled) {
                val schedule = com.liuml.apptimelimiter.core.ScheduleEvaluator.evaluate(
                    group?.scheduleMode ?: rule.scheduleMode, group?.scheduleWindows ?: rule.scheduleWindows, now,
                )
                if (!schedule.allowed) return snapshot(0)
                schedule.millisUntilTransition(now)?.let {
                    maximumSeconds = minOf(maximumSeconds, (it - ordinaryRemainingMillis).coerceAtLeast(0L) / 1_000L)
                }
            }
            val cooldown = when {
                group != null -> repository.getGroupCooldownRecord(group.id)
                settings.protectionMode == ProtectionMode.ACCESSIBILITY ->
                    com.liuml.apptimelimiter.nonroot.NonRootRuntimeStore(ctx).getAppCooldown(pkg)
                else -> null
            }
            if (cooldown != null && com.liuml.apptimelimiter.core.SharedCooldownPolicy.remainingMillisDual(
                    cooldown, System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot,
                ) > 0L
            ) return snapshot(0)
            if (readPomodoroOverlay {
                    PomodoroPolicy.blocksApps(
                        PomodoroRuntimeRepository(ctx).stateForGate(), pkg,
                        RuleActivationPolicy.hasEffectiveRule(rule, assigned),
                    )
                } == true
            ) return snapshot(0)
            if (group?.dailyEnabled == true) {
                val usage = SharedGroupUsageReader.read(ctx, group.packageNames, day, settings.usageStatsEnabled)
                val minutes = usage.extensionMinutes((group.dailyLimitSeconds.coerceIn(0L, Long.MAX_VALUE / 1_000L) * 1_000L),
                    maximumSeconds, ordinaryRemainingMillis)
                return if (minutes == null) snapshot(0).copy(usageUnavailable = true, groupUsagePending = true) else snapshot(minutes)
            }
            if (group == null && rule.dailyEnabled) {
                val packages = setOf(pkg)
                val system = runCatching {
                    DeviceUsageStatsRepository(ctx).let {
                        if (it.hasUsageAccess()) it.todayUsageSummaries(packages).takeIf { usage -> usage.keys.containsAll(packages) }
                        else null
                    }
                }.getOrNull()
                val module = if (settings.usageStatsEnabled) runCatching {
                    UsageStatsRepository(ctx).controlDurationsToday(packages)
                }.getOrNull() else null
                if (system == null && module == null) return snapshot(0).copy(usageUnavailable = true).copy(usageUnavailable = true)
                val used = GroupUsagePolicy.authoritativeTotalMillis(
                    packages, system.orEmpty().mapValues { it.value.durationMillis },
                    module.orEmpty(),
                )
                val limit = group?.dailyLimitSeconds ?: rule.effectiveDailyLimitSeconds
                val left = (limit.coerceIn(0L, Long.MAX_VALUE / 1_000L) * 1_000L - used).coerceAtLeast(0L)
                maximumSeconds = minOf(maximumSeconds, (left - ordinaryRemainingMillis).coerceAtLeast(0L) / 1_000L)
            }
            return snapshot((maximumSeconds / 60L).coerceIn(0L, 1_440L).toInt())
        } finally {
            Binder.restoreCallingIdentity(callingIdentity)
        }
    }

    private fun groupExtensionDenial(ctx: Context, group: AppGroup, settings: GlobalSettings): String? {
        val caller = Binder.clearCallingIdentity()
        return try {
            val usage = SharedGroupUsageReader.read(ctx, group.packageNames, LocalDate.now(), settings.usageStatsEnabled)
            val remaining = usage.remainingMillis((group.dailyLimitSeconds.coerceIn(0L, Long.MAX_VALUE / 1_000L) * 1_000L))
            when {
                remaining == null -> "group_usage_pending"
                remaining < (settings.extensionSeconds.coerceIn(0L, Long.MAX_VALUE / 1_000L) * 1_000L) -> "extension_opportunity_unavailable"
                else -> null
            }
        } finally {
            Binder.restoreCallingIdentity(caller)
        }
    }

    private fun hasSharedHookExtension(repository: RuleRepository, pkg: String): Boolean =
        repository.getGlobalSettings().protectionMode == ProtectionMode.XPOSED &&
            repository.groupForPackage(pkg)?.perLaunchEnabled == true

    private fun managerSharedExtensionPage(
        repository: RuleRepository, pkg: String, process: String, incident: String, round: String, extras: Bundle?,
    ): SharedExtensionPageProof? {
        val stamp = extras?.getString(RuleContract.KEY_EXTENSION_MANAGER_PRESENTATION).orEmpty()
        if (stamp.isBlank()) return null
        return verifiedSharedExtensionPageProof(repository, pkg, process, incident, round)?.takeIf { it.stamp == stamp }
    }

    private fun verifiedSharedExtensionPageProof(
        repository: RuleRepository, pkg: String, process: String, incident: String, round: String,
    ): SharedExtensionPageProof? {
        val page = LimitBlockActivity.verifiedSharedPage(pkg) ?: return null
        if (!page.authorizes(pkg, process, incident, round, repository.extensionAuthorityIdentity(pkg))) return null
        return page.takeIf {
            controlRuntime.read(runtimeToken(repository, pkg, process), SystemClock.elapsedRealtime())
                ?.let { it.state == ControlRuntimeState.RESTRICTION_VISIBLE && it.incident == incident } == true
        }
    }

    private fun sharedFailureReason(failure: Throwable): String = when (failure.message) {
        "extension_owner_changed" -> "opportunity_owner_changed"
        "extension_authority_changed" -> "authority_changed"
        "extension_session_changed" -> "round_or_boot_changed"
        else -> "storage_or_query_unavailable"
    }

    private fun sharedExtensionRejection(ctx: Context, pkg: String, operation: String, reason: String) {
        DiagnosticsRepository(ctx).appendRateLimited(
            "INFO", pkg, "SHARED_EXTENSION_REJECTED", "$operation|$reason",
            "action=$operation; reason=$reason", windowMillis = 15_000L,
        )
    }

    private fun claimExtensionOpportunity(
        ctx: Context, repository: RuleRepository, pkg: String, extras: Bundle,
        usageSession: String? = null, managerWarning: Boolean = false, managerRestriction: Boolean = false,
        isVisibleSession: () -> Boolean = { true },
    ): Bundle {
        val session = extras.getString(RuleContract.KEY_EXTENSION_SESSION_ID).orEmpty()
        val request = extras.getString(RuleContract.KEY_EXTENSION_REQUEST_ID).orEmpty()
        val day = extras.getString(RuleContract.KEY_DAY_TOKEN).orEmpty()
        if (!validExtensionIdentifier(session, 160) || !validExtensionIdentifier(request, 96) ||
            runCatching { LocalDate.parse(day) }.getOrNull() == null
        ) return denied("invalid_extension_request")
        fun receiptBundle(receipt: RuleRepository.ExtensionReceipt): Bundle = Bundle().apply {
            putBoolean(RuleContract.KEY_OK, true)
            putBoolean(RuleContract.KEY_EXTENSION_ALLOWED, true)
            putBoolean(RuleContract.KEY_EXTENSION_REQUIRES_AD, false)
            putInt(RuleContract.KEY_EXTENSION_REMAINING_COUNT, repository.previewExtension(pkg, session)?.remainingCount ?: -1)
            putLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS, receipt.durationMillis)
            putLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE, receipt.deadlineElapsedMillis)
            if (usageSession != null) putLong("extension_total_millis", repository.grantedExtensionMillis(pkg, usageSession))
        }
        val boot = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
        fun findReceipt() = runCatching { repository.opportunityReceipt(pkg, session, day, request, boot) }.getOrNull()
        if (repository.preOpenExtensionDenied(pkg, session)) return denied("extension_opportunity_unavailable")
        val sharedManager = managerRestriction && hasSharedHookExtension(repository, pkg)
        if (!sharedManager) findReceipt()?.let { return receiptBundle(it) }
        if (day != LocalDate.now().toString()) return denied("invalid_day_token")
        if (!isVisibleSession()) {
            if (sharedManager) sharedExtensionRejection(ctx, pkg, "claim", "runtime_not_visible")
            return denied("stale_session")
        }
        val version = extras.getInt(RuleContract.KEY_EXTENSION_FLOW_VERSION)
        val localChoice = version == RuleContract.EXTENSION_FLOW_VERSION_LOCAL
        val untimed = localChoice || version == RuleContract.EXTENSION_FLOW_VERSION_UNTIMED
        val processSession = extras.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
        val incident = extras.getString(RuleContract.KEY_INCIDENT_ID).orEmpty()
        if (untimed && (!validExtensionIdentifier(processSession, 160) || !validExtensionIdentifier(incident, 240)))
            return denied("missing_control_identity")
        val owner = if (untimed) RuleRepository.OpportunityOwner(pkg, processSession, incident) else null
        val managerPageProof = if (sharedManager && untimed && usageSession == processSession)
            managerSharedExtensionPage(repository, pkg, processSession, incident, session, extras) else null
        if (sharedManager) {
            if (managerPageProof == null) {
                sharedExtensionRejection(ctx, pkg, "claim", "manager_presentation_changed")
                return denied("stale_session")
            }
            findReceipt()?.let { return receiptBundle(it) }
            if (managerPageProof.independent?.claimIsCurrent(request, SystemClock.elapsedRealtime()) == false) {
                sharedExtensionRejection(ctx, pkg, "claim", "original_task_proof_expired")
                return denied("stale_session")
            }
        }
        val minutes = extras.getInt(RuleContract.KEY_EXTENSION_MINUTES, 0)
        val confirmed = extras.getLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, 0L)
        val warningOpened = extras.getLong(RuleContract.KEY_EXTENSION_WARNING_OPENED_AT, 0L)
        val warningDeadline = extras.getLong(RuleContract.KEY_EXTENSION_WARNING_DEADLINE, 0L)
        val early = warningOpened != 0L || warningDeadline != 0L
        val ordinaryRemainingMillis = if (early) {
            if (!localChoice || confirmed < warningOpened) return denied("invalid_extension_request")
            com.liuml.apptimelimiter.core.ExtensionOpportunity.frozenOrdinaryMillis(warningOpened, warningDeadline)
                ?: return denied("invalid_extension_request")
        } else 0L
        val authority = extensionOpportunityAuthority(
            ctx, repository, pkg, session, incident, ordinaryRemainingMillis,
        )
        if (localChoice) {
            val rule = repository.getRule(pkg)
            val group = repository.groupForPackage(pkg)
            val expectedIncident = if (group == null && rule.enabled && rule.perLaunchEnabled) {
                "app-launch|$pkg|$session"
            } else if (group?.enabled == true && group.perLaunchEnabled) {
                "group-launch|${group.id}|$session"
            } else return denied("extension_round_unavailable")
            if (incident != expectedIncident || extras.getInt(RuleContract.KEY_EXTENSION_BOOT, -1) != authority.boot ||
                extras.getString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY) != authority.identity ||
                (!managerWarning && !hasForegroundEvidence(ctx, pkg, false, extras))
            ) return denied("stale_session")
            if (group == null && rule.dailyLaunchLimitEnabled) {
                val admission = extras.getString(RuleContract.KEY_DAILY_LAUNCH_REQUEST_ID).orEmpty()
                val admitted = admission.isNotBlank() && runCatching {
                    ManagerControlDatabase.get(ctx).hasDailyLaunchAdmission(pkg, LocalDate.parse(day), admission)
                }.getOrDefault(false)
                if (!admitted) return denied("daily_launch_admission_unavailable")
            }
        }
        if (authority.groupUsagePending) {
            if (sharedManager) sharedExtensionRejection(ctx, pkg, "claim", "usage_unavailable")
            return denied("group_usage_pending")
        }
        if (early && minutes > authority.maxMinutes && authority.maxMinutes > 0) {
            return denied("extension_cap_changed").apply {
                putInt(RuleContract.KEY_EXTENSION_MAX_MINUTES, authority.maxMinutes)
            }
        }
        if (minutes !in 1..authority.maxMinutes || confirmed <= 0L) {
            if (sharedManager) sharedExtensionRejection(ctx, pkg, "claim", "authority_or_confirmation_rejected")
            return denied("extension_opportunity_unavailable")
        }
        val claim = runCatching {
            repository.claimExtension(
                pkg, day, session, request, RuleRepository.OpportunityClaim(
                    minutes, confirmed, authority.maxMinutes, authority.boot, authority.identity, usageSession, owner, localChoice,
                    ordinaryRemainingMillis,
                    extras.getLong(RuleContract.KEY_EXTENSION_ENTRY_OPENED_AT),
                    managerPageRequired = sharedManager,
                    managerPageProof = managerPageProof,
                ),
            )
        }.getOrElse { failure ->
            if (sharedManager) sharedExtensionRejection(ctx, pkg, "claim",
                (failure as? SharedExtensionRejected)?.reason ?: sharedFailureReason(failure))
            return denied(when {
                failure is SharedExtensionRejected && sharedManager -> "stale_session"
                failure is SharedExtensionRejected -> "extension_opportunity_unavailable"
                else -> "extension_quota_persist_failed"
            })
        }
        if (!claim.allowed) {
            if (sharedManager) sharedExtensionRejection(ctx, pkg, "claim", "opportunity_or_quota_rejected")
            return denied("extension_opportunity_unavailable")
        }
        return findReceipt()?.let(::receiptBundle) ?: denied("extension_receipt_unavailable")
    }

    /** All time caps come from manager-owned rules and measured usage, never from caller claims. */
    private fun gateAuthority(ctx: Context, repository: RuleRepository, pkg: String, session: String): GateAuthority {
        val cleared = Binder.clearCallingIdentity()
        try {
            val rule = repository.getRule(pkg)
            val assigned = repository.groupForPackage(pkg)
            val group = assigned?.takeIf { it.enabled && pkg in it.packageNames }
            val settings = repository.getGlobalSettings()
            val personal = assigned == null && rule.enabled
            val identity = GatePolicy.Identity(pkg, session, rule.version, group?.id.orEmpty(), group?.version ?: 0L,
                settings.protectionModeGeneration, settings.protectionMode.name)
            val config = PreOpenDecisionGatePolicy.Config(
                group?.sessionPlanningEnabled ?: (personal && rule.sessionPlanningEnabled),
                group?.preOpenWaitEnabled ?: (personal && rule.preOpenWaitEnabled),
                group?.preOpenWaitSeconds ?: rule.preOpenWaitSeconds,
                group?.preOpenWaitEscalationEnabled ?: rule.preOpenWaitEscalationEnabled,
                group?.preOpenWaitStepSeconds ?: rule.preOpenWaitStepSeconds,
                group?.preOpenWaitMaxSeconds ?: rule.preOpenWaitMaxSeconds,
                group?.preOpenSkipAllowed ?: rule.preOpenSkipAllowed)
            val boot = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
            val app = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.getOrNull()
            val tracked = group?.packageNames ?: setOf(pkg)
            // A grant must not reuse the display/GET_RULE cache. Missing entries mean that the
            // system query was unavailable; a successful query includes zero-use packages too.
            val system = DeviceUsageStatsRepository(ctx)
            val groupedDaily = group?.takeIf { it.dailyEnabled }
            val groupUsage = groupedDaily?.let {
                SharedGroupUsageReader.read(ctx, it.packageNames, LocalDate.now(), settings.usageStatsEnabled)
            }
            val systemUsage = if (groupedDaily == null) runCatching {
                if (system.hasUsageAccess()) system.todayUsageSummaries(tracked)
                    .takeIf { it.keys.containsAll(tracked) } else null
            }.getOrNull() else null
            val moduleUsage = if (groupedDaily == null && settings.usageStatsEnabled) runCatching {
                UsageStatsRepository(ctx).controlUsageForDay(tracked, LocalDate.now())
            }.getOrNull() else null
            val used = if (groupUsage != null) groupUsage.lowerBoundMillis.takeIf { groupUsage.complete }
            else if (systemUsage == null && moduleUsage == null) null else GroupUsagePolicy.authoritativeTotalMillis(
                tracked, systemUsage.orEmpty().mapValues { it.value.durationMillis }, moduleUsage.orEmpty().mapValues { it.value.durationMillis })
            val launches = listOfNotNull(systemUsage?.get(pkg)?.launchCount, moduleUsage?.get(pkg)?.launchCount).maxOrNull()
            var failure: ControlActionResult? = when {
                boot < 0 || app == null -> ControlActionResult.UNAVAILABLE
                !config.enabled || (!personal && group == null) -> ControlActionResult.STATE_CHANGED
                else -> null
            }
            val caps = mutableListOf<Long>()
            val dailyEnabled = group?.dailyEnabled ?: (personal && rule.dailyEnabled)
            val groupRemaining = groupedDaily?.let {
                groupUsage?.remainingMillis((it.dailyLimitSeconds.coerceIn(0L, Long.MAX_VALUE / 1_000L) * 1_000L))
            }
            val groupUsagePending = groupedDaily != null && groupRemaining == null
            if (groupedDaily != null) {
                groupRemaining?.let(caps::add)
            } else if (dailyEnabled) {
                if (used == null) failure = ControlActionResult.UNAVAILABLE else caps +=
                    ((rule.effectiveDailyLimitSeconds.coerceIn(0L, Long.MAX_VALUE / 1_000L) * 1_000L) - used).coerceAtLeast(0L)
            }
            if (group?.perLaunchEnabled ?: (personal && rule.perLaunchEnabled)) {
                val shared = group?.let { repository.getGroupPerLaunchSession(it.id) }
                val groupUsed = if (shared != null) GatePolicy.groupUsedMillisAtEntry(
                    shared, group.version, boot, SystemClock.elapsedRealtime(),
                    com.liuml.apptimelimiter.core.SessionRestPolicy.intervalMillis(group.cooldownEnabled,
                        group.cooldownSeconds.coerceIn(RuleRepository.MIN_COOLDOWN_SECONDS, RuleRepository.MAX_COOLDOWN_SECONDS) * 1000L)) else 0L
                caps += ((group?.perLaunchLimitSeconds ?: rule.perLaunchLimitSeconds).coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L - groupUsed).coerceAtLeast(0L)
            }
            if (group?.scheduleEnabled ?: (personal && rule.scheduleEnabled)) {
                val now = java.time.ZonedDateTime.now()
                val schedule = com.liuml.apptimelimiter.core.ScheduleEvaluator.evaluate(group?.scheduleMode ?: rule.scheduleMode,
                    group?.scheduleWindows ?: rule.scheduleWindows, now)
                if (!schedule.allowed) failure = ControlActionResult.STATE_CHANGED
                else schedule.millisUntilTransition(now)?.let { caps += it }
            }
            if (group != null && com.liuml.apptimelimiter.core.SharedCooldownPolicy.remainingMillisDual(
                    repository.getGroupCooldownRecord(group.id), System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot) > 0L)
                failure = ControlActionResult.STATE_CHANGED
            if (personal && settings.protectionMode == ProtectionMode.ACCESSIBILITY &&
                com.liuml.apptimelimiter.core.SharedCooldownPolicy.remainingMillisDual(
                    com.liuml.apptimelimiter.nonroot.NonRootRuntimeStore(ctx).getAppCooldown(pkg),
                    System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot) > 0L) failure = ControlActionResult.STATE_CHANGED
            val pomodoroBlocked = readPomodoroOverlay {
                PomodoroPolicy.blocksApps(PomodoroRuntimeRepository(ctx).stateForGate(), pkg,
                    RuleActivationPolicy.hasEffectiveRule(rule, assigned))
            }
            if (pomodoroBlocked == true) failure = ControlActionResult.STATE_CHANGED
            val latestGroup = repository.groupForPackage(pkg)?.takeIf { it.enabled && pkg in it.packageNames }
            val latestSettings = repository.getGlobalSettings()
            if (repository.getRule(pkg).version != identity.ruleVersion || latestGroup?.id.orEmpty() != identity.groupId ||
                (latestGroup?.version ?: 0L) != identity.groupVersion || latestSettings.protectionModeGeneration != identity.modeGeneration ||
                latestSettings.protectionMode.name != identity.protectionMode) failure = ControlActionResult.STATE_CHANGED
            val cap = caps.minOrNull()
            if (cap != null && cap <= 0L && failure == null) failure = ControlActionResult.QUOTA_EXHAUSTED
            return GateAuthority(identity, config, rule.dailyLaunchLimit.takeIf { personal && rule.dailyLaunchLimitEnabled },
                cap, used, launches, app?.loadLabel(ctx.packageManager)?.toString() ?: pkg, group?.name, app?.uid ?: -1, boot, failure, groupUsagePending, groupRemaining,
                extensionEnabled = settings.extensionEnabled &&
                    (group?.perLaunchEnabled == true || personal && rule.allowOrdinaryExtension))
        } finally { Binder.restoreCallingIdentity(cleared) }
    }

    private inline fun <T> readPomodoroOverlay(read: () -> T): T? = try {
        read()
    } catch (_: Exception) {
        // Keep existing rules authoritative while Pomodoro storage cannot be confirmed.
        null
    }

    private data class ValidatedDailyLaunch(
        val denial: String? = null,
        val id: String = "",
        val day: LocalDate = LocalDate.MIN,
        val nowElapsed: Long = 0L,
        val limit: Int = 0,
        val scope: DailyLaunchTransportScope? = null,
    )

    private fun validateDailyLaunch(
        repository: RuleRepository, pkg: String, extras: Bundle?,
    ): ValidatedDailyLaunch {
        val id = extras?.getString(RuleContract.KEY_DAILY_LAUNCH_REQUEST_ID).orEmpty()
        if (!PackageNamePolicy.isValid(pkg) || !isCallerAllowed(pkg) ||
            !isConfiguredPackage(repository, pkg) || id.length !in 8..128 ||
            id.any { !(it.isLetterOrDigit() || it in "-_:") }
        ) return ValidatedDailyLaunch(denial = "caller_mismatch")
        val rule = repository.getRule(pkg)
        val settings = repository.getGlobalSettings()
        if (repository.groupForPackage(pkg) != null || !rule.enabled || !rule.dailyLaunchLimitEnabled ||
            !com.liuml.apptimelimiter.core.ProtectionExecutionPolicy.ruleSnapshotMayExecute(
                settings.protectionMode,
                trustedNonRootRequest = Binder.getCallingUid() == Process.myUid() &&
                    extras?.getBoolean(RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT, false) == true,
            )
        ) return ValidatedDailyLaunch(denial = "launch_limit_inactive")
        val day = LocalDate.now()
        val nowElapsed = SystemClock.elapsedRealtime()
        var scope: DailyLaunchTransportScope? = null
        if (extras?.containsKey(RuleContract.KEY_DAILY_LAUNCH_REQUEST_DAY) == true) {
            val rulesetGeneration = repository.rulesetGeneration()
            if (extras.getString(RuleContract.KEY_DAILY_LAUNCH_REQUEST_DAY) != day.toString() ||
                extras.getLong(RuleContract.KEY_VERSION, -1L) != rule.version ||
                extras.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, -1L) != settings.protectionModeGeneration ||
                extras.getLong(RuleContract.KEY_RULESET_GENERATION, -1L) != rulesetGeneration
            ) return ValidatedDailyLaunch(denial = com.liuml.apptimelimiter.core.DailyLaunchAdmissionPolicy.CONTEXT_CHANGED)
            val deadline = extras.getLong(RuleContract.KEY_DAILY_LAUNCH_DEADLINE_ELAPSED, -1L)
            if (nowElapsed >= deadline) return ValidatedDailyLaunch(denial = "launch_request_expired")
            if (BuildConfig.DEBUG && pkg == "dev.timestop.scheduleqa") {
                scope = DailyLaunchTransportScope(pkg, settings.protectionMode, day, rule.version,
                    settings.protectionModeGeneration, rulesetGeneration, id, deadline)
            }
        }
        return ValidatedDailyLaunch(id = id, day = day, nowElapsed = nowElapsed,
            limit = rule.dailyLaunchLimit.coerceIn(1, 50), scope = scope)
    }

    private fun dailyLaunchTransportScope(ctx: Context, pkg: String, extras: Bundle?): DailyLaunchTransportScope? {
        if (!com.liuml.apptimelimiter.AuthorityStartup.isReady) return null
        val request = validateDailyLaunch(RuleRepository(ctx), pkg, extras)
        val scope = request.scope ?: return null
        val managerCaller = Binder.getCallingUid() == Process.myUid()
        val requestsOrdinaryMode = extras?.getBoolean(RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT) == true
        return scope.takeIf {
            when (it.mode) {
                ProtectionMode.XPOSED -> !managerCaller && !requestsOrdinaryMode
                ProtectionMode.ACCESSIBILITY -> managerCaller && requestsOrdinaryMode
            }
        }
    }

    private fun isCallerAllowed(requestedPackage: String): Boolean {
        if (requestedPackage.isBlank()) return false
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid()) return true
        val appOps = context?.getSystemService(AppOpsManager::class.java) ?: return false
        return runCatching {
            appOps.checkPackage(callingUid, requestedPackage)
            context?.packageManager?.getPackagesForUid(callingUid)?.contains(requestedPackage) == true
        }.getOrDefault(false)
    }

    private fun isValidRestrictionUiIncident(incidentId: String): Boolean =
        incidentId.isNotBlank() &&
            incidentId.length <= MAX_INCIDENT_ID_LENGTH &&
            incidentId.none { it == '\n' || it == '\r' }

    private fun encodeRestrictionUiClaim(record: RestrictionUiClaim): String =
        "${Base64.encodeToString(record.incidentId.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}.${record.expiresAtMillis}"

    private fun decodeRestrictionUiClaim(raw: String?): RestrictionUiClaim? {
        val parts = raw?.split('.', limit = 2) ?: return null
        if (parts.size != 2) return null
        val incidentId = runCatching {
            String(Base64.decode(parts[0], Base64.NO_WRAP), Charsets.UTF_8)
        }.getOrNull() ?: return null
        if (!isValidRestrictionUiIncident(incidentId)) return null
        val expiresAtMillis = parts[1].toLongOrNull()?.takeIf { it > 0L } ?: return null
        return RestrictionUiClaim(incidentId, expiresAtMillis)
    }

    private data class RestrictionUiClaim(
        val incidentId: String,
        val expiresAtMillis: Long,
    )

    private data class RestrictionUiClaimResult(
        val accepted: Boolean,
        val newClaim: Boolean,
        val activeIncidentId: String,
    )

    private fun isConfiguredPackage(repository: RuleRepository, packageName: String): Boolean {
        if (Binder.getCallingUid() == Process.myUid()) return true
        if (!PackageNamePolicy.isValid(packageName)) return false
        return RuleActivationPolicy.hasEffectiveRule(
            rule = repository.getRule(packageName),
            assignedGroup = repository.groupForPackage(packageName),
        )
    }

    /**
     * The target process is intentionally not allowed to execute su. It can only ask this
     * provider to perform a validated, package-scoped operation in the manager process.
     */
    private fun rootForceStopSelf(
        appContext: Context,
        repository: RuleRepository,
        packageNameArg: String?,
        extras: Bundle?,
    ): Bundle {
        val pkg = packageNameArg.orEmpty()
        val callingUid = Binder.getCallingUid()
        if (!PackageNamePolicy.isValid(pkg) || !isCallerAllowed(pkg) ||
            callingUid / 100_000 != Process.myUid() / 100_000) return denied("caller_mismatch")
        if (!isConfiguredPackage(repository, pkg)) return denied("rule_not_configured")
        val incident = extras?.getString(RuleContract.KEY_INCIDENT_ID).orEmpty()
        val session = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID).orEmpty()
        if (!isValidRestrictionUiIncident(incident) || !validExtensionIdentifier(session, MAX_SESSION_ID_LENGTH)) {
            return denied("invalid_control_identity")
        }
        val settings = repository.getGlobalSettings()
        if (!XposedRootSchedule.enabled(settings)) return denied("root_not_enabled")
        val rule = repository.getRule(pkg)
        val groupVersion = repository.groupForPackage(pkg)?.version ?: 0L
        if (extras == null || extras.getLong(RuleContract.KEY_VERSION, rule.version) != rule.version ||
            extras.getLong(RuleContract.KEY_GROUP_VERSION, groupVersion) != groupVersion ||
            extras.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, settings.protectionModeGeneration) !=
                settings.protectionModeGeneration) return denied("stale_rule")
        val request = RestrictionRequest(
            packageName = pkg, userId = callingUid / 100_000, reason = "xposed_limit",
            incidentId = if (extras.getBoolean("schedule_root_exit")) {
                "pid:${Binder.getCallingPid()}:${session.hashCode()}"
            } else incident, ruleVersion = rule.version, groupVersion = groupVersion,
            modeGeneration = settings.protectionModeGeneration, foregroundPackage = pkg,
            foregroundGeneration = 0L, sessionId = session,
            allowDelay = false, allowPin = false, allowAd = false,
        )
        val identity = Binder.clearCallingIdentity()
        val accepted = try {
            XposedRootSchedule.enqueue(appContext, request, extras.getBoolean("schedule_root_exit"))
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
        if (!accepted) return denied("root_request_rejected")
        return Bundle().apply {
            putBoolean(RuleContract.KEY_OK, true)
            putString(RuleContract.KEY_MESSAGE, "QUEUED")
        }
    }

    private fun denied() = Bundle().apply { putBoolean(RuleContract.KEY_OK, false) }

    /**
     * The persisted cooldown records which quota incident started it. Its prefix is the only
     * durable statement about what was reached, so the break page can show the same reason after
     * an edit even though per-process counters are gone.
     */
    private fun reachedKindsForIncident(incidentId: String): Set<QuotaKind> {
        if (incidentId.isBlank()) return emptySet()
        return when (incidentId.substringBefore('|')) {
            "app-daily" -> setOf(QuotaKind.APP_DAILY)
            // Daily launch count is its own quota kind; reporting it as the daily minute quota let
            // the page drop the launch gate after any edit (it never matched APP_DAILY_LAUNCH).
            "app-open" -> setOf(QuotaKind.APP_DAILY_LAUNCH)
            "group-daily" -> setOf(QuotaKind.GROUP_DAILY)
            "app-launch" -> setOf(QuotaKind.APP_PER_LAUNCH)
            "group-launch" -> setOf(QuotaKind.GROUP_PER_LAUNCH)
            else -> emptySet()
        }
    }

    private fun denied(reason: String) = denied().apply {
        putString(RuleContract.KEY_MESSAGE, reason.take(MAX_MESSAGE_LENGTH))
    }

    private fun safeAdd(left: Long, right: Long): Long =
        if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right

    private fun generateBreakSessionToken(): String {
        val bytes = ByteArray(BREAK_SESSION_TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )
    }

    private fun currentOverrideIdentity(
        repository: RuleRepository,
        packageName: String,
        extras: Bundle?,
    ): TemporaryOverrideIdentity? {
        if (!PackageNamePolicy.isValid(packageName) || packageName !in repository.configuredPackages()) {
            return null
        }
        val sessionId = extras?.getString(RuleContract.KEY_PROCESS_SESSION_ID)
            .orEmpty().take(MAX_SESSION_ID_LENGTH)
        if (sessionId.isBlank() || sessionId.hasLineBreak()) return null
        val rule = repository.getRule(packageName)
        return TemporaryOverrideIdentity(
            packageName = packageName,
            processSessionId = sessionId,
            ruleVersion = rule.version,
            groupVersion = repository.groupForPackage(packageName)?.version ?: 0L,
            protectionModeGeneration = repository.getGlobalSettings().protectionModeGeneration,
        )
    }

    private fun String.hasLineBreak(): Boolean = any { it == '\n' || it == '\r' }

    private fun diagnosticParentAuth(
        context: android.content.Context,
        enabled: Boolean,
        packageName: String,
        event: String,
        message: String,
    ) {
        if (!enabled) return
        // The authoritative outbox is committed with PIN state. Never emit a premature success
        // text log (or take diagnostics file locks) while that transaction can still roll back.
        if (ManagerControlDatabase.get(context).hasTransaction()) return
        DiagnosticsRepository(context).append("INFO", packageName, event, message)
    }

    private fun lookupSystemUsage(
        repository: RuleRepository,
        requiredPackages: Set<String>,
        group: AppGroup?,
    ): SystemUsageLookup {
        val today = LocalDate.now()
        val zone = java.time.ZoneId.systemDefault().id
        val nowElapsed = SystemClock.elapsedRealtime()
        val (snapshot, lastComplete) = synchronized(usageCacheLock) { usageSnapshot to lastCompleteUsageSnapshot }
        fun matches(sample: SystemUsageSnapshot): Boolean =
            sample.day == today && sample.zone == zone && sample.packageNames.containsAll(requiredPackages) &&
                (group == null || sample.membership[group.id] == RuleRuntimeIdentity.groupMembershipRevision(group))
        val current = snapshot?.takeIf(::matches)
        val older = lastComplete?.takeIf(::matches)
        val usableCurrent = current?.takeIf { group != null || it.durations.keys.containsAll(requiredPackages) }
        val fresh = usableCurrent != null &&
            nowElapsed - usableCurrent.measuredAtElapsedMillis in 0L..SYSTEM_USAGE_REFRESH_INTERVAL_MS
        val availableSnapshot = usableCurrent ?: older
        if (!fresh) {
            val packagesToRefresh = repository.configuredPackages()
                .ifEmpty { requiredPackages }
                .toSet()
            val membership = repository.getGroups().associate { it.id to RuleRuntimeIdentity.groupMembershipRevision(it) }
            requestSystemUsageRefresh(packagesToRefresh, membership)
        }
        return if (availableSnapshot != null) {
            SystemUsageLookup(
                durations = availableSnapshot.durations,
                measuredAtElapsedMillis = availableSnapshot.measuredAtElapsedMillis,
                available = true,
                refreshPending = !fresh,
                day = today,
                zone = zone,
                olderDurations = older?.durations.orEmpty(),
                olderMeasuredAtElapsedMillis = older?.measuredAtElapsedMillis,
            )
        } else {
            SystemUsageLookup(
                durations = emptyMap(),
                measuredAtElapsedMillis = nowElapsed,
                available = false,
                refreshPending = true,
            )
        }
    }

    private fun requestSystemUsageRefresh(
        packageNames: Set<String>,
        membership: Map<String, Long>,
    ) {
        if (packageNames.isEmpty()) return
        val nowElapsed = SystemClock.elapsedRealtime()
        val refreshGeneration: Long
        synchronized(usageCacheLock) {
            if (usageRefreshInFlight) return
            if (
                lastUsageRefreshAttemptElapsedMillis != Long.MIN_VALUE &&
                nowElapsed - lastUsageRefreshAttemptElapsedMillis <
                MIN_SYSTEM_USAGE_REFRESH_ATTEMPT_INTERVAL_MS
            ) return
            usageRefreshInFlight = true
            refreshGeneration = usageCacheGeneration
            lastUsageRefreshAttemptElapsedMillis = nowElapsed
        }
        usageRefreshExecutor.execute {
            try {
                val queryDay = LocalDate.now()
                val queryZone = java.time.ZoneId.systemDefault().id
                val queryElapsed = SystemClock.elapsedRealtime()
                val durations = runCatching {
                    DeviceUsageStatsRepository(requireNotNull(context)).usageSnapshot(packageNames, queryDay, reuseCached = false)
                        .summaries.mapValues { it.value.durationMillis }
                }.getOrDefault(emptyMap())
                if (LocalDate.now() == queryDay && java.time.ZoneId.systemDefault().id == queryZone) {
                    synchronized(usageCacheLock) {
                        if (refreshGeneration == usageCacheGeneration) {
                            // Keep partial coverage in the current sample. An earlier complete
                            // sample can only contribute a same-day, same-membership lower bound.
                            val sample = SystemUsageSnapshot(queryDay, packageNames, durations, queryElapsed, queryZone, membership)
                            if (durations.keys.containsAll(packageNames)) lastCompleteUsageSnapshot = sample
                            usageSnapshot = sample
                        }
                    }
                }
            } finally {
                synchronized(usageCacheLock) { usageRefreshInFlight = false }
            }
        }
    }

    private fun vibrateWarning(appContext: android.content.Context, packageName: String): Boolean {
        val nowElapsed = SystemClock.elapsedRealtime()
        synchronized(warningVibrationLock) {
            val last = lastWarningVibrationByPackage[packageName] ?: Long.MIN_VALUE
            if (last != Long.MIN_VALUE && nowElapsed - last < WARNING_VIBRATION_MIN_INTERVAL_MS) {
                return true
            }
        }
        val identity = Binder.clearCallingIdentity()
        val vibrated = try {
            runCatching {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    appContext.getSystemService(Vibrator::class.java)
                } ?: return false
                if (!vibrator.hasVibrator()) return false
                vibrator.vibrate(
                    VibrationEffect.createOneShot(
                        WARNING_VIBRATION_DURATION_MS,
                        VibrationEffect.DEFAULT_AMPLITUDE,
                    ),
                )
                true
            }.getOrDefault(false)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
        if (vibrated) {
            synchronized(warningVibrationLock) {
                lastWarningVibrationByPackage[packageName] = nowElapsed
            }
        }
        return vibrated
    }

    private companion object {
        const val AUTHORITY_READY_WAIT_MILLIS = 2_000L
        const val MAX_REPORTED_DURATION_MS = 24L * 60L * 60L * 1000L
        const val MAX_COUNTER_INCREMENT = 100
        const val MAX_HOOK_VERSION_CODE = 1_000_000
        const val MAX_EVENT_LENGTH = 80
        const val MAX_MESSAGE_LENGTH = 2_000
        const val MAX_INCIDENT_ID_LENGTH = 320
        const val SYSTEM_USAGE_REFRESH_INTERVAL_MS = 15_000L
        const val MIN_SYSTEM_USAGE_REFRESH_ATTEMPT_INTERVAL_MS = 5_000L
        const val WARNING_VIBRATION_DURATION_MS = 1_200L
        const val WARNING_VIBRATION_MIN_INTERVAL_MS = 30_000L
        const val BREAK_SESSION_PREFS = "break_sessions"
        const val RESTRICTION_UI_PREFS = "restriction_ui_private"
        const val RESTRICTION_UI_PREFIX = "active."
        const val RESTRICTION_UI_TTL_MS = 10L * 60L * 1_000L
        const val KEY_BREAK_SESSION_RECORDS = "records"
        const val BREAK_SESSION_TOKEN_BYTES = 24
        const val MAX_BREAK_SESSION_TOKEN_LENGTH = 128
        const val MAX_SESSION_ID_LENGTH = 160
        const val MAX_AUTH_REASON_LENGTH = 80
        const val MAX_GROUP_SESSION_SEGMENT_MILLIS = 24L * 60L * 60L * 1_000L
        const val REWARDED_AD_PENDING_TTL_MILLIS = 5L * 60L * 1_000L
        val ALLOWED_LOG_LEVELS = setOf("DEBUG", "INFO", "WARN", "ERROR")
    }

    private data class SystemUsageSnapshot(
        val day: LocalDate,
        val packageNames: Set<String>,
        val durations: Map<String, Long>,
        val measuredAtElapsedMillis: Long,
        val zone: String,
        val membership: Map<String, Long>,
    )

    private data class SystemUsageLookup(
        val durations: Map<String, Long>,
        val measuredAtElapsedMillis: Long,
        val available: Boolean,
        val refreshPending: Boolean,
        val day: LocalDate? = null,
        val zone: String? = null,
        val olderDurations: Map<String, Long> = emptyMap(),
        val olderMeasuredAtElapsedMillis: Long? = null,
    ) {
        companion object {
            val EMPTY = SystemUsageLookup(emptyMap(), 0L, false, false)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

/** Ownership and report form one critical section with registration; this is not window attestation. */
internal fun reportAuthenticatedControlSurface(evidence: com.liuml.apptimelimiter.security.ControlResumeEvidence,
    packageName: String, sessionId: String, callerUid: Int, callerPid: Int, capability: String,
    report: () -> Unit): Boolean = synchronized(evidence) {
    if (capability.length !in 32..128 || !evidence.matches(sessionId, packageName, callerUid, callerPid, capability)) false
    else { report(); true }
}
