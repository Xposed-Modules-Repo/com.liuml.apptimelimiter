package com.liuml.apptimelimiter.nonroot

import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.core.DailyLaunchAdmissionPolicy as DailyLaunchAdmission
import com.liuml.apptimelimiter.core.DailyLaunchCountPolicy
import com.liuml.apptimelimiter.ipc.DailyLaunchAdmissionCall
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import com.liuml.apptimelimiter.LimitBlockActivity
import com.liuml.apptimelimiter.FocusBlockActivity
import com.liuml.apptimelimiter.ParentUnlockActivity
import com.liuml.apptimelimiter.core.GroupUsagePolicy
import com.liuml.apptimelimiter.core.ForceExitCooldown
import com.liuml.apptimelimiter.core.ForceExitReasonPolicy
import com.liuml.apptimelimiter.core.GateStage
import com.liuml.apptimelimiter.core.SessionRestPolicy
import com.liuml.apptimelimiter.core.QuotaIncidentPolicy
import com.liuml.apptimelimiter.core.QuotaKind
import com.liuml.apptimelimiter.core.RuleRuntimeIdentity
import com.liuml.apptimelimiter.core.ScheduleBlockPolicy
import com.liuml.apptimelimiter.core.SharedGroupSessionAction
import com.liuml.apptimelimiter.core.SharedGroupSessionPolicy
import com.liuml.apptimelimiter.core.SharedGroupSessionRecord
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.core.ScheduleConstraint
import com.liuml.apptimelimiter.core.ScheduleEvaluator
import com.liuml.apptimelimiter.core.UsageReportingPolicy
import com.liuml.apptimelimiter.core.UsageMilestonePolicy
import com.liuml.apptimelimiter.core.SharedCooldownPolicy
import com.liuml.apptimelimiter.core.RestrictionExecutionResult
import com.liuml.apptimelimiter.core.ProtectionExecutionPolicy
import com.liuml.apptimelimiter.core.RestrictionRequest
import com.liuml.apptimelimiter.core.ControlSessionToken
import com.liuml.apptimelimiter.core.ControlSessionTokenPolicy
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.security.ChildLockRepository
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository
import com.liuml.apptimelimiter.core.PomodoroPolicy
import com.liuml.apptimelimiter.core.PomodoroPhase
import com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository
import com.liuml.apptimelimiter.statistics.OrdinaryQuotaHitResult
import com.liuml.apptimelimiter.statistics.UsageStatsRepository
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class ForegroundControlCoordinator(
    private val service: AccessibilityService,
) {
    private val appContext = service.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "time-stop-non-root").apply { isDaemon = true }
    }
    private val repository = RuleRepository(appContext)
    private val runtimeStore = NonRootRuntimeStore(appContext)
    private val usageRepository = UsageStatsRepository(appContext)
    private val deviceUsageRepository = DeviceUsageStatsRepository(appContext)
    private val diagnostics = DiagnosticsRepository(appContext)
    private val statusRepository = NonRootProtectionStatusRepository.get(appContext)
    private val shizuku = ShizukuExecutionRepository.get(appContext)
    private val rootExecutor = RootExecutor(appContext)
    // Read once per real foreground observation; no privileged polling or content access.
    private var taskBindingKey = ""
    private var taskBindingSnapshot: TargetTaskSnapshot? = null
    private val usageMilestoneNotifier = UsageMilestoneNotifier(appContext)
    private val usageMilestones = UsageMilestonePolicy.Tracker()
    private var limitTipsDay: LocalDate? = null
    private val shownLimitTips = linkedSetOf<String>()
    private var limitTipCallback: Runnable? = null
    private var limitTipPlanGeneration = 0L
    private val overlayUsageSession = "accessibility:${UUID.randomUUID()}"
    private val overlay = NonRootSessionPlanOverlay(service, ::reportControlSurface) { level, packageName, event, message ->
        log(packageName, event, message, level)
    }
    private val generation = AtomicLong(0L)
    private var replanEditor: EvaluationResult? = null
    private val foregroundGeneration = AtomicLong(0L)
    private val sessions = mutableMapOf<String, NonRootSessionState>()
    private val groupPerLaunchSessions = Collections.synchronizedMap(
        mutableMapOf<String, SharedGroupSessionRecord>(),
    )
    private val groupSessionLocks = mutableMapOf<String, Any>()
    private val planPromptAttempts = mutableMapOf<String, Int>()
    private val preOpenGateTokens = mutableMapOf<String, String>()
    private val preOpenGateExitBridges = mutableMapOf<String, Bundle>()
    private val dailyLaunchAdmissions = java.util.concurrent.ConcurrentHashMap<String,
        com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.Admission>()
    private val dailyLaunchProcessId = UUID.randomUUID()
    private val dailyLaunchIo = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "time-stop-launch-admission").apply { isDaemon = true }
    }
    private var dailyLaunchHold: DailyLaunchHold? = null
    /** One `DAILY_LAUNCH_UNKNOWN` per package per service lifetime; the count re-reads per launch. */
    private val dailyLaunchUnknownLoggedPackages = mutableSetOf<String>()
    private val recordedLimitIncidents = linkedSetOf<String>()
    private val closedExtensionRounds = linkedSetOf<Pair<String, String>>()
    private var restrictionEntryScope: RestrictionEntryScope? = null
    private var restrictionEntryPresentation = com.liuml.apptimelimiter.ui.ExtensionEntryPresentation()
    private val lastSignalElapsedMillis = mutableMapOf<String, Long>()
    private val compatibilityRetryAfterElapsedMillis = mutableMapOf<String, Long>()
    private val activeParentOverridePackages = mutableSetOf<String>()
    private var parentAuthTargetPackage: String? = null
    private var parentAuthTargetSessionId: String? = null
    private var lastRuntimeWarningToken = ""
    private var suppressNextGenericBreakPageToast = false
    private var lastRuntimeWarningAtElapsedMillis = Long.MIN_VALUE
    private var foregroundPackage: String? = null
    private var visibleRestrictionPackage: String? = null
    private var foregroundDetectedAtMillis = 0L
    private var lastForegroundSignal: ForegroundSignalSnapshot? = null
    private var foregroundExecutionSnapshot: ForegroundExecutionSnapshot? = null
    private var homePackages: Set<String> = resolveHomePackages()
    private var compatibilityCandidate: CompatibilitySignalState? = null
    private var uiState = NonRootUiExecutionState.IDLE
    private var pendingBreakPageAttempt: BreakPageAttempt? = null
    private var interactive = true
    private var openTipPendingPackage: String? = null
    @Volatile private var destroyed = false
    private var pomodoroBoundary: Runnable? = null
    init {
        runtimeStore.recoverInterruptedSessions(SystemClock.elapsedRealtime()).forEach {
            log(
                it,
                "NON_ROOT_SESSION_RECOVERED_PAUSED",
                "A foreground segment left active by process loss was paused without charging " +
                    "the unobserved gap",
                "WARN",
            )
        }
    }

    internal fun recoverStartupForeground(
        window: AccessibilityStartupWindowBuffer.CapturedWindow?,
        isScreenInteractive: () -> Boolean,
    ) {
        recoverForegroundFromUsageStats(foregroundGeneration.get(), window, isScreenInteractive)
    }

    fun recoverForegroundFromUsageStats() = recoverForegroundFromUsageStats(null, null, null)

    private fun recoverForegroundFromUsageStats(
        startupGeneration: Long?,
        startupWindow: AccessibilityStartupWindowBuffer.CapturedWindow?,
        isStartupScreenInteractive: (() -> Boolean)?,
    ) {
        executor.execute {
            val recovered = deviceUsageRepository.currentForegroundSnapshot()
            if (recovered == null) {
                log(
                    appContext.packageName,
                    "NON_ROOT_FOREGROUND_RECOVERY_EMPTY",
                    "UsageStats did not return a foreground package",
                    "WARN",
                )
                return@execute
            }
            handler.post {
                if (destroyed || (startupGeneration != null && foregroundGeneration.get() != startupGeneration) ||
                    isStartupScreenInteractive?.invoke() == false
                ) return@post
                val nowUptime = SystemClock.uptimeMillis()
                if (startupWindow?.matchesCurrentForeground(recovered.packageName, nowUptime, interactive) == true) {
                    val window = startupWindow.window
                    val observedAtMillis = System.currentTimeMillis() - (nowUptime - startupWindow.eventUptimeMillis)
                    statusRepository.recordAccessibilitySignal(window.source)
                    log(window.packageName, "NON_ROOT_STARTUP_WINDOW_CONFIRMED",
                        "source=${window.source}, ageMs=${nowUptime - startupWindow.eventUptimeMillis}")
                    onForegroundSignal(window.packageName, window.type, window.source, observedAtMillis)
                    return@post
                }
                if (startupWindow != null) {
                    log(startupWindow.window.packageName, "NON_ROOT_STARTUP_WINDOW_DISCARDED",
                        "ageMs=${nowUptime - startupWindow.eventUptimeMillis}, usageMatches=" +
                            (startupWindow.window.packageName == recovered.packageName))
                }
                val shouldAccept = ForegroundSignalPolicy.shouldOverrideWithUsageStats(
                    current = lastForegroundSignal,
                    usagePackageName = recovered.packageName,
                    usageObservedAtMillis = recovered.observedAtMillis,
                )
                statusRepository.recordUsageReconciliation(
                    matched = recovered.packageName == foregroundPackage,
                )
                if (!shouldAccept && foregroundPackage != null) return@post
                log(
                    recovered.packageName,
                    "NON_ROOT_FOREGROUND_RECOVERED",
                    "source=UsageStats, observedAt=${recovered.observedAtMillis}",
                )
                acceptForegroundSignal(
                    packageName = recovered.packageName,
                    eventType = 0,
                    source = ForegroundSignalSource.USAGE_STATS_RECOVERY,
                    observedAtMillis = recovered.observedAtMillis,
                )
            }
        }
    }

    fun onProtectionModeChanged(
        mode: com.liuml.apptimelimiter.data.ProtectionMode,
        modeGeneration: Long,
    ) {
        val previousPackage = foregroundPackage
        val previousUiState = uiState
        generation.incrementAndGet()
        foregroundGeneration.incrementAndGet()
        clearDailyLaunchHold()
        handler.removeCallbacksAndMessages(null)
        overlay.dismiss("protection_mode_changed")
        pendingBreakPageAttempt = null
        visibleRestrictionPackage = null
        sessions.clear()
        groupPerLaunchSessions.clear()
        planPromptAttempts.clear()
        runtimeStore.clearAllSessions()
        foregroundPackage = null
        foregroundExecutionSnapshot = null
        foregroundDetectedAtMillis = 0L
        lastForegroundSignal = null
        compatibilityCandidate = null
        transitionUiState(
            NonRootUiExecutionState.IDLE,
            previousPackage.orEmpty().ifBlank { appContext.packageName },
            "protection_mode_changed",
        )
        log(
            appContext.packageName,
            "PROTECTION_MODE_TRANSITION_COMPLETED",
            "mode=$mode generation=$modeGeneration previousPackage=${previousPackage.orEmpty()} " +
                "previousUi=$previousUiState",
        )
    }

    fun refreshHomePackages() {
        homePackages = resolveHomePackages()
        log(
            appContext.packageName,
            "NON_ROOT_HOME_PACKAGES_REFRESHED",
            "count=${homePackages.size}, packages=${homePackages.sorted().joinToString(",").take(300)}",
        )
    }

    fun onForegroundSignal(
        packageName: String,
        eventType: Int = 0,
        source: ForegroundSignalSource,
        observedAtMillis: Long = System.currentTimeMillis(),
    ) {
        // Window movement/resizing is event-driven; never poll privileged task geometry.
        if (overlay.isWindowRestrictionShowing && packageName == foregroundPackage) taskBindingKey = ""
        val kind = classifyForegroundPackage(packageName)
        if (
            source == ForegroundSignalSource.ACCESSIBILITY_CONTENT_COMPAT &&
            kind != ForegroundPackageKind.HOME
        ) {
            handleCompatibilitySignal(packageName, eventType, observedAtMillis)
            return
        }
        acceptForegroundSignal(packageName, eventType, source, observedAtMillis)
    }

    private fun acceptForegroundSignal(
        packageName: String,
        eventType: Int,
        source: ForegroundSignalSource,
        observedAtMillis: Long,
    ) {
        if (destroyed || !interactive || packageName.isBlank()) return
        val kind = classifyForegroundPackage(packageName)
        val confirmedByAccessibility =
            ForegroundPackagePolicy.isAuthoritativeAccessibilitySignal(source)
        if (
            NonRootUiExecutionPolicy.shouldSuppressTargetSignalBehindBreakPage(
                uiState = uiState,
                signalPackageName = packageName,
                visibleRestrictionPackage = visibleRestrictionPackage,
                breakPageActivityForeground =
                    LimitBlockActivity.isRestrictionPageForegroundFor(packageName),
            )
        ) {
            log(
                packageName,
                "NON_ROOT_DUPLICATE_UI_SUPPRESSED",
                "kind=break_page, reason=target_window_behind_active_page",
            )
            return
        }
        if (kind.isTransientSurface) {
            val surfaceGeneration = foregroundGeneration.incrementAndGet()
            foregroundExecutionSnapshot = ForegroundExecutionSnapshot(
                packageName = packageName,
                kind = kind,
                source = source,
                generation = surfaceGeneration,
                observedAtMillis = observedAtMillis,
                confirmedByAccessibility = confirmedByAccessibility,
            )
            generation.incrementAndGet()
            cancelPendingActionForForeground(packageName, kind, "transient_surface")
            log(
                packageName,
                "NON_ROOT_FOREGROUND_SIGNAL",
                "source=$source, eventType=$eventType, kind=$kind, accepted=surface_only",
            )
            return
        }
        val previous = foregroundPackage
        if (previous == packageName) {
            if (NonRootActionGuard.shouldRestoreSamePackageSnapshot(
                    currentForegroundPackageName = previous,
                    signalPackageName = packageName,
                    signalKind = kind,
                    signalConfirmedByAccessibility = confirmedByAccessibility,
                    currentExecutionSnapshot = foregroundExecutionSnapshot,
                )
            ) {
                val recoveredFromUsage = foregroundExecutionSnapshot?.source in setOf(
                    ForegroundSignalSource.USAGE_STATS_RECOVERY, ForegroundSignalSource.USAGE_STATS_RECONCILE,
                )
                val confirmedGeneration = foregroundGeneration.incrementAndGet()
                foregroundExecutionSnapshot = ForegroundExecutionSnapshot(
                    packageName = packageName,
                    kind = kind,
                    source = source,
                    generation = confirmedGeneration,
                    observedAtMillis = observedAtMillis,
                    confirmedByAccessibility = true,
                )
                lastForegroundSignal = ForegroundSignalSnapshot(
                    packageName = packageName,
                    source = source,
                    observedAtMillis = observedAtMillis,
                    acceptedAtElapsedMillis = SystemClock.elapsedRealtime(),
                )
                generation.incrementAndGet()
                if (kind == ForegroundPackageKind.TARGET_APP) {
                    log(
                        packageName,
                        "NON_ROOT_FOREGROUND_SIGNAL",
                        "source=$source, eventType=$eventType, kind=$kind, " +
                            "accepted=" + if (recoveredFromUsage) "confirmed_after_usage_recovery"
                            else "restored_after_transient_surface",
                    )
                    statusRepository.recordForegroundAccepted(source, observedAtMillis)
                    scheduleEvaluation(packageName, 0L)
                }
            }
            if (kind == ForegroundPackageKind.HOME) {
                cancelPendingActionForForeground(packageName, kind, "home_repeated")
            }
            return
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        lastForegroundSignal = ForegroundSignalSnapshot(
            packageName = packageName,
            source = source,
            observedAtMillis = observedAtMillis,
            acceptedAtElapsedMillis = nowElapsed,
        )
        statusRepository.recordForegroundAccepted(source, observedAtMillis)
        log(
            packageName,
            "NON_ROOT_FOREGROUND_SIGNAL",
            "source=$source, eventType=$eventType, kind=$kind, previous=${previous.orEmpty()}",
        )
        if (previous != null) {
            val previousHasPendingGate = preOpenGateTokens.containsKey(previous) ||
                (sessions[previous] ?: runtimeStore.loadSession(previous))
                    ?.preOpenGateToken?.isNotBlank() == true
            pauseSession(
                previous,
                nowElapsed,
                preserveTimedParentOverride = BuildConfig.MODERN_XPOSED_ENABLED,
                preservePreOpenGateSession = previousHasPendingGate,
            )
            restoreInterruptedPlanPrompt(previous, "foreground_changed_to_$kind")
        }
        clearDailyLaunchHold()
        cancelPendingActionForForeground(packageName, kind, "foreground_changed")
        overlay.dismiss("foreground_changed:$previous->$packageName")
        if (
            uiState == NonRootUiExecutionState.BREAK_PAGE_VISIBLE &&
            packageName != appContext.packageName
        ) {
            visibleRestrictionPackage = null
            transitionUiState(
                NonRootUiExecutionState.IDLE,
                packageName,
                "break_page_backgrounded",
            )
        } else if (!uiState.isRestrictionUi) {
            transitionUiState(NonRootUiExecutionState.IDLE, packageName, "foreground_changed")
        }
        foregroundPackage = packageName
        openTipPendingPackage = packageName.takeIf { previous != appContext.packageName }
        foregroundDetectedAtMillis = observedAtMillis
        val acceptedForegroundGeneration = foregroundGeneration.incrementAndGet()
        foregroundExecutionSnapshot = ForegroundExecutionSnapshot(
            packageName = packageName,
            kind = kind,
            source = source,
            generation = acceptedForegroundGeneration,
            observedAtMillis = observedAtMillis,
            confirmedByAccessibility = confirmedByAccessibility,
        )
        generation.incrementAndGet()
        if (kind == ForegroundPackageKind.HOME) {
            log(
                packageName,
                "NON_ROOT_HOME_FOREGROUND_ACCEPTED",
                "source=$source, eventType=$eventType, previous=${previous.orEmpty()}",
            )
            return
        }
        if (
            packageName == appContext.packageName
        ) return
        if (parentAuthTargetPackage == packageName) {
            parentAuthTargetPackage = null
            parentAuthTargetSessionId = null
        }
        val settings = repository.getGlobalSettings()
        val rule = repository.getRule(packageName)
        val group = repository.groupForPackage(packageName)
        if (!hasEffectiveRule(rule, group)) {
            clearActiveRestriction(packageName, "foreground_without_rule")
            return
        }
        if (!settings.protectionMode.usesNonRoot) {
            stopNonRootForSelectedMode(packageName)
            log(
                packageName,
                "NON_ROOT_FOREGROUND_IGNORED",
                "reason=selected_mode_${settings.protectionMode}",
                "WARN",
            )
            return
        }
        val focusState = runCatching { PomodoroRuntimeRepository(appContext).state() }.getOrElse {
            log(packageName, "POMODORO_STATE_UNCONFIRMED", "ordinary_rules_continue=true", "WARN")
            com.liuml.apptimelimiter.core.PomodoroState()
        }
        if (PomodoroPolicy.blocksApps(focusState, packageName, true)) {
            log(packageName, "POMODORO_FOCUS_BLOCKED", "phase=${focusState.phase}; generation=${focusState.generation}; quotas_not_recorded=true")
            showFocusBlock(packageName, focusState, settings)
            return
        }
        schedulePomodoroBoundary(packageName, focusState)
        log(
            packageName,
            "NON_ROOT_FOREGROUND_ACCEPTED",
            "source=${source.name}, eventType=$eventType, previous=${previous.orEmpty()}, " +
                "ruleVersion=${rule.version}, groupVersion=${group?.version ?: 0L}",
        )
        if (!deviceUsageRepository.hasUsageAccess()) {
            log(
                packageName,
                "NON_ROOT_PERMISSION_MISSING",
                "permission=PACKAGE_USAGE_STATS",
                "WARN",
            )
            showRuntimeWarning(
                token = "usage_access",
                packageName = packageName,
                message = if (isEnglish(settings)) {
                    "Time Stop basic protection is inactive. Grant usage access."
                } else {
                    "时停普通保护未生效，请授予使用情况访问权限"
                },
            )
            return
        }
        if (confirmedByAccessibility) {
            showShizukuFallbackWarning(settings, packageName)
        }
        val pendingGateToken = preOpenGateTokens[packageName]
            ?: (sessions[packageName] ?: runtimeStore.loadSession(packageName))
                ?.preOpenGateToken?.takeIf(String::isNotBlank)
        if (pendingGateToken == null) {
            resumeAfterPreOpenGate(packageName, rule, group, settings, nowElapsed, null, null)
            return
        }
        // Database/IPC runs off the service main thread. A later foreground cancels this continuation.
        val expectedForeground = foregroundGeneration.get()
        executor.execute {
            val client = com.liuml.apptimelimiter.ipc.PreOpenGateClient(appContext, packageName)
            val response = client.read(pendingGateToken)
            val targetTask = inspectTargetTask(packageName, settings)
            val cancelledForWindow = targetTask.isWindowed() &&
                response?.getBoolean(RuleContract.KEY_OK) == true &&
                response.getLong(RuleContract.KEY_GATE_OWNER_GENERATION, -1L) == 0L &&
                response.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).isNullOrEmpty() &&
                cancelUnshownPlan(packageName, pendingGateToken)
            handler.post {
                if (destroyed || foregroundPackage != packageName ||
                    foregroundGeneration.get() != expectedForeground) return@post
                val latestSettings = repository.getGlobalSettings()
                if (!latestSettings.protectionMode.usesNonRoot) return@post
                resumeAfterPreOpenGate(packageName, repository.getRule(packageName),
                    repository.groupForPackage(packageName), latestSettings,
                    SystemClock.elapsedRealtime(), pendingGateToken, response, targetTask, cancelledForWindow)
            }
        }
    }

    private fun resumeAfterPreOpenGate(
        packageName: String, rule: AppRule, group: AppGroup?, settings: GlobalSettings,
        nowElapsed: Long, pendingGateToken: String?, response: Bundle?,
        targetTask: TargetTaskSnapshot? = null, cancelledForWindow: Boolean = false,
    ) {
        val oldSession = sessions[packageName] ?: runtimeStore.loadSession(packageName)
        val action = response?.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).orEmpty()
        val identityMatches = response != null && response.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID) == oldSession?.sessionId &&
            response?.getLong(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION) == rule.version &&
            response.getString(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID).orEmpty() == group?.id.orEmpty() &&
            response.getLong(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION) == (group?.version ?: 0L) &&
            response.getLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION) == settings.protectionModeGeneration
        if (pendingGateToken != null && (response == null ||
                (response.getBoolean(RuleContract.KEY_OK) && action.isEmpty() && identityMatches))) {
            pauseSession(packageName, nowElapsed, preservePreOpenGateSession = !cancelledForWindow)
            if (targetTask.isWindowed()) {
                if (cancelledForWindow && oldSession != null) {
                    clearAbandonedPlan(packageName, oldSession.sessionId, pendingGateToken, "pre_open_windowed_restore")
                }
                fallbackTargetExit(packageName, settings, "pre_open_windowed_unavailable", retry = false)
                return
            }
            preOpenGateTokens[packageName] = pendingGateToken
            val bridge = preOpenGateExitBridges[packageName] ?: createGateExitBridge(
                packageName, pendingGateToken, settings, targetTask).also {
                preOpenGateExitBridges[packageName] = it
            }
            transitionUiState(NonRootUiExecutionState.PLAN_PENDING, packageName, "pre_open_gate_resume")
            val intent = com.liuml.apptimelimiter.PreOpenDecisionActivity.createIntent(service, pendingGateToken, bridge)
            if (runCatching { service.startActivity(intent); true }.getOrDefault(false)) {
                transitionUiState(NonRootUiExecutionState.PLAN_VISIBLE, packageName, "pre_open_gate_restored")
            } else fallbackTargetExit(packageName, settings, "pre_open_gate_resume_failed", retry = false)
            return
        }
        if (pendingGateToken != null) {
            preOpenGateTokens.remove(packageName)
            preOpenGateExitBridges.remove(packageName)
        }
        val completedIdentityValid = response != null && oldSession != null &&
            com.liuml.apptimelimiter.core.ControlGateResultPolicy.accepts(
                com.liuml.apptimelimiter.core.ControlSessionIdentity(packageName, oldSession.sessionId,
                    rule.version, group?.id.orEmpty(), group?.version ?: 0L, settings.protectionModeGeneration),
                com.liuml.apptimelimiter.core.ControlSessionIdentity(response.getString("package").orEmpty(),
                    response.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID).orEmpty(),
                    response.getLong(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION, -1),
                    response.getString(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID).orEmpty(),
                    response.getLong(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION, -1),
                    response.getLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION, -1)),
                action, response.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, -1))
        val gateReturn = if (pendingGateToken != null && response?.getBoolean(RuleContract.KEY_OK) == true &&
            completedIdentityValid) GateReturn(
                sessionId = response.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID).orEmpty(),
                ruleVersion = response.getLong(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION),
                groupId = response.getString(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID).orEmpty(),
                groupVersion = response.getLong(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION),
                modeGeneration = response.getLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION),
                action = action, planMillis = response.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS),
            ) else null
        if (pendingGateToken != null && gateReturn == null) {
            // Expired or changed tickets must acquire fresh authority, never reuse their admission.
            oldSession?.copy(sessionId = UUID.randomUUID().toString(), preOpenGateToken = "", planPromptHandled = false)?.let {
                sessions[packageName] = it
                persistSession(it, "pre_open_gate_invalidated")
            }
            log(packageName, "PRE_OPEN_GATE_INVALIDATED", "reason=expired_or_changed;counted=false")
        }
        val restrictionReentry = runtimeStore.hasActiveRestriction(packageName)
        val previousState = (sessions[packageName] ?: runtimeStore.loadSession(packageName))
            ?.takeIf { it.protectionModeGeneration == settings.protectionModeGeneration }
        if (previousState == null) {
            runtimeStore.clearSession(packageName)
        }
        val resumed = NonRootSessionPolicy.foreground(
            previousState,
            packageName,
            nowElapsed,
            protectionModeGeneration = settings.protectionModeGeneration,
            restIntervalMillis = restIntervalMillis(rule, group),
            preserveExistingSession = (gateReturn?.let {
                it.sessionId == previousState?.sessionId && it.ruleVersion == rule.version &&
                    it.groupVersion == (group?.version ?: 0L)
            } == true) || (BuildConfig.MODERN_XPOSED_ENABLED &&
                previousState != null &&
                packageName in activeParentOverridePackages) || group?.perLaunchEnabled == true,
        )
        if (previousState?.sessionId != resumed.sessionId) {
            planPromptAttempts.remove(packageName)
        }
        val gateSessionValid = gateReturn != null &&
                (gateReturn.sessionId == resumed.sessionId && gateReturn.ruleVersion == rule.version &&
                    gateReturn.groupId == group?.id.orEmpty() &&
                    gateReturn.groupVersion == (group?.version ?: 0L) &&
                    gateReturn.modeGeneration == settings.protectionModeGeneration)
        val gateAdjusted = if (gateSessionValid) when (gateReturn?.action) {
            "CONFIRM" -> NonRootSessionPolicy.withPlan(resumed, gateReturn.planMillis, BuildConfig.DEBUG, authorityConfirmed = true)
            "SKIP" -> NonRootSessionPolicy.skipPlan(resumed)
            "CANCEL" -> resumed.copy(sessionId = UUID.randomUUID().toString(), planPromptHandled = false)
            else -> resumed
        } else resumed
        val finalGateState = gateAdjusted.copy(preOpenGateToken = "")
        if (gateSessionValid && gateReturn?.action in setOf("CONFIRM", "SKIP")) {
            dailyLaunchAdmissions[packageName] = com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.Admission(
                "${finalGateState.sessionId}:$foregroundDetectedAtMillis", rule.version,
                settings.protectionModeGeneration, LocalDate.now())
        }
        sessions[packageName] = finalGateState
        if (group?.perLaunchEnabled == true) {
            val previousGroup = groupPerLaunchSessions[group.id]
                ?: repository.getGroupPerLaunchSession(group.id)
            val currentGroup = syncNonRootGroupSession(
                packageName,
                finalGateState,
                group,
                SharedGroupSessionAction.ENTER,
            )
            if (previousState != null && currentGroup != null &&
                previousGroup.sessionId != currentGroup.sessionId &&
                packageName !in activeParentOverridePackages
            ) {
                val fresh = NonRootSessionPolicy.foreground(
                    null, packageName, nowElapsed,
                    protectionModeGeneration = settings.protectionModeGeneration,
                )
                sessions[packageName] = fresh
                planPromptAttempts.remove(packageName)
                syncNonRootGroupSession(packageName, fresh, group, SharedGroupSessionAction.ENTER)
            }
        }
        persistSession(sessions[packageName] ?: finalGateState, "foreground")
        splitActiveSessionAtDayBoundary(packageName, nowElapsed)
        if (gateReturn != null) {
            transitionUiState(NonRootUiExecutionState.IDLE, packageName, "pre_open_gate_return:${gateReturn.action}")
            if (!gateSessionValid || gateReturn.action == "INVALID") {
                fallbackTargetExit(packageName, settings, "pre_open_gate_cancelled_or_stale", retry = false)
                return
            }
            if (gateReturn.action == "CANCEL") {
                log(packageName, "PRE_OPEN_GATE_CANCELLED", "target_reentered=true;counted=false")
                scheduleEvaluation(packageName, 0L)
                return
            }
            log(packageName, "PRE_OPEN_GATE_${gateReturn.action}",
                "presentation=fullscreen_activity;sessionValid=true")
            scheduleEvaluation(packageName, 0L)
            return
        }
        if (restrictionReentry) {
            log(packageName, "NON_ROOT_RESTRICTION_REENTRY", "revalidating restriction")
        }
        scheduleEvaluation(packageName, 0L)
    }

    private fun handleCompatibilitySignal(
        packageName: String,
        eventType: Int,
        observedAtMillis: Long,
    ) {
        if (destroyed || !interactive || packageName.isBlank()) return
        if (classifyForegroundPackage(packageName).isTransientSurface) return
        if (packageName == foregroundPackage) return
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed < (compatibilityRetryAfterElapsedMillis[packageName] ?: 0L)) {
            if (recordTransientIncident("compat-backoff|$packageName|${nowElapsed / 1_000L}")) {
                log(
                    packageName,
                    "NON_ROOT_SIGNAL_DEBOUNCED",
                    "source=ACCESSIBILITY_CONTENT_COMPAT, reason=reconcile_backoff",
                )
            }
            return
        }
        val signalKey = "${ForegroundSignalSource.ACCESSIBILITY_CONTENT_COMPAT}:$packageName"
        val lastAccepted = lastSignalElapsedMillis[signalKey]
        if (
            ForegroundSignalPolicy.shouldDebounce(
                source = ForegroundSignalSource.ACCESSIBILITY_CONTENT_COMPAT,
                packageName = packageName,
                currentPackageName = foregroundPackage,
                lastAcceptedElapsedMillis = lastAccepted,
                nowElapsedMillis = nowElapsed,
            )
        ) {
            compatibilityCandidate = ForegroundSignalPolicy.updateCompatibilityCandidate(
                previous = compatibilityCandidate,
                packageName = packageName,
                nowElapsedMillis = nowElapsed,
            )
            if (recordTransientIncident("compat-debounce|$packageName|${nowElapsed / 1_000L}")) {
                log(
                    packageName,
                    "NON_ROOT_SIGNAL_DEBOUNCED",
                    "source=ACCESSIBILITY_CONTENT_COMPAT, eventType=$eventType",
                )
            }
            return
        }
        lastSignalElapsedMillis[signalKey] = nowElapsed
        compatibilityCandidate = ForegroundSignalPolicy.updateCompatibilityCandidate(
            previous = compatibilityCandidate,
            packageName = packageName,
            nowElapsedMillis = nowElapsed,
        )
        val captured = compatibilityCandidate ?: return
        if (captured.count >= 2) {
            compatibilityCandidate = null
            compatibilityRetryAfterElapsedMillis.remove(packageName)
            acceptForegroundSignal(
                packageName = packageName,
                eventType = eventType,
                source = ForegroundSignalSource.ACCESSIBILITY_CONTENT_COMPAT,
                observedAtMillis = observedAtMillis,
            )
            return
        }
        handler.postDelayed(
            {
                if (
                    destroyed ||
                    compatibilityCandidate?.packageName != captured.packageName
                ) return@postDelayed
                executor.execute {
                    val usage = deviceUsageRepository.recentForegroundSnapshot()
                    handler.post {
                        val latest = compatibilityCandidate
                        if (
                            destroyed ||
                            latest?.packageName != captured.packageName
                        ) return@post
                        val confirmed = ForegroundSignalPolicy.compatibilityCandidateConfirmed(
                            candidate = latest,
                            usagePackageName = usage?.packageName,
                        )
                        statusRepository.recordUsageReconciliation(
                            matched = usage?.packageName == latest.packageName,
                        )
                        compatibilityCandidate = null
                        if (confirmed) {
                            compatibilityRetryAfterElapsedMillis.remove(latest.packageName)
                            val usageAgrees = usage?.packageName == latest.packageName
                            log(
                                latest.packageName,
                                "NON_ROOT_FOREGROUND_RECONCILED",
                                "source=compatibility, confirmedBy=" +
                                    if (usageAgrees) {
                                        "usage"
                                    } else {
                                        "stable_events, usage=${usage?.packageName.orEmpty()}"
                                    },
                            )
                            acceptForegroundSignal(
                                packageName = latest.packageName,
                                eventType = eventType,
                                source =
                                    ForegroundSignalSource.ACCESSIBILITY_CONTENT_COMPAT,
                                observedAtMillis = usage
                                    ?.takeIf { usageAgrees }
                                    ?.observedAtMillis
                                    ?: observedAtMillis,
                            )
                        } else {
                            val mismatchAtElapsedMillis = SystemClock.elapsedRealtime()
                            val mismatchLogBucket =
                                mismatchAtElapsedMillis /
                                    COMPATIBILITY_MISMATCH_LOG_WINDOW_MILLIS
                            compatibilityRetryAfterElapsedMillis[latest.packageName] =
                                mismatchAtElapsedMillis + COMPATIBILITY_RECONCILE_BACKOFF_MILLIS
                            if (
                                recordTransientIncident(
                                    "compat-mismatch|${latest.packageName}|$mismatchLogBucket",
                                )
                            ) {
                                log(
                                    latest.packageName,
                                    "NON_ROOT_FOREGROUND_MISMATCH",
                                    "candidate=${latest.packageName}, " +
                                        "usage=${usage?.packageName.orEmpty()}",
                                    "WARN",
                                )
                            }
                        }
                    }
                }
            },
            ForegroundSignalPolicy.COMPATIBILITY_CONFIRM_DELAY_MILLIS,
        )
    }

    fun onScreenInteractiveChanged(isInteractive: Boolean) {
        if (interactive == isInteractive) return
        interactive = isInteractive
        if (!isInteractive) foregroundGeneration.incrementAndGet()
        val packageName = foregroundPackage
        if (packageName == null) {
            if (isInteractive) recoverForegroundFromUsageStats()
            return
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!isInteractive) {
            pauseSession(packageName, nowElapsed)
            clearDailyLaunchHold()
            overlay.dismiss()
            transitionUiState(
                NonRootUiExecutionState.IDLE,
                packageName,
                "screen_not_interactive",
            )
            foregroundPackage = null
            foregroundExecutionSnapshot = null
            foregroundDetectedAtMillis = 0L
            generation.incrementAndGet()
        } else {
            // Do not resume the package that was foreground before the screen turned off. The
            // lock screen, launcher or another app may now be on top; a one-shot UsageEvents
            // reconciliation will establish the real foreground package.
            recoverForegroundFromUsageStats()
        }
    }

    fun onTimeEnvironmentChanged() {
        val packageName = foregroundPackage ?: return
        splitActiveSessionAtDayBoundary(packageName, SystemClock.elapsedRealtime())
        scheduleEvaluation(packageName, 0L)
    }

    fun onPomodoroStateChanged() {
        val packageName = foregroundPackage ?: return
        val expectedForeground = foregroundGeneration.get()
        if (destroyed || !interactive ||
            !mayExecuteDisruptiveAction(packageName, "pomodoro_state_changed", expectedForeground)) return
        executor.execute {
            val focus = runCatching { PomodoroRuntimeRepository(appContext).state() }.getOrNull()
            handler.post {
                if (destroyed || !interactive || foregroundPackage != packageName ||
                    foregroundGeneration.get() != expectedForeground ||
                    !mayExecuteDisruptiveAction(packageName, "pomodoro_state_changed", expectedForeground)) return@post
                val settings = repository.getGlobalSettings()
                if (!settings.protectionMode.usesNonRoot ||
                    !hasEffectiveRule(repository.getRule(packageName), repository.groupForPackage(packageName))) return@post
                if (focus != null && PomodoroPolicy.blocksApps(focus, packageName, true)) {
                    generation.incrementAndGet()
                    pauseSession(packageName, SystemClock.elapsedRealtime())
                    overlay.dismiss()
                    showFocusBlock(packageName, focus, settings)
                } else {
                    focus?.let { schedulePomodoroBoundary(packageName, it) }
                    scheduleEvaluation(packageName, 0L)
                }
            }
        }
    }

    fun shouldIgnoreOwnOverlayWindowEvents(): Boolean =
        overlay.shouldIgnoreOwnWindowEvents

    fun onRestrictionPageShown(targetPackage: String, attemptId: String): Boolean {
        if (destroyed || targetPackage.isBlank()) return false
        val nowElapsed = SystemClock.elapsedRealtime()
        val pending = pendingBreakPageAttempt
        if (pending?.attemptId == attemptId && nowElapsed >= pending.requestedAtElapsedMillis + BREAK_PAGE_CONFIRM_TIMEOUT_MILLIS) {
            log(targetPackage, "NON_ROOT_BREAK_PAGE_CONFIRM_LATE", "reason=deadline_elapsed", "WARN")
            return false
        }
        val confirmation = NonRootUiExecutionPolicy.classifyConfirmation(
            pendingAttemptId = pending?.attemptId,
            pendingPackageName = pending?.packageName,
            confirmedAttemptId = attemptId,
            confirmedPackageName = targetPackage,
        )
        if (confirmation != BreakPageConfirmation.MATCHED) {
            log(
                targetPackage,
                "NON_ROOT_BREAK_PAGE_CONFIRM_LATE",
                "stage=break_page_confirmation, confirmation=$confirmation, " +
                    "attempt=${attemptId.take(12)}, pending=${pending?.attemptId?.take(12).orEmpty()}",
                "WARN",
            )
            return false
        }
        pendingBreakPageAttempt = null
        val restrictionPersisted = runtimeStore.markRestrictionActive(targetPackage)
        if (foregroundPackage == targetPackage) {
            pauseSession(targetPackage, nowElapsed)
        }
        overlay.dismiss("restriction_page_foreground")
        transitionUiState(
            NonRootUiExecutionState.BREAK_PAGE_VISIBLE,
            targetPackage,
            "break_page_confirmed:$confirmation",
        )
        visibleRestrictionPackage = targetPackage
        foregroundPackage = appContext.packageName
        foregroundExecutionSnapshot = ForegroundExecutionSnapshot(
            packageName = appContext.packageName,
            kind = ForegroundPackageKind.TIME_STOP_ACTIVITY,
            source = ForegroundSignalSource.ACCESSIBILITY_WINDOW_STATE,
            generation = foregroundGeneration.incrementAndGet(),
            observedAtMillis = System.currentTimeMillis(),
            confirmedByAccessibility = true,
        )
        generation.incrementAndGet()
        log(
            targetPackage,
            "NON_ROOT_BREAK_PAGE_CONFIRMED",
            "attempt=${attemptId.take(12)}, confirmation=$confirmation, " +
                "elapsed=${pending?.let { nowElapsed - it.requestedAtElapsedMillis } ?: -1L}ms, " +
                "restrictionPersisted=$restrictionPersisted",
            if (confirmation == BreakPageConfirmation.MATCHED) "INFO" else "WARN",
        )
        if (!restrictionPersisted) {
            log(
                targetPackage,
                "NON_ROOT_RESTRICTION_STATE_PERSIST_FAILED",
                "stage=break_page_confirmed",
                "ERROR",
            )
        }
        return true
    }

    fun onRestrictionPageClosed(targetPackage: String) {
        if (destroyed || targetPackage.isBlank()) return
        if (visibleRestrictionPackage == targetPackage) visibleRestrictionPackage = null
        if (uiState == NonRootUiExecutionState.BREAK_PAGE_VISIBLE) {
            transitionUiState(
                NonRootUiExecutionState.IDLE,
                targetPackage,
                "break_page_closed",
            )
        }
    }

    fun onServiceInterrupted() {
        foregroundPackage?.let { pauseSession(it, SystemClock.elapsedRealtime()) }
        foregroundPackage = null
        foregroundExecutionSnapshot = null
        clearDailyLaunchHold()
        overlay.dismiss("accessibility_interrupted")
        pendingBreakPageAttempt = null
        visibleRestrictionPackage = null
        transitionUiState(
            NonRootUiExecutionState.IDLE,
            appContext.packageName,
            "accessibility_interrupted",
        )
        generation.incrementAndGet()
        foregroundGeneration.incrementAndGet()
        log(
            appContext.packageName,
            "NON_ROOT_SERVICE_INTERRUPTED",
            "foreground session paused",
            "WARN",
        )
    }

    fun destroy() {
        destroyed = true
        restoreVisiblePlanAfterServiceRestart()
        foregroundPackage?.let { pauseSession(it, SystemClock.elapsedRealtime()) }
        clearDailyLaunchHold()
        dailyLaunchIo.shutdownNow()
        overlay.dismiss("coordinator_destroyed")
        pendingBreakPageAttempt = null
        visibleRestrictionPackage = null
        transitionUiState(
            NonRootUiExecutionState.IDLE,
            appContext.packageName,
            "coordinator_destroyed",
        )
        handler.removeCallbacksAndMessages(null)
        runCatching {
        }
        executor.shutdownNow()
    }

    private fun restoreVisiblePlanAfterServiceRestart() {
        val packageName = foregroundPackage ?: return
        val current = sessions[packageName] ?: runtimeStore.loadSession(packageName) ?: return
        if (current.preOpenGateToken.isNotBlank()) return
        if (
            !NonRootUiRecoveryPolicy.shouldRestorePlanAfterServiceRestart(
                uiState = uiState,
                planPromptHandled = current.planPromptHandled,
                planActive = current.planActive,
            )
        ) return
        val retryable = current.copy(planPromptHandled = false)
        sessions[packageName] = retryable
        persistSession(retryable, "plan_service_restart")
        log(
            packageName,
            "NON_ROOT_OVERLAY_DETACHED",
            "kind=SESSION_PLAN, reason=service_restart, session=${current.sessionId}",
            "WARN",
        )
    }

    private fun restoreInterruptedPlanPrompt(packageName: String, reason: String) {
        val current = sessions[packageName] ?: runtimeStore.loadSession(packageName) ?: return
        if (current.preOpenGateToken.isNotBlank()) return
        if (
            !NonRootUiRecoveryPolicy.shouldRestoreInterruptedPlanPrompt(
                uiState = uiState,
                planPromptHandled = current.planPromptHandled,
                planActive = current.planActive,
            )
        ) return
        val retryable = current.copy(planPromptHandled = false)
        sessions[packageName] = retryable
        persistSession(retryable, "plan_prompt_interrupted")
        planPromptAttempts.remove(packageName)
        log(
            packageName,
            "SESSION_PLAN_PROMPT_INTERRUPTED",
            "engine=accessibility, reason=$reason, session=${current.sessionId.take(40)}",
            "WARN",
        )
    }

    private fun pauseSession(
        packageName: String,
        nowElapsed: Long,
        preserveTimedParentOverride: Boolean = true,
        preservePreOpenGateSession: Boolean = false,
    ) {
        if (!preserveTimedParentOverride && activeParentOverridePackages.remove(packageName)) {
            val sessionId = sessions[packageName]?.sessionId
                ?: runtimeStore.loadSession(packageName)?.sessionId.orEmpty()
            if (sessionId.isNotBlank()) revokeParentOverride(packageName, sessionId)
            log(
                packageName,
                "TEMPORARY_OVERRIDE_REVOKED",
                "reason=non_root_background session=${sessionId.take(40)}",
            )
        }
        val state = sessions[packageName] ?: runtimeStore.loadSession(packageName) ?: return
        if (state.foregroundStartedAtElapsedMillis <= 0L) {
            // The launch hold froze counting. Only a real departure starts the normal round grace.
            if (dailyLaunchHold?.let { it.packageName == packageName && it.sessionId == state.sessionId } == true &&
                state.backgroundedAtElapsedMillis <= 0L) {
                val interval = restIntervalMillis(repository.getRule(packageName), repository.groupForPackage(packageName))
                val departed = state.copy(backgroundedAtElapsedMillis = nowElapsed,
                    graceEndsAtElapsedMillis = nowElapsed + interval)
                sessions[packageName] = departed
                persistSession(departed, "daily_launch_background")
            }
            return
        }
        val paused = NonRootSessionPolicy.background(
            state, nowElapsed,
            restIntervalMillis(repository.getRule(packageName), repository.groupForPackage(packageName)),
        )
        val segmentDayToken = state.foregroundDayToken.ifBlank {
            LocalDate.now().toString()
        }
        val segment = (
            paused.accumulatedForegroundMillis - state.accumulatedForegroundMillis
            ).coerceAtLeast(0L)
        sessions[packageName] = paused
        val group = repository.groupForPackage(packageName)?.takeIf {
            it.enabled && it.perLaunchEnabled && packageName in it.packageNames
        }
        if (group != null) {
            syncNonRootGroupSession(
                packageName,
                state,
                group,
                if (preservePreOpenGateSession) SharedGroupSessionAction.COMMIT
                else SharedGroupSessionAction.LEAVE,
                segment,
            )
        }
        persistSession(paused, "background")
        recordForegroundDuration(packageName, segment, segmentDayToken)
    }


    private fun stopNonRootForSelectedMode(packageName: String) {
        generation.incrementAndGet()
        pauseSession(packageName, SystemClock.elapsedRealtime())
        sessions.remove(packageName)
        clearPersistedSession(packageName, "selected_xposed_mode")
        clearActiveRestriction(packageName, "selected_xposed_mode")
        overlay.dismiss("selected_xposed_mode")
        pendingBreakPageAttempt = null
        visibleRestrictionPackage = null
        transitionUiState(
            NonRootUiExecutionState.IDLE,
            packageName,
            "selected_xposed_mode",
        )
    }

    private fun restIntervalMillis(rule: AppRule, group: AppGroup?): Long {
        val enabledGroup = group?.takeIf { it.enabled }
        val enabled = enabledGroup?.cooldownEnabled ?: rule.cooldownEnabled
        val seconds = enabledGroup?.cooldownSeconds ?: rule.cooldownSeconds
        return SessionRestPolicy.intervalMillis(
            enabled,
            seconds.coerceIn(RuleRepository.MIN_COOLDOWN_SECONDS, RuleRepository.MAX_COOLDOWN_SECONDS) * 1_000L,
        )
    }

    private fun splitActiveSessionAtDayBoundary(
        packageName: String,
        nowElapsed: Long,
    ) {
        val state = sessions[packageName] ?: runtimeStore.loadSession(packageName) ?: return
        val today = LocalDate.now().toString()
        if (
            state.foregroundStartedAtElapsedMillis <= 0L ||
            state.foregroundDayToken.isBlank() ||
            state.foregroundDayToken == today
        ) return
        val nowWallMillis = System.currentTimeMillis()
        val todayStartWallMillis = LocalDate.now()
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val split = NonRootSessionPolicy.splitActiveSegmentAtDayBoundary(
            state = state,
            nowElapsedMillis = nowElapsed,
            elapsedSinceCurrentDayStartMillis =
                (nowWallMillis - todayStartWallMillis).coerceAtLeast(0L),
        )
        val paused = NonRootSessionPolicy.background(state, nowElapsed)
        sessions[packageName] = paused
        persistSession(paused, "day_rollover_pause")
        recordForegroundDuration(
            packageName,
            split.previousDayMillis,
            state.foregroundDayToken,
        )
        recordForegroundDuration(packageName, split.currentDayMillis, today)
        val resumed = NonRootSessionPolicy.foreground(
            state = paused,
            packageName = packageName,
            nowElapsedMillis = nowElapsed,
            dayToken = today,
            protectionModeGeneration = repository.getGlobalSettings()
                .protectionModeGeneration,
        )
        sessions[packageName] = resumed
        persistSession(resumed, "day_rollover_resume")
        log(
            packageName,
            "NON_ROOT_DAY_ROLLOVER",
            "from=${state.foregroundDayToken}, to=$today, " +
                "previousMs=${split.previousDayMillis}, currentMs=${split.currentDayMillis}",
        )
    }

    private fun recordForegroundDuration(
        packageName: String,
        durationMillis: Long,
        dayToken: String,
    ) {
        if (durationMillis <= 0L) return
        val settings = repository.getGlobalSettings()
        val groupDailyEnabled = repository.groupForPackage(packageName)
            ?.let { it.enabled && packageName in it.packageNames && it.dailyEnabled }
            ?: false
        if (
            !UsageReportingPolicy.shouldReportDuration(
                usageStatsEnabled = settings.usageStatsEnabled,
                groupDailyEnabled = groupDailyEnabled,
            )
        ) return
        if (
            !usageRepository.record(
                packageName = packageName,
                durationMillis = durationMillis,
                launchIncrement = 0,
                limitHitIncrement = 0,
                hookVersionCode = 0,
                dayToken = dayToken,
            )
        ) {
            log(
                packageName,
                "NON_ROOT_USAGE_PERSIST_FAILED",
                "day=$dayToken, durationMs=$durationMillis",
                "ERROR",
            )
        }
    }

    private fun showFocusBlock(packageName: String, state: com.liuml.apptimelimiter.core.PomodoroState,
        settings: GlobalSettings) {
        val task = taskBindingSnapshot.takeIf { taskBindingKey.startsWith("$packageName:") }
        val bridge = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.managerBridge(executor,
            stillCurrent = {
                val latest = runCatching { PomodoroRuntimeRepository(appContext).state() }.getOrNull()
                !destroyed && foregroundPackage in setOf(packageName, appContext.packageName) &&
                    repository.getGlobalSettings().protectionModeGeneration == settings.protectionModeGeneration &&
                    latest?.runId == state.runId && latest.generation == state.generation &&
                    PomodoroPolicy.blocksApps(latest, packageName, true)
            },
            close = {
                val removed = when (settings.accessibilityForceStopEnhancement) {
                    com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT ->
                        task?.let { rootExecutor.removeTask(packageName, it.taskId) } == true
                    com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU ->
                        task?.let { shizuku.removeTask(packageName, it.taskId) } == true
                    else -> false
                }
                removed
            })
        val transport = Bundle().apply { putBinder(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.EXTRA, bridge) }
        runCatching { service.startActivity(FocusBlockActivity.createIntent(service, packageName, state)
            .putExtra(FocusBlockActivity.EXTRA_BRIDGE, transport)) }
            .onFailure {
                if (foregroundPackage == packageName) {
                    overlay.showManualExitBlock(packageName, isEnglish(settings))
                    log(packageName, "POMODORO_CONTROL_UNAVAILABLE", "manual_exit_required=true", "WARN")
                }
            }
    }

    /** One phase-boundary callback, guarded by the actual accessibility foreground identity. */
    private fun schedulePomodoroBoundary(packageName: String, state: com.liuml.apptimelimiter.core.PomodoroState) {
        pomodoroBoundary?.let(handler::removeCallbacks)
        pomodoroBoundary = null
        if (!state.active || packageName in state.config.excludedPackages) return
        val expectedForeground = foregroundGeneration.get()
        val callback = Runnable {
            if (destroyed || !interactive || foregroundPackage != packageName ||
                foregroundGeneration.get() != expectedForeground ||
                !repository.getGlobalSettings().protectionMode.usesNonRoot ||
                !hasEffectiveRule(repository.getRule(packageName), repository.groupForPackage(packageName))) return@Runnable
            if (!mayExecuteDisruptiveAction(packageName, "pomodoro_boundary", expectedForeground)) return@Runnable
            val current = runCatching { PomodoroRuntimeRepository(appContext).state() }.getOrNull()
            if (current != null && PomodoroPolicy.blocksApps(current, packageName, true)) {
                generation.incrementAndGet()
                pauseSession(packageName, SystemClock.elapsedRealtime())
                overlay.dismiss()
                showFocusBlock(packageName, current, repository.getGlobalSettings())
            } else if (current != null) schedulePomodoroBoundary(packageName, current)
        }
        pomodoroBoundary = callback
        handler.postDelayed(callback, (state.phaseEndElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
    }

    private fun scheduleEvaluation(
        packageName: String,
        delayMillis: Long,
    ) {
        val capturedGeneration = generation.incrementAndGet()
        handler.postDelayed(
            {
                if (!isCurrent(packageName, capturedGeneration)) return@postDelayed
                evaluateAsync(packageName, capturedGeneration)
            },
            delayMillis.coerceAtLeast(0L),
        )
    }

    private fun evaluateAsync(
        packageName: String,
        capturedGeneration: Long,
    ) {
        val session = sessions[packageName] ?: runtimeStore.loadSession(packageName) ?: return
        val detectedAt = foregroundDetectedAtMillis
        executor.execute {
            val result = evaluateRule(packageName, session, detectedAt)
            val recentForeground = if (needsUiPreflight(result)) {
                deviceUsageRepository.recentForegroundSnapshot()
            } else {
                null
            }
            handler.post {
                if (isCurrent(packageName, capturedGeneration)) {
                    if (
                        recentForeground != null &&
                        ForegroundSignalPolicy.shouldOverrideWithUsageStats(
                            current = lastForegroundSignal,
                            usagePackageName = recentForeground.packageName,
                            usageObservedAtMillis = recentForeground.observedAtMillis,
                        )
                    ) {
                        statusRepository.recordUsageReconciliation(matched = false)
                        log(
                            packageName,
                            "NON_ROOT_FOREGROUND_MISMATCH",
                            "stage=ui_preflight, expected=$packageName, " +
                                "usage=${recentForeground.packageName}, " +
                                "observedAt=${recentForeground.observedAtMillis}",
                            "WARN",
                        )
                        acceptForegroundSignal(
                            packageName = recentForeground.packageName,
                            eventType = 0,
                            source = ForegroundSignalSource.USAGE_STATS_RECONCILE,
                            observedAtMillis = recentForeground.observedAtMillis,
                        )
                        return@post
                    }
                    if (recentForeground?.packageName == packageName) {
                        statusRepository.recordUsageReconciliation(matched = true)
                        log(
                            packageName,
                            "NON_ROOT_FOREGROUND_RECONCILED",
                            "stage=ui_preflight, source=UsageStats",
                        )
                    }
                    applyEvaluation(result)
                }
            }
        }
    }

    private fun needsUiPreflight(result: EvaluationResult): Boolean =
        result.decision.blockingReason != null ||
            (result.rule.enabled && result.rule.dailyLaunchLimitEnabled && result.group == null &&
                !result.rule.preOpenGateEnabled &&
                !hasNonRootDailyLaunchAdmission(result.packageName, result.session.sessionId,
                    result.foregroundDetectedAtMillis, result.rule.version, result.settings.protectionModeGeneration, LocalDate.now())) ||
            (
                (result.group?.preOpenGateEnabled ?: result.rule.preOpenGateEnabled) &&
                    !result.session.planPromptHandled
                )

    private fun evaluateRule(
        packageName: String,
        session: NonRootSessionState,
        detectedAtMillis: Long,
    ): EvaluationResult {
        val settings = repository.getGlobalSettings()
        val rule = repository.getRule(packageName)
        val assignedGroup = repository.groupForPackage(packageName)
        val group = assignedGroup?.takeIf {
            it.enabled && packageName in it.packageNames
        }
        val personal = assignedGroup == null
        val trackedPackages = if (group?.dailyEnabled == true) {
            group.packageNames
        } else {
            setOf(packageName)
        }
        val usageDay = LocalDate.now()
        val usageZone = ZoneId.systemDefault()
        val systemSummaries = runCatching {
            deviceUsageRepository.usageSnapshot(trackedPackages, usageDay, reuseCached = group?.dailyEnabled != true).summaries
        }.getOrDefault(emptyMap())
        val moduleUsed = runCatching { usageRepository.controlUsageForDay(packageName, usageDay).durationMillis }
            .getOrDefault(0L)
        val nowElapsed = SystemClock.elapsedRealtime()
        val sessionUsed = NonRootSessionPolicy.foregroundUsedMillis(session, nowElapsed)
        val activeSegment = (
            sessionUsed - session.accumulatedForegroundMillis
            ).coerceAtLeast(0L)
        val groupSession = group?.takeIf { it.perLaunchEnabled }?.let {
            groupPerLaunchSessions[it.id]
                ?: syncNonRootGroupSession(
                    packageName,
                    session,
                    it,
                    SharedGroupSessionAction.ENTER,
                )
        }
        val groupSessionUsed = safeAdd(groupSession?.usedMillis ?: 0L, activeSegment)
        val appModuleUsed = safeAdd(
            moduleUsed,
            activeSegment,
        )
        val round = if (personal) session.sessionId else groupSession?.sessionId.orEmpty()
        val window = round.takeIf(String::isNotBlank)?.let {
            repository.activeExtensionForRound(
                packageName,
                it,
                com.liuml.apptimelimiter.core.CooldownClock.bootCount(appContext),
                0L,
            )
        }
        val resumingExtension = window?.sameOpening == true && window.deadlineElapsedMillis > nowElapsed
        val sessionExtension = if (window == null) repository.grantedExtensionMillis(packageName, session.sessionId) else 0L
        val appReminderUsed = maxOf(
            systemSummaries[packageName]?.durationMillis ?: 0L,
            appModuleUsed,
        )
        val appDailyUsed = appReminderUsed
        val groupDailyUsage = group?.takeIf { it.dailyEnabled }?.let { activeGroup ->
            val measured = if (settings.usageStatsEnabled) runCatching {
                usageRepository.recordedDurationsForDay(activeGroup.packageNames, usageDay)
            }.getOrDefault(emptyMap()) else emptyMap()
            val module = measured.toMutableMap()
            if (session.foregroundDayToken == usageDay.toString() && activeSegment > 0L) {
                module[packageName] = safeAdd(module[packageName] ?: 0L, activeSegment)
            }
            val sameDay = LocalDate.now() == usageDay && ZoneId.systemDefault() == usageZone
            GroupUsagePolicy.coverage(activeGroup.packageNames,
                systemSummaries.mapValues { it.value.durationMillis }.takeIf { sameDay }.orEmpty(),
                module.takeIf { sameDay }.orEmpty())
        }
        val constraints = buildList {
            if (personal && rule.scheduleEnabled) {
                add(ScheduleConstraint(rule.scheduleMode, rule.scheduleWindows))
            }
            if (group?.scheduleEnabled == true) {
                add(ScheduleConstraint(group.scheduleMode, group.scheduleWindows))
            }
        }
        val scheduleNow = ZonedDateTime.now()
        val scheduleDecision = ScheduleEvaluator.evaluateAll(constraints, scheduleNow)
        val scheduleIncidentToken = if (constraints.isNotEmpty() && !scheduleDecision.allowed) {
            val scheduleMode = group?.scheduleMode ?: rule.scheduleMode
            "schedule:$packageName:" + ScheduleBlockPolicy.token(
                ruleVersion = rule.version,
                groupVersion = group?.version ?: 0L,
                mode = scheduleMode,
                nextTransitionEpochMillis = scheduleDecision.nextTransition
                    ?.toInstant()
                    ?.toEpochMilli(),
            )
        } else {
            ""
        }
        val nowMillis = System.currentTimeMillis()
        runtimeStore.consumeExpiredAppCooldown(packageName, nowMillis)
        group?.let { repository.consumeExpiredGroupCooldown(it.id, nowMillis) }
        val nowElapsedForCooldown = SystemClock.elapsedRealtime()
        val cooldownBootCount = com.liuml.apptimelimiter.core.CooldownClock.bootCount(appContext)
        val appCooldown = if (personal && rule.cooldownEnabled) runtimeStore.getAppCooldown(packageName) else null
        val appCooldownEnd = appCooldown?.let { record ->
            nowMillis + SharedCooldownPolicy.remainingMillisDual(
                record,
                nowMillis,
                nowElapsedForCooldown,
                cooldownBootCount,
            )
        } ?: 0L
        val groupCooldown = group?.takeIf { it.cooldownEnabled }?.let { repository.getGroupCooldownRecord(it.id) }
        val groupCooldownEnd = groupCooldown
            ?.let { record ->
                nowMillis + SharedCooldownPolicy.remainingMillisDual(
                    record,
                    nowMillis,
                    nowElapsedForCooldown,
                    cooldownBootCount,
                )
            }
            ?: 0L
        val effectiveCooldownEnd = maxOf(appCooldownEnd, groupCooldownEnd)
        val effectiveCooldownIncident = when {
            appCooldownEnd > maxOf(nowMillis, groupCooldownEnd) -> appCooldown?.incidentId
            groupCooldownEnd > maxOf(nowMillis, appCooldownEnd) -> groupCooldown?.incidentId
            else -> null
        }.orEmpty()
        val dailyLaunchUsed = if (personal && rule.dailyLaunchLimitEnabled) {
            runCatching {
                com.liuml.apptimelimiter.security.ManagerControlDatabase.get(appContext)
                    .dailyLaunchCount(packageName, LocalDate.now())
            }.getOrDefault(DailyLaunchCountPolicy.UNKNOWN)
        } else DailyLaunchCountPolicy.UNKNOWN
        val alreadyAdmitted = resumingExtension || hasNonRootDailyLaunchAdmission(packageName, session.sessionId, detectedAtMillis,
            rule.version, settings.protectionModeGeneration, LocalDate.now())
        val snapshot = NonRootRuleSnapshot(
            scheduleBlocked = constraints.isNotEmpty() && !scheduleDecision.allowed,
            cooldownRemainingMillis = (effectiveCooldownEnd - nowMillis).coerceAtLeast(0L),
            appDailyEnabled = personal && rule.dailyEnabled,
            appDailyUsedMillis = appDailyUsed,
            appDailyLimitMillis = safeLimitMillis(rule.effectiveDailyLimitSeconds),
            appPerSessionEnabled = personal && rule.perLaunchEnabled,
            appPerSessionLimitMillis = safeLimitMillis(rule.perLaunchLimitSeconds),
            groupDailyEnabled = group?.dailyEnabled == true,
            groupDailyUsedMillis = groupDailyUsage?.lowerBoundMillis ?: 0L,
            groupDailyUsageComplete = groupDailyUsage?.complete ?: true,
            groupDailyLimitMillis = safeLimitMillis(
                group?.dailyLimitSeconds ?: RuleRepository.DEFAULT_GROUP_LIMIT_SECONDS,
            ),
            groupPerSessionEnabled = group?.perLaunchEnabled == true,
            groupPerSessionLimitMillis = safeLimitMillis(
                group?.perLaunchLimitSeconds ?: RuleRepository.DEFAULT_LIMIT_SECONDS,
            ),
            sessionUsedMillis = (sessionUsed - sessionExtension).coerceAtLeast(0L),
            groupSessionUsedMillis = (groupSessionUsed - sessionExtension).coerceAtLeast(0L),
            planActive = session.planActive,
            planRemainingMillis = NonRootSessionPolicy.planRemainingMillis(session, nowElapsed),
            grouped = group != null,
            dailyLaunchLimitReached = !alreadyAdmitted &&
                DailyLaunchCountPolicy.reached(personal && rule.dailyLaunchLimitEnabled, dailyLaunchUsed, rule.dailyLaunchLimit),
            dailyLaunchUsed = dailyLaunchUsed.takeIf { personal && rule.dailyLaunchLimitEnabled &&
                !DailyLaunchCountPolicy.isUnknown(it) },
            dailyLaunchLimit = rule.dailyLaunchLimit.takeIf { personal && rule.dailyLaunchLimitEnabled },
            activeExtensionRemainingMillis = (window?.deadlineElapsedMillis?.minus(nowElapsed) ?: 0L)
                .coerceAtLeast(0L),
        )
        val taskKey = "$packageName:${session.sessionId}:$detectedAtMillis:${settings.accessibilityForceStopEnhancement}"
        if (taskBindingKey != taskKey) {
            taskBindingKey = taskKey
            taskBindingSnapshot = inspectTargetTask(packageName, settings)
        }
        return EvaluationResult(
            packageName = packageName,
            foregroundDetectedAtMillis = detectedAtMillis,
            evaluatedAtElapsedMillis = nowElapsed,
            settings = settings,
            rule = rule,
            group = group,
            session = session,
            // Direct admission resolves the receipt before checking the cap. Already-admitted
            // sessions may display a full counter without applying it again as a restriction.
            decision = NonRootRuleEvaluator.evaluate(snapshot, checkDailyLaunch = rule.preOpenGateEnabled && !alreadyAdmitted),
            resumingExtension = resumingExtension,
            scheduleNextTransitionMillis = scheduleDecision.millisUntilTransition(
                scheduleNow,
            ),
            scheduleTransitionAt = scheduleDecision.nextTransition?.toInstant()?.toEpochMilli(),
            scheduleIncidentToken = scheduleIncidentToken,
            cooldownEndsAtMillis = effectiveCooldownEnd,
            cooldownIncidentId = effectiveCooldownIncident,
            groupPerLaunchSessionId = groupSession?.sessionId.orEmpty(),
            appReminderUsedMillis = appReminderUsed,
            appReminderSource = if ((systemSummaries[packageName]?.durationMillis ?: 0L) > appModuleUsed) "system" else "module",
            appReminderActiveMillis = activeSegment,
            appReminderDay = LocalDate.now(),
            targetTask = taskBindingSnapshot,
        )
    }

    private fun applyEvaluation(result: EvaluationResult) {
        val settings = repository.getGlobalSettings()
        if (!settings.protectionMode.usesNonRoot) {
            stopNonRootForSelectedMode(result.packageName)
            return
        }
        if (
            !NonRootProtectionStatusRepository.isAccessibilityConnected(appContext) ||
            !deviceUsageRepository.hasUsageAccess()
        ) return
        val latestRule = repository.getRule(result.packageName)
        val latestAssignedGroup = repository.groupForPackage(result.packageName)
        val hold = dailyLaunchHold
        if (hold?.packageName == result.packageName) {
            val request = hold.call.request
            if (hold.foreground == foregroundGeneration.get() && hold.sessionId == result.session.sessionId &&
                request.day == LocalDate.now() && request.ruleVersion == latestRule.version &&
                request.modeGeneration == settings.protectionModeGeneration &&
                request.rulesetGeneration == repository.rulesetGeneration() && latestRule.enabled &&
                latestRule.dailyLaunchLimitEnabled && !latestRule.preOpenGateEnabled && latestAssignedGroup == null
            ) {
                if (!overlay.isShowing(hold.packageName, "DAILY_LAUNCH_ADMISSION")) showNonRootLaunchHold(result, hold)
                return
            }
            clearDailyLaunchHold()
            sessions[result.packageName]?.let { current ->
                val resumed = NonRootSessionPolicy.foreground(current, result.packageName, SystemClock.elapsedRealtime(),
                    protectionModeGeneration = current.protectionModeGeneration, preserveExistingSession = true)
                sessions[result.packageName] = resumed
                persistSession(resumed, "daily_launch_context_changed")
            }
            scheduleEvaluation(result.packageName, 0L)
            return
        }
        val latestGroup = latestAssignedGroup?.takeIf {
            it.enabled && result.packageName in it.packageNames
        }
        if (!hasEffectiveRule(latestRule, latestAssignedGroup)) {
            pauseSession(result.packageName, SystemClock.elapsedRealtime())
            sessions.remove(result.packageName)
            clearPersistedSession(result.packageName, "rule_removed")
            clearActiveRestriction(result.packageName, "rule_removed")
            overlay.dismiss()
            return
        }
        if (
            settings != result.settings ||
            latestRule != result.rule ||
            latestGroup != result.group
        ) {
            scheduleEvaluation(result.packageName, 0L)
            return
        }
        ensureLaunchRecorded(
            packageName = result.packageName,
            evaluatedSession = result.session,
            usageStatsEnabled = result.settings.usageStatsEnabled && !result.resumingExtension,
        )
        log(
            result.packageName,
            "NON_ROOT_RULE_EVALUATED",
            "reason=${result.decision.blockingReason}, " +
                "next=${result.decision.nextThresholdMillis}, " +
                "reached=${result.decision.reachedKinds.joinToString(",")}, " +
                "planEnabled=${result.rule.sessionPlanningEnabled}, " +
                "planHandled=${result.session.planPromptHandled}",
        )
        val parentOverride = if (
            result.settings.childLockEnabled
        ) {
            getParentOverride(result.packageName, result.session.sessionId)
        } else {
            ParentOverrideStatus.NONE
        }
        if (parentOverride.pending) {
            scheduleEvaluation(result.packageName, 250L)
            return
        }
        if (parentOverride.pendingExpired) {
            fallbackTargetExit(result.packageName, result.settings, "parent_activation_timeout")
            return
        }
        if (parentOverride.granted) {
            activeParentOverridePackages += result.packageName
            clearActiveRestriction(result.packageName, "parent_override")
            maybeShowOpenUsageTip(result, parentOverride.remainingMillis)
            log(
                result.packageName,
                "TEMPORARY_OVERRIDE_ACTIVATED",
                "engine=accessibility session=${result.session.sessionId.take(40)} " +
                    "remainingMs=${parentOverride.remainingMillis}",
            )
            scheduleEvaluation(result.packageName, parentOverride.remainingMillis.coerceAtLeast(1L))
            return
        } else if (activeParentOverridePackages.remove(result.packageName)) {
            log(
                result.packageName,
                "TEMPORARY_OVERRIDE_EXPIRED",
                "engine=accessibility session=${result.session.sessionId.take(40)}",
            )
        }
        when (result.decision.blockingReason) {
            null -> {
                if (result.rule.enabled && result.rule.dailyLaunchLimitEnabled && result.group == null &&
                    !result.rule.preOpenGateEnabled && !result.resumingExtension &&
                    !hasNonRootDailyLaunchAdmission(result.packageName, result.session.sessionId,
                        result.foregroundDetectedAtMillis, result.rule.version, result.settings.protectionModeGeneration, LocalDate.now())
                ) {
                    ensureNonRootDailyLaunch(result)
                    return
                }
                clearActiveRestriction(result.packageName, "restriction_released")
                if (
                    (result.group?.preOpenGateEnabled ?: result.rule.preOpenGateEnabled) &&
                    !result.session.planPromptHandled && !result.resumingExtension &&
                    !uiState.isRestrictionUi &&
                    !runtimeStore.hasActiveRestriction(result.packageName)
                ) {
                    val promptDelay = ProtectionEnginePolicy.planPromptDelayMillis(
                        foregroundDetectedAtMillis = result.foregroundDetectedAtMillis,
                        nowMillis = System.currentTimeMillis(),
                    )
                    if (promptDelay > 0L) {
                        scheduleEvaluation(result.packageName, promptDelay)
                        return
                    }
                    showPlanPrompt(result)
                    return
                }
                if (!maybeShowUsageMilestoneReminder(result) &&
                    !maybeShowReductionReminder(result)) maybeShowOpenUsageTip(result)
                if (replanEditor?.packageName == result.packageName && overlay.isShowing(result.packageName, "SESSION_PLAN")) {
                    result.scheduleNextTransitionMillis?.let { scheduleEvaluation(result.packageName, it.coerceAtLeast(1L)) }
                } else scheduleNext(result)
            }

            else -> enforce(result)
        }
    }

    private fun ensureLaunchRecorded(
        packageName: String,
        evaluatedSession: NonRootSessionState,
        usageStatsEnabled: Boolean,
    ) {
        val current = sessions[packageName] ?: evaluatedSession
        if (current.launchRecorded) return
        val recorded = current.copy(launchRecorded = true)
        sessions[packageName] = recorded
        persistSession(recorded, "launch_recorded")
        if (usageStatsEnabled) {
            if (
                !usageRepository.record(
                    packageName = packageName,
                    durationMillis = 0L,
                    launchIncrement = 1,
                    limitHitIncrement = 0,
                    hookVersionCode = 0,
                    dayToken = LocalDate.now().toString(),
                )
            ) {
                log(
                    packageName,
                    "NON_ROOT_USAGE_PERSIST_FAILED",
                    "kind=launch",
                    "ERROR",
                )
            }
        }
    }

    private fun ensureNonRootDailyLaunch(result: EvaluationResult) {
        val pkg = result.packageName
        val foreground = foregroundGeneration.get()
        val day = LocalDate.now()
        val sessionId = result.session.sessionId
        val ruleset = repository.rulesetGeneration()
        val requestId = "nr:$dailyLaunchProcessId:$sessionId:${day.toEpochDay().toString(36)}:" +
            "${result.rule.version.toString(36)}:${result.settings.protectionModeGeneration.toString(36)}:${ruleset.toString(36)}"
        val request = DailyLaunchAdmission.Request(requestId, day, result.rule.version,
            result.settings.protectionModeGeneration, ruleset)
        val call = DailyLaunchAdmissionCall(appContext.contentResolver, handler, dailyLaunchIo, pkg, request, nonRoot = true)
        val hold = DailyLaunchHold(pkg, sessionId, foreground, call)
        dailyLaunchHold = hold
        // Admission has not started. Do not count the pending interval or create a rest/cooldown.
        val session = sessions[pkg] ?: result.session
        val paused = session.copy(foregroundStartedAtElapsedMillis = 0L, foregroundDayToken = "")
        sessions[pkg] = paused
        persistSession(paused, "daily_launch_pending")
        showNonRootLaunchHold(result, hold)
        fun sameTarget(): Boolean = !destroyed && interactive && foregroundPackage == pkg &&
            foregroundGeneration.get() == foreground && sessions[pkg]?.sessionId == sessionId
        fun stillCurrent(): Boolean {
            if (!sameTarget() || LocalDate.now() != day) return false
            val settings = repository.getGlobalSettings()
            return settings.protectionMode.usesNonRoot && settings.protectionModeGeneration == request.modeGeneration &&
                repository.rulesetGeneration() == request.rulesetGeneration && repository.getRule(pkg).let { it.enabled && it.dailyLaunchLimitEnabled &&
                    !it.preOpenGateEnabled && it.version == request.ruleVersion } &&
                repository.groupForPackage(pkg) == null
        }
        fun resumeAndEvaluate() {
            val current = sessions[pkg] ?: return
            val resumed = NonRootSessionPolicy.foreground(current, pkg, SystemClock.elapsedRealtime(),
                protectionModeGeneration = current.protectionModeGeneration, preserveExistingSession = true)
            sessions[pkg] = resumed
            persistSession(resumed, "daily_launch_admission_complete")
            scheduleEvaluation(pkg, 0L)
        }
        call.start(::stillCurrent) { decision ->
            if (dailyLaunchHold !== hold) return@start
            if (!sameTarget()) {
                clearDailyLaunchHold()
                return@start
            }
            when (decision) {
                is DailyLaunchAdmission.Decision.Admitted -> {
                    clearDailyLaunchHold()
                    dailyLaunchAdmissions[pkg] = com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.Admission(
                        "direct:$sessionId", request.ruleVersion, request.modeGeneration, request.day)
                    log(pkg, "DAILY_LAUNCH_ACCEPTED", "duplicate=${decision.duplicate}")
                    resumeAndEvaluate()
                }
                is DailyLaunchAdmission.Decision.Exhausted -> {
                    clearDailyLaunchHold()
                    val snapshot = result.decision.restrictionSnapshot.copy(
                        dailyLaunchLimitReached = true, dailyLaunchUsed = decision.used, dailyLaunchLimit = decision.limit)
                    log(pkg, "DAILY_LAUNCH_REJECTED", "used=${decision.used}/${decision.limit};reason=daily_launch_limit", "WARN")
                    enforce(result.copy(decision = result.decision.copy(
                        blockingReason = NonRootBlockReason.DAILY_LAUNCH_LIMIT,
                        reachedKinds = result.decision.reachedKinds + QuotaKind.APP_DAILY_LAUNCH,
                        nextThresholdMillis = null, sessionPlanAllowed = false, restrictionSnapshot = snapshot,
                    )))
                }
                is DailyLaunchAdmission.Decision.Invalidated -> {
                    log(pkg, "DAILY_LAUNCH_INVALIDATED", "reason=${decision.reason}", "WARN")
                    if (!stillCurrent()) {
                        clearDailyLaunchHold()
                        resumeAndEvaluate()
                    } else {
                        endUnconfirmedNonRootLaunch(result, hold, DailyLaunchAdmission.TemporaryCause.UNCONFIRMED)
                    }
                }
                is DailyLaunchAdmission.Decision.Temporary -> {
                    endUnconfirmedNonRootLaunch(result, hold, decision.cause)
                }
                is DailyLaunchAdmission.Decision.Retry -> error("Retry must stay in the admission call")
            }
        }
    }

    private fun hasNonRootDailyLaunchAdmission(
        pkg: String, sessionId: String, detectedAt: Long, ruleVersion: Long, modeGeneration: Long, day: LocalDate,
    ): Boolean {
        val admission = dailyLaunchAdmissions[pkg]
        val entry = if (admission?.entryId == "direct:$sessionId") "direct:$sessionId" else "$sessionId:$detectedAt"
        return com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.isCurrentAdmission(
            admission, entry, ruleVersion, modeGeneration, day)
    }

    private fun endUnconfirmedNonRootLaunch(
        result: EvaluationResult, hold: DailyLaunchHold, cause: DailyLaunchAdmission.TemporaryCause,
    ) {
        val pkg = result.packageName
        val english = isEnglish(result.settings)
        val reserved = cause == DailyLaunchAdmission.TemporaryCause.RESERVATIONS_FULL
        val message = if (english) {
            if (reserved) DailyLaunchAdmission.RESERVED_EN else DailyLaunchAdmission.UNAVAILABLE_EN
        } else {
            if (reserved) DailyLaunchAdmission.RESERVED_ZH else DailyLaunchAdmission.UNAVAILABLE_ZH
        }
        log(pkg, "DAILY_LAUNCH_TEMPORARY", "cause=$cause", "WARN")
        hold.terminalMessage = message
        if (!showNonRootLaunchHold(result, hold)) Toast.makeText(service, message, Toast.LENGTH_LONG).show()
        val task = result.targetTask ?: return
        if (!mayExecuteDisruptiveAction(pkg, "daily_launch_temporary", hold.foreground)) return
        // Keep the hold if a verified task cannot be closed. Never use global Back/Home here.
        executor.execute {
            val latest = repository.getGlobalSettings()
            if (destroyed || !NonRootActionGuard.mayExecuteDisruptiveAction(pkg, foregroundExecutionSnapshot, hold.foreground) ||
                foregroundGeneration.get() != hold.foreground || latest.protectionModeGeneration != hold.call.request.modeGeneration ||
                repository.rulesetGeneration() != hold.call.request.rulesetGeneration ||
                repository.getRule(pkg).version != hold.call.request.ruleVersion || LocalDate.now() != hold.call.request.day
            ) return@execute
            val closed = when (latest.accessibilityForceStopEnhancement) {
                com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT -> rootExecutor.removeTask(pkg, task.taskId)
                com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU -> shizuku.removeTask(pkg, task.taskId)
                else -> false
            }
            if (closed) handler.post {
                if (dailyLaunchHold === hold) {
                    Toast.makeText(service, message, Toast.LENGTH_LONG).show()
                    recoverForegroundFromUsageStats()
                }
            }
        }
    }

    private fun showNonRootLaunchHold(result: EvaluationResult, hold: DailyLaunchHold): Boolean {
        if (!NonRootActionGuard.mayExecuteDisruptiveAction(hold.packageName, foregroundExecutionSnapshot, hold.foreground))
            return false
        val bounds = result.targetTask?.takeIf {
            it.windowMode == com.liuml.apptimelimiter.core.TargetWindowMode.WINDOWED
        }?.bounds
        return overlay.showDailyLaunchAdmission(hold.packageName, isEnglish(result.settings), hold.terminalMessage, bounds)
    }

    private fun clearDailyLaunchHold() {
        val hold = dailyLaunchHold ?: return
        hold.call.cancel()
        dailyLaunchHold = null
        if (overlay.isShowing(hold.packageName, "DAILY_LAUNCH_ADMISSION")) overlay.dismiss("daily_launch_admission")
    }

    private fun inspectTargetTask(packageName: String, settings: GlobalSettings): TargetTaskSnapshot? =
        when (settings.accessibilityForceStopEnhancement) {
            com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT -> rootExecutor.inspectTask(packageName)
            com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU -> shizuku.inspectTask(packageName)
            else -> null
        }

    private fun TargetTaskSnapshot?.isWindowed(): Boolean =
        this?.windowMode == com.liuml.apptimelimiter.core.TargetWindowMode.WINDOWED

    private fun showPlanPrompt(result: EvaluationResult) {
        val packageName = result.packageName
        if (!mayExecuteDisruptiveAction(packageName, "show_plan_prompt")) return
        if (
            uiState == NonRootUiExecutionState.PLAN_PENDING ||
            uiState == NonRootUiExecutionState.PLAN_VISIBLE
        ) {
            log(
                packageName,
                "NON_ROOT_DUPLICATE_UI_SUPPRESSED",
                "kind=plan state=$uiState",
            )
            return
        }
        if (
            uiState.isRestrictionUi ||
            pendingBreakPageAttempt != null ||
            runtimeStore.hasActiveRestriction(packageName)
        ) {
            log(
                packageName,
                "SESSION_PLAN_SUPPRESSED_BLOCKED",
                "uiState=$uiState, pendingBreak=${pendingBreakPageAttempt != null}",
            )
            scheduleEvaluation(packageName, 0L)
            return
        }
        val attempts = (planPromptAttempts[packageName] ?: 0) + 1
        planPromptAttempts[packageName] = attempts
        transitionUiState(NonRootUiExecutionState.PLAN_PENDING, packageName, "pre_open_ticket_issuing")
        val expected = foregroundGeneration.get()
        executor.execute { issuePlanPrompt(result, expected) }
    }

    private fun issuePlanPrompt(result: EvaluationResult, expected: Long) {
        val packageName = result.packageName
        if (foregroundGeneration.get() != expected) return
        val beforeIssue = inspectTargetTask(packageName, result.settings) ?: result.targetTask
        if (beforeIssue.isWindowed()) {
            handler.post { if (planRequestCurrent(result, expected)) rejectWindowedPlan(result) }
            return
        }
        if (foregroundGeneration.get() != expected) return
        val gateConfig = result.group?.let {
            com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy.Config(
                sessionPlanningEnabled = it.sessionPlanningEnabled,
                preOpenWaitEnabled = it.preOpenWaitEnabled,
                preOpenWaitSeconds = it.preOpenWaitSeconds,
                escalationEnabled = it.preOpenWaitEscalationEnabled,
                stepSeconds = it.preOpenWaitStepSeconds,
                maxWaitSeconds = it.preOpenWaitMaxSeconds,
                allowSkip = it.preOpenSkipAllowed,
            )
        } ?: com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy.Config(
            sessionPlanningEnabled = result.rule.sessionPlanningEnabled,
            preOpenWaitEnabled = result.rule.preOpenWaitEnabled,
            preOpenWaitSeconds = result.rule.preOpenWaitSeconds,
            escalationEnabled = result.rule.preOpenWaitEscalationEnabled,
            stepSeconds = result.rule.preOpenWaitStepSeconds,
            maxWaitSeconds = result.rule.preOpenWaitMaxSeconds,
            allowSkip = result.rule.preOpenSkipAllowed,
        )
        val waitSeconds = com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy.waitSeconds(
            gateConfig,
            com.liuml.apptimelimiter.security.ManagerControlDatabase.get(appContext)
                .completedPreOpenGateCount(packageName, LocalDate.now()),
        )
        val ticket = java.util.UUID.randomUUID().toString()
        val ticketExtras = Bundle().apply {
            putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, ticket)
            putInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 2)
            putString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID, result.session.sessionId)
            putString(RuleContract.KEY_PRE_OPEN_EXTENSION_ROUND, if (result.group?.perLaunchEnabled == true) {
                extensionRound(result)
            } else result.session.sessionId)
            putLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS, waitSeconds)
            putLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS,
                result.decision.nextThresholdMillis ?: -1L)
            putBoolean(RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT, true)
        }
        val ticketResult = runCatching {
            appContext.contentResolver.call(RuleContract.CONTENT_URI,
                RuleContract.METHOD_CREATE_PRE_OPEN_GATE, packageName, ticketExtras)
        }.getOrNull()
        val mayHaveIssued = ticketResult == null || ticketResult.getBoolean(RuleContract.KEY_OK)
        val afterIssue = if (mayHaveIssued && foregroundGeneration.get() == expected)
            inspectTargetTask(packageName, result.settings) ?: beforeIssue else beforeIssue
        val rejectedWindow = mayHaveIssued && afterIssue.isWindowed()
        if (rejectedWindow) cancelUnshownPlan(packageName, ticket)
        handler.post {
            if (!planRequestCurrent(result, expected)) {
                if (mayHaveIssued && !rejectedWindow) executor.execute { cancelUnshownPlan(packageName, ticket) }
                return@post
            }
            if (rejectedWindow) {
                rejectWindowedPlan(result, ticket)
                return@post
            }
            handleIssuedPlanPrompt(result.copy(targetTask = afterIssue), ticket, ticketResult, waitSeconds)
        }
    }

    private fun planRequestCurrent(result: EvaluationResult, expected: Long): Boolean =
        !destroyed && foregroundPackage == result.packageName && foregroundGeneration.get() == expected &&
            sessions[result.packageName]?.sessionId == result.session.sessionId &&
            repository.getGlobalSettings().protectionModeGeneration == result.settings.protectionModeGeneration

    private fun rejectWindowedPlan(result: EvaluationResult, issuedToken: String? = null) {
        pauseSession(result.packageName, SystemClock.elapsedRealtime())
        if (issuedToken != null) {
            clearAbandonedPlan(result.packageName, result.session.sessionId, issuedToken, "pre_open_windowed_race")
        }
        transitionUiState(NonRootUiExecutionState.IDLE, result.packageName, "pre_open_windowed_unavailable")
        fallbackTargetExit(result.packageName, result.settings, "pre_open_windowed_unavailable", retry = false)
    }

    private fun clearAbandonedPlan(packageName: String, sessionId: String, token: String, reason: String) {
        val state = sessions[packageName] ?: runtimeStore.loadSession(packageName) ?: return
        if (state.sessionId != sessionId || (state.preOpenGateToken.isNotBlank() && state.preOpenGateToken != token)) return
        if (preOpenGateTokens[packageName]?.let { it != token } == true) return
        preOpenGateTokens.remove(packageName)
        preOpenGateExitBridges.remove(packageName)
        val retryable = state.copy(planPromptHandled = false, preOpenGateToken = "")
        sessions[packageName] = retryable
        persistSession(retryable, reason)
    }

    private fun cancelUnshownPlan(packageName: String, token: String): Boolean = runCatching {
        // These are manager-owned openings. Owner zero will never revoke a page that claimed the ticket.
        com.liuml.apptimelimiter.security.ManagerControlDatabase.get(appContext)
            .cancelPreOpenGate(token, packageName, SystemClock.elapsedRealtime(), expectedOwnerGeneration = 0L)
    }.onFailure {
        log(packageName, "PRE_OPEN_UNSHOWN_CANCEL_FAILED", "exception=${it.javaClass.simpleName}", "WARN")
    }.getOrDefault(false)

    private fun handleIssuedPlanPrompt(result: EvaluationResult, ticket: String, ticketResult: Bundle?, waitSeconds: Long) {
        val packageName = result.packageName
        if (ticketResult?.getBoolean(RuleContract.KEY_OK) != true) {
            val rawUsed = ticketResult?.getInt(RuleContract.KEY_DAILY_LAUNCH_USED, -1) ?: -1
            val used = if (rawUsed >= 0) rawUsed else 0
            val limit = ticketResult?.getInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, 0) ?: 0
            if (rawUsed < 0) {
                // Unknown is not a rejection: the launch gate simply abstains here, while every
                // other reason this ticket failed still applies below.
                logDailyLaunchUnknown(packageName, "source=pre_open_ticket")
            }
            if (rawUsed >= 0 && result.rule.dailyLaunchLimitEnabled && result.group == null &&
                limit in 1..50 && used >= limit
            ) {
                val blockedSnapshot = result.decision.restrictionSnapshot.copy(
                    dailyLaunchLimitReached = true,
                    dailyLaunchUsed = used,
                    dailyLaunchLimit = limit,
                )
                log(packageName, "DAILY_LAUNCH_REJECTED", "used=$used/$limit;source=pre_open_ticket", "WARN")
                enforce(result.copy(decision = result.decision.copy(
                    blockingReason = NonRootBlockReason.DAILY_LAUNCH_LIMIT,
                    reachedKinds = result.decision.reachedKinds + QuotaKind.APP_DAILY_LAUNCH,
                    nextThresholdMillis = null,
                    sessionPlanAllowed = false,
                    restrictionSnapshot = blockedSnapshot,
                )))
                return
            }
            transitionUiState(NonRootUiExecutionState.IDLE, packageName, "pre_open_ticket_failed")
            log(packageName, "PRE_OPEN_GATE_ISSUE_FAILED", "provider rejected gate ticket", "ERROR")
            fallbackTargetExit(packageName, result.settings, "pre_open_gate_ticket_failed", retry = false)
            return
        }
        val bridge = createGateExitBridge(packageName, ticket, result.settings, result.targetTask)
        preOpenGateExitBridges[packageName] = bridge
        pauseSession(packageName, SystemClock.elapsedRealtime(), preservePreOpenGateSession = true)
        val gateIntent = com.liuml.apptimelimiter.PreOpenDecisionActivity.createIntent(
            service, ticket, bridge,
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val handled = (sessions[packageName] ?: result.session).copy(
            planPromptHandled = true,
            preOpenGateToken = ticket,
        )
        sessions[packageName] = handled
        persistSession(handled, "pre_open_gate_pending")
        preOpenGateTokens[packageName] = ticket
        transitionUiState(NonRootUiExecutionState.PLAN_PENDING, packageName, "pre_open_activity_launch")
        if (runCatching { service.startActivity(gateIntent); true }.getOrDefault(false)) {
            transitionUiState(NonRootUiExecutionState.PLAN_VISIBLE, packageName, "pre_open_activity_started")
            log(packageName, "PRE_OPEN_GATE_ACTIVITY_STARTED", "engine=accessibility;presentation=fullscreen_activity;waitSeconds=$waitSeconds")
            return
        }
        clearAbandonedPlan(packageName, handled.sessionId, ticket, "pre_open_gate_start_failed")
        executor.execute { cancelUnshownPlan(packageName, ticket) }
        transitionUiState(NonRootUiExecutionState.IDLE, packageName, "pre_open_activity_start_failed")
        fallbackTargetExit(packageName, result.settings, "pre_open_activity_start_failed", retry = false)
        return
    }

    private fun reportControlSurface(packageName: String, visible: Boolean) {
        val allow = !destroyed && interactive && foregroundPackage == packageName &&
            repository.getGlobalSettings().protectionMode.usesNonRoot
        if (executor.isShutdown) return
        executor.execute {
            runCatching {
                com.liuml.apptimelimiter.statistics.ControlUsageLedger(appContext).report(
                    packageName, overlayUsageSession, visible && allow, SystemClock.elapsedRealtime(),
                    System.currentTimeMillis(), Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1))
            }.onFailure { log(packageName, "CONTROL_SURFACE_USAGE_FAILED", "exception=${it.javaClass.simpleName}", "WARN") }
        }
    }

    private fun createGateExitBridge(packageName: String, ticket: String,
        settings: GlobalSettings, task: TargetTaskSnapshot?): Bundle {
        val binder = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.managerBridge(
            executor,
            stillCurrent = { !destroyed && preOpenGateTokens[packageName] == ticket &&
                foregroundPackage in setOf(packageName, appContext.packageName) &&
                repository.getGlobalSettings().protectionModeGeneration == settings.protectionModeGeneration },
            close = {
                val enhancedClose = when (settings.accessibilityForceStopEnhancement) {
                    com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT ->
                        task?.let { rootExecutor.removeTask(packageName, it.taskId) } == true
                    com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU ->
                        task?.let { shizuku.removeTask(packageName, it.taskId) } == true
                    else -> false
                }
                enhancedClose
            },
        )
        return Bundle().apply {
            putBinder(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.EXTRA, binder)
            task?.let {
                putString(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.MODE, it.windowMode.name)
                putInt(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.TASK_ID, it.taskId)
            }
        }
    }

    private fun handleUnexpectedPlanDetach(
        packageName: String,
        sessionId: String,
    ) {
        val current = sessions[packageName] ?: runtimeStore.loadSession(packageName) ?: return
        val attempts = planPromptAttempts[packageName] ?: 1
        val persistentRestrictionActive = runtimeStore.hasActiveRestriction(packageName)
        if (
            uiState == NonRootUiExecutionState.PLAN_PENDING ||
            uiState == NonRootUiExecutionState.PLAN_VISIBLE
        ) {
            transitionUiState(
                NonRootUiExecutionState.IDLE,
                packageName,
                "plan_unexpected_detach:$attempts",
            )
        }
        if (
            destroyed ||
            !NonRootUiRecoveryPolicy.shouldRetryPlanDetach(
                attemptsCompleted = attempts,
                maxAttempts = MAX_PLAN_PROMPT_ATTEMPTS,
                sameForegroundPackage = foregroundPackage == packageName,
                sameSession = current.sessionId == sessionId,
                restrictionUiActive = uiState.isRestrictionUi,
                persistentRestrictionActive = persistentRestrictionActive,
            )
        ) {
            if (
                attempts >= MAX_PLAN_PROMPT_ATTEMPTS &&
                foregroundPackage == packageName &&
                current.sessionId == sessionId &&
                !uiState.isRestrictionUi &&
                !persistentRestrictionActive
            ) {
                transitionUiState(
                    NonRootUiExecutionState.IDLE,
                    packageName,
                    "plan_unexpected_detach:$attempts",
                )
                log(
                    packageName,
                    "SESSION_PLAN_PROMPT_FAILED",
                    "reason=unexpected_detach, attempts=$attempts",
                    "ERROR",
                )
                fallbackTargetExit(
                    packageName = packageName,
                    settings = repository.getGlobalSettings(),
                    stage = "session_plan_detached",
                )
            }
            return
        }
        log(
            packageName,
            "NON_ROOT_OVERLAY_DETACHED",
            "kind=SESSION_PLAN, attempt=$attempts, session=$sessionId",
            "WARN",
        )
        val retryable = current.copy(planPromptHandled = false)
        sessions[packageName] = retryable
        persistSession(retryable, "plan_detached")
        scheduleEvaluation(packageName, planRetryDelayMillis(attempts))
    }

    private fun planRetryDelayMillis(attemptsCompleted: Int): Long =
        NonRootUiRecoveryPolicy.retryDelayMillis(
            attemptsCompleted = attemptsCompleted,
            firstDelayMillis = FIRST_PLAN_REATTACH_MILLIS,
            secondDelayMillis = SECOND_PLAN_REATTACH_MILLIS,
        )


    private fun scheduleNext(result: EvaluationResult) {
        val packageName = result.packageName
        val threshold = result.decision.nextThresholdMillis
        val scheduleTransition = result.scheduleNextTransitionMillis
        val reminderDelay = result.settings.usageMilestoneReminderEnabled
            .takeIf {
                it && (result.rule.enabled || result.group?.enabled == true) &&
                    interactive && uiState == NonRootUiExecutionState.IDLE
            }
            ?.let { UsageMilestonePolicy.nextDelayMillis(result.appReminderUsedMillis) }
        val midnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - System.currentTimeMillis()
        val usageRecheck = 15_000L.takeIf { result.decision.restrictionSnapshot.groupDailyUsagePending }
        val next = listOfNotNull(threshold, scheduleTransition, reminderDelay, usageRecheck, midnight.coerceAtLeast(1))
            .filter { it > 0L }
            .minOrNull()
            ?: return
        scheduleEvaluation(packageName, next + THRESHOLD_SLOP_MILLIS)
        scheduleLimitTip(result)
    }

    private fun scheduleLimitTip(result: EvaluationResult) {
        limitTipCallback?.let(handler::removeCallbacks)
        limitTipCallback = null
        if (!result.settings.exitWarningEnabled || uiState != NonRootUiExecutionState.IDLE ||
            result.session.foregroundStartedAtElapsedMillis <= 0L || !interactive
        ) return
        val policy = com.liuml.apptimelimiter.core.LimitTipPolicy
        val boundary = policy.earliest(result.decision.restrictionSnapshot, result.scheduleNextTransitionMillis) ?: return
        val day = LocalDate.now()
        val generationAtSchedule = generation.get()
        val session = result.session
        val deadline = safeAdd(result.evaluatedAtElapsedMillis, boundary.remainingMillis)
        if (day != limitTipsDay) {
            limitTipsDay = day
            shownLimitTips.clear()
        }
        val identity = when (boundary.reason) {
            com.liuml.apptimelimiter.core.RestrictionReason.SCHEDULE -> result.scheduleTransitionAt
            com.liuml.apptimelimiter.core.RestrictionReason.SESSION_PLAN -> "${session.sessionId}:$limitTipPlanGeneration"
            com.liuml.apptimelimiter.core.RestrictionReason.APP_PER_LAUNCH,
            com.liuml.apptimelimiter.core.RestrictionReason.GROUP_PER_LAUNCH -> extensionRound(result)
            else -> day
        }
        val key = "${result.packageName}:${result.rule.version}:${result.group?.version}:${boundary.reason}:$identity"
        if (key in shownLimitTips) return
        limitTipCallback = Runnable {
            limitTipCallback = null
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining !in policy.MIN_REMAINING_MILLIS..policy.LEAD_MILLIS ||
                day != LocalDate.now() || !isCurrent(result.packageName, generationAtSchedule) ||
                sessions[result.packageName] != session || uiState != NonRootUiExecutionState.IDLE ||
                runtimeStore.hasActiveRestriction(result.packageName) || !isEvaluationRuleCurrent(result) ||
                !repository.getGlobalSettings().exitWarningEnabled
            ) return@Runnable
            if (overlay.showUsageTip(result.packageName, boundary.copy(remainingMillis = remaining).text(isEnglish(result.settings)),
                    isEnglish(result.settings), limitTip = true)) {
                if (shownLimitTips.size >= 128) shownLimitTips.remove(shownLimitTips.first())
                shownLimitTips.add(key)
                log(result.packageName, "LIMIT_TIP_SHOWN", "reason=${boundary.reason}; remainingMs=$remaining")
                if (result.settings.exitWarningVibrationEnabled) {
                    runCatching {
                        @Suppress("DEPRECATION")
                        appContext.getSystemService(android.os.Vibrator::class.java)?.vibrate(200L)
                    }
                }
            }
        }.also { handler.postDelayed(it, (deadline - SystemClock.elapsedRealtime() - policy.LEAD_MILLIS).coerceAtLeast(0L)) }
    }

    private fun showQuotaExpiryWarning(result: EvaluationResult, expectedGeneration: Long, quotaDeadline: Long) {
        val pkg = result.packageName
        val current = sessions[pkg] ?: return
        if (!isCurrent(pkg, expectedGeneration) || uiState != NonRootUiExecutionState.IDLE || overlay.isShowing ||
            current.sessionId != result.session.sessionId || !repository.getGlobalSettings().exitWarningEnabled ||
            !mayExecuteDisruptiveAction(pkg, "quota_warning") || SystemClock.elapsedRealtime() >= quotaDeadline
        ) return
        val english = isEnglish(result.settings)
        val title = if (result.settings.accessibilityForceStopEnhancement == com.liuml.apptimelimiter.data.ForceStopEnhancement.NONE) {
            if (english) "Usage will pause soon" else "即将暂停使用"
        } else if (english) "Usage will be restricted soon" else "即将限制使用"
        val round = extensionRound(result)
        val scope = result.group?.id ?: pkg
        val snapshot = result.decision.restrictionSnapshot
        val single = snapshot.appPerLaunchRemainingMillis ?: snapshot.groupPerLaunchRemainingMillis
        val daily = snapshot.appDailyRemainingMillis ?: snapshot.groupDailyRemainingMillis
        val mayOffer = !current.planActive && single != null && (daily == null || daily > single) &&
            single == result.decision.nextThresholdMillis &&
            round.isNotBlank() && result.settings.extensionSeconds >= 60L && repository.ordinaryExtensionAllowed(pkg) &&
            !runtimeStore.wasExtensionWarningOffered(scope, round) &&
            runCatching { repository.previewExtension(pkg, round)?.allowed == true }.getOrDefault(false)
        var offered = false
        val shown = overlay.showExpiryWarning(pkg, english, onReplan = if (mayOffer) {
            {
                val clicked = SystemClock.elapsedRealtime()
                if (offered && clicked < quotaDeadline && isCurrent(pkg, expectedGeneration)) {
                    openQuotaWarningExtension(result, round, clicked, quotaDeadline)
                }
            }
        } else null, onExit = {
            if (isCurrent(pkg, expectedGeneration)) {
                fallbackTargetExit(pkg, result.settings, "user_exit_quota_warning", retry = false, showToast = false)
            }
        }, title = title, extension = true, fullScreen = result.settings.fullScreenExitWarningEnabled,
            onShown = {
                if (mayOffer && SystemClock.elapsedRealtime() < quotaDeadline) {
                    offered = runtimeStore.markExtensionWarningOffered(scope, round)
                }
            })
        if (shown) log(pkg, "NON_ROOT_QUOTA_WARNING_SHOWN", "session=${current.sessionId.take(40)}")
    }

    private fun openQuotaWarningExtension(result: EvaluationResult, round: String, openedAt: Long, deadline: Long) {
        val pkg = result.packageName
        val original = sessions[pkg]?.takeIf { it.sessionId == result.session.sessionId && !it.planActive } ?: return
        if (!mayExecuteDisruptiveAction(pkg, "warning_extension_open")) return
        val foreground = foregroundGeneration.get()
        generation.incrementAndGet()
        pauseSession(pkg, openedAt, preservePreOpenGateSession = true)
        val paused = sessions[pkg]?.takeIf { it.sessionId == original.sessionId } ?: return
        val english = isEnglish(result.settings)
        val choice = com.liuml.apptimelimiter.ui.LocalExtensionChoice(
            (result.settings.extensionSeconds / 60L).toInt().coerceIn(1, 30),
        ) { true }
        choice.state = com.liuml.apptimelimiter.core.ExtensionOpportunity(
            phase = com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.CHOOSING,
            untimedChoice = true, choosingSince = openedAt,
        )
        var closed = false
        fun ownsTarget(): Boolean = !destroyed && interactive && foregroundPackage == pkg &&
            foregroundGeneration.get() == foreground && sessions[pkg] == paused
        fun currentRules(): Boolean {
            val settings = repository.getGlobalSettings()
            return settings.protectionMode == result.settings.protectionMode &&
                settings.protectionModeGeneration == result.settings.protectionModeGeneration &&
                settings.extensionEnabled && !repository.preOpenExtensionDenied(pkg, round) &&
                repository.getRule(pkg).version == result.rule.version &&
                repository.groupForPackage(pkg)?.let { it.id to it.version } == result.group?.let { it.id to it.version }
        }
        lateinit var flow: com.liuml.apptimelimiter.ui.ExtensionChoiceFlow
        fun finish(leave: Boolean) {
            if (closed) return
            closed = true
            flow.detach()
            if (overlay.isShowing(pkg, "WARNING_EXTENSION")) overlay.dismiss("warning_extension_finished")
            if (!ownsTarget()) return
            if (leave) {
                fallbackTargetExit(pkg, result.settings, "user_exit_warning_extension", retry = false, showToast = false)
            } else {
                val resumed = NonRootSessionPolicy.foreground(
                    paused, pkg, SystemClock.elapsedRealtime(), preserveExistingSession = true,
                )
                sessions[pkg] = resumed
                persistSession(resumed, "warning_extension_finished")
                scheduleEvaluation(pkg, 0L)
            }
        }
        val panel = com.liuml.apptimelimiter.ui.WindowRestrictionPanel(service,
            com.liuml.apptimelimiter.ui.TargetUiPalette.resolve(service, result.settings.themeMode, result.settings.themeColor),
            english, onExit = { finish(true) }, onPin = {}, onExtend = {})
        panel.setAppIdentity(pkg)
        panel.update(if (english) "Choose how long to extend" else "选择延时时长", "", false, false, false)
        flow = com.liuml.apptimelimiter.ui.ExtensionChoiceFlow(
            appContext, pkg, panel, round, eligible = { ownsTarget() && currentRules() },
            onConfirm = { confirmation ->
                val incident = result.group?.let { "group-launch|${it.id}|$round" } ?: "app-launch|$pkg|$round"
                val extras = Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, paused.sessionId)
                    putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                    putString(RuleContract.KEY_EXTENSION_REQUEST_ID, confirmation.requestId)
                    putString(RuleContract.KEY_DAY_TOKEN, confirmation.day)
                    putString(RuleContract.KEY_INCIDENT_ID, incident)
                    putString(RuleContract.KEY_DAILY_LAUNCH_REQUEST_ID, "${paused.sessionId}:${result.foregroundDetectedAtMillis}")
                    putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_LOCAL)
                    putInt(RuleContract.KEY_EXTENSION_BOOT, com.liuml.apptimelimiter.core.CooldownClock.bootCount(appContext))
                    putString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY,
                        "${result.rule.version}|${result.group?.version ?: 0L}|${result.settings.protectionModeGeneration}")
                    putInt(RuleContract.KEY_EXTENSION_MINUTES, confirmation.minutes)
                    putLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, confirmation.elapsed)
                    putLong(RuleContract.KEY_EXTENSION_WARNING_OPENED_AT, openedAt)
                    putLong(RuleContract.KEY_EXTENSION_WARNING_DEADLINE, deadline)
                }
                val timeout = Runnable { if (flow.ownsSubmission(confirmation)) finish(false) }
                handler.postDelayed(timeout, 8_000L)
                executor.execute {
                    fun request() = runCatching { appContext.contentResolver.call(
                        RuleContract.CONTENT_URI, "request_free_extension", pkg, extras,
                    ) }.getOrNull()
                    val response = request() ?: request()
                    handler.post {
                        handler.removeCallbacks(timeout)
                        if (!flow.ownsSubmission(confirmation)) return@post
                        val cap = response?.getInt(RuleContract.KEY_EXTENSION_MAX_MINUTES) ?: 0
                        if (response?.getString(RuleContract.KEY_MESSAGE) == "extension_cap_changed" &&
                            cap in 1 until choice.maxMinutes
                        ) {
                            choice.maxMinutes = cap
                            choice.state = choice.state.copy(minutes = minOf(choice.state.minutes, cap))
                            flow.submissionFinished(allowReselect = true)
                            panel.showStatus(if (english) "Less time is available. Confirm again." else "可延时时长已缩短，请重新确认")
                        } else finish(false)
                    }
                }
            },
            onEnded = { finish(true) }, local = choice,
        )
        if (!overlay.showExtensionChoice(pkg, panel) { finish(false) }) {
            finish(false)
            return
        }
        flow.refresh()
        log(pkg, "NON_ROOT_WARNING_EXTENSION_OPENED", "round=$round;openedAt=$openedAt;deadline=$deadline")
        fun recheck() {
            handler.postDelayed({
                if (closed) return@postDelayed
                if (!ownsTarget() || !currentRules() || !overlay.isShowing(pkg, "WARNING_EXTENSION")) {
                    finish(false)
                    return@postDelayed
                }
                executor.execute {
                    val latest = runCatching { evaluateRule(pkg, paused, result.foregroundDetectedAtMillis) }.getOrNull()
                    handler.post {
                        if (closed) return@post
                        if (latest == null || latest.decision.blockingReason != null) finish(false) else recheck()
                    }
                }
            }, 500L)
        }
        recheck()
    }

    private fun showPlanExpiryWarning(result: EvaluationResult, expectedGeneration: Long, plan: NonRootSessionState) {
        val pkg = result.packageName
        if (NonRootSessionPolicy.planRemainingMillis(plan, SystemClock.elapsedRealtime()) <= 0L) return
        val setting = repository.readSessionReplan()
        val shown = overlay.showExpiryWarning(
            packageName = pkg,
            english = isEnglish(result.settings),
            onReplan = if (setting.enabled) {
                {
                    if (isCurrent(pkg, expectedGeneration) && sessions[pkg] == plan) startReplanEditor(result)
                }
            } else null,
            onExit = {
                if (isCurrent(pkg, expectedGeneration)) {
                    fallbackTargetExit(pkg, result.settings, "user_exit_plan_warning", retry = false, showToast = false)
                }
            },
        )
        if (shown) {
            fun watch() {
                handler.postDelayed({
                    if (!isCurrent(pkg, expectedGeneration) || !overlay.isShowing(pkg, "EXPIRY_WARNING")) return@postDelayed
                    if (repository.readSessionReplan().enabled != setting.enabled) {
                        showPlanExpiryWarning(result, expectedGeneration, plan)
                    } else watch()
                }, 500L)
            }
            watch()
        }
    }

    private fun isReplanRuleCurrent(result: EvaluationResult): Boolean =
        isEvaluationRuleCurrent(result) && (result.group?.sessionPlanningEnabled ?: result.rule.sessionPlanningEnabled)

    private fun isEvaluationRuleCurrent(result: EvaluationResult): Boolean {
        val pkg = result.packageName
        val settings = repository.getGlobalSettings()
        val rule = repository.getRule(pkg)
        val assigned = repository.groupForPackage(pkg)
        val group = assigned?.takeIf { it.enabled && pkg in it.packageNames }
        return settings.protectionMode == result.settings.protectionMode &&
            settings.protectionModeGeneration == result.settings.protectionModeGeneration &&
            rule.version == result.rule.version && group?.id == result.group?.id &&
            group?.version == result.group?.version && hasEffectiveRule(rule, assigned)
    }

    private fun startReplanEditor(result: EvaluationResult) {
        val pkg = result.packageName
        val original = sessions[pkg] ?: return
        val now = SystemClock.elapsedRealtime()
        if (!repository.readSessionReplan().enabled || !isReplanRuleCurrent(result) ||
            !original.planActive || NonRootSessionPolicy.planRemainingMillis(original, now) <= 0L ||
            !mayExecuteDisruptiveAction(pkg, "replan_open")
        ) {
            scheduleEvaluation(pkg, 0L)
            return
        }
        val foreground = foregroundGeneration.get()
        pauseSession(pkg, now, preservePreOpenGateSession = true)
        val paused = sessions[pkg] ?: return
        replanEditor = result
        val shown = overlay.showPlan(
            packageName = pkg,
            english = isEnglish(result.settings),
            quoteSeed = "replan:${paused.sessionId}",
            maxAllowedMillis = result.decision.restrictionSnapshot.quotaRemainingMillis,
            replan = true,
            onShown = {},
            onSelected = { duration -> finishReplanEditor(result, foreground, duration) },
            onSkipped = { finishReplanEditor(result, foreground, null) },
            onExit = {
                if (replanEditor === result && foregroundGeneration.get() == foreground) {
                    replanEditor = null
                    fallbackTargetExit(pkg, result.settings, "user_exit_replan", retry = false, showToast = false)
                }
            },
            onUnexpectedDetach = { finishReplanEditor(result, foreground, null) },
        )
        if (!shown) finishReplanEditor(result, foreground, null)
        else {
            scheduleEvaluation(pkg, 0L)
            fun watch() {
                handler.postDelayed({
                    if (replanEditor !== result) return@postDelayed
                    if (!overlay.isShowing(pkg, "SESSION_PLAN") || !isReplanRuleCurrent(result) ||
                        !repository.readSessionReplan().enabled || foregroundGeneration.get() != foreground
                    ) {
                        if (overlay.isShowing(pkg, "SESSION_PLAN")) overlay.dismiss("replan_invalidated")
                        finishReplanEditor(result, foreground, null)
                    } else watch()
                }, 500L)
            }
            watch()
        }
    }

    private fun finishReplanEditor(result: EvaluationResult, foreground: Long, duration: Long?) {
        if (replanEditor !== result) return
        replanEditor = null
        val pkg = result.packageName
        val paused = sessions[pkg]?.takeIf {
            it.sessionId == result.session.sessionId && it.planActive && it.foregroundStartedAtElapsedMillis <= 0L
        } ?: return
        fun isSameTarget(): Boolean =
            !destroyed && interactive && foregroundPackage == pkg && foregroundGeneration.get() == foreground &&
                sessions[pkg] == paused
        fun resume(replacement: Long?) {
            if (!isSameTarget()) return
            val plan = if (replacement != null) paused.copy(planRemainingMillis = replacement) else paused
            if (replacement != null) limitTipPlanGeneration++
            val resumed = NonRootSessionPolicy.foreground(
                plan, pkg, SystemClock.elapsedRealtime(), preserveExistingSession = true,
            )
            sessions[pkg] = resumed
            persistSession(resumed, if (replacement != null) "plan_replanned" else "replan_restored")
            if (replacement != null) log(pkg, "SESSION_PLAN_REPLANNED", "engine=accessibility")
            scheduleEvaluation(pkg, 0L)
        }
        if (!isSameTarget()) return
        if (duration == null || !repository.readSessionReplan().enabled || !isReplanRuleCurrent(result)) {
            resume(null)
            return
        }
        generation.incrementAndGet()
        val detectedAt = foregroundDetectedAtMillis
        executor.execute {
            val latest = runCatching { evaluateRule(pkg, paused, detectedAt) }.getOrNull()
            handler.post {
                if (!isSameTarget()) return@post
                val cap = listOfNotNull(
                    latest?.decision?.restrictionSnapshot?.quotaRemainingMillis,
                    latest?.scheduleNextTransitionMillis,
                ).minOrNull()
                val focus = runCatching { PomodoroRuntimeRepository(appContext).state() }.getOrNull()
                val valid = latest != null && latest.decision.blockingReason == null &&
                    !latest.decision.restrictionSnapshot.groupDailyUsagePending &&
                    focus != null && !PomodoroPolicy.blocksApps(focus, pkg, true) &&
                    (cap == null || duration <= cap) &&
                    isReplanRuleCurrent(result) && repository.readSessionReplan().enabled
                resume(duration.takeIf { valid })
            }
        }
    }

    private fun maybeShowReductionReminder(result: EvaluationResult): Boolean {
        val p = result.rule.dailyReductionPlan ?: return false
        if (openTipPendingPackage != result.packageName || result.group != null || overlay.isShowing || !interactive || foregroundPackage != result.packageName ||
            uiState != NonRootUiExecutionState.IDLE) return false
        val claimed = runCatching { repository.claimReductionReminder(result.packageName) }.getOrDefault(false)
        if (!claimed) return false
        openTipPendingPackage = null
        overlay.showUsageTip(result.packageName, com.liuml.apptimelimiter.core.DailyReductionPolicy.reminder(p, isEnglish(result.settings)), isEnglish(result.settings))
        return true
    }

    private fun maybeShowOpenUsageTip(result: EvaluationResult, pinRemaining: Long? = null) {
        if (openTipPendingPackage != result.packageName || !interactive ||
            foregroundPackage != result.packageName || overlay.isShowing) return
        openTipPendingPackage = null
        if (!result.settings.openUsageTipEnabled || (!result.rule.enabled && result.group?.enabled != true)) return
        val label = runCatching {
            appContext.packageManager.getApplicationLabel(appContext.packageManager.getApplicationInfo(result.packageName, 0)).toString()
        }.getOrDefault(result.packageName)
        val message = com.liuml.apptimelimiter.core.OpenUsageTipPolicy.message(label,
            result.appReminderUsedMillis, pinRemaining ?: result.decision.nextThresholdMillis,
            pinRemaining != null, isEnglish(result.settings))
        val claimed = runCatching {
            appContext.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_CLAIM_OPEN_USAGE_TIP,
                result.packageName, null)?.getBoolean(RuleContract.KEY_OK, false) == true
        }.getOrDefault(false)
        if (claimed) overlay.showUsageTip(result.packageName, message, isEnglish(result.settings))
    }

    private fun maybeShowUsageMilestoneReminder(result: EvaluationResult): Boolean {
        if (!result.settings.usageMilestoneReminderEnabled ||
            (!result.rule.enabled && result.group?.enabled != true)
        ) {
            usageMilestones.clear()
            return false
        }
        val day = result.appReminderDay
        val started = result.session.foregroundStartedAtElapsedMillis
        if (started <= 0L || LocalDate.now() != day || !interactive || foregroundPackage != result.packageName) return false
        val observation = usageMilestones.observe(UsageMilestonePolicy.Sample(
            "$day:${result.packageName}:$started", result.appReminderSource,
            result.appReminderActiveMillis, result.appReminderUsedMillis,
        ))
        observation.change?.let { log(result.packageName, "USAGE_MILESTONE_SAMPLE", "change=$it;day=$day;index=${observation.index}") }
        val milestone = observation.index ?: return false
        val minimumWindow = UsageMilestonePolicy.MIN_DISPLAY_WINDOW_MILLIS
        val capturedGeneration = generation.get()
        fun canPublish(): Boolean {
            val evaluationAge = (SystemClock.elapsedRealtime() - result.evaluatedAtElapsedMillis).coerceAtLeast(0L)
            return isCurrent(result.packageName, capturedGeneration) && LocalDate.now() == day &&
                sessions[result.packageName]?.foregroundStartedAtElapsedMillis == started &&
                uiState == NonRootUiExecutionState.IDLE && !runtimeStore.hasActiveRestriction(result.packageName) &&
                listOfNotNull(result.decision.nextThresholdMillis, result.scheduleNextTransitionMillis)
                    .none { it - evaluationAge <= minimumWindow } && usageMilestoneNotifier.canPost()
        }
        if (!canPublish()) {
            log(result.packageName, "USAGE_MILESTONE_SKIPPED", "index=$milestone;reason=surface_boundary_or_permission")
            return false
        }
        val owner = java.util.UUID.randomUUID().toString()
        fun updateClaim(phase: String): Boolean = runCatching {
            appContext.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_CLAIM_USAGE_MILESTONE_REMINDER,
                result.packageName,
                android.os.Bundle().apply {
                    putString(RuleContract.KEY_DAY_TOKEN, day.toString())
                    putInt(RuleContract.KEY_USAGE_MILESTONE_INDEX, milestone)
                    putString(RuleContract.KEY_USAGE_MILESTONE_PHASE, phase)
                    putString(RuleContract.KEY_USAGE_MILESTONE_OWNER, owner)
                },
            )?.getBoolean(RuleContract.KEY_OK, false) == true
        }.getOrDefault(false)
        if (!updateClaim("reserve")) {
            log(result.packageName, "USAGE_MILESTONE_SKIPPED", "index=$milestone;reason=reservation_denied")
            return false
        }
        val label = runCatching {
            appContext.packageManager.getApplicationLabel(appContext.packageManager.getApplicationInfo(result.packageName, 0)).toString()
        }.getOrDefault(result.packageName)
        val message = com.liuml.apptimelimiter.core.UsageReminderTextPolicy.milestone(
            label, milestone, result.decision.restrictionSnapshot, result.scheduleNextTransitionMillis,
            isEnglish(result.settings),
        )
        if (!canPublish() || !usageMilestoneNotifier.show(result.packageName,
                milestone * UsageMilestonePolicy.INTERVAL_MILLIS, isEnglish(result.settings), message)) {
            updateClaim("cancel")
            log(result.packageName, "USAGE_MILESTONE_NOTIFICATION_FAILED", "milestone=$milestone", "WARN")
            return false
        }
        if (!updateClaim("confirm")) {
            log(result.packageName, "USAGE_MILESTONE_CONFIRM_FAILED", "milestone=$milestone", "WARN")
            handler.postDelayed({ updateClaim("confirm") }, 250L)
        }
        log(result.packageName, "USAGE_MILESTONE_NOTIFICATION_SHOWN", "milestone=$milestone")
        return true
    }

    private fun enforce(result: EvaluationResult) {
        if (!mayExecuteDisruptiveAction(result.packageName, "enforce_limit")) return
        val packageName = result.packageName
        overlay.dismiss()
        transitionUiState(
            NonRootUiExecutionState.IDLE,
            packageName,
            "enforcement_started",
        )
        val reason = result.decision.blockingReason ?: return
        if (reason != NonRootBlockReason.SESSION_PLAN) {
            if (!runtimeStore.markRestrictionActive(packageName)) {
                log(
                    packageName,
                    "NON_ROOT_RESTRICTION_STATE_PERSIST_FAILED",
                    "stage=enforce, reason=$reason",
                    "ERROR",
                )
            }
        }
        val nowMillis = System.currentTimeMillis()
        val incidentDay = LocalDate.now()
        var cooldownEnd = result.cooldownEndsAtMillis
        var incidentId = ""
        var statsQuotaIncidentId = ""
        var newIncident = false
        if (reason == NonRootBlockReason.QUOTA) {
            val reachedKinds = result.decision.reachedKinds
            val roundId = if (QuotaKind.GROUP_PER_LAUNCH in reachedKinds) {
                result.groupPerLaunchSessionId.ifBlank { result.session.sessionId }
            } else {
                result.session.sessionId
            }
            fun identify(kinds: Set<QuotaKind>) = QuotaIncidentPolicy.incidentId(
                packageName = packageName,
                groupId = result.group?.id.orEmpty(),
                dayToken = incidentDay.toString(),
                processSessionId = roundId,
                reachedKinds = kinds,
            ).orEmpty()
            incidentId = identify(reachedKinds)
            // Launch-count evidence can coexist with a time-quota block. It must not replace
            // the round identity used by statistics or alter the existing cooldown identity.
            statsQuotaIncidentId = if (QuotaKind.APP_DAILY_LAUNCH in reachedKinds) {
                identify(reachedKinds - QuotaKind.APP_DAILY_LAUNCH)
            } else incidentId
            if (incidentId.isNotBlank()) {
                val configuredDurationMillis = (
                    result.group?.takeIf { it.cooldownEnabled }?.cooldownSeconds
                        ?: result.rule.takeIf {
                            result.group == null && it.cooldownEnabled
                        }?.cooldownSeconds
                        ?: 0L
                    ).coerceIn(
                    0L,
                    RuleRepository.MAX_COOLDOWN_SECONDS,
                ) * 1_000L
                val cooldownOutcome = ForceExitReasonPolicy.decide(
                    blockStage = GateStage.HARD_GATE,
                    startsCooldown = true,
                    configuredDurationMillis = configuredDurationMillis,
                    existingRemainingMillis = (result.cooldownEndsAtMillis - nowMillis).coerceAtLeast(0L),
                    extensionWindowActive = false,
                    extensionPurchasable = restrictionExtensionAction(result, cooldownEnd).enabled,
                )
                if (cooldownOutcome is ForceExitCooldown.ClaimCooldown) {
                val durationMillis = cooldownOutcome.durationMillis
                if (result.group != null) {
                    runCatching {
                        repository.claimGroupCooldown(
                            groupId = result.group.id,
                            incidentId = incidentId,
                            sourcePackage = packageName,
                            occurredAtMillis = nowMillis,
                            durationMillis = durationMillis,
                            nowMillis = nowMillis,
                        )
                    }.onSuccess { claim ->
                        cooldownEnd = claim.record.endsAtMillis
                        newIncident = claim.isNewIncident
                    }.onFailure { error ->
                        newIncident = recordTransientIncident(
                            "quota-claim-failed|$incidentId",
                        )
                        log(
                            packageName,
                            "NON_ROOT_COOLDOWN_CLAIM_FAILED",
                            "scope=group, incident=$incidentId, " +
                                "error=${error.javaClass.simpleName}",
                            "ERROR",
                        )
                    }
                } else {
                    runCatching {
                        runtimeStore.claimAppCooldown(
                            packageName = packageName,
                            incidentId = incidentId,
                            occurredAtMillis = nowMillis,
                            durationMillis = durationMillis,
                            nowMillis = nowMillis,
                        )
                    }.onSuccess { claim ->
                        cooldownEnd = claim.record.endsAtMillis
                        newIncident = claim.isNewIncident
                    }.onFailure { error ->
                        newIncident = recordTransientIncident(
                            "quota-claim-failed|$incidentId",
                        )
                        log(
                            packageName,
                            "NON_ROOT_COOLDOWN_CLAIM_FAILED",
                            "scope=app, incident=$incidentId, " +
                                "error=${error.javaClass.simpleName}",
                            "ERROR",
                        )
                    }
                }
                } else {
                    log(
                        packageName,
                        if (cooldownOutcome is ForceExitCooldown.DeferCooldown) {
                            "COOLDOWN_DEFERRED"
                        } else {
                            "COOLDOWN_HELD"
                        },
                        "scope=non_root; outcome=${cooldownOutcome::class.simpleName}",
                        "WARN",
                    )
                }
            }
        }
        val scheduleIncidentIsNew =
            if (
                reason == NonRootBlockReason.SCHEDULE &&
                result.scheduleIncidentToken.isNotBlank()
            ) {
                runCatching {
                    runtimeStore.claimLimitIncident(result.scheduleIncidentToken)
                }.getOrElse { error ->
                    log(
                        packageName,
                        "NON_ROOT_LIMIT_INCIDENT_PERSIST_FAILED",
                        "incident=${result.scheduleIncidentToken}, " +
                            "error=${error.javaClass.simpleName}",
                        "ERROR",
                    )
                    recordTransientIncident(result.scheduleIncidentToken)
                }
            } else {
                false
            }
        val statsIncident = NonRootLimitHitPolicy.incidentToRecord(
            reason = reason,
            quotaIncidentId = statsQuotaIncidentId,
            newScheduleIncidentToken = result.scheduleIncidentToken.takeIf { scheduleIncidentIsNew },
        )
        // Restrictions are counted even when optional duration and launch telemetry is disabled.
        if (statsIncident != null) {
            val statsPersisted = if (reason == NonRootBlockReason.QUOTA) {
                when (usageRepository.recordOrdinaryQuotaHit(
                    packageName, incidentDay, statsIncident, result.group?.packageNames.orEmpty(),
                )) {
                    OrdinaryQuotaHitResult.RECORDED -> true
                    OrdinaryQuotaHitResult.ALREADY_RECORDED -> null
                    OrdinaryQuotaHitResult.FAILED -> false
                }
            } else {
                usageRepository.record(
                    packageName = packageName,
                    durationMillis = 0L,
                    launchIncrement = 0,
                    limitHitIncrement = 1,
                    hookVersionCode = 0,
                    dayToken = incidentDay.toString(),
                    eventId = "nonroot-limit:${packageName.take(80)}:$statsIncident",
                )
            }
            if (statsPersisted != null) {
                log(
                    packageName,
                    "STATS_LIMIT_HIT_PERSISTED",
                    "day=$incidentDay, increment=1, incident=$statsIncident, persisted=$statsPersisted",
                    if (statsPersisted) "INFO" else "WARN",
                )
            }
            if (statsPersisted == false) {
                log(
                    packageName,
                    "NON_ROOT_USAGE_PERSIST_FAILED",
                    "kind=limit_hit, reason=$reason",
                    "ERROR",
                )
            }
        }
        pauseSession(packageName, SystemClock.elapsedRealtime())
        val pausedSession = sessions[packageName]
        val perSessionReached =
            QuotaKind.APP_PER_LAUNCH in result.decision.reachedKinds ||
                QuotaKind.GROUP_PER_LAUNCH in result.decision.reachedKinds
        val dailyReached =
            QuotaKind.APP_DAILY in result.decision.reachedKinds ||
                QuotaKind.GROUP_DAILY in result.decision.reachedKinds
        val sessionResetAtMillis = NonRootSessionResetPolicy.resetAtMillis(
            perSessionReached = perSessionReached,
            nowWallMillis = nowMillis,
            nowElapsedMillis = SystemClock.elapsedRealtime(),
            graceEndsAtElapsedMillis = pausedSession?.graceEndsAtElapsedMillis ?: 0L,
            cooldownEndsAtMillis = cooldownEnd,
        )
        log(
            packageName,
            "NON_ROOT_LIMIT_TRIGGERED",
            "reason=$reason, incident=$incidentId, new=$newIncident, cooldownEnd=$cooldownEnd",
        )
        val recordShizukuFallback: (String) -> Unit = { outcome ->
            if (result.settings.accessibilityForceStopEnhancement ==
                com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU && incidentId.isNotBlank()) {
                diagnostics.recordIncident(packageName, incidentId, "SHIZUKU_FALLBACK", outcome)
            }
        }
        val finishAction: (Boolean) -> Unit = { targetForceStopped ->
            if (targetForceStopped || reason == NonRootBlockReason.SESSION_PLAN) {
                runCatching { appContext.contentResolver.call(RuleContract.CONTENT_URI,
                    RuleContract.METHOD_FINISH_CONTROL_RESTRICTION, packageName, Bundle().apply {
                        putString(RuleContract.KEY_PROCESS_SESSION_ID, result.session.sessionId)
                    }) }
            }
            if (reason == NonRootBlockReason.SESSION_PLAN) {
                if (foregroundPackage == packageName) {
                    fallbackTargetExit(
                        packageName = packageName,
                        settings = result.settings,
                        stage = "session_plan_expired",
                        toastEnglish = "This session plan has ended",
                        toastChinese = "本次计划时间已结束",
                    )
                }
            } else {
                if (targetForceStopped) {
                    if (
                        perSessionReached &&
                        !dailyReached &&
                        cooldownEnd <= nowMillis
                    ) {
                        sessions.remove(packageName)
                        clearPersistedSession(packageName, "shizuku_force_stop")
                    }
                    log(
                        packageName,
                        "NON_ROOT_SHIZUKU_ENFORCED",
                        "reason=$reason; restriction page not required",
                    )
                    handler.postDelayed(
                        {
                            if (foregroundPackage == packageName) {
                                log(
                                    packageName,
                                    "NON_ROOT_SHIZUKU_FOREGROUND_STALE",
                                    "target still reported foreground after force-stop",
                                    "WARN",
                                )
                                recordShizukuFallback("MANUAL_EXIT_REQUIRED")
                                fallbackTargetExit(
                                    packageName = packageName,
                                    settings = result.settings,
                                    stage = "shizuku_foreground_confirmation",
                                )
                            }
                        },
                        SHIZUKU_FOREGROUND_CONFIRM_MILLIS,
                    )
                } else {
                    if (foregroundPackage != packageName) {
                        log(
                            packageName,
                            "NON_ROOT_BREAK_PAGE_SKIPPED",
                            "target no longer foreground; current=${foregroundPackage.orEmpty()}",
                            "WARN",
                        )
                    } else if (
                        !showBreakPage(
                            result = result,
                            cooldownEndsAtMillis = cooldownEnd,
                            sessionResetAtMillis = sessionResetAtMillis,
                            incidentId = incidentId.ifBlank {
                                "nonroot:${packageName}:${result.session.sessionId}"
                            },
                        ).also { shown ->
                            recordShizukuFallback(if (shown) "BREAK_PAGE_REQUESTED" else "BREAK_PAGE_FAILED")
                        }
                    ) {
                        recordShizukuFallback("MANUAL_EXIT_REQUIRED")
                        fallbackTargetExit(
                            packageName = packageName,
                            settings = result.settings,
                            stage = "start_exception_or_token_failure",
                        )
                    }
                }
            }
        }
        val executeRestriction = execute@ {
        val restrictionRequest = RestrictionRequest(
            packageName = packageName,
            groupId = result.group?.id.orEmpty(),
            userId = android.os.Process.myUid() / 100_000,
            reason = reason.name,
            incidentId = incidentId.ifBlank { "nonroot:${packageName}:${result.session.sessionId}" },
            ruleVersion = result.rule.version,
            groupVersion = result.group?.version ?: 0L,
            modeGeneration = result.settings.protectionModeGeneration,
            foregroundPackage = foregroundPackage,
            foregroundGeneration = foregroundGeneration.get(),
            sessionId = result.session.sessionId,
            allowDelay = reason == NonRootBlockReason.QUOTA,
            allowPin = result.settings.childLockEnabled,
            allowAd = reason == NonRootBlockReason.QUOTA,
        )
        if (!isRestrictionRequestCurrent(restrictionRequest)) return@execute
        val runtime = runCatching {
            appContext.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_ENTER_CONTROL_RESTRICTION,
                packageName, Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, restrictionRequest.sessionId)
                    putString(RuleContract.KEY_INCIDENT_ID, restrictionRequest.incidentId)
                    putLong(RuleContract.KEY_VERSION, restrictionRequest.ruleVersion)
                    putLong(RuleContract.KEY_GROUP_VERSION, restrictionRequest.groupVersion)
                    putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, restrictionRequest.modeGeneration)
                })
        }.getOrNull()
        if (runtime?.getString(RuleContract.KEY_MESSAGE) == "parent_allowance_exists") return@execute
        if (runtime?.getBoolean(RuleContract.KEY_OK, false) != true) {
            fallbackTargetExit(packageName, result.settings, "runtime_authority_failed")
            return@execute
        }
        if (restrictionExtensionAction(result, cooldownEnd).enabled) {
            finishAction(false)
        } else if (
            result.settings.accessibilityForceStopEnhancement ==
                com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU &&
            shizuku.state.value == ShizukuExecutionState.READY
        ) {
            val completion = AtomicBoolean(false)
            val timeout = Runnable {
                if (!completion.compareAndSet(false, true) || destroyed) return@Runnable
                if (!isRestrictionRequestCurrent(restrictionRequest)) {
                    log(
                        packageName,
                        "NON_ROOT_STALE_EXECUTION_IGNORED",
                        "executor=shizuku; phase=timeout",
                        "WARN",
                    )
                    return@Runnable
                }
                log(
                    packageName,
                    "SHIZUKU_FORCE_STOP_TIMEOUT",
                    "No result within ${SHIZUKU_EXECUTION_TIMEOUT_MILLIS}ms; " +
                        "falling back to restriction page",
                    "ERROR",
                )
                diagnostics.recordIncident(packageName, restrictionRequest.incidentId,
                    "SHIZUKU_FORCE_STOP_RESULT", "TIMEOUT")
                finishAction(false)
            }
            handler.postDelayed(timeout, SHIZUKU_EXECUTION_TIMEOUT_MILLIS)
            shizuku.forceStop(packageName, stillCurrent = {
                !completion.get() && isQueuedExecutionCurrent(restrictionRequest,
                    com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU)
            }) { execution ->
                handler.post {
                    if (!completion.compareAndSet(false, true)) return@post
                    handler.removeCallbacks(timeout)
                    if (destroyed) return@post
                    if (!isRestrictionRequestCurrent(restrictionRequest)) {
                        log(
                            packageName,
                            "NON_ROOT_STALE_EXECUTION_IGNORED",
                            "executor=shizuku; phase=result",
                            "WARN",
                        )
                        return@post
                    }
                    log(
                        packageName,
                        "SHIZUKU_FORCE_STOP",
                        "result=$execution",
                    )
                    diagnostics.recordIncident(packageName, restrictionRequest.incidentId,
                        "SHIZUKU_FORCE_STOP_RESULT", execution.name)
                    finishAction(execution == ShizukuExecutionResult.SUCCESS)
                }
            }
        } else if (
            result.settings.protectionMode == com.liuml.apptimelimiter.data.ProtectionMode.ACCESSIBILITY &&
            result.settings.accessibilityForceStopEnhancement ==
                com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT
        ) {
            log(packageName, "ROOT_AUTH_REQUESTED", "first execution is user initiated")
            executor.execute rootTask@ {
                if (!isQueuedExecutionCurrent(restrictionRequest,
                        com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT)) return@rootTask
                val latest = repository.getGlobalSettings()
                if (latest.protectionMode != result.settings.protectionMode ||
                    latest.protectionModeGeneration != restrictionRequest.modeGeneration ||
                    repository.getRule(packageName).version != restrictionRequest.ruleVersion ||
                    (repository.groupForPackage(packageName)?.version ?: 0L) != restrictionRequest.groupVersion ||
                    com.liuml.apptimelimiter.security.ParentAuthStore.hasAllowance(
                        com.liuml.apptimelimiter.core.TemporaryOverrideIdentity(packageName, restrictionRequest.sessionId,
                            restrictionRequest.ruleVersion, restrictionRequest.groupVersion, restrictionRequest.modeGeneration),
                        SystemClock.elapsedRealtime())) return@rootTask
                val rootResult = rootExecutor.execute(restrictionRequest)
                handler.post {
                    if (destroyed) return@post
                    if (!isRestrictionRequestCurrent(restrictionRequest)) {
                        log(
                            packageName,
                            "NON_ROOT_STALE_EXECUTION_IGNORED",
                            "executor=root; phase=result",
                            "WARN",
                        )
                        return@post
                    }
                    log(
                        packageName,
                        "ROOT_FORCE_STOP_RESULT",
                        "result=$rootResult; incident=${incidentId.take(40)}",
                        if (rootResult == RestrictionExecutionResult.EXECUTED) "INFO" else "WARN",
                    )
                    finishAction(rootResult == RestrictionExecutionResult.EXECUTED)
                }
            }
        } else {
            finishAction(false)
        }
        }
        if (
            result.settings.childLockEnabled &&
            ChildLockRepository(appContext).isEnabled() &&
            result.settings.accessibilityForceStopEnhancement ==
                com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU &&
            shizuku.state.value == ShizukuExecutionState.READY &&
            showNonRootParentUnlockGate(result, incidentId, reason.name, executeRestriction)
        ) return
        executeRestriction()
    }

    /**
     * Async executor callbacks can outlive an accessibility event, a mode change, or a rule
     * edit. Re-check the request identity before allowing them to mutate UI or session state.
     */
    /** Worker-side check uses atomic foreground generation, not the main-thread session map. */
    private fun isQueuedExecutionCurrent(request: RestrictionRequest,
        enhancement: com.liuml.apptimelimiter.data.ForceStopEnhancement): Boolean {
        if (destroyed || foregroundGeneration.get() != request.foregroundGeneration) return false
        val current = repository.getGlobalSettings()
        return current.protectionMode.usesNonRoot && current.protectionModeGeneration == request.modeGeneration &&
            current.accessibilityForceStopEnhancement == enhancement &&
            repository.getRule(request.packageName).version == request.ruleVersion &&
            (repository.groupForPackage(request.packageName)?.version ?: 0L) == request.groupVersion &&
            !com.liuml.apptimelimiter.security.ParentAuthStore.hasAllowance(
                com.liuml.apptimelimiter.core.TemporaryOverrideIdentity(request.packageName, request.sessionId,
                    request.ruleVersion, request.groupVersion, request.modeGeneration), SystemClock.elapsedRealtime())
    }

    private fun isRestrictionRequestCurrent(request: RestrictionRequest): Boolean {
        if (destroyed || request.packageName.isBlank()) return false
        val settings = repository.getGlobalSettings()
        val currentRule = repository.getRule(request.packageName)
        val currentGroup = repository.groupForPackage(request.packageName)
        if (settings.childLockEnabled && com.liuml.apptimelimiter.security.ParentAuthStore.hasAllowance(
                com.liuml.apptimelimiter.core.TemporaryOverrideIdentity(request.packageName, request.sessionId,
                    currentRule.version, currentGroup?.version ?: 0L, settings.protectionModeGeneration),
                SystemClock.elapsedRealtime())) return false
        val currentSession = sessions[request.packageName]
            ?: runtimeStore.loadSession(request.packageName)
        val requestedToken = ControlSessionToken(
            packageName = request.packageName,
            groupId = request.groupId,
            sessionId = request.sessionId,
            ruleVersion = request.ruleVersion,
            groupVersion = request.groupVersion,
            protectionMode = settings.protectionMode,
            modeGeneration = request.modeGeneration,
            foregroundGeneration = request.foregroundGeneration,
        )
        val currentToken = ControlSessionToken(
            packageName = foregroundPackage.orEmpty(),
            groupId = currentGroup?.id.orEmpty(),
            sessionId = currentSession?.sessionId.orEmpty(),
            ruleVersion = currentRule.version,
            groupVersion = currentGroup?.version ?: 0L,
            protectionMode = settings.protectionMode,
            modeGeneration = settings.protectionModeGeneration,
            foregroundGeneration = foregroundGeneration.get(),
        )
        return settings.protectionMode.usesNonRoot &&
            ControlSessionTokenPolicy.matches(requestedToken, currentToken)
    }

    private fun showNonRootParentUnlockGate(
        result: EvaluationResult,
        incidentId: String,
        reason: String,
        onExpired: () -> Unit,
    ): Boolean {
        val packageName = result.packageName
        val sessionId = result.session.sessionId
        val terminal = AtomicBoolean(false)
        val launchStarted = AtomicBoolean(false)
        val timeout = Runnable {
            if (!terminal.compareAndSet(false, true)) return@Runnable
            overlay.dismiss("parent_unlock_timeout")
            log(packageName, "PARENT_AUTH_TIMEOUT", "engine=accessibility_shizuku")
            onExpired()
        }
        val shown = overlay.showParentUnlockWarning(
            packageName = packageName,
            english = isEnglish(result.settings),
            onPinUnlock = {
                if (!launchStarted.compareAndSet(false, true)) {
                    log(
                        packageName,
                        "PARENT_AUTH_DUPLICATE_TAP_SUPPRESSED",
                        "engine=accessibility_shizuku",
                    )
                    return@showParentUnlockWarning
                }
                handler.removeCallbacks(timeout)
                val tokenResult = runCatching {
                    appContext.contentResolver.call(
                        RuleContract.CONTENT_URI,
                        RuleContract.METHOD_CREATE_PARENT_AUTH_CHALLENGE,
                        packageName,
                        Bundle().apply {
                            putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId)
                            putString(
                                RuleContract.KEY_INCIDENT_ID,
                                incidentId.ifBlank { "non-root:$packageName:$reason:$sessionId" },
                            )
                            putString(RuleContract.KEY_PARENT_AUTH_REASON, reason)
                        },
                    )
                }.getOrNull()
                val token = tokenResult?.takeIf {
                    it.getBoolean(RuleContract.KEY_OK, false)
                }?.getString(RuleContract.KEY_PARENT_AUTH_TOKEN).orEmpty()
                if (token.isBlank()) {
                    val failure = tokenResult?.getString(RuleContract.KEY_MESSAGE)
                        .orEmpty().ifBlank { "unknown" }
                    log(
                        packageName,
                        "PARENT_AUTH_CHALLENGE_FAILED",
                        "engine=accessibility_shizuku failure=${failure.take(120)}",
                        "ERROR",
                    )
                    android.widget.Toast.makeText(
                        appContext,
                        if (isEnglish(result.settings)) {
                            "Could not open parent verification"
                        } else {
                            "无法打开家长验证"
                        },
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                    if (terminal.compareAndSet(false, true)) onExpired()
                    return@showParentUnlockWarning
                }
                val intent = Intent(appContext, ParentUnlockActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
                    )
                    putExtra(ParentUnlockActivity.EXTRA_TOKEN, token)
                }
                runCatching { service.startActivity(intent) }
                    .onSuccess {
                        parentAuthTargetPackage = packageName
                        parentAuthTargetSessionId = sessionId
                        log(
                            packageName,
                            "PARENT_AUTH_ACTIVITY_LAUNCH_REQUESTED",
                            "engine=accessibility_shizuku",
                        )
                        pollNonRootParentAuth(
                            packageName,
                            sessionId,
                            token,
                            terminal,
                            onExpired,
                        )
                    }
                    .onFailure { error ->
                        log(
                            packageName,
                            "PARENT_AUTH_ACTIVITY_FAILED",
                            "engine=accessibility_shizuku exception=${error.javaClass.simpleName}:${error.message}",
                            "ERROR",
                        )
                        android.widget.Toast.makeText(
                            appContext,
                            if (isEnglish(result.settings)) {
                                "Unable to open PIN verification"
                            } else {
                                "无法打开 PIN 验证页面"
                            },
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                        if (terminal.compareAndSet(false, true)) onExpired()
                    }
            },
            onExit = {
                handler.removeCallbacks(timeout)
                if (terminal.compareAndSet(false, true)) onExpired()
            },
        )
        if (!shown) return false
        handler.postDelayed(timeout, WARNING_LEAD_MILLIS)
        return true
    }

    private fun pollNonRootParentAuth(
        packageName: String,
        sessionId: String,
        token: String,
        terminal: AtomicBoolean,
        onDenied: () -> Unit,
    ) {
        val startedAt = SystemClock.elapsedRealtime()
        val poll = object : Runnable {
            override fun run() {
                if (terminal.get()) return
                val status = runCatching {
                    appContext.contentResolver.call(
                        RuleContract.CONTENT_URI,
                        RuleContract.METHOD_GET_PARENT_AUTH_STATUS,
                        packageName,
                        Bundle().apply {
                            putString(RuleContract.KEY_PARENT_AUTH_TOKEN, token)
                            putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId)
                        },
                    )
                }.getOrNull()?.getString(RuleContract.KEY_PARENT_AUTH_STATUS).orEmpty()
                when (status) {
                    "GRANTED" -> {
                        if (!terminal.compareAndSet(false, true)) return
                        activeParentOverridePackages += packageName
                        clearActiveRestriction(packageName, "parent_override")
                        log(packageName, "TEMPORARY_OVERRIDE_GRANTED", "engine=accessibility_shizuku")
                    }
                    "DENIED", "TIMED_OUT", "INVALID" -> {
                        parentAuthTargetPackage = null
                        parentAuthTargetSessionId = null
                        if (terminal.compareAndSet(false, true)) onDenied()
                    }
                    else -> if (
                        SystemClock.elapsedRealtime() - startedAt <
                        ParentUnlockActivity.MAX_WAIT_MILLIS + 1_000L
                    ) {
                        handler.postDelayed(this, PARENT_AUTH_POLL_MILLIS)
                    } else if (terminal.compareAndSet(false, true)) {
                        onDenied()
                    }
                }
            }
        }
        handler.post(poll)
    }

    private var pendingActivationKey = ""
    private var pendingActivationUntil = 0L

    private fun getParentOverride(packageName: String, sessionId: String): ParentOverrideStatus {
        if (interactive && foregroundPackage == packageName) {
            com.liuml.apptimelimiter.security.ControlResumeEvidence.reportAccessibilityForeground(packageName, sessionId, SystemClock.elapsedRealtime())
        }
        val response = runCatching {
            appContext.contentResolver.call(
                RuleContract.CONTENT_URI,
                if (interactive && foregroundPackage == packageName)
                    RuleContract.METHOD_ACTIVATE_PARENT_OVERRIDE else RuleContract.METHOD_HAS_PARENT_OVERRIDE,
                packageName,
                Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId)
                },
            )
        }.getOrNull() ?: return ParentOverrideStatus.NONE
        val granted = response.getBoolean(RuleContract.KEY_OK, false) &&
            response.getBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, false)
        if (!granted) {
            if (response.getBoolean(RuleContract.KEY_PARENT_OVERRIDE_PENDING, false)) {
                val key = "$packageName|$sessionId|${response.getLong("parent_pending_created_elapsed_ms", 0L)}"
                if (key != pendingActivationKey) {
                    pendingActivationKey = key
                    pendingActivationUntil = SystemClock.elapsedRealtime() + 2_000L
                }
                if (SystemClock.elapsedRealtime() < pendingActivationUntil) return ParentOverrideStatus(false, 0L, 0L, pending = true)
                return ParentOverrideStatus(false, 0L, 0L, pendingExpired = true)
            }
            return ParentOverrideStatus.NONE
        }
        return ParentOverrideStatus(
            granted = true,
            expiresAtElapsedMillis = response.getLong(
                RuleContract.KEY_PARENT_OVERRIDE_EXPIRES_AT_ELAPSED_MS,
                0L,
            ),
            remainingMillis = response.getLong(
                RuleContract.KEY_PARENT_OVERRIDE_REMAINING_MS,
                0L,
            ).coerceAtLeast(0L),
        )
    }

    private fun revokeParentOverride(packageName: String, sessionId: String) {
        runCatching {
            appContext.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_REVOKE_PARENT_OVERRIDE,
                packageName,
                Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId)
                },
            )
        }
    }

    private data class ParentOverrideStatus(
        val granted: Boolean,
        val expiresAtElapsedMillis: Long,
        val remainingMillis: Long,
        val pending: Boolean = false,
        val pendingExpired: Boolean = false,
    ) {
        companion object {
            val NONE = ParentOverrideStatus(false, 0L, 0L)
        }
    }

    private fun showBreakPage(
        result: EvaluationResult,
        cooldownEndsAtMillis: Long,
        sessionResetAtMillis: Long,
        incidentId: String,
    ): Boolean {
        if (!mayExecuteDisruptiveAction(result.packageName, "show_break_page")) return false
        if (result.targetTask?.windowMode == com.liuml.apptimelimiter.core.TargetWindowMode.WINDOWED &&
            result.targetTask.bounds != null) {
            return showWindowedRestriction(result, cooldownEndsAtMillis, sessionResetAtMillis, incidentId)
        }
        pendingBreakPageAttempt?.takeIf {
            it.packageName == result.packageName
        }?.let {
            log(
                result.packageName,
                "NON_ROOT_BREAK_PAGE_REQUEST_REUSED",
                "attempt=${it.attemptId.take(12)}, age=" +
                    "${SystemClock.elapsedRealtime() - it.requestedAtElapsedMillis}ms",
            )
            log(
                result.packageName,
                "NON_ROOT_DUPLICATE_UI_SUPPRESSED",
                "kind=break_page attempt=${it.attemptId.take(12)}",
            )
            return true
        }
        log(
            result.packageName,
            "NON_ROOT_BREAK_PAGE_TOKEN_REQUESTED",
            "reason=${result.decision.blockingReason}, " +
                "reached=${result.decision.reachedKinds.joinToString(",")}",
        )
        val tokenCall = runCatching {
            appContext.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_CREATE_BREAK_SESSION,
                result.packageName,
                Bundle().apply {
                    putBoolean(RuleContract.KEY_BREAK_SESSION_NON_ROOT, true)
                },
            )
        }
        tokenCall.exceptionOrNull()?.let {
            log(
                result.packageName,
                "NON_ROOT_BREAK_PAGE_TOKEN_FAILED",
                describeThrowable(it),
                "ERROR",
            )
        }
        val tokenResult = tokenCall.getOrNull()
        val token = tokenResult?.takeIf {
            it.getBoolean(RuleContract.KEY_OK, false)
        }?.getString(RuleContract.KEY_BREAK_SESSION_TOKEN).orEmpty()
        if (token.isBlank()) {
            log(
                result.packageName,
                "NON_ROOT_BREAK_PAGE_TOKEN_REJECTED",
                "providerOk=${tokenResult?.getBoolean(RuleContract.KEY_OK, false) == true}",
                "ERROR",
            )
            return false
        }
        val english = isEnglish(result.settings)
        val attemptId = UUID.randomUUID().toString()
        val requestElapsed = SystemClock.elapsedRealtime()
        val intent = Intent(appContext, LimitBlockActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
            putExtra(LimitBlockActivity.EXTRA_TARGET_PACKAGE, result.packageName)
            putExtra(LimitBlockActivity.EXTRA_BREAK_SESSION_TOKEN, token)
            putExtra(LimitBlockActivity.EXTRA_LAUNCH_ATTEMPT_ID, attemptId)
            putExtra(LimitBlockActivity.EXTRA_VISIBILITY_DEADLINE, requestElapsed + BREAK_PAGE_CONFIRM_TIMEOUT_MILLIS)
            putExtra(LimitBlockActivity.EXTRA_RULE_VERSION, result.rule.version)
            putExtra(LimitBlockActivity.EXTRA_GROUP_VERSION, result.group?.version ?: 0L)
            // Same fingerprints the Hook sends: without them the page compares its version-domain
            // fallback against a revision and concludes the rule changed on every refresh.
            putExtra(
                LimitBlockActivity.EXTRA_RUNTIME_REVISION,
                result.rule.runtimeRevision.takeIf { it != 0L }
                    ?: RuleRuntimeIdentity.personalRevision(result.rule),
            )
            putExtra(
                LimitBlockActivity.EXTRA_GROUP_RUNTIME_REVISION,
                result.group?.let(RuleRuntimeIdentity::groupRevision) ?: 0L,
            )
            putExtra(LimitBlockActivity.EXTRA_COOLDOWN_ENDS_AT, cooldownEndsAtMillis)
            putExtra(LimitBlockActivity.EXTRA_SESSION_RESET_AT, sessionResetAtMillis)
            putExtra(
                LimitBlockActivity.EXTRA_REACHED_KINDS,
                result.decision.reachedKinds.joinToString(",") { it.name },
            )
            putExtra(LimitBlockActivity.EXTRA_DAY_TOKEN, LocalDate.now().toString())
            putExtra(LimitBlockActivity.EXTRA_ENGLISH, english)
            putExtra(LimitBlockActivity.EXTRA_NON_ROOT, true)
            putExtra(LimitBlockActivity.EXTRA_CONTROL_SESSION_ID, result.session.sessionId)
            val extensionRound = extensionRound(result)
            putExtra(LimitBlockActivity.EXTRA_EXTENSION_ROUND_ID, extensionRound)
            putExtra(LimitBlockActivity.EXTRA_EXTENSION_FORFEITED,
                runtimeStore.wasExtensionWarningOffered(result.group?.id ?: result.packageName, extensionRound))
            putExtra(LimitBlockActivity.EXTRA_EXTENSION_ENTRY_EXPIRED,
                restrictionEntryScope == restrictionEntryScope(result, incidentId) &&
                    restrictionEntryPresentation.expired)
            putExtra(LimitBlockActivity.EXTRA_INCIDENT_ID, incidentId)
            result.targetTask?.let { task ->
                val enhancement = result.settings.accessibilityForceStopEnhancement
                val bridge = if (ProtectionExecutionPolicy.canOfferManagedTaskClose(
                        result.settings.protectionMode, enhancement, task.taskId >= 0,
                        shizuku.state.value == ShizukuExecutionState.READY,
                    )
                ) com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.managerBridge(executor,
                    stillCurrent = {
                        !destroyed && sessions[result.packageName]?.sessionId == result.session.sessionId &&
                            LimitBlockActivity.isRestrictionPageForegroundFor(result.packageName)
                    },
                    close = {
                        val currentSettings = repository.getGlobalSettings()
                        val currentRule = repository.getRule(result.packageName)
                        val currentGroup = repository.groupForPackage(result.packageName)?.takeIf {
                            it.enabled && result.packageName in it.packageNames
                        }
                        if (!LimitBlockActivity.isRestrictionPageForegroundFor(result.packageName) ||
                            currentSettings.protectionMode != result.settings.protectionMode ||
                            currentSettings.protectionModeGeneration != result.settings.protectionModeGeneration ||
                            currentRule.version != result.rule.version ||
                            (currentGroup?.version ?: 0L) != (result.group?.version ?: 0L) ||
                            currentSettings.accessibilityForceStopEnhancement != result.settings.accessibilityForceStopEnhancement) false
                        else when (currentSettings.accessibilityForceStopEnhancement) {
                            com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT -> rootExecutor.removeTask(result.packageName, task.taskId)
                            com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU -> shizuku.removeTask(result.packageName, task.taskId)
                            else -> false
                        }
                    }) else null
                putExtras(Bundle().apply {
                    bridge?.let { putBinder(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.EXTRA, it) }
                    putString(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.MODE, task.windowMode.name)
                    putInt(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.TASK_ID, task.taskId)
                })
            }
        }
        val attempt = BreakPageAttempt(
            attemptId = attemptId,
            packageName = result.packageName,
            requestedAtElapsedMillis = requestElapsed,
            foregroundGeneration = foregroundExecutionSnapshot?.generation ?: -1L,
        )
        pendingBreakPageAttempt = attempt
        statusRepository.recordBreakPageRequested()
        transitionUiState(
            NonRootUiExecutionState.BREAK_PAGE_PENDING,
            result.packageName,
            "break_page_requested:${attemptId.take(12)}",
        )
        log(
            result.packageName,
            "NON_ROOT_BREAK_PAGE_START_REQUESTED",
            "attempt=${attemptId.take(12)}, sdk=${Build.VERSION.SDK_INT}, " +
                "device=${Build.MANUFACTURER}/${Build.MODEL}, current=${foregroundPackage.orEmpty()}",
        )
        return try {
            if (
                !mayExecuteDisruptiveAction(
                    packageName = result.packageName,
                    stage = "break_page_start",
                    expectedForegroundGeneration = attempt.foregroundGeneration,
                )
            ) {
                pendingBreakPageAttempt = null
                transitionUiState(
                    NonRootUiExecutionState.IDLE,
                    result.packageName,
                    "break_page_start_cancelled",
                )
                return false
            }
            service.startActivity(intent)
            log(
                result.packageName,
                "NON_ROOT_BREAK_PAGE_START_ACCEPTED",
                "attempt=${attemptId.take(12)}; waiting for foreground confirmation",
            )
            handler.postDelayed(
                {
                    val stillPending = pendingBreakPageAttempt
                    if (
                        !NonRootUiExecutionPolicy.shouldRunConfirmationTimeout(
                            pendingAttemptId = stillPending?.attemptId,
                            timeoutAttemptId = attemptId,
                        )
                    ) return@postDelayed
                    val pendingGeneration = stillPending?.foregroundGeneration
                        ?: return@postDelayed
                    if (
                        !mayExecuteDisruptiveAction(
                            packageName = result.packageName,
                            stage = "break_page_confirmation_timeout",
                            expectedForegroundGeneration = pendingGeneration,
                        )
                    ) {
                        pendingBreakPageAttempt = null
                        if (uiState == NonRootUiExecutionState.BREAK_PAGE_PENDING) {
                            transitionUiState(
                                NonRootUiExecutionState.IDLE,
                                result.packageName,
                                "break_page_timeout_cancelled",
                            )
                        }
                        return@postDelayed
                    }
                    pendingBreakPageAttempt = null
                    transitionUiState(
                        NonRootUiExecutionState.IDLE,
                        result.packageName,
                        "break_page_confirmation_timeout",
                    )
                    log(
                        result.packageName,
                        "NON_ROOT_BREAK_PAGE_CONFIRM_TIMEOUT",
                        "attempt=${attemptId.take(12)}, timeout=${BREAK_PAGE_CONFIRM_TIMEOUT_MILLIS}ms, " +
                            "current=${foregroundPackage.orEmpty()}, interactive=$interactive",
                        "ERROR",
                    )
                    recordBreakPageCompatibilityFailure(
                        packageName = result.packageName,
                        stage = BreakPageCompatibilityStage.CONFIRMATION_TIMEOUT,
                        detail = "attempt=${attemptId.take(12)} timeout=${BREAK_PAGE_CONFIRM_TIMEOUT_MILLIS}ms",
                        settings = repository.getGlobalSettings(),
                    )
                    fallbackTargetExit(
                        packageName = result.packageName,
                        settings = repository.getGlobalSettings(),
                        stage = "foreground_confirmation_timeout",
                    )
                },
                (requestElapsed + BREAK_PAGE_CONFIRM_TIMEOUT_MILLIS - SystemClock.elapsedRealtime()).coerceAtLeast(0L),
            )
            true
        } catch (error: Throwable) {
            if (pendingBreakPageAttempt?.attemptId == attemptId) {
                pendingBreakPageAttempt = null
            }
            transitionUiState(
                NonRootUiExecutionState.IDLE,
                result.packageName,
                "break_page_start_failed",
            )
            log(
                result.packageName,
                "NON_ROOT_BREAK_PAGE_START_FAILED",
                "attempt=${attemptId.take(12)}, error=${describeThrowable(error)}",
                "ERROR",
            )
            recordBreakPageCompatibilityFailure(
                packageName = result.packageName,
                stage = BreakPageCompatibilityStage.START_EXCEPTION,
                detail = describeThrowable(error),
                settings = result.settings,
            )
            false
        }
    }

    private fun restrictionExtensionAction(result: EvaluationResult, cooldownEnd: Long):
        com.liuml.apptimelimiter.core.ExtensionActionState {
        val round = extensionRound(result)
        val quota = runCatching {
            repository.previewExtension(result.packageName, round)
        }.getOrNull()
        val kinds = result.decision.reachedKinds
        val snapshot = result.decision.restrictionSnapshot
        val dailyRemaining = if (result.group == null) snapshot.appDailyRemainingMillis else snapshot.groupDailyRemainingMillis
        return com.liuml.apptimelimiter.core.RestrictionActionPolicy.extensionAction(
            extensionEnabled = result.settings.extensionSeconds >= 60L && repository.ordinaryExtensionAllowed(result.packageName) &&
                !repository.preOpenExtensionDenied(result.packageName, round),
            stateOffersExtension = result.decision.blockingReason == NonRootBlockReason.QUOTA && round.isNotBlank() &&
                ((result.group?.id ?: result.packageName) to round) !in closedExtensionRounds &&
                !runtimeStore.wasExtensionWarningOffered(result.group?.id ?: result.packageName, round) &&
                (QuotaKind.APP_PER_LAUNCH in kinds || QuotaKind.GROUP_PER_LAUNCH in kinds) &&
                com.liuml.apptimelimiter.core.RestrictionReason.SESSION_PLAN !in snapshot.reasons,
            scheduleBlocked = result.decision.blockingReason == NonRootBlockReason.SCHEDULE,
            cooldownRemainingMillis = (cooldownEnd - System.currentTimeMillis()).coerceAtLeast(0L),
            remainingToday = quota?.remainingCount,
            remainingSession = quota?.remainingSessionCount,
            dailyLaunchBlocked = QuotaKind.APP_DAILY_LAUNCH in kinds,
            dailyTimeBlocked = QuotaKind.APP_DAILY in kinds || QuotaKind.GROUP_DAILY in kinds ||
                (dailyRemaining != null && dailyRemaining < 60_000L),
        )
    }

    private fun extensionRound(result: EvaluationResult): String =
        if (result.group == null) result.session.sessionId else result.groupPerLaunchSessionId

    private fun showWindowedRestriction(result: EvaluationResult, cooldownEnd: Long, resetAt: Long, incident: String): Boolean {
        val task = result.targetTask ?: return false
        val bounds = task.bounds ?: return false
        val pkg = result.packageName
        val english = isEnglish(result.settings)
        val identity = Bundle().apply {
            putString(RuleContract.KEY_PROCESS_SESSION_ID, result.session.sessionId)
            putLong(RuleContract.KEY_VERSION, result.rule.version)
            putLong(RuleContract.KEY_GROUP_VERSION, result.group?.version ?: 0L)
            putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, result.settings.protectionModeGeneration)
            putString(RuleContract.KEY_INCIDENT_ID, incident.ifBlank { "nonroot:$pkg:${result.session.sessionId}" })
        }
        val claim = runCatching { appContext.contentResolver.call(RuleContract.CONTENT_URI,
            RuleContract.METHOD_CLAIM_RESTRICTION_UI, pkg, identity) }.getOrNull()
        if (claim?.getBoolean(RuleContract.KEY_OK, false) != true) return false
        identity.putString(RuleContract.KEY_INCIDENT_ID, claim.getString(RuleContract.KEY_INCIDENT_ID))
        fun current(): Boolean = !destroyed && interactive && foregroundPackage == pkg &&
            sessions[pkg]?.sessionId == result.session.sessionId && repository.getGlobalSettings().let {
                it.protectionMode == result.settings.protectionMode &&
                it.protectionModeGeneration == result.settings.protectionModeGeneration &&
                it.accessibilityForceStopEnhancement == result.settings.accessibilityForceStopEnhancement
            } && repository.getRule(pkg).version == result.rule.version &&
            (repository.groupForPackage(pkg)?.version ?: 0L) == (result.group?.version ?: 0L)
        var busy = false
        lateinit var panel: com.liuml.apptimelimiter.ui.WindowRestrictionPanel
        var extensionFlow: com.liuml.apptimelimiter.ui.ExtensionChoiceFlow? = null

        fun canExtend(): Boolean = restrictionExtensionAction(result, cooldownEnd).enabled
        fun canClose(): Boolean = ProtectionExecutionPolicy.canOfferManagedTaskClose(
            result.settings.protectionMode, result.settings.accessibilityForceStopEnhancement,
            task.taskId >= 0, shizuku.state.value == ShizukuExecutionState.READY,
        )
        // Defined as a lambda because click callbacks may finish after another window replaced this panel.
        val refreshControls: () -> Unit = {
            val copy = com.liuml.apptimelimiter.core.RestrictionPagePresentationPolicy.copy(
                result.decision.restrictionSnapshot, null,
                if (english) "Usage paused" else "使用已暂停",
                if (english) "Close this window to leave the restricted app." else "可关闭小窗离开受限应用。",
                english,
            )
            val snapshot = result.decision.restrictionSnapshot
            val extra = snapshot.limitReason?.alsoActive.orEmpty().joinToString("\n") {
                com.liuml.apptimelimiter.core.RestrictionReasonText.label(it, english)
            }
            panel.setRestrictionDetails(extra.takeIf(String::isNotBlank))
            panel.update(copy.title, copy.message, result.settings.childLockEnabled, false, busy)
            panel.exitButton.text = if (canClose()) {
                if (english) "Close this app window" else "关闭此应用窗口"
            } else {
                if (english) "Close the app manually" else "手动关闭应用"
            }
            extensionFlow?.refresh()
        }
        panel = com.liuml.apptimelimiter.ui.WindowRestrictionPanel(service,
            com.liuml.apptimelimiter.ui.TargetUiPalette.resolve(service, result.settings.themeMode, result.settings.themeColor), english,
            onExit = {
                if (!busy && current()) {
                    if (!canClose()) {
                        refreshControls()
                        panel.showStatus(if (english) "Use the floating-window close control" else "请使用小窗关闭按钮")
                    } else {
                        busy = true
                        extensionFlow?.close()
                        refreshControls()
                        executor.execute {
                            val closed = current() && when (result.settings.accessibilityForceStopEnhancement) {
                                com.liuml.apptimelimiter.data.ForceStopEnhancement.ROOT -> rootExecutor.removeTask(pkg, task.taskId)
                                com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU -> shizuku.removeTask(pkg, task.taskId)
                                else -> false
                            }
                            handler.post {
                                if (!current()) return@post
                                busy = false
                                if (closed) { overlay.dismiss("window_closed"); recoverForegroundFromUsageStats() }
                                else { refreshControls(); panel.showStatus(if (english) "Use the floating-window close control" else "请使用小窗关闭按钮") }
                            }
                        }
                    }
                }
            },
            onPin = {
                if (!busy && current()) {
                    busy = true
                    extensionFlow?.close()
                    refreshControls()
                    val response = runCatching { appContext.contentResolver.call(RuleContract.CONTENT_URI,
                        RuleContract.METHOD_CREATE_PARENT_AUTH_CHALLENGE, pkg, Bundle(identity).apply {
                            putString(RuleContract.KEY_PARENT_AUTH_REASON, result.decision.blockingReason?.name ?: "QUOTA")
                        }) }.getOrNull()
                    val token = response?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }?.getString(RuleContract.KEY_PARENT_AUTH_TOKEN).orEmpty()
                    val launched = token.isNotBlank() && runCatching {
                        service.startActivity(Intent(appContext, ParentUnlockActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                            .putExtra(ParentUnlockActivity.EXTRA_TOKEN, token))
                    }.isSuccess
                    if (launched) {
                        parentAuthTargetPackage = pkg; parentAuthTargetSessionId = result.session.sessionId
                        overlay.dismiss("window_pin_handoff")
                        pollNonRootParentAuth(pkg, result.session.sessionId, token, AtomicBoolean(false)) {
                            if (foregroundPackage == pkg) scheduleEvaluation(pkg, 0L)
                        }
                    } else { busy = false; refreshControls(); panel.showStatus(if (english) "Could not open PIN verification" else "无法打开 PIN 验证") }
                }
            },
            onExtend = {})
        fun submitExtension(choice: com.liuml.apptimelimiter.ui.ExtensionConfirmation, attempt: Int = 0) {
            if (!current() || !panel.isAttachedToWindow) return
            busy = true
            refreshControls()
            executor.execute {
                val response = runCatching {
                    appContext.contentResolver.call(RuleContract.CONTENT_URI, "request_free_extension", pkg,
                        Bundle(identity).apply {
                            putString(RuleContract.KEY_EXTENSION_REQUEST_ID, choice.requestId)
                            putString(RuleContract.KEY_EXTENSION_SESSION_ID, choice.session)
                            putInt(RuleContract.KEY_EXTENSION_MINUTES, choice.minutes)
                            putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_UNTIMED)
                            putLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, choice.elapsed)
                            putString(RuleContract.KEY_DAY_TOKEN, choice.day)
                        })
                }.getOrNull()
                handler.post {
                    if (!current() || !panel.isAttachedToWindow) return@post
                    if (response == null && attempt < 4) {
                        handler.postDelayed({ submitExtension(choice, attempt + 1) }, 500L)
                        return@post
                    }
                    busy = false
                    if (response?.getBoolean(RuleContract.KEY_OK, false) == true) {
                        if (extensionFlow?.ownsSubmission(choice) != true) {
                            scheduleEvaluation(pkg, 0L)
                            return@post
                        }
                        overlay.dismiss("window_extension_granted")
                        clearActiveRestriction(pkg, "window_extension_granted")
                        val resumed = NonRootSessionPolicy.foreground(sessions[pkg], pkg, SystemClock.elapsedRealtime(),
                            protectionModeGeneration = result.settings.protectionModeGeneration, preserveExistingSession = true)
                        sessions[pkg] = resumed
                        persistSession(resumed, "window_extension_resume")
                        scheduleEvaluation(pkg, 0L)
                    } else {
                        extensionFlow?.submissionFinished(allowReselect = response != null)
                        refreshControls()
                        panel.showStatus(if (english) "Extension not granted; no time added" else "延时未成功，未增加使用时间")
                    }
                }
            }
        }
        val round = extensionRound(result)
        if (round.isNotBlank()) {
            val entryScope = restrictionEntryScope(result, incident)
            if (restrictionEntryScope != entryScope) {
                restrictionEntryScope = entryScope
                restrictionEntryPresentation = com.liuml.apptimelimiter.ui.ExtensionEntryPresentation()
            }
            extensionFlow = com.liuml.apptimelimiter.ui.ExtensionChoiceFlow(
                appContext, pkg, panel, round, result.session.sessionId,
                identity.getString(RuleContract.KEY_INCIDENT_ID).orEmpty(),
                eligible = { !busy && current() && panel.isAttachedToWindow && canExtend() },
                onConfirm = { submitExtension(it) },
                onEnded = {
                    if (closedExtensionRounds.size >= 128) closedExtensionRounds.remove(closedExtensionRounds.first())
                    closedExtensionRounds.add((result.group?.id ?: pkg) to round)
                    if (!busy && current() && (result.group?.cooldownEnabled ?: result.rule.cooldownEnabled)) {
                        scheduleEvaluation(pkg, 0L)
                    }
                },
                requireWindowFocus = false,
                entryPresentation = restrictionEntryPresentation,
                submissionEligible = { current() && panel.isAttachedToWindow && canExtend() },
            )
            panel.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: android.view.View) = Unit
                override fun onViewDetachedFromWindow(view: android.view.View) {
                    if (!current()) extensionFlow?.closeOnDeparture()
                    extensionFlow?.detach()
                }
            })
        }
        panel.setAppIdentity(pkg)
        val display = result.decision.restrictionSnapshot
        panel.setUsageLines(com.liuml.apptimelimiter.core.ControlUsageSnapshot(
            sourceName = result.group?.name,
            usedMillis = (if (result.group != null) display.groupDailyMeasurement else display.appDailyMeasurement)?.usedMillis,
            remainingMillis = display.quotaRemainingMillis,
            launchUsed = display.dailyLaunchUsed, launchLimit = display.dailyLaunchLimit,
        ).lines(english))
        refreshControls()
        val shown = overlay.showWindowRestriction(pkg, bounds, panel)
        if (shown) extensionFlow?.refresh() else extensionFlow?.detach()
        if (shown) {
            log(pkg, "NON_ROOT_WINDOW_RESTRICTION_SHOWN", "task=${task.taskId}; no new task")
            val now = System.currentTimeMillis()
            val nextDay = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val next = listOf(cooldownEnd, resetAt, nextDay,
                result.scheduleNextTransitionMillis?.takeIf { it > 0L }?.let { safeAdd(now, it) } ?: 0L)
                .filter { it > now }.minOrNull() ?: nextDay
            handler.postDelayed({
                if (!current() || !overlay.isWindowRestrictionShowing) return@postDelayed
                if (resetAt > 0L && System.currentTimeMillis() >= resetAt &&
                    (QuotaKind.APP_PER_LAUNCH in result.decision.reachedKinds || QuotaKind.GROUP_PER_LAUNCH in result.decision.reachedKinds)) {
                    // Reset the app cycle only. A group's shared balance is reread from Provider.
                    val resumed = NonRootSessionPolicy.foreground(null, pkg, SystemClock.elapsedRealtime(),
                        protectionModeGeneration = result.settings.protectionModeGeneration)
                    sessions[pkg] = resumed
                    persistSession(resumed, "window_rest_completed")
                    result.group?.let { groupPerLaunchSessions.remove(it.id) }
                    overlay.dismiss("window_rest_recheck")
                }
                scheduleEvaluation(pkg, 0L)
            }, (next - now).coerceAtLeast(1L))
        }
        return shown
    }

    private fun recordBreakPageCompatibilityFailure(
        packageName: String,
        stage: BreakPageCompatibilityStage,
        detail: String,
        settings: GlobalSettings,
    ) {
        val shouldNotify = statusRepository.recordBreakPageFailure(packageName, stage, detail)
        log(
            packageName,
            "BREAK_PAGE_COMPATIBILITY_REQUIRED",
            "stage=$stage manufacturer=${Build.MANUFACTURER} detail=${detail.take(240)}",
            "ERROR",
        )
        val explicitAssociationDenial = stage == BreakPageCompatibilityStage.START_EXCEPTION &&
            (detail.contains("关联启动") || detail.contains("associated startup", ignoreCase = true))
        if (!shouldNotify || !explicitAssociationDenial) return
        statusRepository.markBreakPageGuidanceShown()
        suppressNextGenericBreakPageToast = true
        Toast.makeText(
            service,
            if (isEnglish(settings)) {
                "The system blocked the restriction page. Check the associated startup permission."
            } else {
                "系统拦截了限制页，请检查关联启动权限"
            },
            Toast.LENGTH_LONG,
        ).show()
    }

    private fun fallbackTargetExit(
        packageName: String,
        settings: GlobalSettings,
        stage: String,
        retry: Boolean = true,
        showToast: Boolean = true,
        toastEnglish: String = "Unable to open the restriction page. Close the target window manually.",
        toastChinese: String = "无法打开限制页，请手动关闭目标窗口。",
    ) {
        if (!mayExecuteDisruptiveAction(packageName, "target_exit_fallback:$stage")) return
        val shouldShowToast = showToast && !suppressNextGenericBreakPageToast
        suppressNextGenericBreakPageToast = false
        if (uiState == NonRootUiExecutionState.BREAK_PAGE_PENDING) {
            transitionUiState(
                NonRootUiExecutionState.IDLE,
                packageName,
                "target_exit_fallback:$stage",
            )
        }
        // Package-only accessibility signals cannot identify a floating task. Global Home
        // would also minimize an unrelated game underneath. Keep the restriction state;
        // never substitute a global navigation action for a failed target-only action.
        val accepted = false
        val blockingOverlayShown = overlay.showManualExitBlock(packageName, isEnglish(settings))
        log(
            packageName,
            "NON_ROOT_GLOBAL_NAVIGATION_SUPPRESSED",
            "stage=$stage, accepted=$accepted, blockingOverlay=$blockingOverlayShown, current=${foregroundPackage.orEmpty()}",
            if (accepted) "WARN" else "ERROR",
        )
        if (shouldShowToast) {
            Toast.makeText(
                service,
                if (isEnglish(settings)) "Unable to close the target window safely. Close it manually."
                else "无法安全关闭目标窗口，请手动关闭。不会退出其他应用。",
                Toast.LENGTH_LONG,
            ).show()
        }
        handler.postDelayed(
            {
                executor.execute {
                    val recentForeground = deviceUsageRepository.recentForegroundSnapshot()
                    handler.post {
                        if (destroyed) return@post
                        val reconciled = recentForeground != null &&
                            ForegroundSignalPolicy.shouldOverrideWithUsageStats(
                                current = lastForegroundSignal,
                                usagePackageName = recentForeground.packageName,
                                usageObservedAtMillis = recentForeground.observedAtMillis,
                            )
                        if (reconciled) {
                            statusRepository.recordUsageReconciliation(matched = false)
                            acceptForegroundSignal(
                                packageName = recentForeground.packageName,
                                eventType = 0,
                                source = ForegroundSignalSource.USAGE_STATS_RECONCILE,
                                observedAtMillis = recentForeground.observedAtMillis,
                            )
                        } else if (recentForeground != null) {
                            statusRepository.recordUsageReconciliation(
                                matched = recentForeground.packageName == foregroundPackage,
                            )
                        }
                        val stillTarget = foregroundPackage == packageName
                        log(
                            packageName,
                            "NON_ROOT_EXIT_RECONCILIATION_RESULT",
                            "stage=$stage, current=${foregroundPackage.orEmpty()}, " +
                                "usage=${recentForeground?.packageName.orEmpty()}, " +
                                "reconciled=$reconciled, stillTarget=$stillTarget",
                            if (stillTarget) "ERROR" else "INFO",
                        )
                        if (stillTarget && retry) {
                            fallbackTargetExit(
                                packageName = packageName,
                                settings = settings,
                                stage = "${stage}_retry",
                                retry = false,
                                showToast = false,
                                toastEnglish = toastEnglish,
                                toastChinese = toastChinese,
                            )
                        }
                    }
                }
            },
            TARGET_EXIT_CONFIRM_MILLIS,
        )
    }

    private fun describeThrowable(error: Throwable): String {
        val cause = error.cause
        return buildString {
            append(error.javaClass.name)
            error.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            if (cause != null && cause !== error) {
                append("; cause=").append(cause.javaClass.name)
                cause.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            }
        }
    }

    private fun isCurrent(packageName: String, capturedGeneration: Long): Boolean =
        !destroyed &&
            interactive &&
            foregroundPackage == packageName &&
            generation.get() == capturedGeneration

    private fun mayExecuteDisruptiveAction(
        packageName: String,
        stage: String,
        expectedForegroundGeneration: Long? = null,
    ): Boolean {
        val allowed = NonRootActionGuard.mayExecuteDisruptiveAction(
            targetPackageName = packageName,
            current = foregroundExecutionSnapshot,
            expectedGeneration = expectedForegroundGeneration,
        )
        if (!allowed) {
            val current = foregroundExecutionSnapshot
            log(
                packageName,
                "NON_ROOT_DISRUPTIVE_ACTION_REJECTED",
                "stage=$stage, current=${current?.packageName.orEmpty()}, " +
                    "kind=${current?.kind}, source=${current?.source}, " +
                    "generation=${current?.generation}, expected=$expectedForegroundGeneration",
                "WARN",
            )
        }
        return allowed
    }

    private fun cancelPendingActionForForeground(
        newPackageName: String,
        newKind: ForegroundPackageKind,
        stage: String,
    ) {
        val pending = pendingBreakPageAttempt ?: return
        if (
            !NonRootActionGuard.shouldCancelPendingAction(
                targetPackageName = pending.packageName,
                newForegroundPackageName = newPackageName,
                newForegroundKind = newKind,
                ownPackageName = appContext.packageName,
            )
        ) return
        pendingBreakPageAttempt = null
        if (uiState == NonRootUiExecutionState.BREAK_PAGE_PENDING) {
            transitionUiState(
                NonRootUiExecutionState.IDLE,
                pending.packageName,
                "pending_cancelled:$stage",
            )
        }
        log(
            pending.packageName,
            "NON_ROOT_PENDING_ACTION_CANCELLED",
            "stage=$stage, newPackage=$newPackageName, kind=$newKind, " +
                "attempt=${pending.attemptId.take(12)}",
        )
    }

    private fun hasEffectiveRule(rule: AppRule, group: AppGroup?): Boolean =
        RuleActivationPolicy.hasEffectiveRule(rule, group)

    private fun isBasicProtectionReady(): Boolean =
        repository.getGlobalSettings().protectionMode.usesNonRoot &&
            NonRootProtectionStatusRepository.isAccessibilityConnected(appContext) &&
            deviceUsageRepository.hasUsageAccess()

    private fun showShizukuFallbackWarning(
        settings: GlobalSettings,
        packageName: String,
    ) {
        if (
            settings.accessibilityForceStopEnhancement !=
                com.liuml.apptimelimiter.data.ForceStopEnhancement.SHIZUKU
        ) return
        val state = shizuku.state.value
        if (
            state == ShizukuExecutionState.READY ||
            state == ShizukuExecutionState.CONNECTING
        ) return
        val message = if (isEnglish(settings)) {
            when (state) {
                ShizukuExecutionState.PERMISSION_REQUIRED ->
                    "Shizuku is not authorized. Limits will use the restriction page."
                else ->
                    "Shizuku is unavailable. Limits will use the restriction page."
            }
        } else {
            when (state) {
                ShizukuExecutionState.PERMISSION_REQUIRED ->
                    "Shizuku 尚未授权，到限后将使用独立限制页"
                else ->
                    "Shizuku 当前不可用，到限后将使用独立限制页"
            }
        }
        showRuntimeWarning(
            token = "shizuku:$state",
            packageName = packageName,
            message = message,
        )
    }

    private fun showRuntimeWarning(
        token: String,
        packageName: String,
        message: String,
    ) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (
            token == lastRuntimeWarningToken &&
            lastRuntimeWarningAtElapsedMillis != Long.MIN_VALUE &&
            nowElapsed - lastRuntimeWarningAtElapsedMillis <
            RUNTIME_WARNING_REPEAT_MILLIS
        ) return
        lastRuntimeWarningToken = token
        lastRuntimeWarningAtElapsedMillis = nowElapsed
        Toast.makeText(service, message, Toast.LENGTH_LONG).show()
        log(
            packageName,
            "NON_ROOT_PERMISSION_WARNING",
            "issue=$token",
        )
    }

    private fun safeLimitMillis(seconds: Long): Long =
        seconds.coerceIn(
            RuleRepository.MIN_LIMIT_SECONDS,
            RuleRepository.MAX_LIMIT_SECONDS,
        ) * 1_000L

    private fun safeAdd(left: Long, right: Long): Long =
        if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right

    private fun syncNonRootGroupSession(
        packageName: String,
        session: NonRootSessionState,
        group: AppGroup,
        action: SharedGroupSessionAction,
        segmentMillis: Long = 0L,
    ): SharedGroupSessionRecord? {
        val lock = synchronized(groupSessionLocks) {
            groupSessionLocks.getOrPut(group.id) { Any() }
        }
        return synchronized(lock) {
            val existing = groupPerLaunchSessions[group.id]
                ?: repository.getGroupPerLaunchSession(group.id)
            val ownerId = "nonroot|$packageName|${session.sessionId}"
            val segmentId = if (action == SharedGroupSessionAction.ENTER) {
                ""
            } else {
                "${session.sessionId}|${session.accumulatedForegroundMillis}|$segmentMillis|$action"
            }
            runCatching {
                repository.updateGroupPerLaunchSession(
                groupId = group.id,
                action = action,
                groupVersion = group.version,
                bootCount = Settings.Global.getInt(
                    appContext.contentResolver,
                    Settings.Global.BOOT_COUNT,
                    -1,
                ),
                ownerId = ownerId,
                expectedSessionId = existing.sessionId,
                segmentId = segmentId,
                segmentMillis = segmentMillis.coerceAtLeast(0L),
                nowElapsedMillis = SystemClock.elapsedRealtime(),
                resetGapMillis = restIntervalMillis(repository.getRule(packageName), group),
                )
            }.onSuccess { update ->
                groupPerLaunchSessions[group.id] = update.record
                val event = when {
                    update.staleRequest -> "GROUP_SESSION_STALE_UPDATE"
                    update.restarted -> "GROUP_SESSION_RESET"
                    update.ownerTransferred -> "GROUP_SESSION_TRANSFER"
                    update.segmentAccepted && action != SharedGroupSessionAction.ENTER -> "GROUP_SESSION_SEGMENT_COMMITTED"
                    else -> null
                }
                event?.let {
                    log(
                        packageName,
                        it,
                        "engine=accessibility group=${group.id} session=${update.record.sessionId.take(48)} " +
                            "used=${update.record.usedMillis} action=$action",
                        if (update.staleRequest) "WARN" else "INFO",
                    )
                }
                if (!update.segmentAccepted && action != SharedGroupSessionAction.ENTER) {
                    log(packageName, "GROUP_SESSION_DUPLICATE_SEGMENT", "group=${group.id} action=$action")
                }
            }.onFailure { error ->
                log(
                    packageName,
                    "GROUP_SESSION_SYNC_FAILED",
                    "engine=accessibility group=${group.id} action=$action error=${error.javaClass.simpleName}",
                    "ERROR",
                )
            }.getOrNull()?.record
        }
    }

    private fun recordTransientIncident(token: String): Boolean {
        if (!recordedLimitIncidents.add(token)) return false
        while (recordedLimitIncidents.size > MAX_TRANSIENT_INCIDENTS) {
            recordedLimitIncidents.remove(recordedLimitIncidents.first())
        }
        return true
    }

    private fun persistSession(
        state: NonRootSessionState,
        stage: String,
    ): Boolean {
        val persisted = runtimeStore.saveSession(state)
        if (!persisted) {
            log(
                state.packageName,
                "NON_ROOT_SESSION_PERSIST_FAILED",
                "stage=$stage, session=${state.sessionId}",
                "ERROR",
            )
        }
        return persisted
    }

    private fun clearPersistedSession(
        packageName: String,
        stage: String,
    ): Boolean {
        val cleared = runtimeStore.clearSession(packageName)
        if (!cleared) {
            log(
                packageName,
                "NON_ROOT_SESSION_CLEAR_FAILED",
                "stage=$stage",
                "ERROR",
            )
        }
        return cleared
    }

    private fun clearActiveRestriction(
        packageName: String,
        stage: String,
    ): Boolean {
        overlay.dismissWindowRestriction(packageName, stage)
        val cleared = runtimeStore.clearActiveRestriction(packageName)
        if (!cleared) {
            log(
                packageName,
                "NON_ROOT_RESTRICTION_CLEAR_FAILED",
                "stage=$stage",
                "ERROR",
            )
        }
        return cleared
    }

    private fun transitionUiState(
        state: NonRootUiExecutionState,
        packageName: String,
        event: String,
    ) {
        if (uiState == state && statusRepository.healthSnapshot.value.lastUiEvent == event) return
        val previous = uiState
        uiState = state
        statusRepository.recordUiState(state, event)
        log(
            packageName,
            "NON_ROOT_UI_STATE_CHANGED",
            "from=$previous, to=$state, event=$event",
        )
    }

    private fun isEnglish(settings: GlobalSettings): Boolean =
        settings.languageMode == AppLanguageMode.ENGLISH ||
            (
                settings.languageMode == AppLanguageMode.SYSTEM &&
                    appContext.resources.configuration.locales[0].language != "zh"
                )

    /**
     * `-1` is "unknown", never zero: the launch gate abstains instead of reading it as an untouched
     * allowance. Logged once per package so a foreground loop cannot flood diagnostics.
     */
    private fun logDailyLaunchUnknown(packageName: String, detail: String) {
        if (!dailyLaunchUnknownLoggedPackages.add(packageName)) return
        log(packageName, "DAILY_LAUNCH_UNKNOWN", "$detail;package=$packageName", "WARN")
    }

    private fun log(
        packageName: String,
        event: String,
        message: String,
        level: String = "INFO",
    ) {
        if (!repository.getGlobalSettings().diagnosticsEnabled) return
        val dedupeWindow = when (event) {
            "NON_ROOT_FOREGROUND_SIGNAL" -> 1_000L
            "NON_ROOT_SIGNAL_DEBOUNCED",
            "NON_ROOT_RULE_EVALUATED",
            -> 5_000L
            else -> 0L
        }
        if (dedupeWindow > 0L) {
            diagnostics.appendRateLimited(
                level = level,
                packageName = packageName,
                event = event,
                stateSignature = message.take(320),
                message = message,
                windowMillis = dedupeWindow,
            )
        } else {
            diagnostics.append(level, packageName, event, message)
        }
    }

    private fun classifyForegroundPackage(packageName: String): ForegroundPackageKind {
        val inputMethodPackage = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        ).orEmpty().substringBefore('/')
            .takeIf(String::isNotBlank)
        return ForegroundPackagePolicy.classify(
            packageName = packageName,
            ownPackageName = appContext.packageName,
            targetPackages = repository.configuredPackages(),
            homePackages = homePackages,
            inputMethodPackage = inputMethodPackage,
            overlayOwnedByTimeStop =
                packageName == appContext.packageName && overlay.shouldIgnoreOwnWindowEvents,
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveHomePackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val packageManager = appContext.packageManager
        return buildSet {
            packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNullTo(this) { it.activityInfo?.packageName }
            packageManager.queryIntentActivities(intent, 0)
                .mapNotNullTo(this) { it.activityInfo?.packageName }
            packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo
                ?.packageName
                ?.takeIf(String::isNotBlank)
                ?.let(::add)
        }
    }

    private fun restrictionEntryScope(result: EvaluationResult, incident: String) = RestrictionEntryScope(
        result.packageName, extensionRound(result),
        if (result.decision.blockingReason == NonRootBlockReason.COOLDOWN && result.cooldownIncidentId.isNotBlank()) {
            result.cooldownIncidentId
        } else incident.ifBlank { "nonroot:${result.packageName}:${result.session.sessionId}" },
        result.session.sessionId, result.rule.version, result.group?.version ?: 0L,
        result.settings.protectionModeGeneration,
    )

    private data class RestrictionEntryScope(
        val target: String,
        val round: String,
        val incident: String,
        val session: String,
        val ruleVersion: Long,
        val groupVersion: Long,
        val modeGeneration: Long,
    )

    private data class EvaluationResult(
        val packageName: String,
        val foregroundDetectedAtMillis: Long,
        val evaluatedAtElapsedMillis: Long,
        val settings: GlobalSettings,
        val rule: AppRule,
        val group: AppGroup?,
        val session: NonRootSessionState,
        val decision: NonRootRuleDecision,
        val resumingExtension: Boolean,
        val scheduleNextTransitionMillis: Long?,
        val scheduleTransitionAt: Long?,
        val scheduleIncidentToken: String,
        val cooldownEndsAtMillis: Long,
        val cooldownIncidentId: String,
        val groupPerLaunchSessionId: String,
        val appReminderUsedMillis: Long,
        val appReminderSource: String,
        val appReminderActiveMillis: Long,
        val appReminderDay: LocalDate,
        val targetTask: TargetTaskSnapshot?,
    )

    private data class GateReturn(
        val sessionId: String,
        val ruleVersion: Long,
        val groupId: String,
        val groupVersion: Long,
        val modeGeneration: Long,
        val action: String,
        val planMillis: Long,
    )

    private data class DailyLaunchHold(
        val packageName: String,
        val sessionId: String,
        val foreground: Long,
        val call: DailyLaunchAdmissionCall,
        var terminalMessage: String? = null,
    )

    private data class BreakPageAttempt(
        val attemptId: String,
        val packageName: String,
        val requestedAtElapsedMillis: Long,
        val foregroundGeneration: Long,
    )

    private companion object {
        const val WARNING_LEAD_MILLIS = 5_000L
        const val PARENT_AUTH_POLL_MILLIS = 250L
        const val THRESHOLD_SLOP_MILLIS = 80L
        const val BREAK_PAGE_CONFIRM_TIMEOUT_MILLIS = 2_500L
        const val TARGET_EXIT_CONFIRM_MILLIS = 700L
        const val SHIZUKU_FOREGROUND_CONFIRM_MILLIS = 700L
        const val SHIZUKU_EXECUTION_TIMEOUT_MILLIS = 3_000L
        const val FIRST_PLAN_REATTACH_MILLIS = 300L
        const val SECOND_PLAN_REATTACH_MILLIS = 800L
        const val COMPATIBILITY_RECONCILE_BACKOFF_MILLIS = 1_000L
        const val COMPATIBILITY_MISMATCH_LOG_WINDOW_MILLIS = 5_000L
        const val MAX_PLAN_PROMPT_ATTEMPTS = 3
        const val MAX_TRANSIENT_INCIDENTS = 256
        const val RUNTIME_WARNING_REPEAT_MILLIS = 60_000L
    }
}
