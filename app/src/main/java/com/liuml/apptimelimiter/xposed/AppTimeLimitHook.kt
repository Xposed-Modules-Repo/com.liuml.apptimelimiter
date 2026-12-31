package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.ResultReceiver
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.widget.Toast
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.core.DailyLaunchAdmissionPolicy as DailyLaunchAdmission
import com.liuml.apptimelimiter.ipc.DailyLaunchAdmissionCall
import com.liuml.apptimelimiter.LimitBlockActivity
import com.liuml.apptimelimiter.core.SharedExtensionIdentity
import com.liuml.apptimelimiter.core.SharedExtensionDepartureCandidate
import com.liuml.apptimelimiter.FocusBlockActivity
import com.liuml.apptimelimiter.TaskControlLaunch
import com.liuml.apptimelimiter.TaskFocusBlockActivity
import com.liuml.apptimelimiter.TaskLimitBlockActivity
import com.liuml.apptimelimiter.TaskWarningActivity
import com.liuml.apptimelimiter.core.TaskControlWindow
import com.liuml.apptimelimiter.core.TaskControlWindowPolicy
import com.liuml.apptimelimiter.PreOpenDecisionActivity
import com.liuml.apptimelimiter.ParentAuthBootstrapActivity
import com.liuml.apptimelimiter.ParentUnlockActivity
import com.liuml.apptimelimiter.core.ActivityCallbackPolicy
import com.liuml.apptimelimiter.core.ExitActivityResumeAction
import com.liuml.apptimelimiter.core.ExitRecoveryAction
import com.liuml.apptimelimiter.core.ExitReentryPolicy
import com.liuml.apptimelimiter.core.ForceExitCooldown
import com.liuml.apptimelimiter.core.ForceExitReasonPolicy
import com.liuml.apptimelimiter.core.GateDecision
import com.liuml.apptimelimiter.core.GateOutcomePolicy
import com.liuml.apptimelimiter.core.GateRequest
import com.liuml.apptimelimiter.core.GateStage
import com.liuml.apptimelimiter.core.GroupRulePolicy
import com.liuml.apptimelimiter.core.RuntimeChangePolicy
import com.liuml.apptimelimiter.core.SegmentSettlementPolicy
import com.liuml.apptimelimiter.core.LimitBlockReason
import com.liuml.apptimelimiter.core.LimitEnforcementPolicy
import com.liuml.apptimelimiter.core.RuleDecisionSnapshot
import com.liuml.apptimelimiter.core.PerLaunchRestPolicy
import com.liuml.apptimelimiter.core.ParentControlSessionPolicy
import com.liuml.apptimelimiter.core.QuotaIncidentPolicy
import com.liuml.apptimelimiter.core.QuotaBoundaryPolicy
import com.liuml.apptimelimiter.core.QuotaKind
import com.liuml.apptimelimiter.core.RestPagePolicy
import com.liuml.apptimelimiter.core.ResumedActivityRegistry
import com.liuml.apptimelimiter.core.RuleSnapshotSelectionPolicy
import com.liuml.apptimelimiter.core.SharedCooldownPolicy
import com.liuml.apptimelimiter.core.SharedCooldownRecord
import com.liuml.apptimelimiter.core.CooldownClock
import com.liuml.apptimelimiter.core.SharedGroupSessionAction
import com.liuml.apptimelimiter.core.MirrorUsagePolicy
import com.liuml.apptimelimiter.core.MirrorFieldPolicy
import com.liuml.apptimelimiter.core.UsageMath
import com.liuml.apptimelimiter.core.UsageReportingPolicy
import com.liuml.apptimelimiter.core.UsageMilestonePolicy
import com.liuml.apptimelimiter.core.DailyUsageStatePolicy
import com.liuml.apptimelimiter.core.DirectExitExtensionPagePolicy
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.core.ProcessTerminationPolicy
import com.liuml.apptimelimiter.core.ProtectionModePolicy
import com.liuml.apptimelimiter.core.ScheduleDecision
import com.liuml.apptimelimiter.core.ScheduleBlockPolicy
import com.liuml.apptimelimiter.core.ScheduleConstraint
import com.liuml.apptimelimiter.core.ScheduleEvaluator
import com.liuml.apptimelimiter.core.RestrictionEvidenceResetPolicy
import com.liuml.apptimelimiter.core.RestrictionIncidentDeduplicator
import com.liuml.apptimelimiter.core.RestrictionUsageDisplay
import com.liuml.apptimelimiter.core.RuntimeChangeOrderingPolicy
import com.liuml.apptimelimiter.core.RuntimeEvent
import com.liuml.apptimelimiter.core.RuntimeStep
import com.liuml.apptimelimiter.core.SessionPlanPolicy
import com.liuml.apptimelimiter.core.SessionReplanPolicy
import com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy
import com.liuml.apptimelimiter.core.SessionPlanInterruptionAction
import com.liuml.apptimelimiter.core.SessionPlanInterruptionPolicy
import com.liuml.apptimelimiter.core.SessionPlanPromptPolicy
import com.liuml.apptimelimiter.core.TimeQuotePolicy
import com.liuml.apptimelimiter.core.ThemeColorPolicy
import com.liuml.apptimelimiter.core.RestrictionVisibilityDeadline
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.data.LimitEnforcementMode
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.ScheduleCodec
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ipc.RuleAccessBridgeService
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.localization.SupportedLanguage
import de.robv.android.xposed.XSharedPreferences
import java.lang.ref.WeakReference
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale
import java.util.UUID

internal class RuntimeLimiter(
    private val packageName: String,
    private val processName: String,
    private val preferences: RulePreferences,
    private val mediaPauseController: MediaPauseController,
    private val logger: HookLogger,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    // Diagnostic history only. Claims and restriction rendering still run on every evaluation.
    private val duplicateQuotaDiagnostics = RestrictionIncidentDeduplicator()
    private var controlSurfaceReporter: ControlSurfaceUsageReporter? = null
    private val controlHost = EmbeddedControlHost(mainHandler, { message ->
        activeActivity.get()?.let { diagnostic(it, event = "CONTROL_SURFACE", message = message) }
    }, ::reportControlSurface)
    private var focusPanel: com.liuml.apptimelimiter.ui.WindowRestrictionPanel? = null
    private var focusPanelActivity = WeakReference<Activity>(null)
    private var focusSessionKey = ""
    private var focusUnavailableLoggedAt = Long.MIN_VALUE
    private var unifiedGate: TargetPreOpenController? = null
    private val pomodoroDeadline = Runnable {
        val activity = currentResumedActivity()
        if (activity != null && activity.getSystemService(PowerManager::class.java)?.isInteractive != false && !exitScheduled) {
            processResumedActivity(activity, true, activity, false)
        }
    }
    private var pomodoroObserverRegistered = false
    private val pomodoroObserver = object : android.database.ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            mainHandler.removeCallbacks(pomodoroDeadline)
            mainHandler.post(pomodoroDeadline)
        }
    }
    private val processSessionId =
        "${Process.myPid()}-${SystemClock.elapsedRealtime()}-${processName.hashCode()}"
    private val resumedActivities = ResumedActivityRegistry<Activity>()
    private var activeActivity = WeakReference<Activity>(null)
    private var lastPausedActivity = WeakReference<Activity>(null)
    private var activityHandoffPending = false
    private var taskControlKey: String? = null
    private var taskControlOriginId = -1
    private var taskControlVisible = false
    private var taskRestrictionFallbackKey: String? = null
    private var windowedRestrictionKey: String? = null
    private var focusTaskFallbackKey: String? = null
    private var taskWarningClose: (() -> Unit)? = null
    private var foregroundStartedAt = NOT_RUNNING
    private var foregroundDayToken = -1
    private var processBackgroundedAtElapsedMillis = NOT_RUNNING
    private var lastForegroundPauseElapsedMillis = NOT_RUNNING
    private var recoveredPersonalRestGapMillis = 0L
    private var extensionGrantedWhileBackgrounded = false
    private var perLaunchCommittedMs = 0L
    private var personalCycleLoaded = false
    private var personalCycleOrigin = processSessionId
    private var sharedGroupSessionId = ""
    private var deniedSharedGroupExtensionRound = ""
    private var sharedGroupSessionUsedMs = 0L
    private var sharedGroupSessionSequence = 0L
    private var sharedGroupSessionFailureLogged = false
    private var sharedGroupSessionHandoffRefreshPending = false
    private var loadedRuleVersion = Long.MIN_VALUE
    private var loadedGroupVersion = Long.MIN_VALUE
    /** Control-semantic fingerprints of the rule that is currently applied in this process. */
    private var loadedRuntimeRevision = RuntimeChangePolicy.UNKNOWN_REVISION
    private var loadedGroupRuntimeRevision = 0L
    private var loadedGroupMembershipRevision = 0L
    private var loadedGroupId = ""
    private var runtimeRevisionFallbackLogged = false
    /** One `DAILY_LAUNCH_UNKNOWN` per package per process; the count refreshes on every launch. */
    private val dailyLaunchUnknownLoggedPackages = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var processExitScheduled = false
    private var visibilityExitTaskId: Int? = null
    private val guardedVisibilityExitTasks = mutableMapOf<Int, Long>()
    private var exitScheduled: Boolean
        get() = processExitScheduled || visibilityExitTaskId != null
        set(value) {
            processExitScheduled = value
            visibilityExitTaskId = null
        }
    private var hookReadyLogged = false
    private var lastRuleSummary = ""
    private var providerFailureLogged = false
    private var restrictionHostProbeAt = Long.MIN_VALUE
    /** Most recently resumed Activity: the window that owns input focus when a splash covers ours. */
    private var lastResumedActivity: WeakReference<Activity>? = null
    /** Bounded retries while the rule authority cold-starts before it can mint a break token. */
    private var breakPageTokenAttempts = 0
    private var diagnosticsEnabled = true
    private var grantedExtensionMs = 0L
    /**
     * An extension means "you may keep using it for this long", not "the daily cap is a little
     * higher". The two differ once usage already passed the cap: a 15 minute grant on top of an
     * 85 minute cap still leaves the app blocked when 160 minutes were used, so the user taps
     * again and again while the page keeps coming back.
     */
    private var extensionGraceUntilElapsedMillis = 0L
    private var extensionContinuationIdentity: String? = null
    // Previous control state of the cooldown switches, kept separately from the rule cache:
    // readRule overwrites lastLoadedRule with the new rule before applyRuntimeChange sees it.
    private var appliedCooldownEnabled: Boolean? = null
    private var appliedGroupCooldownEnabled: Boolean? = null
    private var extensionsUsedThisProcess = 0
    private var warningShownForExtensionMs = Long.MIN_VALUE
    /** Stored day token already reported as a clock rollback, so the warning logs once. */
    private var clockRollbackReportedDay = Int.MIN_VALUE
    /**
     * Wall-clock changes invalidate the daily bucket and the schedule window. Re-reading the rule
     * once per broadcast keeps that correct without adding a polling loop.
     */
    private var timeEnvironmentReceiverRegistered = false
    private val timeEnvironmentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onTimeEnvironmentChanged(intent.action.orEmpty())
        }
    }
    private var warningVibratedForExtensionMs = Long.MIN_VALUE
    private var warningBanner: TopWarningBanner? = null
    private var limitTipsDay: LocalDate? = null
    private val shownLimitTips = linkedSetOf<String>()
    private var limitTipPlanGeneration = 0L
    private data class OpenUsageTip(val message: String, var visibleUntil: Long? = null)
    private var openUsageTip: OpenUsageTip? = null
    private var openUsageBanner: TopWarningBanner? = null
    private var lastOpenUsageTipAt: Long? = null
    private val showPendingOpenUsageTip = Runnable {
        val activity = currentResumedActivity() ?: return@Runnable
        val rule = lastLoadedRule ?: return@Runnable
        val tip = openUsageTip ?: return@Runnable
        if (!rule.enabled || rule.protectionMode != ProtectionMode.XPOSED ||
            exitScheduled || blockingState != null || unifiedGate?.active == true ||
            sessionPlanDialog?.isShowing == true || parentAuthPending || warningBanner != null
        ) {
            openUsageTip = null
            return@Runnable
        }
        showOpenUsageTip(activity, rule, tip)
    }
    private var warningCountdown: Runnable? = null
    private var usageMilestoneDismiss: Runnable? = null
    private var usageMilestoneCancel: (() -> Unit)? = null
    private val usageMilestones = UsageMilestonePolicy.Tracker()
    private var usageMilestoneStartedAt = NOT_RUNNING
    private var extensionActionGeneration = 0L
    private var extensionChoiceFlow: com.liuml.apptimelimiter.ui.ExtensionChoiceFlow? = null
    private var restrictionEntryScope: RestrictionEntryScope? = null
    private var restrictionEntryPresentation = com.liuml.apptimelimiter.ui.ExtensionEntryPresentation()
    private var externalExpiredEntryScope: RestrictionEntryScope? = null
    private var endedExtensionRound = ""
    private var localExtensionRound = ""
    private class GroupEntryAttempt(val round: String)
    private var groupEntryAttempt: GroupEntryAttempt? = null
    private var localExtensionChoice: com.liuml.apptimelimiter.ui.LocalExtensionChoice? = null
    @Volatile private var existingRuleClient: android.content.ContentProviderClient? = null
    private var warningRuleClientPending = false
    private var onWarningRuleReady: ((Bundle) -> Unit)? = null
    private var lastWarningRuleClientAttempt = Long.MIN_VALUE

    private fun callConnected(method: String, extras: Bundle?): Bundle? {
        val client = existingRuleClient ?: return null
        return try {
            client.call(method, packageName, extras)
        } catch (_: android.os.RemoteException) {
            if (existingRuleClient === client) existingRuleClient = null
            runCatching { client.close() }
            null
        }
    }

    private fun automaticRuleCall(context: Context, method: String, extras: Bundle?): Bundle? =
        if (BuildConfig.MODERN_XPOSED_ENABLED) callConnected(method, extras)
        else context.contentResolver.call(RuleContract.CONTENT_URI, method, packageName, extras)
    private var pendingExtensionChoice: com.liuml.apptimelimiter.ui.ExtensionConfirmation? = null
    private var extensionActionInFlight = false
    private var sessionLaunchReported = false
    private var dailyLaunchEntryGeneration = 0L
    private var dailyLaunchCall: DailyLaunchAdmissionCall? = null
    private var dailyLaunchWait: Pair<WeakReference<Activity>, android.app.AlertDialog>? = null
    private var dailyLaunchFailedOpening: Pair<Long, DailyLaunchAdmission.Request>? = null
    private val dailyLaunchIo = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task, "TimeStop-LaunchAdmission").apply { isDaemon = true }
    }
    private var dailyLaunchAdmission: com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.Admission? = null
    private var dailyLaunchAdmissionRequest: String? = null
    private var lastHookHeartbeatAtElapsedMillis = Long.MIN_VALUE
    private val hookHeartbeatDelivery =
        com.liuml.apptimelimiter.statistics.HookHeartbeatDelivery(HOOK_STATUS_MIN_INTERVAL_MS)
    private val directHeartbeatConnection = Any()
    private var lastYieldedModeGeneration = Long.MIN_VALUE
    private var lastUiCancelledModeGeneration = Long.MIN_VALUE
    private var statsContext: Context? = null
    private var statsProviderClient: android.content.ContentProviderClient? = null
    private var statsProviderConnecting = false
    private val usageReportOutbox = com.liuml.apptimelimiter.statistics.UsageReportOutbox()
    private val pendingStatsByDay get() = usageReportOutbox.queued
    private val usageDeliveryPump = com.liuml.apptimelimiter.statistics.UsageDeliveryPump()
    private val statsProcessOutboxName by lazy {
        "$STATS_OUTBOX_PREFS.v1.${com.liuml.apptimelimiter.statistics.StatisticsLedgerPolicy.digest(processName)}"
    }
    private val pendingLimitHitsByIncident = linkedMapOf<String, PendingLimitHitEvent>()
    private var statsRetryCount = 0
    private var statsSuccessLogged = false
    private var statsFailureLogged = false
    private var statsOutboxLoaded = false
    private var statsOutboxUnreadable = false
    private var groupSegmentBaselineUsedMs = 0L
    private var groupSegmentBaselineDay = ""
    private var groupSegmentIdentity = ""
    private var loadedGroupIdentity = ""
    private var lastLoadedRule: HookRule? = null
    private var sessionPlanPromptHandled = false
    private var foregroundAdmitted = false
    private data class OpeningAdmission(val identity: String, val launchRequestId: String?)
    private var openingAdmission: OpeningAdmission? = null
    private var openingGroupRoundConfirmed = false
    private var sessionPlanRemainingMs = NOT_RUNNING
    private var sessionPlanForegroundStartedAt = NOT_RUNNING
    private var sessionPlanWarningShown = false
    private var sessionPlanWarningVibrated = false
    private var sessionPlanDialog: SessionPlanDialog? = null
    private var activeSessionPlanDialogMode: SessionPlanDialogMode? = null
    private var activeSessionPlanPromptId: String? = null
    private var sessionPlanPromptSequence = 0L
    private var completedPreOpenDecisionCount = 0L
    private var restoreReplanWarningOnResume = false
    private var sessionPlanWarningEpoch = 0L
    private var replanDraftMillis: Long? = null

    private var sessionPlanPromptAttempts = 0
    /** Last local-dialog construction failure; surfaced so "prompt failed" is never cause-less. */
    private var lastSessionPlanDialogFailure = ""
    private var activityGeneration = 0L
    private var sessionPlanPromptRunnable: Runnable? = null
    private var blockingState: BlockingState? = null
    private var blockingOverlayFallback = false
    /** Per-process fallback deadlines; created once per identity so the remaining time decays. */
    private val cooldownFallbackAnchors = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val cooldownFailureLogged = java.util.Collections.synchronizedSet(HashSet<String>())
    private val diagnosticsLock = Any()
    private var diagnosticsBuffer = com.liuml.apptimelimiter.core.HookDiagnosticsBuffer()
    private var windowRestrictionPanel: com.liuml.apptimelimiter.ui.WindowRestrictionPanel? = null
    private var windowRestrictionActivity = WeakReference<Activity>(null)
    private var windowRestrictionBusy = false
    private var windowRestrictionRefresh: Runnable? = null
    private var windowRestrictionVisibilityConfirmed = false
    private data class VerifiedDailyUsage(val millis: Long, val measuredAtMillis: Long?)
    private val restrictionDailyUsage = RestrictionUsageDisplay<VerifiedDailyUsage>()
    private val restrictionRemainingUsage = RestrictionUsageDisplay<Long>()
    private var externalBreakPageVisibilityTimeout: Runnable? = null
    private var externalBreakPageVisibilityReceiver: ResultReceiver? = null
    private var externalBreakPageVisibilityAttemptId = ""
    private var safeExitWithoutVisibleUiToken = ""
    // Token of the break page that really reached the screen; a silent exit is only legitimate
    // for that same restriction, never for a fresh one whose page failed to appear.
    private var visibleBreakPageToken = ""
    private var blindExitFallbackToken = ""
    private data class BreakVisibilityWindow(
        val scope: RestrictionVisibilityDeadline.Scope,
        val deadlineElapsed: Long,
        // The same logical opening can retry from the target task into a standalone page.
        val sharedHandoffId: String = UUID.randomUUID().toString(),
        val independentRetryUsed: Boolean = false,
    )
    private var sharedExtensionDeparture: SharedExtensionDepartureCandidate? = null
    private var externalBreakPageReentryLogged = false
    private var breakVisibilityWindow: BreakVisibilityWindow? = null
    private val incidentOccurredAtMillis = mutableMapOf<String, LocalCooldownStore.Time>()
    private var perLaunchCycleGeneration = 0L
    private var temporaryParentOverrideActive = false
    private var fallbackParentOverrideScope: FallbackParentOverrideScope? = null
    private var skipOpenUsageTipOnResume = false
    private var temporaryParentOverrideExpiresAtElapsedMillis = 0L
    private var parentAuthPending = false
    private var parentOverrideAwaitingTargetResume = false
    private var pendingActivationIdentity = Long.MIN_VALUE
    private var controlResumeCapability = ""
    private var parentAuthOriginTask = -1
    private var activationProofRefresh = Long.MIN_VALUE
    private var lastPinActivationResult = ""
    private var pendingActivationUntil = 0L
    private var pendingActivationRetry: Runnable? = null
    private var parentAuthToken = ""
    private var parentAuthReason = ""
    private var parentUnlockOffered = false
    private var parentAuthGeneration = 0L
    /** Generation whose cold start already spent its single "provider not ready" retry. */
    private var parentAuthProviderRetryGeneration = -1L
    private var parentUnlockCountdownGeneration = 0L
    private var parentAuthPoll: Runnable? = null
    private var parentAuthBootstrapPoll: Runnable? = null
    private var extensionBootstrapPoll: Runnable? = null
    private var parentOverrideExpiry: Runnable? = null
    private var parentOverrideReturnTimeout: Runnable? = null
    private var parentAuthFailureAction: (() -> Unit)? = null
    private var providerBootstrapInFlight = false
    private var providerBootstrapLastAttemptElapsed = Long.MIN_VALUE
    private var providerBridgeConnection: ServiceConnection? = null
    private var providerBootstrapTimeout: Runnable? = null
    private val providerBootstrapCallbacks = mutableListOf<(Boolean, String) -> Unit>()
    private val providerBootstrapIo = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task, "TimeStop-RuleAccess").apply { isDaemon = true }
    }

    private val deadline = Runnable { checkDeadline() }
    private val warningDeadline = Runnable { showExitWarning() }
    private val scheduleDeadline = Runnable { checkScheduleBoundary() }
    private val scheduleWarningDeadline = Runnable { showScheduleWarning() }
    private val midnightDeadline = Runnable { checkMidnightRollover() }
    private val groupUsageSync = Runnable { syncGroupUsage() }
    private val usageMilestoneDeadline = Runnable { showUsageMilestoneReminder() }
    private val statsRetry = Runnable {
        statsContext?.let(::flushUsageEvents)
    }
    private val sessionPlanDeadline = Runnable { checkSessionPlanDeadline() }
    private val sessionPlanWarningDeadline = Runnable { showSessionPlanWarning() }
    private val activityHandoffFinalize = Runnable {
        if (!activityHandoffPending || !resumedActivities.isEmpty) return@Runnable
        if (taskControlKey != null) return@Runnable
        if (extensionBootstrapPoll != null && extensionActionInFlight &&
            windowRestrictionActivity.get() === lastPausedActivity.get()) return@Runnable
        activityHandoffPending = false
        val activity = lastPausedActivity.get() ?: activeActivity.get() ?: return@Runnable
        finalizeProcessBackground(activity)
    }
    private val exitRecovery = Runnable { recoverPendingExit() }
    fun onActivityResumedFallback(activity: Activity) {
        mainHandler.post { onActivityResumed(activity) }
    }

    fun onActivityPausedFallback(activity: Activity) {
        mainHandler.post { onActivityPaused(activity) }
    }

    fun onActivityResumed(activity: Activity) {
        val taskId = activity.taskId
        if (sharedExtensionDeparture?.identity?.originalTaskId != taskId) sharedExtensionDeparture = null
        val nowElapsed = SystemClock.elapsedRealtime()
        guardedVisibilityExitTasks.entries.removeAll { it.value <= nowElapsed }
        val taskResume = ExitReentryPolicy.onTaskScopedExitResume(
            visibilityExitTaskId, taskId, guardedVisibilityExitTasks[taskId], nowElapsed,
        )
        if (taskResume == ExitReentryPolicy.TaskResume.REJECT_EXITING_TASK) {
            if (visibilityExitTaskId == taskId) {
                if (!resumedActivities.markResumed(activity)) return
                lastResumedActivity = WeakReference(activity)
                registerActivityDuringPendingExit(activity)
            }
            // Once another task is active, late Activities in the old task must not replace
            // its active host or interrupt its plan, stats, or timers.
            if (!activity.isFinishing && !activity.isDestroyed) rejectActivityDuringPendingExit(activity)
            return
        }
        val freshTaskAfterVisibilityExit = taskResume == ExitReentryPolicy.TaskResume.RECHECK_NEW_TASK
        if (freshTaskAfterVisibilityExit) {
            val oldTaskId = visibilityExitTaskId
            visibilityExitTaskId = null
            mainHandler.removeCallbacks(exitRecovery)
            diagnostic(activity, event = "EXIT_REENTRY_NEW_TASK_RECHECK",
                message = "exitingTask=$oldTaskId, resumedTask=$taskId")
        }
        val processWasForeground = !freshTaskAfterVisibilityExit && !resumedActivities.isEmpty
        val newlyRegistered = resumedActivities.markResumed(activity)
        lastResumedActivity = WeakReference(activity)
        ensureTimeEnvironmentReceiver(activity.applicationContext)
        if (!pomodoroObserverRegistered) {
            pomodoroObserverRegistered = runCatching {
                activity.applicationContext.contentResolver.registerContentObserver(
                    RuleContract.POMODORO_STATE_URI, false, pomodoroObserver,
                )
            }.isSuccess
        }
        when (ExitReentryPolicy.onActivityResumed(exitScheduled, newlyRegistered || freshTaskAfterVisibilityExit)) {
            ExitActivityResumeAction.IGNORE_DUPLICATE -> return
            ExitActivityResumeAction.REJECT_REENTRY -> {
                registerActivityDuringPendingExit(activity)
                rejectActivityDuringPendingExit(activity)
                return
            }
            ExitActivityResumeAction.CONTINUE -> Unit
        }
        if (!statsOutboxLoaded) {
            val context = activity.applicationContext
            loadStatsOutbox(context)
            if (hasPendingUsageIncrements()) {
                statsContext = context
                mainHandler.post(statsRetry)
            }
        }
        val previousActivity = activeActivity.get().takeUnless { freshTaskAfterVisibilityExit }
        val resumedDuringHandoff = !freshTaskAfterVisibilityExit && activityHandoffPending
        val returnedFromTaskRestriction = !freshTaskAfterVisibilityExit &&
            ParentControlSessionPolicy.isTaskRestrictionReturn(
                activity.taskId, taskControlOriginId, taskControlVisible, taskControlKey,
                blockingState?.token, visibleBreakPageToken,
            )
        if (taskControlOriginId == activity.taskId && taskControlVisible) {
            taskControlKey?.let(::clearTaskControl)
        }
        // Exit removes the covered task. A subsequent task must receive its own opening.
        unifiedGate?.takeUnless { it.ownsTask(activity) }?.let {
            it.cancel()
            unifiedGate = null
            sessionPlanPromptHandled = false
        }
        sessionPlanDialog?.takeIf {
            activeSessionPlanDialogMode == SessionPlanDialogMode.INITIAL && (!it.isShowing || !it.ownsTask(activity))
        }?.let {
            it.dismiss()
            sessionPlanDialog = null
            activeSessionPlanDialogMode = null
            activeSessionPlanPromptId = null
            sessionPlanPromptHandled = false
        }
        if (!processWasForeground && !resumedDuringHandoff && sessionPlanDialog == null && unifiedGate?.active != true) {
            foregroundAdmitted = false
            sessionPlanPromptHandled = false
            sessionPlanPromptAttempts = 0
            if (safeExitWithoutVisibleUiToken.isNotEmpty()) {
                safeExitWithoutVisibleUiToken = ""
                blindExitFallbackToken = ""
                breakVisibilityWindow = null
                visibleBreakPageToken = ""
            }

            discardDailyLaunchCall()
            dailyLaunchEntryGeneration++
            dailyLaunchAdmission = null
            dailyLaunchAdmissionRequest = null
            openingGroupRoundConfirmed = false
        }
        activityGeneration++
        mainHandler.removeCallbacks(activityHandoffFinalize)
        activityHandoffPending = false
        lastPausedActivity.clear()
        lastForegroundPauseElapsedMillis = NOT_RUNNING
        cancelPendingSessionPlanPrompt()
        if (previousActivity != null && previousActivity !== activity) {
            transferSessionPlanUiForActivityHandoff(previousActivity, activity)
        } else if (resumedDuringHandoff) {
            recoverDetachedSessionPlanDialog(activity)
        }
        activeActivity = WeakReference(activity)
        if (windowRestrictionActivity.get() === activity) controlHost.onResumed(activity)
        if (openUsageTip != null && openUsageBanner == null) scheduleOpenUsageTip()
        if (parentOverrideAwaitingTargetResume && isParentAuthTargetResumed(activity)) {
            activateParentOverrideAfterTargetResume(activity)
        }
        processResumedActivity(
            activity = activity,
            processWasForeground = processWasForeground,
            previousActivity = previousActivity,
            resumedDuringHandoff = resumedDuringHandoff,
            returnedFromTaskRestriction = returnedFromTaskRestriction,
        )
    }

    private fun processResumedActivity(
        activity: Activity,
        processWasForeground: Boolean,
        previousActivity: Activity?,
        resumedDuringHandoff: Boolean,
        returnedFromTaskRestriction: Boolean = false,
    ) {
        val restriction = blockingState.takeIf { returnedFromTaskRestriction }
        val previousRule = lastLoadedRule
        val rule = readRule(
            activity,
            reloadFallback = true,
            recheckOnWarmEntry = previousRule != null &&
                (!processWasForeground || previousActivity !== activity),
        )
        val probeTaskReturn = restriction != null && rule.enabled && rule.protectionMode == ProtectionMode.XPOSED &&
            restriction.ruleVersion == rule.version && restriction.groupVersion == rule.groupVersion &&
            previousRule?.protectionModeGeneration == rule.protectionModeGeneration
        val probeFallbackReturn = probeTaskReturn && previousActivity === activity &&
            previousRule?.rulesetGeneration == rule.rulesetGeneration && previousRule?.groupId == rule.groupId
        refreshTemporaryParentOverride(activity, rule, probeTaskReturn, probeFallbackReturn)
        val pendingLaunch = dailyLaunchCall
        if (pendingLaunch != null) {
            val request = pendingLaunch.request
            if (rule.protectionMode == ProtectionMode.XPOSED && rule.enabled && rule.dailyLaunchLimitEnabled &&
                !rule.groupEnabled && !temporaryParentOverrideActive && request.day == LocalDate.now() &&
                request.ruleVersion == rule.version && request.modeGeneration == rule.protectionModeGeneration &&
                request.rulesetGeneration == rule.rulesetGeneration
            ) {
                showDailyLaunchWait(activity, rule)
                return
            }
            discardDailyLaunchCall()
        }
        val failedLaunch = dailyLaunchFailedOpening
        if (failedLaunch?.first == dailyLaunchEntryGeneration && failedLaunch.second.day == LocalDate.now() &&
            failedLaunch.second.ruleVersion == rule.version && failedLaunch.second.modeGeneration == rule.protectionModeGeneration &&
            failedLaunch.second.rulesetGeneration == rule.rulesetGeneration && rule.protectionMode == ProtectionMode.XPOSED && rule.enabled && rule.dailyLaunchLimitEnabled &&
            !rule.groupEnabled && !temporaryParentOverrideActive
        ) {
            exitScheduled = true
            closeActivityUi(activity, eventPrefix = "DAILY_LAUNCH_TEMPORARY", removeTask = false)
            scheduleExitRecovery()
            return
        }
        if ((processWasForeground || resumedDuringHandoff) && previousActivity !== activity) {
            diagnostic(
                activity,
                level = "DEBUG",
                event = "ACTIVITY_HANDOFF",
                message = "进程保持前台并切换 Activity；from=${previousActivity?.javaClass?.name.orEmpty()}；to=${activity.javaClass.name}；resumed=${resumedActivities.size}",
            )
        }
        reportHookStatus(activity, rule)
        if (!hookReadyLogged) {
            hookReadyLogged = true
            diagnostic(
                activity,
                event = "HOOK_READY",
                message = "生命周期 Hook 已运行；build=${BuildConfig.LOCAL_BUILD_ID}；version=${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})；process=$processName；bits=${if (Process.is64Bit()) 64 else 32}；abi=${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}；规则来源=${rule.source}",
            )
        }

        if (rule.protectionMode != ProtectionMode.XPOSED) {
            processBackgroundedAtElapsedMillis = NOT_RUNNING
            if (lastYieldedModeGeneration != rule.protectionModeGeneration) {
                lastYieldedModeGeneration = rule.protectionModeGeneration
                diagnostic(
                    activity,
                    event = "HOOK_YIELDED_BY_MODE",
                    message = "已选择${rule.protectionMode}；LSPosed Hook 已停止计时与限制；modeGeneration=${rule.protectionModeGeneration}",
                )
            }
            unifiedGate?.cancel()
            unifiedGate = null
            controlHost.clear()
            focusSessionKey = ""
            cancelSessionPlan(dismissDialog = true, resetPrompt = true)
            if (blockingState != null) removeBlockingOverlay(activity, "保护模式已切换")
            stopTiming()
            return
        }

        // Only a fresh, same-boot snapshot may impose the temporary focus overlay.
        val nowFocus = SystemClock.elapsedRealtime()
        val boot = runCatching { android.provider.Settings.Global.getInt(activity.contentResolver,
            android.provider.Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
        val rawFocus = rule.pomodoroSnapshot
        val focusState = rawFocus?.takeIf {
            com.liuml.apptimelimiter.core.PomodoroSnapshotLeasePolicy.valid(nowFocus,
                it.snapshotConfirmedElapsed, it.snapshotConfirmedBoot, boot, it.phaseEndElapsed)
        }
        val managedForFocus = rule.enabled || rule.groupEnabled
        if (rawFocus?.active == true && focusState == null && focusUnavailableLoggedAt != rawFocus.snapshotConfirmedElapsed) {
            focusUnavailableLoggedAt = rawFocus.snapshotConfirmedElapsed
            diagnostic(activity, event = "POMODORO_STATE_UNCONFIRMED",
                message = "snapshot_expired;ordinary_rules_continue=true")
        }
        mainHandler.removeCallbacks(pomodoroDeadline)
        if (managedForFocus && focusState?.active == true) {
            val leaseEnd = com.liuml.apptimelimiter.core.PomodoroSnapshotLeasePolicy.deadline(
                focusState.snapshotConfirmedElapsed, focusState.phaseEndElapsed)
            mainHandler.postDelayed(pomodoroDeadline, (leaseEnd - nowFocus).coerceIn(1L, 5_000L))
        }
        if (focusState?.let {
                com.liuml.apptimelimiter.core.PomodoroPolicy.blocksApps(it, packageName, managedForFocus)
            } == true) {
            unifiedGate?.cancel()
            unifiedGate = null
            interruptSessionPlanDialog(activity, "pomodoro_focus_active")
            cancelPendingSessionPlanPrompt()
            removeBlockingOverlay(activity, "pomodoro_focus_active")
            freezeForegroundForOverlay(activity, rule)
            showFocusControl(activity, rule, focusState)
            return
        }
        if (focusSessionKey.isNotEmpty()) {
            controlHost.clear()
            focusPanel = null
            focusPanelActivity.clear()
            focusSessionKey = ""
        }
        sessionPlanDialog?.let { replan ->
            if (activeSessionPlanDialogMode == SessionPlanDialogMode.REPLAN) {
                if (rule.sessionReplan?.enabled == true) {
                    freezeForegroundForOverlay(activity, rule)
                    if (replan.resume(activity)) {
                        watchReplanSetting(activeSessionPlanPromptId)
                        return
                    }
                }
                sessionPlanDialog = null
                activeSessionPlanDialogMode = null
                activeSessionPlanPromptId = null
                replanDraftMillis = null
                restoreReplanWarningOnResume = sessionPlanRemainingMs != NOT_RUNNING
                replan.dismiss()
            }
        }
        if (activeSessionPlanDialogMode == SessionPlanDialogMode.INITIAL) {
            sessionPlanDialog?.let { plan ->
                freezeForegroundForOverlay(activity, rule)
                if (!plan.resume(activity)) failClosedSessionPlanPrompt(activity, rule)
                return
            }
        }
        unifiedGate?.takeIf { it.active }?.let { gate ->
            if (!rule.enabled || !gate.matches(rule.version, rule.groupId, rule.groupVersion, rule.protectionModeGeneration)) {
                gate.cancel()
                unifiedGate = null
                sessionPlanPromptHandled = false
            } else {
                freezeForegroundForOverlay(activity, rule)
                gate.resume(activity)
                return
            }
        }
        val ruleSummary = "${rule.protectionMode}/${rule.protectionModeGeneration}/${rule.enabled}/${rule.sessionPlanningEnabled}/${rule.dailyEnabled}/${rule.dailyLimitMillis}/${rule.systemTodayUsedMillis}/${rule.systemUsageMeasuredAtElapsedMillis}/${rule.systemUsagePending}/${rule.perLaunchEnabled}/${rule.perLaunchLimitMillis}/${rule.groupEnabled}/${rule.groupId}/${rule.groupDailyEnabled}/${rule.groupDailyLimitMillis}/${rule.groupTodayUsedMillis}/${rule.groupPerLaunchEnabled}/${rule.groupPerLaunchLimitMillis}/${rule.groupScheduleEnabled}/${rule.groupScheduleMode}/${ScheduleCodec.encode(rule.groupScheduleWindows)}/${rule.groupCooldownEnabled}/${rule.groupCooldownMillis}/${rule.groupVersion}/${rule.scheduleEnabled}/${rule.scheduleMode}/${ScheduleCodec.encode(rule.scheduleWindows)}/${rule.cooldownEnabled}/${rule.cooldownMillis}/${rule.version}/${rule.exitWarningEnabled}/${rule.fullScreenExitWarningEnabled}/${rule.exitWarningVibrationEnabled}/${rule.languageMode}/${rule.themeMode}/${rule.themeColor}/${rule.timeQuotesEnabled}/${rule.builtInTimeQuotesEnabled}/${TimeQuotePolicy.encode(rule.customTimeQuotes)}/${rule.extensionMillis}/${rule.limitEnforcementMode}/${rule.diagnosticsEnabled}/${rule.source}"
        if (lastRuleSummary != ruleSummary) {
            lastRuleSummary = ruleSummary
            diagnostic(
                activity,
                event = "RULE_READ",
                message = "enabled=${rule.enabled}, sessionPlanning=${rule.sessionPlanningEnabled}, daily=${rule.dailyEnabled}/${rule.dailyLimitMillis / 1000}s, systemToday=${rule.systemTodayUsedMillis / 1000.0}s/pending=${rule.systemUsagePending}, perLaunch=${rule.perLaunchEnabled}/${rule.perLaunchLimitMillis / 1000}s, group=${rule.groupEnabled}/${rule.groupName}/daily=${rule.groupDailyEnabled}/${rule.groupTodayUsedMillis / 1000.0}s/${rule.groupDailyLimitMillis / 1000}s/perLaunch=${rule.groupPerLaunchEnabled}/${rule.groupPerLaunchLimitMillis / 1000}s/schedule=${rule.groupScheduleEnabled}/${rule.groupScheduleMode}/${rule.groupScheduleWindows.size}/cooldown=${rule.groupCooldownEnabled}/${rule.groupCooldownMillis / 1000}s, schedule=${rule.scheduleEnabled}/${rule.scheduleMode}/${rule.scheduleWindows.size}, cooldown=${rule.cooldownEnabled}/${rule.cooldownMillis / 1000}s, warning=${rule.exitWarningEnabled}/${rule.fullScreenExitWarningEnabled}/${rule.exitWarningVibrationEnabled}, language=${rule.languageMode}, extension=${rule.extensionMillis / 1000}s, enforcement=${rule.limitEnforcementMode}, source=${rule.source}",
            )
        }

        if (!rule.enabled) {
            processBackgroundedAtElapsedMillis = NOT_RUNNING
            cancelSessionPlan(dismissDialog = true, resetPrompt = true)
            if (blockingState != null) {
                removeBlockingOverlay(activity, "规则已关闭")
            }
            stopTiming()
            return
        }

        applyRuntimeChange(activity, rule)
        restorePersonalCycle(activity, rule)
        if (rule.source == "provider") syncOpeningExtensionDenial(activity, rule)
        recoverPersonalExtensionReceipt(activity, rule)
        val restSettled = completeRestCycleIfNeeded(activity, rule, recoverFromStore = true)
        val wasBackgrounded = processBackgroundedAtElapsedMillis != NOT_RUNNING
        if (restSettled) {
            processBackgroundedAtElapsedMillis = NOT_RUNNING
            recoveredPersonalRestGapMillis = 0L
            extensionGrantedWhileBackgrounded = false
        } else {
            startNewPerLaunchCycleAfterRestIfNeeded(activity, rule)
        }
        if (wasBackgrounded) savePersonalCycle(activity, rule)
        if (rule.groupPerLaunchEnabled &&
            (!processWasForeground || sharedGroupSessionId.isBlank() || !openingGroupRoundConfirmed)) {
            openingGroupRoundConfirmed = syncGroupPerLaunchSession(
                activity, rule, SharedGroupSessionAction.ENTER,
                sameTaskHandoffResume = resumedDuringHandoff && previousActivity === activity,
            )
        }
        restoreOpeningAdmission(activity, rule, !rule.groupPerLaunchEnabled || openingGroupRoundConfirmed)
        val extensionOpening = if (!rule.groupPerLaunchEnabled || openingGroupRoundConfirmed) {
            restoreRoundExtension(activity, rule)
        } else null
        val resumingExtension = extensionOpening != null
        val resumingSameOpening = extensionOpening == ExtensionOpening.SAME_OPENING
        if (!resumingExtension && extensionRound(rule).isBlank()) {
            syncFreePageExtension(activity)
        }

        var launchStatsPersisted = true
        if (!sessionLaunchReported) {
            launchStatsPersisted = recordUsageEvent(
                activity = activity,
                durationMillis = 0L,
                launchIncrement = if (rule.usageStatsEnabled && !resumingExtension) 1 else 0,
                limitHitIncrement = 0,
            )
            sessionLaunchReported = true
            lastHookHeartbeatAtElapsedMillis = SystemClock.elapsedRealtime()
        } else {
            val heartbeatElapsed = SystemClock.elapsedRealtime()
            if (
                lastHookHeartbeatAtElapsedMillis == Long.MIN_VALUE ||
                heartbeatElapsed - lastHookHeartbeatAtElapsedMillis >=
                HOOK_HEARTBEAT_MIN_INTERVAL_MS
            ) {
                recordUsageEvent(
                    activity = activity,
                    durationMillis = 0L,
                    launchIncrement = 0,
                    limitHitIncrement = 0,
                )
                lastHookHeartbeatAtElapsedMillis = heartbeatElapsed
            }
        }

        val parentControlActive = ParentControlSessionPolicy.ownsSessionUi(
            authenticationPending = parentAuthPending,
            overrideAwaitingResume = parentOverrideAwaitingTargetResume,
            overrideActive = temporaryParentOverrideActive,
        )
        if (temporaryParentOverrideActive && blockingState != null) {
            removeBlockingOverlay(activity, "window_parent_override_active")
        }
        val needsDirectLaunchAdmission = !parentControlActive && rule.enabled && rule.dailyLaunchLimitEnabled &&
            !rule.preOpenGateEnabled && !rule.groupEnabled && !resumingExtension && !foregroundAdmitted && !hasDailyLaunchAdmission(rule)
        if (!parentControlActive) {
            if (
                enforceBlockingConditions(
                    activity = activity,
                    rule = rule,
                    openedDuringBlockedTime = true,
                    launchStatsPersisted = launchStatsPersisted,
                    deferDailyLaunchAdmission = needsDirectLaunchAdmission || resumingSameOpening,
                )
            ) return
        }

        if (resumingSameOpening) extensionContinuationIdentity = openingIdentity(rule)
        if (extensionOpening != null && !foregroundAdmitted) {
            foregroundAdmitted = true
            sessionPlanPromptHandled = true
            diagnostic(activity, event = "EXTENSION_OPENING_RESUMED",
                message = "cycle=$perLaunchCycleGeneration, deadlineElapsedMs=$extensionGraceUntilElapsedMillis, " +
                    "source=${extensionOpening.name}")
        }
        if (needsDirectLaunchAdmission) {
            val requestId = "$processSessionId:$perLaunchCycleGeneration:${LocalDate.now().toEpochDay().toString(36)}:" +
                "${rule.version.toString(36)}:${rule.protectionModeGeneration.toString(36)}:${rule.rulesetGeneration.toString(36)}"
            startDailyLaunchAdmission(activity, rule, requestId) { host, admittedRule ->
                rememberOpeningAdmission(admittedRule)
                processResumedActivity(host, true, host, false)
            }
            return
        }

        if (!rule.enabled) {
            stopTimingCallbacks()
            dismissWarning(resetForCurrentLimit = true)
            dismissScheduleWarning()
            groupSegmentIdentity = ""
            groupSegmentBaselineDay = ""
            groupSegmentBaselineUsedMs = 0L
        }
        if (!parentControlActive && rule.preOpenGateEnabled && !foregroundAdmitted) {
            // Hold the opening before a foreground timer or in-app Activity handoff can admit it.
            if (!sessionPlanPromptHandled && sessionPlanPromptRunnable == null) {
                showSessionPlanPrompt(activity, rule, SessionPlanDialogMode.INITIAL)
            }
            return
        }
        foregroundAdmitted = true
        val startedNow = rule.enabled && foregroundStartedAt == NOT_RUNNING
        if (startedNow) {
            foregroundStartedAt = SystemClock.elapsedRealtime()
            usageMilestoneStartedAt = foregroundStartedAt
            foregroundDayToken = dayToken()
        }
        val remainingMs = if (rule.enabled) {
            if (rule.dailyEnabled) syncSystemDailyBaseline(activity, rule)
            if (startedNow || groupSegmentIdentity != rule.groupIdentity()) {
                updateGroupSegmentBaseline(rule)
            }
            if (rule.hasTimedQuota()) {
                if (parentControlActive) {
                    thresholdStatus(activity, rule).remainingMillis
                } else {
                    scheduleDeadline(activity, rule)
                }
            } else {
                null
            }
        } else {
            foregroundStartedAt = NOT_RUNNING
            foregroundDayToken = -1
            null
        }
        if (exitScheduled || blockingState != null) return
        val scheduleRemainingMs = if (
            rule.enabled && !exitScheduled && !parentControlActive
        ) {
            scheduleScheduleBoundary(activity, rule)
        } else {
            null
        }
        if (rule.enabled && !exitScheduled) scheduleMidnightRollover(rule)
        if (rule.enabled && !exitScheduled) scheduleGroupUsageSync(rule)
        if (rule.enabled && !exitScheduled && !parentControlActive) {
            scheduleUsageMilestoneReminder(activity, rule)
        }
        if (startedNow && !exitScheduled) {
            diagnostic(
                activity,
                event = "TIMER_START",
                message = buildString {
                    append("开始前台计时；cycle=$perLaunchCycleGeneration")
                    remainingMs?.let { append("，最早时长阈值剩余=${it / 1000.0}s") }
                    scheduleRemainingMs?.let { append("，时段边界剩余=${it / 1000.0}s") }
                },
            )
        }
        if (!processWasForeground && !resumedDuringHandoff && !parentAuthPending && !parentOverrideAwaitingTargetResume && !skipOpenUsageTipOnResume) {
            if (!temporaryParentOverrideActive) maybeShowReductionReminder(activity, rule)
            maybeShowOpenUsageTip(activity, rule, if (temporaryParentOverrideActive)
                temporaryParentOverrideExpiresAtElapsedMillis - SystemClock.elapsedRealtime() else remainingMs)
        }
        skipOpenUsageTipOnResume = false
        if (parentControlActive) {
            suspendSessionPlanForParentOverride(activity, "parent_control_active_on_resume")
            return
        }
        if (!exitScheduled) resumeSessionPlan(activity, rule)
    }

    private fun maybeShowReductionReminder(activity: Activity, rule: HookRule) {
        val p = rule.dailyReductionPlan ?: return
        if (!rule.dailyEnabled || !rule.enabled || rule.groupId.isNotEmpty() || warningBanner != null ||
            sessionPlanDialog?.isShowing == true || blockingState != null || exitScheduled || !p.notifyChanges) return
        val claimed = runCatching {
            val response = runCatching { automaticRuleCall(activity, "claim_daily_reduction_reminder", null) }.getOrNull()
            if (response != null && !response.getBoolean(RuleContract.KEY_OK, false)) false
            else LocalDailyReductionStore(activity).use { it.claimReminder(p) }
        }.getOrDefault(false)
        if (!claimed) return
        val banner = runCatching { TopWarningBanner.attach(activity,
            WarningBannerKind.USAGE_MILESTONE, hookText(activity, rule, "额度已递减", "Allowance reduced"),
            com.liuml.apptimelimiter.core.DailyReductionPolicy.reminder(p, isEnglish(activity, rule)),
            1L, 1L, themeMode = rule.themeMode, themeColor = rule.themeColor) }.getOrNull() ?: return
        warningBanner = banner
        mainHandler.postDelayed({ if (warningBanner === banner) dismissBanner(WarningBannerKind.USAGE_MILESTONE) }, 5_000L)
    }

    private fun maybeShowOpenUsageTip(activity: Activity, rule: HookRule, remaining: Long?) {
        if (!rule.enabled || warningBanner != null) return
        if (!com.liuml.apptimelimiter.core.OpenUsageTipPolicy.mayShow(SystemClock.elapsedRealtime(), lastOpenUsageTipAt)) return
        val label = runCatching { activity.packageManager.getApplicationLabel(activity.applicationInfo).toString() }
            .getOrDefault(packageName)
        val message = com.liuml.apptimelimiter.core.OpenUsageTipPolicy.message(label,
            if (rule.systemUsagePending) null else authoritativeDailyTotalMillis(activity, rule, activeSegmentMillisForToday()), remaining,
            temporaryParentOverrideActive, isEnglish(activity, rule))
        if (message.isBlank()) return
        openUsageTip = OpenUsageTip(message)
        scheduleOpenUsageTip()
    }

    private fun scheduleOpenUsageTip() {
        mainHandler.removeCallbacks(showPendingOpenUsageTip)
        mainHandler.postDelayed(showPendingOpenUsageTip, com.liuml.apptimelimiter.core.OpenUsageTipPolicy.HOST_SETTLE_MILLIS)
    }

    private fun showOpenUsageTip(activity: Activity, rule: HookRule, tip: OpenUsageTip) {
        if (tip.visibleUntil?.let { it <= SystemClock.elapsedRealtime() } == true) {
            openUsageTip = null
            return
        }
        val started = foregroundStartedAt
        val day = LocalDate.now()
        if (tip.visibleUntil == null) {
            providerBootstrapIo.execute {
                val claimed = runCatching {
                    automaticRuleCall(activity, RuleContract.METHOD_CLAIM_OPEN_USAGE_TIP, null)
                        ?.getBoolean(RuleContract.KEY_OK, false) == true
                }.getOrDefault(false)
                mainHandler.post {
                    if (openUsageTip !== tip) return@post
                    if (!claimed || started != foregroundStartedAt || day != LocalDate.now() ||
                        !canShowUsageBanner(activity)) {
                        openUsageTip = null
                        return@post
                    }
                    val now = SystemClock.elapsedRealtime()
                    lastOpenUsageTipAt = now
                    tip.visibleUntil = now + com.liuml.apptimelimiter.core.OpenUsageTipPolicy.DISPLAY_MILLIS
                    showOpenUsageTip(activity, rule, tip)
                }
            }
            return
        }
        val banner = runCatching { TopWarningBanner.attach(activity = activity,
            kind = WarningBannerKind.USAGE_MILESTONE,
            title = hookText(activity, rule, "使用时间", "Usage time"), message = tip.message,
            remainingMillis = 1L, maxProgressMillis = 1L, fullScreen = false,
            themeMode = rule.themeMode, themeColor = rule.themeColor, quote = null) }.getOrNull()
        if (banner == null) {
            openUsageTip = null
            return
        }
        warningBanner = banner
        openUsageBanner = banner
        awaitBannerVisibility(
            activity,
            banner,
            WarningBannerKind.USAGE_MILESTONE,
            notVisibleEvent = "OPEN_USAGE_TIP_NOT_VISIBLE",
            onVisible = {
                val now = SystemClock.elapsedRealtime()
                val deadline = tip.visibleUntil ?: return@awaitBannerVisibility
                diagnostic(activity, event = "OPEN_USAGE_TIP_SHOWN", message = "visible=true")
                usageMilestoneDismiss = Runnable {
                    if (warningBanner === banner) dismissBanner(WarningBannerKind.USAGE_MILESTONE)
                }.also { mainHandler.postDelayed(it, (deadline - now).coerceAtLeast(0L)) }
            },
        )
    }

    private fun registerActivityDuringPendingExit(activity: Activity) {
        activityGeneration++
        mainHandler.removeCallbacks(activityHandoffFinalize)
        activityHandoffPending = false
        lastPausedActivity.clear()
        cancelPendingSessionPlanPrompt()
        activeActivity = WeakReference(activity)
    }

    private fun rejectActivityDuringPendingExit(activity: Activity) {
        val component = activity.componentName?.flattenToShortString().orEmpty()
        val referrerHost = runCatching { activity.referrer?.host.orEmpty() }.getOrDefault("")
        diagnostic(
            activity,
            level = "WARN",
            event = "EXIT_REENTRY_DETECTED",
            message = "退出处理中检测到新 Activity，已再次关闭且不重复统计；task=${activity.taskId}；activity=${activity.javaClass.name}；component=$component；action=${activity.intent?.action.orEmpty()}；referrer=$referrerHost；process=$processName；pid=${Process.myPid()}",
        )
        closeActivityUi(activity, eventPrefix = "EXIT_REENTRY")
    }

    fun onActivityPaused(activity: Activity) {
        val pausedAt = SystemClock.elapsedRealtime()
        controlHost.onPaused(activity)
        unifiedGate?.pause(activity)
        sessionPlanDialog?.pause(activity)
        if (dailyLaunchWait?.first?.get() === activity) {
            dailyLaunchWait?.second?.dismiss()
            dailyLaunchWait = null
        }
        if (!resumedActivities.markPaused(activity)) return
        if (resumedActivities.isEmpty) lastForegroundPauseElapsedMillis = pausedAt
        if (windowRestrictionActivity.get() === activity) {
            // Keep the active opportunity through the handoff grace. Finalization closes an
            // opened choice only if the whole target process actually went to the background.
            if (!resumedActivities.isEmpty) {
                detachBlockingOverlay()
            } else if (extensionActionInFlight) {
                diagnostic(activity, event = "EXTENSION_SURFACE_RETAINED",
                    message = "token=${blockingState?.token}; providerRecovery=${extensionBootstrapPoll != null}")
            }
        }
        if (!resumedActivities.isEmpty) {
            if (activeActivity.get() === activity) {
                resumedActivities.anyOrNull()?.let { activeActivity = WeakReference(it) }
            }
            diagnostic(
                activity,
                level = "DEBUG",
                event = "ACTIVITY_HANDOFF",
                message = "Activity 已暂停但进程内仍有 resumed Activity；remaining=${resumedActivities.size}",
            )
            return
        }
        lastPausedActivity = WeakReference(activity)
        mainHandler.removeCallbacks(pomodoroDeadline)
        activityHandoffPending = true
        mainHandler.removeCallbacks(activityHandoffFinalize)
        mainHandler.postDelayed(activityHandoffFinalize, ACTIVITY_HANDOFF_GRACE_MS)
    }

    private fun finalizeProcessBackground(activity: Activity) {
        if (!resumedActivities.isEmpty) return
        if (unifiedGate?.active == true || sessionPlanDialog?.ownsTaskHandoff == true) return
        discardDailyLaunchCall()
        if (sessionPlanDialog != null && activeSessionPlanDialogMode == SessionPlanDialogMode.REPLAN) {
            // Replanning owns the same frozen plan across Home, rotation and manager handoff.
            sessionPlanDialog?.pause(activity)
            return
        }
        if (sessionPlanDialog != null) cancelSessionPlan(dismissDialog = true, resetPrompt = true)
        if (parentAuthPending || parentOverrideAwaitingTargetResume) {
            diagnostic(
                activity,
                event = "PARENT_AUTH_BACKGROUND_DEFERRED",
                message = "家长验证或返回目标应用正在进行，保留目标会话",
            )
            return
        }
        val screenInteractive = activity.getSystemService(PowerManager::class.java)
            ?.isInteractive != false
        if (!BuildConfig.MODERN_XPOSED_ENABLED) {
            revokeTemporaryParentOverride(
                activity,
                if (screenInteractive) "process_background" else "screen_off",
            )
        } else if (temporaryParentOverrideActive) {
            diagnostic(
                activity,
                event = "TEMPORARY_OVERRIDE_PRESERVED_IN_BACKGROUND",
                message = "Modern 定时放行保留到固定截止时间；session=$processSessionId, expiresAtElapsed=$temporaryParentOverrideExpiresAtElapsedMillis",
            )
        }
        parentUnlockOffered = false
        pauseSessionPlan(activity)
        val extensionWasOpen = extensionChoiceFlow?.ended == false
        extensionChoiceFlow?.closeOnDeparture()
        val endedRound = extensionChoiceFlow?.takeIf { extensionWasOpen && it.ended }?.session
        // Covering this Activity is part of showing a same-task page. Keep waiting for its
        // actual visibility (or the deadline) when the target's foreground handoff settles.
        detachBlockingOverlay(keepExternalVisibility = true)
        val rule = readRule(activity, reloadFallback = true)
        val sharedDeparture = sharedExtensionDeparture.also { sharedExtensionDeparture = null }?.let { candidate ->
            val rejection = candidate.rejection(activity.taskId, rule.groupId, sharedGroupSessionId,
                blockingState?.token, perLaunchCycleGeneration, lastForegroundPauseElapsedMillis)
                ?: "authority_changed".takeUnless {
                    candidate.identity.authorityIdentity == "${rule.version}|${rule.groupVersion}|${rule.protectionModeGeneration}"
                }
            diagnostic(activity, event = "SHARED_EXTENSION_LEAVE_CANDIDATE", message = "reason=${rejection ?: "matched"}")
            candidate.identity.takeIf { rejection == null }
        }
        if (endedRound != null) claimEndedExtensionCooldown(activity, rule, endedRound)
        val segmentMs = if (foregroundStartedAt == NOT_RUNNING) 0L else activeSegmentMillis()
        if (foregroundStartedAt != NOT_RUNNING) {
            commitActiveSegment(activity, rule, leaveGroupSession = true, sharedDeparture = sharedDeparture)
        } else if (rule.groupPerLaunchEnabled && sharedGroupSessionId.isNotBlank()) {
            syncGroupPerLaunchSession(activity, rule, SharedGroupSessionAction.LEAVE, sharedDeparture = sharedDeparture)
        }
        processBackgroundedAtElapsedMillis = lastForegroundPauseElapsedMillis.takeIf { it > 0L }
            ?: SystemClock.elapsedRealtime()
        savePersonalCycle(activity, rule, persistDepartedAdmission = true)
        mainHandler.removeCallbacks(showPendingOpenUsageTip)
        openUsageTip = null
        if (openUsageBanner != null) dismissBanner(WarningBannerKind.USAGE_MILESTONE)
        activeActivity.clear()
        lastPausedActivity.clear()
        mainHandler.removeCallbacks(deadline)
        mainHandler.removeCallbacks(warningDeadline)
        mainHandler.removeCallbacks(scheduleDeadline)
        mainHandler.removeCallbacks(scheduleWarningDeadline)
        mainHandler.removeCallbacks(midnightDeadline)
        mainHandler.removeCallbacks(groupUsageSync)
        mainHandler.removeCallbacks(usageMilestoneDeadline)
        foregroundDayToken = -1
        usageMilestoneStartedAt = NOT_RUNNING
        usageMilestones.clear()
        dismissBanner(WarningBannerKind.USAGE_MILESTONE)
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        warningShownForExtensionMs = Long.MIN_VALUE
        sessionPlanWarningShown = false
        if (rule.enabled && segmentMs >= LOGGABLE_SEGMENT_MS) {
            diagnostic(
                activity,
                event = "TIMER_PAUSE",
                message = "进程进入后台；本段=${segmentMs / 1000.0}s，${usageSummary(activity, rule)}",
            )
        }
    }

    private fun currentResumedActivity(): Activity? {
        val activity = activeActivity.get() ?: return null
        return activity.takeIf {
            resumedActivities.contains(it) && !it.isFinishing && !it.isDestroyed
        }
    }

    private fun resumeSessionPlan(activity: Activity, rule: HookRule) {
        if (ParentControlSessionPolicy.ownsSessionUi(
                authenticationPending = parentAuthPending,
                overrideAwaitingResume = parentOverrideAwaitingTargetResume,
                overrideActive = temporaryParentOverrideActive,
            )
        ) {
            suspendSessionPlanForParentOverride(activity, "override_controls_session")
            return
        }
        if (blockingState != null) {
            suppressSessionPlanForBlock(activity, blockingState?.reason)
            return
        }
        if (!rule.preOpenGateEnabled) {
            cancelSessionPlan(dismissDialog = true, resetPrompt = true)
            return
        }
        if (restoreReplanWarningOnResume) {
            restoreReplanWarningOnResume = false
            if (sessionPlanRemainingMs != NOT_RUNNING) {
                sessionPlanWarningShown = false
                sessionPlanForegroundStartedAt = SystemClock.elapsedRealtime()
                scheduleSessionPlan(activity, rule)
                diagnostic(
                    activity,
                    event = "SESSION_PLAN_REPLAN_RESTORED",
                    message = "重新计划弹窗被非用户操作中断，已恢复原计划和到期提醒；remaining=${sessionPlanRemainingMillis() / 1000.0}s",
                )
                return
            }
        }
        if (sessionPlanRemainingMs != NOT_RUNNING) {
            if (sessionPlanRemainingMillis() <= 0L) {
                expireSessionPlan(activity, rule)
                return
            }
            sessionPlanForegroundStartedAt = SystemClock.elapsedRealtime()
            scheduleSessionPlan(activity, rule)
            return
        }

    }

    /**
     * Parent verification and a temporary override own the current session UI. Preserve a running
     * plan's remaining duration so it can resume only if the permanent restriction later clears,
     * but never let a prompt, warning, or stale plan deadline compete with the PIN flow.
     */
    private fun suspendSessionPlanForParentOverride(activity: Activity, phase: String) {
        val hadPendingPrompt = sessionPlanPromptRunnable != null
        val hadDialog = sessionPlanDialog?.isShowing == true || activeSessionPlanDialogMode != null
        val hadWarning = isBannerShowing(WarningBannerKind.SESSION_PLAN)
        val hadRunningPlan = sessionPlanRemainingMs != NOT_RUNNING
        cancelPendingSessionPlanPrompt()
        sessionPlanDialog?.dismiss()
        sessionPlanDialog = null
        activeSessionPlanDialogMode = null
        activeSessionPlanPromptId = null
        restoreReplanWarningOnResume = false
        mainHandler.removeCallbacks(sessionPlanDeadline)
        mainHandler.removeCallbacks(sessionPlanWarningDeadline)
        if (hadRunningPlan && sessionPlanForegroundStartedAt != NOT_RUNNING) {
            sessionPlanRemainingMs = sessionPlanRemainingMillis()
            sessionPlanForegroundStartedAt = NOT_RUNNING
        }
        dismissSessionPlanWarning()
        val promptWasUnhandled = !sessionPlanPromptHandled
        sessionPlanPromptHandled = true

        if (hadPendingPrompt || hadDialog || hadWarning || hadRunningPlan || promptWasUnhandled) {
            diagnostic(
                activity,
                event = "SESSION_PLAN_SUPPRESSED_PARENT_OVERRIDE",
                message = "PIN 验证或临时放行期间本次计划让位；phase=$phase, running=$hadRunningPlan",
            )
        }
    }

    private fun transferSessionPlanUiForActivityHandoff(from: Activity, to: Activity) {
        if (openUsageBanner != null) {
            val tip = openUsageTip
            dismissBanner(WarningBannerKind.USAGE_MILESTONE)
            openUsageTip = tip
        }
        warningBanner?.let { banner ->
            diagnostic(
                to,
                level = "DEBUG",
                event = "BANNER_HANDOFF_BEGIN",
                message = "kind=${banner.kind}；from=${from.javaClass.name}；to=${to.javaClass.name}；snapshot=${banner.visibilitySnapshot().describe()}",
            )
        }
        if (sessionPlanDialog != null) sessionPlanDialog?.pause(from)
        else interruptSessionPlanDialog(
            activity = to,
            reason = "activity_handoff:${from.javaClass.name}->${to.javaClass.name}",
        )
        if (warningBanner != null) {
            val warningKind = warningBanner?.kind
            dismissWarning(resetForCurrentLimit = false)
            dismissScheduleWarning()
            dismissSessionPlanWarning()
            diagnostic(
                to,
                level = "DEBUG",
                event = "ACTIVITY_HANDOFF",
                message = "Activity 交接，提醒将在新页面按剩余时间恢复；kind=$warningKind",
            )
        }
    }

    private fun recoverDetachedSessionPlanDialog(activity: Activity) {
        if (activeSessionPlanDialogMode == null) return
        if (sessionPlanDialog?.isShowing == true) return
        interruptSessionPlanDialog(
            activity,
            reason = "dialog_detached_on_resume",
        )
    }

    private fun interruptSessionPlanDialog(activity: Activity, reason: String) {
        val interruptedMode = activeSessionPlanDialogMode ?: return
        val promptId = activeSessionPlanPromptId.orEmpty()
        if (interruptedMode == SessionPlanDialogMode.REPLAN) replanDraftMillis = sessionPlanDialog?.draftMillis()
        sessionPlanDialog?.dismiss()
        sessionPlanDialog = null
        activeSessionPlanDialogMode = null
        activeSessionPlanPromptId = null
        val action = SessionPlanInterruptionPolicy.resolve(
            isReplanPrompt = interruptedMode == SessionPlanDialogMode.REPLAN,
            hasRunningPlan = sessionPlanRemainingMs != NOT_RUNNING,
        )
        restoreReplanWarningOnResume =
            action == SessionPlanInterruptionAction.RESTORE_PLAN_WARNING
        diagnostic(
            activity,
            event = "SESSION_PLAN_PROMPT_INTERRUPTED",
            message = "mode=$interruptedMode；promptId=$promptId；host=${activity.javaClass.name}；reason=$reason；action=$action",
        )
    }

    private fun pauseSessionPlan(activity: Activity) {
        cancelPendingSessionPlanPrompt()
        sessionPlanDialog?.let { it.pause(activity); return }
        interruptSessionPlanDialog(activity, reason = "process_background")
        if (sessionPlanRemainingMs == NOT_RUNNING || sessionPlanForegroundStartedAt == NOT_RUNNING) {
            return
        }
        sessionPlanRemainingMs = sessionPlanRemainingMillis()
        sessionPlanForegroundStartedAt = NOT_RUNNING
        mainHandler.removeCallbacks(sessionPlanDeadline)
        mainHandler.removeCallbacks(sessionPlanWarningDeadline)
        dismissSessionPlanWarning()
        diagnostic(
            activity,
            event = "SESSION_PLAN_PAUSED",
            message = "进程内已无 resumed Activity，计划暂停；remaining=${sessionPlanRemainingMs / 1000.0}s",
        )
    }

    private fun showSessionPlanPrompt(
        activity: Activity,
        rule: HookRule,
        mode: SessionPlanDialogMode,
        allowHandledInitialRetry: Boolean = false,
        replanFeedback: String? = null,
    ) {
        if (!guardXposedUiMode(activity, rule, "session_plan_prompt")) return
        if (exitScheduled || blockingState != null || sessionPlanDialog?.isShowing == true || unifiedGate?.active == true) return
        if (
            activity !== activeActivity.get() ||
            !resumedActivities.contains(activity) ||
            activityHandoffPending ||
            activity.isFinishing ||
            activity.isDestroyed
        ) {
            return
        }
        if (mode == SessionPlanDialogMode.INITIAL) {
            if (foregroundAdmitted || (sessionPlanPromptHandled && !allowHandledInitialRetry)) return
        }
        val promptId = "$processSessionId:${++sessionPlanPromptSequence}:$mode"
        activeSessionPlanDialogMode = mode
        activeSessionPlanPromptId = promptId
        val gateWaitSeconds = PreOpenDecisionGatePolicy.waitSeconds(
            PreOpenDecisionGatePolicy.Config(
                sessionPlanningEnabled = rule.sessionPlanningEnabled,
                preOpenWaitEnabled = rule.preOpenWaitEnabled,
                preOpenWaitSeconds = rule.preOpenWaitSeconds,
                escalationEnabled = rule.preOpenWaitEscalationEnabled,
                stepSeconds = rule.preOpenWaitStepSeconds,
                maxWaitSeconds = rule.preOpenWaitMaxSeconds,
                allowSkip = rule.preOpenSkipAllowed,
            ),
            // Only the provider escalates the wait; a local copy would be a shadow policy that
            // grows every time the user reopens the app even if the provider disagrees.
            priorOpenCount = 0L,
        )
        val gateQuota = thresholdStatus(activity, rule)
        if (mode == SessionPlanDialogMode.INITIAL) {
            val mediaResult = runCatching { mediaPauseController.pauseForPreOpenGate() }.getOrNull()
            diagnostic(
                activity,
                event = "PRE_OPEN_GATE_MEDIA_PAUSED",
                message = mediaResult?.let {
                    "tracked=${it.trackedPlayers};paused=${it.pausedPlayers};webViews=${it.webViewsSignaled}"
                } ?: "pause_failed",
            )
        }
        val gateUsageLines = controlUsageLines(activity, rule)
        if (mode == SessionPlanDialogMode.INITIAL) {
            diagnostic(activity, event = "PRE_OPEN_GATE_REQUESTED",
                message = "cycle=$perLaunchCycleGeneration;systemUsagePending=${rule.systemUsagePending}")
            diagnostic(activity, event = "PRE_OPEN_WAIT_SOURCE",
                message = "source=local;waitedMs=${gateWaitSeconds * 1_000L};promptId=$promptId")
        }
        if (mode == SessionPlanDialogMode.INITIAL) {
            freezeForegroundForOverlay(activity, rule)
            if (!requiresPreOpenAuthority(activity, rule, trace = true)) {
                sessionPlanPromptHandled = true
                sessionPlanPromptAttempts = 0
                diagnostic(activity, event = "PRE_OPEN_CONTROL", message = "presentation=local_plan")
                if (!showLocalSessionPlanDialog(activity, rule, mode, gateWaitSeconds, promptId, gateUsageLines,
                        degradedReason = if (rule.source == "provider") null else rule.source)) failClosedSessionPlanPrompt(activity, rule)
                return
            }
            val identity = com.liuml.apptimelimiter.core.ControlSessionIdentity(packageName, "$processSessionId:gate:$sessionPlanPromptSequence",
                rule.version, rule.groupId, rule.groupVersion, rule.protectionModeGeneration)
            lateinit var gate: TargetPreOpenController
            fun callbackIsCurrent(current: Activity) =
                unifiedGate === gate && current === currentResumedActivity() && !exitScheduled && !foregroundAdmitted
            fun abandonStaleCallback() {
                if (unifiedGate !== gate || exitScheduled || foregroundAdmitted) return
                unifiedGate = null
                sessionPlanPromptHandled = false
                currentResumedActivity()?.let { processResumedActivity(it, true, it, false) }
            }
            val openingRound = extensionRound(rule).ifBlank {
                when {
                    !rule.groupEnabled -> personalCycleId()
                    !rule.groupPerLaunchEnabled -> identity.sessionId
                    else -> ""
                }
            }
            gate = TargetPreOpenController(activity, identity,
                extensionRound = openingRound,
                maxPlanMillis = gateQuota.remainingMillis.takeIf { gateQuota.hasThreshold },
                legacyWaitSeconds = gateWaitSeconds,
                onComplete = complete@{ current, result ->
                    if (!callbackIsCurrent(current)) {
                        abandonStaleCallback()
                        return@complete
                    }
                    unifiedGate = null
                    val latest = readRule(current, true)
                    if (!latest.enabled || latest.protectionMode != ProtectionMode.XPOSED ||
                        latest.version != identity.ruleVersion || latest.groupId != identity.groupId || latest.groupVersion != identity.groupVersion ||
                        latest.protectionModeGeneration != identity.modeGeneration) {
                        sessionPlanPromptHandled = false
                        processResumedActivity(current, true, current, false)
                    } else {
                        val receiptRound = result.getString(RuleContract.KEY_PRE_OPEN_EXTENSION_ROUND).orEmpty()
                        if (receiptRound.isNotEmpty() && ((openingRound.isNotEmpty() && receiptRound != openingRound) ||
                                (extensionRound(latest).isNotEmpty() && extensionRound(latest) != receiptRound))) {
                            failClosedSessionPlanPrompt(current, latest)
                            return@complete
                        }
                        if (receiptRound.isNotEmpty() &&
                            !result.getBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE, true) &&
                            !rememberOpeningExtensionDenial(current, latest, receiptRound, synchronize = false)) {
                            failClosedSessionPlanPrompt(current, latest)
                            return@complete
                        }
                        sessionPlanPromptHandled = true
                        sessionPlanPromptAttempts = 0
                        rememberDailyLaunchAdmission(latest,
                            result.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN)?.let { "$it-launch" })
                        if (result.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION) == "CONFIRM") {
                            if (!requestSessionPlan(current, result.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS),
                                    authorityConfirmed = true, expectedRule = latest)) return@complete
                        } else {
                            if (enforceBlockingConditions(current, latest, openedDuringBlockedTime = true,
                                    launchStatsPersisted = true)) return@complete
                            resumeAfterInitialGateSkip(current, latest)
                        }
                        resumePreOpenGateMediaIfAllowed(current, latest, SessionPlanDialogMode.INITIAL)
                    }
                }, onRefresh = refresh@{ current, code ->
                    if (!callbackIsCurrent(current)) {
                        abandonStaleCallback()
                        return@refresh
                    }
                    unifiedGate = null
                    sessionPlanPromptHandled = false
                    sessionPlanPromptAttempts = 0
                    diagnostic(current, event = "PRE_OPEN_GATE_REFRESH",
                        message = "reason=$code, cycle=$perLaunchCycleGeneration, action=reevaluate")
                    processResumedActivity(current, true, current, false)
                }, onExit = exit@{ current ->
                    if (!callbackIsCurrent(current)) {
                        abandonStaleCallback()
                        return@exit
                    }
                    unifiedGate = null
                    sessionPlanPromptHandled = false
                    failClosedSessionPlanPrompt(current, lastLoadedRule ?: rule)
                }, trace = { message ->
                    // Gate timing must not depend on a diagnostics IPC to the unavailable Provider.
                    val reason = when (message.substringBefore(';')) {
                        "external_failed" -> "external_start_failed"
                        "decision_unavailable" -> "provider_decision_unavailable"
                        "provider_wait_visible" -> "provider_wait"
                        "provider_recovery_visible" -> "provider_recovery"
                        else -> null
                    }
                    if (reason != null && diagnosticsEnabled) {
                        logger.log("AppTimeLimiter: PRE_OPEN_GATE_DELAYED package=$packageName cycle=$perLaunchCycleGeneration reason=$reason")
                    }
                    if (diagnosticsEnabled) logger.log("AppTimeLimiter: PRE_OPEN_CONTROL package=$packageName process=$processName $message")
                },
                providerKnownUnavailable = rule.source != "provider",
                recoverInBackground = { current, done ->
                    requestProviderAccessRecovery(current, force = true) { recovered, _ -> done(recovered) }
                },
                diagnosticCycle = perLaunchCycleGeneration.takeIf { diagnosticsEnabled })
            unifiedGate = gate
            sessionPlanPromptHandled = true
            activeSessionPlanDialogMode = null
            activeSessionPlanPromptId = null
            gate.start()
            return
        }
        showLocalSessionPlanDialog(activity, rule, mode, gateWaitSeconds, promptId, gateUsageLines,
            degradedReason = null, replanFeedback = replanFeedback)
    }

    private fun requiresPreOpenAuthority(activity: Activity, rule: HookRule, trace: Boolean = false): Boolean {
        val provider = rule.source == "provider"
        val currentLocalRule = rule.source in setOf("xsharedpreferences", "local_cache") &&
            !rule.isDegradedSnapshot() && rule.version > 0L && readXSharedRule()?.let { mirror ->
                mirror.enabled && !mirror.isDegradedSnapshot() && mirror.sameReplanRule(rule) &&
                    mirror.protectionMode == rule.protectionMode
            } == true
        val canReadDailyUsage = !rule.dailyEnabled ||
            (provider && !rule.systemUsagePending && rule.systemTodayUsedMillis >= 0L) ||
            mirrorUsage(activity, packageName, System.currentTimeMillis()).state == MirrorUsagePolicy.STATE_FRESH
        val dynamicWait = rule.preOpenWaitEnabled && rule.preOpenWaitEscalationEnabled
        val required = com.liuml.apptimelimiter.core.LocalPreOpenAuthorityPolicy.requiresAuthority(
            currentRuleEvidence = provider || currentLocalRule,
            dailyLaunchLimit = rule.dailyLaunchLimitEnabled,
            grouped = rule.groupEnabled,
            dynamicWait = dynamicWait,
            dailyQuota = rule.dailyEnabled,
            freshDailyUsage = canReadDailyUsage,
        )
        if (trace && diagnosticsEnabled) {
            val reasons = buildList {
                if (!provider && !currentLocalRule) add("rule_evidence")
                if (rule.dailyLaunchLimitEnabled) add("daily_launch")
                if (rule.groupEnabled) add("group")
                if (dynamicWait) add("dynamic_wait")
                if (rule.dailyEnabled && !canReadDailyUsage) add("daily_usage")
            }
            logger.log("AppTimeLimiter: PRE_OPEN_AUTHORITY_DECISION package=$packageName source=${rule.source}; " +
                "version=${rule.version}; generation=${rule.rulesetGeneration}; localEvidence=$currentLocalRule; " +
                "daily=${rule.dailyEnabled}; dailyUsage=$canReadDailyUsage; required=$required; reasons=${reasons.joinToString(",")}")
        }
        return required
    }

    private fun showLocalSessionPlanDialog(
        activity: Activity,
        rule: HookRule,
        mode: SessionPlanDialogMode,
        gateWaitSeconds: Long,
        promptId: String,
        gateUsageLines: List<String>,
        degradedReason: String?,
        replanFeedback: String? = null,
        extensionDraft: Boolean? = null,
    ): Boolean {
        lastSessionPlanDialogFailure = ""
        val usageLines = if (degradedReason != null) {
            diagnostic(activity, level = "WARN", event = "PRE_OPEN_GATE_DEGRADED",
                message = "cycle=$perLaunchCycleGeneration;reason=$degradedReason;presentation=task_activity;" +
                    "daily_launch_count=unknown;plan_extension=${rule.extensionCapability ?: "unknown"}")
            val mirror = mirrorUsage(activity, packageName, System.currentTimeMillis())
            diagnostic(activity, event = "USAGE_FROM_MIRROR",
                message = "state=${mirror.state};age_ms=${mirror.ageMillis};day=${mirror.day};usedMs=${mirror.usedMillis};target=$packageName")
            listOf(MirrorUsagePolicy.summaryText(isEnglish(activity, rule), mirror.state, mirror.usedMillis,
                rule.dailyLimitMillis.takeIf { rule.dailyEnabled && !rule.groupEnabled }))
        } else gateUsageLines
        freezeForegroundForOverlay(activity, rule)
        val replanCap = if (mode == SessionPlanDialogMode.REPLAN) currentPlanCap(activity, rule) else null
        val shownCap = replanCap ?: currentPlanCap(activity, rule)
        sessionPlanDialog = SessionPlanDialog.show(
            activity = activity,
            mode = mode,
            english = isEnglish(activity, rule),
            themeMode = rule.themeMode,
            themeColor = rule.themeColor,
            quote = TimeQuotePolicy.select(
                enabled = rule.timeQuotesEnabled,
                builtInEnabled = rule.builtInTimeQuotesEnabled,
                customQuotes = rule.customTimeQuotes,
                english = isEnglish(activity, rule),
                seed = "hook-plan:$packageName:${Process.myPid()}:$mode:$activityGeneration",
            ),
            includeDebugChoice = BuildConfig.DEBUG,
            maxAllowedMillis = shownCap.millis,
            feedback = replanFeedback,
            waitSeconds = if (mode == SessionPlanDialogMode.INITIAL) gateWaitSeconds else 0L,
            allowSkip = mode == SessionPlanDialogMode.REPLAN || rule.preOpenSkipAllowed || !rule.sessionPlanningEnabled,
            planningEnabled = rule.sessionPlanningEnabled,
            usageLines = usageLines,
            preferEmbedded = rule.controlPresentation == com.liuml.apptimelimiter.core.ControlPresentation.EMBEDDED_FIRST,
            draftMillis = replanDraftMillis,
            diagnosticCycle = perLaunchCycleGeneration.takeIf { diagnosticsEnabled },
            onVisibility = ::reportControlSurface,
            trace = { message ->
                if (message.startsWith("session_plan_show_failed=")) {
                    lastSessionPlanDialogFailure = message.substringAfter('=')
                }
                diagnostic(activity, event = "LOCAL_PLAN_CONTROL", message = message)
            },
            onPresentationClosed = {
                mainHandler.post {
                    if (activeSessionPlanPromptId != promptId) return@post
                    sessionPlanDialog?.draftMillis()?.takeIf { it > 0L }?.let { replanDraftMillis = it }
                    sessionPlanDialog = null
                    activeSessionPlanDialogMode = null
                    activeSessionPlanPromptId = null
                    if (mode == SessionPlanDialogMode.INITIAL && !foregroundAdmitted) {
                        sessionPlanPromptHandled = false
                    }
                    restoreReplanWarningOnResume =
                        mode == SessionPlanDialogMode.REPLAN && sessionPlanRemainingMs != NOT_RUNNING
                    diagnostic(
                        activity,
                        event = "SESSION_PLAN_PRESENTATION_CLOSED",
                        message = "promptId=$promptId;mode=$mode;remaining=${sessionPlanRemainingMillis()};draftMs=${replanDraftMillis ?: 0L}",
                    )
                    currentResumedActivity()?.let {
                        processResumedActivity(it, true, it, false)
                    }
                }
            },
            isCurrent = {
                val latest = lastLoadedRule
                activeSessionPlanPromptId == promptId && !exitScheduled &&
                    latest != null && latest.protectionModeGeneration == rule.protectionModeGeneration &&
                    latest.protectionMode == ProtectionMode.XPOSED &&
                    latest.enabled && latest.sameReplanRule(rule) &&
                    (mode != SessionPlanDialogMode.REPLAN || sessionPlanRemainingMs != NOT_RUNNING)
            },
            extensionEnabled = rule.extensionCapability?.let { it && !openingExtensionDenied(activity, rule) },
            extensionDraft = extensionDraft,
            onStart = { durationMillis, extensionChoice ->
                val activity = currentResumedActivity() ?: return@show
                if (activeSessionPlanPromptId != promptId) return@show
                if (replanCap != null) {
                    finishReplanAction(activity, durationMillis, replanCap, rule)
                    return@show
                }
                sessionPlanDialog = null
                activeSessionPlanDialogMode = null
                activeSessionPlanPromptId = null
                restoreReplanWarningOnResume = false
                replanDraftMillis = null
                requestSessionPlan(activity, durationMillis, authorityConfirmed = durationMillis in 1L..59_999L,
                    localPresentation = when {
                        degradedReason != null -> "degraded_local_dialog"
                        mode == SessionPlanDialogMode.INITIAL -> "task_activity"
                        else -> "local_dialog"
                    }, launchRequestId = promptId, shownCap = shownCap,
                    expectedRule = rule, extensionChoice = extensionChoice, onStarted = { host ->
                        resumePermanentQuotaEnforcement(host)
                        resumePreOpenGateMediaIfAllowed(host, rule, mode)
                        if (mode == SessionPlanDialogMode.INITIAL) {
                            completedPreOpenDecisionCount = (completedPreOpenDecisionCount + 1L).coerceAtMost(Int.MAX_VALUE.toLong())
                        }
                        diagnostic(host, event = "PRE_OPEN_GATE_CONFIRMED", message = "promptId=$promptId;durationMs=$sessionPlanRemainingMs")
                    })
            },
            onWithoutPlan = { extensionChoice ->
                val activity = currentResumedActivity() ?: return@show
                if (activeSessionPlanPromptId != promptId) return@show
                if (replanCap != null) {
                    finishReplanAction(activity, null, replanCap, rule)
                    return@show
                }
                val latest = validateInitialSkip(activity, rule) ?: return@show
                sessionPlanDialog = null
                activeSessionPlanDialogMode = null
                activeSessionPlanPromptId = null
                restoreReplanWarningOnResume = false
                val onAdmitted: (Activity, HookRule) -> Unit = admitted@{ host, admittedRule ->
                    if (extensionChoice == false &&
                        !rememberOpeningExtensionDenial(host, admittedRule, personalCycleId(), synchronize = true)) {
                        failClosedSessionPlanPrompt(host, admittedRule)
                        return@admitted
                    }
                    resumeAfterInitialGateSkip(host, admittedRule)
                    resumePreOpenGateMediaIfAllowed(host, admittedRule, mode)
                    if (mode == SessionPlanDialogMode.INITIAL) {
                        completedPreOpenDecisionCount = (completedPreOpenDecisionCount + 1L).coerceAtMost(Int.MAX_VALUE.toLong())
                    }
                    diagnostic(host, event = "SESSION_PLAN_SKIPPED", message = "用户选择本次不计划")
                    diagnostic(host, event = "PRE_OPEN_GATE_SKIPPED", message = "promptId=$promptId;reason=user_declined")
                }
                if (latest.dailyLaunchLimitEnabled && !latest.groupEnabled && !hasDailyLaunchAdmission(latest)) {
                    startDailyLaunchAdmission(activity, latest, promptId, onAdmitted)
                } else {
                    onAdmitted(activity, latest)
                }
            },
            onExit = {
                val activity = currentResumedActivity() ?: return@show
                if (activeSessionPlanPromptId != promptId) return@show
                sessionPlanDialog = null
                activeSessionPlanDialogMode = null
                activeSessionPlanPromptId = null
                restoreReplanWarningOnResume = false
                cancelSessionPlan(dismissDialog = false)
                leaveTargetByUser(activity, "session_plan_dialog")
                diagnostic(activity, event = "PRE_OPEN_GATE_CANCELLED", message = "promptId=$promptId")
            },
        )
        if (sessionPlanDialog == null && lastSessionPlanDialogFailure.isBlank()) {
            lastSessionPlanDialogFailure = "dialog_returned_null"
        }
        if (sessionPlanDialog != null) {
            if (mode == SessionPlanDialogMode.REPLAN) {
                restoreReplanWarningOnResume = false
            }
            if (mode == SessionPlanDialogMode.INITIAL) {
                sessionPlanPromptHandled = true
                sessionPlanPromptAttempts = 0
            }
            diagnostic(
                activity,
                event = "SESSION_PLAN_PROMPT",
                message = "mode=$mode；promptId=$promptId；pid=${Process.myPid()}；process=$processName；host=${activity.javaClass.name}；presentation=1",
            )
            diagnostic(
                activity,
                event = if (mode == SessionPlanDialogMode.INITIAL) "PRE_OPEN_GATE_ACTIVITY_STARTED" else "PRE_OPEN_GATE_SHOWN",
                message = "cycle=$perLaunchCycleGeneration;mode=$mode;presentation=${if (mode == SessionPlanDialogMode.INITIAL) "task_activity" else "local_dialog"};usageRows=${if (rule.systemUsagePending) "unavailable" else "from_snapshot"}",
            )
        } else {
            activeSessionPlanDialogMode = null
            activeSessionPlanPromptId = null
            if (mode == SessionPlanDialogMode.REPLAN && sessionPlanRemainingMs != NOT_RUNNING) {
                restoreReplanWarningOnResume = false
                sessionPlanWarningShown = false
                foregroundStartedAt = SystemClock.elapsedRealtime()
                foregroundDayToken = dayToken()
                sessionPlanForegroundStartedAt = SystemClock.elapsedRealtime()
                resumePermanentQuotaEnforcement(activity)
                scheduleSessionPlan(activity, rule)
            }
            if (mode == SessionPlanDialogMode.INITIAL) {
                sessionPlanPromptHandled = false
                sessionPlanPromptAttempts++
            }
            diagnostic(
                activity,
                level = "ERROR",
                event = "SESSION_PLAN_PROMPT_FAILED",
                message = "无法显示计划弹窗；mode=$mode；promptId=$promptId；pid=${Process.myPid()}；process=$processName；host=${activity.javaClass.name}；attempt=$sessionPlanPromptAttempts/${SessionPlanPolicy.MAX_PROMPT_ATTEMPTS}；cause=${lastSessionPlanDialogFailure.ifBlank { "unknown" }}",
            )
            if (mode == SessionPlanDialogMode.INITIAL) {
                if (SessionPlanPolicy.shouldRetryPrompt(sessionPlanPromptAttempts)) {
                    diagnostic(
                        activity,
                        event = "SESSION_PLAN_PROMPT_RETRY",
                        message = "将在稳定页面重试；attempt=${sessionPlanPromptAttempts + 1}",
                    )
                    scheduleInitialSessionPlanPrompt(
                        activity,
                        SESSION_PLAN_PROMPT_RETRY_MS,
                    )
                } else {
                    failClosedSessionPlanPrompt(activity, rule)
                }
            }
        }
        return sessionPlanDialog != null
    }

    private fun requestSessionPlan(
        activity: Activity,
        requestedDurationMillis: Long,
        authorityConfirmed: Boolean = false,
        localPresentation: String? = null,
        launchRequestId: String? = null,
        shownCap: SessionPlanPolicy.ReplanCap? = null,
        expectedRule: HookRule? = null,
        extensionChoice: Boolean? = null,
        onStarted: ((Activity) -> Unit)? = null,
    ): Boolean {
        if (foregroundAdmitted || activity !== currentResumedActivity() || activityHandoffPending) return false
        val rule = readRule(activity, reloadFallback = true)
        if (!rule.enabled || !rule.sessionPlanningEnabled || !rule.preOpenGateEnabled || exitScheduled ||
            !guardXposedUiMode(activity, rule, "initial_plan_submit") ||
            (expectedRule != null && !rule.sameReplanRule(expectedRule)) ||
            ((!authorityConfirmed || localPresentation != null) && requiresPreOpenAuthority(activity, rule))) {
            failClosedSessionPlanPrompt(activity, rule)
            return false
        }
        val selected = if (authorityConfirmed) SessionPlanPolicy.authorizedDurationMillis(requestedDurationMillis)
            else SessionPlanPolicy.selectedDurationMillis(
            requestedDurationMillis = requestedDurationMillis,
            allowDebugShortChoice = BuildConfig.DEBUG,
        )
        if (selected == null || requestedDurationMillis <= 0L) {
            failClosedSessionPlanPrompt(activity, rule)
            return false
        }
        if (
            enforceBlockingConditions(
                activity = activity,
                rule = rule,
                openedDuringBlockedTime = true,
                launchStatsPersisted = true,
            )
        ) {
            suppressSessionPlanForBlock(activity, blockingState?.reason)
            return false
        }
        val quotaStatus = thresholdStatus(activity, rule)
        val cap = currentPlanCap(activity, rule)
        val quotaRemainingMillis = cap.millis
        val durationMillis = if (shownCap != null && selected in 1L..59_999L &&
            selected == shownCap.millis && selected == shownCap.untilProhibitionMillis &&
            !cap.needsConfirmationAgain(shownCap) && quotaRemainingMillis != null
        ) minOf(selected, quotaRemainingMillis) else selected
        if (!SessionPlanPolicy.canOfferPlan(quotaRemainingMillis)) {
            diagnostic(
                activity,
                event = "SESSION_PLAN_UNAVAILABLE",
                message = "额度已经耗尽，不提供本次计划；reached=${quotaStatus.reachedLabels}",
            )
            forceExit(activity, rule, quotaStatus)
            return false
        }
        if (
            quotaRemainingMillis != null &&
            !SessionPlanPolicy.fitsWithinQuota(durationMillis, quotaRemainingMillis)
        ) {
            val remainingText = formatDuration(activity, rule, quotaRemainingMillis)
            diagnostic(
                activity,
                event = "SESSION_PLAN_REJECTED_OVER_QUOTA",
                message = "rule=${quotaStatus.nextThresholdLabel}, remaining=${quotaRemainingMillis / 1000.0}s, requested=${durationMillis / 1000.0}s",
            )
            Toast.makeText(
                activity,
                hookText(
                    activity,
                    rule,
                    "${quotaStatus.nextThresholdLabel}仅剩 $remainingText，请选择更短的计划",
                    "${quotaStatus.nextThresholdLabel} has $remainingText left. Choose a shorter plan.",
                ),
                Toast.LENGTH_LONG,
            ).show()
            sessionPlanPromptHandled = false
            val generation = activityGeneration
            mainHandler.post {
                if (activeSessionPlanPromptId == null && !foregroundAdmitted && unifiedGate?.active != true &&
                    ActivityCallbackPolicy.isCurrent(
                        capturedGeneration = generation,
                        currentGeneration = activityGeneration,
                        hostIsCurrent = activity === activeActivity.get() &&
                            resumedActivities.contains(activity) &&
                            !activityHandoffPending,
                        hostIsUsable = !activity.isFinishing && !activity.isDestroyed,
                        exitScheduled = exitScheduled,
                    )
                ) {
                    val latest = readRule(activity, reloadFallback = true)
                    val mode = SessionPlanDialogMode.INITIAL
                    val promptId = "$processSessionId:${++sessionPlanPromptSequence}:$mode"
                    activeSessionPlanDialogMode = mode
                    activeSessionPlanPromptId = promptId
                    val feedback = hookText(activity, latest,
                        "剩余可用时间已缩短，请重新确认。", "Available time decreased. Confirm a shorter plan.")
                    val shown = showLocalSessionPlanDialog(activity, latest, mode, 0L, promptId,
                        controlUsageLines(activity, latest),
                        degradedReason = localPresentation?.takeIf { it == "degraded_local_dialog" }, replanFeedback = feedback,
                        extensionDraft = extensionChoice)
                    if (!shown) failClosedSessionPlanPrompt(activity, latest)
                }
            }
            return false
        }
        fun startAdmittedPlan(host: Activity, admittedRule: HookRule): Boolean {
            if (extensionChoice == false &&
                !rememberOpeningExtensionDenial(host, admittedRule, personalCycleId(), synchronize = true)) {
                failClosedSessionPlanPrompt(host, admittedRule)
                return false
            }
            beginAdmittedForeground(host, admittedRule, decision = "confirm")
            val started = startSessionPlan(host, durationMillis, replanned = false, rule = admittedRule)
            if (started && !exitScheduled && blockingState == null) rememberOpeningAdmission(admittedRule)
            if (started) onStarted?.invoke(host)
            return started
        }
        if (rule.dailyLaunchLimitEnabled && !rule.groupEnabled && !hasDailyLaunchAdmission(rule)) {
            if (launchRequestId == null) {
                failClosedSessionPlanPrompt(activity, rule)
                return false
            }
            startDailyLaunchAdmission(activity, rule, launchRequestId) { host, admittedRule ->
                startAdmittedPlan(host, admittedRule)
            }
            return false
        }
        return startAdmittedPlan(activity, rule)
    }

    private fun validateInitialSkip(activity: Activity, expected: HookRule): HookRule? {
        if (exitScheduled || foregroundAdmitted || activityHandoffPending) return null
        val latest = readRule(activity, reloadFallback = true)
        if (!latest.preOpenGateEnabled || !guardXposedUiMode(activity, latest, "initial_plan_skip") ||
            (latest.sessionPlanningEnabled && !latest.preOpenSkipAllowed) ||
            !latest.sameReplanRule(expected) || requiresPreOpenAuthority(activity, latest)) {
            failClosedSessionPlanPrompt(activity, latest)
            return null
        }
        return latest.takeUnless {
            enforceBlockingConditions(activity, it, openedDuringBlockedTime = true, launchStatsPersisted = true)
        }
    }

    private fun finishReplanAction(activity: Activity, selected: Long?, shown: SessionPlanPolicy.ReplanCap, expected: HookRule) {
        sessionPlanDialog = null
        activeSessionPlanDialogMode = null
        activeSessionPlanPromptId = null
        restoreReplanWarningOnResume = false
        replanDraftMillis = null
        val rule = readRule(activity, reloadFallback = true)
        if (!guardXposedUiMode(activity, rule, "replan_action") || exitScheduled) return
        if (enforceBlockingConditions(activity, rule, openedDuringBlockedTime = false, launchStatsPersisted = true)) {
            suppressSessionPlanForBlock(activity, blockingState?.reason)
            return
        }
        if (!rule.enabled || !rule.sessionPlanningEnabled) {
            cancelSessionPlan(dismissDialog = false)
            resumeAfterReplan(activity, rule)
            return
        }
        val remaining = sessionPlanRemainingMillis()
        if (remaining == NOT_RUNNING) return
        if (selected == null || rule.sessionReplan?.enabled != true || !rule.sameReplanRule(expected)) {
            resumeAfterReplan(activity, rule)
            diagnostic(activity, event = "SESSION_PLAN_REPLAN_CANCELLED", message = "remainingMs=$remaining")
            return
        }
        val freshGroupSnapshot = if (rule.groupDailyEnabled) runCatching {
            activity.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_GET_RULE, packageName,
                Bundle().apply { putBoolean(RuleContract.KEY_REQUEST_FRESH_GROUP_USAGE, true) })
        }.getOrNull() else null
        val verifiedRule = freshGroupSnapshot?.takeIf { it.getBoolean(RuleContract.KEY_GROUP_USAGE_FRESH_READ) }
            ?.let { readRule(activity, reloadFallback = false, requireProvider = true, providerSnapshot = it) }
        if (rule.groupDailyEnabled && (
                verifiedRule == null || verifiedRule.groupDailyUsagePending() || !verifiedRule.sameReplanRule(rule) ||
                    verifiedRule.groupIdentity() != rule.groupIdentity()
            )
        ) {
            resumeAfterReplan(activity, rule)
            Toast.makeText(activity, hookText(activity, rule, "分组今日用量待确认，已保留当前计划。",
                "Today's group usage is unverified. Your current plan was kept."), Toast.LENGTH_SHORT).show()
            return
        }
        val checkedRule = verifiedRule ?: rule
        val cap = currentPlanCap(activity, checkedRule)
        if (cap.millis == 0L) {
            if (enforceBlockingConditions(activity, checkedRule, openedDuringBlockedTime = false, launchStatsPersisted = true)) {
                suppressSessionPlanForBlock(activity, blockingState?.reason)
            } else resumeAfterReplan(activity, rule)
            return
        }
        if (cap.needsConfirmationAgain(shown)) {
            replanDraftMillis = selected
            val feedback = if (cap.millis == cap.untilProhibitionMillis) {
                hookText(activity, rule, "即将进入禁止时段，可选时长已缩短，请重新确认。",
                    "A blocked period is approaching. Confirm the shorter plan.")
            } else {
                hookText(activity, rule, "剩余额度已减少，请重新确认计划时长。",
                    "The remaining allowance decreased. Confirm the shorter plan.")
            }
            diagnostic(activity, event = "SESSION_PLAN_REPLAN_REQUOTE",
                message = "previousCapMs=${shown.millis};capMs=${cap.millis};requestedMs=$selected")
            showSessionPlanPrompt(activity, rule, SessionPlanDialogMode.REPLAN, replanFeedback = feedback)
            watchReplanSetting(activeSessionPlanPromptId)
            if (sessionPlanDialog?.isShowing != true && foregroundStartedAt == NOT_RUNNING && !exitScheduled) {
                resumeAfterReplan(activity, rule)
            }
            return
        }
        val duration = minOf(selected, cap.millis ?: SessionPlanPolicy.MAX_DURATION_MILLIS)
        foregroundStartedAt = SystemClock.elapsedRealtime()
        foregroundDayToken = dayToken()
        if (startSessionPlan(activity, duration, replanned = true, rule = checkedRule)) {
            scheduleScheduleBoundary(activity, rule)
        }
    }

    private fun resumeAfterReplan(activity: Activity, rule: HookRule) {
        val now = SystemClock.elapsedRealtime()
        foregroundStartedAt = now
        foregroundDayToken = dayToken()
        if (sessionPlanRemainingMs != NOT_RUNNING) {
            sessionPlanForegroundStartedAt = now
            sessionPlanWarningShown = false
        }
        resumePermanentQuotaEnforcement(activity)
        scheduleScheduleBoundary(activity, rule)
        scheduleSessionPlan(activity, rule)
    }

    private fun startSessionPlan(
        activity: Activity,
        durationMillis: Long,
        replanned: Boolean,
        rule: HookRule,
    ): Boolean {
        limitTipPlanGeneration++
        dismissBanner(WarningBannerKind.LIMIT_TIP)
        sessionPlanRemainingMs = durationMillis
        sessionPlanForegroundStartedAt = SystemClock.elapsedRealtime()
        sessionPlanWarningShown = false
        sessionPlanWarningVibrated = false
        if (!rule.preOpenGateEnabled || exitScheduled) {
            cancelSessionPlan(dismissDialog = true)
            return false
        }
        resumePermanentQuotaEnforcement(activity)
        scheduleSessionPlan(activity, rule)
        diagnostic(
            activity,
            event = if (replanned) "SESSION_PLAN_REPLANNED" else "SESSION_PLAN_STARTED",
            message = "duration=${durationMillis / 1000.0}s",
        )
        return true
    }

    private fun HookRule.sameReplanRule(expected: HookRule): Boolean =
        version == expected.version && groupId == expected.groupId && groupVersion == expected.groupVersion &&
            protectionModeGeneration == expected.protectionModeGeneration && rulesetGeneration == expected.rulesetGeneration

    private fun beginSessionReplan(activity: Activity, expected: HookRule) {
        if (currentResumedActivity() !== activity || exitScheduled || sessionPlanRemainingMillis() <= 0L) return
        val rule = readRule(activity, reloadFallback = true)
        if (!guardXposedUiMode(activity, rule, "begin_replan") || !rule.sameReplanRule(expected)) return
        if (rule.sessionReplan?.enabled != true) {
            dismissSessionPlanWarning()
            showSessionPlanWarning()
            return
        }
        if (enforceBlockingConditions(activity, rule, openedDuringBlockedTime = false, launchStatsPersisted = true)) return
        if (sessionPlanForegroundStartedAt != NOT_RUNNING) {
            sessionPlanRemainingMs = sessionPlanRemainingMillis()
            sessionPlanForegroundStartedAt = NOT_RUNNING
        }
        mainHandler.removeCallbacks(sessionPlanDeadline)
        mainHandler.removeCallbacks(sessionPlanWarningDeadline)
        dismissSessionPlanWarning()
        restoreReplanWarningOnResume = true
        showSessionPlanPrompt(activity, rule, SessionPlanDialogMode.REPLAN)
        watchReplanSetting(activeSessionPlanPromptId)
    }

    private var replanSettingCheck: Runnable? = null

    private fun watchReplanSetting(promptId: String?) {
        replanSettingCheck?.let(mainHandler::removeCallbacks)
        if (promptId == null) return
        val check = Runnable {
            if (activeSessionPlanPromptId != promptId || activeSessionPlanDialogMode != SessionPlanDialogMode.REPLAN) return@Runnable
            val activity = currentResumedActivity() ?: return@Runnable
            val current = readRule(activity, reloadFallback = true)
            if (current.sessionReplan?.enabled != true) {
                processResumedActivity(activity, true, activity, false)
            } else watchReplanSetting(promptId)
        }
        replanSettingCheck = check
        mainHandler.postDelayed(check, 1_000L)
    }

    private fun cancelSessionPlan(dismissDialog: Boolean, resetPrompt: Boolean = false) {
        sessionPlanRemainingMs = NOT_RUNNING
        sessionPlanForegroundStartedAt = NOT_RUNNING
        sessionPlanWarningShown = false
        sessionPlanWarningVibrated = false

        restoreReplanWarningOnResume = false
        activeSessionPlanPromptId = null
        cancelPendingSessionPlanPrompt()
        mainHandler.removeCallbacks(sessionPlanDeadline)
        mainHandler.removeCallbacks(sessionPlanWarningDeadline)
        dismissSessionPlanWarning()
        if (dismissDialog) {
            sessionPlanDialog?.dismiss()
            sessionPlanDialog = null
            activeSessionPlanDialogMode = null
        }
        if (resetPrompt) sessionPlanPromptHandled = false
        if (resetPrompt) sessionPlanPromptAttempts = 0
    }

    private fun resumePreOpenGateMediaIfAllowed(
        activity: Activity,
        rule: HookRule,
        mode: SessionPlanDialogMode,
    ) {
        if (mode != SessionPlanDialogMode.INITIAL || exitScheduled || blockingState != null ||
            temporaryParentOverrideActive || !guardXposedUiMode(activity, rule, "pre_open_gate_media_resume")
        ) return
        val resumed = runCatching { mediaPauseController.resumeAfterPreOpenGate() }.getOrDefault(0)
        diagnostic(activity, event = "PRE_OPEN_GATE_MEDIA_RESUMED", message = "resumed=$resumed")
    }

    private fun scheduleInitialSessionPlanPrompt(
        activity: Activity,
        delayMillis: Long = SESSION_PLAN_PROMPT_STABLE_MS,
    ) {
        if (!SessionPlanPromptPolicy.shouldShowInitialPrompt(sessionPlanPromptHandled, foregroundAdmitted)) return
        scheduleSessionPlanPrompt(
            activity = activity,
            mode = SessionPlanDialogMode.INITIAL,
            delayMillis = delayMillis,
        )
    }

    private fun scheduleSessionPlanPrompt(
        activity: Activity,
        mode: SessionPlanDialogMode,
        delayMillis: Long,
    ) {
        if (sessionPlanPromptRunnable != null) return
        val generation = activityGeneration
        val prompt = Runnable {
            sessionPlanPromptRunnable = null
            if (activityHandoffPending || !resumedActivities.contains(activity)) {
                return@Runnable
            }
            if (!ActivityCallbackPolicy.isCurrent(
                    capturedGeneration = generation,
                    currentGeneration = activityGeneration,
                    hostIsCurrent = activity === activeActivity.get(),
                    hostIsUsable = !activity.isFinishing && !activity.isDestroyed,
                    exitScheduled = exitScheduled,
                )
            ) {
                return@Runnable
            }
            val latestRule = readRule(activity, reloadFallback = true)
            if (!latestRule.preOpenGateEnabled) return@Runnable
            if (mode == SessionPlanDialogMode.INITIAL &&
                !SessionPlanPromptPolicy.shouldShowInitialPrompt(sessionPlanPromptHandled, foregroundAdmitted)
            ) return@Runnable
            if (latestRule.systemUsagePending) {
                diagnostic(
                    activity,
                    event = "SESSION_PLAN_USAGE_PENDING_AT_GATE",
                    message = "cycle=$perLaunchCycleGeneration;reason=usage_snapshot_pending;stage=before_request",
                )
            }
            if (
                enforceBlockingConditions(
                    activity = activity,
                    rule = latestRule,
                    openedDuringBlockedTime = true,
                    launchStatsPersisted = true,
                )
            ) {
                suppressSessionPlanForBlock(activity, blockingState?.reason)
                return@Runnable
            }
            showSessionPlanPrompt(
                activity = activity,
                rule = latestRule,
                mode = mode,
            )
        }
        sessionPlanPromptRunnable = prompt
        mainHandler.postDelayed(prompt, delayMillis)
    }

    private fun cancelPendingSessionPlanPrompt() {
        sessionPlanPromptRunnable?.let(mainHandler::removeCallbacks)
        sessionPlanPromptRunnable = null
    }

    private fun failClosedSessionPlanPrompt(activity: Activity, rule: HookRule) {
        if (exitScheduled) return
        exitScheduled = true
        if (foregroundStartedAt != NOT_RUNNING) commitActiveSegment(activity, rule)
        cancelSessionPlan(dismissDialog = true)
        stopTimingCallbacks()
        if (sessionPlanRemainingMs != NOT_RUNNING && sessionPlanForegroundStartedAt != NOT_RUNNING) {
            sessionPlanRemainingMs = sessionPlanRemainingMillis()
            sessionPlanForegroundStartedAt = NOT_RUNNING
        }
        mainHandler.removeCallbacks(sessionPlanDeadline)
        mainHandler.removeCallbacks(sessionPlanWarningDeadline)
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        diagnostic(
            activity,
            level = "ERROR",
            event = "SESSION_PLAN_PROMPT_GAVE_UP",
            message = "计划弹窗连续失败，关闭目标应用以防止规则被绕过；attempts=$sessionPlanPromptAttempts",
        )
        finishTarget(
            activity,
            hookText(
                activity,
                rule,
                "无法显示本次计划，请在时停中检查或关闭该功能",
                "Unable to show the session plan. Check or disable it in Time Stop.",
            ),
            statsPersisted = true,
            allowRootForceStop = false,
            terminateProcess = false,
            removeTask = false,
        )
    }

    private fun resumeAfterInitialGateSkip(activity: Activity, rule: HookRule) {
        beginAdmittedForeground(activity, rule, decision = "skip")
        resumePermanentQuotaEnforcement(activity)
        if (!exitScheduled && blockingState == null) {
            rememberOpeningAdmission(rule)
            resumeSessionPlan(activity, rule)
        }
    }

    private fun openingIdentity(rule: HookRule): String? {
        if (!rule.enabled || rule.version <= 0L || rule.protectionMode != ProtectionMode.XPOSED) return null
        val round = if (rule.groupPerLaunchEnabled) sharedGroupSessionId else personalCycleId()
        if (round.isBlank()) return null
        return "$packageName|${LocalDate.now()}|${rule.version}|${rule.groupVersion}|" +
            "${rule.protectionModeGeneration}|$round|${rule.groupId}"
    }

    private fun rememberOpeningAdmission(rule: HookRule) {
        if (rule.groupPerLaunchEnabled && !openingGroupRoundConfirmed) return
        val identity = openingIdentity(rule) ?: return
        val launchRequest = dailyLaunchAdmissionRequest
        if (rule.dailyLaunchLimitEnabled && !rule.groupEnabled &&
            (launchRequest.isNullOrBlank() || !hasDailyLaunchAdmission(rule))
        ) return
        openingAdmission = OpeningAdmission(identity, launchRequest)
    }

    private fun restoreOpeningAdmission(activity: Activity, rule: HookRule, groupRoundConfirmed: Boolean) {
        val identity = openingIdentity(rule)
        val current = openingAdmission
        if (current != null && (identity != current.identity || !groupRoundConfirmed)) {
            val reason = if (!groupRoundConfirmed) "group_round_unconfirmed" else "identity_changed"
            invalidateOpeningAdmission(activity, reason, perLaunchCycleGeneration)
        }
        val admission = openingAdmission?.takeIf { identity == it.identity && groupRoundConfirmed } ?: return
        val newlyAdmitted = !foregroundAdmitted
        foregroundAdmitted = true
        sessionPlanPromptHandled = true
        if (rule.dailyLaunchLimitEnabled && !rule.groupEnabled) {
            rememberDailyLaunchAdmission(rule, admission.launchRequestId)
        }
        if (newlyAdmitted) {
            diagnostic(activity, event = "OPENING_ADMISSION_RESTORED",
                message = "cycle=$perLaunchCycleGeneration;reason=same_round;reusedLaunchCount=${admission.launchRequestId != null}")
        }
    }

    private fun invalidateOpeningAdmission(activity: Activity, reason: String, oldCycle: Long) {
        val hadAdmission = openingAdmission != null || foregroundAdmitted || dailyLaunchAdmission != null
        openingAdmission = null
        foregroundAdmitted = false
        dailyLaunchAdmission = null
        dailyLaunchAdmissionRequest = null
        dailyLaunchEntryGeneration++
        unifiedGate?.cancel()
        unifiedGate = null
        cancelSessionPlan(dismissDialog = true, resetPrompt = true)
        diagnostic(activity, event = "OPENING_ADMISSION_INVALIDATED",
            message = "reason=$reason;oldCycle=$oldCycle;cycle=$perLaunchCycleGeneration;hadAdmission=$hadAdmission")
    }

    private fun beginAdmittedForeground(activity: Activity, rule: HookRule, decision: String) {
        diagnostic(activity, event = "PRE_OPEN_GATE_DECISION_ACCEPTED",
            message = "cycle=$perLaunchCycleGeneration;decision=$decision")
        foregroundAdmitted = true
        foregroundStartedAt = SystemClock.elapsedRealtime()
        usageMilestoneStartedAt = foregroundStartedAt
        foregroundDayToken = dayToken()
        if (rule.dailyEnabled) syncSystemDailyBaseline(activity, rule)
        updateGroupSegmentBaseline(rule)
        scheduleScheduleBoundary(activity, rule)
        scheduleMidnightRollover(rule)
        scheduleGroupUsageSync(rule)
        scheduleUsageMilestoneReminder(activity, rule)
        diagnostic(activity, event = "TIMER_START", message = "cycle=$perLaunchCycleGeneration;source=pre_open_gate")
    }

    private fun resumePermanentQuotaEnforcement(activity: Activity) {
        val rule = readRule(activity, reloadFallback = true)
        if (
            !exitScheduled &&
            rule.enabled &&
            foregroundStartedAt != NOT_RUNNING &&
            rule.hasTimedQuota()
        ) {
            scheduleDeadline(activity, rule)
        }
    }

    private fun sessionPlanRemainingMillis(): Long {
        if (sessionPlanRemainingMs == NOT_RUNNING) return NOT_RUNNING
        return SessionPlanPolicy.remainingMillis(
            committedRemainingMillis = sessionPlanRemainingMs,
            foregroundStartedAtElapsedMillis = sessionPlanForegroundStartedAt
                .takeUnless { it == NOT_RUNNING },
            nowElapsedMillis = SystemClock.elapsedRealtime(),
        )
    }

    private fun scheduleSessionPlan(activity: Activity, rule: HookRule) {
        mainHandler.removeCallbacks(sessionPlanDeadline)
        mainHandler.removeCallbacks(sessionPlanWarningDeadline)
        if (
            exitScheduled ||
            sessionPlanRemainingMs == NOT_RUNNING ||
            sessionPlanForegroundStartedAt == NOT_RUNNING
        ) return
        val remainingMs = sessionPlanRemainingMillis()
        if (remainingMs <= 0L) {
            mainHandler.post(sessionPlanDeadline)
            return
        }
        mainHandler.postDelayed(sessionPlanDeadline, remainingMs.coerceAtLeast(1L))
        if (
            rule.exitWarningEnabled &&
            SessionPlanPolicy.isEarliest(remainingMs, earliestPermanentRemainingMillis(activity, rule))
        ) {
            mainHandler.postDelayed(
                sessionPlanWarningDeadline,
                UsageMath.warningDelayMillis(remainingMs, com.liuml.apptimelimiter.core.LimitTipPolicy.LEAD_MILLIS),
            )
        }
    }

    private fun checkSessionPlanDeadline() {
        val activity = currentResumedActivity() ?: return
        if (exitScheduled) return
        val latestRule = readRule(activity, reloadFallback = true)
        if (!guardXposedUiMode(activity, latestRule, "session_plan_deadline")) return
        if (sessionPlanRemainingMs == NOT_RUNNING || sessionPlanForegroundStartedAt == NOT_RUNNING) return
        val remainingMs = sessionPlanRemainingMillis()
        if (remainingMs > 0L) {
            scheduleSessionPlan(activity, latestRule)
            return
        }
        val rule = latestRule
        if (enforceBlockingConditions(activity, rule, openedDuringBlockedTime = false,
                launchStatsPersisted = true)) return
        expireSessionPlan(activity, rule)
    }

    private fun expireSessionPlan(activity: Activity, rule: HookRule) {
        if (temporaryParentOverrideActive) refreshTemporaryParentOverride(activity, rule)
        if (temporaryParentOverrideActive || parentAuthPending || parentOverrideAwaitingTargetResume) return
        if (rule.childLockEnabled && !parentUnlockOffered) {
            showParentUnlockCountdown(
                activity,
                rule,
                WarningBannerKind.SESSION_PLAN,
                "SESSION_PLAN",
                "session-plan:$processSessionId",
            ) { expireSessionPlan(activity, readRule(activity, true)) }
            return
        }
        if (exitScheduled) return
        exitScheduled = true
        if (foregroundStartedAt != NOT_RUNNING) commitActiveSegment(activity, rule)
        cancelSessionPlan(dismissDialog = true)
        if (openingAdmission != null) sessionPlanRemainingMs = 0L
        stopTimingCallbacks()
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        diagnostic(
            activity,
            level = "WARN",
            event = "SESSION_PLAN_EXPIRED",
            message = "本次计划到期，退出应用；不计限制触发且不启动冷却；pid=${Process.myPid()}",
        )
        finishTarget(
            activity,
            hookText(activity, rule, "本次计划时间已结束", "This session plan has ended"),
            statsPersisted = true,
        )
    }

    private fun earliestPermanentRemainingMillis(activity: Activity, rule: HookRule): Long? =
        currentPlanCap(activity, rule).millis

    private fun currentPlanCap(activity: Activity, rule: HookRule): SessionPlanPolicy.ReplanCap {
        val quota = if (rule.enabled && rule.hasTimedQuota()) thresholdStatus(activity, rule).remainingMillis else null
        val untilProhibition = if (rule.enabled && rule.hasSchedule()) {
            val now = ZonedDateTime.now()
            val decision = ScheduleEvaluator.evaluateAll(scheduleConstraints(rule), now)
            if (decision.allowed) decision.millisUntilTransition(now) else 0L
        } else null
        return SessionPlanPolicy.ReplanCap(quota, untilProhibition)
    }

    private fun showSessionPlanWarning() = showLimitTip()

    private fun startSessionPlanWarningCountdown(activity: Activity, rule: HookRule) {
        val countdown = object : Runnable {
            override fun run() {
                val banner = warningBanner
                    ?.takeIf {
                        it.kind == WarningBannerKind.SESSION_PLAN &&
                            (it.isVisibilityPending() || it.isActuallyVisible())
                    }
                    ?: return
                if (exitScheduled) return
                val remainingMs = sessionPlanRemainingMillis()
                if (remainingMs <= 0L) {
                    checkSessionPlanDeadline()
                    return
                }
                val latest = readRule(activity, reloadFallback = true)
                if ((latest.sessionReplan?.enabled == true) != (rule.sessionReplan?.enabled == true)) {
                    dismissSessionPlanWarning()
                    showSessionPlanWarning()
                    return
                }
                banner.update(
                    title = hookText(
                        activity,
                        rule,
                        "本次计划时间即将结束",
                        "This session plan is ending soon",
                    ),
                    message = sessionPlanWarningMessage(activity, rule, remainingMs),
                    remainingMillis = remainingMs,
                )
                mainHandler.postDelayed(this, COUNTDOWN_REFRESH_MS)
            }
        }
        warningCountdown?.let(mainHandler::removeCallbacks)
        warningCountdown = countdown
        mainHandler.post(countdown)
    }

    private fun sessionPlanWarningMessage(context: Context, rule: HookRule, remainingMs: Long): String {
        val seconds = ((remainingMs + 999L) / 1_000L).coerceAtLeast(0L)
        if (rule.sessionReplan?.enabled != true) {
            return hookText(context, rule, "$seconds 秒后退出 · 可立即退出", "Exit in $seconds sec · exit now")
        }
        return hookText(
            context,
            rule,
            "$seconds 秒后退出 · 可立即退出或重新制定",
            "Exit in $seconds sec · exit now or replan",
        )
    }

    private fun dismissSessionPlanWarning() {
        sessionPlanWarningEpoch++
        if (warningBanner?.kind == WarningBannerKind.SESSION_PLAN) {
            warningBanner?.remove()
            warningBanner = null
            warningCountdown?.let(mainHandler::removeCallbacks)
            warningCountdown = null
        }
        sessionPlanWarningShown = false
    }

    private fun scheduleDeadline(activity: Activity, rule: HookRule): Long {
        if (!guardXposedUiMode(activity, rule, "schedule_deadline")) return 0L
        mainHandler.removeCallbacks(deadline)
        mainHandler.removeCallbacks(warningDeadline)
        val status = thresholdStatus(activity, rule)
        val remainingMs = status.remainingMillis
        if (status.reached) {
            forceExit(activity, rule, status)
        } else {
            prepareWarningRuleClient(activity, rule, remainingMs)
            val recheckMaxMillis = if (rule.systemUsagePending || rule.groupDailyUsagePending()) {
                SYSTEM_USAGE_PENDING_RECHECK_MS
            } else {
                RULE_RECHECK_MAX_MS
            }
            val untilWarmup = if (needsWarningRuleClient(rule)) {
                UsageMath.warningDelayMillis(remainingMs, WARNING_LEAD_MS + 10_000L).takeIf { it > 0L }
            } else null
            mainHandler.postDelayed(deadline, minOf(remainingMs, recheckMaxMillis, untilWarmup ?: Long.MAX_VALUE))
            if (
                rule.exitWarningEnabled &&
                (
                    warningShownForExtensionMs != grantedExtensionMs ||
                        !isBannerShowing(WarningBannerKind.TIME_LIMIT)
                    )
            ) {
                mainHandler.postDelayed(
                    warningDeadline,
                    UsageMath.warningDelayMillis(remainingMs, com.liuml.apptimelimiter.core.LimitTipPolicy.LEAD_MILLIS),
                )
            }
        }
        return remainingMs
    }

    private fun needsWarningRuleClient(rule: HookRule): Boolean =
        BuildConfig.MODERN_XPOSED_ENABLED && existingRuleClient == null && !warningRuleClientPending &&
            rule.perLaunchEnabled && !rule.groupEnabled &&
            (pendingExtensionRequestId != null || rule.extensionCapability == null ||
                (rule.exitWarningEnabled && rule.extensionEnabled))

    // Warm the connection before an eligible warning or a read-only receipt recovery,
    // off the target UI thread. Unknown capability may start a read, never an extension.
    private fun prepareWarningRuleClient(activity: Activity, rule: HookRule, remainingMillis: Long?) {
        val now = SystemClock.elapsedRealtime()
        if (!needsWarningRuleClient(rule) ||
            (remainingMillis == null && pendingExtensionRequestId == null) ||
            (remainingMillis != null && remainingMillis !in 1..(WARNING_LEAD_MS + 10_000L)) ||
            (lastWarningRuleClientAttempt != Long.MIN_VALUE && now - lastWarningRuleClientAttempt < WARNING_LEAD_MS)
        ) return
        warningRuleClientPending = true
        lastWarningRuleClientAttempt = now
        val app = activity.applicationContext
        diagnostic(activity, event = "WARNING_RULE_PREWARM", message = "remainingMs=$remainingMillis")
        localExtensionIo.execute {
            val acquired = runCatching {
                app.contentResolver.acquireUnstableContentProviderClient(RuleContract.CONTENT_URI)
            }
            val client = acquired.getOrNull()
            val call = runCatching { client?.call(RuleContract.METHOD_GET_RULE, packageName, null) }
            val reply = call.getOrNull()
            val ready = reply?.getBoolean(RuleContract.KEY_OK) == true
            val reason = when {
                acquired.isFailure -> "acquire_failed"
                client == null -> "no_client"
                call.isFailure -> "call_failed"
                reply == null -> "no_reply"
                !ready -> reply.getString(RuleContract.KEY_MESSAGE) ?: "denied"
                else -> "ready"
            }
            mainHandler.post {
                warningRuleClientPending = false
                if (ready && existingRuleClient == null) existingRuleClient = client
                else client?.let { runCatching { it.close() } }
                diagnostic(activity, event = "WARNING_RULE_PREWARM_RESULT", message = "result=$reason")
                if (ready && reply != null) {
                    onWarningRuleReady?.invoke(reply)
                    if (currentResumedActivity() === activity && pendingExtensionRequestId != null) {
                        recoverPersonalExtensionReceipt(activity, rule)
                    }
                }
                if (!ready && currentResumedActivity() === activity) {
                    requestProviderAccessRecovery(app, force = false) { recovered, _ ->
                        val remaining = remainingMillis?.minus(SystemClock.elapsedRealtime() - now)
                        if (recovered && (remaining == null || remaining > 0L) && currentResumedActivity() === activity) {
                            lastWarningRuleClientAttempt = Long.MIN_VALUE
                            prepareWarningRuleClient(activity, rule, remaining)
                        }
                    }
                }
            }
        }
    }

    private fun checkDeadline() {
        val activity = currentResumedActivity() ?: return
        val rule = readRule(activity, reloadFallback = true)
        if (!guardXposedUiMode(activity, rule, "deadline")) return
        if (!rule.enabled) {
            diagnostic(activity, event = "TIMER_CANCEL", message = "规则已停用")
            stopTiming()
            return
        }
        if (!enforceBlockingConditions(activity, rule, openedDuringBlockedTime = false, launchStatsPersisted = true)) {
            scheduleDeadline(activity, rule)
        }
    }

    private fun scheduleUsageMilestoneReminder(activity: Activity, rule: HookRule) {
        mainHandler.removeCallbacks(usageMilestoneDeadline)
        if (!rule.enabled || !rule.usageMilestoneReminderEnabled || exitScheduled ||
            foregroundStartedAt == NOT_RUNNING || !foregroundAdmitted ||
            activity.getSystemService(PowerManager::class.java)?.isInteractive == false
        ) {
            usageMilestones.clear()
            return
        }
        val day = LocalDate.now()
        val active = activeSegmentMillisForToday()
        if (usageMilestoneStartedAt == NOT_RUNNING) usageMilestoneStartedAt = foregroundStartedAt
        val reminderActive = SystemClock.elapsedRealtime() - usageMilestoneStartedAt
        val used = authoritativeDailyTotalMillis(activity, rule, active)
        val source = "${rule.source}/${rule.systemTodayUsedMillis >= 0L}/" +
            mirrorUsage(activity, packageName, System.currentTimeMillis()).state
        val observed = usageMilestones.observe(
            UsageMilestonePolicy.Sample("$day:$usageMilestoneStartedAt", source, reminderActive, used),
        )
        observed.change?.let {
            diagnostic(activity, event = "USAGE_MILESTONE_SAMPLE", message = "change=$it; day=$day; index=${observed.index}")
        }
        UsageMilestonePolicy.nextDelayMillis(used)?.let { mainHandler.postDelayed(usageMilestoneDeadline, it) }
        val milestone = observed.index ?: return
        val snapshot = thresholdStatus(activity, rule).snapshot.copy(
            planRemainingMillis = sessionPlanRemainingMillis().takeIf { it != NOT_RUNNING },
        )
        val schedule = evaluateSchedule(rule)
        val scheduleRemaining = schedule.millisUntilTransition(ZonedDateTime.now())
        val minimumWindow = UsageMilestonePolicy.MIN_DISPLAY_WINDOW_MILLIS
        if (!schedule.allowed || snapshot.firstReason != null ||
            listOfNotNull(snapshot.nextThresholdMillis, scheduleRemaining).any { it <= minimumWindow } ||
            !canShowUsageBanner(activity)
        ) {
            diagnostic(activity, event = "USAGE_MILESTONE_SKIPPED", message = "index=$milestone; reason=surface_or_boundary")
            return
        }
        val owner = java.util.UUID.randomUUID().toString()
        fun updateReservation(phase: String): Boolean = runCatching {
            automaticRuleCall(activity, RuleContract.METHOD_CLAIM_USAGE_MILESTONE_REMINDER, Bundle().apply {
                putString(RuleContract.KEY_DAY_TOKEN, day.toString())
                putInt(RuleContract.KEY_USAGE_MILESTONE_INDEX, milestone)
                putString(RuleContract.KEY_USAGE_MILESTONE_PHASE, phase)
                putString(RuleContract.KEY_USAGE_MILESTONE_OWNER, owner)
            })?.getBoolean(RuleContract.KEY_OK, false) == true
        }.getOrDefault(false)
        val entry = usageMilestoneStartedAt
        providerBootstrapIo.execute {
            val reserved = updateReservation("reserve")
            mainHandler.post {
                if (!reserved) {
                    diagnostic(activity, event = "USAGE_MILESTONE_SKIPPED", message = "index=$milestone; reason=reservation_denied")
                    return@post
                }
                fun finishReservation(phase: String) {
                    providerBootstrapIo.execute {
                        val success = updateReservation(phase) ||
                            (phase == "confirm" && updateReservation(phase))
                        mainHandler.post {
                            diagnostic(activity, event = "USAGE_MILESTONE_RESERVATION_FINAL",
                                message = "index=$milestone; phase=$phase; ok=$success")
                        }
                    }
                }
                val latest = lastLoadedRule
                if (latest == null || !latest.enabled || !latest.usageMilestoneReminderEnabled ||
                    latest.version != rule.version || latest.groupVersion != rule.groupVersion ||
                    latest.protectionMode != ProtectionMode.XPOSED || entry != usageMilestoneStartedAt ||
                    LocalDate.now() != day || !canShowUsageBanner(activity) ||
                    !hasUsageReminderWindow(activity, latest)
                ) {
                    finishReservation("cancel")
                    return@post
                }
                val appLabel = runCatching {
                    activity.packageManager.getApplicationLabel(activity.applicationInfo).toString()
                }.getOrDefault(packageName)
                val message = com.liuml.apptimelimiter.core.UsageReminderTextPolicy.milestone(
                    appLabel, milestone, snapshot, scheduleRemaining, isEnglish(activity, latest),
                )
                val banner = runCatching {
                    TopWarningBanner.attach(
                        activity = activity,
                        kind = WarningBannerKind.USAGE_MILESTONE,
                        title = hookText(activity, latest, "使用时长提醒", "Usage reminder"),
                        message = message,
                        remainingMillis = 1L,
                        maxProgressMillis = 1L,
                        fullScreen = false,
                        themeMode = latest.themeMode,
                        themeColor = latest.themeColor,
                        quote = null,
                    )
                }.getOrNull()
                if (banner == null) {
                    finishReservation("cancel")
                    return@post
                }
                warningBanner = banner
                usageMilestoneCancel = { finishReservation("cancel") }
                awaitBannerVisibility(
                    activity = activity,
                    banner = banner,
                    kind = WarningBannerKind.USAGE_MILESTONE,
                    notVisibleEvent = "USAGE_MILESTONE_NOT_VISIBLE",
                    onVisible = {
                        usageMilestoneCancel = null
                        finishReservation("confirm")
                        diagnostic(activity, event = "USAGE_MILESTONE_BANNER_SHOWN", message = "index=$milestone")
                        usageMilestoneDismiss = Runnable {
                            if (warningBanner === banner) dismissBanner(WarningBannerKind.USAGE_MILESTONE)
                        }.also { mainHandler.postDelayed(it, USAGE_MILESTONE_BANNER_DURATION_MS) }
                    },
                )
            }
        }
    }

    private fun showUsageMilestoneReminder() {
        val activity = currentResumedActivity() ?: return
        val rule = readRule(activity, reloadFallback = true)
        if (guardXposedUiMode(activity, rule, "usage_milestone")) scheduleUsageMilestoneReminder(activity, rule)
    }

    private fun canShowUsageBanner(activity: Activity): Boolean =
        currentResumedActivity() === activity && activity.hasWindowFocus() &&
            activity.getSystemService(PowerManager::class.java)?.isInteractive != false &&
            foregroundAdmitted && !exitScheduled && blockingState == null &&
            unifiedGate?.active != true && sessionPlanDialog?.isShowing != true &&
            !parentAuthPending && !parentOverrideAwaitingTargetResume && !temporaryParentOverrideActive &&
            warningBanner == null

    private fun hasUsageReminderWindow(activity: Activity, rule: HookRule): Boolean {
        val schedule = evaluateSchedule(rule)
        val usage = thresholdStatus(activity, rule).snapshot
        val minimumWindow = UsageMilestonePolicy.MIN_DISPLAY_WINDOW_MILLIS
        return schedule.allowed && usage.firstReason == null &&
            listOfNotNull(usage.nextThresholdMillis,
                sessionPlanRemainingMillis().takeIf { it != NOT_RUNNING },
                schedule.millisUntilTransition(ZonedDateTime.now())).none { it <= minimumWindow }
    }

    private fun scheduleMidnightRollover(rule: HookRule) {
        mainHandler.removeCallbacks(midnightDeadline)
        if (
            exitScheduled ||
            (
                !rule.dailyEnabled &&
                    !rule.groupDailyEnabled &&
                    !shouldReportUsageDuration(rule)
                ) ||
            foregroundStartedAt == NOT_RUNNING
        ) return
        val now = ZonedDateTime.now()
        val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        val delayMs = Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1L)
        mainHandler.postDelayed(midnightDeadline, delayMs)
    }

    private fun checkMidnightRollover() {
        val activity = currentResumedActivity() ?: return
        if (foregroundStartedAt == NOT_RUNNING) return
        val rule = readRule(activity, reloadFallback = true)
        if (!guardXposedUiMode(activity, rule, "midnight_rollover")) return
        if (
            !rule.enabled ||
            (
                !rule.dailyEnabled &&
                    !rule.groupDailyEnabled &&
                    !shouldReportUsageDuration(rule)
                )
        ) {
            mainHandler.removeCallbacks(midnightDeadline)
            return
        }
        val currentDay = dayToken()
        if (foregroundDayToken != currentDay) {
            val fullSegmentMillis = activeSegmentMillis()
            val todaySegmentMillis = activeSegmentMillisForToday()
            if (shouldReportUsageDuration(rule)) {
                val previousDaySegmentMillis = (fullSegmentMillis - todaySegmentMillis)
                    .coerceAtLeast(0L)
                if (previousDaySegmentMillis > 0L) {
                    recordUsageEvent(
                        activity = activity,
                        durationMillis = previousDaySegmentMillis,
                        launchIncrement = 0,
                        limitHitIncrement = 0,
                        eventDayToken = dateFromDayToken(foregroundDayToken)
                            ?: LocalDate.now().minusDays(1L).toString(),
                    )
                }
                if (todaySegmentMillis > 0L) {
                    recordUsageEvent(
                        activity = activity,
                        durationMillis = todaySegmentMillis,
                        launchIncrement = 0,
                        limitHitIncrement = 0,
                    )
                }
            }
            if (rule.perLaunchEnabled || rule.groupPerLaunchEnabled) {
                perLaunchCommittedMs = safeAdd(perLaunchCommittedMs, fullSegmentMillis)
            }
            foregroundStartedAt = SystemClock.elapsedRealtime()
            foregroundDayToken = currentDay
            val refreshedRule = readRule(activity, reloadFallback = true)
            if (refreshedRule.dailyEnabled) {
                writeDailyState(
                    activity,
                    refreshedRule,
                    UsageMath.authoritativeDailyUsedMillis(
                        todaySegmentMillis,
                        refreshedRule.systemTodayUsedMillis,
                    ),
                )
            }
            updateGroupSegmentBaseline(refreshedRule)
            diagnostic(
                activity,
                event = "DAILY_RESET",
                message = "跨午夜后每日累计已重置；今日当前段=${todaySegmentMillis / 1000.0}s",
            )
            scheduleDeadline(activity, refreshedRule)
            scheduleUsageMilestoneReminder(activity, refreshedRule)
        }
        scheduleMidnightRollover(lastLoadedRule ?: rule)
    }

    private fun scheduleGroupUsageSync(rule: HookRule) {
        mainHandler.removeCallbacks(groupUsageSync)
        if (
            !exitScheduled &&
            (rule.groupDailyEnabled || rule.groupPerLaunchEnabled) &&
            foregroundStartedAt != NOT_RUNNING
        ) {
            val delay = if (sharedGroupSessionHandoffRefreshPending) {
                sharedGroupSessionHandoffRefreshPending = false
                GROUP_SESSION_HANDOFF_REFRESH_MS
            } else {
                GROUP_USAGE_SYNC_INTERVAL_MS
            }
            mainHandler.postDelayed(groupUsageSync, delay)
        }
    }

    private fun syncGroupUsage() {
        val activity = currentResumedActivity() ?: return
        if (foregroundStartedAt == NOT_RUNNING) return
        val currentRule = readRule(activity, reloadFallback = true)
        if (!guardXposedUiMode(activity, currentRule, "group_usage_sync")) return
        if (
            !currentRule.enabled ||
            (!currentRule.groupDailyEnabled && !currentRule.groupPerLaunchEnabled)
        ) return
        commitActiveSegment(activity, currentRule)
        foregroundStartedAt = SystemClock.elapsedRealtime()
        foregroundDayToken = dayToken()
        val refreshedRule = readRule(activity, reloadFallback = true)
        if (!refreshedRule.enabled) {
            stopTiming()
            return
        }
        if (!refreshedRule.groupDailyEnabled && !refreshedRule.groupPerLaunchEnabled) {
            if (refreshedRule.hasTimedQuota()) {
                scheduleDeadline(activity, refreshedRule)
            }
            scheduleMidnightRollover(refreshedRule)
            return
        }
        updateGroupSegmentBaseline(refreshedRule)
        scheduleDeadline(activity, refreshedRule)
        if (!exitScheduled) scheduleGroupUsageSync(refreshedRule)
    }

    private fun scheduleScheduleBoundary(activity: Activity, rule: HookRule): Long? {
        if (exitScheduled) return null
        mainHandler.removeCallbacks(scheduleDeadline)
        mainHandler.removeCallbacks(scheduleWarningDeadline)
        if (!rule.hasSchedule()) return null
        val decision = evaluateSchedule(rule)
        if (!decision.allowed) {
            forceScheduleExit(activity, rule, decision, openedDuringBlockedTime = false)
            return 0L
        }
        val remainingMs = decision.millisUntilTransition(ZonedDateTime.now()) ?: return null
        mainHandler.postDelayed(scheduleDeadline, minOf(remainingMs, SCHEDULE_RECHECK_MAX_MS))
        if (rule.exitWarningEnabled && remainingMs <= SCHEDULE_RECHECK_MAX_MS) {
            mainHandler.postDelayed(
                scheduleWarningDeadline,
                UsageMath.warningDelayMillis(remainingMs, com.liuml.apptimelimiter.core.LimitTipPolicy.LEAD_MILLIS),
            )
        }
        return remainingMs
    }

    private fun checkScheduleBoundary() {
        val activity = currentResumedActivity() ?: return
        val rule = readRule(activity, reloadFallback = true)
        if (!guardXposedUiMode(activity, rule, "schedule_boundary")) return
        if (!rule.enabled) {
            stopTiming()
            return
        }
        if (!rule.hasSchedule()) {
            mainHandler.removeCallbacks(scheduleWarningDeadline)
            dismissScheduleWarning()
            return
        }
        val decision = evaluateSchedule(rule)
        if (!decision.allowed) {
            forceScheduleExit(activity, rule, decision, openedDuringBlockedTime = false)
        } else {
            scheduleScheduleBoundary(activity, rule)
        }
    }

    private fun showParentUnlockCountdown(
        activity: Activity,
        rule: HookRule,
        kind: WarningBannerKind,
        reason: String,
        incidentId: String,
        onExpired: () -> Unit,
    ) {
        val countdownGeneration = ++parentUnlockCountdownGeneration
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        if (rule.fullScreenExitWarningEnabled && canOpenTaskControl(activity) &&
            showTaskWarning(activity, rule, reason, incidentId, countdownGeneration, onExpired)) return
        runCatching {
            val banner = TopWarningBanner.attach(
                activity = activity,
                kind = kind,
                title = hookText(activity, rule, "限制已触发", "Limit reached"),
                message = hookText(
                    activity,
                    rule,
                    "5 秒后退出 · 家长可输入 PIN 临时放行",
                    "Exit in 5 seconds · a parent may enter the PIN",
                ),
                remainingMillis = WARNING_LEAD_MS,
                maxProgressMillis = WARNING_LEAD_MS,
                fullScreen = rule.fullScreenExitWarningEnabled,
                themeMode = rule.themeMode,
                themeColor = rule.themeColor,
                quote = timeQuote(activity, rule, "parent-unlock:$incidentId"),
                actionLabel = hookText(activity, rule, "PIN", "PIN"),
                actionContentDescription = hookText(
                    activity,
                    rule,
                    "使用家长 PIN 临时放行",
                    "Temporarily allow with parent PIN",
                ),
                onAction = {
                    beginParentAuthentication(
                        activity,
                        readRule(activity, true),
                        reason,
                        incidentId,
                        onDenied = onExpired,
                    )
                },
                exitLabel = hookText(activity, rule, "退出", "Exit"),
                exitContentDescription = hookText(activity, rule, "立即退出应用", "Exit app now"),
                onExit = onExpired,
            )
            warningBanner = banner
            awaitBannerVisibility(
                activity = activity,
                banner = banner,
                kind = kind,
                notVisibleEvent = "PARENT_UNLOCK_WARNING_NOT_VISIBLE",
                onVisible = {
                    parentUnlockOffered = true
                    runCatching {
                        recordUsageEvent(
                            activity = activity,
                            durationMillis = 0L,
                            launchIncrement = 0,
                            limitHitIncrement = 0,
                            incidentId = "reminder:$incidentId:$countdownGeneration",
                            reminderIncrement = 1,
                        )
                        val startedAt = SystemClock.elapsedRealtime()
                        val countdown = object : Runnable {
                            override fun run() {
                                if (countdownGeneration != parentUnlockCountdownGeneration) return
                                if (
                                    parentAuthPending || parentOverrideAwaitingTargetResume ||
                                    temporaryParentOverrideActive
                                ) return
                                val elapsed = SystemClock.elapsedRealtime() - startedAt
                                val remaining = (WARNING_LEAD_MS - elapsed).coerceAtLeast(0L)
                                if (remaining <= 0L) {
                                    dismissBanner(kind)
                                    if (countdownGeneration == parentUnlockCountdownGeneration) onExpired()
                                    return
                                }
                                warningBanner?.takeIf { it.kind == kind }?.update(
                                    hookText(activity, rule, "限制已触发", "Limit reached"),
                                    hookText(
                                        activity,
                                        rule,
                                        "${(remaining + 999L) / 1_000L} 秒后退出 · 家长可输入 PIN 临时放行",
                                        "Exit in ${(remaining + 999L) / 1_000L} seconds · parent PIN available",
                                    ),
                                    remaining,
                                )
                                mainHandler.postDelayed(this, COUNTDOWN_REFRESH_MS)
                            }
                        }
                        warningCountdown?.let(mainHandler::removeCallbacks)
                        warningCountdown = countdown
                        mainHandler.post(countdown)
                    }.onFailure { error ->
                        diagnostic(
                            activity,
                            level = "ERROR",
                            event = "PARENT_AUTH_WARNING_FAILED",
                            message = error.toString(),
                        )
                        dismissBanner(kind)
                        if (countdownGeneration == parentUnlockCountdownGeneration) onExpired()
                    }
                },
                onNotVisible = {
                    if (countdownGeneration == parentUnlockCountdownGeneration) onExpired()
                },
            )
        }.onFailure {
            diagnostic(
                activity,
                level = "ERROR",
                event = "PARENT_AUTH_WARNING_FAILED",
                message = it.toString(),
            )
            onExpired()
        }
    }

    private fun showTaskWarning(
        activity: Activity,
        rule: HookRule,
        reason: String,
        incidentId: String,
        generation: Long,
        onExpired: () -> Unit,
    ): Boolean {
        val key = "warning:$generation"
        var callback: ResultReceiver? = null
        var deadline = 0L
        var closed = false
        val timeout = Runnable {
            if (closed || taskControlKey != key) return@Runnable
            if (!parentAuthPending && !parentOverrideAwaitingTargetResume && !temporaryParentOverrideActive) {
                parentUnlockOffered = true
                onExpired()
                taskWarningClose?.invoke()
            }
        }
        val close = {
            closed = true
            mainHandler.removeCallbacks(timeout)
            callback?.send(TaskWarningActivity.DISMISS, null)
            taskWarningClose = null
            clearTaskControl(key)
        }
        val receiver = object : ResultReceiver(mainHandler) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                val shownCallback = if (resultCode == TaskControlLaunch.SHOWN) {
                    com.liuml.apptimelimiter.ipc.ResultReceiverTransport.read(resultData, TaskWarningActivity.CALLBACK)
                } else null
                if (closed || taskControlKey != key) {
                    shownCallback?.send(TaskWarningActivity.DISMISS, null)
                    return
                }
                when (resultCode) {
                    TaskControlLaunch.SHOWN -> {
                        callback = shownCallback ?: return
                        if (deadline != 0L && deadline <= SystemClock.elapsedRealtime()) {
                            timeout.run()
                            return
                        }
                        if (deadline == 0L) {
                            deadline = SystemClock.elapsedRealtime() + WARNING_LEAD_MS
                            parentUnlockOffered = true
                            taskControlVisible = true
                            diagnostic(activity, event = "TASK_CONTROL_VISIBLE", message = "surface=warning;task=${activity.taskId}")
                            runCatching {
                                recordUsageEvent(activity, 0L, 0, 0,
                                    incidentId = "reminder:$incidentId:$generation", reminderIncrement = 1)
                            }
                            mainHandler.removeCallbacks(timeout)
                            mainHandler.postAtTime(timeout, SystemClock.uptimeMillis() + WARNING_LEAD_MS)
                        }
                        callback?.send(TaskWarningActivity.CLOCK, Bundle().apply {
                            putLong(TaskWarningActivity.DEADLINE, deadline)
                        })
                    }
                    TaskControlLaunch.PIN -> {
                        if (deadline <= SystemClock.elapsedRealtime() || parentAuthPending) return
                        beginParentAuthentication(activity, readRule(activity, true), reason, incidentId,
                            onDenied = { onExpired(); close() }, allowProviderRecovery = false,
                            launchChallenge = { token ->
                                checkNotNull(callback).send(TaskWarningActivity.CHALLENGE, Bundle().apply {
                                    putString(ParentUnlockActivity.EXTRA_TOKEN, token)
                                })
                            })
                    }
                    TaskControlLaunch.EXIT -> if (!parentAuthPending) timeout.run()
                    TaskControlLaunch.PIN_UNAVAILABLE -> {
                        clearParentAuthStateAfterWarningLaunchFailure()
                        timeout.run()
                    }
                    TaskControlLaunch.REJECTED -> timeout.run()
                }
            }
        }
        val intent = Intent()
            .putExtra("target_package", packageName)
            .putExtra(TaskControlLaunch.RESPONSE, receiver)
            .putExtra(TaskWarningActivity.DURATION, WARNING_LEAD_MS)
            .putExtra(TaskWarningActivity.ENGLISH, isEnglish(activity, rule))
            .putExtra(TaskWarningActivity.THEME_MODE, rule.themeMode.name)
            .putExtra(TaskWarningActivity.THEME_COLOR, rule.themeColor.name)
            .putExtra(TaskWarningActivity.QUOTE, timeQuote(activity, rule, "parent-unlock:$incidentId"))
        if (!startTaskControl(activity, key, intent, TaskWarningActivity::class.java)) return false
        freezeForegroundForOverlay(activity, rule)
        taskWarningClose = close
        mainHandler.postDelayed(timeout, EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT_MS)
        return true
    }

    private fun clearParentAuthStateAfterWarningLaunchFailure() {
        parentAuthGeneration++
        parentAuthPoll?.let(mainHandler::removeCallbacks)
        parentAuthPoll = null
        parentAuthPending = false
        parentAuthToken = ""
        parentAuthReason = ""
        parentAuthFailureAction = null
    }

    private fun beginParentAuthentication(
        activity: Activity,
        rule: HookRule,
        reason: String,
        incidentId: String,
        onDenied: (() -> Unit)? = null,
        allowProviderRecovery: Boolean = true,
        launchChallenge: ((String) -> Unit)? = null,
    ) {
        if (
            !rule.childLockEnabled || parentAuthPending ||
            parentOverrideAwaitingTargetResume || temporaryParentOverrideActive
        ) return
        val authGeneration = ++parentAuthGeneration
        parentAuthOriginTask = activity.taskId
        lastPinActivationResult = ""
        parentUnlockCountdownGeneration++
        parentAuthFailureAction = null
        suspendSessionPlanForParentOverride(activity, "auth_started")
        diagnostic(
            activity,
            event = "PARENT_AUTH_BUTTON_TAPPED",
            message = "source=hook reason=$reason",
        )
        val providerAttempt = runCatching {
            activity.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_CREATE_PARENT_AUTH_CHALLENGE,
                packageName,
                Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                    putString(RuleContract.KEY_INCIDENT_ID, incidentId.take(300))
                    putString(RuleContract.KEY_PARENT_AUTH_REASON, reason.take(80))
                    putBoolean(RuleContract.KEY_PARENT_AUTH_TASK_ENTRY, launchChallenge == null)
                },
            )
        }
        val result = providerAttempt.getOrNull()
        val token = result?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
            ?.getString(RuleContract.KEY_PARENT_AUTH_TOKEN).orEmpty()
        if (token.isBlank()) {
            val providerError = providerAttempt.exceptionOrNull()
            if (allowProviderRecovery && providerError != null) {
                parentAuthPending = true
                parentAuthReason = reason
                parentAuthFailureAction = onDenied
                warningCountdown?.let(mainHandler::removeCallbacks)
                warningCountdown = null
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "RULE_PROVIDER_FOREGROUND_BOOTSTRAP_REQUESTED",
                    message = "reason=$reason, error=${providerError.javaClass.simpleName}:${providerError.message.orEmpty().take(100)}",
                )
                requestForegroundProviderAccessRecovery(activity, authGeneration) { recovered, detail ->
                    parentAuthPending = false
                    if (authGeneration != parentAuthGeneration) return@requestForegroundProviderAccessRecovery
                    parentAuthReason = ""
                    parentAuthFailureAction = null
                    if (
                        recovered && !activity.isFinishing && !activity.isDestroyed &&
                        resumedActivities.contains(activity)
                    ) {
                        beginParentAuthentication(
                            activity = activity,
                            rule = readRule(activity, true),
                            reason = reason,
                            incidentId = incidentId,
                            onDenied = onDenied,
                            allowProviderRecovery = false,
                            launchChallenge = launchChallenge,
                        )
                    } else if (
                        detail.startsWith("provider_not_ready") &&
                        parentAuthProviderRetryGeneration != authGeneration
                    ) {
                        // REV-C4 / A-26: "provider not ready" is a race with the manager's own cold
                        // start, not a verdict. Spend one retry after the standard back-off before
                        // any denial, so the parent sees a working button instead of a dead end.
                        parentAuthProviderRetryGeneration = authGeneration
                        diagnostic(
                            activity,
                            level = "WARN",
                            event = "RULE_PROVIDER_FOREGROUND_BOOTSTRAP_RETRY",
                            message = "reason=$reason, detail=${detail.take(120)}, delay=${PROVIDER_BOOTSTRAP_RETRY_MILLIS}",
                        )
                        mainHandler.postDelayed({
                            if (authGeneration != parentAuthGeneration) return@postDelayed
                            if (activity.isFinishing || activity.isDestroyed) return@postDelayed
                            if (!resumedActivities.contains(activity)) return@postDelayed
                            beginParentAuthentication(
                                activity = activity,
                                rule = readRule(activity, true),
                                reason = reason,
                                incidentId = incidentId,
                                onDenied = onDenied,
                                allowProviderRecovery = true,
                                launchChallenge = launchChallenge,
                            )
                        }, PROVIDER_BOOTSTRAP_RETRY_MILLIS)
                    } else {
                        diagnostic(
                            activity,
                            level = "ERROR",
                            event = "RULE_PROVIDER_FOREGROUND_BOOTSTRAP_FAILED",
                            message = "reason=$reason, detail=${detail.take(120)}",
                        )
                        Toast.makeText(
                            activity,
                            hookText(
                                activity,
                                rule,
                                "无法启动家长验证，请稍后重试",
                                "Could not start parent verification. Try again shortly.",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                        onDenied?.invoke()
                    }
                }
                return
            }
            val failure = result?.getString(RuleContract.KEY_MESSAGE).orEmpty().ifBlank {
                providerError?.let { "${it.javaClass.simpleName}:${it.message.orEmpty()}" }
                    ?: "empty_response"
            }
            diagnostic(
                activity,
                level = "ERROR",
                event = "PARENT_AUTH_CHALLENGE_FAILED",
                message = "Provider 未签发挑战；reason=$reason, failure=${failure.take(120)}",
            )
            Toast.makeText(
                activity,
                hookText(
                    activity,
                    rule,
                    when (failure) {
                        "child_lock_disabled" -> "管控锁尚未开启，请先在时停设置中开启"
                        "child_lock_pin_missing" -> "管控锁 PIN 数据不可用，请打开时停重新设置 PIN"
                        "hook_not_controller" -> "保护模式已经切换，请强停并重新打开目标应用"
                        "invalid_challenge_fields" -> "当前管控会话已过期，请强停并重新打开目标应用"
                        "rule_not_configured" -> "该应用的规则存储尚未同步，请打开时停重新保存规则"
                        else -> "无法打开家长验证，请检查管控锁设置"
                    },
                    when (failure) {
                        "child_lock_disabled" -> "Control Lock is disabled in Time Stop settings."
                        "child_lock_pin_missing" -> "Control Lock PIN data is unavailable. Set the PIN again in Time Stop."
                        "hook_not_controller" -> "The protection mode changed. Force stop and reopen the target app."
                        "invalid_challenge_fields" -> "The control session is outdated. Force stop and reopen the target app."
                        "rule_not_configured" -> "The saved rule has not synchronized. Open Time Stop and save this app's rule again."
                        else -> "Could not open parent verification. Check Control Lock settings."
                    },
                ),
                Toast.LENGTH_LONG,
            ).show()
            if (launchChallenge != null) onDenied?.invoke()
            return
        }
        parentAuthPending = true
        parentAuthToken = token
        parentAuthReason = reason
        parentAuthFailureAction = onDenied
        warningCountdown?.let(mainHandler::removeCallbacks)
        warningCountdown = null
        diagnostic(
            activity,
            event = "PARENT_AUTH_HANDOFF_STARTED",
            message = "reason=$reason, incident=${incidentId.take(80)}",
        )
        val intent = Intent().apply {
            setClassName(BuildConfig.APPLICATION_ID, ParentUnlockActivity::class.java.name)
            action = ParentUnlockActivity.ACTION_HOOK_TASK_ENTRY
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(ParentUnlockActivity.EXTRA_TOKEN, token)
        }
        runCatching {
            if (launchChallenge == null) {
                // NEW_TASK would drop the result recipient. API 34+ shares the actual launch UID as well.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val options = ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
                    activity.startActivityForResult(intent, PARENT_AUTH_TASK_ENTRY_REQUEST_CODE, options)
                } else {
                    activity.startActivityForResult(intent, PARENT_AUTH_TASK_ENTRY_REQUEST_CODE)
                }
            } else {
                launchChallenge(token)
            }
        }
            .onSuccess {
                diagnostic(
                    activity,
                    event = "PARENT_AUTH_ACTIVITY_LAUNCH_REQUESTED",
                    message = "source=hook reason=$reason task=${if (launchChallenge == null) "verified_result" else "manager_bridge"}",
                )
                scheduleParentAuthStatusPoll(activity, rule, authGeneration)
            }
            .onFailure { error ->
                parentAuthPending = false
                parentAuthToken = ""
                parentAuthReason = ""
                val failureAction = parentAuthFailureAction
                parentAuthFailureAction = null
                diagnostic(
                    activity,
                    level = "ERROR",
                    event = "PARENT_AUTH_ACTIVITY_FAILED",
                    message = error.toString(),
                )
                Toast.makeText(
                    activity,
                    hookText(
                        activity,
                        rule,
                        "无法打开 PIN 验证页面",
                        "Unable to open PIN verification",
                    ),
                    Toast.LENGTH_LONG,
                ).show()
                failureAction?.invoke()
            }
    }

    private fun scheduleParentAuthStatusPoll(
        activity: Activity,
        rule: HookRule,
        authGeneration: Long,
    ) {
        parentAuthPoll?.let(mainHandler::removeCallbacks)
        val startedAt = SystemClock.elapsedRealtime()
        val poll = object : Runnable {
            override fun run() {
                if (authGeneration != parentAuthGeneration) return
                val token = parentAuthToken
                if (!parentAuthPending || token.isBlank()) return
                val status = runCatching {
                    activity.contentResolver.call(
                        RuleContract.CONTENT_URI,
                        RuleContract.METHOD_GET_PARENT_AUTH_STATUS,
                        packageName,
                        Bundle().apply {
                            putString(RuleContract.KEY_PARENT_AUTH_TOKEN, token)
                            putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                        },
                    )
                }.getOrNull()?.getString(RuleContract.KEY_PARENT_AUTH_STATUS).orEmpty()
                when (status) {
                    "GRANTED" -> {
                        parentAuthPending = false
                        parentAuthToken = ""
                        parentOverrideAwaitingTargetResume = true
                        parentUnlockCountdownGeneration++
                        taskWarningClose?.invoke()
                        dismissWarning(resetForCurrentLimit = false)
                        dismissScheduleWarning()
                        exitScheduled = false
                        parentAuthFailureAction = null
                        val resumed = currentResumedActivity()?.takeIf(::isParentAuthTargetResumed)
                            ?: resumedActivities.firstOrNull(::isParentAuthTargetResumed)
                        if (resumed != null) {
                            diagnostic(resumed, event = "TEMPORARY_OVERRIDE_RESUME_ALREADY_OBSERVED",
                                message = "task=${resumed.taskId}")
                            activateParentOverrideAfterTargetResume(resumed)
                            if (!parentOverrideAwaitingTargetResume && !temporaryParentOverrideActive) {
                                processResumedActivity(resumed, true, resumed, false)
                            }
                        } else {
                            scheduleParentOverrideReturnTimeout(activity, authGeneration)
                            diagnostic(activity, event = "TEMPORARY_OVERRIDE_WAITING_FOR_RESUME",
                                message = "task=$parentAuthOriginTask, reason=$parentAuthReason")
                        }
                    }
                    "DENIED", "TIMED_OUT", "INVALID" -> {
                        parentAuthPending = false
                        parentAuthToken = ""
                        parentAuthReason = ""
                        val failureAction = parentAuthFailureAction
                        parentAuthFailureAction = null
                        diagnostic(
                            activity,
                            level = "WARN",
                            event = if (status == "TIMED_OUT") {
                                "PARENT_AUTH_TIMEOUT"
                            } else {
                                "PARENT_AUTH_FAILED"
                            },
                            message = "status=$status",
                        )
                        failureAction?.invoke()
                        finalizeBackgroundAfterParentAuth(activity)
                    }
                    else -> {
                        if (
                            SystemClock.elapsedRealtime() - startedAt <
                            ParentUnlockActivity.MAX_WAIT_MILLIS + 1_000L
                        ) {
                            mainHandler.postDelayed(this, PARENT_AUTH_POLL_MILLIS)
                        } else {
                            parentAuthPending = false
                            parentAuthToken = ""
                            parentAuthReason = ""
                            val failureAction = parentAuthFailureAction
                            parentAuthFailureAction = null
                            diagnostic(
                                activity,
                                level = "WARN",
                                event = "PARENT_AUTH_TIMEOUT",
                                message = "status_poll_timeout",
                            )
                            failureAction?.invoke()
                            finalizeBackgroundAfterParentAuth(activity)
                        }
                    }
                }
            }
        }
        parentAuthPoll = poll
        mainHandler.post(poll)
    }

    private fun finalizeBackgroundAfterParentAuth(activity: Activity) {
        mainHandler.postDelayed(
            {
                if (
                    !parentAuthPending && !parentOverrideAwaitingTargetResume &&
                    resumedActivities.isEmpty
                ) {
                    finalizeProcessBackground(activity)
                }
            },
            PARENT_AUTH_RETURN_GRACE_MS,
        )
    }

    private fun scheduleParentOverrideReturnTimeout(activity: Activity, authGeneration: Long) {
        parentOverrideReturnTimeout?.let(mainHandler::removeCallbacks)
        val timeout = Runnable {
            if (
                authGeneration != parentAuthGeneration ||
                !parentOverrideAwaitingTargetResume ||
                resumedActivities.firstOrNull(::isParentAuthTargetResumed) != null
            ) return@Runnable
            diagnostic(
                activity,
                level = "WARN",
                event = "TEMPORARY_OVERRIDE_RESUME_TIMEOUT",
                message = "目标应用未在验证后恢复，撤销尚未激活的临时授权",
            )
            revokeTemporaryParentOverride(activity, "target_resume_timeout")
            parentAuthReason = ""
            val resumed = currentResumedActivity()
            if (resumed == null) finalizeProcessBackground(activity)
            else processResumedActivity(resumed, true, resumed, false)
        }
        parentOverrideReturnTimeout = timeout
        mainHandler.postDelayed(timeout, PARENT_OVERRIDE_RESUME_TIMEOUT_MS)
    }

    private fun isParentAuthTargetResumed(activity: Activity): Boolean =
        ParentControlSessionPolicy.isMatchingGrantedReturn(parentAuthOriginTask, activity.taskId,
            resumedActivities.contains(activity) && !activity.isFinishing && !activity.isDestroyed)

    private fun activateParentOverrideAfterTargetResume(activity: Activity) {
        skipOpenUsageTipOnResume = true
        parentOverrideReturnTimeout?.let(mainHandler::removeCallbacks)
        parentOverrideReturnTimeout = null
        parentOverrideAwaitingTargetResume = false
        val rule = readRule(activity, reloadFallback = true)
        refreshTemporaryParentOverride(activity, rule)
        if (parentOverrideAwaitingTargetResume) return // The original authority retry is still active.
        if (!temporaryParentOverrideActive) {
            parentAuthReason = ""
            diagnostic(
                activity,
                level = "WARN",
                event = "TEMPORARY_OVERRIDE_ACTIVATION_FAILED",
                message = "目标应用已恢复，但临时授权不存在或已失效",
            )
            parentUnlockOffered = false
            return
        }
        finishParentOverrideActivation(activity)
    }

    private fun finishParentOverrideActivation(activity: Activity) {
        val reason = parentAuthReason
        parentAuthReason = ""
        if (reason == "SESSION_PLAN") cancelSessionPlan(dismissDialog = true)
        parentUnlockCountdownGeneration++
        warningCountdown?.let(mainHandler::removeCallbacks)
        warningCountdown = null
        suspendSessionPlanForParentOverride(activity, "override_activated")
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        exitScheduled = false
        diagnostic(
            activity,
            event = "TEMPORARY_OVERRIDE_ACTIVATED",
            message = "session=$processSessionId, expiresAtElapsed=$temporaryParentOverrideExpiresAtElapsedMillis",
        )
    }

    private fun scheduleParentOverrideExpiry(activity: Activity) {
        cancelParentOverrideExpiry()
        val delay = (
            temporaryParentOverrideExpiresAtElapsedMillis - SystemClock.elapsedRealtime()
            ).coerceAtLeast(0L)
        if (delay <= 0L) return
        val expectedExpiry = temporaryParentOverrideExpiresAtElapsedMillis
        val callback = Runnable {
            if (
                !temporaryParentOverrideActive ||
                temporaryParentOverrideExpiresAtElapsedMillis != expectedExpiry
            ) return@Runnable
            val resumed = currentResumedActivity() ?: return@Runnable
            val latestRule = readRule(resumed, reloadFallback = true)
            refreshTemporaryParentOverride(resumed, latestRule)
            if (temporaryParentOverrideActive) return@Runnable
            parentUnlockOffered = false
            diagnostic(
                resumed,
                event = "TEMPORARY_OVERRIDE_EXPIRED",
                message = "固定放行时间已到，重新执行当前限制；expiresAtElapsed=$expectedExpiry",
            )
            processResumedActivity(
                activity = resumed,
                processWasForeground = true,
                previousActivity = resumed,
                resumedDuringHandoff = false,
            )
        }
        parentOverrideExpiry = callback
        mainHandler.postDelayed(callback, delay)
    }

    private fun cancelParentOverrideExpiry() {
        parentOverrideExpiry?.let(mainHandler::removeCallbacks)
        parentOverrideExpiry = null
    }

    private fun HookRule.isNonAuthoritativeParentRule(): Boolean =
        BuildConfig.MODERN_XPOSED_ENABLED && (source == "xsharedpreferences" || source == "local_cache")

    private fun fallbackParentWindowConfirmed(activity: Activity): Boolean =
        currentResumedActivity() === activity && resumedActivities.contains(activity) &&
            !activity.isFinishing && !activity.isDestroyed &&
            canOpenTaskControl(activity) && runCatching {
                activity.getSystemService(PowerManager::class.java)?.isInteractive == true &&
                    activity.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == false
            }.getOrDefault(false)

    private fun readParentOverrideStatus(activity: Activity, binding: String? = null): Bundle? = runCatching {
        activity.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_HAS_PARENT_OVERRIDE,
            packageName, Bundle().apply {
                putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                binding?.let { putString(RuleContract.KEY_PARENT_ACTIVATION_BINDING, it) }
            })
    }.getOrNull()

    private fun clearFallbackParentRetry() {
        fallbackParentOverrideScope = null
        parentOverrideAwaitingTargetResume = false
        pendingActivationRetry?.let(mainHandler::removeCallbacks)
        pendingActivationRetry = null
    }

    private fun refreshTemporaryParentOverride(
        activity: Activity, rule: HookRule, probeTaskReturn: Boolean = false,
        probeFallbackReturn: Boolean = false, fallbackRetry: FallbackParentOverrideScope? = null,
    ) {
        val fallbackProbe = !rule.childLockEnabled && rule.isNonAuthoritativeParentRule() && probeFallbackReturn &&
            !parentAuthPending && !parentOverrideAwaitingTargetResume && !temporaryParentOverrideActive &&
            parentAuthReason.isBlank()
        val scopedPending = fallbackParentOverrideScope.takeIf { parentOverrideAwaitingTargetResume }
        val fallbackContinuation = scopedPending?.matches(activity, rule) == true &&
            (rule.childLockEnabled || rule.isNonAuthoritativeParentRule()) && fallbackParentWindowConfirmed(activity) &&
            activity.hasWindowFocus() && SystemClock.elapsedRealtime() <
            minOf(pendingActivationUntil, scopedPending.pendingDeadline)
        if (fallbackRetry != null) {
            if (scopedPending !== fallbackRetry) return
            if (!fallbackContinuation) {
                clearFallbackParentRetry()
                return
            }
        } else if (scopedPending != null) {
            if (fallbackContinuation) return // Only the scheduled authority retry can attempt activation.
            clearFallbackParentRetry()
        }
        if (!rule.childLockEnabled && !fallbackProbe && !fallbackContinuation) {
            // An override opened through the fallback may only remain active when the
            // authority still confirms the original fixed deadline. Never activate from here.
            val activeScope = fallbackParentOverrideScope
            if (rule.isNonAuthoritativeParentRule() && temporaryParentOverrideActive &&
                activeScope?.matches(activity, rule) == true &&
                SystemClock.elapsedRealtime() < temporaryParentOverrideExpiresAtElapsedMillis &&
                fallbackParentWindowConfirmed(activity)
            ) {
                val status = readParentOverrideStatus(activity, activeScope.binding)
                if (status?.getBoolean(RuleContract.KEY_OK, false) == true &&
                    status.getBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, false) &&
                    status.getString(RuleContract.KEY_PARENT_ACTIVATION_BINDING) == activeScope.binding &&
                    status.getLong(RuleContract.KEY_PARENT_OVERRIDE_EXPIRES_AT_ELAPSED_MS, 0L) ==
                        temporaryParentOverrideExpiresAtElapsedMillis &&
                    SystemClock.elapsedRealtime() < temporaryParentOverrideExpiresAtElapsedMillis &&
                    fallbackParentWindowConfirmed(activity)
                ) return
            }
            fallbackParentOverrideScope = null
            temporaryParentOverrideActive = false
            temporaryParentOverrideExpiresAtElapsedMillis = 0L
            cancelParentOverrideExpiry()
            return
        }
        val coldWithoutLocalAuth = BuildConfig.MODERN_XPOSED_ENABLED && existingRuleClient == null &&
            !parentAuthPending && !parentOverrideAwaitingTargetResume && !temporaryParentOverrideActive &&
            parentAuthReason.isBlank()
        if (coldWithoutLocalAuth && !probeTaskReturn && !fallbackContinuation) return
        // Apps such as Douyin keep a translucent splash window focused while the resumed activity
        // never receives window focus. Requiring hasWindowFocus() here made the post-PIN override
        // permanently read-only, so the target was blocked again after the 2 s activation window.
        val activationAllowed = resumedActivities.contains(activity) && !activity.isFinishing && !activity.isDestroyed &&
            (!(parentAuthPending || parentOverrideAwaitingTargetResume || parentAuthReason.isNotBlank()) ||
                parentAuthOriginTask < 0 || isParentAuthTargetResumed(activity))
        if (fallbackRetry != null && !activationAllowed) {
            clearFallbackParentRetry()
            return
        }
        var fallbackScope = fallbackRetry
        val focusedBeforeRead = fallbackProbe && activity.hasWindowFocus()
        if (coldWithoutLocalAuth || fallbackProbe) {
            // The manager owns PIN verification for a same-task restriction page. The Hook has
            // no local challenge state. Read the authority once before reapplying the limit.
            // This probe is read-only. Activation below still requires the original resumed
            // process, its capability and the Provider's pending allowance for the same session.
            if (!activationAllowed || (fallbackProbe && !fallbackParentWindowConfirmed(activity))) return
            val status = readParentOverrideStatus(activity)
            if (status?.getBoolean(RuleContract.KEY_OK, false) != true ||
                !status.getBoolean(RuleContract.KEY_PARENT_OVERRIDE_PENDING, false) &&
                (fallbackProbe || !status.getBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, false))
            ) {
                diagnostic(activity, event = "PIN_TASK_RETURN_OVERRIDE",
                    message = if (status?.getBoolean(RuleContract.KEY_OK, false) == true) "result=no_allowance" else "result=unavailable")
                return
            }
            if (fallbackProbe) {
                val pendingCreatedAt = status.getLong("parent_pending_created_elapsed_ms", 0L)
                val pendingDeadline = status.getLong(RuleContract.KEY_PARENT_PENDING_DEADLINE, 0L)
                val binding = status.getString(RuleContract.KEY_PARENT_ACTIVATION_BINDING)
                val now = SystemClock.elapsedRealtime()
                if (pendingCreatedAt <= 0L || status.getBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, false) ||
                    binding?.length != 36 || now !in pendingCreatedAt until pendingDeadline ||
                    (focusedBeforeRead && !activity.hasWindowFocus()) ||
                    !fallbackParentWindowConfirmed(activity)
                ) return
                fallbackScope = FallbackParentOverrideScope(WeakReference(activity), activity.taskId, rule,
                    pendingCreatedAt, pendingDeadline, binding)
            }
        }
        val approvedFallbackScope = fallbackScope
        val previousExpiry = temporaryParentOverrideExpiresAtElapsedMillis.takeIf { temporaryParentOverrideActive }
        if (activationAllowed && controlResumeCapability.isBlank()) {
            controlResumeCapability = runCatching { activity.contentResolver.call(RuleContract.CONTENT_URI,
                RuleContract.METHOD_REGISTER_CONTROL_RESUME, packageName, Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                })?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty() }.getOrDefault("")
        }
        if (approvedFallbackScope != null &&
            (!fallbackParentWindowConfirmed(activity) ||
                ((focusedBeforeRead || fallbackRetry != null) && !activity.hasWindowFocus()) ||
                SystemClock.elapsedRealtime() >= approvedFallbackScope.pendingDeadline)
        ) {
            clearFallbackParentRetry()
            return
        }
        val response = runCatching {
            activity.contentResolver.call(
                RuleContract.CONTENT_URI,
                if (activationAllowed) RuleContract.METHOD_ACTIVATE_PARENT_OVERRIDE else RuleContract.METHOD_HAS_PARENT_OVERRIDE,
                packageName,
                Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                    putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, controlResumeCapability)
                    approvedFallbackScope?.let { putString(RuleContract.KEY_PARENT_ACTIVATION_BINDING, it.binding) }
                },
            )
        }.getOrNull()
        temporaryParentOverrideActive = response?.let {
            it.getBoolean(RuleContract.KEY_OK, false) &&
                it.getBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, false) &&
                (approvedFallbackScope == null ||
                    it.getString(RuleContract.KEY_PARENT_ACTIVATION_BINDING) == approvedFallbackScope.binding &&
                    it.getLong(RuleContract.KEY_PARENT_OVERRIDE_EXPIRES_AT_ELAPSED_MS, 0L) >
                    SystemClock.elapsedRealtime() && fallbackParentWindowConfirmed(activity))
        } == true
        val pending = response?.getBoolean(RuleContract.KEY_PARENT_OVERRIDE_PENDING, false) == true &&
            (approvedFallbackScope == null || response.getBoolean(RuleContract.KEY_OK, false) &&
                response.getLong("parent_pending_created_elapsed_ms", 0L) == approvedFallbackScope.pendingCreatedAt &&
                response.getLong(RuleContract.KEY_PARENT_PENDING_DEADLINE, 0L) == approvedFallbackScope.pendingDeadline &&
                response.getString(RuleContract.KEY_PARENT_ACTIVATION_BINDING) == approvedFallbackScope.binding)
        if (activationAllowed && (parentAuthPending || parentOverrideAwaitingTargetResume ||
                parentAuthReason.isNotBlank() || probeTaskReturn)) {
            val reason = response?.getString(RuleContract.KEY_MESSAGE).orEmpty()
            val result = when {
                temporaryParentOverrideActive -> "activated"
                pending -> "pending"
                response?.getBoolean(RuleContract.KEY_OK, false) == true -> "no_allowance"
                else -> "denied_or_unavailable"
            }
            val deadline = response?.getLong(RuleContract.KEY_PARENT_OVERRIDE_EXPIRES_AT_ELAPSED_MS, 0L) ?: 0L
            val detail = "task=${activity.taskId}; result=$result; reason=$reason; expiresAtElapsed=$deadline"
            if (lastPinActivationResult != detail) {
                lastPinActivationResult = detail
                diagnostic(activity, event = "PIN_RESUME_ACTIVATION", message = detail)
            }
            // Another lifecycle may have replaced the cached process registration. Renew it
            // once for this PIN confirmation, using the same authenticated Binder route.
            if (pending && reason == "resume_capability_unconfirmed" && activationProofRefresh != parentAuthGeneration) {
                activationProofRefresh = parentAuthGeneration
                controlResumeCapability = ""
            }
        }
        if (coldWithoutLocalAuth) {
            val result = when {
                temporaryParentOverrideActive -> "activated"
                pending -> "pending"
                response?.getBoolean(RuleContract.KEY_OK, false) == true -> "no_allowance"
                else -> "unavailable"
            }
            diagnostic(activity, event = "PIN_TASK_RETURN_OVERRIDE", message = "result=$result")
        }
        if (pending && !temporaryParentOverrideActive) {
            // A different window cannot spend either the authority or this task's retry window.
            if (!activationAllowed) return
            val identity = response?.getLong("parent_pending_created_elapsed_ms", 0L) ?: 0L
            val now = SystemClock.elapsedRealtime()
            if (pendingActivationIdentity != identity) {
                pendingActivationIdentity = identity
                pendingActivationUntil = now + 2_000L
            }
            parentOverrideAwaitingTargetResume = now < pendingActivationUntil
            pendingActivationRetry?.let(mainHandler::removeCallbacks)
            if (parentOverrideAwaitingTargetResume) {
                val retry = Runnable {
                    pendingActivationRetry = null
                    if (!resumedActivities.contains(activity) || activity.isFinishing || activity.isDestroyed) {
                        if (approvedFallbackScope != null && fallbackParentOverrideScope === approvedFallbackScope) {
                            clearFallbackParentRetry()
                        }
                        return@Runnable
                    }
                    val current = readRule(activity, reloadFallback = true)
                    if (current.version != rule.version || current.groupVersion != rule.groupVersion ||
                        current.protectionModeGeneration != rule.protectionModeGeneration) {
                        parentOverrideAwaitingTargetResume = false
                    }
                    if (approvedFallbackScope == null) {
                        refreshTemporaryParentOverride(activity, current)
                    } else if (parentOverrideAwaitingTargetResume) {
                        refreshTemporaryParentOverride(activity, current, fallbackRetry = approvedFallbackScope)
                    } else if (fallbackParentOverrideScope === approvedFallbackScope) {
                        clearFallbackParentRetry()
                    }
                    if (!parentOverrideAwaitingTargetResume) {
                        if (temporaryParentOverrideActive && !parentAuthPending && parentAuthReason.isNotBlank()) {
                            finishParentOverrideActivation(activity)
                        } else if (!temporaryParentOverrideActive) {
                            if (!parentAuthPending) parentAuthReason = ""
                            parentUnlockOffered = true
                        }
                        processResumedActivity(activity, true, activity, false)
                    }
                }
                pendingActivationRetry = retry
                mainHandler.postDelayed(retry, 250L)
            } else parentUnlockOffered = true
        } else {
            parentOverrideAwaitingTargetResume = false
            pendingActivationRetry?.let(mainHandler::removeCallbacks)
            pendingActivationRetry = null
        }
        temporaryParentOverrideExpiresAtElapsedMillis = if (temporaryParentOverrideActive) {
            response?.getLong(
                RuleContract.KEY_PARENT_OVERRIDE_EXPIRES_AT_ELAPSED_MS,
                0L,
            ) ?: 0L
        } else {
            0L
        }
        fallbackParentOverrideScope = when {
            parentOverrideAwaitingTargetResume -> approvedFallbackScope
            temporaryParentOverrideActive -> approvedFallbackScope ?: fallbackParentOverrideScope?.takeIf {
                previousExpiry == temporaryParentOverrideExpiresAtElapsedMillis && it.matches(activity, rule)
            }
            else -> null
        }
        if (temporaryParentOverrideActive) {
            scheduleParentOverrideExpiry(activity)
        } else {
            cancelParentOverrideExpiry()
        }
    }

    private fun revokeTemporaryParentOverride(activity: Activity, reason: String) {
        if (!temporaryParentOverrideActive && !parentOverrideAwaitingTargetResume) return
        runCatching {
            activity.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_REVOKE_PARENT_OVERRIDE,
                packageName,
                Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                },
            )
        }
        temporaryParentOverrideActive = false
        fallbackParentOverrideScope = null
        temporaryParentOverrideExpiresAtElapsedMillis = 0L
        parentOverrideAwaitingTargetResume = false
        cancelParentOverrideExpiry()
        parentOverrideReturnTimeout?.let(mainHandler::removeCallbacks)
        parentOverrideReturnTimeout = null
        parentUnlockOffered = false
        diagnostic(
            activity,
            event = "TEMPORARY_OVERRIDE_REVOKED",
            message = "reason=$reason",
        )
    }

    private fun forceScheduleExit(
        activity: Activity,
        rule: HookRule,
        decision: ScheduleDecision,
        openedDuringBlockedTime: Boolean,
        evaluatedSnapshot: RuleDecisionSnapshot? = null,
    ) {
        if (!guardXposedUiMode(activity, rule, "schedule_exit")) return
        if (temporaryParentOverrideActive) refreshTemporaryParentOverride(activity, rule)
        if (temporaryParentOverrideActive || parentAuthPending || parentOverrideAwaitingTargetResume) return
        if (rule.childLockEnabled && !parentUnlockOffered) {
            val incident = "schedule:${rule.version}:${rule.groupVersion}:${decision.nextTransition}"
            showParentUnlockCountdown(
                activity,
                rule,
                WarningBannerKind.SCHEDULE,
                "SCHEDULE",
                incident,
            ) {
                enforceBlockingConditions(activity, readRule(activity, true), openedDuringBlockedTime, false)
            }
            return
        }
        if (exitScheduled) return
        if (
            rule.limitEnforcementMode.usesBreakPage() &&
            !blockingOverlayFallback
        ) {
            if (blockForSchedule(activity, rule, decision, openedDuringBlockedTime, evaluatedSnapshot)) return
            blockingOverlayFallback = true
        }
        exitScheduled = true
        cancelSessionPlan(dismissDialog = true)
        val scheduleHit = reportScheduleLimitHit(activity, rule, decision)
        val statsPersisted = scheduleHit.statsPersisted
        if (foregroundStartedAt != NOT_RUNNING) commitActiveSegment(activity, rule)
        mainHandler.removeCallbacks(deadline)
        mainHandler.removeCallbacks(warningDeadline)
        mainHandler.removeCallbacks(scheduleDeadline)
        mainHandler.removeCallbacks(scheduleWarningDeadline)
        mainHandler.removeCallbacks(midnightDeadline)
        mainHandler.removeCallbacks(groupUsageSync)
        mainHandler.removeCallbacks(usageMilestoneDeadline)
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        val nextAllowed = formatNextTransition(activity, rule, decision)
        diagnostic(
            activity,
            level = "WARN",
            event = if (openedDuringBlockedTime) "SCHEDULE_DENIED" else "SCHEDULE_BOUNDARY_REACHED",
            message = "当前时段不可使用；app=${rule.scheduleEnabled}/${rule.scheduleMode}/${ScheduleCodec.encode(rule.scheduleWindows)}, group=${rule.groupScheduleEnabled}/${rule.groupScheduleMode}/${ScheduleCodec.encode(rule.groupScheduleWindows)}, nextAllowed=$nextAllowed, cooldownStarted=false, hitRecorded=${scheduleHit.recorded}, source=${rule.source}, pid=${Process.myPid()}",
        )
        val message = if (nextAllowed == null) {
            hookText(activity, rule, "当前处于不可用时段", "This time is unavailable")
        } else {
            hookText(
                activity,
                rule,
                "当前处于不可用时段，下次可用：$nextAllowed",
                "This time is unavailable. Next available: $nextAllowed",
            )
        }
        finishTarget(activity, message, statsPersisted, scheduleRootExit = true)
    }

    private fun forceExit(
        activity: Activity,
        rule: HookRule,
        status: ThresholdStatus,
        gateBlock: GateDecision.Block? = null,
        /** `null` = 按规则配置取时长；显式传 `0L` 表示"这次退出不认领冷却"（S14/S17）。 */
        cooldownDurationMillis: Long? = null,
    ) {
        if (!guardXposedUiMode(activity, rule, "quota_exit")) return
        if (temporaryParentOverrideActive) refreshTemporaryParentOverride(activity, rule)
        if (temporaryParentOverrideActive || parentAuthPending || parentOverrideAwaitingTargetResume) return
        if (keepPendingBreakPage(activity, quotaRestrictionToken(rule, status.reachedLabels), rule)) return
        if (rule.childLockEnabled && !parentUnlockOffered &&
            !willShowEmbeddedQuotaPage(rule, status.reachedLabels)
        ) {
            val incident = "quota:${rule.version}:${rule.groupVersion}:${status.reachedKinds.sortedBy { it.name }}"
            showParentUnlockCountdown(
                activity,
                rule,
                WarningBannerKind.TIME_LIMIT,
                "QUOTA",
                incident,
            ) { enforceBlockingConditions(activity, readRule(activity, true), false, false) }
            return
        }
        if (exitScheduled) return
        // A cooldown may only start when the user has no way left to extend. Otherwise the app is
        // blocked for minutes while an extension entry the user can still use stays unreachable.
        val inExtensionGrace = SystemClock.elapsedRealtime() < extensionGraceUntilElapsedMillis &&
            QuotaKind.APP_DAILY !in status.reachedKinds && QuotaKind.GROUP_DAILY !in status.reachedKinds
        // Cooldown start is decided by one policy (ForceExitReasonPolicy), not by the hook:
        // it needs (a) a quota-driven exit, (b) no active extension window, (c) no extension the
        // user could still buy. Unknown slot count is "maybe still purchasable" (unknown != 0).
        val configuredCooldownMillis = cooldownDurationMillis ?: if (status.groupOnlyReached) {
            rule.groupCooldownMillis.takeIf { rule.groupCooldownEnabled } ?: 0L
        } else {
            rule.cooldownMillis.takeIf { rule.cooldownEnabled } ?: 0L
        }
        val startsCooldown = gateBlock?.startsCooldown ?: (configuredCooldownMillis > 0L)
        // The persisted "held once per day" counter belongs to B0/B2 (LocalCooldownStore metadata);
        // this batch only records the decision, so the policy sees no capped reminder yet.
        val round = extensionRound(rule)
        val localOpportunityConsumed = BuildConfig.MODERN_XPOSED_ENABLED && localExtensionRound != round &&
            activity.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .getString("local_extension_presented", null) == round
        val singleReached = status.reachedKinds.any { it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH }
        val extensionPurchasable = !blockingOverlayFallback && singleReached &&
            round.isNotEmpty() && !extensionRoundForfeited(activity, round) &&
            round != endedExtensionRound && !localOpportunityConsumed &&
            restrictionExtensionAction(activity, rule, true, status.reachedKinds).enabled &&
            sessionPlanRemainingMillis() == NOT_RUNNING
        val cooldownOutcome = ForceExitReasonPolicy.decide(
            blockStage = gateBlock?.stage ?: GateStage.HARD_GATE,
            startsCooldown = startsCooldown,
            configuredDurationMillis = configuredCooldownMillis,
            existingRemainingMillis = cooldownRemainingMillis(activity, rule),
            extensionWindowActive = inExtensionGrace,
            extensionPurchasable = extensionPurchasable,
        )
        val incidentClaim = when (cooldownOutcome) {
            is ForceExitCooldown.ClaimCooldown -> {
                if (cooldownOutcome.cappedByHeldCounter) {
                    diagnostic(
                        activity,
                        level = "WARN",
                        event = "COOLDOWN_HELD",
                        message = "reason=extension_available; counter=unknown; capped=1",
                    )
                }
                claimQuotaIncident(activity, rule, status, cooldownOutcome.durationMillis)
            }
            is ForceExitCooldown.ClaimByHeld -> {
                // B0/B2 owns the persisted "held" counter; this batch only records the decision.
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "COOLDOWN_HELD",
                    message = "reason=" + cooldownOutcome.reason.diagnostic +
                        "; remaining=" + rule.extensionRemainingCount,
                )
                emptyQuotaIncidentClaim(rule, status)
            }
            is ForceExitCooldown.DeferCooldown -> {
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "COOLDOWN_DEFERRED",
                    message = "reason=" + cooldownOutcome.reason.diagnostic +
                        "; remainingMillis=" +
                        (extensionGraceUntilElapsedMillis - SystemClock.elapsedRealtime()),
                )
                emptyQuotaIncidentClaim(rule, status)
            }
            ForceExitCooldown.NoCooldown -> emptyQuotaIncidentClaim(rule, status)
        }
        if (
            (rule.limitEnforcementMode.usesBreakPage() || extensionPurchasable) &&
            !blockingOverlayFallback
        ) {
            if (blockForQuota(
                    activity, rule, status, incidentClaim,
                    directExtension = !rule.limitEnforcementMode.usesBreakPage() && extensionPurchasable,
                )) return
            blockingOverlayFallback = true
            if (extensionPurchasable) {
                forfeitExtensionOnQuotaExit(activity, rule)
                forceExit(activity, rule, status, gateBlock, cooldownDurationMillis)
                return
            }
        }
        exitScheduled = true
        cancelSessionPlan(dismissDialog = true)
        dismissWarning(resetForCurrentLimit = false)
        val segmentMs = activeSegmentMillis()
        val statsPersisted = recordUsageEvent(
            activity = activity,
            durationMillis = if (shouldReportUsageDuration(rule)) segmentMs else 0L,
            launchIncrement = 0,
            limitHitIncrement = if (incidentClaim.isNewIncident) {
                1
            } else {
                0
            },
            incidentId = incidentClaim.incidentId,
            limitHit = true,
        )
        if (rule.dailyEnabled) {
            val finalDailyUsed = authoritativeDailyTotalMillis(
                activity,
                rule,
                activeSegmentMillisForToday(),
            )
                // The daily allowance is a hard cap: a granted extension only buys time in the
                // current segment, so storing usage clamped to a raised cap would let a deadline
                // drift upward and would also inflate the persisted "used" figure.
                .coerceAtMost(rule.dailyLimitMillis)
            writeDailyState(activity, rule, finalDailyUsed)
        }
        if (rule.perLaunchEnabled || rule.groupPerLaunchEnabled) {
            perLaunchCommittedMs = SegmentSettlementPolicy.committedMillisAfter(
                perLaunchCommittedMs,
                segmentMs,
            )
            savePersonalCycle(activity, rule)
        }
        if (rule.groupPerLaunchEnabled) {
            syncGroupPerLaunchSession(
                activity,
                rule,
                SharedGroupSessionAction.LEAVE,
                segmentMs,
            )
        }
        foregroundStartedAt = NOT_RUNNING
        foregroundDayToken = -1
        mainHandler.removeCallbacks(deadline)
        mainHandler.removeCallbacks(warningDeadline)
        mainHandler.removeCallbacks(scheduleDeadline)
        mainHandler.removeCallbacks(scheduleWarningDeadline)
        mainHandler.removeCallbacks(midnightDeadline)
        mainHandler.removeCallbacks(groupUsageSync)
        dismissScheduleWarning()

        diagnostic(
            activity,
            level = "WARN",
            event = "LIMIT_REACHED",
            message = "达到${status.reachedLabels}阈值（本次已延时 ${grantedExtensionMs / 1000}s），执行限制退出；incident=${incidentClaim.incidentId}, new=${incidentClaim.isNewIncident}, cooldownStarted=${incidentClaim.cooldownStarted}, pid=${Process.myPid()}",
        )
        finishTarget(
            activity,
            hookText(
                activity,
                rule,
                "已达到${status.reachedLabels}限制",
                "${status.reachedLabels} limit reached",
            ),
            statsPersisted,
        )
    }

    private fun forceCooldownExit(
        activity: Activity,
        rule: HookRule,
        remainingMillis: Long,
        statsPersisted: Boolean,
        evaluatedSnapshot: RuleDecisionSnapshot? = null,
    ) {
        if (!guardXposedUiMode(activity, rule, "cooldown_exit")) return
        if (temporaryParentOverrideActive) refreshTemporaryParentOverride(activity, rule)
        if (temporaryParentOverrideActive || parentAuthPending || parentOverrideAwaitingTargetResume) return
        if (rule.childLockEnabled && !parentUnlockOffered) {
            showParentUnlockCountdown(
                activity,
                rule,
                WarningBannerKind.TIME_LIMIT,
                "COOLDOWN",
                "cooldown:${rule.groupCooldownEndsAtMillis}:$remainingMillis",
            ) {
                enforceBlockingConditions(activity, readRule(activity, true), false, statsPersisted)
            }
            return
        }
        if (exitScheduled) return
        // A failed local read/commit cannot be delegated to a page that might see no cooldown.
        if (runCatching { localCooldownRecord(activity, rule) }.isFailure) {
            blockingOverlayFallback = true
        }
        if (
            rule.limitEnforcementMode.usesBreakPage() &&
            !blockingOverlayFallback
        ) {
            if (blockForCooldown(activity, rule, remainingMillis, evaluatedSnapshot)) return
            blockingOverlayFallback = true
        }
        exitScheduled = true
        cancelSessionPlan(dismissDialog = true)
        // Settle the foreground segment before the clock stops, otherwise the last stretch of use
        // never reaches the daily/per-launch totals.
        if (foregroundStartedAt != NOT_RUNNING) commitActiveSegment(activity, rule)
        foregroundStartedAt = NOT_RUNNING
        foregroundDayToken = -1
        activeActivity.clear()
        stopTimingCallbacks()
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        val remainingText = formatCooldownRemaining(activity, rule, remainingMillis)
        diagnostic(
            activity,
            level = "WARN",
            event = "COOLDOWN_BLOCKED",
            message = "冷却期间拒绝打开；remaining=${remainingMillis / 1000.0}s, configured=${rule.configuredCooldownMillis() / 1000}s",
        )
        finishTarget(
            activity,
            hookText(
                activity,
                rule,
                "冷却还剩 $remainingText，结束后仍需满足其他管控规则",
                "Cooldown remaining: $remainingText. Other limits still apply.",
            ),
            statsPersisted,
        )
    }

    private fun blockForSchedule(
        activity: Activity,
        rule: HookRule,
        decision: ScheduleDecision,
        openedDuringBlockedTime: Boolean,
        evaluatedSnapshot: RuleDecisionSnapshot? = null,
    ): Boolean {
        val nextAllowed = formatNextTransition(activity, rule, decision)
        val token = "schedule:" + ScheduleBlockPolicy.token(
            ruleVersion = rule.version,
            groupVersion = rule.groupVersion,
            mode = rule.scheduleModeForToken(),
            nextTransitionEpochMillis = decision.nextTransition?.toInstant()?.toEpochMilli(),
        )
        val newlyBlocked = blockingState?.token != token
        if (
            !showBlockingOverlay(
                activity,
                BlockingState(
                    LimitBlockReason.SCHEDULE,
                    token,
                    ruleVersion = rule.version,
                    groupVersion = rule.groupVersion,
                    reachedKinds = (evaluatedSnapshot ?: thresholdStatus(activity, rule).snapshot).reachedKinds,
                ),
                rule,
            )
        ) return false
        cancelSessionPlan(dismissDialog = true)
        freezeForegroundForOverlay(activity, rule)
        val hit = if (newlyBlocked) {
            reportScheduleLimitHit(activity, rule, decision)
        } else {
            ScheduleHitResult(recorded = false, statsPersisted = true)
        }
        if (newlyBlocked) {
            diagnostic(
                activity,
                level = "WARN",
                event = if (openedDuringBlockedTime) {
                    "SCHEDULE_DENIED"
                } else {
                    "SCHEDULE_BOUNDARY_REACHED"
                },
                message = "独立休息页已发起；nextAllowed=$nextAllowed, cooldownStarted=false, hitRecorded=${hit.recorded}",
            )
        }
        return true
    }

    private fun blockForQuota(
        activity: Activity,
        rule: HookRule,
        status: ThresholdStatus,
        incidentClaim: QuotaIncidentClaim,
        directExtension: Boolean,
    ): Boolean {
        val token = quotaRestrictionToken(rule, status.reachedLabels)
        val quotaState = RestPagePolicy.quotaState(
            claimedCooldownEndsAtMillis = incidentClaim.cooldownEndsAtMillis,
            nowMillis = System.currentTimeMillis(),
        )
        val initialReason = quotaState.reason
        if (
            !showBlockingOverlay(
                activity,
                BlockingState(
                    initialReason,
                    token,
                    ruleVersion = rule.version,
                    groupVersion = rule.groupVersion,
                    cooldownEndsAtMillis = quotaState.cooldownEndsAtMillis,
                    reachedKinds = status.reachedKinds,
                    directExtension = directExtension && initialReason == LimitBlockReason.QUOTA,
                ),
                rule,
            )
        ) return false
        cancelSessionPlan(dismissDialog = true)
        val segmentMs = activeSegmentMillis()
        freezeForegroundForOverlay(activity, rule)
        if (incidentClaim.isNewIncident) {
            recordUsageEvent(
                activity,
                durationMillis = 0L,
                launchIncrement = 0,
                limitHitIncrement = 1,
                incidentId = incidentClaim.incidentId,
            )
        }
        if (incidentClaim.isNewIncident) {
            diagnostic(
                activity,
                level = "WARN",
                event = "LIMIT_REACHED",
                message = "达到${status.reachedLabels}阈值，执行限制页；segment=${segmentMs / 1000.0}s, incident=${incidentClaim.incidentId}, cooldownStarted=${incidentClaim.cooldownStarted}, mode=${rule.limitEnforcementMode}",
            )
        } else {
            reportDuplicateQuotaIncident(
                activity,
                incidentClaim.incidentId,
                message = "同一额度事件已处理，不重复计数或启动冷却；incident=${incidentClaim.incidentId}",
            )
        }
        return true
    }

    private fun reportDuplicateQuotaIncident(context: Context, incidentId: String, message: String) {
        if (duplicateQuotaDiagnostics.claim(incidentId)) {
            diagnostic(context, event = "QUOTA_INCIDENT_DUPLICATE", message = message)
        }
    }

    private fun blockForCooldown(
        activity: Activity,
        rule: HookRule,
        remainingMillis: Long,
        evaluatedSnapshot: RuleDecisionSnapshot? = null,
    ): Boolean {
        val token = "cooldown:${rule.cooldownToken()}"
        val newlyBlocked = blockingState?.token != token
        val reachedKinds = buildSet {
            addAll(blockingState?.reachedKinds.orEmpty())
            addAll(cooldownReachedKinds(activity, rule))
            addAll((evaluatedSnapshot ?: thresholdStatus(activity, rule).snapshot).reachedKinds)
        }
        val cooldownEndsAtMillis = safeAdd(System.currentTimeMillis(), remainingMillis)
        if (
            !showBlockingOverlay(
                activity,
                BlockingState(
                    LimitBlockReason.COOLDOWN,
                    token,
                    ruleVersion = rule.version,
                    groupVersion = rule.groupVersion,
                    cooldownEndsAtMillis = cooldownEndsAtMillis,
                    reachedKinds = reachedKinds,
                ),
                rule,
            )
        ) return false
        cancelSessionPlan(dismissDialog = true)
        freezeForegroundForOverlay(activity, rule)
        if (newlyBlocked) {
            diagnostic(
                activity,
                level = "WARN",
                event = "COOLDOWN_BLOCKED",
                message = "cycle=$perLaunchCycleGeneration;reason=cooldown_active;remainingMs=$remainingMillis",
            )
        }
        return true
    }

    private fun freezeForegroundForOverlay(activity: Activity, rule: HookRule) {
        if (foregroundStartedAt != NOT_RUNNING) commitActiveSegment(activity, rule)
        foregroundStartedAt = NOT_RUNNING
        foregroundDayToken = -1
        if (sessionPlanForegroundStartedAt != NOT_RUNNING) {
            sessionPlanRemainingMs = sessionPlanRemainingMillis()
            sessionPlanForegroundStartedAt = NOT_RUNNING
        }
        mainHandler.removeCallbacks(sessionPlanDeadline)
        mainHandler.removeCallbacks(sessionPlanWarningDeadline)
        stopTimingCallbacks()
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
    }

    private fun personalCycleId(): String = "$personalCycleOrigin:$perLaunchCycleGeneration"

    private fun restorePersonalCycle(activity: Activity, rule: HookRule) {
        if (personalCycleLoaded) return
        personalCycleLoaded = true
        if (rule.groupEnabled || !rule.perLaunchEnabled) return
        runCatching {
            val prefs = activity.getSharedPreferences("time_stop_personal_cycle", Context.MODE_PRIVATE)
            val savedRevision = prefs.getLong("revision", Long.MIN_VALUE)
            val sameVersionWithFallback = rule.version > 0L && rule.version == prefs.getLong("rule_version", -1L) &&
                (rule.runtimeRevision == RuntimeChangePolicy.UNKNOWN_REVISION || savedRevision == rule.version)
            if ((savedRevision != effectiveRuntimeRevision(activity, rule) && !sameVersionWithFallback) ||
                prefs.getLong("mode_generation", -1L) != rule.protectionModeGeneration
            ) return
            personalCycleOrigin = prefs.getString("origin", null) ?: return
            // The first threshold calculation must not treat this restored personal identity as
            // a live change of scope and clear the extension we just loaded.
            loadedGroupIdentity = rule.groupIdentity()
            perLaunchCycleGeneration = prefs.getLong("cycle", 0L)
            perLaunchCommittedMs = prefs.getLong("used", 0L).coerceAtLeast(0L)
            extensionsUsedThisProcess = prefs.getInt("extensions", 0).coerceAtLeast(0)
            val boot = CooldownClock.bootCount(activity)
            val savedBoot = prefs.getInt("boot", -1)
            recoveredPersonalRestGapMillis = PerLaunchRestPolicy.persistedGapMillis(
                savedBoot, boot, prefs.getLong("backgrounded", NOT_RUNNING),
                prefs.getLong("last_activity_elapsed", NOT_RUNNING), SystemClock.elapsedRealtime(),
                prefs.getLong("last_activity_wall", NOT_RUNNING), System.currentTimeMillis(),
            )
            if (boot >= 0 && savedBoot == boot) {
                grantedExtensionMs = prefs.getLong("grant", 0L).coerceIn(0L, MAX_TOTAL_EXTENSION_MS)
                extensionGraceUntilElapsedMillis = prefs.getLong("grant_deadline", 0L).coerceAtLeast(0L)
                val pendingDay = prefs.getString("pending_day", null)
                if (pendingDay != null) {
                    pendingExtensionRequestId = prefs.getString("pending_request", null)
                    pendingExtensionCycleId = personalCycleId()
                    pendingExtensionDay = pendingDay
                }
                val savedOpening = prefs.getString("opening_identity", null)
                val launchRequest = prefs.getString("opening_launch_request", null)
                val planRemaining = prefs.getLong("opening_plan_remaining", NOT_RUNNING)
                val departedAt = prefs.getLong("opening_departed", NOT_RUNNING)
                // Consume before reuse. A later process must have its own measured departure.
                if (savedOpening != null && prefs.edit().remove("opening_identity").commit() &&
                    com.liuml.apptimelimiter.core.SessionRestPolicy.canRecoverAdmission(
                        savedBoot, boot, departedAt, SystemClock.elapsedRealtime(),
                    ) && departedAt == prefs.getLong("backgrounded", NOT_RUNNING) &&
                    savedOpening == openingIdentity(rule) &&
                    (!rule.dailyLaunchLimitEnabled || !launchRequest.isNullOrBlank()) &&
                    (planRemaining == NOT_RUNNING || planRemaining in 0L..SessionPlanPolicy.MAX_DURATION_MILLIS)
                ) {
                    openingAdmission = OpeningAdmission(savedOpening, launchRequest)
                    sessionPlanRemainingMs = planRemaining
                }
            }
            diagnostic(activity, event = "PERSONAL_CYCLE_RESTORED",
                message = "used=$perLaunchCommittedMs; extensions=$extensionsUsedThisProcess; boot=$boot; savedBoot=$savedBoot; recoveredRestMs=$recoveredPersonalRestGapMillis")
        }.onFailure {
            diagnostic(activity, level = "WARN", event = "PERSONAL_CYCLE_READ_FAILED", message = it.javaClass.simpleName)
        }
    }

    private fun savePersonalCycle(activity: Activity, rule: HookRule, persistDepartedAdmission: Boolean = false) {
        if (rule.groupEnabled || !rule.perLaunchEnabled) return
        val departed = openingAdmission?.takeIf { persistDepartedAdmission && it.identity == openingIdentity(rule) }
        val saved = runCatching {
            activity.getSharedPreferences("time_stop_personal_cycle", Context.MODE_PRIVATE).edit()
                .putLong("revision", effectiveRuntimeRevision(activity, rule))
                .putLong("rule_version", rule.version)
                .putLong("mode_generation", rule.protectionModeGeneration)
                .putString("origin", personalCycleOrigin)
                .putLong("cycle", perLaunchCycleGeneration)
                .putLong("used", perLaunchCommittedMs)
                .putInt("extensions", extensionsUsedThisProcess)
                .putInt("boot", CooldownClock.bootCount(activity))
                .putLong("backgrounded", processBackgroundedAtElapsedMillis)
                .putLong("last_activity_elapsed", SystemClock.elapsedRealtime())
                .putLong("last_activity_wall", System.currentTimeMillis())
                .putLong("grant", grantedExtensionMs)
                .putLong("grant_deadline", extensionGraceUntilElapsedMillis)
                .putString("pending_request", pendingExtensionRequestId.takeIf { pendingExtensionCycleId == personalCycleId() })
                .putString("pending_day", pendingExtensionDay.takeIf { pendingExtensionCycleId == personalCycleId() })
                .putString("opening_identity", departed?.identity)
                .putString("opening_launch_request", departed?.launchRequestId)
                .putLong("opening_plan_remaining", if (departed != null) sessionPlanRemainingMs else NOT_RUNNING)
                .putLong("opening_departed", if (departed != null) processBackgroundedAtElapsedMillis else NOT_RUNNING)
                .commit()
        }.getOrDefault(false)
        if (!saved) diagnostic(activity, level = "WARN", event = "PERSONAL_CYCLE_WRITE_FAILED", message = "commit_failed")
    }

    private fun reportControlSurface(visible: Boolean) {
        if (BuildConfig.MODERN_XPOSED_ENABLED && existingRuleClient == null) return
        val rule = lastLoadedRule ?: return
        val context = activeActivity.get()?.applicationContext ?: statsContext ?: return
        val reporter = controlSurfaceReporter ?: ControlSurfaceUsageReporter(
            context, packageName, processSessionId,
            connectedCall = if (BuildConfig.MODERN_XPOSED_ENABLED) ::callConnected else null,
        )
            .also { controlSurfaceReporter = it }
        reporter.report(visible, rule.version, rule.groupVersion, rule.protectionModeGeneration)
    }

    private fun controlUsageLines(activity: Activity, rule: HookRule, blocked: Boolean = false,
        restriction: BlockingState? = null): List<String> {
        val quota = thresholdStatus(activity, rule)
        val today = LocalDate.now().toString()
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val personalMirror = if (!rule.groupEnabled && blocked) mirrorUsage(activity, packageName, nowWall) else null
        val verifiedProvider = rule.groupDayToken == today && if (rule.groupEnabled) {
            rule.groupDailyEnabled && rule.groupUsageVerified && rule.groupTodayUsedMillis >= 0L
        } else rule.systemTodayUsedMillis >= 0L && rule.systemUsageMeasuredAtElapsedMillis in 1..nowElapsed
        val groupPending = rule.groupDailyUsagePending()
        val trustedUsage = !groupPending && (if (!blocked) !rule.systemUsagePending
            else verifiedProvider || personalMirror?.state == "fresh")
        val quotaRemaining = quota.snapshot.quotaRemainingMillis
        val remaining = if (groupPending) 0L.takeIf { quota.snapshot.groupDailyRemainingMillis == 0L }
            else if (!blocked) quota.remainingMillis.takeIf { quota.hasThreshold && !rule.systemUsagePending }
            else quotaRemaining.takeIf { trustedUsage || !(rule.dailyEnabled || rule.groupDailyEnabled) }
        val used = if (rule.groupEnabled) authoritativeGroupTodayUsedMillis(rule)
            else authoritativeDailyTotalMillis(activity, rule, activeSegmentMillisForToday())
        val measuredAt = when {
            blocked && !verifiedProvider && personalMirror?.state == "fresh" -> personalMirror.measuredAtMillis
            blocked && verifiedProvider && rule.systemUsagePending ->
                nowWall - (nowElapsed - rule.systemUsageMeasuredAtElapsedMillis).coerceAtLeast(0L)
            else -> null
        }
        val scope = restriction?.let {
            RestrictionUsageDisplay.Scope(today, packageName, rule.groupId, rule.version, rule.groupVersion,
                listOf(it.token, it.roundAtBlock, rule.protectionModeGeneration.toString()))
        }
        val verified = used.takeIf { trustedUsage && it >= 0L }?.let { VerifiedDailyUsage(it, measuredAt) }
        val displayUsed = if (scope == null || groupPending) verified else restrictionDailyUsage.resolve(scope, nowElapsed, verified)
        val displayRemaining = if (scope == null || groupPending) remaining else {
            restrictionRemainingUsage.resolve(scope, nowElapsed, remaining?.takeIf { it >= 0L })
        }
        return com.liuml.apptimelimiter.core.ControlUsageSnapshot(
            sourceName = rule.groupName.takeIf { rule.groupEnabled },
            usedMillis = displayUsed?.millis,
            measuredAtMillis = displayUsed?.measuredAtMillis,
            remainingMillis = displayRemaining,
            launchUsed = rule.dailyLaunchUsed.takeIf { rule.dailyLaunchLimitEnabled && !rule.groupEnabled },
            launchLimit = rule.dailyLaunchLimit.takeIf { rule.dailyLaunchLimitEnabled && !rule.groupEnabled },
        ).lines(isEnglish(activity, rule), restriction = blocked).let { lines ->
            if (!groupPending || quota.snapshot.groupDailyRemainingMillis == 0L) lines
            else listOf(hookText(activity, rule, "分组今日用量待确认", "Today's group usage is pending")) + lines
        }
    }

    private fun showFocusControl(activity: Activity, rule: HookRule, state: com.liuml.apptimelimiter.core.PomodoroState) {
        val key = "focus:${state.runId}:${state.generation}"
        val launchWindow = controlWindow(activity)
        if (focusSessionKey != key) {
            controlHost.clear()
            focusPanel = null
            focusPanelActivity.clear()
            focusSessionKey = key
            runCatching { mediaPauseController.pauseCommonMedia() }
            diagnostic(activity, event = "POMODORO_FOCUS_BLOCKED", message = "phase=${state.phase};quotas_not_recorded=true")
        }
        fun external() {
            if (!TaskControlWindowPolicy.canUseSeparateTask(controlWindow(activity), launchWindow) ||
                focusTaskFallbackKey == key) {
                leaveTargetByUser(activity, "focus_window_surface_unavailable")
                return
            }
            controlHost.forceExternal()
            val bridge = runCatching {
                com.liuml.apptimelimiter.ipc.TargetTaskExitBridge(activity,
                    ModuleUid.resolve(activity)) {
                    focusSessionKey == key
                }
            }.getOrNull()
            val transport = Bundle().apply { putBinder(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.EXTRA, bridge) }
            if (runCatching {
                activity.startActivity(FocusBlockActivity.createIntent(activity, packageName, state)
                    .putExtra("focus_exit_bridge", transport)
                    .putStringArrayListExtra(FocusBlockActivity.EXTRA_USAGE_LINES, ArrayList(controlUsageLines(activity, rule, blocked = true))))
            }.isFailure) leaveTargetByUser(activity, "focus_surface_unavailable")
        }
        if (canOpenTaskControl(activity) && focusTaskFallbackKey != key && !controlHost.usesExternal(key)) {
            if (taskControlKey == key && taskControlOriginId == activity.taskId) return
            val bridge = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge(activity, ModuleUid.resolve(activity)) {
                focusSessionKey == key
            }
            var awaiting = true
            fun fallback() {
                if (!awaiting || focusSessionKey != key) return
                awaiting = false
                clearTaskControl(key)
                if (TaskControlWindowPolicy.canUseSeparateTask(controlWindow(activity), launchWindow)) {
                    external()
                } else {
                    focusTaskFallbackKey = key
                    showFocusControl(activity, rule, state)
                }
            }
            val receiver = object : ResultReceiver(mainHandler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    if (!awaiting || focusSessionKey != key) return
                    if (resultCode == TaskControlLaunch.SHOWN && taskControlKey == key) {
                        awaiting = false
                        taskControlVisible = true
                        diagnostic(activity, event = "TASK_CONTROL_VISIBLE", message = "surface=focus;task=${activity.taskId}")
                    } else fallback()
                }
            }
            val intent = FocusBlockActivity.createIntent(activity, packageName, state)
                .putExtra("focus_exit_bridge", Bundle().apply {
                    putBinder(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.EXTRA, bridge)
                })
                .putStringArrayListExtra(FocusBlockActivity.EXTRA_USAGE_LINES, ArrayList(controlUsageLines(activity, rule, blocked = true)))
                .putExtra(TaskControlLaunch.RESPONSE, receiver)
            if (startTaskControl(activity, key, intent, TaskFocusBlockActivity::class.java)) {
                mainHandler.postDelayed({ fallback() }, EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT_MS)
            } else fallback()
            return
        }
        if (controlHost.usesExternal(key)) { external(); return }
        if (focusPanel == null || focusPanelActivity.get() !== activity) {
            val panel = com.liuml.apptimelimiter.ui.WindowRestrictionPanel(activity,
                com.liuml.apptimelimiter.ui.TargetUiPalette.resolve(activity, rule.themeMode, rule.themeColor),
                isEnglish(activity, rule), onExit = {
                    if (focusSessionKey == key && focusPanelActivity.get() === activity)
                        leaveTargetByUser(activity, "focus_panel_exit")
                }, onPin = {}, onExtend = {})
            focusPanel = panel
            focusPanelActivity = WeakReference(activity)
            if (!controlHost.show(activity, key, panel, ::external)) { external(); return }
        } else {
            focusPanel?.let { controlHost.show(activity, key, it, ::external) }
        }
        val label = runCatching { activity.packageManager.getApplicationLabel(activity.applicationInfo).toString() }
            .getOrDefault(packageName)
        val remaining = (state.phaseEndElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        focusPanel?.setAppIdentity(packageName, label)
        focusPanel?.setUsageLines(controlUsageLines(activity, rule, blocked = true))
        focusPanel?.updateFocus(remaining, busy = false)
    }

    private fun showBlockingOverlay(
        activity: Activity,
        state: BlockingState,
        rule: HookRule = checkNotNull(lastLoadedRule),
    ): Boolean {
        val previous = blockingState
        val roundAtBlock = previous?.takeIf { it.token == state.token }?.roundAtBlock ?: extensionRound(rule)
        val scopedState = state.copy(roundAtBlock = roundAtBlock)
        if (keepPendingBreakPage(activity, state.token, rule)) return true
        val key = "restriction:${state.token}"
        if (controlWindow(activity) == TaskControlWindow.FREEFORM) windowedRestrictionKey = key
        if (canOpenTaskControl(activity) && taskRestrictionFallbackKey != key) {
            if (taskControlKey == key && taskControlOriginId == activity.taskId) return true
            detachBlockingOverlay()
            return showExternalBreakPage(activity, scopedState, rule, previous, sameTask = true) ||
                retryRestrictionOutsideTask(activity, scopedState, rule)
        }
        // Resolve the input-owning Activity before attaching, including during splash handoff.
        if (!canOpenSeparateRestriction(activity, state) || shouldEmbedRestriction(state.token)) {
            return showWindowRestriction(activity, scopedState, rule)
        }
        detachBlockingOverlay()
        return showExternalBreakPage(activity, scopedState, rule, previous)
    }

    private fun shouldEmbedRestriction(token: String): Boolean =
        windowRestrictionPanel != null || !controlHost.usesExternal("restriction:$token")

    private fun quotaRestrictionToken(rule: HookRule, labels: String): String =
        "quota:${rule.version}:${rule.groupVersion}:$labels"

    private fun willShowEmbeddedQuotaPage(rule: HookRule, labels: String): Boolean =
        BuildConfig.MODERN_XPOSED_ENABLED && rule.limitEnforcementMode.usesBreakPage() &&
            !blockingOverlayFallback && shouldEmbedRestriction(quotaRestrictionToken(rule, labels))

    private fun targetIsWindowed(activity: Activity): Boolean = runCatching {
        com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.activityMode(activity) ==
            com.liuml.apptimelimiter.core.TargetWindowMode.WINDOWED
    }.getOrDefault(false)

    private fun controlWindow(activity: Activity): TaskControlWindow = runCatching {
        com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.controlWindow(activity)
    }.getOrDefault(TaskControlWindow.UNKNOWN)

    private fun canOpenTaskControl(activity: Activity): Boolean =
        BuildConfig.MODERN_XPOSED_ENABLED && TaskControlWindowPolicy.canUseSameTask(controlWindow(activity))

    private fun canOpenSeparateRestriction(activity: Activity, state: BlockingState): Boolean =
        windowedRestrictionKey != "restriction:${state.token}" &&
            controlWindow(activity) == TaskControlWindow.FULLSCREEN

    private fun startTaskControl(activity: Activity, key: String, intent: Intent, component: Class<out Activity>): Boolean {
        val launched = runCatching { TaskControlLaunch.start(activity, intent, component) }.isSuccess
        if (launched) {
            taskControlKey = key
            taskControlOriginId = activity.taskId
            taskControlVisible = false
        }
        return launched
    }

    private fun clearTaskControl(key: String) {
        if (taskControlKey != key) return
        taskControlKey = null
        taskControlOriginId = -1
        taskControlVisible = false
    }

    private fun retryRestrictionOutsideTask(activity: Activity, state: BlockingState, rule: HookRule): Boolean {
        val key = "restriction:${state.token}"
        clearTaskControl(key)
        taskRestrictionFallbackKey = key
        blindExitFallbackToken = state.token
        val scope = breakVisibilityScope(activity, state.token, rule)
        if (canOpenSeparateRestriction(activity, state)) {
            val window = breakVisibilityWindow
            if (state.reason == LimitBlockReason.QUOTA && window != null &&
                !exitScheduled && rule.enabled && rule.protectionMode == ProtectionMode.XPOSED &&
                state.ruleVersion == rule.version && state.groupVersion == rule.groupVersion &&
                !activity.isFinishing && !activity.isDestroyed
            ) {
                val now = SystemClock.elapsedRealtime()
                RestrictionVisibilityDeadline.independentRetryDeadline(
                    window.scope, scope, now, window.deadlineElapsed,
                    EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT_MS, window.independentRetryUsed,
                )?.let { deadline ->
                    breakVisibilityWindow = window.copy(deadlineElapsed = deadline, independentRetryUsed = true)
                    diagnostic(activity, event = "EXTERNAL_BREAK_PAGE_HANDOFF_BUDGET",
                        message = "task=${scope.taskId}, remainingBefore=${window.deadlineElapsed - now}, " +
                            "remainingAfter=${deadline - now}")
                }
            }
            return showExternalBreakPage(activity, state, rule, state)
        }
        val window = breakVisibilityWindow?.takeIf { it.scope == scope }
        if (!showWindowRestriction(activity, state, rule)) return false
        if (window != null) mainHandler.postDelayed({
            if (breakVisibilityWindow === window && perLaunchCycleGeneration == scope.generation &&
                blockingState?.token == state.token && !exitScheduled &&
                windowRestrictionPanel?.isActuallyVisible() != true
            ) {
                val latest = lastLoadedRule ?: rule
                if (latest.version == state.ruleVersion && latest.groupVersion == state.groupVersion &&
                    (state.reason != LimitBlockReason.COOLDOWN || !cooldownEndedWhileWaiting(activity, state))
                ) {
                    diagnostic(activity, event = "EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT",
                        message = "reason=${state.reason}, surface=embedded_fallback")
                    exitWithoutVisibleUi(activity, latest, state, cause = "visibility_timeout")
                }
            }
        }, (window.deadlineElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        return true
    }

    /**
     * A panel only receives touches in the window that owns input focus. Hosts such as 抖音 can
     * keep a translucent splash Activity focused while another Activity is resumed, so attaching
     * to the resumed caller alone produced a visible but unresponsive panel.
     */
    private fun resolveRestrictionHost(requested: Activity): Activity {
        val newest = lastResumedActivity?.get()?.takeIf {
            resumedActivities.contains(it) && !it.isFinishing && !it.isDestroyed
        }
        val attached = windowRestrictionActivity.get()?.takeIf {
            resumedActivities.contains(it) && !it.isFinishing && !it.isDestroyed &&
                windowRestrictionPanel?.isActuallyVisible() == true
        }
        if (attached?.hasWindowFocus() == true) return attached
        if (newest != null && newest.hasWindowFocus()) return newest
        if (!requested.isFinishing && !requested.isDestroyed && requested.hasWindowFocus()) return requested
        val focused = resumedActivities.firstOrNull {
            it !== requested && !it.isFinishing && !it.isDestroyed && it.hasWindowFocus()
        }
        // A transient focus gap is not a handoff. Keep the visible surface until another
        // target window owns input or the current host actually becomes unavailable.
        return focused ?: attached ?: newest ?: requested
    }

    private fun showWindowRestriction(requestedActivity: Activity, state: BlockingState, rule: HookRule): Boolean {
        val activity = resolveRestrictionHost(requestedActivity)
        val embeddedState = state.copy(managerDirectExtensionScope = null)
        blockingState = embeddedState
        val newPanel = windowRestrictionPanel == null || windowRestrictionActivity.get() !== activity
        if (newPanel) {
            // Rebuilds replace the whole view tree, so any tap that lands between detach and
            // attach is lost. Logging the reason makes a "needed several taps" report traceable.
            diagnostic(
                activity,
                event = "WINDOW_RESTRICTION_REBUILD",
                message = "token=${state.token}; previousPanel=${windowRestrictionPanel != null}; " +
                    "hostChanged=${windowRestrictionActivity.get() !== activity}; " +
                    "requested=${requestedActivity.javaClass.simpleName}; host=${activity.javaClass.simpleName}; " +
                    "focus=${activity.hasWindowFocus()}",
            )
            if (activity !== requestedActivity) {
                diagnostic(
                    activity,
                    event = "WINDOW_RESTRICTION_HOST",
                    message = "requested=${requestedActivity.javaClass.simpleName}; " +
                        "host=${activity.javaClass.simpleName}; focus=${activity.hasWindowFocus()}; " +
                        "resumed=${resumedActivities.size}",
                )
            }
            detachBlockingOverlay()
            blockingState = embeddedState
            val panel = com.liuml.apptimelimiter.ui.WindowRestrictionPanel(activity,
                com.liuml.apptimelimiter.ui.TargetUiPalette.resolve(activity, rule.themeMode, rule.themeColor),
                isEnglish(activity, rule),
                onExit = { exitWindowRestriction(activity) },
                onPin = {
                    val latest = readRule(activity, true)
                    val current = blockingState
                    if (current != null && !windowRestrictionBusy && windowRestrictionActivity.get() === activity &&
                        latest.version == current.ruleVersion && latest.groupVersion == current.groupVersion &&
                        guardXposedUiMode(activity, latest, "window_pin")) {
                        beginParentAuthentication(activity, latest, current.reason.name, current.token)
                    }
                },
                onExtend = {},
                windowInsetsHandledByHost = true,
            )
            val attached = runCatching {
                controlHost.showRestriction(activity, "restriction:${state.token}", panel) {
                    val current = blockingState
                    if (windowRestrictionPanel === panel && current != null) {
                        if (current.warningExtension != null) {
                            finishWarningExtension(activity, readRule(activity, true), leave = false)
                            return@showRestriction
                        }
                        detachBlockingOverlay()
                        blockingState = current
                        val latest = readRule(activity, true)
                        if (!showExternalBreakPage(activity, current, latest, current)) {
                            exitWithoutVisibleUi(activity, latest, current, cause = "launch_failed")
                        }
                    }
                }
            }.getOrDefault(false)
            if (!attached) {
                runCatching { panel.detach() }
                windowRestrictionPanel = null
                windowRestrictionActivity.clear()
                windowRestrictionBusy = false
                windowRestrictionVisibilityConfirmed = false
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "WINDOW_RESTRICTION_NOT_VISIBLE",
                    message = "task=${activity.taskId}; reason=embedded_panel_attach_failed; fallback=external_break_page",
                )
                return state.warningExtension == null && showExternalBreakPage(activity, state, rule, previous = state)
            }
            windowRestrictionPanel = panel
            windowRestrictionActivity = WeakReference(activity)
            windowRestrictionVisibilityConfirmed = false
            // The attach-time host may still be waiting for window focus (a translucent splash
            // often owns it). Touches only reach the focused window, so re-check shortly after.
            mainHandler.postDelayed(Runnable { migrateRestrictionHostIfNeeded() }, RESTRICTION_HOST_RECHECK_MILLIS)
            mainHandler.postDelayed(
                Runnable { fallBackWhenRestrictionHostUnfocused(panel, state) },
                RESTRICTION_FOCUS_FALLBACK_MILLIS,
            )
            // One bounded line per panel, never per refresh.
            diagnostic(
                activity,
                event = "WINDOW_RESTRICTION_CONTEXT",
                message = "task=${activity.taskId}; windowed=${targetIsWindowed(activity)}; " +
                    "multi=${activity.isInMultiWindowMode}; pip=${activity.isInPictureInPictureMode}; " +
                    "mode=${rule.controlPresentation}; " +
                    "config=${activity.resources.configuration.toString().take(160)}",
            )
            // Pause tracked media only in this target; never send global media keys.
            runCatching { mediaPauseController.pauseCommonMedia() }
        }
        val message = when (state.reason) {
            LimitBlockReason.SCHEDULE -> hookText(activity, rule,
                "当前不在可用时段。${formatNextTransition(activity, rule, evaluateSchedule(rule))}",
                "Outside available hours. ${formatNextTransition(activity, rule, evaluateSchedule(rule))}")
            LimitBlockReason.COOLDOWN -> hookText(activity, rule,
                "冷却中，剩余 ${formatCooldownRemaining(activity, rule, cooldownRemainingMillis(activity, rule))}",
                "Cooldown remaining: ${formatCooldownRemaining(activity, rule, cooldownRemainingMillis(activity, rule))}")
            LimitBlockReason.QUOTA -> hookText(activity, rule,
                "已达到当前使用额度。", "The current usage allowance has been reached.")
            LimitBlockReason.DAILY_LAUNCH_LIMIT -> hookText(activity, rule,
                "等待每日额度重置，其他限制仍然有效。", "Wait for the daily reset. Other limits still apply.")
        }
        val english = isEnglish(activity, rule)
        val snapshot = thresholdStatus(activity, rule).snapshot.copy(
            scheduleBlocked = !evaluateSchedule(rule).allowed,
            cooldownRemainingMillis = cooldownRemainingMillis(activity, rule),
        )
        val forecast = com.liuml.apptimelimiter.core.RuleAvailabilityPolicy.forecast(
            snapshot, ZonedDateTime.now(), scheduleConstraints(rule),
            cooldownEndsAtMillis = state.cooldownEndsAtMillis.takeIf { it > 0L },
        )
        val copy = com.liuml.apptimelimiter.core.RestrictionPagePresentationPolicy.copy(
            snapshot, forecast, hookText(activity, rule, "使用已暂停", "Usage paused"), message, english,
        )
        val extension = windowExtensionAction(activity, rule)
        windowRestrictionPanel?.setAppIdentity(packageName)
        windowRestrictionPanel?.setUsageLines(controlUsageLines(activity, rule, blocked = true, restriction = state))
        windowRestrictionPanel?.setRestrictionDetails(copy.details)
        windowRestrictionPanel?.setCooldownCountdown(copy.cooldown.takeIf { state.warningExtension == null })
        if (newPanel) windowRestrictionPanel?.setAuxiliaryCopy(
            timeQuote(activity, rule, "restriction:${state.token}"),
            com.liuml.apptimelimiter.core.RestrictionPagePresentationPolicy.backgroundMediaHint(english),
        )
        windowRestrictionPanel?.update(
            if (state.warningExtension != null) hookText(activity, rule, "选择延时时长", "Choose how long to extend") else copy.title,
            if (state.warningExtension != null) "" else copy.message,
            rule.childLockEnabled && state.warningExtension == null,
            extension.visible,
            windowRestrictionBusy || parentAuthPending || (extensionActionInFlight && extension.enabled),
            extensionLabel = com.liuml.apptimelimiter.core.RestrictionActionPolicy
                .extensionLabel(rule.extensionMillis / 1_000L, english),
            extensionDetail = com.liuml.apptimelimiter.core.RestrictionActionPolicy.extensionDetail(
                extension, rule.extensionRemainingCount, windowExtensionSessionRemaining(rule), english,
            ),
            extensionEnabled = extension.enabled,
        )
        val round = extensionRound(rule)
        val entryScope = restrictionEntryScope(state, rule, round)
        val entryScopeChanged = restrictionEntryScope != entryScope
        if (entryScopeChanged) {
            restrictionEntryScope = entryScope
            restrictionEntryPresentation = com.liuml.apptimelimiter.ui.ExtensionEntryPresentation()
        }
        val panel = windowRestrictionPanel
        if (panel != null && round.isNotBlank() && (entryScopeChanged || extensionChoiceFlow?.session != round)) {
            extensionChoiceFlow?.detach()
            val sharedHandoff = BuildConfig.MODERN_XPOSED_ENABLED && rule.groupPerLaunchEnabled &&
                state.warningExtension == null
            val local = if (BuildConfig.MODERN_XPOSED_ENABLED && !sharedHandoff) {
                if (localExtensionRound != round || localExtensionChoice == null) {
                    val prefs = activity.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                    val key = "local_extension_presented"
                    localExtensionRound = round
                    localExtensionChoice = com.liuml.apptimelimiter.ui.LocalExtensionChoice(
                        (rule.extensionMillis / 60_000L).toInt().coerceIn(1, 30),
                    ) { !rule.groupEnabled && prefs.edit().putString(key, round).commit() }
                    if (prefs.getString(key, null) == round) {
                        localExtensionChoice?.state = com.liuml.apptimelimiter.core.ExtensionOpportunity(
                            phase = com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.CLOSED,
                            untimedChoice = true,
                        )
                    }
                }
                localExtensionChoice
            } else null
            extensionChoiceFlow = com.liuml.apptimelimiter.ui.ExtensionChoiceFlow(
                activity, packageName, panel, round,
                processSessionId, quotaIncidentId(rule, thresholdStatus(activity, rule)).orEmpty(),
                eligible = {
                    windowRestrictionActivity.get() === activity && resumedActivities.contains(activity) &&
                        endedExtensionRound != round && !extensionRoundForfeited(activity, round) &&
                        !exitScheduled && !windowRestrictionBusy && !parentAuthPending &&
                        (!rule.groupEnabled || local == null || state.warningExtension == null ||
                            local.state.phase != com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.NEW) &&
                        lastLoadedRule?.let { latest ->
                            extensionRound(latest) == round && windowExtensionAction(activity, latest).enabled &&
                                sessionPlanRemainingMillis() == NOT_RUNNING
                        } == true
                },
                onConfirm = { confirmation -> extendWindowRestriction(activity, confirmation) },
                onEnded = {
                    mainHandler.post {
                        val latest = readRule(activity, true)
                        if (state.warningExtension != null) {
                            if (blockingState?.token == state.token) finishWarningExtension(activity, latest, leave = true)
                            return@post
                        }
                        if (blockingState?.token != state.token || extensionRound(latest) != round ||
                            blockingState?.reason != LimitBlockReason.QUOTA
                        ) return@post
                        if (!sharedHandoff) forfeitExtensionOnQuotaExit(activity, latest)
                        val currentHost = windowRestrictionActivity.get()
                        if (currentHost != null && resumedActivities.contains(currentHost)) {
                            if (latest.limitEnforcementMode.usesBreakPage()) {
                                claimEndedExtensionCooldown(currentHost, latest, round)
                                enforceBlockingConditions(currentHost, latest, false, true)
                            } else finishDirectQuotaPage(currentHost, latest)
                        }
                    }
                },
                local = local,
                entryPresentation = restrictionEntryPresentation,
                sharedHandoff = sharedHandoff,
                groupLocalRequest = if (sharedHandoff) {
                    val app = activity.applicationContext
                    val groupIncident = "group-launch|${rule.groupId}|$round"
                    val authority = "${rule.version}|${rule.groupVersion}|${rule.protectionModeGeneration}"
                    val boot = CooldownClock.bootCount(app)
                    val prepare: (Bundle) -> Boolean = { extras ->
                        val capability = app.contentResolver.call(
                            RuleContract.CONTENT_URI, RuleContract.METHOD_REGISTER_CONTROL_RESUME, packageName,
                            Bundle().apply { putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId) },
                        )?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty()
                        extras.putString(RuleContract.KEY_INCIDENT_ID, groupIncident)
                        extras.putString(RuleContract.KEY_DAY_TOKEN, LocalDate.now().toString())
                        extras.putString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY, authority)
                        extras.putInt(RuleContract.KEY_EXTENSION_BOOT, boot)
                        extras.putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, capability)
                        capability.isNotEmpty()
                    }
                    prepare
                } else null,
                trace = { evidence -> diagnostic(activity, event = "EXTENSION_ENTRY_STATE", message = evidence) },
                submissionEligible = {
                    windowRestrictionActivity.get() === activity && resumedActivities.contains(activity) &&
                        !exitScheduled && lastLoadedRule?.let { latest ->
                            extensionRound(latest) == round && windowExtensionAction(activity, latest).enabled &&
                                sessionPlanRemainingMillis() == NOT_RUNNING
                        } == true
                },
            )
        }
        panel?.setExtensionOfferExpired(entryScope != null &&
            (restrictionEntryPresentation.expired || externalExpiredEntryScope == entryScope))
        controlHost.onRestrictionBack = { extensionChoiceFlow?.close() }
        extensionChoiceFlow?.refresh()
        controlHost.setVerificationHandoff(parentAuthPending || parentOverrideAwaitingTargetResume)
        windowRestrictionVisibilityConfirmed = windowRestrictionPanel?.isActuallyVisible() == true
        if (windowRestrictionRefresh == null) {
            val refresh = Runnable {
                windowRestrictionRefresh = null
                if (windowRestrictionActivity.get() !== activity || !resumedActivities.contains(activity) ||
                    activity.isFinishing || activity.isDestroyed || parentAuthPending || windowRestrictionBusy) return@Runnable
                // A splash-to-main handover can leave the panel on the window that lost focus.
                if (migrateRestrictionHostIfNeeded()) return@Runnable
                val latest = readRule(activity, true)
                refreshTemporaryParentOverride(activity, latest)
                if (temporaryParentOverrideActive || latest.protectionMode != ProtectionMode.XPOSED) {
                    removeBlockingOverlay(activity, "window_override_or_mode_changed")
                    processResumedActivity(activity, true, activity, false)
                } else if (!enforceBlockingConditions(activity, latest, false, true)) {
                    processResumedActivity(activity, true, activity, false)
                }
            }
            windowRestrictionRefresh = refresh
            mainHandler.postDelayed(refresh, 1_000L)
        }
        return true
    }

    private fun canExtendWindowRestriction(activity: Activity, rule: HookRule): Boolean =
        !extensionRoundForfeited(activity, extensionRound(rule)) && windowExtensionAction(activity, rule).enabled

    /**
     * An embedded panel cannot receive taps while another window (usually a translucent splash)
     * owns input focus. If that state persists, the standalone page - which owns a focusable
     * window of its own - is the only surface whose buttons actually work.
     */
    private fun fallBackWhenRestrictionHostUnfocused(
        panel: com.liuml.apptimelimiter.ui.WindowRestrictionPanel,
        state: BlockingState,
    ) {
        if (blockingState?.token != state.token || windowRestrictionPanel !== panel) return
        if (windowRestrictionActivity.get() == null) return
        if (migrateRestrictionHostIfNeeded()) return
        val host = windowRestrictionActivity.get() ?: return
        if (lastResumedActivity?.get() === host || host.hasWindowFocus()) return
        if (resumedActivities.contains(host) && panel.isActuallyVisible()) return
        if (state.warningExtension != null) {
            finishWarningExtension(host, readRule(host, true), leave = false)
            return
        }
        diagnostic(
            host,
            level = "WARN",
            event = "WINDOW_RESTRICTION_UNFOCUSED_FALLBACK",
            message = "host=${host.javaClass.simpleName}; " +
                "coveredBy=${lastResumedActivity?.get()?.javaClass?.simpleName}; token=${state.token}; " +
                "fallback=external_break_page",
        )
        detachBlockingOverlay()
        showExternalBreakPage(host, state, readRule(host, true), state)
    }

    /**
     * Touches are delivered to the window that owns input focus. When the panel was mounted on an
     * Activity that does not hold focus, taps appear to do nothing until the focused window
     * happens to change. Move the panel to whatever target Activity actually has focus.
     */
    private fun migrateRestrictionHostIfNeeded(): Boolean {
        val attached = windowRestrictionActivity.get() ?: return false
        val state = blockingState ?: return false
        val newest = lastResumedActivity?.get()
        val focused = resolveRestrictionHost(newest ?: attached).takeIf { it !== attached }
        if (focused == null) {
            // Throttled: explains a panel that is visible but never receives a tap.
            val now = SystemClock.elapsedRealtime()
            if (now - restrictionHostProbeAt >= 5_000L) {
                restrictionHostProbeAt = now
                val first = resumedActivities.anyOrNull()
                val resumedSignature = "count=${resumedActivities.size}; " +
                    "first=${first?.javaClass?.simpleName}@${first?.hasWindowFocus()}; " +
                    "newest=${newest?.javaClass?.simpleName}"
                diagnostic(
                    attached,
                    level = "INFO",
                    event = "WINDOW_RESTRICTION_HOST_PROBE",
                    message = "attached=${attached.javaClass.simpleName}; " +
                        "attachedFocus=${attached.hasWindowFocus()}; " +
                        resumedSignature,
                )
            }
            return false
        }
        diagnostic(
            attached,
            event = "WINDOW_RESTRICTION_HOST_MOVED",
            message = "from=${attached.javaClass.simpleName}; to=${focused.javaClass.simpleName}; " +
                "token=${state.token}",
        )
        showWindowRestriction(focused, state, readRule(focused, true))
        return true
    }

    /** One presentation decision for the button, its helper text and its enabled state. */
    private fun windowExtensionAction(
        activity: Activity,
        rule: HookRule,
    ) = restrictionExtensionAction(
        activity, rule, blockingState?.reason == LimitBlockReason.QUOTA &&
            !extensionRoundForfeited(activity, extensionRound(rule)),
        blockingState?.reachedKinds.orEmpty(),
    )

    private fun restrictionExtensionAction(
        activity: Activity,
        rule: HookRule,
        offersExtension: Boolean,
        reachedKinds: Set<QuotaKind>,
    ): com.liuml.apptimelimiter.core.ExtensionActionState {
        return com.liuml.apptimelimiter.core.RestrictionActionPolicy.extensionAction(
            extensionEnabled = rule.extensionEnabled && rule.extensionMillis > 0L && !openingExtensionDenied(activity, rule),
            stateOffersExtension = offersExtension,
            dailyLaunchBlocked = launchLimitBlocksExtension(rule),
            dailyTimeBlocked = QuotaKind.APP_DAILY in reachedKinds || QuotaKind.GROUP_DAILY in reachedKinds,
            scheduleBlocked = rule.hasSchedule() && !evaluateSchedule(rule).allowed,
            cooldownRemainingMillis = cooldownRemainingMillis(activity, rule),
            // Int.MAX_VALUE is HookRule's "not supplied" default; never render it as a balance.
            remainingToday = rule.extensionRemainingCount.takeIf { it in 0..rule.extensionDailyLimit },
            // The Hook consumes session slots itself, so this is the exact per-session remainder.
            remainingSession = (rule.extensionSessionLimit - extensionsUsedThisProcess).coerceAtLeast(0),
        )
    }

    private fun windowExtensionSessionRemaining(rule: HookRule): Int =
        (rule.extensionSessionLimit - extensionsUsedThisProcess).coerceAtLeast(0)

    private fun extensionRound(rule: HookRule): String =
        if (rule.groupEnabled) sharedGroupSessionId.takeIf { rule.groupPerLaunchEnabled }.orEmpty()
        else personalCycleId().takeIf { rule.perLaunchEnabled }.orEmpty()

    private fun openingExtensionDenialKey(context: Context, rule: HookRule, round: String): String =
        listOf(CooldownClock.bootCount(context), rule.protectionModeGeneration, rule.groupId, round).joinToString("|")

    private fun openingExtensionDenied(context: Context, rule: HookRule): Boolean {
        val round = extensionRound(rule).ifBlank { if (rule.groupEnabled) return false else personalCycleId() }
        return rule.groupEnabled && round == deniedSharedGroupExtensionRound ||
            context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getString("pre_open_extension_denied", null) ==
            openingExtensionDenialKey(context, rule, round)
    }

    private fun rememberOpeningExtensionDenial(context: Context, rule: HookRule, round: String, synchronize: Boolean): Boolean {
        val prefs = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val key = openingExtensionDenialKey(context, rule, round)
        val saved = prefs.edit().putString("pre_open_extension_denied", key)
            .putString("pre_open_extension_pending_sync", key.takeIf { synchronize && !rule.groupEnabled }).commit()
        if (saved && synchronize) syncOpeningExtensionDenial(context, rule)
        return saved
    }

    private var openingExtensionSyncInFlight: String? = null

    private fun syncOpeningExtensionDenial(context: Context, rule: HookRule) {
        if (rule.groupEnabled) return
        val app = context.applicationContext
        val boot = CooldownClock.bootCount(app)
        if (boot < 0) return
        val prefs = app.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val round = personalCycleId()
        val key = openingExtensionDenialKey(app, rule, round)
        if (openingExtensionSyncInFlight == key || prefs.getString("pre_open_extension_pending_sync", null) != key) return
        openingExtensionSyncInFlight = key
        providerBootstrapIo.execute {
            val saved = runCatching {
                app.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY, packageName,
                    Bundle().apply {
                        putString(RuleContract.KEY_EXTENSION_ACTION, "pre_open_opt_out")
                        putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                        putInt(RuleContract.KEY_EXTENSION_BOOT, boot)
                        putLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION, rule.protectionModeGeneration)
                    })?.getBoolean(RuleContract.KEY_OK) == true
            }.getOrDefault(false)
            mainHandler.post {
                if (openingExtensionSyncInFlight == key) openingExtensionSyncInFlight = null
                if (saved && prefs.getString("pre_open_extension_pending_sync", null) == key)
                    prefs.edit().remove("pre_open_extension_pending_sync").apply()
            }
        }
    }

    private fun extensionRoundForfeited(context: Context, round: String): Boolean =
        round.isNotBlank() && context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            .getString("extension_forfeited_round", null) == round

    private fun closeSharedQuotaOnExit(activity: Activity, rule: HookRule): Boolean {
        val round = extensionRound(rule)
        if (round.isBlank()) return false
        val app = activity.applicationContext
        return runCatching {
            val capability = app.contentResolver.call(
                RuleContract.CONTENT_URI, RuleContract.METHOD_REGISTER_CONTROL_RESUME, packageName,
                Bundle().apply { putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId) },
            )?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty()
            capability.isNotEmpty() && app.contentResolver.call(
                RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY, packageName,
                Bundle().apply {
                    putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                    putString(RuleContract.KEY_INCIDENT_ID, "group-launch|${rule.groupId}|$round")
                    putString(RuleContract.KEY_EXTENSION_ACTION, "forfeit")
                    putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, capability)
                    putBoolean(RuleContract.KEY_EXTENSION_SHARED_HANDOFF, true)
                    putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_UNTIMED)
                    putString(RuleContract.KEY_DAY_TOKEN, LocalDate.now().toString())
                    putInt(RuleContract.KEY_EXTENSION_BOOT, CooldownClock.bootCount(app))
                    putString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY,
                        "${rule.version}|${rule.groupVersion}|${rule.protectionModeGeneration}")
                },
            )?.getBoolean(RuleContract.KEY_OK) == true
        }.getOrDefault(false)
    }

    private fun forfeitExtensionOnQuotaExit(activity: Activity, rule: HookRule) {
        val round = extensionRound(rule)
        if (round.isBlank() || extensionRoundForfeited(activity, round)) return
        endedExtensionRound = round
        val saved = activity.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit()
            .putString("extension_forfeited_round", round).commit()
        diagnostic(activity, if (saved) "INFO" else "WARN", "EXTENSION_FORFEITED",
            "round=$round; persisted=$saved")
        if (rule.groupEnabled) {
            val app = activity.applicationContext
            val session = processSessionId
            val incident = "group-launch|${rule.groupId}|$round"
            localExtensionIo.execute {
                runCatching {
                    app.contentResolver.call(
                        RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY, packageName,
                        Bundle().apply {
                            putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                            putString(RuleContract.KEY_PROCESS_SESSION_ID, session)
                            putString(RuleContract.KEY_INCIDENT_ID, incident)
                            putString(RuleContract.KEY_EXTENSION_ACTION, "forfeit")
                            putString(RuleContract.KEY_DAY_TOKEN, LocalDate.now().toString())
                            putInt(RuleContract.KEY_EXTENSION_BOOT, CooldownClock.bootCount(app))
                            putString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY,
                                "${rule.version}|${rule.groupVersion}|${rule.protectionModeGeneration}")
                        },
                    )
                }
            }
        }
    }

    private fun claimEndedExtensionCooldown(activity: Activity, rule: HookRule, round: String): Long {
        val state = blockingState ?: return 0L
        if (state.reason != LimitBlockReason.QUOTA || round.isBlank() || extensionRound(rule) != round ||
            !rule.enabled || rule.protectionMode != ProtectionMode.XPOSED || rule.pomodoroBlocked ||
            temporaryParentOverrideActive || parentAuthPending || extensionActionInFlight ||
            SystemClock.elapsedRealtime() < extensionGraceUntilElapsedMillis ||
            sessionPlanRemainingMillis() != NOT_RUNNING ||
            cooldownRemainingMillis(activity, rule) > 0L ||
            (rule.hasSchedule() && !evaluateSchedule(rule).allowed)
        ) return 0L
        val status = thresholdStatus(activity, rule)
        if (status.reachedKinds.none { it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH }) return 0L
        val duration = if (status.groupOnlyReached) {
            rule.groupCooldownMillis.takeIf { rule.groupCooldownEnabled } ?: 0L
        } else {
            rule.cooldownMillis.takeIf { rule.cooldownEnabled } ?: 0L
        }
        if (duration <= 0L) return 0L
        val claim = if (status.groupOnlyReached && rule.groupPerLaunchEnabled) {
            val incident = quotaIncidentId(rule, status) ?: return 0L
            claimGroupQuotaIncident(activity, rule, incident, System.currentTimeMillis()) ?: return 0L
        } else claimQuotaIncident(activity, rule, status, duration)
        if (claim.cooldownEndsAtMillis <= System.currentTimeMillis()) return 0L
        blockingState = state.copy(reason = LimitBlockReason.COOLDOWN, cooldownEndsAtMillis = claim.cooldownEndsAtMillis)
        return claim.cooldownEndsAtMillis
    }

    private fun extendWindowRestriction(
        activity: Activity,
        confirmation: com.liuml.apptimelimiter.ui.ExtensionConfirmation,
    ) {
        val current = blockingState
        if (current == null) {
            diagnostic(activity, level = "WARN", event = "EXTENSION_TAP_IGNORED", message = "reason=no_blocking_state")
            return
        }
        val host = windowRestrictionActivity.get()
        if (windowRestrictionBusy || extensionActionInFlight || parentAuthPending || host !== activity) {
            // A dropped tap used to be invisible; without this line "tap three times" has no trail.
            diagnostic(
                activity,
                level = "INFO",
                event = "EXTENSION_TAP_IGNORED",
                message = "busy=$windowRestrictionBusy; inFlight=$extensionActionInFlight; " +
                    "parentAuth=$parentAuthPending; hostMatch=${host === activity}; token=${current.token}",
            )
            return
        }
        val latest = readRule(activity, true)
        val sameRule = latest.version == current.ruleVersion && latest.groupVersion == current.groupVersion
        val modeOk = guardXposedUiMode(activity, latest, "window_extension")
        val extendable = canExtendWindowRestriction(activity, latest)
        if (!sameRule || !modeOk || !extendable || extensionRound(latest) != confirmation.session) {
            diagnostic(
                activity,
                level = "INFO",
                event = "EXTENSION_TAP_BLOCKED",
                message = "sameRule=$sameRule; mode=$modeOk; extendable=$extendable; " +
                    "rule=${latest.version}/${latest.groupVersion}; blocked=${current.ruleVersion}/${current.groupVersion}",
            )
            windowRestrictionPanel?.showStatus(hookText(activity, latest, "当前限制不能延时", "This restriction cannot be extended"))
            extensionChoiceFlow?.submissionFinished(allowReselect = false)
            return
        }
        diagnostic(
            activity,
            event = "EXTENSION_TAP_ACCEPTED",
            message = "token=${current.token}; remainingToday=${latest.extensionRemainingCount}; " +
                "usedThisProcess=$extensionsUsedThisProcess",
        )
        extensionActionInFlight = true
        pendingExtensionChoice = confirmation
        if (BuildConfig.MODERN_XPOSED_ENABLED) {
            submitLocalExtension(activity, latest, current, confirmation)
            return
        }
        val result = grantExtension(activity, latest)
        if (result != ExtensionActionResult.RECOVERING_PROVIDER) extensionActionInFlight = false
        if (result == ExtensionActionResult.RECOVERING_PROVIDER) {
            windowRestrictionPanel?.showStatus(hookText(activity, latest, "正在确认延时请求", "Checking your extension request"))
        }
    }

    private fun exitWindowRestriction(activity: Activity) {
        val state = blockingState ?: return
        if (windowRestrictionBusy || parentAuthPending || extensionActionInFlight) return
        val latest = readRule(activity, true)
        if (!guardXposedUiMode(activity, latest, "window_exit")) return
        if (state.warningExtension != null) {
            finishWarningExtension(activity, latest, leave = true)
            return
        }
        if (state.reason == LimitBlockReason.QUOTA && !latest.limitEnforcementMode.usesBreakPage() &&
            !latest.groupPerLaunchEnabled) {
            finishDirectQuotaPage(activity, latest)
            return
        }
        if (state.reason == LimitBlockReason.QUOTA && state.reachedKinds.any {
                it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH
            }) {
            val closed = if (latest.groupPerLaunchEnabled) closeSharedQuotaOnExit(activity, latest) else {
                forfeitExtensionOnQuotaExit(activity, latest)
                true
            }
            if (closed) claimEndedExtensionCooldown(activity, latest, extensionRound(latest))
        }
        extensionChoiceFlow?.close()
        windowRestrictionBusy = true
        windowRestrictionPanel?.update(hookText(activity, latest, "正在关闭窗口", "Closing window"), "", false, false, true)
        val bridge = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge(activity, Process.myUid()) {
            blockingState?.token == state.token && windowRestrictionActivity.get() === activity &&
                lastLoadedRule?.version == latest.version && lastLoadedRule?.groupVersion == latest.groupVersion &&
                lastLoadedRule?.protectionModeGeneration == latest.protectionModeGeneration && !parentAuthPending && !temporaryParentOverrideActive
        }
        val panel = windowRestrictionPanel
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finish(code: Int) {
            if (!completed.compareAndSet(false, true) || windowRestrictionPanel !== panel) return
            windowRestrictionBusy = false
            if (code == com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.CLOSED) detachBlockingOverlay()
            else {
                showWindowRestriction(activity, state, readRule(activity, true))
                panel?.showStatus(hookText(activity, latest, "无法自动关闭，请使用小窗关闭按钮", "Use the floating-window close control"))
            }
        }
        if (!com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.request(bridge, mainHandler, ::finish)) finish(0)
        // TargetTaskExitBridge confirms task removal asynchronously and may need up to
        // three seconds on OEM task managers. Keep the panel busy until that confirmation
        // window expires instead of reporting a false failure while the window is closing.
        mainHandler.postDelayed({ finish(0) }, com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.CONFIRMATION_TIMEOUT_MILLIS)
    }

    private val localExtensionIo = java.util.concurrent.Executors.newFixedThreadPool(2) { task ->
        Thread(task, "TimeStop-ExtensionClaim").apply { isDaemon = true }
    }
    private var localRecoveryResult: ((Int, Intent?) -> Unit)? = null
    private var localRecoveryRequestCode: Int? = null

    fun onExtensionBootstrapResult(request: Int, result: Int, data: Intent?) {
        if (request == localRecoveryRequestCode) localRecoveryResult?.invoke(result, data)
    }

    private fun submitLocalExtension(
        activity: Activity, rule: HookRule, state: BlockingState,
        confirmation: com.liuml.apptimelimiter.ui.ExtensionConfirmation,
    ) {
        val generation = ++extensionActionGeneration
        val request = confirmation.requestId
        diagnostic(activity, event = "EXTENSION_LOCAL_SUBMISSION",
            message = "attempt=$generation;minutes=${confirmation.minutes};phase=confirm")
        val incident = if (state.warningExtension != null) {
            if (rule.groupEnabled) "group-launch|${rule.groupId}|${confirmation.session}"
            else "app-launch|$packageName|${confirmation.session}"
        } else quotaIncidentId(rule, thresholdStatus(activity, rule)).orEmpty()
        val boot = CooldownClock.bootCount(activity)
        val app = activity.applicationContext
        val params = Bundle().apply {
            putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
            putString(RuleContract.KEY_EXTENSION_SESSION_ID, confirmation.session)
            putString(RuleContract.KEY_EXTENSION_REQUEST_ID, request)
            putString(RuleContract.KEY_DAY_TOKEN, confirmation.day)
            putString(RuleContract.KEY_INCIDENT_ID, incident)
            putString(RuleContract.KEY_DAILY_LAUNCH_REQUEST_ID, dailyLaunchAdmissionRequest)
            val sharedHandoff = rule.groupPerLaunchEnabled && state.warningExtension == null
            putBoolean(RuleContract.KEY_EXTENSION_SHARED_HANDOFF, sharedHandoff)
            putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, if (sharedHandoff)
                RuleContract.EXTENSION_FLOW_VERSION_UNTIMED else RuleContract.EXTENSION_FLOW_VERSION_LOCAL)
            putInt(RuleContract.KEY_EXTENSION_BOOT, boot)
            putString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY,
                "${rule.version}|${rule.groupVersion}|${rule.protectionModeGeneration}")
            putInt(RuleContract.KEY_EXTENSION_MINUTES, confirmation.minutes)
            putLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, confirmation.elapsed)
            if (rule.groupEnabled) putLong(RuleContract.KEY_EXTENSION_ENTRY_OPENED_AT,
                localExtensionChoice?.state?.choosingSince ?: 0L)
            state.warningExtension?.let {
                putLong(RuleContract.KEY_EXTENSION_WARNING_OPENED_AT, it.openedAt)
                putLong(RuleContract.KEY_EXTENSION_WARNING_DEADLINE, it.deadline)
            }
        }
        var finished = false
        var submitted = false
        var recovered = false
        var timeout: Runnable? = null
        fun finish(zh: String, en: String, unknown: Boolean = false) {
            if (finished || generation != extensionActionGeneration) return
            diagnostic(activity, event = "EXTENSION_LOCAL_SUBMISSION",
                message = "attempt=$generation;phase=${if (unknown) "receipt_unknown" else "finished_without_apply"}")
            finished = true
            timeout?.let(mainHandler::removeCallbacks)
            extensionBootstrapPoll = null
            localRecoveryResult = null
            localRecoveryRequestCode = null
            extensionActionInFlight = false
            pendingExtensionChoice = null
            if (!unknown) {
                pendingExtensionRequestId = null
                savePersonalCycle(activity, rule)
            }
            extensionChoiceFlow?.submissionFinished(allowReselect = false)
            windowRestrictionPanel?.showStatus(hookText(activity, rule, zh, en))
            if (activityHandoffPending && resumedActivities.isEmpty) mainHandler.post(activityHandoffFinalize)
        }
        fun fail() = finish("无法连接时停，本次延时未完成", "Could not connect to Time Stop. Extension not completed.")
        fun unknown() = finish("延时结果待确认", "Extension result pending.", unknown = true)
        fun arm(ms: Long, action: () -> Unit) {
            timeout?.let(mainHandler::removeCallbacks)
            timeout = Runnable(action).also { mainHandler.postDelayed(it, ms) }
        }
        fun currentHost(): Activity? = windowRestrictionActivity.get()?.takeIf {
            resumedActivities.contains(it) && blockingState?.token == state.token && !it.isDestroyed
        }
        fun apply(reply: Bundle): Boolean {
            val duration = reply.getLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS)
            val deadline = reply.getLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE)
            if (!reply.getBoolean(RuleContract.KEY_EXTENSION_ALLOWED) || duration <= 0L || deadline <= 0L) return false
            diagnostic(activity, event = "EXTENSION_LOCAL_SUBMISSION",
                message = "attempt=$generation;phase=receipt;grantedMs=$duration;deadlineElapsedMs=$deadline;" +
                    "remainingMs=${(deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)}")
            val host = currentHost()
            val latest = lastLoadedRule ?: rule
            if (extensionRound(latest) == confirmation.session && latest.version == state.ruleVersion &&
                latest.groupVersion == state.groupVersion && blockingState?.token == state.token &&
                deadline > SystemClock.elapsedRealtime() &&
                !exitScheduled && canExtendWindowRestriction(host ?: activity, latest)
            ) {
                finished = true
                timeout?.let(mainHandler::removeCallbacks)
                localRecoveryResult = null
                localRecoveryRequestCode = null
                extensionBootstrapPoll = null
                extensionActionInFlight = false
                if (host == null) {
                    recordAppliedExtension(activity, latest, duration, deadline)
                    pendingExtensionChoice = null
                    if (activityHandoffPending && resumedActivities.isEmpty) mainHandler.post(activityHandoffFinalize)
                } else {
                    applyGrantedExtension(host, latest, generation, ExtensionClaimResult(
                        accepted = true, requiresAd = false, quotaExhausted = false, providerUnavailable = false,
                        grantedMillis = duration, deadlineElapsedMillis = deadline,
                    ))
                }
            } else {
                finish("延时已记录，当前限制仍生效", "Extension recorded. The current restriction still applies.")
            }
            return true
        }
        lateinit var attempt: (Boolean) -> Unit
        fun bootstrap() {
            if (recovered || submitted || finished) { fail(); return }
            val host = currentHost() ?: run { fail(); return }
            recovered = true
            diagnostic(activity, event = "EXTENSION_LOCAL_SUBMISSION", message = "attempt=$generation;phase=provider_recovery")
            extensionBootstrapPoll = Runnable {}
            val requestCode = 0x6000 + (generation % 0x1000L).toInt()
            localRecoveryRequestCode = requestCode
            localRecoveryResult = result@{ code, data ->
                if (finished || generation != extensionActionGeneration) return@result
                localRecoveryResult = null
                localRecoveryRequestCode = null
                if (code != Activity.RESULT_OK ||
                    data?.getBooleanExtra(ParentAuthBootstrapActivity.EXTRA_ACCESS_GRANTED, false) != true
                ) {
                    if (code == Activity.RESULT_CANCELED && data == null) {
                        finish("已取消打开时停，本次未延时", "Opening Time Stop was cancelled. No extension applied.")
                    } else fail()
                    return@result
                }
                val connectionDeadline = SystemClock.elapsedRealtime() + 8_000L
                arm(8_000L) { if (submitted) unknown() else fail() }
                val awaitResume = object : Runnable {
                    override fun run() {
                        if (finished || SystemClock.elapsedRealtime() >= connectionDeadline) return
                        if (currentHost() != null) attempt(true) else mainHandler.postDelayed(this, 80L)
                    }
                }
                mainHandler.post(awaitResume)
            }
            arm(30_000L) { fail() }
            val launched = runCatching {
                @Suppress("DEPRECATION")
                host.startActivityForResult(Intent().apply {
                    setClassName(BuildConfig.APPLICATION_ID, ParentAuthBootstrapActivity::class.java.name)
                    putExtra(ParentAuthBootstrapActivity.EXTRA_TARGET_PACKAGE, packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }, requestCode)
            }.isSuccess
            if (!launched) fail()
        }
        attempt = { afterBootstrap ->
            localExtensionIo.execute {
                val client = existingRuleClient ?: runCatching {
                    app.contentResolver.acquireUnstableContentProviderClient(RuleContract.CONTENT_URI)
                }.getOrNull()?.also { existingRuleClient = it }
                val capability = if (client == null) "" else runCatching {
                    client.call(RuleContract.METHOD_REGISTER_CONTROL_RESUME, packageName, Bundle().apply {
                        putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                    })?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty()
                }.getOrDefault("")
                mainHandler.post registration@{
                    if (finished || generation != extensionActionGeneration) return@registration
                    if (capability.isEmpty() || client == null) {
                        if (existingRuleClient === client) existingRuleClient = null
                        client?.let { runCatching { it.close() } }
                        if (afterBootstrap) fail() else bootstrap()
                        return@registration
                    }
                    if (currentHost() == null || extensionRoundForfeited(app, confirmation.session)) {
                        fail()
                        return@registration
                    }
                    params.putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, capability)
                    pendingExtensionRequestId = request
                    pendingExtensionDay = confirmation.day
                    pendingExtensionCycleId = confirmation.session
                    savePersonalCycle(activity, rule)
                    submitted = true
                    arm(8_000L) { unknown() }
                    localExtensionIo.execute {
                        val response = runCatching {
                            client.call(RuleContract.METHOD_CLAIM_EXTENSION, packageName, params)
                        }.getOrNull()
                        val message = response?.getString(RuleContract.KEY_MESSAGE)
                        val ambiguous = response == null || message in setOf("extension_receipt_unavailable",
                            "extension_quota_persist_failed", "provider_exception")
                        val receipt = if (ambiguous) runCatching {
                            client.call(RuleContract.METHOD_CLAIM_EXTENSION, packageName, Bundle(params).apply {
                                putBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY, true)
                            })
                        }.getOrNull() else null
                        mainHandler.post reply@{
                            if (finished || generation != extensionActionGeneration) return@reply
                            if ((receipt ?: response)?.let(::apply) == true) return@reply
                            if (message == "extension_cap_changed" && state.warningExtension != null &&
                                currentHost() != null && response != null
                            ) {
                                val maxMinutes = response.getInt(RuleContract.KEY_EXTENSION_MAX_MINUTES)
                                val choice = localExtensionChoice
                                if (choice != null && maxMinutes in 1 until choice.maxMinutes) {
                                    choice.maxMinutes = maxMinutes
                                    choice.state = choice.state.copy(minutes = minOf(choice.state.minutes, maxMinutes))
                                    finished = true
                                    timeout?.let(mainHandler::removeCallbacks)
                                    extensionActionInFlight = false
                                    pendingExtensionRequestId = null
                                    pendingExtensionChoice = null
                                    savePersonalCycle(activity, rule)
                                    extensionChoiceFlow?.submissionFinished(allowReselect = true)
                                    windowRestrictionPanel?.showStatus(hookText(activity, rule,
                                        "可延时时长已缩短，请重新确认", "Less extension time is available. Confirm again."))
                                    return@reply
                                }
                            }
                            if (ambiguous) unknown()
                            else {
                                val copy = extensionDenialCopy(message, lastLoadedRule ?: rule)
                                finish(copy.first, copy.second)
                            }
                        }
                    }
                }
            }
        }
        arm(8_000L) { bootstrap() }
        attempt(false)
    }

    /**
     * Builds the standalone rest page launch. A null token means the authority could not be reached
     * (OEM startup manager blocks cold provider starts); the page then verifies its caller itself
     * and reads the authority in its own process.
     */
    private fun finishDirectQuotaPage(activity: Activity, rule: HookRule) {
        forfeitExtensionOnQuotaExit(activity, rule)
        val status = thresholdStatus(activity, rule)
        if (status.reached) {
            // Keep the blocking view attached until the normal exit path removes the task.
            blockingOverlayFallback = true
            forceExit(activity, rule, status)
        } else {
            removeBlockingOverlay(activity, "direct_quota_rule_changed")
            processResumedActivity(activity, true, activity, false)
        }
    }

    private fun breakPageIntent(
        activity: Activity,
        state: BlockingState,
        rule: HookRule,
        breakSessionToken: String?,
        attemptId: String,
        visibilityReceiver: ResultReceiver?,
        acceptedPresentation: ((com.liuml.apptimelimiter.core.IndependentExtensionBinding) -> Boolean)? = null,
    ): Intent {
        val exitBridge = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge(
            activity,
            ModuleUid.resolve(activity),
            isAcceptedPresentation = acceptedPresentation,
        ) {
            blockingState?.token == state.token &&
                lastLoadedRule?.version == rule.version &&
                lastLoadedRule?.groupVersion == rule.groupVersion &&
                lastLoadedRule?.protectionModeGeneration == rule.protectionModeGeneration &&
                !temporaryParentOverrideActive && !parentAuthPending
        }
        return Intent().apply {
            putExtras(Bundle().apply {
                putBinder(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.EXTRA, exitBridge)
                putString(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.MODE, exitBridge.windowMode.name)
                putInt(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.TASK_ID, exitBridge.boundTaskId)
            })
            setClassName(BuildConfig.APPLICATION_ID, LimitBlockActivity::class.java.name)
            putExtra(LimitBlockActivity.EXTRA_TARGET_PACKAGE, packageName)
            putExtra(LimitBlockActivity.EXTRA_BREAK_SESSION_TOKEN, breakSessionToken.orEmpty())
            if (breakSessionToken == null) {
                putExtra(LimitBlockActivity.EXTRA_TOKENLESS_LAUNCH, true)
            }
            putExtra(LimitBlockActivity.EXTRA_RULE_VERSION, state.ruleVersion)
            putExtra(LimitBlockActivity.EXTRA_GROUP_VERSION, state.groupVersion)
            // The page compares these to decide whether process-local facts are still valid;
            // display-only edits keep them stable, so the page does not end on its own.
            putExtra(
                LimitBlockActivity.EXTRA_RUNTIME_REVISION,
                effectiveRuntimeRevision(activity, rule),
            )
            putExtra(
                LimitBlockActivity.EXTRA_GROUP_RUNTIME_REVISION,
                rule.groupRuntimeRevision.takeIf { it != 0L } ?: rule.groupVersion,
            )
            putExtra(LimitBlockActivity.EXTRA_INCIDENT_ID, state.token)
            putExtra(LimitBlockActivity.EXTRA_COOLDOWN_ENDS_AT, state.cooldownEndsAtMillis)
            putExtra(LimitBlockActivity.EXTRA_DIRECT_EXIT_EXTENSION, state.directExtension)
            if (state.reason == LimitBlockReason.QUOTA && state.cooldownEndsAtMillis <= 0L) {
                putExtra(LimitBlockActivity.EXTRA_EXTENSION_ENDED_RECEIVER,
                    object : ResultReceiver(mainHandler) {
                        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                            val current = blockingState ?: return
                            if (current.token != state.token || current.reason != LimitBlockReason.QUOTA ||
                                temporaryParentOverrideActive || parentAuthPending) return
                            val expectedRound = resultData?.getString(RuleContract.KEY_EXTENSION_SESSION_ID).orEmpty()
                            val latest = readRule(activity, true)
                            if (!latest.enabled || extensionRound(latest) != expectedRound || expectedRound.isBlank()) return
                            if (resultData?.getBoolean(LimitBlockActivity.EXTRA_EXTENSION_ENTRY_EXPIRED) == true) {
                                externalExpiredEntryScope = restrictionEntryScope(current, latest, expectedRound)
                            }
                            if (!latest.groupPerLaunchEnabled) forfeitExtensionOnQuotaExit(activity, latest)
                            endedExtensionRound = expectedRound
                            if (!latest.limitEnforcementMode.usesBreakPage()) {
                                finishDirectQuotaPage(activity, latest)
                                return
                            }
                            val cooldownEnd = claimEndedExtensionCooldown(activity, latest, expectedRound)
                            if (cooldownEnd <= 0L) return
                            val reply = com.liuml.apptimelimiter.ipc.ExtensionEndReceipt.replyFrom(resultData)
                            if (reply == null) diagnostic(activity, "WARN", "EXTENSION_COOLDOWN_REPLY_UNAVAILABLE",
                                "reason=invalid_receiver")
                            reply?.send(0, Bundle().apply {
                                putLong(LimitBlockActivity.EXTRA_COOLDOWN_ENDS_AT, cooldownEnd)
                            })
                        }
                    })
            }
            putExtra(
                LimitBlockActivity.EXTRA_REACHED_KINDS,
                state.reachedKinds.joinToString(",") { it.name },
            )
            putExtra(LimitBlockActivity.EXTRA_DAY_TOKEN, LocalDate.now().toString())
            putExtra(LimitBlockActivity.EXTRA_ENGLISH, isEnglish(activity, rule))
            putExtra(LimitBlockActivity.EXTRA_CONTROL_SESSION_ID, processSessionId)
            putExtra(LimitBlockActivity.EXTRA_EXTENSION_ROUND_ID, extensionRound(rule))
            putExtra(LimitBlockActivity.EXTRA_PRE_OPEN_EXTENSION_DENIED, openingExtensionDenied(activity, rule))
            putExtra(LimitBlockActivity.EXTRA_EXTENSION_FORFEITED,
                extensionRoundForfeited(activity, extensionRound(rule)))
            val entryScope = restrictionEntryScope(state, rule, extensionRound(rule))
            putExtra(LimitBlockActivity.EXTRA_EXTENSION_ENTRY_EXPIRED, entryScope != null &&
                ((entryScope == restrictionEntryScope && restrictionEntryPresentation.expired) ||
                    entryScope == externalExpiredEntryScope))
            putExtra(LimitBlockActivity.EXTRA_LAUNCH_ATTEMPT_ID, attemptId)
            if (visibilityReceiver != null) {
                putExtra(LimitBlockActivity.EXTRA_VISIBILITY_RECEIVER, visibilityReceiver)
            }
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        }
    }

    private fun breakVisibilityScope(activity: Activity, token: String, rule: HookRule) =
        RestrictionVisibilityDeadline.Scope(activity.taskId, perLaunchCycleGeneration, rule.protectionModeGeneration, token)

    private fun keepPendingBreakPage(activity: Activity, token: String, rule: HookRule): Boolean {
        val window = breakVisibilityWindow ?: return false
        val timeout = externalBreakPageVisibilityTimeout ?: return false
        if (externalBreakPageVisibilityReceiver == null || blockingState?.token != token ||
            exitScheduled || !rule.enabled || rule.protectionMode != ProtectionMode.XPOSED
        ) return false
        val action = RestrictionVisibilityDeadline.onReentry(
            window.scope, breakVisibilityScope(activity, token, rule), SystemClock.elapsedRealtime(), window.deadlineElapsed,
        )
        if (action == RestrictionVisibilityDeadline.Reentry.EVALUATE) return false
        if (!externalBreakPageReentryLogged) {
            externalBreakPageReentryLogged = true
            diagnostic(activity, event = "EXTERNAL_BREAK_PAGE_VISIBILITY_WAIT_RETAINED",
                message = "task=${activity.taskId}, attempt=${externalBreakPageVisibilityAttemptId.take(12)}, action=$action")
        }
        if (action == RestrictionVisibilityDeadline.Reentry.RUN_TIMEOUT) {
            // Let an already queued visibility report run first. The watchdog still owns this
            // attempt, so reevaluation must never mount a new restriction panel in the meantime.
            mainHandler.removeCallbacks(timeout)
            mainHandler.post(timeout)
        }
        return true
    }

    private fun restrictionTimeoutHost(origin: Activity, taskId: Int): Activity? =
        currentResumedActivity()?.takeIf { it.taskId == taskId }
            ?: origin.takeIf { it.taskId == taskId && !it.isFinishing && !it.isDestroyed }

    private fun showExternalBreakPage(
        activity: Activity,
        state: BlockingState,
        rule: HookRule,
        previous: BlockingState?,
        sameTask: Boolean = false,
        retriedStaleCooldown: Boolean = false,
    ): Boolean {
        if (sameTask && !canOpenTaskControl(activity)) return false
        if (!sameTask && !canOpenSeparateRestriction(activity, state)) return false
        if (keepPendingBreakPage(activity, state.token, rule)) return true
        clearExternalBreakPageVisibility()
        val attemptId = UUID.randomUUID().toString()
        val scope = breakVisibilityScope(activity, state.token, rule)
        val attemptGeneration = scope.generation
        val waitsForCooldownStartup = sameTask && state.reason == LimitBlockReason.COOLDOWN
        val window = breakVisibilityWindow?.takeIf {
            it.scope == scope || (retriedStaleCooldown && state.reason == LimitBlockReason.COOLDOWN &&
                it.scope.copy(restriction = state.token) == scope)
        }?.let { if (it.scope == scope) it else it.copy(scope = scope) } ?: BreakVisibilityWindow(
            scope,
            SystemClock.elapsedRealtime() + if (waitsForCooldownStartup) {
                (state.cooldownEndsAtMillis - System.currentTimeMillis()).coerceIn(
                    0L,
                    com.liuml.apptimelimiter.AuthorityStartup.READY_TIMEOUT_MILLIS + EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT_MS,
                )
            } else EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT_MS,
        )
        breakVisibilityWindow = window
        fun exitOnTimeout(currentState: BlockingState, latestRule: HookRule) {
            val host = restrictionTimeoutHost(activity, scope.taskId) ?: return
            if (currentState.reason == LimitBlockReason.COOLDOWN && cooldownEndedWhileWaiting(host, currentState)) return
            diagnostic(
                host, level = "WARN", event = "EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT",
                message = "attempt=${attemptId.take(12)}, reason=${currentState.reason}, task=${scope.taskId}",
            )
            exitWithoutVisibleUi(host, latestRule, currentState, cause = "visibility_timeout")
        }
        if (SystemClock.elapsedRealtime() >= window.deadlineElapsed) {
            exitOnTimeout(state, rule)
            return true
        }
        // The same-task Activity verifies Android's result caller and current rules inside
        // the manager. It can start that process even when the target cannot reach its provider.
        val breakSessionToken = if (sameTask) null else createBreakSessionToken(activity)
        if (!sameTask && breakSessionToken == null && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // The authority needs a cold-start (measured 1.8-2.0 s) before it can mint a token;
            // closing the app on the very first attempt is what users report as a crash.
            // No "recover the authority first" step here: OEM startup managers refuse that bind
            // (MIUI/ColorOS log `prevent start ... by contentprovider`), so binding only burns the
            // first retry. The retries below are what actually outlast a cold start.
            if (breakPageTokenAttempts < BREAK_PAGE_TOKEN_ATTEMPTS) {
                breakPageTokenAttempts++
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "EXTERNAL_BREAK_PAGE_TOKEN_RETRY",
                    message = "attempt=$breakPageTokenAttempts; token=${state.token}",
                )
                mainHandler.postDelayed(
                    Runnable {
                        // The retry is the last chance to show a page: whoever is still blocked must
                        // never end up with neither a page nor an exit, which looks like the limit
                        // silently stopped working. blockingState is only set once a page is up, so
                        // the retry must run from the captured state instead of requiring it.
                        if (exitScheduled || breakVisibilityWindow !== window ||
                            perLaunchCycleGeneration != attemptGeneration
                        ) return@Runnable
                        val active = blockingState
                        if (active != null && active.token != state.token) return@Runnable
                        if (SystemClock.elapsedRealtime() >= window.deadlineElapsed) {
                            exitOnTimeout(active ?: state, lastLoadedRule ?: rule)
                            return@Runnable
                        }
                        val latest = runCatching { readRule(activity, true) }
                            .getOrNull()
                            ?: lastLoadedRule
                            ?: return@Runnable
                        diagnostic(
                            activity,
                            event = "EXTERNAL_BREAK_PAGE_TOKEN_RETRY_RUN",
                            message = "attempt=$breakPageTokenAttempts; token=${state.token}",
                        )
                        val shown = runCatching {
                            showExternalBreakPage(activity, state, latest, previous)
                        }.getOrDefault(false)
                        if (!shown) exitWithoutVisibleUi(activity, latest, state, cause = "no_claim")
                    },
                    minOf(BREAK_PAGE_TOKEN_RETRY_DELAY_MILLIS,
                        (window.deadlineElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)),
                )
                return true
            }
            breakPageTokenAttempts = 0
            diagnostic(
                activity,
                level = "ERROR",
                event = "EXTERNAL_BREAK_PAGE_TOKEN_FAILED",
                message = "独立休息页授权令牌签发失败，将回退到安全退出",
            )
            return false
        }
        breakPageTokenAttempts = 0
        val handoffLaunch = extensionRound(rule).takeIf {
            it.isNotBlank() && rule.groupPerLaunchEnabled && state.reason == LimitBlockReason.QUOTA
        }?.let { round ->
            SharedExtensionIdentity(packageName, processSessionId, state.token, round,
                "${rule.version}|${rule.groupVersion}|${rule.protectionModeGeneration}", scope.taskId, window.sharedHandoffId)
        }
        val requiresIndependentAcceptance = !sameTask && state.directExtension && handoffLaunch != null &&
            rule.limitEnforcementMode == LimitEnforcementMode.FORCE_EXIT
        var acceptedPresentation: com.liuml.apptimelimiter.core.IndependentExtensionBinding? = null
        if (sameTask) {
            diagnostic(
                activity,
                event = "BREAK_PAGE_TASK_AUTH_LAUNCH",
                message = "task=${activity.taskId}, attempt=${attemptId.take(12)}",
            )
        }
        val shouldPauseMedia = previous?.token != state.token ||
            previous.reason != state.reason
        if (shouldPauseMedia) {
            val pauseResult = runCatching {
                mediaPauseController.pauseCommonMedia()
            }.onFailure { error ->
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "MEDIA_PAUSE_FAILED",
                    message = "${error.javaClass.simpleName}:${error.message}",
                )
            }.getOrNull()
            if (pauseResult != null) {
                diagnostic(
                    activity,
                    event = "MEDIA_PAUSE_ATTEMPT",
                    message = "tracked=${pauseResult.trackedPlayers}, paused=${pauseResult.pausedPlayers}, webViews=${pauseResult.webViewsSignaled}",
                )
            }
        }
        lateinit var visibilityReceiver: ResultReceiver
        visibilityReceiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (
                    externalBreakPageVisibilityReceiver !== visibilityReceiver ||
                    externalBreakPageVisibilityAttemptId != attemptId
                ) {
                    diagnostic(activity, event = "EXTERNAL_BREAK_PAGE_VISIBILITY_LATE",
                        message = "attempt=${attemptId.take(12)}, reason=attempt_closed")
                    return
                }
                val resultAttemptId = resultData?.getString(LimitBlockActivity.EXTRA_LAUNCH_ATTEMPT_ID).orEmpty()
                if (resultAttemptId != attemptId) {
                    diagnostic(
                        activity,
                        level = "WARN",
                        event = "EXTERNAL_BREAK_PAGE_VISIBILITY_IGNORED",
                        message = "reason=attempt_mismatch, expected=${attemptId.take(12)}, actual=${resultAttemptId.take(12)}",
                    )
                    return
                }
                val currentState = blockingState
                val latestRule = lastLoadedRule
                val host = restrictionTimeoutHost(activity, scope.taskId)
                val current = currentState != null && latestRule != null && host != null &&
                    isExternalBreakPageVisibilityCurrent(
                        host,
                        visibilityReceiver,
                        attemptId,
                        currentState,
                        latestRule,
                        scope,
                    )
                val targetBridge = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
                val gatedShown = requiresIndependentAcceptance && resultCode == LimitBlockActivity.RESULT_VISIBILITY_SHOWN
                val presentation = if (gatedShown) targetBridge.readPresentation(resultData) else null
                val acceptanceReply = if (gatedShown) targetBridge.readPresentationReply(resultData) else null
                if (gatedShown && (presentation?.matchesOpening(attemptId, scope.taskId) != true ||
                        acceptanceReply == null)) {
                    // A positive result without this attempt's presentation cannot cancel its watchdog.
                    return
                }
                clearExternalBreakPageVisibility(visibilityReceiver, attemptId)
                if (!current) {
                    diagnostic(
                        activity,
                        event = "EXTERNAL_BREAK_PAGE_VISIBILITY_IGNORED",
                        message = "reason=stale_state",
                    )
                    return
                }
                val confirmedAt = resultData?.getLong(LimitBlockActivity.EXTRA_VISIBILITY_RECORDED_ELAPSED, 0L) ?: 0L
                val receivedAt = SystemClock.elapsedRealtime()
                val onTime = if (gatedShown) com.liuml.apptimelimiter.core.acceptIndependentExtensionVisibility(
                    presentation, attemptId, scope.taskId, confirmedAt, window.deadlineElapsed, receivedAt, current,
                ) else RestrictionVisibilityDeadline.onTime(confirmedAt, window.deadlineElapsed, receivedAt)
                if (!onTime) {
                    diagnostic(activity, event = "EXTERNAL_BREAK_PAGE_VISIBILITY_LATE",
                        message = "attempt=${attemptId.take(12)}, reason=deadline_elapsed")
                    exitOnTimeout(checkNotNull(currentState), checkNotNull(latestRule))
                    return
                }
                val resultReason = resultData
                    ?.getString(LimitBlockActivity.EXTRA_VISIBILITY_RESULT_REASON)
                    .orEmpty()
                if (resultCode == LimitBlockActivity.RESULT_VISIBILITY_SHOWN) {
                    if (sameTask && taskControlKey == "restriction:${currentState.token}") taskControlVisible = true
                    visibleBreakPageToken = currentState.token
                    if (breakVisibilityWindow === window) breakVisibilityWindow = null
                    if (gatedShown) {
                        val verified = checkNotNull(presentation)
                        acceptedPresentation = verified
                        acceptanceReply?.send(targetBridge.PRESENTATION_ACCEPTED, Bundle().apply {
                            targetBridge.writePresentation(this, verified)
                        })
                    }
                    diagnostic(
                        activity,
                        event = "EXTERNAL_BREAK_PAGE_VISIBLE",
                        message = "task=${activity.taskId}, sameTask=$sameTask, attempt=${attemptId.take(12)}, reason=$resultReason, token=${currentState.token.take(48)}",
                    )
                } else {
                    diagnostic(
                        activity,
                        level = "WARN",
                        event = "EXTERNAL_BREAK_PAGE_VISIBILITY_FAILED",
                        message = "attempt=${attemptId.take(12)}, reason=$resultReason, resultCode=$resultCode",
                    )
                    val retryHost = checkNotNull(host)
                    if (waitsForCooldownStartup && cooldownEndedWhileWaiting(retryHost, currentState)) return
                    if (sameTask && !retriedStaleCooldown && currentState.reason == LimitBlockReason.COOLDOWN &&
                        resultReason == RuleContract.REASON_STALE_CONTROL_IDENTITY &&
                        retryCooldownPageWithFreshRule(retryHost, currentState, latestRule)
                    ) return
                    if (!sameTask || !retryRestrictionOutsideTask(retryHost, currentState, latestRule)) {
                        exitWithoutVisibleUi(retryHost, latestRule, currentState, cause = "visibility_failed")
                    }
                }
            }
        }
        val accepted = runCatching {
            val intent = breakPageIntent(activity, state, rule, breakSessionToken, attemptId, visibilityReceiver,
                acceptedPresentation = if (requiresIndependentAcceptance) ({ offered ->
                    offered == acceptedPresentation && visibleBreakPageToken == state.token &&
                        !exitScheduled && perLaunchCycleGeneration == scope.generation
                }) else null)
                .putExtra(LimitBlockActivity.EXTRA_VISIBILITY_DEADLINE, window.deadlineElapsed)
            if (requiresIndependentAcceptance) intent.putExtra(LimitBlockActivity.EXTRA_INDEPENDENT_VISIBILITY_ACCEPTANCE, true)
            handoffLaunch?.let { intent.putExtra(LimitBlockActivity.EXTRA_SHARED_EXTENSION_LAUNCH, it.handoffId) }
            diagnostic(activity, event = "EXTERNAL_BREAK_PAGE_LAUNCH_REQUEST",
                message = "attempt=${attemptId.take(12)}, reason=${state.reason}, sameTask=$sameTask")
            if (sameTask) {
                if (!startTaskControl(activity, "restriction:${state.token}", intent, TaskLimitBlockActivity::class.java)) {
                    return@runCatching false
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // The standalone page verifies Android's caller UID and package. A cross-UID
                // startActivity only exposes that identity when this launch opts in.
                val options = ActivityOptions.makeBasic().setShareIdentityEnabled(true)
                activity.startActivity(intent, options.toBundle())
            } else {
                activity.startActivity(intent)
            }
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
            true
        }.onFailure { error ->
            diagnostic(
                activity,
                level = "ERROR",
                event = "EXTERNAL_BREAK_PAGE_FAILED",
                message = "独立休息页启动失败，将回退到安全退出；${error.javaClass.simpleName}:${error.message}",
            )
        }.getOrDefault(false)
        if (!accepted) {
            clearExternalBreakPageVisibility()
            return false
        }
        blockingState = state.copy(managerDirectExtensionScope = scope.takeIf { state.directExtension })
        sharedExtensionDeparture = handoffLaunch?.let {
            SharedExtensionDepartureCandidate(it, rule.groupId, scope.generation, window.deadlineElapsed)
        }
        externalBreakPageVisibilityReceiver = visibilityReceiver
        externalBreakPageVisibilityAttemptId = attemptId
        val waitMillis = (window.deadlineElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val timeout = Runnable {
            if (
                externalBreakPageVisibilityReceiver !== visibilityReceiver ||
                externalBreakPageVisibilityAttemptId != attemptId
            ) return@Runnable
            val currentState = blockingState
            val latestRule = lastLoadedRule
            val host = restrictionTimeoutHost(activity, scope.taskId)
            val current = currentState != null && latestRule != null && host != null &&
                isExternalBreakPageVisibilityCurrent(
                    host,
                    visibilityReceiver,
                    attemptId,
                    currentState,
                    latestRule,
                    scope,
                )
            clearExternalBreakPageVisibility(visibilityReceiver, attemptId)
            if (!current) {
                diagnostic(
                    activity,
                    event = "EXTERNAL_BREAK_PAGE_VISIBILITY_IGNORED",
                    message = "reason=stale_timeout",
                )
                return@Runnable
            }
            exitOnTimeout(checkNotNull(currentState), checkNotNull(latestRule))
        }
        externalBreakPageVisibilityTimeout = timeout
        mainHandler.postDelayed(timeout, waitMillis)
        diagnostic(
            activity,
            event = "EXTERNAL_BREAK_PAGE_LAUNCH_ACCEPTED",
            message = "reason=${state.reason}, task=${activity.taskId}, window=${controlWindow(activity)}, sameTask=$sameTask, attempt=${attemptId.take(12)}, waitMs=$waitMillis, transition=${when {
                previous == null -> "NEW"
                previous.reason != state.reason -> "REASON_CHANGED"
                else -> "UPDATED"
            }}",
        )
        return true
    }

    private fun cooldownEndedWhileWaiting(activity: Activity, state: BlockingState): Boolean {
        if (System.currentTimeMillis() < state.cooldownEndsAtMillis) return false
        clearTaskControl("restriction:${state.token}")
        diagnostic(activity, event = "COOLDOWN_PAGE_WAIT_ENDED", message = "reason=cooldown_elapsed, task=${activity.taskId}")
        if (resumedActivities.contains(activity)) {
            processResumedActivity(activity, processWasForeground = true, previousActivity = activity, resumedDuringHandoff = false)
        }
        return true
    }

    private fun retryCooldownPageWithFreshRule(
        activity: Activity,
        state: BlockingState,
        previousRule: HookRule,
    ): Boolean {
        // The rejected page has already started the manager, so try its current rule before
        // falling back to the asynchronously refreshed mirror.
        val rule = runCatching { readRule(activity, reloadFallback = true, requireProvider = true) }
            .getOrNull() ?: return false
        if (rule.isDegradedSnapshot() || rule.protectionMode != ProtectionMode.XPOSED ||
            rule.protectionModeGeneration != previousRule.protectionModeGeneration ||
            (rule.version == state.ruleVersion && rule.groupVersion == state.groupVersion)
        ) return false
        // Apply the new revision before launching. A delayed target onResume would otherwise
        // reset the per-launch generation and invalidate this attempt's visibility reply.
        applyRuntimeChange(activity, rule)
        clearTaskControl("restriction:${state.token}")
        refreshTemporaryParentOverride(activity, rule)
        if (!rule.enabled || temporaryParentOverrideActive || parentAuthPending || parentOverrideAwaitingTargetResume) {
            removeBlockingOverlay(activity, "cooldown_claim_no_longer_applies")
            return true
        }
        val remainingMillis = cooldownRemainingMillis(activity, rule)
        if (remainingMillis <= 0L) {
            removeBlockingOverlay(activity, "cooldown_claim_ended")
            return true
        }
        if (!rule.limitEnforcementMode.usesBreakPage()) {
            forceCooldownExit(activity, rule, remainingMillis, statsPersisted = false)
            return true
        }
        val refreshed = state.copy(
            token = "cooldown:${rule.cooldownToken()}",
            ruleVersion = rule.version,
            groupVersion = rule.groupVersion,
            cooldownEndsAtMillis = safeAdd(System.currentTimeMillis(), remainingMillis),
            reachedKinds = cooldownReachedKinds(activity, rule),
            roundAtBlock = extensionRound(rule),
        )
        diagnostic(
            activity,
            event = "COOLDOWN_PAGE_CLAIM_RETRY",
            message = "rule=${state.ruleVersion}->${rule.version}; group=${state.groupVersion}->${rule.groupVersion}",
        )
        return showExternalBreakPage(activity, refreshed, rule, state, sameTask = true, retriedStaleCooldown = true) ||
            retryRestrictionOutsideTask(activity, refreshed, rule)
    }

    private fun isExternalBreakPageVisibilityCurrent(
        activity: Activity,
        receiver: ResultReceiver,
        attemptId: String,
        state: BlockingState,
        rule: HookRule,
        scope: RestrictionVisibilityDeadline.Scope,
    ): Boolean =
        externalBreakPageVisibilityReceiver === receiver &&
            externalBreakPageVisibilityAttemptId == attemptId &&
            blockingState?.token == state.token &&
            state.ruleVersion == rule.version &&
            state.groupVersion == rule.groupVersion &&
            lastLoadedRule?.version == rule.version &&
            lastLoadedRule?.groupVersion == rule.groupVersion &&
            lastLoadedRule?.protectionModeGeneration == rule.protectionModeGeneration &&
            breakVisibilityScope(activity, state.token, rule) == scope &&
            rule.enabled &&
            rule.protectionMode == ProtectionMode.XPOSED &&
            !temporaryParentOverrideActive &&
            !parentAuthPending &&
            !parentOverrideAwaitingTargetResume &&
            !activity.isFinishing &&
            !activity.isDestroyed

    private fun clearExternalBreakPageVisibility(
        expectedReceiver: ResultReceiver? = null,
        expectedAttemptId: String = "",
    ) {
        if (
            expectedReceiver != null &&
            (
                externalBreakPageVisibilityReceiver !== expectedReceiver ||
                    externalBreakPageVisibilityAttemptId != expectedAttemptId
                )
        ) return
        externalBreakPageVisibilityTimeout?.let(mainHandler::removeCallbacks)
        externalBreakPageVisibilityTimeout = null
        externalBreakPageVisibilityReceiver = null
        externalBreakPageVisibilityAttemptId = ""
        externalBreakPageReentryLogged = false
    }

    private fun createBreakSessionToken(context: Context): String? = runCatching {
        context.contentResolver.call(
            RuleContract.CONTENT_URI,
            RuleContract.METHOD_CREATE_BREAK_SESSION,
            packageName,
            null,
        )
    }.getOrNull()
        ?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
        ?.getString(RuleContract.KEY_BREAK_SESSION_TOKEN)
        ?.takeIf(String::isNotBlank)

    private fun detachBlockingOverlay(keepExternalVisibility: Boolean = false) {
        controlHost.onRestrictionBack = null
        restrictionDailyUsage.clear()
        restrictionRemainingUsage.clear()
        extensionChoiceFlow?.detach()
        extensionChoiceFlow = null
        windowRestrictionActivity.get()?.let { host ->
            diagnostic(
                host,
                event = "SURFACE_DETACH",
                message = "surface=embedded;token=${blockingState?.token.orEmpty()};pid=${Process.myPid()}",
            )
        }
        windowRestrictionRefresh?.let(mainHandler::removeCallbacks)
        windowRestrictionRefresh = null
        if (!keepExternalVisibility) clearExternalBreakPageVisibility()
        windowRestrictionPanel?.let(controlHost::detachIfMounted)
        windowRestrictionPanel?.detach()
        windowRestrictionPanel = null
        windowRestrictionActivity.clear()
        windowRestrictionBusy = false
        windowRestrictionVisibilityConfirmed = false
    }

    private fun exitWithoutVisibleUi(
        activity: Activity,
        rule: HookRule,
        state: BlockingState,
        cause: String = "no_visible_page",
    ) {
        if (exitScheduled || safeExitWithoutVisibleUiToken == state.token) return
        // Closing the app while no page was ever shown reads as a silent crash. One deferred
        // attempt to put the page up is cheaper than explaining a missing explanation page.
        if (cause != "visibility_timeout" && visibleBreakPageToken != state.token && blindExitFallbackToken != state.token) {
            blindExitFallbackToken = state.token
            val latest = runCatching { readRule(activity, true) }.getOrNull() ?: lastLoadedRule
            val deferred = latest != null &&
                runCatching { showExternalBreakPage(activity, state, latest, state) }.getOrDefault(false)
            if (deferred) {
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "EXIT_WITHOUT_VISIBLE_UI_DEFERRED",
                    message = "cause=$cause, token=${state.token.take(48)}",
                )
                return
            }
        }
        safeExitWithoutVisibleUiToken = state.token
        val exitTaskId = activity.taskId
        if (exitTaskId >= 0) {
            visibilityExitTaskId = exitTaskId
            val nowElapsed = SystemClock.elapsedRealtime()
            guardedVisibilityExitTasks.entries.removeAll { it.value <= nowElapsed }
            guardedVisibilityExitTasks[exitTaskId] = nowElapsed + EXIT_RECOVERY_DELAY_MS
        } else {
            exitScheduled = true
        }
        clearTaskControl("restriction:${state.token}")
        if (taskRestrictionFallbackKey == "restriction:${state.token}") taskRestrictionFallbackKey = null
        cancelSessionPlan(dismissDialog = true)
        // Same rule as every other exit path: book the current segment before timing stops.
        if (foregroundStartedAt != NOT_RUNNING) commitActiveSegment(activity, rule)
        stopTiming()
        dismissScheduleWarning()
        detachBlockingOverlay()
        blockingState = null
        blockingOverlayFallback = false
        diagnostic(
            activity,
            level = "WARN",
            event = "EXIT_WITHOUT_VISIBLE_UI",
            message = "reason=${state.reason}, exit_without_visible_ui_reason=$cause, token=${state.token.take(48)}, ruleVersion=${rule.version}, groupVersion=${rule.groupVersion}, pid=${Process.myPid()}",
        )
        closeActivityUi(activity, eventPrefix = "EXIT_WITHOUT_VISIBLE_UI")
        scheduleExitRecovery()
    }

    private fun removeBlockingOverlay(activity: Activity, reason: String) {
        val previous = blockingState ?: return
        val surface = if (windowRestrictionPanel != null) "embedded" else "external"
        detachBlockingOverlay()
        controlHost.clear()
        blockingState = null
        blockingOverlayFallback = false
        diagnostic(
            activity,
            event = "EXTERNAL_BREAK_PAGE_REMOVED",
            message = "$reason;surface=$surface;previous=${previous.reason};attempt=$extensionActionGeneration;" +
                "pending=$extensionActionInFlight;deadlineElapsedMs=$extensionGraceUntilElapsedMillis;" +
                "remainingMs=${(extensionGraceUntilElapsedMillis - SystemClock.elapsedRealtime()).coerceAtLeast(0L)}",
        )
    }

    private fun enforceBlockingConditions(
        activity: Activity,
        rule: HookRule,
        openedDuringBlockedTime: Boolean,
        launchStatsPersisted: Boolean,
        deferDailyLaunchAdmission: Boolean = false,
    ): Boolean {
        if (!rule.enabled) {
            if (blockingState != null) {
                removeBlockingOverlay(activity, "规则已关闭")
            }
            return false
        }
        completeRestCycleIfNeeded(activity, rule)
        val scheduleDecision = rule.hasSchedule().takeIf { it }?.let { evaluateSchedule(rule) }
        val cooldownRemaining = cooldownRemainingMillis(activity, rule)
        val thresholdStatus = (rule.hasTimedQuota() || rule.dailyLaunchLimitEnabled).takeIf { it }?.let {
            thresholdStatus(activity, rule)
        }
        val snapshot = (thresholdStatus?.snapshot ?: RuleDecisionSnapshot()).copy(
            scheduleBlocked = scheduleDecision?.allowed == false,
            cooldownRemainingMillis = cooldownRemaining,
            planRemainingMillis = sessionPlanRemainingMillis().takeIf { it != NOT_RUNNING },
        )
        // Confirm/skip may have just consumed the last slot for this very entry.
        // Keep the raw counter for display, but do not feed it back into the admission check.
        val checkLaunchCount = !deferDailyLaunchAdmission && rule.dailyLaunchLimitEnabled && !hasDailyLaunchAdmission(rule)
        // S01–S17 are decided by one policy; the hook only maps the result onto an action.
        val decision = GateOutcomePolicy.decide(
            GateRequest(
                ruleLoaded = true,
                masterEnabled = rule.enabled,
                scheduleBlocked = scheduleDecision?.allowed == false,
                cooldownRemainingMillis = cooldownRemaining,
                reachedKinds = if (checkLaunchCount) snapshot.reachedKinds
                    else snapshot.reachedKinds - QuotaKind.APP_DAILY_LAUNCH,
                grouped = rule.groupId.isNotBlank(),
                dailyLaunchLimitReached = checkLaunchCount && dailyLaunchBlocked(rule),
                dailyLaunchUsed = rule.dailyLaunchUsed.takeIf { checkLaunchCount },
                dailyLaunchLimit = rule.dailyLaunchLimit.takeIf { checkLaunchCount },
                planRemainingMillis = sessionPlanRemainingMillis().takeIf { it != NOT_RUNNING } ?: 0L,
            )
        )
        val block = decision as? GateDecision.Block
        val choosing = blockingState?.takeIf { it.warningExtension != null }
        if (choosing != null) {
            val stillValid = block == null && choosing.ruleVersion == rule.version &&
                choosing.groupVersion == rule.groupVersion && choosing.roundAtBlock == extensionRound(rule) &&
                !rule.pomodoroBlocked &&
                windowExtensionAction(activity, rule).enabled
            if (stillValid) return showWindowRestriction(activity, choosing, rule)
            forfeitExtensionOnQuotaExit(activity, rule)
            removeBlockingOverlay(activity, "warning_extension_invalidated")
        }
        // AllowWithNotice(SESSION_PLAN_EXPIRED) is silently allowed here: the plan executor keeps
        // its exit-only semantics, and a finished plan is not a limitation (§9 ban on extra exits).
        return when (block?.reason) {
            LimitBlockReason.SCHEDULE -> {
                forceScheduleExit(
                    activity,
                    rule,
                    checkNotNull(scheduleDecision),
                    openedDuringBlockedTime,
                    snapshot,
                )
                true
            }
            LimitBlockReason.COOLDOWN -> {
                forceCooldownExit(activity, rule, cooldownRemaining, launchStatsPersisted, snapshot)
                true
            }
            LimitBlockReason.QUOTA -> {
                // Block.startsCooldown is the policy's verdict; cooling duration is resolved by
                // ForceExitReasonPolicy inside forceExit (null = rule-configured duration).
                forceExit(activity, rule, checkNotNull(thresholdStatus), gateBlock = block)
                true
            }
            LimitBlockReason.DAILY_LAUNCH_LIMIT -> {
                // S14 is a limit, not an overrun: it must never start a cooldown (P0-1).
                forceExit(
                    activity,
                    rule,
                    checkNotNull(thresholdStatus),
                    gateBlock = block,
                    cooldownDurationMillis = 0L,
                )
                true
            }
            null -> {
                val previous = blockingState
                if (previous != null) {
                    val cause = when {
                        rule.version != previous.ruleVersion || rule.groupVersion != previous.groupVersion -> "rule_changed"
                        previous.reason == LimitBlockReason.COOLDOWN && cooldownRemaining <= 0L -> "cooldown_ended"
                        previous.reason == LimitBlockReason.SCHEDULE && scheduleDecision?.allowed == true -> "schedule_opened"
                        previous.roundAtBlock.isNotEmpty() && previous.roundAtBlock != extensionRound(rule) -> "round_reset"
                        else -> "snapshot_allows"
                    }
                    removeBlockingOverlay(activity, "$cause;quotaRemainingMs=${thresholdStatus?.remainingMillis};cooldownMs=$cooldownRemaining")
                }
                false
            }
        }
    }

    private fun suppressSessionPlanForBlock(
        context: Context,
        reason: LimitBlockReason?,
    ) {
        cancelPendingSessionPlanPrompt()
        sessionPlanDialog?.dismiss()
        sessionPlanDialog = null
        activeSessionPlanDialogMode = null
        activeSessionPlanPromptId = null
        restoreReplanWarningOnResume = false
        diagnostic(
            context,
            event = "SESSION_PLAN_SUPPRESSED_BLOCKED",
            message = "cycle=$perLaunchCycleGeneration;reason=${reason?.name?.lowercase(Locale.ROOT) ?: "pending_exit"}",
        )
    }

    private fun completeRestCycleIfNeeded(
        activity: Activity,
        rule: HookRule,
        recoverFromStore: Boolean = false,
    ): Boolean {
        // Only the Provider can restart a shared group cycle.
        if (!rule.enabled || rule.groupEnabled || extensionActionInFlight ||
            SystemClock.elapsedRealtime() < extensionGraceUntilElapsedMillis ||
            ParentControlSessionPolicy.ownsSessionUi(parentAuthPending, parentOverrideAwaitingTargetResume,
                temporaryParentOverrideActive)) return false
        val state = blockingState
        val nowMillis = System.currentTimeMillis()
        val recovered = if (state == null && recoverFromStore && rule.perLaunchEnabled &&
            rule.limitEnforcementMode.usesBreakPage() && perLaunchCommittedMs > 0L) {
            runCatching { localCooldownRecord(activity, rule) }.getOrNull()?.takeIf {
                quotaKindFromIncident(it.incidentId) == QuotaKind.APP_PER_LAUNCH
            }
        } else null
        if (
            !RestPagePolicy.shouldStartNewPerLaunchCycle(
                mode = rule.limitEnforcementMode,
                previousReason = state?.reason ?: recovered?.let { LimitBlockReason.COOLDOWN },
                cooldownEndsAtMillis = state?.cooldownEndsAtMillis ?: recovered?.endsAtMillis ?: 0L,
                nowMillis = nowMillis,
                reachedKinds = state?.reachedKinds ?: setOf(QuotaKind.APP_PER_LAUNCH),
            )
        ) return false
        if (cooldownRemainingMillis(activity, rule) > 0L) return false
        val oldCycle = perLaunchCycleGeneration
        perLaunchCommittedMs = 0L
        clearSharedGroupSessionState()
        perLaunchCycleGeneration++
        invalidateOpeningAdmission(activity, "personal_cooldown_ended", oldCycle)
        resetGrantedExtension()
        extensionsUsedThisProcess = 0
        savePersonalCycle(activity, rule)
        warningShownForExtensionMs = Long.MIN_VALUE
        warningVibratedForExtensionMs = Long.MIN_VALUE
        incidentOccurredAtMillis.keys.removeAll { incidentId ->
            incidentId.startsWith("app-launch|") ||
                incidentId.startsWith("group-launch|")
        }
        blockingState = state?.copy(
            reachedKinds = state.reachedKinds.filterNotTo(linkedSetOf()) {
                it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH
            },
            cooldownEndsAtMillis = 0L,
        )
        diagnostic(
            activity,
            event = "REST_CYCLE_RESUMED",
            message = "reason=personal_cooldown_ended;oldCycle=$oldCycle;cycle=$perLaunchCycleGeneration",
        )
        return true
    }

    private fun startNewPerLaunchCycleAfterRestIfNeeded(
        activity: Activity,
        rule: HookRule,
    ) {
        val backgroundedAt = processBackgroundedAtElapsedMillis
        val recoveredGap = recoveredPersonalRestGapMillis
        recoveredPersonalRestGapMillis = 0L
        val extensionInterruptedRest = extensionGrantedWhileBackgrounded
        extensionGrantedWhileBackgrounded = false
        if (rule.groupPerLaunchEnabled) {
            processBackgroundedAtElapsedMillis = NOT_RUNNING
            return
        }
        val remainingCooldown = cooldownRemainingMillis(activity, rule)
        val extensionInterruptsRest = extensionInterruptedRest ||
            SystemClock.elapsedRealtime() < extensionGraceUntilElapsedMillis
        val decision = PerLaunchRestPolicy.evaluate(
            hasPerLaunchQuota = rule.perLaunchEnabled || rule.preOpenGateEnabled || rule.dailyLaunchLimitEnabled,
            configuredCooldownMillis = rule.configuredCooldownMillis(),
            backgroundedAtElapsedMillis = backgroundedAt,
            nowElapsedMillis = SystemClock.elapsedRealtime(),
            blockingStateActive = blockingState != null,
            activeCooldownRemainingMillis = remainingCooldown,
            extensionGrantedDuringBackground = extensionInterruptsRest,
            recoveredBackgroundGapMillis = recoveredGap,
        )
        processBackgroundedAtElapsedMillis = NOT_RUNNING
        if (!decision.shouldStartNewCycle) {
            if (decision.backgroundGapMillis > 0L && blockingState != null) {
                diagnostic(activity, event = "PER_LAUNCH_REST_RETAINED",
                    message = "gapMs=${decision.backgroundGapMillis}, cooldownMs=$remainingCooldown, extensionActive=$extensionInterruptsRest")
            }
            return
        }

        stopTimingCallbacks()
        dismissWarning(resetForCurrentLimit = true)
        dismissScheduleWarning()
        perLaunchCommittedMs = 0L
        clearSharedGroupSessionState()
        val oldCycle = perLaunchCycleGeneration
        perLaunchCycleGeneration++
        invalidateOpeningAdmission(activity, "background_rest_completed", oldCycle)
        resetGrantedExtension()
        extensionsUsedThisProcess = 0
        savePersonalCycle(activity, rule)
        warningShownForExtensionMs = Long.MIN_VALUE
        warningVibratedForExtensionMs = Long.MIN_VALUE
        incidentOccurredAtMillis.keys.removeAll { incidentId ->
            incidentId.startsWith("app-launch|") ||
                incidentId.startsWith("group-launch|")
        }
        // Keep daily/schedule evidence; remove only the expired continuous-use evidence.
        blockingState = blockingState?.let { state ->
            state.copy(
                reachedKinds = state.reachedKinds.filterNotTo(linkedSetOf()) {
                    it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH
                },
                cooldownEndsAtMillis = 0L,
            )
        }
        diagnostic(
            activity,
            event = "PER_LAUNCH_REST_RESET",
            message = "离开应用达到休息时长，开始新的单次轮次；gap=${decision.backgroundGapMillis / 1000.0}s, required=${com.liuml.apptimelimiter.core.SessionRestPolicy.intervalMillis(rule.configuredCooldownMillis() > 0L, rule.configuredCooldownMillis()) / 1000.0}s, cycle=$perLaunchCycleGeneration, group=${rule.groupEnabled}",
        )
    }

    /**
     * Applies a freshly read rule to this process.
     *
     * Rule writes always bump `version`, so comparing versions reset the per-launch cycle, the
     * granted extension and the shared group session even for theme or reminder edits. The control
     * semantics are compared instead, and the running segment is committed first so usage accrued
     * under the previous rule is not lost by the reset.
     */
    private fun applyRuntimeChange(activity: Activity, rule: HookRule) {
        val currentRevision = effectiveRuntimeRevision(activity, rule)
        // Older mirrors use the rule version as the fallback fingerprint. Replacing the fallback
        // with the authoritative fingerprint of the same saved rule does not start a new round.
        val sameStoredRule = loadedRuleVersion != 0L && loadedRuleVersion == rule.version &&
            loadedGroupId == rule.groupId && loadedGroupVersion == rule.groupVersion
        val previousRevision = if (sameStoredRule && loadedRuntimeRevision == loadedRuleVersion) {
            currentRevision
        } else loadedRuntimeRevision
        // Senders older than this build omit the group fingerprint; fall back to the group's edit
        // counter so an old management build still resets on group-limit edits instead of comparing
        // an always-zero revision against a real one.
        val currentGroupRevision = rule.groupRuntimeRevision
            .takeIf { it != RuntimeChangePolicy.UNKNOWN_REVISION } ?: rule.groupVersion
        val decision = RuntimeChangePolicy.decide(
            previousRuntimeRevision = previousRevision,
            currentRuntimeRevision = currentRevision,
            previousGroupRevision = loadedGroupRuntimeRevision,
            currentGroupRevision = currentGroupRevision,
            previousMembershipRevision = loadedGroupMembershipRevision,
            currentMembershipRevision = rule.groupMembershipRevision,
            previousGroupId = loadedGroupId,
            currentGroupId = rule.groupId,
            // A segment counts as active until commitActiveSegment stops it.
            segmentActive = foregroundStartedAt != NOT_RUNNING,
        )
        val previousCooldownEnabled = appliedCooldownEnabled
        val previousGroupCooldownEnabled = appliedGroupCooldownEnabled
        appliedCooldownEnabled = rule.cooldownEnabled
        appliedGroupCooldownEnabled = rule.groupCooldownEnabled
        // Turning the cooldown switch off must drop the live window immediately. Without this the
        // old deadline keeps blocking until it expires on its own — and with the zero-duration
        // claim no longer wiping records, nothing else clears it.
        if (previousCooldownEnabled == true && !rule.cooldownEnabled) {
            val cleared = runCatching {
                LocalCooldownStore(activity).invalidate(rule.localCooldownIdentity())
            }.getOrDefault(false)
            diagnostic(
                activity,
                event = "COOLDOWN_INVALIDATED",
                message = "scope=app; identity=${rule.localCooldownIdentity()}; cleared=$cleared",
            )
        }
        // Group cooldowns live in the manager's repository, which already removes the runtime
        // window when the group's switch is saved off. Never fake that state in the target process.
        if (previousGroupCooldownEnabled == true && !rule.groupCooldownEnabled) {
            diagnostic(
                activity,
                event = "COOLDOWN_INVALIDATED",
                message = "scope=group; group=${rule.groupId}; cleared=provider",
            )
        }
        if (!decision.resetRuntime) {
            loadedRuleVersion = rule.version
            loadedGroupVersion = rule.groupVersion
            loadedRuntimeRevision = currentRevision
            loadedGroupRuntimeRevision = currentGroupRevision
            loadedGroupMembershipRevision = rule.groupMembershipRevision
            loadedGroupId = rule.groupId
            return
        }
        diagnostic(
            activity,
            event = "RULE_RUNTIME_RESET",
            message = "revision=${decision.runtimeRevisionChanged}; group=${decision.groupRevisionChanged}; members=${decision.memberSetChanged}; committed=${decision.commitSegmentFirst}; version=${rule.version}; groupVersion=${rule.groupVersion}",
        )
        // The reset must never run before the running segment is written down. The policy owns that
        // order so this call site cannot drift again; a violation would be a programming error, so
        // it is reported instead of silently counting usage twice.
        val steps = RuntimeChangeOrderingPolicy.steps(RuntimeEvent.RULE_SAVED)
        val violations = RuntimeChangeOrderingPolicy.violations(RuntimeEvent.RULE_SAVED, steps)
        if (violations.isNotEmpty()) {
            diagnostic(
                activity,
                level = "WARN",
                event = "RUNTIME_ORDER_VIOLATION",
                message = violations.joinToString(";"),
            )
        }
        // A step that throws must not swallow the reset: the fingerprint is only advanced after the
        // reset actually ran, so a failed attempt is retried by the next rule delivery instead of
        // being remembered as "already applied".
        var resetApplied = false
        for (step in steps) {
            try {
                when (step) {
                    RuntimeStep.CommitSegment -> if (decision.commitSegmentFirst) {
                        commitActiveSegment(activity, rule)
                    }
                    RuntimeStep.ApplyRuntimeReset -> {
                    perLaunchCommittedMs = 0L
                    // A group quota/name edit refreshes the rule but must keep the shared per-launch
                    // session: only a group switch or a changed member set restarts it.
                    if (decision.resetGroupSession) clearSharedGroupSessionState()
                    resetGrantedExtension()
                    extensionsUsedThisProcess = 0
                    perLaunchCycleGeneration++
                    if (personalCycleLoaded) savePersonalCycle(activity, rule)
                    // The per-launch cycle restarted, so evidence reached under the old quota must
                    // not keep blocking the app; daily and schedule evidence stay, and so does a
                    // cooldown they started.
                    blockingState = blockingState?.let { state ->
                        val evidence = RestrictionEvidenceResetPolicy.afterRuntimeChange(
                            RestrictionEvidenceResetPolicy.Evidence(
                                reachedKinds = state.reachedKinds,
                                cooldownEndsAtMillis = state.cooldownEndsAtMillis,
                            ),
                            resetRuntime = true,
                            perLaunchConfigured = rule.perLaunchEnabled || rule.groupPerLaunchEnabled,
                        )
                        state.copy(
                            reachedKinds = evidence.reachedKinds,
                            cooldownEndsAtMillis = evidence.cooldownEndsAtMillis,
                        )
                    }
                    warningShownForExtensionMs = Long.MIN_VALUE
                    warningVibratedForExtensionMs = Long.MIN_VALUE
                        if (decision.commitSegmentFirst) {
                            // commitActiveSegment already stopped the clock for the old rule.
                            foregroundStartedAt = NOT_RUNNING
                            foregroundDayToken = -1
                        }
                        resetApplied = true
                    }
                    // Rule state is persisted by the repository that delivered it; there is no
                    // separate process-local write to perform here.
                    RuntimeStep.PersistState -> Unit
                }
            } catch (failure: Throwable) {
                diagnostic(
                    activity,
                    level = "ERROR",
                    event = "RUNTIME_RESET_STEP_FAILED",
                    message = "step=${step.name}; error=${failure.javaClass.simpleName}:${failure.message.orEmpty().take(120)}",
                )
            }
        }
        if (!resetApplied) return
        loadedRuleVersion = rule.version
        loadedGroupVersion = rule.groupVersion
        loadedRuntimeRevision = currentRevision
        loadedGroupRuntimeRevision = currentGroupRevision
        loadedGroupMembershipRevision = rule.groupMembershipRevision
        loadedGroupId = rule.groupId
    }

    /**
     * Senders older than this build omit the fingerprint. Fall back to the monotonic version, which
     * is the previous behaviour, instead of assuming "unchanged" forever.
     */
    private fun effectiveRuntimeRevision(activity: Activity, rule: HookRule): Long {
        if (rule.runtimeRevision != RuntimeChangePolicy.UNKNOWN_REVISION) return rule.runtimeRevision
        if (loadedRuleVersion != 0L && rule.version == loadedRuleVersion &&
            rule.groupId == loadedGroupId && rule.groupVersion == loadedGroupVersion &&
            loadedRuntimeRevision != RuntimeChangePolicy.UNKNOWN_REVISION
        ) return loadedRuntimeRevision
        if (!runtimeRevisionFallbackLogged) {
            runtimeRevisionFallbackLogged = true
            diagnostic(
                activity,
                event = "RUNTIME_REVISION_FALLBACK",
                message = "package=$packageName; version=${rule.version}",
            )
        }
        return if (rule.version != 0L) rule.version else RuntimeChangePolicy.UNKNOWN_REVISION
    }

    private fun clearSharedGroupSessionState() {
        sharedExtensionDeparture = null
        openingGroupRoundConfirmed = false
        sharedGroupSessionId = ""
        sharedGroupSessionUsedMs = 0L
        sharedGroupSessionSequence = 0L
        sharedGroupSessionFailureLogged = false
        sharedGroupSessionHandoffRefreshPending = false
    }

    /** The Hook must never write ad state into the target app sandbox. */

    private fun finishTarget(
        activity: Activity,
        message: String,
        statsPersisted: Boolean,
        allowRootForceStop: Boolean = true,
        terminateProcess: Boolean = true,
        removeTask: Boolean = true,
        scheduleRootExit: Boolean = false,
    ) {
        val runtimeRule = lastLoadedRule
        val runtime = runtimeRule?.let { current -> runCatching {
            automaticRuleCall(activity, RuleContract.METHOD_ENTER_CONTROL_RESTRICTION, Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                    putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, controlResumeCapability)
                    putString(RuleContract.KEY_INCIDENT_ID, "exit:$processSessionId")
                    putLong(RuleContract.KEY_VERSION, current.version)
                    putLong(RuleContract.KEY_GROUP_VERSION, current.groupVersion)
                    putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, current.protectionModeGeneration)
                })
        }.getOrNull() }
        if (runtime?.getString(RuleContract.KEY_MESSAGE) == "parent_allowance_exists") {
            exitScheduled = false
            return
        }
        if (runtime?.getBoolean(RuleContract.KEY_OK, false) != true) {
            diagnostic(activity, "WARN", "CONTROL_RUNTIME_FAIL_CLOSED", "restriction uses local safe exit")
        }
        runCatching {
            // The task can disappear before the system Toast does. Keep this message short and
            // state-based; future-tense countdown copy belongs only in the pre-exit banner.
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }.onFailure {
            diagnostic(activity, level = "WARN", event = "EXIT_NOTICE_FAILED", message = it.toString())
        }
        closeActivityUi(activity, removeTask = removeTask)
        runCatching {
            automaticRuleCall(activity, RuleContract.METHOD_FINISH_CONTROL_RESTRICTION,
                Bundle().apply { putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId) })
        }.onFailure { diagnostic(activity, "WARN", "CONTROL_RUNTIME_RELEASE_FAILED", it.javaClass.simpleName) }
        if (!terminateProcess) {
            diagnostic(
                activity,
                level = "WARN",
                event = "PROCESS_TERMINATION_SKIPPED",
                message = "仅结束当前决策 Activity，保留目标进程；reason=pre_open_gate_failure",
            )
            scheduleExitRecovery()
            return
        }
        if (!isSafeToTerminateProcess(activity)) {
            diagnostic(
                activity,
                level = "WARN",
                event = "PROCESS_KILL_SKIPPED",
                message = "为避免影响系统稳定性，仅关闭界面；uid=${Process.myUid()}, process=$processName",
            )
            scheduleExitRecovery()
            return
        }
        if (!statsPersisted) {
            // The normal retry may already have exhausted its backoff budget. Force one final
            // attempt while this process is still alive so the limit-hit counter is not lost.
            mainHandler.removeCallbacks(statsRetry)
            mainHandler.postDelayed(statsRetry, FINAL_STATS_RETRY_DELAY_MS)
        }
        val currentRule = lastLoadedRule
        if (
            allowRootForceStop &&
            currentRule?.protectionMode == ProtectionMode.XPOSED &&
            currentRule.rootEnhancementEnabled &&
            currentRule.limitEnforcementMode == LimitEnforcementMode.FORCE_EXIT
        ) {
            val incidentId = "xposed-root|$packageName|${processSessionId.take(80)}|${SystemClock.elapsedRealtime()}"
            diagnostic(
                activity,
                event = "ROOT_AUTH_REQUESTED",
                message = "reason=limit_execution; manager_provider=true; incident=${incidentId.take(80)}",
            )
            Thread {
                val response = runCatching {
                    activity.applicationContext.contentResolver.call(
                        RuleContract.CONTENT_URI,
                        RuleContract.METHOD_ROOT_FORCE_STOP_SELF,
                        packageName,
                        Bundle().apply {
                            putString(RuleContract.KEY_INCIDENT_ID, incidentId)
                            putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                            putLong(RuleContract.KEY_VERSION, currentRule.version)
                            putLong(RuleContract.KEY_GROUP_VERSION, currentRule.groupVersion)
                            putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, currentRule.protectionModeGeneration)
                            putBoolean("schedule_root_exit", scheduleRootExit)
                        },
                    )
                }.getOrNull()
                val accepted = response?.getBoolean(RuleContract.KEY_OK, false) == true
                val result = response?.getString(RuleContract.KEY_MESSAGE)
                    ?.take(40)
                    .orEmpty()
                runCatching {
                    diagnostic(
                        activity,
                        level = if (accepted) {
                            "INFO"
                        } else {
                            "WARN"
                        },
                        event = "ROOT_FORCE_STOP_DISPATCH",
                        message = "result=${if (accepted) result.ifBlank { "queued" } else "fallback"}; manager_provider=true; incident=${incidentId.take(80)}",
                    )
                }
                if (accepted) {
                    // The provider accepted a validated request. Keep the existing process exit
                    // as fail-closed fallback while the manager-owned su command completes.
                    runCatching {
                        Thread.sleep(ROOT_PROCESS_KILL_GRACE_MILLIS)
                        Process.killProcess(Process.myPid())
                    }
                } else {
                    // Root is an enhancement only. Never treat an unavailable or failed Root
                    // command as a successful release; retain the existing fail-closed exit.
                    mainHandler.post {
                        requestCurrentProcessTermination(activity, statsPersisted)
                    }
                }
            }.apply {
                isDaemon = true
                name = "TimeStop-RootForceStop"
                start()
            }
            return
        }
        requestCurrentProcessTermination(activity, statsPersisted)
    }

    private fun requestCurrentProcessTermination(activity: Activity, statsPersisted: Boolean) {
        mainHandler.postDelayed(
            {
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "PROCESS_TERMINATION_REQUESTED",
                    message = "请求结束当前 Hook 进程；pid=${Process.myPid()}, process=$processName, scope=current_process_only",
                )
                runCatching { Process.killProcess(Process.myPid()) }
                    .onFailure {
                        diagnostic(
                            activity,
                            level = "ERROR",
                            event = "PROCESS_KILL_FAILED",
                            message = it.toString(),
                        )
                    }
                scheduleExitRecovery()
            },
            if (statsPersisted) EXIT_DELAY_MS else EXIT_DELAY_AFTER_STATS_FAILURE_MS,
        )
    }

    private fun closeActivityUi(
        activity: Activity,
        eventPrefix: String? = null,
        removeTask: Boolean = true,
    ) {
        fun event(defaultName: String): String = eventPrefix?.let { "${it}_$defaultName" } ?: defaultName
        if (!removeTask) {
            diagnostic(activity, event = event("TARGET_ACTIVITY_FINISH_REQUESTED"), message = "task=${activity.taskId}; scope=current_activity_only")
            runCatching { activity.finish() }
                .onFailure { diagnostic(activity, "ERROR", event("FINISH_ACTIVITY_FAILED"), it.javaClass.simpleName) }
            return
        }
        // A target Activity can live in another app's task. Never remove that foreign task
        // or move it to the background; on an ownership failure finish only this Activity.
        val bridge = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge(activity, Process.myUid()) { true }
        val callback: (Int) -> Unit = { resultCode ->
            diagnostic(activity, if (resultCode == 1) "INFO" else "WARN", event("TARGET_TASK_EXIT_RESULT"),
                "task=${bridge.boundTaskId} result=$resultCode")
            if (resultCode != 1) runCatching { activity.finish() }
                .onFailure { diagnostic(activity, "ERROR", event("FINISH_ACTIVITY_FAILED"), it.javaClass.simpleName) }
        }
        if (!com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.request(bridge, mainHandler, callback)) callback(0)
    }

    private fun scheduleExitRecovery() {
        mainHandler.removeCallbacks(exitRecovery)
        mainHandler.postDelayed(exitRecovery, EXIT_RECOVERY_DELAY_MS)
    }

    private fun recoverPendingExit() {
        val scopedTaskId = visibilityExitTaskId
        val activity = resumedActivities.firstOrNull {
            !it.isFinishing && !it.isDestroyed && (scopedTaskId == null || it.taskId == scopedTaskId)
        }
        val action = ExitReentryPolicy.onRecoveryWindowElapsed(
            exitScheduled = exitScheduled,
            hasResumedActivity = activity != null,
        )
        when (action) {
            ExitRecoveryAction.NO_OP -> return
            ExitRecoveryAction.CLEAR_ONLY -> {
                exitScheduled = false
                return
            }
            ExitRecoveryAction.RECHECK_RESUMED_ACTIVITY -> Unit
        }

        exitScheduled = false
        checkNotNull(activity)
        activeActivity = WeakReference(activity)
        diagnostic(
            activity,
            level = "WARN",
            event = "EXIT_RECOVERY_RECHECK",
            message = "退出恢复窗口结束时仍有前台 Activity，重新读取规则；activity=${activity.javaClass.name}；process=$processName；pid=${Process.myPid()}",
        )
        processResumedActivity(
            activity = activity,
            processWasForeground = false,
            previousActivity = activity,
            resumedDuringHandoff = false,
        )
    }

    private fun leaveTargetByUser(activity: Activity, source: String) {
        if (source == "time_limit_warning" && !extensionActionInFlight) {
            lastLoadedRule?.let { rule -> forfeitExtensionOnQuotaExit(activity, rule) }
        }
        if (!com.liuml.apptimelimiter.core.TargetTaskExitPolicy.mayGoHome(
                com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.activityMode(activity))) {
            val originalRule = lastLoadedRule ?: return
            val originalSession = processSessionId
            val bridge = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge(activity, Process.myUid()) {
                lastLoadedRule?.enabled == true && processSessionId == originalSession &&
                    lastLoadedRule?.version == originalRule.version &&
                    lastLoadedRule?.groupVersion == originalRule.groupVersion &&
                    lastLoadedRule?.protectionModeGeneration == originalRule.protectionModeGeneration &&
                    !temporaryParentOverrideActive
            }
            val callback: (Int) -> Unit = { resultCode ->
                diagnostic(activity, if (resultCode == 1) "INFO" else "WARN",
                    "TARGET_TASK_EXIT_RESULT", "source=$source task=${bridge.boundTaskId} result=$resultCode")
                if (resultCode != 1) Toast.makeText(activity,
                    hookText(activity, lastLoadedRule ?: originalRule, "无法关闭此小窗，请手动关闭", "Unable to close this window. Close it manually."),
                    Toast.LENGTH_LONG).show()
            }
            if (!com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.request(bridge, mainHandler, callback)) callback(0)
            return
        }
        dismissWarning(resetForCurrentLimit = false)
        dismissScheduleWarning()
        dismissSessionPlanWarning()
        sessionPlanDialog?.dismiss()
        sessionPlanDialog = null
        activeSessionPlanDialogMode = null
        activeSessionPlanPromptId = null
        restoreReplanWarningOnResume = false
        diagnostic(
            activity,
            event = "USER_EXIT_REQUESTED",
            message = "source=$source",
        )
        val home = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { activity.startActivity(home) }
            .onFailure { error ->
                diagnostic(activity, level = "WARN", event = "USER_EXIT_HOME_FAILED", message = error.toString())
                runCatching { activity.moveTaskToBack(true) }
                    .onFailure {
                        diagnostic(activity, level = "WARN", event = "USER_EXIT_MOVE_TASK_FAILED", message = it.toString())
                    }
            }
    }

    private fun isSafeToTerminateProcess(activity: Activity): Boolean =
        ProcessTerminationPolicy.mayTerminate(
            targetPackage = packageName,
            activityPackage = activity.packageName,
            uid = Process.myUid(),
            firstApplicationUid = Process.FIRST_APPLICATION_UID,
            isSystemApp = activity.applicationInfo.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
        )

    private fun cooldownRemainingMillis(context: Context, rule: HookRule): Long {
        val nowWallMillis = System.currentTimeMillis()
        val identity = rule.localCooldownIdentity()
        val localRemaining = runCatching {
            val record = localCooldownRecord(context, rule)
            SharedCooldownPolicy.remainingMillisDual(
                record, nowWallMillis, SystemClock.elapsedRealtime(), CooldownClock.bootCount(context),
            )
        }.getOrElse { failure ->
            // Never translate a storage failure into "full configured duration": that restarts
            // the cooldown on every open. Anchor once per identity and let it decay.
            reportCooldownStoreFailure("read", identity, failure, rule, context)
            cooldownFallbackRemaining(identity, rule, nowWallMillis, blockingState?.cooldownEndsAtMillis ?: 0L)
        }
        val sharedRemaining = if (rule.groupEnabled && rule.groupCooldownEnabled) {
            runCatching {
                groupCooldownRemainingMillis(context, rule)
            }.getOrElse { failure ->
                val groupIdentity = "group-fallback:${rule.groupId}:${rule.groupCooldownMillis}"
                reportCooldownStoreFailure("read_group", groupIdentity, failure, rule, context)
                cooldownFallbackRemaining(
                    groupIdentity, rule, nowWallMillis, rule.groupCooldownEndsAtMillis,
                )
            }
        } else {
            0L
        }
        return maxOf(localRemaining, sharedRemaining)
    }

    private fun reportCooldownStoreFailure(
        stage: String,
        identity: String,
        failure: Throwable,
        rule: HookRule,
        context: Context,
    ) {
        blockingOverlayFallback = true
        if (!cooldownFailureLogged.add("$stage:$identity")) return
        diagnostic(
            context = context,
            level = "WARN",
            event = "COOLDOWN_STORE_FAILED",
            message = "stage=$stage; exception=${failure.javaClass.simpleName}: " +
                "${failure.message?.take(120)}; bootCount=${CooldownClock.bootCount(context)}; " +
                "wall=${System.currentTimeMillis()}; elapsed=${SystemClock.elapsedRealtime()}; " +
                "identity=$identity; configured=${rule.configuredCooldownMillis()}",
        )
    }

    private fun cooldownFallbackRemaining(
        identity: String,
        rule: HookRule,
        nowWallMillis: Long,
        absoluteEndMillis: Long,
    ): Long {
        val anchor = cooldownFallbackAnchors.getOrPut(identity) {
            com.liuml.apptimelimiter.core.CooldownFallbackPolicy.anchorEndMillis(
                nowWallMillis,
                rule.configuredCooldownMillis(),
            )
        }
        return com.liuml.apptimelimiter.core.CooldownFallbackPolicy.remainingMillis(
            absoluteEndMillis = absoluteEndMillis,
            anchorEndMillis = anchor,
            nowWallMillis = nowWallMillis,
        )
    }

    /** Target-private recovery only; cross-UID group authority remains the Provider. */
    private fun groupCooldownRemainingMillis(
        context: Context,
        rule: HookRule,
    ): Long {
        if (rule.groupCooldownEndsAtMillis <= 0L) return 0L
        val identity = listOf(
            rule.groupId, rule.groupVersion.toString(), rule.groupCooldownIncidentId,
            rule.groupCooldownEndsAtMillis.toString(), rule.groupCooldownMillis.toString(),
        ).joinToString("") { "${it.length}:$it" }
        val duration = rule.groupCooldownMillis.coerceAtLeast(0L)
        val recovered = LocalCooldownStore(context).readGroup(
            identity,
            SharedCooldownRecord(
                startedAtMillis = (rule.groupCooldownEndsAtMillis - duration).coerceAtLeast(0L),
                endsAtMillis = rule.groupCooldownEndsAtMillis,
                incidentId = rule.groupCooldownIncidentId,
                sourcePackage = rule.groupCooldownSourcePackage,
                endsAtElapsedMillis = rule.groupCooldownEndsAtElapsedMillis,
                bootCount = rule.groupCooldownBootCount,
            ),
        )
        return SharedCooldownPolicy.remainingMillisDual(
            recovered, System.currentTimeMillis(), SystemClock.elapsedRealtime(), CooldownClock.bootCount(context),
        )
    }

    private fun cooldownHeldCount(activity: Activity, key: String): Int =
        runCatching { LocalCooldownStore(activity.applicationContext).heldCount(key) }.getOrDefault(0)

    private fun cooldownRecordHeld(activity: Activity, key: String) {
        runCatching { LocalCooldownStore(activity.applicationContext).recordHeld(key) }
    }

    private fun quotaIncidentId(rule: HookRule, status: ThresholdStatus): String? =
        QuotaIncidentPolicy.incidentId(
            packageName = packageName,
            groupId = rule.groupId,
            dayToken = LocalDate.now().toString(),
            processSessionId = if (QuotaKind.GROUP_PER_LAUNCH in status.reachedKinds) {
                sharedGroupSessionId.ifBlank {
                    "$packageName:$processSessionId:$perLaunchCycleGeneration"
                }
            } else {
                personalCycleId()
            },
            reachedKinds = status.reachedKinds,
        )

    private fun emptyQuotaIncidentClaim(rule: HookRule, status: ThresholdStatus): QuotaIncidentClaim =
        QuotaIncidentClaim(
            // Incident id stays populated for statistics de-duplication even when nothing is claimed.
            incidentId = quotaIncidentId(rule, status).orEmpty(),
            isNewIncident = false,
            cooldownStarted = false,
            cooldownStartedAtMillis = 0L,
            cooldownEndsAtMillis = 0L,
        )

    private fun claimQuotaIncident(
        context: Context,
        rule: HookRule,
        status: ThresholdStatus,
        cooldownDurationMillis: Long,
    ): QuotaIncidentClaim {
        val incidentId = quotaIncidentId(rule, status) ?: return QuotaIncidentClaim(
            incidentId = "",
            isNewIncident = false,
            cooldownStarted = false,
            cooldownStartedAtMillis = 0L,
            cooldownEndsAtMillis = 0L,
        )
        val occurredAt = incidentOccurredAtMillis.getOrPut(incidentId) {
            LocalCooldownStore.Time(System.currentTimeMillis(), SystemClock.elapsedRealtime(), CooldownClock.bootCount(context))
        }
        if (status.groupOnlyReached && rule.groupEnabled && rule.groupId.isNotBlank()) {
            val providerClaim = claimGroupQuotaIncident(
                context = context,
                rule = rule,
                incidentId = incidentId,
                occurredAtMillis = occurredAt.wall,
            )
            if (providerClaim != null) return providerClaim
        }
        return try {
            claimLocalQuotaIncident(
                context = context,
                rule = rule,
                incidentId = incidentId,
                occurredAtMillis = occurredAt,
                // Duration comes from ForceExitReasonPolicy (single source); never re-read here.
                durationMillis = cooldownDurationMillis,
            )
        } catch (_: Exception) {
            blockingOverlayFallback = true
            diagnostic(context, level = "ERROR", event = "COOLDOWN_CLAIM_FAILED",
                message = "本地冷却认领失败；保持退出，不确认认领成功")
            QuotaIncidentClaim(incidentId = incidentId, isNewIncident = false,
                cooldownStarted = false, cooldownStartedAtMillis = 0L, cooldownEndsAtMillis = 0L)
        }
    }

    private fun claimGroupQuotaIncident(
        context: Context,
        rule: HookRule,
        incidentId: String,
        occurredAtMillis: Long,
    ): QuotaIncidentClaim? {
        val extras = Bundle().apply {
            putString(RuleContract.KEY_GROUP_ID, rule.groupId)
            putString(RuleContract.KEY_INCIDENT_ID, incidentId)
            putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
            putLong(RuleContract.KEY_INCIDENT_OCCURRED_AT_MS, occurredAtMillis)
            if (context is Activity) putInt(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.TASK_ID, context.taskId)
        }
        val result = runCatching {
            context.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_CLAIM_GROUP_COOLDOWN,
                packageName,
                extras,
            )
        }.getOrNull()?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) } ?: return null
        val event = result.getString(RuleContract.KEY_EVENT).orEmpty()
        val isNew = result.getBoolean(RuleContract.KEY_INCIDENT_NEW, false)
        val cooldownStarted = result.getBoolean(
            RuleContract.KEY_GROUP_COOLDOWN_STARTED,
            false,
        )
        val cooldownStartedAtMillis = result.getLong(
            RuleContract.KEY_GROUP_COOLDOWN_STARTED_AT_MS,
            0L,
        )
        val cooldownEndsAtMillis = result.getLong(
            RuleContract.KEY_GROUP_COOLDOWN_ENDS_AT_MS,
            0L,
        )
        val message = "group=${rule.groupId}, incident=$incidentId, new=$isNew, started=$cooldownStarted, end=$cooldownEndsAtMillis"
        if (event == "QUOTA_INCIDENT_DUPLICATE") {
            reportDuplicateQuotaIncident(context, incidentId, message)
        } else {
            diagnostic(
                context,
                event = event.ifBlank {
                    if (isNew) "GROUP_COOLDOWN_STARTED" else "GROUP_COOLDOWN_REUSED"
                },
                message = message,
            )
        }
        return QuotaIncidentClaim(
            incidentId = incidentId,
            isNewIncident = isNew,
            cooldownStarted = cooldownStarted,
            cooldownStartedAtMillis = cooldownStartedAtMillis,
            cooldownEndsAtMillis = cooldownEndsAtMillis,
        )
    }

    private fun claimLocalQuotaIncident(
        context: Context,
        rule: HookRule,
        incidentId: String,
        occurredAtMillis: LocalCooldownStore.Time,
        durationMillis: Long,
    ): QuotaIncidentClaim {
        val claim = LocalCooldownStore(context).claimWithClock(
            identity = rule.localCooldownIdentity(),
            duration = durationMillis,
            incident = incidentId,
            source = packageName,
            occurred = occurredAtMillis,
        )
        if (claim.cooldownStarted) {
            diagnostic(
                context,
                event = if (rule.groupEnabled) {
                    "GROUP_COOLDOWN_STARTED_LOCAL_FALLBACK"
                } else {
                    "COOLDOWN_STARTED"
                },
                message = "incident=$incidentId, duration=${durationMillis / 1000}s, targetPrivateOnly=${rule.groupEnabled}",
            )
        }
        return QuotaIncidentClaim(
            incidentId = incidentId,
            isNewIncident = claim.isNewIncident,
            cooldownStarted = claim.cooldownStarted,
            cooldownStartedAtMillis = claim.record.startedAtMillis,
            cooldownEndsAtMillis = claim.record.endsAtMillis,
        )
    }

    private fun localCooldownRecord(context: Context, rule: HookRule): SharedCooldownRecord =
        LocalCooldownStore(context).read(
            rule.localCooldownIdentity(),
            rule.configuredCooldownMillis(),
            rule.legacyLocalCooldownIdentity(),
        )

    private fun HookRule.localCooldownIdentity(): String =
        if (groupEnabled) {
            // Rule/group versions are deliberately excluded: saving any setting bumps them,
            // which used to strand an active cooldown under the previous identity and made the
            // next launch start a fresh full-length cooldown right after a save.
            "group-fallback:$groupId:$groupCooldownMillis"
        } else {
            "app:$cooldownMillis"
        }

    private fun HookRule.legacyLocalCooldownIdentity(): String =
        if (groupEnabled) {
            "group-fallback:$groupId:$groupVersion:$groupCooldownMillis"
        } else {
            "app:$version:$cooldownMillis"
        }

    private fun HookRule.configuredCooldownMillis(): Long =
        if (groupEnabled) {
            groupCooldownMillis.takeIf { groupCooldownEnabled } ?: 0L
        } else {
            cooldownMillis.takeIf { cooldownEnabled } ?: 0L
        }

    private fun HookRule.cooldownToken(): String =
        "$groupId:$groupCooldownEndsAtMillis:${localCooldownIdentity()}"

    private fun LimitEnforcementMode.usesBreakPage(): Boolean =
        this == LimitEnforcementMode.EXTERNAL_BREAK_PAGE

    private fun cooldownReachedKinds(context: Context, rule: HookRule): Set<QuotaKind> =
        buildSet {
            quotaKindFromIncident(rule.groupCooldownIncidentId)?.let(::add)
            // Do not let a storage exception escape the lifecycle Hook before safe exit.
            runCatching { localCooldownRecord(context, rule) }.onFailure {
                blockingOverlayFallback = true
            }.getOrNull()?.incidentId?.let(::quotaKindFromIncident)?.let(::add)
        }

    private fun quotaKindFromIncident(incidentId: String): QuotaKind? {
        val parts = incidentId.split('|')
        return when (parts.firstOrNull()) {
            // Incident ids no longer carry rule/group versions; the trailing field is always the
            // session token, so records written by an older build stay readable here.
            "group-daily" ->
                if (parts.getOrNull(1) == lastLoadedRule?.groupId) QuotaKind.GROUP_DAILY else null
            "group-launch" -> if (
                parts.getOrNull(1) == lastLoadedRule?.groupId &&
                isCurrentPerLaunchSession(parts.lastOrNull())
            ) {
                QuotaKind.GROUP_PER_LAUNCH
            } else {
                null
            }
            "app-daily" -> if (parts.getOrNull(1) == packageName) {
                QuotaKind.APP_DAILY
            } else {
                null
            }
            "app-launch" -> if (
                parts.getOrNull(1) == packageName &&
                isCurrentPerLaunchSession(parts.lastOrNull())
            ) {
                QuotaKind.APP_PER_LAUNCH
            } else {
                null
            }
            else -> null
        }
    }

    private fun isCurrentPerLaunchSession(candidate: String?): Boolean =
        candidate == personalCycleId() || candidate == "$processSessionId:$perLaunchCycleGeneration" ||
            (perLaunchCycleGeneration == 0L && candidate == processSessionId)

    private fun formatCooldownRemaining(
        context: Context,
        rule: HookRule,
        remainingMillis: Long,
    ): String {
        val totalSeconds = ((remainingMillis + 999L) / 1000L).coerceAtLeast(1L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (isEnglish(context, rule)) {
            when {
                minutes == 0L -> "$seconds sec"
                seconds == 0L -> "$minutes min"
                else -> "$minutes min $seconds sec"
            }
        } else {
            when {
                minutes == 0L -> "$seconds 秒"
                seconds == 0L -> "$minutes 分钟"
                else -> "$minutes 分 $seconds 秒"
            }
        }
    }

    private fun stopTimingCallbacks() {
        usageMilestoneStartedAt = NOT_RUNNING
        usageMilestones.clear()
        dismissBanner(WarningBannerKind.USAGE_MILESTONE)
        mainHandler.removeCallbacks(deadline)
        mainHandler.removeCallbacks(warningDeadline)
        mainHandler.removeCallbacks(scheduleDeadline)
        mainHandler.removeCallbacks(scheduleWarningDeadline)
        mainHandler.removeCallbacks(midnightDeadline)
        mainHandler.removeCallbacks(groupUsageSync)
        mainHandler.removeCallbacks(usageMilestoneDeadline)
    }

    private fun commitActiveSegment(
        activity: Activity,
        rule: HookRule,
        leaveGroupSession: Boolean = false,
        sharedDeparture: SharedExtensionIdentity? = null,
    ) {
        val segmentMs = activeSegmentMillis()
        if (segmentMs <= 0L) {
            if (leaveGroupSession && rule.groupPerLaunchEnabled) {
                syncGroupPerLaunchSession(activity, rule, SharedGroupSessionAction.LEAVE, sharedDeparture = sharedDeparture)
            }
            foregroundStartedAt = NOT_RUNNING
            foregroundDayToken = -1
            return
        }
        if (rule.dailyEnabled) {
            writeDailyState(
                activity,
                rule,
                authoritativeDailyTotalMillis(activity, rule, activeSegmentMillisForToday()),
            )
        }
        if (rule.perLaunchEnabled || rule.groupPerLaunchEnabled) {
            perLaunchCommittedMs = safeAdd(perLaunchCommittedMs, segmentMs)
            savePersonalCycle(activity, rule)
        }
        if (rule.groupPerLaunchEnabled) {
            syncGroupPerLaunchSession(
                context = activity,
                rule = rule,
                action = if (leaveGroupSession) {
                    SharedGroupSessionAction.LEAVE
                } else {
                    SharedGroupSessionAction.COMMIT
                },
                segmentMillis = segmentMs,
                sharedDeparture = sharedDeparture.takeIf { leaveGroupSession },
            )
        }
        if (shouldReportUsageDuration(rule)) {
            recordUsageEvent(
                activity = activity,
                durationMillis = segmentMs,
                launchIncrement = 0,
                limitHitIncrement = 0,
            )
        }
        foregroundStartedAt = NOT_RUNNING
        foregroundDayToken = -1
    }

    private fun syncGroupPerLaunchSession(
        context: Context,
        rule: HookRule,
        action: SharedGroupSessionAction,
        segmentMillis: Long = 0L,
        sharedDeparture: SharedExtensionIdentity? = null,
        sameTaskHandoffResume: Boolean = false,
    ): Boolean {
        if (!rule.groupPerLaunchEnabled || rule.groupId.isBlank()) return false
        val entering = action == SharedGroupSessionAction.ENTER
        val enterCandidate = sharedExtensionDeparture.takeIf { entering }
        val segmentId = if (entering) {
            if (!sameTaskHandoffResume) sharedExtensionDeparture = null
            ""
        } else {
            sharedGroupSessionSequence++
            "$processSessionId:$perLaunchCycleGeneration:$sharedGroupSessionSequence"
        }
        val extras = Bundle().apply {
            putString(RuleContract.KEY_GROUP_ID, rule.groupId)
            putString(RuleContract.KEY_GROUP_SESSION_ACTION, action.name)
            if (enterCandidate != null && sameTaskHandoffResume) {
                putLong(RuleContract.KEY_VERSION, rule.version)
                putLong(RuleContract.KEY_GROUP_VERSION, rule.groupVersion)
                putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, rule.protectionModeGeneration)
            }
            if (action == SharedGroupSessionAction.LEAVE && sharedDeparture != null) {
                // The manager independently requires its live, timely proof for this exact dispatch.
                putInt(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.TASK_ID, sharedDeparture.originalTaskId)
                putString(LimitBlockActivity.EXTRA_SHARED_EXTENSION_LAUNCH, sharedDeparture.handoffId)
                putString(RuleContract.KEY_INCIDENT_ID, sharedDeparture.incident)
                putString(RuleContract.KEY_PROCESS_SESSION_ID, sharedDeparture.processSession)
                putLong(RuleContract.KEY_VERSION, rule.version)
                putLong(RuleContract.KEY_GROUP_VERSION, rule.groupVersion)
                putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, rule.protectionModeGeneration)
            }
            putString(
                RuleContract.KEY_GROUP_SESSION_OWNER_ID,
                "$packageName|$processSessionId:$perLaunchCycleGeneration",
            )
            putString(RuleContract.KEY_GROUP_SESSION_ID, sharedGroupSessionId)
            putString(RuleContract.KEY_GROUP_SESSION_SEGMENT_ID, segmentId)
            putLong(RuleContract.KEY_DURATION_MS, segmentMillis.coerceAtLeast(0L))
        }
        val result = runCatching {
            context.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_SYNC_GROUP_PER_LAUNCH_SESSION,
                packageName,
                extras,
            )
        }.getOrNull()?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
        if (result == null) {
            if (enterCandidate != null && sharedExtensionDeparture === enterCandidate) sharedExtensionDeparture = null
            if (!sharedGroupSessionFailureLogged) {
                sharedGroupSessionFailureLogged = true
                diagnostic(
                    context,
                    level = "WARN",
                    event = "GROUP_SESSION_SYNC_FAILED",
                    message = "分组单次会话同步失败，当前进程暂用本地计时；action=$action group=${rule.groupId}",
                )
            }
            return false
        }
        sharedGroupSessionFailureLogged = false
        val previousSessionId = sharedGroupSessionId
        sharedGroupSessionId = result.getString(RuleContract.KEY_GROUP_SESSION_ID).orEmpty()
        deniedSharedGroupExtensionRound = sharedGroupSessionId.takeIf {
            result.getBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_DENIED)
        }.orEmpty()
        sharedGroupSessionUsedMs = result.getLong(
            RuleContract.KEY_GROUP_SESSION_USED_MS,
            sharedGroupSessionUsedMs,
        ).coerceAtLeast(0L)
        val restarted = result.getBoolean(RuleContract.KEY_GROUP_SESSION_RESTARTED, false)
        if (action == SharedGroupSessionAction.ENTER && !staleGroupResponse(result) &&
            previousSessionId.isNotBlank() && previousSessionId != sharedGroupSessionId
        ) {
            stopTimingCallbacks()
            dismissWarning(resetForCurrentLimit = true)
            perLaunchCommittedMs = 0L
            resetGrantedExtension()
            cancelSessionPlan(dismissDialog = true, resetPrompt = true)
        }
        val transferred = result.getBoolean(
            RuleContract.KEY_GROUP_SESSION_OWNER_TRANSFERRED,
            false,
        )
        val stale = result.getBoolean(RuleContract.KEY_GROUP_SESSION_STALE_REQUEST, false)
        // Keep only the already-live opening. A reply cannot install a candidate that another
        // lifecycle, rule refresh, or restriction replacement has discarded.
        if (enterCandidate != null && sharedExtensionDeparture === enterCandidate) {
            val currentRule = lastLoadedRule
            val retained = sameTaskHandoffResume && currentRule != null &&
                currentRule.groupPerLaunchEnabled && currentRule.protectionMode == ProtectionMode.XPOSED &&
                enterCandidate.survivesSameOwnerEnter(
                    resumedTask = (context as? Activity)?.taskId ?: -1,
                    currentGroup = currentRule.groupId,
                    previousRound = previousSessionId,
                    currentRound = sharedGroupSessionId,
                    currentIncident = blockingState?.token,
                    currentCycle = perLaunchCycleGeneration,
                    authority = "${currentRule.version}|${currentRule.groupVersion}|${currentRule.protectionModeGeneration}",
                    nowElapsed = SystemClock.elapsedRealtime(),
                    sameOwnerVerified = result.getBoolean(RuleContract.KEY_GROUP_SESSION_SAME_OWNER_ENTER, false) &&
                        !stale && !restarted && !transferred,
                )
            if (!retained) sharedExtensionDeparture = null
            diagnostic(context, event = "SHARED_EXTENSION_ENTER_DEPARTURE",
                message = if (retained) "retained=true" else "retained=false")
        }
        if (action == SharedGroupSessionAction.ENTER && transferred) {
            sharedGroupSessionHandoffRefreshPending = true
        }
        if (restarted || transferred || stale || previousSessionId != sharedGroupSessionId) {
            diagnostic(
                context,
                level = if (stale) "WARN" else "INFO",
                event = result.getString(RuleContract.KEY_EVENT).orEmpty()
                    .ifBlank { "GROUP_SESSION_SYNCED" },
                message = "group=${rule.groupId} session=${sharedGroupSessionId.take(48)} " +
                    "used=${sharedGroupSessionUsedMs / 1000.0}s action=$action " +
                    "restarted=$restarted transferred=$transferred stale=$stale",
            )
        }
        return !stale
    }

    private fun staleGroupResponse(result: Bundle): Boolean =
        result.getBoolean(RuleContract.KEY_GROUP_SESSION_STALE_REQUEST, false)

    private fun shouldReportUsageDuration(rule: HookRule): Boolean =
        UsageReportingPolicy.shouldReportDuration(
            usageStatsEnabled = rule.usageStatsEnabled,
            groupDailyEnabled = rule.groupDailyEnabled,
        )

    private fun reportLimitHit(
        activity: Activity,
        rule: HookRule,
        incidentId: String,
    ): Boolean =
        recordUsageEvent(
            activity = activity,
            durationMillis = 0L,
            launchIncrement = 0,
            limitHitIncrement = 1,
            incidentId = incidentId,
        )

    private fun reportScheduleLimitHit(
        activity: Activity,
        rule: HookRule,
        decision: ScheduleDecision,
    ): ScheduleHitResult {
        val blockToken = ScheduleBlockPolicy.token(
            ruleVersion = rule.version,
            groupVersion = rule.groupVersion,
            mode = rule.scheduleModeForToken(),
            nextTransitionEpochMillis = decision.nextTransition?.toInstant()?.toEpochMilli(),
        )
        val prefs = activity.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        if (!ScheduleBlockPolicy.shouldRecord(prefs.getString(KEY_SCHEDULE_BLOCK_TOKEN, null), blockToken)) {
            return ScheduleHitResult(recorded = false, statsPersisted = true)
        }
        val markerPersisted = prefs.edit()
            .putString(KEY_SCHEDULE_BLOCK_TOKEN, blockToken)
            .commit()
        val statsPersisted = reportLimitHit(activity, rule, blockToken)
        if (!markerPersisted) {
            diagnostic(
                activity,
                level = "WARN",
                event = "SCHEDULE_BLOCK_MARKER_FAILED",
                message = "时段阻止标记写入失败，后续重复打开可能重复计数；tokenPresent=${blockToken.isNotBlank()}",
            )
        }
        return ScheduleHitResult(recorded = true, statsPersisted = statsPersisted)
    }

    private fun startDailyLaunchAdmission(
        activity: Activity,
        rule: HookRule,
        requestId: String,
        onAdmitted: (Activity, HookRule) -> Unit,
    ) {
        val day = LocalDate.now()
        val opening = dailyLaunchEntryGeneration
        val request = DailyLaunchAdmission.Request(requestId, day, rule.version, rule.protectionModeGeneration, rule.rulesetGeneration)
        if (dailyLaunchCall?.request == request) return
        discardDailyLaunchCall()
        freezeForegroundForOverlay(activity, rule)
        val call = DailyLaunchAdmissionCall(activity.applicationContext.contentResolver,
            mainHandler, dailyLaunchIo, packageName, request)
        dailyLaunchCall = call
        showDailyLaunchWait(activity, rule)
        fun sameOpening(): Boolean = dailyLaunchEntryGeneration == opening &&
            currentResumedActivity() != null && !exitScheduled
        call.start(isCurrent = {
            sameOpening() && LocalDate.now() == day && !temporaryParentOverrideActive &&
                lastLoadedRule?.let { it.enabled && it.dailyLaunchLimitEnabled && !it.groupEnabled &&
                    it.preOpenGateEnabled == rule.preOpenGateEnabled && it.protectionMode == ProtectionMode.XPOSED &&
                    it.sameReplanRule(rule) } == true
        }) { decision ->
            if (dailyLaunchCall !== call) return@start
            discardDailyLaunchCall()
            if (!sameOpening()) return@start
            val host = currentResumedActivity() ?: return@start
            val latest = lastLoadedRule ?: rule
            when (decision) {
                is DailyLaunchAdmission.Decision.Admitted -> {
                    rememberDailyLaunchAdmission(latest, requestId)
                    diagnostic(host, event = "DAILY_LAUNCH_ACCEPTED", message = "duplicate=${decision.duplicate}")
                    onAdmitted(host, latest)
                }
                is DailyLaunchAdmission.Decision.Exhausted -> {
                    val blocked = latest.copy(dailyLaunchLimitReached = true, dailyLaunchUsed = decision.used)
                    forceExit(host, blocked, thresholdStatus(host, blocked), cooldownDurationMillis = 0L)
                }
                is DailyLaunchAdmission.Decision.Temporary -> endUnconfirmedDailyLaunch(host, latest, request, decision.cause)
                is DailyLaunchAdmission.Decision.Invalidated -> {
                    diagnostic(host, event = "DAILY_LAUNCH_INVALIDATED", message = "reason=${decision.reason}")
                    val refreshed = readRule(host, reloadFallback = true)
                    if (LocalDate.now() != day || !refreshed.enabled || !refreshed.dailyLaunchLimitEnabled ||
                        refreshed.groupEnabled || temporaryParentOverrideActive ||
                        !refreshed.sameReplanRule(rule) || refreshed.preOpenGateEnabled != rule.preOpenGateEnabled ||
                        refreshed.protectionMode != ProtectionMode.XPOSED) {
                        sessionPlanPromptHandled = false
                        processResumedActivity(host, true, host, false)
                    } else {
                        // An identity rejection is final for this opening; it is not a quota verdict.
                        endUnconfirmedDailyLaunch(host, refreshed, request, DailyLaunchAdmission.TemporaryCause.UNCONFIRMED)
                    }
                }
                is DailyLaunchAdmission.Decision.Retry -> error("Retry must stay in the admission call")
            }
        }
    }

    private fun showDailyLaunchWait(activity: Activity, rule: HookRule) {
        if (dailyLaunchWait?.let { it.first.get() === activity && it.second.isShowing } == true) return
        dailyLaunchWait?.second?.dismiss()
        dailyLaunchWait = runCatching {
            WeakReference(activity) to android.app.AlertDialog.Builder(activity)
                .setMessage(hookText(activity, rule, "正在确认今日启动次数…", "Confirming today's open count…"))
                .setCancelable(false).show()
        }.getOrNull()
    }

    private fun discardDailyLaunchCall() {
        dailyLaunchCall?.cancel()
        dailyLaunchCall = null
        dailyLaunchWait?.second?.dismiss()
        dailyLaunchWait = null
    }

    private fun endUnconfirmedDailyLaunch(
        activity: Activity, rule: HookRule, request: DailyLaunchAdmission.Request, cause: DailyLaunchAdmission.TemporaryCause,
    ) {
        dailyLaunchFailedOpening = dailyLaunchEntryGeneration to request
        exitScheduled = true
        val reserved = cause == DailyLaunchAdmission.TemporaryCause.RESERVATIONS_FULL
        val message = hookText(activity, rule,
            if (reserved) DailyLaunchAdmission.RESERVED_ZH else DailyLaunchAdmission.UNAVAILABLE_ZH,
            if (reserved) DailyLaunchAdmission.RESERVED_EN else DailyLaunchAdmission.UNAVAILABLE_EN)
        diagnostic(activity, "WARN", "DAILY_LAUNCH_TEMPORARY", "cause=$cause")
        runCatching { Toast.makeText(activity, message, Toast.LENGTH_LONG).show() }
        closeActivityUi(activity, eventPrefix = "DAILY_LAUNCH_TEMPORARY", removeTask = false)
        scheduleExitRecovery()
    }

    private fun rememberDailyLaunchAdmission(rule: HookRule, requestId: String?) {
        dailyLaunchAdmissionRequest = requestId
        dailyLaunchAdmission = com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.Admission(
            "$processSessionId:$dailyLaunchEntryGeneration", rule.version, rule.protectionModeGeneration, LocalDate.now())
    }

    private fun hasDailyLaunchAdmission(rule: HookRule): Boolean =
        com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.isCurrentAdmission(dailyLaunchAdmission,
            "$processSessionId:$dailyLaunchEntryGeneration", rule.version, rule.protectionModeGeneration, LocalDate.now())

    private fun dailyLaunchBlocked(rule: HookRule): Boolean =
        rule.dailyLaunchLimitReached && !hasDailyLaunchAdmission(rule) &&
            !(SystemClock.elapsedRealtime() < extensionGraceUntilElapsedMillis &&
                extensionContinuationIdentity != null && extensionContinuationIdentity == openingIdentity(rule))

    private fun launchLimitBlocksExtension(rule: HookRule): Boolean =
        !rule.groupEnabled && rule.dailyLaunchLimitEnabled &&
            (dailyLaunchBlocked(rule) || blockingState?.reason == LimitBlockReason.DAILY_LAUNCH_LIMIT ||
                blockingState?.reachedKinds?.contains(QuotaKind.APP_DAILY_LAUNCH) == true)

    private fun recordUsageEvent(
        activity: Activity,
        durationMillis: Long,
        launchIncrement: Int,
        limitHitIncrement: Int,
        eventDayToken: String = LocalDate.now().toString(),
        incidentId: String = "",
        reminderIncrement: Int = 0,
        // The allowance really was exhausted here even when no cooldown is claimed, so "hit the
        // limit" must not be inferred from the incident claim (held/deferred exits have none).
        limitHit: Boolean = false,
    ): Boolean {
        val effectiveLimitHitIncrement = if (limitHit) maxOf(limitHitIncrement, 1) else limitHitIncrement
        val context = activity.applicationContext
        statsContext = context
        loadStatsOutbox(context)
        val pending = pendingStatsByDay.getOrPut(eventDayToken) {
            com.liuml.apptimelimiter.statistics.UsageReportOutbox.Batch()
        }
        pending.durationMillis = safeAdd(
            pending.durationMillis,
            durationMillis.coerceAtLeast(0L),
        ).coerceAtMost(MAX_STATS_DURATION_PER_DAY_MS)
        pending.launches = safeAdd(pending.launches, launchIncrement.coerceAtLeast(0))
        val normalizedIncidentId = incidentId.trim().takeIf {
            it.isNotEmpty() && it.length <= MAX_STATS_INCIDENT_ID_LENGTH &&
                it.none { char -> char == '\n' || char == '\r' }
        }
        if ((effectiveLimitHitIncrement > 0 || reminderIncrement > 0) && normalizedIncidentId != null) {
            pendingLimitHitsByIncident.putIfAbsent(
                normalizedIncidentId,
                PendingLimitHitEvent(
                    dayToken = eventDayToken,
                    increment = effectiveLimitHitIncrement.coerceIn(0, MAX_STATS_COUNTER_INCREMENT),
                    reminders = reminderIncrement.coerceIn(0, 1),
                ),
            )
        } else {
            // Retain legacy aggregate events that predate incident IDs. New quota paths always
            // use the durable event queue above, so a Provider retry remains idempotent.
            pending.limitHits = safeAdd(pending.limitHits, limitHitIncrement.coerceAtLeast(0))
            pending.reminders = safeAdd(pending.reminders, reminderIncrement.coerceAtLeast(0))
        }
        usageReportOutbox.discardEmpty(eventDayToken)
        persistStatsOutbox(context)
        val persisted = flushUsageEvents(context)
        if (limitHitIncrement > 0 || reminderIncrement > 0) {
            diagnostic(
                activity,
                level = if (persisted) "INFO" else "WARN",
                event = "STATS_LIMIT_HIT_PERSISTED",
                message = "day=$eventDayToken, limitIncrement=$limitHitIncrement, reminderIncrement=$reminderIncrement, " +
                    "incident=${incidentId.take(160)}, persisted=$persisted",
            )
        }
        return persisted
    }

    private fun reportHookStatus(
        activity: Activity,
        rule: HookRule,
    ) {
        if (!com.liuml.apptimelimiter.statistics.HookHeartbeatDelivery.canReportLive(
                currentResumed = currentResumedActivity() === activity,
                exitScheduled = exitScheduled,
                degradedSnapshot = rule.isDegradedSnapshot(),
                xposedMode = rule.protectionMode == ProtectionMode.XPOSED,
            )
        ) return
        val context = activity.applicationContext
        val generation = rule.protectionModeGeneration
        val heartbeatConnection = statsProviderClient ?: existingRuleClient
            ?: directHeartbeatConnection.takeUnless { BuildConfig.MODERN_XPOSED_ENABLED }
        val generationChanged = hookHeartbeatDelivery.sendIfDue(
            SystemClock.elapsedRealtime(), generation, heartbeatConnection,
        ) {
            val result = runCatching {
                callStatsProvider(
                    context,
                    Bundle().apply {
                        putInt(RuleContract.KEY_USAGE_BATCH_PROTOCOL, 1)
                        putInt(RuleContract.KEY_HOOK_VERSION_CODE, BuildConfig.VERSION_CODE)
                        putLong(RuleContract.KEY_HOOK_MODE_GENERATION, generation)
                    },
                    method = RuleContract.METHOD_REPORT_HOOK_STATUS,
                )
            }
            val reply = result.getOrNull()
            val receipt = com.liuml.apptimelimiter.statistics.HookHeartbeatDelivery.receipt(
                reply?.getBoolean(RuleContract.KEY_OK, false) == true,
                reply?.getInt(RuleContract.KEY_HOOK_STATUS_ACK_PROTOCOL),
                reply?.takeIf { it.containsKey(RuleContract.KEY_HOOK_MODE_GENERATION) }
                    ?.getLong(RuleContract.KEY_HOOK_MODE_GENERATION),
                generation,
            )
            when (receipt) {
                com.liuml.apptimelimiter.statistics.HookHeartbeatDelivery.Receipt.VERIFIED -> Unit
                com.liuml.apptimelimiter.statistics.HookHeartbeatDelivery.Receipt.UNVERIFIED ->
                    logger.log("AppTimeLimiter: HOOK_STATUS_ACK_UNVERIFIED package=$packageName generation=$generation")
                com.liuml.apptimelimiter.statistics.HookHeartbeatDelivery.Receipt.REJECTED ->
                    logger.log(
                        "AppTimeLimiter: HOOK_STATUS_REPORT_FAILED package=$packageName generation=$generation " +
                            "error=${result.exceptionOrNull()?.let { "${it.javaClass.simpleName}:${it.message?.take(120)}" }
                                ?: reply?.getString(RuleContract.KEY_MESSAGE) ?: "provider_rejected"}",
                    )
            }
            receipt
        }
        if (generationChanged == true) {
            diagnostic(
                context,
                event = "HOOK_MODE_ACKNOWLEDGED",
                message = "mode=${rule.protectionMode}, modeGeneration=$generation",
            )
        }
    }

    private fun loadStatsOutbox(context: Context) {
        if (statsOutboxLoaded) return
        val ownPrefs = context.getSharedPreferences(statsProcessOutboxName, Context.MODE_PRIVATE)
        if (ownPrefs.contains(OUTBOX_STREAM)) {
            statsOutboxUnreadable = runCatching { restoreUsageReportStream(ownPrefs) }.isFailure
            if (statsOutboxUnreadable) {
                statsOutboxLoaded = true
                diagnostic(context, level = "WARN", event = "STATS_REPORT_FAILED", message = "reason=outbox_unreadable")
                return
            }
        }
        // A legacy shared snapshot has no process ownership; only the main process imports it.
        // Once this process saves its stream, its own outbox is the only read source.
        val prefs = if (!ownPrefs.contains(OUTBOX_STREAM) && processName == packageName) {
            context.getSharedPreferences(STATS_OUTBOX_PREFS, Context.MODE_PRIVATE)
        } else ownPrefs
        prefs.getStringSet(OUTBOX_DAYS, emptySet()).orEmpty()
            .asSequence()
            .filter { runCatching { LocalDate.parse(it) }.isSuccess }
            .sorted()
            .forEach { day ->
                pendingStatsByDay[day] = com.liuml.apptimelimiter.statistics.UsageReportOutbox.Batch(
                    durationMillis = prefs.getLong(
                        "$OUTBOX_DURATION_MS.$day",
                        0L,
                    ).coerceIn(0L, MAX_STATS_DURATION_PER_DAY_MS),
                    launches = prefs.getInt("$OUTBOX_LAUNCHES.$day", 0).coerceAtLeast(0),
                    limitHits = prefs.getInt("$OUTBOX_LIMIT_HITS.$day", 0).coerceAtLeast(0),
                    reminders = prefs.getInt("$OUTBOX_REMINDERS.$day", 0).coerceAtLeast(0),
                )
            }

        prefs.getStringSet(OUTBOX_LIMIT_INCIDENTS, emptySet()).orEmpty()
            .asSequence()
            .filter {
                it.length in 1..MAX_STATS_INCIDENT_ID_LENGTH &&
                    it.none { char -> char == '\n' || char == '\r' }
            }
            .sorted()
            .forEach { incidentId ->
                val day = prefs.getString("$OUTBOX_LIMIT_DAY.$incidentId", null)
                    ?.takeIf { runCatching { LocalDate.parse(it) }.isSuccess }
                    ?: return@forEach
                pendingLimitHitsByIncident[incidentId] = PendingLimitHitEvent(
                    dayToken = day,
                    increment = prefs.getInt("$OUTBOX_LIMIT_INCREMENT.$incidentId", 1)
                        .coerceIn(0, MAX_STATS_COUNTER_INCREMENT),
                    reminders = prefs.getInt("$OUTBOX_EVENT_REMINDERS.$incidentId", 0).coerceIn(0, 1),
                )
            }

        // v0.9.1 之前只有一个无日期分桶。无法恢复原始日期时按迁移当天处理，
        // 后续记录均使用带日期的新格式，不再发生跨零点混记。
        if (pendingStatsByDay.isEmpty() && prefs.getBoolean(OUTBOX_PENDING, false)) {
            pendingStatsByDay[LocalDate.now().toString()] = com.liuml.apptimelimiter.statistics.UsageReportOutbox.Batch(
                durationMillis = prefs.getLong(OUTBOX_DURATION_MS, 0L)
                    .coerceIn(0L, MAX_STATS_DURATION_PER_DAY_MS),
                launches = prefs.getInt(OUTBOX_LAUNCHES, 0).coerceAtLeast(0),
                limitHits = prefs.getInt(OUTBOX_LIMIT_HITS, 0).coerceAtLeast(0),
                reminders = prefs.getInt(OUTBOX_REMINDERS, 0).coerceAtLeast(0),
            )
        }
        statsOutboxLoaded = true
    }

    private fun restoreUsageReportStream(prefs: android.content.SharedPreferences) {
        val stream = requireNotNull(prefs.getString(OUTBOX_STREAM, null))
        val sequences = prefs.getStringSet(OUTBOX_SEQUENCE_DAYS, emptySet()).orEmpty().associateWith { day ->
            LocalDate.parse(day)
            prefs.getLong("$OUTBOX_SEQUENCE.$day", 0L)
        }
        val deliveries = prefs.getStringSet(OUTBOX_DELIVERY_DAYS, emptySet()).orEmpty().map { day ->
            LocalDate.parse(day)
            val sequence = prefs.getLong("$OUTBOX_DELIVERY_SEQUENCE.$day", -1L)
            val duration = prefs.getLong("$OUTBOX_DURATION_MS.delivery.$day", -1L)
            val launches = prefs.getInt("$OUTBOX_LAUNCHES.delivery.$day", -1)
            val hits = prefs.getInt("$OUTBOX_LIMIT_HITS.delivery.$day", -1)
            val reminders = prefs.getInt("$OUTBOX_REMINDERS.delivery.$day", -1)
            require(sequence > 0L && duration in 0L..MAX_STATS_DURATION_PER_DAY_MS &&
                launches >= 0 && hits >= 0 && reminders >= 0)
            require(duration > 0L || launches > 0 || hits > 0 || reminders > 0)
            com.liuml.apptimelimiter.statistics.UsageReportOutbox.Delivery(
                day, sequence, duration, launches, hits, reminders,
            )
        }
        usageReportOutbox.restore(stream, sequences, deliveries)
    }

    private fun persistStatsOutbox(context: Context): Boolean {
        if (statsOutboxUnreadable) return false
        val editor = context.getSharedPreferences(statsProcessOutboxName, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putString(OUTBOX_STREAM, usageReportOutbox.stream)
            .putStringSet(OUTBOX_SEQUENCE_DAYS, usageReportOutbox.savedSequences.keys.toSet())
            .putStringSet(OUTBOX_DELIVERY_DAYS, usageReportOutbox.savedDeliveries.keys.toSet())
            .putStringSet(OUTBOX_DAYS, pendingStatsByDay.keys.toSet())
            .putStringSet(OUTBOX_LIMIT_INCIDENTS, pendingLimitHitsByIncident.keys.toSet())
        usageReportOutbox.savedSequences.forEach { (day, sequence) ->
            editor.putLong("$OUTBOX_SEQUENCE.$day", sequence)
        }
        usageReportOutbox.savedDeliveries.forEach { (day, delivery) ->
            editor.putLong("$OUTBOX_DELIVERY_SEQUENCE.$day", delivery.sequence)
                .putLong("$OUTBOX_DURATION_MS.delivery.$day", delivery.durationMillis)
                .putInt("$OUTBOX_LAUNCHES.delivery.$day", delivery.launches)
                .putInt("$OUTBOX_LIMIT_HITS.delivery.$day", delivery.limitHits)
                .putInt("$OUTBOX_REMINDERS.delivery.$day", delivery.reminders)
        }
        pendingStatsByDay.forEach { (day, batch) ->
            editor
                .putLong("$OUTBOX_DURATION_MS.$day", batch.durationMillis)
                .putInt("$OUTBOX_LAUNCHES.$day", batch.launches)
                .putInt("$OUTBOX_LIMIT_HITS.$day", batch.limitHits)
                .putInt("$OUTBOX_REMINDERS.$day", batch.reminders)
        }
        pendingLimitHitsByIncident.forEach { (incidentId, event) ->
            editor
                .putString("$OUTBOX_LIMIT_DAY.$incidentId", event.dayToken)
                .putInt("$OUTBOX_LIMIT_INCREMENT.$incidentId", event.increment)
                .putInt("$OUTBOX_EVENT_REMINDERS.$incidentId", event.reminders)
        }
        return runCatching { editor.commit() }.getOrDefault(false)
    }

    // Group rule and cooldown calls can reach the Provider without a cached warning client.
    // Acquire a statistics-only client off the UI thread, then resume the persisted outbox.
    private fun connectStatsProvider(context: Context) {
        if (statsProviderConnecting) return
        statsProviderConnecting = true
        providerBootstrapIo.execute {
            val acquired = runCatching {
                context.contentResolver.acquireUnstableContentProviderClient(RuleContract.CONTENT_URI)
            }
            mainHandler.post {
                statsProviderConnecting = false
                val client = acquired.getOrNull()
                if (client == null && existingRuleClient == null) {
                    scheduleStatsRetry(context, "provider_connect", acquired.exceptionOrNull(), "no_client")
                    return@post
                }
                if (existingRuleClient == null) statsProviderClient = client
                else client?.let { runCatching { it.close() } }
                flushUsageEvents(context)
                // The first foreground check may have run before either connection existed.
                // If the general client won the race, send on it after closing our redundant client.
                val activity = currentResumedActivity()
                val liveRule = lastLoadedRule
                if (activity != null && liveRule != null) reportHookStatus(activity, liveRule)
            }
        }
    }

    private fun callStatsProvider(
        context: Context, extras: Bundle, method: String = RuleContract.METHOD_RECORD_USAGE,
    ): Bundle? {
        val client = statsProviderClient ?: return automaticRuleCall(context, method, extras)
        return try {
            client.call(method, packageName, extras)
        } catch (failure: android.os.RemoteException) {
            statsProviderClient = null
            runCatching { client.close() }
            throw failure
        }
    }

    private fun flushUsageEvents(context: Context): Boolean {
        if (statsOutboxUnreadable) return false
        if (pendingLimitHitsByIncident.isEmpty() && !usageReportOutbox.hasWork()) return true
        if (BuildConfig.MODERN_XPOSED_ENABLED && statsProviderClient == null && existingRuleClient == null) {
            if (hasPendingUsageIncrements()) connectStatsProvider(context)
            return false
        }
        val now = SystemClock.elapsedRealtime()
        statsRetryCount = 0
        usageDeliveryPump.drain(
            now, pendingLimitHitsByIncident.keys.toList(), usageReportOutbox, LocalDate.now().toString(),
            attemptSparse = sparse@{ incidentId ->
                val event = pendingLimitHitsByIncident[incidentId] ?: return@sparse true
                val result = runCatching {
                    callStatsProvider(
                        context,
                        Bundle().apply {
                            putString(RuleContract.KEY_DAY_TOKEN, event.dayToken)
                            putInt(RuleContract.KEY_LIMIT_HIT_INCREMENT, event.increment)
                            putInt(RuleContract.KEY_REMINDER_INCREMENT, event.reminders)
                            putString(RuleContract.KEY_USAGE_EVENT_ID,
                                com.liuml.apptimelimiter.statistics.StatisticsEventIdentity.transport("limit:$incidentId"))
                        },
                    )
                }
                val persisted = result.getOrNull()?.getBoolean(RuleContract.KEY_OK, false) == true
                if (!persisted) {
                    logStatsFailure(context, "limit:$incidentId", result.exceptionOrNull(),
                        result.getOrNull()?.getString(RuleContract.KEY_MESSAGE) ?: "no_ack")
                    return@sparse false
                }
                pendingLimitHitsByIncident.remove(incidentId)
                persistStatsOutbox(context)
                if (event.increment > 0) {
                    diagnostic(context, event = "STATS_LIMIT_HIT_ACKNOWLEDGED",
                        message = "day=${event.dayToken}, limitIncrement=${event.increment}, incident=${incidentId.take(160)}")
                }
                true
            },
            attemptOrdinary = { day -> flushOrdinaryUsageDay(context, day) },
        )
        mainHandler.removeCallbacks(statsRetry)
        usageDeliveryPump.nextDelay(now, pendingLimitHitsByIncident.keys, usageReportOutbox.pendingDays())
            ?.let { mainHandler.postDelayed(statsRetry, it) }
        return !hasPendingUsageIncrements()
    }

    private fun flushOrdinaryUsageDay(context: Context, day: String): Boolean {
        val batch = usageReportOutbox.prepare(day) { persistStatsOutbox(context) } ?: run {
            logStatsFailure(context, "usage:$day", null, "persist_failed")
            return false
        }
        val extras = Bundle().apply {
            putString(RuleContract.KEY_DAY_TOKEN, day)
            putLong(RuleContract.KEY_DURATION_MS, batch.durationMillis)
            putInt(RuleContract.KEY_LAUNCH_INCREMENT, batch.launches)
            putInt(RuleContract.KEY_LIMIT_HIT_INCREMENT, batch.limitHits)
            putInt(RuleContract.KEY_REMINDER_INCREMENT, batch.reminders)
            putInt(RuleContract.KEY_USAGE_BATCH_PROTOCOL, 1)
            putString(RuleContract.KEY_USAGE_BATCH_STREAM, usageReportOutbox.stream)
            putLong(RuleContract.KEY_USAGE_BATCH_SEQUENCE, batch.sequence)
        }
        val result = runCatching { callStatsProvider(context, extras, RuleContract.METHOD_RECORD_USAGE_BATCH) }
        val reply = result.getOrNull()
        val currentReceipt = reply != null && reply.getInt(RuleContract.KEY_USAGE_BATCH_PROTOCOL) == 1 &&
            reply.getString(RuleContract.KEY_DAY_TOKEN) == day &&
            reply.getString(RuleContract.KEY_USAGE_BATCH_STREAM) == usageReportOutbox.stream &&
            reply.getLong(RuleContract.KEY_USAGE_BATCH_SEQUENCE) == batch.sequence
        val status = reply?.getString(RuleContract.KEY_USAGE_BATCH_STATUS)
        if (reply == null || !currentReceipt || !reply.getBoolean(RuleContract.KEY_OK, false) ||
            status !in setOf("APPLIED", "DUPLICATE", "EXPIRED")
        ) {
            logStatsFailure(context, "usage:$day", result.exceptionOrNull(),
                reply?.getString(RuleContract.KEY_MESSAGE)
                    ?: if (reply != null && !currentReceipt) "usage_protocol_unavailable" else status ?: "no_ack")
            return false
        }
        usageReportOutbox.acknowledge(batch, reply.getLong(RuleContract.KEY_USAGE_BATCH_RETENTION_FLOOR, Long.MIN_VALUE))
        persistStatsOutbox(context)
        if (status == "EXPIRED") {
            diagnostic(context, level = "WARN", event = "STATS_REPORT_EXPIRED",
                message = "day=$day, reason=retention_floor")
        } else if (!statsSuccessLogged) {
            statsSuccessLogged = true
            logger.log("AppTimeLimiter: STATS_REPORT_OK package=$packageName")
            diagnostic(context, event = "STATS_REPORT_OK", message = "使用统计已成功写入；管理应用无需后台常驻")
        }
        return true
    }

    private fun hasPendingUsageIncrements(): Boolean =
        pendingLimitHitsByIncident.isNotEmpty() || usageReportOutbox.hasWork()

    private fun logStatsFailure(context: Context, identity: String, error: Throwable?, detail: String) {
        if (!statsFailureLogged) {
            statsFailureLogged = true
            logger.log(
                "AppTimeLimiter: STATS_REPORT_FAILED package=$packageName item=$identity error=${error?.javaClass?.simpleName ?: detail}",
            )
            error?.let { logger.log("AppTimeLimiter: STATS_REPORT_EXCEPTION package=$packageName", it) }
            diagnostic(
                context,
                level = "WARN",
                event = "STATS_REPORT_FAILED",
                message = "使用统计写入失败，将自动重试；项目=$identity；原因=${error?.javaClass?.simpleName ?: detail}",
            )
        }
    }

    private fun scheduleStatsRetry(context: Context, identity: String, error: Throwable?, detail: String) {
        logStatsFailure(context, identity, error, detail)
        mainHandler.removeCallbacks(statsRetry)
        if (statsRetryCount < MAX_STATS_RETRIES) {
            val delayMs = STATS_RETRY_DELAYS_MS[statsRetryCount]
            statsRetryCount++
            mainHandler.postDelayed(statsRetry, delayMs)
        }
    }

    private fun safeAdd(current: Long, increment: Long): Long =
        if (increment > Long.MAX_VALUE - current) Long.MAX_VALUE else current + increment

    private fun safeAdd(current: Int, increment: Int): Int =
        if (increment > Int.MAX_VALUE - current) Int.MAX_VALUE else current + increment

    private fun guardXposedUiMode(
        activity: Activity,
        rule: HookRule,
        stage: String,
    ): Boolean {
        if (rule.protectionMode == ProtectionMode.XPOSED) return true
        cancelSessionPlan(dismissDialog = true, resetPrompt = true)
        if (blockingState != null) {
            removeBlockingOverlay(activity, "保护模式已切换")
        }
        dismissWarning(resetForCurrentLimit = true)
        dismissScheduleWarning()
        stopTiming()
        if (lastUiCancelledModeGeneration != rule.protectionModeGeneration) {
            lastUiCancelledModeGeneration = rule.protectionModeGeneration
            diagnostic(
                activity,
                event = "HOOK_UI_CANCELLED_BY_MODE",
                message = "stage=$stage mode=${rule.protectionMode} generation=${rule.protectionModeGeneration}",
            )
        }
        return false
    }

    private fun stopTiming() {
        mainHandler.removeCallbacks(pomodoroDeadline)
        foregroundStartedAt = NOT_RUNNING
        foregroundDayToken = -1
        processBackgroundedAtElapsedMillis = NOT_RUNNING
        activeActivity.clear()
        mainHandler.removeCallbacks(deadline)
        mainHandler.removeCallbacks(warningDeadline)
        mainHandler.removeCallbacks(scheduleDeadline)
        mainHandler.removeCallbacks(scheduleWarningDeadline)
        mainHandler.removeCallbacks(midnightDeadline)
        mainHandler.removeCallbacks(groupUsageSync)
        mainHandler.removeCallbacks(usageMilestoneDeadline)
        groupSegmentIdentity = ""
        groupSegmentBaselineDay = ""
        groupSegmentBaselineUsedMs = 0L
        dismissWarning(resetForCurrentLimit = true)
        dismissScheduleWarning()
    }

    /** Display only after the shared round has a persisted owner. A lost response leaves it consumed. */
    private fun reserveGroupExtensionEntry(activity: Activity, rule: HookRule, round: String, deadline: Long,
        onResult: (Long?) -> Boolean,
    ) {
        if (groupEntryAttempt?.round == round || endedExtensionRound == round) return
        val attempt = GroupEntryAttempt(round)
        groupEntryAttempt = attempt
        val app = activity.applicationContext
        val day = LocalDate.now().toString()
        val boot = CooldownClock.bootCount(app)
        val identity = "${rule.version}|${rule.groupVersion}|${rule.protectionModeGeneration}"
        val group = rule.groupId
        val startedAt = SystemClock.elapsedRealtime()
        val responseDeadline = if (deadline == 0L) startedAt + 3_000L else deadline
        lateinit var timeout: Runnable
        fun finish(reply: Bundle?) {
            if (groupEntryAttempt !== attempt) return
            groupEntryAttempt = null
            mainHandler.removeCallbacks(timeout)
            val latest = lastLoadedRule ?: return
            if (extensionRound(latest) != round || latest.groupId != group ||
                latest.version != rule.version || latest.groupVersion != rule.groupVersion ||
                latest.protectionModeGeneration != rule.protectionModeGeneration ||
                day != LocalDate.now().toString()
            ) return
            val now = SystemClock.elapsedRealtime()
            val grantedDeadline = reply?.takeIf {
                now < responseDeadline && it.getBoolean(RuleContract.KEY_OK) &&
                    it.getString(RuleContract.KEY_EXTENSION_PHASE) == "ENTRY" &&
                    endedExtensionRound != round && !extensionRoundForfeited(app, round)
            }?.getLong(RuleContract.KEY_EXTENSION_DEADLINE)?.takeIf {
                it > now && (deadline == 0L || it == deadline)
            }
            val shown = onResult(grantedDeadline)
            if (!shown) endedExtensionRound = round
            val reason = reply?.getString(RuleContract.KEY_MESSAGE)?.takeIf { it.isNotBlank() }
                ?: if (now >= responseDeadline) "timeout" else if (shown) "authorized" else "closed"
            logger.log("AppTimeLimiter: GROUP_EXTENSION_ENTRY package=$packageName allowed=$shown " +
                "remainingMs=${if (shown) grantedDeadline?.minus(now) ?: 0L else 0L} reason=$reason")
        }
        timeout = Runnable { finish(null) }
        mainHandler.postDelayed(timeout, (responseDeadline - startedAt).coerceAtLeast(0L))
        localExtensionIo.execute {
            val reply = runCatching {
                val resolver = app.contentResolver
                val capability = resolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_REGISTER_CONTROL_RESUME,
                    packageName, Bundle().apply { putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId) })
                    ?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty()
                if (capability.isEmpty() || SystemClock.elapsedRealtime() >= responseDeadline) null
                else resolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY,
                    packageName, Bundle().apply {
                        putString(RuleContract.KEY_EXTENSION_ACTION, "reserve_local")
                        putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                        putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                        putString(RuleContract.KEY_INCIDENT_ID, "group-launch|$group|$round")
                        putString(RuleContract.KEY_DAY_TOKEN, day)
                        putString(RuleContract.KEY_EXTENSION_AUTHORITY_IDENTITY, identity)
                        putInt(RuleContract.KEY_EXTENSION_BOOT, boot)
                        putLong(RuleContract.KEY_EXTENSION_DEADLINE, deadline)
                        putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, capability)
                    })
            }.getOrNull()
            mainHandler.post { finish(reply) }
        }
    }

    private fun quotaWarningMayExtend(activity: Activity, rule: HookRule, status: ThresholdStatus): Boolean {
        val round = extensionRound(rule)
        val snapshot = status.snapshot
        val single = if (rule.groupEnabled) snapshot.groupPerLaunchRemainingMillis else snapshot.appPerLaunchRemainingMillis
        val daily = if (rule.groupEnabled) snapshot.groupDailyRemainingMillis else snapshot.appDailyRemainingMillis
        return BuildConfig.MODERN_XPOSED_ENABLED && rule.enabled && !rule.isDegradedSnapshot() &&
            !rule.systemUsagePending && !rule.pomodoroBlocked && single != null &&
            single in 1..WARNING_LEAD_MS && (daily == null || daily > single) &&
            !status.reached && grantedExtensionMs == 0L && !parentAuthPending &&
            !temporaryParentOverrideActive && sessionPlanRemainingMillis() == NOT_RUNNING &&
            round.isNotBlank() && !extensionRoundForfeited(activity, round) &&
            rule.extensionRemainingCount in 1..rule.extensionDailyLimit &&
            restrictionExtensionAction(activity, rule, true, emptySet()).enabled &&
            rule.extensionMillis >= 60_000L
    }

    private fun finishWarningExtension(activity: Activity, rule: HookRule, leave: Boolean) {
        forfeitExtensionOnQuotaExit(activity, rule)
        removeBlockingOverlay(activity, "warning_extension_closed")
        if (leave) {
            leaveTargetByUser(activity, "warning_extension_closed")
        } else if (resumedActivities.contains(activity)) {
            processResumedActivity(activity, true, activity, false)
        }
    }

    private fun openQuotaWarningExtension(
        activity: Activity, expected: HookRule, round: String, deadline: Long, openedAt: Long,
    ) {
        if (currentResumedActivity() !== activity || exitScheduled || blockingState != null) return
        val latest = readRule(activity, true)
        if (!guardXposedUiMode(activity, latest, "quota_warning_extension") || !latest.sameReplanRule(expected) ||
            extensionRound(latest) != round
        ) return
        val quota = thresholdStatus(activity, latest)
        val now = SystemClock.elapsedRealtime()
        val cutoff = minOf(deadline, safeAdd(now, quota.remainingMillis))
        if (now >= cutoff || !quotaWarningMayExtend(activity, latest, quota)) {
            checkDeadline()
            return
        }
        val choice = com.liuml.apptimelimiter.ui.LocalExtensionChoice(
            (latest.extensionMillis / 60_000L).toInt().coerceIn(1, 30),
        ) { true }
        choice.state = com.liuml.apptimelimiter.core.ExtensionOpportunity(
            phase = com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase.CHOOSING,
            untimedChoice = true,
            choosingSince = openedAt,
        )
        localExtensionRound = round
        localExtensionChoice = choice
        freezeForegroundForOverlay(activity, latest)
        val state = BlockingState(
            LimitBlockReason.QUOTA, "warning-extension:$round", latest.version, latest.groupVersion,
            reachedKinds = setOf(if (latest.groupEnabled) QuotaKind.GROUP_PER_LAUNCH else QuotaKind.APP_PER_LAUNCH),
            roundAtBlock = round, warningExtension = WarningExtension(now, cutoff),
        )
        diagnostic(activity, event = "QUOTA_WARNING_EXTENSION_OPENED",
            message = "round=$round; openedAt=$now; quotaDeadline=$cutoff")
        if (!showWindowRestriction(activity, state, latest)) finishWarningExtension(activity, latest, leave = false)
    }

    private fun showExitWarning() = showLimitTip()

    private fun showLimitTip() {
        val activity = currentResumedActivity() ?: return
        val rule = readRule(activity, reloadFallback = true)
        if (!rule.enabled || !rule.exitWarningEnabled || !foregroundAdmitted ||
            foregroundStartedAt == NOT_RUNNING || !activity.hasWindowFocus() ||
            activity.getSystemService(PowerManager::class.java)?.isInteractive == false ||
            exitScheduled || blockingState != null || unifiedGate?.active == true ||
            sessionPlanDialog?.isShowing == true || parentAuthPending || parentOverrideAwaitingTargetResume ||
            temporaryParentOverrideActive || rule.pomodoroBlocked ||
            (warningBanner != null && warningBanner?.kind != WarningBannerKind.USAGE_MILESTONE) ||
            !guardXposedUiMode(activity, rule, "limit_tip")
        ) return
        val schedule = evaluateSchedule(rule)
        if (!schedule.allowed) return
        val snapshot = thresholdStatus(activity, rule).snapshot.copy(
            planRemainingMillis = sessionPlanRemainingMillis().takeIf { it != NOT_RUNNING },
        )
        val policy = com.liuml.apptimelimiter.core.LimitTipPolicy
        val boundary = policy.earliest(snapshot, schedule.millisUntilTransition(ZonedDateTime.now())) ?: return
        if (boundary.remainingMillis !in policy.MIN_REMAINING_MILLIS..policy.LEAD_MILLIS) return
        val day = LocalDate.now()
        if (limitTipsDay != day) {
            limitTipsDay = day
            shownLimitTips.clear()
        }
        val identity = when (boundary.reason) {
            com.liuml.apptimelimiter.core.RestrictionReason.SCHEDULE -> schedule.nextTransition
            com.liuml.apptimelimiter.core.RestrictionReason.SESSION_PLAN -> limitTipPlanGeneration
            com.liuml.apptimelimiter.core.RestrictionReason.APP_PER_LAUNCH,
            com.liuml.apptimelimiter.core.RestrictionReason.GROUP_PER_LAUNCH ->
                "${extensionRound(rule)}:$grantedExtensionMs"
            else -> day
        }
        val key = "${rule.version}:${rule.groupVersion}:${boundary.reason}:$identity"
        if (key in shownLimitTips) return
        dismissBanner(WarningBannerKind.USAGE_MILESTONE)
        val banner = runCatching {
            TopWarningBanner.attach(
                activity, WarningBannerKind.LIMIT_TIP, boundary.text(isEnglish(activity, rule)), "", 1L, 1L,
                themeMode = rule.themeMode, themeColor = rule.themeColor,
            )
        }.getOrNull() ?: return
        warningBanner = banner
        awaitBannerVisibility(activity, banner, WarningBannerKind.LIMIT_TIP, "LIMIT_TIP_NOT_VISIBLE", onVisible = {
            if (currentResumedActivity() !== activity || !activity.hasWindowFocus() || exitScheduled ||
                blockingState != null || LocalDate.now() != day) {
                dismissBanner(WarningBannerKind.LIMIT_TIP)
                return@awaitBannerVisibility
            }
            if (shownLimitTips.size >= 128) shownLimitTips.remove(shownLimitTips.first())
            shownLimitTips.add(key)
            vibrateExitWarning(activity, rule)
            diagnostic(activity, event = "LIMIT_TIP_SHOWN",
                message = "reason=${boundary.reason}; remainingMs=${boundary.remainingMillis}")
            mainHandler.postDelayed({
                if (warningBanner === banner) dismissBanner(WarningBannerKind.LIMIT_TIP)
            }, policy.DISPLAY_MILLIS)
        })
    }

    private fun showScheduleWarning() = showLimitTip()

    private fun startScheduleWarningCountdown(activity: Activity, rule: HookRule) {
        val countdown = object : Runnable {
            override fun run() {
                val banner = warningBanner
                    ?.takeIf {
                        it.kind == WarningBannerKind.SCHEDULE &&
                            (it.isVisibilityPending() || it.isActuallyVisible())
                    }
                    ?: return
                if (exitScheduled) return
                val decision = evaluateSchedule(rule)
                if (!decision.allowed) {
                    checkScheduleBoundary()
                    return
                }
                val remainingMs = decision.millisUntilTransition(ZonedDateTime.now()) ?: return
                banner.update(
                    title = hookText(
                        activity,
                        rule,
                        "即将进入不可用时段",
                        "Unavailable time approaching",
                    ),
                    message = scheduleWarningMessage(activity, rule, remainingMs),
                    remainingMillis = remainingMs,
                )
                if (remainingMs > 0L) mainHandler.postDelayed(this, COUNTDOWN_REFRESH_MS)
            }
        }
        warningCountdown?.let(mainHandler::removeCallbacks)
        warningCountdown = countdown
        mainHandler.post(countdown)
    }

    private fun scheduleWarningMessage(
        context: Context,
        rule: HookRule,
        remainingMs: Long,
    ): String {
        val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
        return hookText(
            context,
            rule,
            "$seconds 秒后退出 · 可立即退出，时段限制不可延时",
            "Exit in $seconds sec · exit now; schedule limits cannot be extended",
        )
    }

    private fun startWarningCountdown(activity: Activity, rule: HookRule) {
        val countdown = object : Runnable {
            override fun run() {
                val banner = warningBanner
                    ?.takeIf {
                        it.kind == WarningBannerKind.TIME_LIMIT &&
                            (it.isVisibilityPending() || it.isActuallyVisible())
                    }
                    ?: return
                if (exitScheduled) return
                val status = thresholdStatus(activity, rule)
                val remainingMs = status.remainingMillis
                if (status.reached) {
                    forceExit(activity, rule, status)
                    return
                }
                val planRemainingMs = sessionPlanRemainingMillis()
                if (
                    planRemainingMs != NOT_RUNNING &&
                    SessionPlanPolicy.isEarliest(planRemainingMs, remainingMs)
                ) {
                    dismissWarning(resetForCurrentLimit = false)
                    showSessionPlanWarning()
                    return
                }
                banner.update(
                    title = hookText(
                        activity,
                        rule,
                        "${status.nextThresholdLabel}即将到期",
                        "${status.nextThresholdLabel} ending soon",
                    ),
                    message = exitWarningMessage(
                        activity,
                        rule,
                        remainingMs,
                        rule.extensionMillis,
                    ),
                    remainingMillis = remainingMs,
                )
                if (remainingMs > 0L) mainHandler.postDelayed(this, COUNTDOWN_REFRESH_MS)
            }
        }
        warningCountdown?.let(mainHandler::removeCallbacks)
        warningCountdown = countdown
        mainHandler.post(countdown)
    }

    private fun grantExtension(activity: Activity, rule: HookRule): ExtensionActionResult {
        val requestGeneration = ++extensionActionGeneration
        val embeddedRequest = windowRestrictionPanel
        val embeddedIncident = blockingState?.token
        // The re-check has to run before the slot is spent. Consuming first and refusing afterwards
        // silently burned one daily extension whenever the schedule closed or the bucket rolled over
        // while the provider was answering; a refusal here costs the user nothing.
        val claimedDayToken = LocalDate.now().let { date -> date.year * 1000 + date.dayOfYear }
        val preClaim = com.liuml.apptimelimiter.core.ExtensionClaimPolicy.claim(
            extensionClaimInput(activity, rule, claimedDayToken),
        )
        if (preClaim is com.liuml.apptimelimiter.core.ExtensionClaimResult.Denied) {
            diagnostic(
                activity,
                level = "WARN",
                event = "EXTENSION_CLAIM_RECHECK_DENIED",
                message = "stage=pre; reason=${preClaim.reason.name}",
            )
            extensionActionInFlight = false
            if (preClaim.reason == com.liuml.apptimelimiter.core.ExtensionDenialReason.ALREADY_GRANTED) {
                // A running window already answers this tap: nothing was spent, so nothing may be
                // un-done either. Re-arming the deadline here would re-open the exit path.
                cancelPendingSessionPlanPrompt()
                return ExtensionActionResult.REJECTED
            }
            restoreRejectedExtension(
                activity,
                rule,
                requestGeneration,
                ExtensionClaimResult(
                    accepted = false,
                    requiresAd = false,
                    quotaExhausted = false,
                    providerUnavailable = false,
                    denialCode = preClaim.reason.name.lowercase(Locale.ROOT),
                ),
            )
            return ExtensionActionResult.REJECTED
        }
        // A click is an in-flight state transition. Invalidate the old deadline first so it
        // cannot win while the provider is atomically claiming the daily allowance.
        mainHandler.removeCallbacks(deadline)
        mainHandler.removeCallbacks(warningDeadline)
        warningCountdown?.let(mainHandler::removeCallbacks)
        warningCountdown = null
        val claim = consumeExtensionQuota(activity, rule, getOrCreateExtensionRequestId(activity, rule, requestGeneration))
        if (!claim.accepted) {
            if (claim.providerUnavailable) {
                scheduleExtensionProviderRetry(
                    activity, rule, requestGeneration, embeddedRequest, embeddedIncident, claimedDayToken, attempt = 1,
                )
                Toast.makeText(
                    activity,
                    hookText(
                        activity,
                        rule,
                        "正在确认延时请求，请稍候",
                        "Checking your extension request. Please wait.",
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
                return ExtensionActionResult.RECOVERING_PROVIDER
            }
            restoreRejectedExtension(activity, rule, requestGeneration, claim)
            return ExtensionActionResult.REJECTED
        }
        // The provider answers seconds after the tap. Re-check again for a world that changed during
        // the round trip; this one cannot refund, so it is a defence on top of the pre-check.
        val recheck = com.liuml.apptimelimiter.core.ExtensionClaimPolicy.claim(
            extensionClaimInput(activity, rule, claimedDayToken),
        )
        if (recheck is com.liuml.apptimelimiter.core.ExtensionClaimResult.Denied) {
            diagnostic(
                activity,
                level = "WARN",
                event = "EXTENSION_CLAIM_RECHECK_DENIED",
                message = "stage=post; reason=${recheck.reason.name}",
            )
            if (recheck.reason != com.liuml.apptimelimiter.core.ExtensionDenialReason.ALREADY_GRANTED) {
                restoreRejectedExtension(activity, rule, requestGeneration, claim)
            }
            return ExtensionActionResult.REJECTED
        }
        applyGrantedExtension(activity, rule, requestGeneration, claim)
        return ExtensionActionResult.GRANTED
    }

    /**
     * A-03: every rejection arm must be reachable from the hook, so the input carries the state the
     * user actually had when the tap happened (day bucket, running window, remaining allowance).
     */
    private fun extensionClaimInput(
        activity: Activity,
        rule: HookRule,
        claimedDayToken: Int,
    ): com.liuml.apptimelimiter.core.ExtensionClaimInput {
        val today = LocalDate.now().let { date -> date.year * 1000 + date.dayOfYear }
        val dailyRemaining = if (rule.groupEnabled && rule.groupDailyEnabled) {
            (rule.groupDailyLimitMillis - authoritativeGroupTodayUsedMillis(rule)).coerceAtLeast(0L)
        } else if (!rule.groupEnabled && rule.dailyEnabled) {
            // Unknown usage is not "0 used": keep the allowance unknown (null) so the claim policy
            // neither blocks the tap nor pretends a full day is left.
            val mirror = mirrorUsage(activity, packageName, System.currentTimeMillis())
            val hasMeasurement = rule.systemTodayUsedMillis >= 0L || mirror.state == "fresh"
            if (!hasMeasurement) {
                null
            } else {
                val base = maxOf(
                    rule.systemTodayUsedMillis.coerceAtLeast(0L),
                    mirror.usedMillis.takeIf { mirror.state == "fresh" }?.coerceAtLeast(0L) ?: 0L,
                )
                (rule.dailyLimitMillis - (base + activeSegmentMillisForToday())).coerceAtLeast(0L)
            }
        } else {
            null
        }
        return com.liuml.apptimelimiter.core.ExtensionClaimInput(
            extensionConfigured = rule.extensionEnabled && rule.extensionMillis > 0L && !openingExtensionDenied(activity, rule),
            dayToken = today,
            claimedDayToken = claimedDayToken,
            scheduleAllowed = evaluateSchedule(rule).allowed,
            cooldownRemainingMillis = cooldownRemainingMillis(activity, rule).coerceAtLeast(0L),
            extensionRequiresCooldown = if (rule.groupEnabled) rule.groupCooldownEnabled else rule.cooldownEnabled,
            dailyLaunchBlocked = launchLimitBlocksExtension(rule),
            dailyRemainingMillis = dailyRemaining,
            requestedMillis = pendingExtensionChoice?.let { it.minutes * 60_000L } ?: rule.extensionMillis,
            activeGrantMillis = if (SystemClock.elapsedRealtime() < extensionGraceUntilElapsedMillis) {
                grantedExtensionMs
            } else {
                0L
            },
        )
    }

    /**
     * Retry a short transient failure in place, then attempt one user-initiated foreground
     * bootstrap. Its return resumes the same claim instead of spending a new extension slot.
     */
    private fun scheduleExtensionProviderRetry(
        originalActivity: Activity,
        rule: HookRule,
        requestGeneration: Long,
        embeddedRequest: com.liuml.apptimelimiter.ui.WindowRestrictionPanel?,
        embeddedIncident: String?,
        requestDayToken: Int,
        attempt: Int,
    ) {
        mainHandler.postDelayed({
            val activity = if (embeddedRequest == null) originalActivity else
                windowRestrictionActivity.get() ?: originalActivity
            if (requestGeneration != extensionActionGeneration || exitScheduled ||
                activity.isFinishing || activity.isDestroyed || !resumedActivities.contains(activity)
            ) {
                diagnostic(
                    activity,
                    level = "INFO",
                    event = "EXTENSION_RETRY_ABORTED",
                    message = "attempt=$attempt; generationMoved=${requestGeneration != extensionActionGeneration}; " +
                        "exitScheduled=$exitScheduled; resumed=${resumedActivities.contains(activity)}",
                )
                if (requestGeneration == extensionActionGeneration) extensionActionInFlight = false
                if (requestGeneration == extensionActionGeneration) {
                    pendingExtensionChoice = null
                    extensionChoiceFlow?.submissionFinished(allowReselect = false)
                }
                return@postDelayed
            }
            val retryRule = readRule(activity, reloadFallback = true)
            if ((embeddedRequest != null && blockingState?.token != embeddedIncident) ||
                retryRule.rulesetGeneration != rule.rulesetGeneration ||
                retryRule.version != rule.version || retryRule.groupId != rule.groupId ||
                retryRule.groupVersion != rule.groupVersion ||
                retryRule.protectionModeGeneration != rule.protectionModeGeneration ||
                !guardXposedUiMode(activity, retryRule, "extension_retry")
            ) {
                diagnostic(
                    activity,
                    level = "INFO",
                    event = "EXTENSION_RETRY_ABORTED",
                    message = "attempt=$attempt; panelSame=${windowRestrictionPanel === embeddedRequest}; " +
                        "tokenSame=${blockingState?.token == embeddedIncident}; " +
                        "ruleSame=${retryRule.version == rule.version && retryRule.groupVersion == rule.groupVersion}",
                )
                extensionActionInFlight = false
                pendingExtensionChoice = null
                extensionChoiceFlow?.submissionFinished(allowReselect = false)
                return@postDelayed
            }
            // The retry window (up to ~3 s of cold start) is exactly when the world can change, so
            // the retry path must re-check before spending a slot just like the first click.
            val retryDayToken = requestDayToken
            val retryPreClaim = com.liuml.apptimelimiter.core.ExtensionClaimPolicy.claim(
                extensionClaimInput(activity, retryRule, retryDayToken),
            )
            if (retryPreClaim is com.liuml.apptimelimiter.core.ExtensionClaimResult.Denied) {
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "EXTENSION_RETRY_ABORTED",
                    message = "attempt=$attempt; recheck=${retryPreClaim.reason.name}",
                )
                extensionActionInFlight = false
                restoreRejectedExtension(
                    activity,
                    retryRule,
                    requestGeneration,
                    ExtensionClaimResult(
                        accepted = false,
                        requiresAd = false,
                        quotaExhausted = false,
                        providerUnavailable = false,
                        denialCode = retryPreClaim.reason.name.lowercase(Locale.ROOT),
                    ),
                )
                return@postDelayed
            }
            val retryClaim = consumeExtensionQuota(
                activity, retryRule, getOrCreateExtensionRequestId(activity, retryRule, requestGeneration),
            )
            when {
                retryClaim.accepted -> {
                    diagnostic(activity, event = "EXTENSION_RETRY_ACCEPTED", message = "attempt=$attempt")
                    applyGrantedExtension(activity, retryRule, requestGeneration, retryClaim)
                    extensionActionInFlight = false
                }

                retryClaim.providerUnavailable && attempt == 2 -> {
                    // Repeating a hidden Provider lookup cannot restore an expired URI grant.
                    // The existing bootstrap authenticates the Activity caller before granting access.
                    requestInteractiveProviderAccessRecovery(activity) { recovered, detail ->
                        if (requestGeneration != extensionActionGeneration) return@requestInteractiveProviderAccessRecovery
                        diagnostic(
                            activity,
                            event = "EXTENSION_PROVIDER_RECOVERY_RESULT",
                            message = "recovered=$recovered; detail=$detail",
                        )
                        if (recovered) {
                            scheduleExtensionProviderRetry(
                                activity, rule, requestGeneration, embeddedRequest, embeddedIncident,
                                requestDayToken, attempt + 1,
                            )
                        } else {
                            extensionActionInFlight = false
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                restoreRejectedExtension(activity, retryRule, requestGeneration, retryClaim)
                            }
                        }
                    }
                }

                retryClaim.providerUnavailable && attempt < EXTENSION_PROVIDER_RETRY_LIMIT -> {
                    diagnostic(
                        activity,
                        level = "INFO",
                        event = "EXTENSION_RETRY_PENDING",
                        message = "attempt=$attempt; retryIn=${EXTENSION_PROVIDER_RETRY_DELAY_MILLIS}ms",
                    )
                    scheduleExtensionProviderRetry(
                        activity, rule, requestGeneration, embeddedRequest, embeddedIncident, requestDayToken, attempt + 1,
                    )
                }

                else -> {
                    diagnostic(
                        activity,
                        level = "WARN",
                        event = "EXTENSION_RETRY_EXHAUSTED",
                        message = "attempt=$attempt; providerUnavailable=${retryClaim.providerUnavailable}; " +
                            "quotaExhausted=${retryClaim.quotaExhausted}",
                    )
                    restoreRejectedExtension(activity, retryRule, requestGeneration, retryClaim)
                    extensionActionInFlight = false
                }
            }
        }, EXTENSION_PROVIDER_RETRY_DELAY_MILLIS)
    }

    private fun applyGrantedExtension(
        activity: Activity,
        rule: HookRule,
        requestGeneration: Long,
        claim: ExtensionClaimResult,
    ) {
        // A stale generation or an exit already in flight means this grant must not widen anything:
        // the previous code bumped the granted window and only then bailed out of the UI work.
        if (requestGeneration != extensionActionGeneration || exitScheduled) return
        val granted = claim.grantedMillis.takeIf { it > 0L }
            ?: rule.extensionMillis.coerceAtLeast(RuleRepository.MIN_EXTENSION_SECONDS * 1000L)
        recordAppliedExtension(activity, rule, granted, claim.deadlineElapsedMillis)
        pendingExtensionChoice = null
        warningShownForExtensionMs = Long.MIN_VALUE
        diagnostic(
            activity,
            event = "EXTENSION_GRANTED",
            message = "本次追加=${granted / 1000}s，累计延时=${grantedExtensionMs / 1000}s",
        )
        // Keep the current entry's admission. A resumed entry must still check any separate
        // wait or launch quota before it can continue on the extension.
        cancelPendingSessionPlanPrompt()
        sessionPlanPromptHandled = foregroundAdmitted
        sessionPlanPromptAttempts = 0

        // Drop any pre-open surface that was already mounted by a failed attempt, otherwise the
        // stale page keeps covering the app even though the extension was granted.
        unifiedGate?.let { gate -> if (gate.active) gate.cancel() }
        unifiedGate = null
        val latestRule = readRule(activity, reloadFallback = true)
        dismissWarning(resetForCurrentLimit = false)
        if (windowRestrictionPanel != null) {
            removeBlockingOverlay(activity, "window_extension_granted")
            processResumedActivity(activity, true, activity, false)
            return
        }
        scheduleDeadline(activity, latestRule)
        scheduleSessionPlan(activity, latestRule)
    }

    private fun restoreRejectedExtension(
        activity: Activity,
        rule: HookRule,
        requestGeneration: Long,
        claim: ExtensionClaimResult,
    ) {
            if (requestGeneration == extensionActionGeneration) {
                pendingExtensionChoice = null
                extensionChoiceFlow?.submissionFinished(allowReselect = !claim.providerUnavailable && !claim.quotaExhausted)
            }
            diagnostic(
                activity,
                level = "INFO",
                event = "EXTENSION_REJECTED",
                message = "reason=${claim.denialCode ?: "unknown"}",
            )
            // Re-arm the current deadline so the failure path is deterministic and does not
            // leave a previously scheduled callback racing with the UI state.
            val latest = readRule(activity, reloadFallback = true)
            if (requestGeneration == extensionActionGeneration && !exitScheduled) {
                warningShownForExtensionMs = Long.MIN_VALUE
                showExitWarning()
                scheduleDeadline(activity, latest)
            }
            val feedback = if (claim.providerUnavailable) {
                hookText(activity, rule,
                    "无法连接时停。请打开时停，再返回重试延时。",
                    "Could not connect to Time Stop. Open Time Stop, then return and try again.")
            } else {
                val copy = extensionDenialCopy(claim.denialCode, latest, claim.quotaExhausted)
                hookText(activity, rule, copy.first, copy.second)
            }
            if (claim.providerUnavailable) windowRestrictionPanel?.showStatus(feedback)
            Toast.makeText(
                activity,
                feedback,
                if (claim.providerUnavailable) Toast.LENGTH_LONG else Toast.LENGTH_SHORT,
            ).show()
    }

    private fun extensionDenialCopy(code: String?, rule: HookRule, dailyExhausted: Boolean = false): Pair<String, String> =
        when (code) {
            "schedule_blocked" -> "当前为禁止时段，无法延时" to "A blocked period is active."
            "cooldown_active", "cooldown_required" -> "冷却规则限制了本次延时" to "The cooldown rule prevented this extension."
            "daily_launch_limit_reached" -> "已到每日启动上限，无法延时" to "The daily open limit has been reached."
            "group_usage_pending" -> "分组今日用量待确认，请稍后重试" to "Today's group usage is pending. Try again shortly."
            "not_configured", "extension_not_configured" -> "此规则未开启延时" to "Extensions are disabled for this rule."
            "day_changed", "invalid_day_token" -> "日期已变更，本次延时机会已失效" to "The date changed. This offer has expired."
            "already_granted" -> "本轮已使用延时" to "An extension was already used this round."
            "extension_limit_reached", "extension_opportunity_unavailable" -> when {
                dailyExhausted || rule.extensionRemainingCount == 0 ->
                    "今日延时次数已用完" to "No extensions left today."
                rule.extensionRemainingCount > 0 && windowExtensionSessionRemaining(rule) == 0 ->
                    "本轮延时次数已用完" to "No extensions left this round."
                else -> "延时暂不可用" to "Extension is temporarily unavailable."
            }
            else -> "延时暂不可用" to "Extension is temporarily unavailable."
        }

    private var pageExtensionSession = ""
    private var pageExtensionTotal = 0L

    private fun syncFreePageExtension(activity: Activity) {
        if (BuildConfig.MODERN_XPOSED_ENABLED && existingRuleClient == null) return
        if (pageExtensionSession != processSessionId) {
            pageExtensionSession = processSessionId
            pageExtensionTotal = 0L
        }
        val total = runCatching { automaticRuleCall(
            activity, "get_free_extension",
            Bundle().apply { putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId) }
        ) }.getOrNull()?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
            ?.getLong("extension_total_millis", 0L)?.coerceIn(0L, MAX_TOTAL_EXTENSION_MS) ?: return
        val delta = (total - pageExtensionTotal).coerceAtLeast(0L)
        if (delta > 0L) {
            extensionGrantedWhileBackgrounded = processBackgroundedAtElapsedMillis != NOT_RUNNING
            grantedExtensionMs = UsageMath.addExtensionMillis(grantedExtensionMs, delta, MAX_TOTAL_EXTENSION_MS)
            startExtensionGrace(delta)
            extensionsUsedThisProcess++
            savePersonalCycle(activity, lastLoadedRule ?: return)
            cancelPendingSessionPlanPrompt()
            sessionPlanPromptHandled = foregroundAdmitted
            sessionPlanPromptAttempts = 0

            unifiedGate?.let { gate -> if (gate.active) gate.cancel() }
            unifiedGate = null
            pageExtensionTotal = total
            parentUnlockCountdownGeneration++
            warningCountdown?.let(mainHandler::removeCallbacks)
            warningCountdown = null
            dismissWarning(resetForCurrentLimit = false)
            exitScheduled = false
            removeBlockingOverlay(activity, "free_extension_granted")
            warningShownForExtensionMs = Long.MIN_VALUE
        }
    }

    private enum class ExtensionOpening { SAME_OPENING, SHARED_GROUP_ROUND }

    private fun restoreRoundExtension(activity: Activity, rule: HookRule): ExtensionOpening? {
        // Initialize the threshold scope before applying the receipt; first evaluation must keep it.
        syncThresholdGroupIdentity(rule)
        val now = SystemClock.elapsedRealtime()
        val round = extensionRound(rule)
        var directManagerReturn = false
        if (BuildConfig.MODERN_XPOSED_ENABLED && !rule.groupEnabled) {
            if (extensionGraceUntilElapsedMillis > now) return ExtensionOpening.SAME_OPENING
            // The manager's break page can grant time while the target is paused. No local
            // submission callback runs for that path, so read the original receipt on return.
            val page = blockingState
            if (page != null) {
                if (page.reason != LimitBlockReason.QUOTA || windowRestrictionPanel != null ||
                    page.roundAtBlock != round || page.ruleVersion != rule.version || page.groupVersion != rule.groupVersion ||
                    !DirectExitExtensionPagePolicy.mayReadReturningReceipt(
                        rule.limitEnforcementMode, page.directExtension, page.managerDirectExtensionScope,
                        breakVisibilityScope(activity, page.token, rule),
                    )
                ) return null
                directManagerReturn = page.directExtension
            }
        }
        if (round.isBlank() || extensionActionInFlight) return null
        val result = runCatching {
            activity.contentResolver.call(
                RuleContract.CONTENT_URI, "get_free_extension", packageName, Bundle().apply {
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                    putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                },
            )
        }.getOrNull()?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) } ?: return null
        val deadline = result.getLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE)
        val millis = result.getLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS)
        if (deadline <= SystemClock.elapsedRealtime() || millis <= 0L ||
            (directManagerReturn && !result.getBoolean(RuleContract.KEY_EXTENSION_RECEIPT_SAME_OPENING))
        ) return null
        if (deadline > extensionGraceUntilElapsedMillis) {
            recordAppliedExtension(activity, rule, millis, deadline)
            if (blockingState != null) removeBlockingOverlay(activity, "original_extension_restored")
            diagnostic(
                activity,
                event = "EXTENSION_ROUND_RECEIPT_RESTORED",
                message = "grantedMs=$millis;deadlineElapsedMs=$deadline;grouped=${rule.groupEnabled}",
            )
        }
        return when {
            result.getBoolean(RuleContract.KEY_EXTENSION_RECEIPT_SAME_OPENING) -> ExtensionOpening.SAME_OPENING
            rule.groupEnabled && rule.groupPerLaunchEnabled &&
                result.getBoolean(RuleContract.KEY_EXTENSION_RECEIPT_SHARED_GROUP_OPENING) ->
                ExtensionOpening.SHARED_GROUP_ROUND
            else -> null
        }
    }

    /** Stable per-tap claim id: a retry of the same tap reuses it so the provider can stay idempotent. */
    private fun extensionRequestId(suffix: String): String = "ext:$processSessionId:$suffix".take(96)

    private var pendingExtensionRequestId: String? = null
    private var pendingExtensionCycleId: String? = null
    private var pendingExtensionDay: String? = null

    private fun getOrCreateExtensionRequestId(activity: Activity, rule: HookRule, generation: Long): String {
        val cycle = personalCycleId()
        val day = LocalDate.now().toString()
        pendingExtensionRequestId?.takeIf { pendingExtensionCycleId == cycle && pendingExtensionDay == day }?.let { return it }
        pendingExtensionCycleId = cycle
        pendingExtensionDay = day
        return extensionRequestId("gen-$generation").also {
            pendingExtensionRequestId = it
            savePersonalCycle(activity, rule)
        }
    }

    private fun recordAppliedExtension(activity: Activity, rule: HookRule, granted: Long, deadlineElapsedMillis: Long) {
        grantedExtensionMs = UsageMath.addExtensionMillis(grantedExtensionMs, granted, MAX_TOTAL_EXTENSION_MS)
        if (deadlineElapsedMillis > 0L) {
            extensionGraceUntilElapsedMillis = maxOf(extensionGraceUntilElapsedMillis, deadlineElapsedMillis)
        } else {
            startExtensionGrace(granted)
        }
        extensionsUsedThisProcess++
        pendingExtensionRequestId = null
        savePersonalCycle(activity, rule)
    }

    private fun recoverPersonalExtensionReceipt(activity: Activity, rule: HookRule) {
        if (rule.groupEnabled || !rule.perLaunchEnabled || extensionActionInFlight) return
        val day = pendingExtensionDay ?: return
        val round = pendingExtensionCycleId ?: return
        if (round != personalCycleId()) return
        val request = pendingExtensionRequestId ?: return
        if (BuildConfig.MODERN_XPOSED_ENABLED && existingRuleClient == null) {
            prepareWarningRuleClient(activity, rule, remainingMillis = null)
            return
        }
        if (BuildConfig.MODERN_XPOSED_ENABLED && ":local-" in request) {
            if (recoveringLocalReceipt == request) return
            recoveringLocalReceipt = request
            localExtensionIo.execute {
                val receipt = callConnected(RuleContract.METHOD_CLAIM_EXTENSION, Bundle().apply {
                    putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_LOCAL)
                    putString(RuleContract.KEY_DAY_TOKEN, day)
                    putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                    putString(RuleContract.KEY_EXTENSION_REQUEST_ID, request)
                    putBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY, true)
                })
                mainHandler.post {
                    if (recoveringLocalReceipt == request) recoveringLocalReceipt = null
                    if (pendingExtensionRequestId != request || personalCycleId() != round ||
                        receipt?.getBoolean(RuleContract.KEY_EXTENSION_ALLOWED) != true
                    ) return@post
                    val duration = receipt.getLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS)
                    val deadline = receipt.getLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE)
                    if (duration > 0L && deadline > 0L) {
                        recordAppliedExtension(activity, rule, duration, deadline)
                        val host = activeActivity.get()
                        if (host != null && resumedActivities.contains(host)) processResumedActivity(host, true, host, false)
                    }
                }
            }
            return
        }
        if (day != LocalDate.now().toString()) return
        val receipt = consumeExtensionQuota(activity, rule, request, receiptOnly = true)
        if (receipt.accepted && receipt.grantedMillis > 0L && receipt.deadlineElapsedMillis > 0L) {
            recordAppliedExtension(activity, rule, receipt.grantedMillis, receipt.deadlineElapsedMillis)
            diagnostic(activity, event = "EXTENSION_RECEIPT_RECOVERED", message = "request=$request")
        }
    }

    private var recoveringLocalReceipt: String? = null

    private fun consumeExtensionQuota(
        activity: Activity,
        rule: HookRule,
        requestId: String = "",
        receiptOnly: Boolean = false,
    ): ExtensionClaimResult {
        if (openingExtensionDenied(activity, rule)) return ExtensionClaimResult(false, false, false, false,
            denialCode = "extension_opportunity_unavailable")
        val startedAt = SystemClock.elapsedRealtime()
        val quota = runCatching {
            activity.contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_CLAIM_EXTENSION,
                packageName,
                Bundle().apply {
                    putString(RuleContract.KEY_DAY_TOKEN, LocalDate.now().toString())
                    putString(RuleContract.KEY_EXTENSION_SESSION_ID, extensionRound(rule).ifBlank { personalCycleId() })
                    putString("extension_request_id", requestId)
                    putBoolean(RuleContract.KEY_EXTENSION_RECEIPT_ONLY, receiptOnly)
                    putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_UNTIMED)
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSessionId)
                    putString(RuleContract.KEY_INCIDENT_ID, quotaIncidentId(rule, thresholdStatus(activity, rule)).orEmpty())
                    pendingExtensionChoice?.takeIf { !receiptOnly }?.let { confirmation ->
                        putString(RuleContract.KEY_DAY_TOKEN, confirmation.day)
                        putString(RuleContract.KEY_EXTENSION_SESSION_ID, confirmation.session)
                        putInt(RuleContract.KEY_EXTENSION_MINUTES, confirmation.minutes)
                        putLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, confirmation.elapsed)
                    }
                },
            )
        }.getOrNull()
        val elapsedMs = SystemClock.elapsedRealtime() - startedAt
        val accepted = quota?.getBoolean(RuleContract.KEY_OK, false) == true &&
            quota.getBoolean(RuleContract.KEY_EXTENSION_ALLOWED, false)
        val providerMessage = quota?.getString(RuleContract.KEY_MESSAGE).orEmpty()
        val remainingCount = quota?.getInt(RuleContract.KEY_EXTENSION_REMAINING_COUNT, -1) ?: -1
        val requiresAd = quota?.getBoolean(RuleContract.KEY_EXTENSION_REQUIRES_AD, false) == true
        val unavailable = quota == null || providerMessage.isEmpty() &&
            !quota.getBoolean(RuleContract.KEY_OK, false)
        if (!unavailable && !accepted && requestId == pendingExtensionRequestId) {
            pendingExtensionRequestId = null
            savePersonalCycle(activity, rule)
        }
        diagnostic(
            activity,
            event = "EXTENSION_QUOTA_RESULT",
                message = "ok=${quota?.getBoolean(RuleContract.KEY_OK, false) == true}, allowed=$accepted, " +
                    "remaining=$remainingCount, elapsedMs=$elapsedMs, unavailable=$unavailable, request=$requestId" +
                    providerMessage.takeIf(String::isNotBlank)?.let { ", reason=${it.take(80)}" }.orEmpty(),
        )
        if (!accepted) {
            diagnostic(
                activity,
                level = "INFO",
                event = "EXTENSION_REJECTED",
                message = "extension unavailable; dailyLimit=${rule.extensionDailyLimit}; requiresAd=$requiresAd",
            )
        }
        return ExtensionClaimResult(
            accepted = accepted,
            requiresAd = requiresAd,
            quotaExhausted = !accepted && providerMessage == "extension_limit_reached" && remainingCount == 0,
            providerUnavailable = unavailable,
            denialCode = providerMessage.takeIf { it.isNotBlank() },
            grantedMillis = quota?.getLong(RuleContract.KEY_EXTENSION_RECEIPT_MILLIS) ?: 0L,
            deadlineElapsedMillis = quota?.getLong(RuleContract.KEY_EXTENSION_RECEIPT_DEADLINE) ?: 0L,
        )
    }

    private fun compactMinutes(durationMillis: Long): Long =
        ((durationMillis.coerceAtLeast(0L) + 59_999L) / 60_000L).coerceAtLeast(1L)

    private fun dismissWarning(resetForCurrentLimit: Boolean) {
        dismissBanner(WarningBannerKind.LIMIT_TIP)
        dismissBanner(WarningBannerKind.TIME_LIMIT)
        if (resetForCurrentLimit) warningShownForExtensionMs = Long.MIN_VALUE
    }

    private fun vibrateExitWarning(context: Context, rule: HookRule) {
        if (!rule.exitWarningVibrationEnabled) return
        val appContext = context.applicationContext
        runCatching {
            Thread(
                { performExitWarningVibration(appContext) },
                "time-stop-warning-vibration",
            ).apply { isDaemon = true }.start()
        }.onFailure {
            diagnostic(
                context,
                level = "WARN",
                event = "WARNING_VIBRATION_THREAD_FAILED",
                message = it.toString(),
            )
        }
    }

    private fun performExitWarningVibration(context: Context) {
        val providerResult = runCatching {
            automaticRuleCall(
                context,
                RuleContract.METHOD_VIBRATE_WARNING,
                null,
            )
        }.getOrNull()
        if (providerResult != null) {
            if (providerResult.getBoolean(RuleContract.KEY_OK, false)) {
                diagnostic(
                    context,
                    event = "WARNING_VIBRATION_SENT",
                    message = "模块进程已执行退出提醒震动",
                )
            } else {
                diagnostic(
                    context,
                    level = "WARN",
                    event = "WARNING_VIBRATION_REJECTED",
                    message = "模块进程拒绝或无法执行退出提醒震动",
                )
            }
            return
        }
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            } ?: return
            if (!vibrator.hasVibrator()) return
            vibrator.vibrate(
                VibrationEffect.createOneShot(
                    EXIT_WARNING_VIBRATION_MS,
                    VibrationEffect.DEFAULT_AMPLITUDE,
                ),
            )
            diagnostic(
                context,
                event = "WARNING_VIBRATION_FALLBACK",
                message = "Provider 不可用，已由目标应用进程执行震动",
            )
        }.onFailure {
            diagnostic(context, level = "WARN", event = "WARNING_VIBRATION_FAILED", message = it.toString())
        }
    }

    private fun dismissScheduleWarning() {
        dismissBanner(WarningBannerKind.SCHEDULE)
    }

    private fun dismissBanner(kind: WarningBannerKind) {
        val banner = warningBanner ?: return
        if (banner.kind != kind) return
        if (openUsageBanner === banner) {
            openUsageBanner = null
            openUsageTip = null
        }
        val wasVisibilityPending = banner.isVisibilityPending()
        val finalSnapshot = runCatching { banner.visibilitySnapshot().describe() }
            .getOrDefault("snapshot_unavailable")
        val hostActivity = banner.hostActivityOrNull()
        warningCountdown?.let(mainHandler::removeCallbacks)
        warningCountdown = null
        if (kind == WarningBannerKind.USAGE_MILESTONE) {
            usageMilestoneCancel?.invoke()
            usageMilestoneCancel = null
            usageMilestoneDismiss?.let(mainHandler::removeCallbacks)
            usageMilestoneDismiss = null
        }
        runCatching { banner.remove() }
        warningBanner = null
        if (kind == WarningBannerKind.TIME_LIMIT) onWarningRuleReady = null
        if (wasVisibilityPending) {
            (hostActivity ?: activeActivity.get() ?: lastPausedActivity.get())?.let { activity ->
                diagnostic(
                    activity,
                    level = "WARN",
                    event = "BANNER_REMOVED_DURING_VISIBILITY_WAIT",
                    message = "kind=$kind；activity=${activity.javaClass.name}；snapshot=$finalSnapshot",
                )
            }
        }
    }

    private fun isBannerShowing(kind: WarningBannerKind): Boolean {
        val banner = warningBanner ?: return false
        if (!banner.isVisibilityPending() && !banner.isActuallyVisible()) {
            dismissBanner(banner.kind)
            return false
        }
        return banner.kind == kind
    }

    private fun awaitBannerVisibility(
        activity: Activity,
        banner: TopWarningBanner,
        kind: WarningBannerKind,
        notVisibleEvent: String,
        onVisible: () -> Unit,
        onNotVisible: () -> Unit = {},
    ) {
        var firstSnapshot: BannerVisibilitySnapshot? = null
        var lastSnapshot: BannerVisibilitySnapshot? = null
        fun activityState(): String = buildString {
            append("activity=${activity.javaClass.name}")
            append(",active=${activeActivity.get() === activity}")
            append(",resumed=${resumedActivities.contains(activity)}")
            append(",finishing=${activity.isFinishing}")
            append(",destroyed=${activity.isDestroyed}")
            append(",hasFocus=${activity.hasWindowFocus()}")
            append(",windowActive=${activity.window?.isActive}")
        }
        fun notVisible() {
            if (warningBanner !== banner) return
            dismissBanner(kind)
            diagnostic(
                activity,
                level = "WARN",
                event = notVisibleEvent,
                message = "reason=banner_visibility_timeout；timeoutMs=$BANNER_VISIBILITY_TIMEOUT_MS；" +
                    "${activityState()}；first=${firstSnapshot?.describe() ?: "none"}；" +
                    "last=${lastSnapshot?.describe() ?: "none"}",
            )
            onNotVisible()
        }
        val scheduled = banner.awaitVisible(
            timeoutMillis = BANNER_VISIBILITY_TIMEOUT_MS,
            onSample = { snapshot ->
                if (firstSnapshot == null) {
                    firstSnapshot = snapshot
                    diagnostic(
                        activity,
                        level = "DEBUG",
                        event = "BANNER_VISIBILITY_FIRST_SAMPLE",
                        message = "${activityState()}；snapshot=${snapshot.describe()}",
                    )
                }
                lastSnapshot = snapshot
            },
        ) { visible ->
            if (warningBanner !== banner) return@awaitVisible
            if (visible) onVisible() else notVisible()
        }
        if (!scheduled && warningBanner === banner) notVisible()
    }

    /**
     * App and group schedules form an intersection: the target is usable only when every enabled
     * schedule allows it. Skip intermediate boundaries that do not change the combined result so
     * "next available" remains stable when two blocked windows overlap.
     */
    private fun scheduleConstraints(rule: HookRule): List<ScheduleConstraint> =
        buildList {
            if (rule.scheduleEnabled && rule.scheduleWindows.any(ScheduleWindow::isValid)) {
                add(ScheduleConstraint(rule.scheduleMode, rule.scheduleWindows))
            }
            if (
                rule.groupScheduleEnabled &&
                rule.groupScheduleWindows.any(ScheduleWindow::isValid)
            ) {
                add(ScheduleConstraint(rule.groupScheduleMode, rule.groupScheduleWindows))
            }
        }
    private fun evaluateSchedule(rule: HookRule): ScheduleDecision =
        ScheduleEvaluator.evaluateAll(scheduleConstraints(rule), ZonedDateTime.now())

    private fun HookRule.hasTimedQuota(): Boolean =
        GroupRulePolicy.hasTimedQuota(
            appDailyEnabled = dailyEnabled,
            appPerLaunchEnabled = perLaunchEnabled,
            groupDailyEnabled = groupDailyEnabled,
            groupPerLaunchEnabled = groupPerLaunchEnabled,
        )

    private fun HookRule.hasSchedule(): Boolean =
        (scheduleEnabled && scheduleWindows.any(ScheduleWindow::isValid)) ||
            (groupScheduleEnabled && groupScheduleWindows.any(ScheduleWindow::isValid))

    private fun HookRule.scheduleModeForToken(): ScheduleMode =
        when {
            scheduleEnabled -> scheduleMode
            groupScheduleEnabled -> groupScheduleMode
            else -> ScheduleMode.BLOCK_DURING
        }

    private fun formatNextTransition(
        context: Context,
        rule: HookRule,
        decision: ScheduleDecision,
    ): String? = decision.nextTransition?.format(
        if (isEnglish(context, rule)) {
            DateTimeFormatter.ofPattern("MMM d, E HH:mm", Locale.ENGLISH)
        } else {
            DateTimeFormatter.ofPattern("M月d日 E HH:mm", Locale.CHINA)
        },
    )

    private fun resetGrantedExtension() {
        grantedExtensionMs = 0L
        extensionGraceUntilElapsedMillis = 0L
    }

    /** Keeps every grant's remaining minutes, even the ones stacked while a window is running. */
    private fun startExtensionGrace(grantedMillis: Long) {
        if (grantedMillis <= 0L) return
        val until = SystemClock.elapsedRealtime() + grantedMillis
        if (until > extensionGraceUntilElapsedMillis) extensionGraceUntilElapsedMillis = until
    }

    private fun exitWarningMessage(
        context: Context,
        rule: HookRule,
        remainingMs: Long,
        extensionMillis: Long,
    ): String {
        val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
        return if (rule.limitEnforcementMode.usesBreakPage()) {
            hookText(context, rule, "$seconds 秒后暂停使用", "Usage pauses in $seconds sec")
        } else if (rule.rootEnhancementEnabled) {
            hookText(context, rule, "$seconds 秒后限制使用", "Usage is restricted in $seconds sec")
        } else hookText(context, rule, "$seconds 秒后退出", "Exit in $seconds sec")
    }

    private fun formatDuration(context: Context, rule: HookRule, durationMs: Long): String {
        val seconds = durationMs / 1000L
        return if (isEnglish(context, rule)) {
            if (seconds < 60L) "$seconds sec" else "${seconds / 60L} min"
        } else {
            if (seconds < 60L) "$seconds 秒" else "${seconds / 60L} 分钟"
        }
    }

    private fun hookText(
        context: Context,
        rule: HookRule,
        chinese: String,
        english: String,
    ): String = if (isEnglish(context, rule)) english else chinese

    private fun isEnglish(context: Context, rule: HookRule): Boolean =
        AppLocaleController.resolvedLanguage(context, rule.languageMode) == SupportedLanguage.ENGLISH

    private fun timeQuote(context: Context, rule: HookRule, seed: String): String? =
        TimeQuotePolicy.select(
            enabled = rule.timeQuotesEnabled,
            builtInEnabled = rule.builtInTimeQuotesEnabled,
            customQuotes = rule.customTimeQuotes,
            english = isEnglish(context, rule),
            seed = seed,
        )

    private fun localDailyUsedMillis(context: Context, rule: HookRule): Long {
        val statePrefs = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val today = dayToken()
        val savedDay = statePrefs.getInt(KEY_DAY, -1)
        when (DailyUsageStatePolicy.dayChange(savedDay, today)) {
            DailyUsageStatePolicy.DayChange.Reset -> {
                writeDailyState(context, rule, 0L)
                return 0L
            }
            // A clock or time-zone rollback must not hand out a second full allowance for the
            // same day. Keep the bucket and report the anomaly instead of resetting quietly.
            DailyUsageStatePolicy.DayChange.Rollback -> {
                if (clockRollbackReportedDay != savedDay) {
                    clockRollbackReportedDay = savedDay
                    diagnostic(
                        context,
                        level = "WARN",
                        event = "CLOCK_ROLLBACK_DETECTED",
                        message = "saved=$savedDay current=$today",
                    )
                }
            }
            DailyUsageStatePolicy.DayChange.Keep -> Unit
        }
        return statePrefs.getLong(KEY_USED_MS, 0L).coerceAtLeast(0L)
    }

    private fun syncSystemDailyBaseline(context: Context, rule: HookRule) {
        if (rule.systemTodayUsedMillis < 0L) return
        val localUsedMillis = localDailyUsedMillis(context, rule)
        val activeIncludedInSnapshot = if (
            foregroundStartedAt != NOT_RUNNING &&
            rule.systemUsageMeasuredAtElapsedMillis >= foregroundStartedAt
        ) {
            UsageMath.activeIncludedAtMeasurementMillis(
                foregroundStartedAtElapsedMillis = foregroundStartedAt,
                measuredAtElapsedMillis = rule.systemUsageMeasuredAtElapsedMillis,
                activeTodayMillis = activeSegmentMillisForToday(),
            )
        } else {
            0L
        }
        val committedSystemEquivalent = UsageMath.committedSystemUsageMillis(
            rule.systemTodayUsedMillis,
            activeIncludedInSnapshot,
        )
        if (committedSystemEquivalent > localUsedMillis) {
            writeDailyState(context, rule, committedSystemEquivalent)
        }
    }

    /**
     * What the world-readable mirror says about today's usage.
     *
     * The provider writes these keys after it persists a statistics record, so a hooked process can
     * size "remaining" even when the provider is temporarily unreachable. The figures are the
     * module's own measurement (the `max(system, module)` bound exists only inside the provider),
     * and they are trusted only while fresh — see [MirrorUsagePolicy.isFresh].
     */
    private data class MirrorUsage(
        val state: String,
        val usedMillis: Long,
        val day: String,
        val measuredAtMillis: Long,
        val ageMillis: Long,
    )

    private var mirrorUsageCacheKey: String = ""
    private var mirrorUsageCacheValue: MirrorUsage = MirrorUsage("unknown", -1L, "", 0L, -1L)

    private fun mirrorUsage(context: Context, packageName: String, nowWallMillis: Long): MirrorUsage {
        val cacheKey = "$packageName|${nowWallMillis / 2_000L}"
        if (cacheKey == mirrorUsageCacheKey) return mirrorUsageCacheValue
        val value = runCatching {
            val prefs = XSharedPreferences(MODULE_PACKAGE_NAME, RuleRepository.PREFS_NAME)
            val prefix = MirrorUsagePolicy.packagePrefix(packageName)
            val used = prefs.getLong(prefix + MirrorUsagePolicy.SUFFIX_TODAY_USED_MS, -1L)
            val day = prefs.getString(prefix + MirrorUsagePolicy.SUFFIX_DAY, null).orEmpty()
            val measuredAt = prefs.getLong(prefix + MirrorUsagePolicy.SUFFIX_MEASURED_AT_MS, 0L)
            MirrorUsage(
                state = MirrorUsagePolicy.stateOf(
                    measuredDay = day,
                    measuredAtMillis = measuredAt,
                    usedMillis = used,
                    today = LocalDate.now().toString(),
                    nowWallMillis = nowWallMillis,
                ),
                usedMillis = used,
                day = day,
                measuredAtMillis = measuredAt,
                ageMillis = if (measuredAt > 0L) (nowWallMillis - measuredAt).coerceAtLeast(0L) else -1L,
            )
        }.getOrDefault(MirrorUsage("unknown", -1L, "", 0L, -1L))
        mirrorUsageCacheKey = cacheKey
        mirrorUsageCacheValue = value
        return value
    }

    private fun authoritativeDailyTotalMillis(
        context: Context,
        rule: HookRule,
        activeTodayMillis: Long,
    ): Long {
        val nowElapsed = SystemClock.elapsedRealtime()
        val activeAfterSystemMeasurement = if (
            rule.systemTodayUsedMillis >= 0L && foregroundStartedAt != NOT_RUNNING
        ) {
            UsageMath.activeAfterMeasurementMillis(
                nowElapsedMillis = nowElapsed,
                foregroundStartedAtElapsedMillis = foregroundStartedAt,
                measuredAtElapsedMillis = rule.systemUsageMeasuredAtElapsedMillis,
            )
        } else {
            0L
        }
        val localAndActive = UsageMath.saturatedAddMillis(
            localDailyUsedMillis(context, rule),
            activeTodayMillis,
        )
        val projected = UsageMath.projectedSystemUsageMillis(
            rule.systemTodayUsedMillis,
            activeAfterSystemMeasurement,
        )
        val measured = if (projected >= 0L) {
            UsageMath.authoritativeDailyUsedMillis(localAndActive, projected)
        } else {
            localAndActive
        }
        // A fresh mirror figure covers usage this process never saw (other processes and earlier
        // launches). Without it a just-started process reports "0 used" for an app the user has
        // been running all day — the optimistic zero this batch removes.
        val mirror = mirrorUsage(context, packageName, System.currentTimeMillis())
        return if (mirror.state == "fresh" && mirror.usedMillis >= 0L) {
            maxOf(measured, mirror.usedMillis)
        } else {
            measured
        }
    }

    private fun activeSegmentMillisForToday(): Long {
        val activeMillis = activeSegmentMillis()
        if (activeMillis == 0L) return 0L
        val now = ZonedDateTime.now()
        val millisSinceStartOfDay = Duration.between(
            now.toLocalDate().atStartOfDay(now.zone),
            now,
        ).toMillis().coerceAtLeast(0L)
        return minOf(activeMillis, millisSinceStartOfDay)
    }

    private fun syncThresholdGroupIdentity(rule: HookRule) {
        val identity = rule.groupIdentity()
        if (loadedGroupIdentity == identity) return
        loadedGroupIdentity = identity
        resetGrantedExtension()
        warningShownForExtensionMs = Long.MIN_VALUE
        warningVibratedForExtensionMs = Long.MIN_VALUE
        updateGroupSegmentBaseline(rule)
    }

    private fun thresholdStatus(
        context: Context,
        rule: HookRule,
    ): ThresholdStatus {
        syncThresholdGroupIdentity(rule)
        val activeMs = activeSegmentMillis()
        val thresholds = buildList {
            if (!rule.groupEnabled && dailyLaunchBlocked(rule)) {
                add(ThresholdRemaining(
                    label = hookText(context, rule, "今日启动次数", "Daily opens"),
                    kind = QuotaKind.APP_DAILY_LAUNCH,
                    isGroup = false,
                    remainingMillis = 0L,
                ))
            }
            if (!rule.groupEnabled && rule.dailyEnabled) {
                add(
                    ThresholdRemaining(
                        label = hookText(context, rule, "每日累计", "Daily cumulative"),
                        kind = QuotaKind.APP_DAILY,
                        isGroup = false,
                        remainingMillis = quotaRemainingMillis(
                            // Daily quota must stay a hard ceiling; extensions apply to this launch only.
                            rule.dailyLimitMillis,
                            authoritativeDailyTotalMillis(
                                context,
                                rule,
                                activeSegmentMillisForToday(),
                            ),
                            0L,
                        ),
                    ),
                )
            }
            if (!rule.groupEnabled && rule.perLaunchEnabled) {
                add(
                    ThresholdRemaining(
                        label = hookText(context, rule, "单次打开", "Per launch"),
                        kind = QuotaKind.APP_PER_LAUNCH,
                        isGroup = false,
                        remainingMillis = perLaunchRemainingMillis(rule.perLaunchLimitMillis, perLaunchCommittedMs, activeMs),
                    ),
                )
            }
            if (rule.groupDailyEnabled) {
                add(
                    ThresholdRemaining(
                        label = hookText(
                            context,
                            rule,
                            "${rule.groupName.ifBlank { "应用分组" }}共享额度",
                            "${rule.groupName.ifBlank { "App group" }} shared allowance",
                        ),
                        kind = QuotaKind.GROUP_DAILY,
                        isGroup = true,
                        remainingMillis = quotaRemainingMillis(
                            // Same rule for the shared daily allowance: no extension top-up.
                            rule.groupDailyLimitMillis,
                            authoritativeGroupTodayUsedMillis(rule),
                            0L,
                        ),
                    ),
                )
            }
            if (rule.groupPerLaunchEnabled) {
                add(
                    ThresholdRemaining(
                        label = hookText(
                            context,
                            rule,
                            "${rule.groupName.ifBlank { "应用分组" }}单次打开",
                            "${rule.groupName.ifBlank { "App group" }} per launch",
                        ),
                        kind = QuotaKind.GROUP_PER_LAUNCH,
                        isGroup = true,
                        remainingMillis = perLaunchRemainingMillis(
                            rule.groupPerLaunchLimitMillis,
                            sharedGroupSessionUsedMs.takeIf {
                                sharedGroupSessionId.isNotBlank()
                            } ?: perLaunchCommittedMs,
                            activeMs,
                        ),
                    ),
                )
            }
        }
        if (thresholds.isEmpty()) {
            val disabled = hookText(context, rule, "未启用", "Disabled")
            val launchSnapshot = RuleDecisionSnapshot(
                dailyLaunchLimitReached = rule.dailyLaunchLimitEnabled && dailyLaunchBlocked(rule),
                dailyLaunchUsed = rule.dailyLaunchUsed.takeIf { rule.dailyLaunchLimitEnabled },
                dailyLaunchLimit = rule.dailyLaunchLimit.takeIf { rule.dailyLaunchLimitEnabled },
            )
            val launchReached = launchSnapshot.dailyLaunchLimitReached
            return ThresholdStatus(
                remainingMillis = if (launchReached) 0L else Long.MAX_VALUE / 2L,
                reached = launchReached,
                reachedLabels = if (launchReached) hookText(context, rule,
                    "今日启动次数已达到上限", "Daily open limit reached") else disabled,
                nextThresholdLabel = if (launchReached) hookText(context, rule,
                    "启动次数", "Daily opens") else disabled,
                groupOnlyReached = false,
                reachedKinds = launchSnapshot.reachedKinds,
                hasThreshold = launchReached,
                snapshot = launchSnapshot,
            )
        }
        val remainingByKind = thresholds.associate { it.kind to it.remainingMillis }
        val snapshot = RuleDecisionSnapshot(
            appDailyRemainingMillis = remainingByKind[QuotaKind.APP_DAILY],
            appPerLaunchRemainingMillis = remainingByKind[QuotaKind.APP_PER_LAUNCH],
            groupDailyRemainingMillis = remainingByKind[QuotaKind.GROUP_DAILY]
                ?.takeIf { !rule.groupDailyUsagePending() || it == 0L },
            groupDailyUsagePending = rule.groupDailyUsagePending() && remainingByKind[QuotaKind.GROUP_DAILY] != 0L,
            availabilityKnown = !rule.groupDailyUsagePending() || remainingByKind[QuotaKind.GROUP_DAILY] == 0L,
            groupPerLaunchRemainingMillis = remainingByKind[QuotaKind.GROUP_PER_LAUNCH],
            grouped = rule.groupEnabled,
            dailyLaunchLimitReached = dailyLaunchBlocked(rule),
            dailyLaunchUsed = rule.dailyLaunchUsed.takeIf { rule.dailyLaunchLimitEnabled },
            dailyLaunchLimit = rule.dailyLaunchLimit.takeIf { rule.dailyLaunchLimitEnabled },
        )
        val earliest = thresholds.minBy { it.remainingMillis }
        val earliestRemaining = earliest.remainingMillis
        val reached = thresholds.filter { it.kind in snapshot.reachedKinds }
        val reachedLabels = reached.joinToString("、") { it.label }
        return ThresholdStatus(
            remainingMillis = earliest.remainingMillis,
            reached = earliest.remainingMillis == 0L,
            reachedLabels = reachedLabels,
            nextThresholdLabel = earliest.label,
            groupOnlyReached = reached.isNotEmpty() && reached.all(ThresholdRemaining::isGroup),
            reachedKinds = snapshot.reachedKinds,
            hasThreshold = true,
            snapshot = snapshot,
        )
    }

    private fun quotaRemainingMillis(
        limitMillis: Long,
        committedMillis: Long,
        activeMillis: Long,
    ): Long = QuotaBoundaryPolicy.normalizeRemainingMillis(
        UsageMath.remainingMillis(limitMillis, committedMillis, activeMillis),
    )

    private fun perLaunchRemainingMillis(limitMillis: Long, committedMillis: Long, activeMillis: Long): Long {
        val now = SystemClock.elapsedRealtime()
        val deadline = extensionGraceUntilElapsedMillis
        if (deadline <= 0L) return quotaRemainingMillis(limitMillis, committedMillis, activeMillis)
        val originalRemaining = quotaRemainingMillis(limitMillis, committedMillis, activeMillis)
        return maxOf(originalRemaining, (deadline - now).coerceAtLeast(0L))
    }

    private fun authoritativeGroupTodayUsedMillis(rule: HookRule): Long {
        if (!rule.groupDailyEnabled) return 0L
        val today = LocalDate.now().toString()
        val providerBase = rule.groupTodayUsedMillis
            .takeIf { rule.groupDayToken == today }
            ?.coerceAtLeast(0L)
            ?: 0L
        val nowElapsed = SystemClock.elapsedRealtime()
        val providerAdvanceStart = maxOf(
            rule.groupMeasuredAtElapsedMillis,
            foregroundStartedAt.takeIf { it != NOT_RUNNING } ?: nowElapsed,
        )
        val providerEstimate = safeAdd(
            providerBase,
            (nowElapsed - providerAdvanceStart).coerceAtLeast(0L),
        )
        val segmentEstimate = if (
            groupSegmentIdentity == rule.groupIdentity() &&
            groupSegmentBaselineDay == today
        ) {
            safeAdd(groupSegmentBaselineUsedMs, activeSegmentMillisForToday())
        } else {
            providerEstimate
        }
        return maxOf(providerEstimate, segmentEstimate)
    }

    private fun updateGroupSegmentBaseline(rule: HookRule) {
        groupSegmentIdentity = rule.groupIdentity()
        groupSegmentBaselineDay = rule.groupDayToken
        groupSegmentBaselineUsedMs = rule.groupTodayUsedMillis.coerceAtLeast(0L)
    }

    private fun HookRule.groupDailyUsagePending(): Boolean =
        groupDailyEnabled && (!groupUsageVerified || groupDayToken != LocalDate.now().toString() ||
            (SystemClock.elapsedRealtime() - groupMeasuredAtElapsedMillis) !in 0L..15_000L)

    private fun HookRule.groupIdentity(): String = "$groupId/$groupVersion/$groupMembershipRevision"

    private fun usageSummary(context: Context, rule: HookRule): String = buildList {
        if (rule.dailyEnabled) {
            add(
                "每日累计=${authoritativeDailyTotalMillis(context, rule, activeSegmentMillisForToday()) / 1000.0}s",
            )
        }
        if (rule.perLaunchEnabled || rule.groupPerLaunchEnabled) {
            add("单次累计=${perLaunchCommittedMs / 1000.0}s")
        }
        if (rule.groupDailyEnabled) {
            add("${rule.groupName}共享=${authoritativeGroupTodayUsedMillis(rule) / 1000.0}s")
        }
    }.joinToString("，")

    private fun writeDailyState(context: Context, rule: HookRule, usedMillis: Long) {
        val statePrefs = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        // After a clock rollback the stored day is the only one that may survive: writing the raw
        // current token would move the bucket backwards and skip the next real reset.
        val savedDay = DailyUsageStatePolicy.savedDayTokenAfter(
            statePrefs.getInt(KEY_DAY, -1),
            dayToken(),
        )
        statePrefs
            .edit()
            .putInt(KEY_DAY, savedDay)
            .putLong(KEY_VERSION, rule.version)
            .putLong(KEY_USED_MS, usedMillis.coerceAtLeast(0L))
            .commit()
    }

    /**
     * OEM background-start controls may reject both a cold provider start and an exported bound
     * service. A PIN tap is an explicit user action, so briefly opening Time Stop's transparent
     * bootstrap Activity is the reliable way to start its process and restore this configured
     * target's temporary provider grant.
     */
    private fun requestForegroundProviderAccessRecovery(
        activity: Activity,
        authGeneration: Long,
        callback: (Boolean, String) -> Unit,
    ) {
        parentAuthBootstrapPoll?.let(mainHandler::removeCallbacks)
        parentAuthBootstrapPoll = null
        val intent = Intent().apply {
            setClassName(BuildConfig.APPLICATION_ID, ParentAuthBootstrapActivity::class.java.name)
            putExtra(ParentAuthBootstrapActivity.EXTRA_TARGET_PACKAGE, packageName)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        val launched = runCatching {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, PARENT_AUTH_BOOTSTRAP_REQUEST_CODE)
        }
        if (launched.isFailure) {
            val error = launched.exceptionOrNull()
            callback(
                false,
                "activity_launch:${error?.javaClass?.simpleName.orEmpty().ifBlank { "unknown" }}",
            )
            return
        }
        diagnostic(
            activity,
            event = "RULE_PROVIDER_FOREGROUND_BOOTSTRAP_LAUNCHED",
            message = "reason=$parentAuthReason, task=target_task",
        )
        val startedAt = SystemClock.elapsedRealtime()
        var completed = false
        fun finish(recovered: Boolean, detail: String) {
            if (completed) return
            completed = true
            parentAuthBootstrapPoll = null
            if (recovered) providerFailureLogged = false
            callback(recovered, detail)
        }
        val poll = object : Runnable {
            override fun run() {
                if (
                    completed || authGeneration != parentAuthGeneration ||
                    !parentAuthPending
                ) return
                val providerReady = runCatching {
                    activity.contentResolver.call(
                        RuleContract.CONTENT_URI,
                        RuleContract.METHOD_GET_RULE,
                        packageName,
                        null,
                    )?.getBoolean(RuleContract.KEY_OK, false) == true
                }.getOrDefault(false)
                val targetResumed = !activity.isFinishing && !activity.isDestroyed &&
                    resumedActivities.contains(activity)
                if (providerReady && targetResumed) {
                    finish(true, "foreground_bootstrap_restored")
                    return
                }
                if (
                    SystemClock.elapsedRealtime() - startedAt <
                    PARENT_AUTH_BOOTSTRAP_TIMEOUT_MILLIS
                ) {
                    mainHandler.postDelayed(this, PARENT_AUTH_BOOTSTRAP_POLL_MILLIS)
                } else {
                    finish(
                        false,
                        if (providerReady) "target_not_resumed" else "provider_not_ready",
                    )
                }
            }
        }
        parentAuthBootstrapPoll = poll
        mainHandler.postDelayed(poll, PARENT_AUTH_BOOTSTRAP_POLL_MILLIS)
    }

    /**
     * A delay tap is also an explicit user action. On OEM builds that reject a cold bridge bind,
     * use the transparent manager Activity to restore the target's temporary URI grant, then let
     * the original tap retry its atomic quota claim exactly once.
     */
    private fun requestInteractiveProviderAccessRecovery(
        activity: Activity,
        callback: (Boolean, String) -> Unit,
    ) {
        val intent = Intent().apply {
            setClassName(BuildConfig.APPLICATION_ID, ParentAuthBootstrapActivity::class.java.name)
            putExtra(ParentAuthBootstrapActivity.EXTRA_TARGET_PACKAGE, packageName)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        val launched = runCatching {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, EXTENSION_BOOTSTRAP_REQUEST_CODE)
        }
        if (launched.isFailure) {
            callback(
                false,
                "activity_launch:${launched.exceptionOrNull()?.javaClass?.simpleName.orEmpty().ifBlank { "unknown" }}",
            )
            return
        }
        diagnostic(
            activity,
            event = "EXTENSION_PROVIDER_RECOVERY_LAUNCHED",
            message = "target=$packageName",
        )
        val startedAt = SystemClock.elapsedRealtime()
        var completed = false
        fun finish(recovered: Boolean, detail: String) {
            if (completed) return
            completed = true
            extensionBootstrapPoll = null
            if (recovered) providerFailureLogged = false
            callback(recovered, detail)
            if (activityHandoffPending && resumedActivities.isEmpty) {
                mainHandler.removeCallbacks(activityHandoffFinalize)
                mainHandler.post(activityHandoffFinalize)
            }
        }
        val poll = object : Runnable {
            override fun run() {
                if (completed) return
                val providerReady = runCatching {
                    activity.contentResolver.call(
                        RuleContract.CONTENT_URI,
                        RuleContract.METHOD_GET_RULE,
                        packageName,
                        null,
                    )?.getBoolean(RuleContract.KEY_OK, false) == true
                }.getOrDefault(false)
                val targetResumed = !activity.isFinishing && !activity.isDestroyed &&
                    resumedActivities.contains(activity)
                if (providerReady && targetResumed) {
                    finish(true, "interactive_bootstrap_restored")
                    return
                }
                if (SystemClock.elapsedRealtime() - startedAt < PARENT_AUTH_BOOTSTRAP_TIMEOUT_MILLIS) {
                    mainHandler.postDelayed(this, PARENT_AUTH_BOOTSTRAP_POLL_MILLIS)
                } else {
                    finish(false, if (providerReady) "target_not_resumed" else "provider_not_ready")
                }
            }
        }
        extensionBootstrapPoll?.let(mainHandler::removeCallbacks)
        extensionBootstrapPoll = poll
        mainHandler.postDelayed(poll, PARENT_AUTH_BOOTSTRAP_POLL_MILLIS)
    }

    /**
     * Android 11+ may hide an exported provider from a target process after reboot because the
     * older URI grant was temporary. Binding this explicit, command-free service establishes
     * package visibility long enough for the provider to re-offer a fresh temporary grant.
     */
    private fun requestProviderAccessRecovery(
        context: Context,
        force: Boolean,
        callback: ((Boolean, String) -> Unit)? = null,
    ) {
        callback?.let(providerBootstrapCallbacks::add)
        if (providerBootstrapInFlight) return
        val now = SystemClock.elapsedRealtime()
        if (
            !force && providerBootstrapLastAttemptElapsed != Long.MIN_VALUE &&
            now - providerBootstrapLastAttemptElapsed < PROVIDER_BOOTSTRAP_RETRY_MILLIS
        ) {
            finishProviderAccessRecovery(context.applicationContext, false, "throttled")
            return
        }
        providerBootstrapInFlight = true
        providerBootstrapLastAttemptElapsed = now
        val appContext = context.applicationContext
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (!isCurrentProviderAccessRecovery(this)) return
                logger.log("AppTimeLimiter: RULE_PROVIDER_ACCESS_BRIDGE package=$packageName process=$processName stage=connected")
                val connection = this
                providerBootstrapIo.execute {
                    val result = requestBridgeGrant(service)
                    mainHandler.post {
                        if (!isCurrentProviderAccessRecovery(connection)) return@post
                        val error = result.exceptionOrNull()
                        if (error != null) {
                            val detail = error.message.orEmpty().ifBlank { error.javaClass.simpleName }
                            finishProviderAccessRecovery(appContext, false, "ensure:${detail.take(120)}", connection)
                        } else {
                            providerFailureLogged = false
                            val detail = result.getOrThrow()
                            logger.log("AppTimeLimiter: RULE_PROVIDER_ACCESS_RECOVERED package=$packageName process=$processName $detail")
                            finishProviderAccessRecovery(appContext, true, detail, connection)
                        }
                    }
                }
            }

            private fun requestBridgeGrant(service: IBinder?): Result<String> =
                runCatching {
                    checkNotNull(service) { "missing_bridge_binder" }
                    val request = Parcel.obtain()
                    val reply = Parcel.obtain()
                    try {
                        request.writeInterfaceToken(RuleAccessBridgeService.DESCRIPTOR)
                        request.writeString(packageName)
                        check(
                            service.transact(
                                RuleAccessBridgeService.TRANSACTION_ENSURE_ACCESS,
                                request,
                                reply,
                                0,
                            ),
                        ) { "bridge_transaction_rejected" }
                        reply.readException()
                        val granted = reply.readInt() != 0
                        val detail = reply.readString().orEmpty()
                        check(granted) { detail.ifBlank { "bridge_grant_failed" } }
                        // Notify the actual caller now. Reading the Provider here can stall the
                        // bridge on the same cold authority that the gate is trying to reach.
                        detail.ifBlank { "temporary_grant_restored" }
                    } finally {
                        request.recycle()
                        reply.recycle()
                    }
                }

            override fun onServiceDisconnected(name: ComponentName?) {
                finishProviderAccessRecovery(appContext, false, "service_disconnected", this)
            }

            override fun onBindingDied(name: ComponentName?) {
                finishProviderAccessRecovery(appContext, false, "binding_died", this)
            }

            override fun onNullBinding(name: ComponentName?) {
                finishProviderAccessRecovery(appContext, false, "null_binding", this)
            }
        }
        providerBridgeConnection = connection
        val bound = runCatching {
            appContext.bindService(
                Intent().setClassName(
                    BuildConfig.APPLICATION_ID,
                    "${BuildConfig.APPLICATION_ID}.ipc.RuleAccessBridgeService",
                ),
                connection,
                Context.BIND_AUTO_CREATE,
            )
        }.getOrElse { error ->
            logger.log(
                "AppTimeLimiter: RULE_PROVIDER_ACCESS_RECOVERY_FAILED package=$packageName process=$processName stage=bind detail=${error.javaClass.simpleName}",
            )
            false
        }
        if (!bound) {
            finishProviderAccessRecovery(appContext, false, "bind_rejected")
            return
        }
        logger.log("AppTimeLimiter: RULE_PROVIDER_ACCESS_BRIDGE package=$packageName process=$processName stage=bind_accepted")
        val timeout = Runnable {
            finishProviderAccessRecovery(appContext, false, "timeout", connection)
        }
        providerBootstrapTimeout = timeout
        mainHandler.postDelayed(timeout, PROVIDER_BOOTSTRAP_TIMEOUT_MILLIS)
    }

    private fun finishProviderAccessRecovery(
        context: Context,
        recovered: Boolean,
        detail: String,
        expectedConnection: ServiceConnection? = null,
    ) {
        if (
            expectedConnection != null &&
            providerBridgeConnection !== expectedConnection
        ) return
        if (!recovered && providerBootstrapInFlight) {
            logger.log("AppTimeLimiter: RULE_PROVIDER_ACCESS_RECOVERY_FAILED package=$packageName process=$processName detail=$detail")
        }
        providerBootstrapTimeout?.let(mainHandler::removeCallbacks)
        providerBootstrapTimeout = null
        providerBridgeConnection?.let { connection ->
            runCatching { context.unbindService(connection) }
        }
        providerBridgeConnection = null
        providerBootstrapInFlight = false
        val callbacks = providerBootstrapCallbacks.toList()
        providerBootstrapCallbacks.clear()
        callbacks.forEach { callback -> runCatching { callback(recovered, detail) } }
    }

    private fun isCurrentProviderAccessRecovery(connection: ServiceConnection): Boolean =
        providerBootstrapInFlight && providerBridgeConnection === connection

    private fun ensureTimeEnvironmentReceiver(context: Context) {
        if (timeEnvironmentReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(
                    timeEnvironmentReceiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED,
                )
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(timeEnvironmentReceiver, filter)
            }
        }.onSuccess {
            timeEnvironmentReceiverRegistered = true
        }.onFailure {
            diagnostic(
                context,
                level = "WARN",
                event = "TIME_RECEIVER_REGISTER_FAILED",
                message = "error=${it.javaClass.simpleName}",
            )
        }
    }

    /**
     * Manual clock changes, timezone switches and date rollovers change which daily bucket and
     * which schedule window apply. Re-read the rule and re-evaluate the current foreground once;
     * never poll for them.
     */
    private fun onTimeEnvironmentChanged(action: String) {
        mainHandler.post {
            val activity = currentResumedActivity() ?: return@post
            diagnostic(
                activity,
                event = "TIME_ENVIRONMENT_CHANGED",
                message = "action=$action",
            )
            // Split the open segment at the new day first; processResumedActivity re-reads the rule
            // itself, so an extra readRule here would only cost one more IPC round trip.
            checkMidnightRollover()
            processResumedActivity(activity, true, activity, false)
        }
    }

    private fun readRule(
        context: Context, reloadFallback: Boolean, requireProvider: Boolean = false, providerSnapshot: Bundle? = null,
        recheckOnWarmEntry: Boolean = false,
    ): HookRule {
        if (reloadFallback) preferences.reload()
        val mirror = readXSharedRule()
        val routeHint = mirror ?: lastLoadedRule ?: if (BuildConfig.MODERN_XPOSED_ENABLED) readCachedRule(context) else null
        val personalOffline = !requireProvider && BuildConfig.MODERN_XPOSED_ENABLED &&
            routeHint?.let { !it.groupEnabled && !it.dailyLaunchLimitEnabled &&
                !(it.preOpenWaitEnabled && it.preOpenWaitEscalationEnabled) } != false
        // A hooked process can survive a task close and a change to its LSPosed scope. Its
        // remote preferences may still show the old rule. Reuse a live client for a rule read
        // on warm entry, without opening a Provider connection on the cold/app-offline path.
        val warmStatsClient = statsProviderClient.takeIf {
            recheckOnWarmEntry && personalOffline && existingRuleClient == null
        }
        val noConnectedClient = providerSnapshot == null && personalOffline &&
            existingRuleClient == null && warmStatsClient == null
        val providerAttempt = runCatching {
            providerSnapshot ?: if (personalOffline) {
                if (warmStatsClient != null) {
                    try {
                        warmStatsClient.call(RuleContract.METHOD_GET_RULE, packageName, null)
                    } catch (failure: android.os.RemoteException) {
                        if (statsProviderClient === warmStatsClient) statsProviderClient = null
                        runCatching { warmStatsClient.close() }
                        throw failure
                    }
                } else {
                    callConnected(RuleContract.METHOD_GET_RULE, null)
                }
            } else {
                context.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_GET_RULE, packageName, null)
            }
        }
        providerAttempt.getOrNull()
            ?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
            ?.let { result ->
            // `-1` means the provider could not measure today's launches. Keep it out of the
            // "limit reached" decision instead of letting `coerceAtLeast(0)` turn it into "zero
            // launches so far", which used to read as an open gate.
            val providerLaunchUsed = result.getInt(RuleContract.KEY_DAILY_LAUNCH_USED, -1)
            val providerLaunchLimit = result.getInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, 5).coerceIn(1, 50)
            val providerLaunchEnabled = result.getBoolean(RuleContract.KEY_DAILY_LAUNCH_LIMIT_ENABLED, false)
            val providerLaunchUnknown = providerLaunchUsed < 0
            if (providerLaunchUnknown && providerLaunchEnabled && dailyLaunchUnknownLoggedPackages.add(packageName)) {
                diagnostic(
                    context,
                    level = "WARN",
                    event = "DAILY_LAUNCH_UNKNOWN",
                    message = "source=provider;package=$packageName;surface=rule_read",
                )
            }
            val rule = HookRule(
                protectionMode = ProtectionModePolicy.parse(
                    storedValue = result.getString(RuleContract.KEY_PROTECTION_MODE),
                    legacyNonRootEnabled = false,
                    legacyShizukuEnabled = false,
                ),
                protectionModeGeneration = result.getLong(
                    RuleContract.KEY_PROTECTION_MODE_GENERATION,
                    RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION,
                ).coerceAtLeast(RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION),
                childLockEnabled = result.getBoolean(
                    RuleContract.KEY_CHILD_LOCK_ENABLED,
                    false,
                ),
                enabled = result.getBoolean(RuleContract.KEY_ENABLED, false),
                sessionPlanningEnabled = result.getBoolean(
                    RuleContract.KEY_SESSION_PLANNING_ENABLED,
                    false,
                ),
                preOpenWaitEnabled = result.getBoolean(RuleContract.KEY_PRE_OPEN_WAIT_ENABLED, false),
                preOpenWaitSeconds = result.getLong(RuleContract.KEY_PRE_OPEN_WAIT_SECONDS, 0L).coerceIn(0L, 300L),
                preOpenWaitEscalationEnabled = result.getBoolean(RuleContract.KEY_PRE_OPEN_WAIT_ESCALATION_ENABLED, false),
                preOpenWaitStepSeconds = result.getLong(RuleContract.KEY_PRE_OPEN_WAIT_STEP_SECONDS, 5L).coerceIn(0L, 300L),
                preOpenWaitMaxSeconds = result.getLong(RuleContract.KEY_PRE_OPEN_WAIT_MAX_SECONDS, 60L).coerceIn(0L, 300L),
                preOpenSkipAllowed = result.getBoolean(RuleContract.KEY_PRE_OPEN_SKIP_ALLOWED, true),
                dailyLaunchLimitEnabled = result.getBoolean(RuleContract.KEY_DAILY_LAUNCH_LIMIT_ENABLED, false),
                dailyLaunchLimit = providerLaunchLimit,
                dailyLaunchUsed = com.liuml.apptimelimiter.core.DailyLaunchCountPolicy
                    .displayUsed(providerLaunchUsed, 0),
                dailyLaunchLimitReached = com.liuml.apptimelimiter.core.DailyLaunchCountPolicy
                    .reached(providerLaunchEnabled, providerLaunchUsed, providerLaunchLimit),
                dailyEnabled = result.getBoolean(RuleContract.KEY_DAILY_ENABLED, false),
                dailyReductionPlan = com.liuml.apptimelimiter.core.DailyReductionPolicy.decode(result.getString("daily_reduction")),
                dailyLimitMillis = result.getLong(
                    RuleContract.KEY_DAILY_LIMIT_SECONDS,
                    RuleRepository.DEFAULT_LIMIT_SECONDS,
                ).coerceIn(
                    RuleRepository.MIN_LIMIT_SECONDS,
                    RuleRepository.MAX_LIMIT_SECONDS,
                ) * 1000L,
                systemTodayUsedMillis = result.getLong(
                    RuleContract.KEY_SYSTEM_TODAY_USED_MS,
                    -1L,
                ),
                systemUsageMeasuredAtElapsedMillis = result.getLong(
                    RuleContract.KEY_SYSTEM_USAGE_MEASURED_AT_ELAPSED_MS,
                    SystemClock.elapsedRealtime(),
                ),
                systemUsagePending = result.getBoolean(
                    RuleContract.KEY_SYSTEM_USAGE_PENDING,
                    false,
                ),
                groupEnabled = result.getBoolean(RuleContract.KEY_GROUP_ENABLED, false),
                groupId = result.getString(RuleContract.KEY_GROUP_ID).orEmpty(),
                groupName = result.getString(RuleContract.KEY_GROUP_NAME).orEmpty(),
                groupDailyEnabled = result.getBoolean(
                    RuleContract.KEY_GROUP_DAILY_ENABLED,
                    // Provider versions before group multi-rule support only exposed a daily quota.
                    result.getBoolean(RuleContract.KEY_GROUP_ENABLED, false),
                ),
                groupDailyLimitMillis = result.getLong(
                    RuleContract.KEY_GROUP_DAILY_LIMIT_SECONDS,
                    RuleRepository.DEFAULT_GROUP_LIMIT_SECONDS,
                ).coerceIn(
                    RuleRepository.MIN_LIMIT_SECONDS,
                    RuleRepository.MAX_LIMIT_SECONDS,
                ) * 1000L,
                groupTodayUsedMillis = result.getLong(
                    RuleContract.KEY_GROUP_TODAY_USED_MS,
                    -1L,
                ),
                groupVersion = result.getLong(RuleContract.KEY_GROUP_VERSION, 0L),
                groupDayToken = result.getString(RuleContract.KEY_GROUP_DAY_TOKEN).orEmpty(),
                groupUsageVerified = result.getBoolean(RuleContract.KEY_GROUP_USAGE_VERIFIED),
                groupMeasuredAtElapsedMillis = result.getLong(
                    RuleContract.KEY_GROUP_MEASURED_AT_ELAPSED_MS,
                    SystemClock.elapsedRealtime(),
                ),
                groupPerLaunchEnabled = result.getBoolean(
                    RuleContract.KEY_GROUP_PER_LAUNCH_ENABLED,
                    false,
                ),
                groupPerLaunchLimitMillis = result.getLong(
                    RuleContract.KEY_GROUP_PER_LAUNCH_LIMIT_SECONDS,
                    RuleRepository.DEFAULT_LIMIT_SECONDS,
                ).coerceIn(
                    RuleRepository.MIN_LIMIT_SECONDS,
                    RuleRepository.MAX_LIMIT_SECONDS,
                ) * 1000L,
                groupScheduleEnabled = result.getBoolean(
                    RuleContract.KEY_GROUP_SCHEDULE_ENABLED,
                    false,
                ),
                groupScheduleMode = result.getString(RuleContract.KEY_GROUP_SCHEDULE_MODE)
                    ?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                    ?: ScheduleMode.BLOCK_DURING,
                groupScheduleWindows = ScheduleCodec.decode(
                    result.getString(RuleContract.KEY_GROUP_SCHEDULE_WINDOWS),
                ),
                groupCooldownEnabled = result.getBoolean(
                    RuleContract.KEY_GROUP_COOLDOWN_ENABLED,
                    false,
                ),
                groupCooldownMillis = result.getLong(
                    RuleContract.KEY_GROUP_COOLDOWN_SECONDS,
                    RuleRepository.DEFAULT_COOLDOWN_SECONDS,
                ).coerceIn(
                    RuleRepository.MIN_COOLDOWN_SECONDS,
                    RuleRepository.MAX_COOLDOWN_SECONDS,
                ) * 1000L,
                groupCooldownStartedAtMillis = result.getLong(
                    RuleContract.KEY_GROUP_COOLDOWN_STARTED_AT_MS,
                    0L,
                ),
                groupCooldownEndsAtMillis = result.getLong(
                    RuleContract.KEY_GROUP_COOLDOWN_ENDS_AT_MS,
                    0L,
                ),
                groupCooldownIncidentId = result.getString(
                    RuleContract.KEY_GROUP_COOLDOWN_INCIDENT_ID,
                ).orEmpty(),
                groupCooldownEndsAtElapsedMillis = result.getLong("group_cooldown_ends_elapsed_ms", 0L),
                groupCooldownBootCount = result.getInt("group_cooldown_boot_count", -1),
                groupCooldownSourcePackage = result.getString(
                    RuleContract.KEY_GROUP_COOLDOWN_SOURCE_PACKAGE,
                ).orEmpty(),
                perLaunchEnabled = result.getBoolean(RuleContract.KEY_PER_LAUNCH_ENABLED, false),
                perLaunchLimitMillis = result.getLong(
                    RuleContract.KEY_PER_LAUNCH_LIMIT_SECONDS,
                    RuleRepository.DEFAULT_LIMIT_SECONDS,
                ).coerceIn(
                    RuleRepository.MIN_LIMIT_SECONDS,
                    RuleRepository.MAX_LIMIT_SECONDS,
                ) * 1000L,
                scheduleEnabled = result.getBoolean(RuleContract.KEY_SCHEDULE_ENABLED, false),
                scheduleMode = result.getString(RuleContract.KEY_SCHEDULE_MODE)
                    ?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                    ?: ScheduleMode.BLOCK_DURING,
                scheduleWindows = ScheduleCodec.decode(
                    result.getString(RuleContract.KEY_SCHEDULE_WINDOWS),
                ),
                cooldownEnabled = result.getBoolean(RuleContract.KEY_COOLDOWN_ENABLED, false),
                cooldownMillis = result.getLong(
                    RuleContract.KEY_COOLDOWN_SECONDS,
                    RuleRepository.DEFAULT_COOLDOWN_SECONDS,
                ).coerceIn(
                    RuleRepository.MIN_COOLDOWN_SECONDS,
                    RuleRepository.MAX_COOLDOWN_SECONDS,
                ) * 1000L,
                version = result.getLong(RuleContract.KEY_VERSION, 0L),
                runtimeRevision = result.getLong(
                    RuleContract.KEY_RUNTIME_REVISION,
                    RuntimeChangePolicy.UNKNOWN_REVISION,
                ),
                groupRuntimeRevision = result.getLong(RuleContract.KEY_GROUP_RUNTIME_REVISION, 0L),
                groupMembershipRevision = result.getLong(
                    RuleContract.KEY_GROUP_MEMBERSHIP_REVISION,
                    0L,
                ),
                exitWarningEnabled = result.getBoolean(RuleContract.KEY_EXIT_WARNING_ENABLED, true),
                sessionReplan = SessionReplanPolicy.Setting(
                    result.getBoolean(RuleContract.KEY_SESSION_REPLAN_ENABLED, true),
                    result.getLong(RuleContract.KEY_SESSION_REPLAN_REVISION, 0L),
                ),
                fullScreenExitWarningEnabled = result.getBoolean(
                    RuleContract.KEY_FULL_SCREEN_EXIT_WARNING_ENABLED,
                    false,
                ),
                exitWarningVibrationEnabled = result.getBoolean(
                    RuleContract.KEY_EXIT_WARNING_VIBRATION_ENABLED,
                    false,
                ),
                usageMilestoneReminderEnabled = result.getBoolean(
                    RuleContract.KEY_USAGE_MILESTONE_REMINDER_ENABLED,
                    false,
                ),
                languageMode = result.getString(RuleContract.KEY_LANGUAGE_MODE)
                    ?.let { runCatching { AppLanguageMode.valueOf(it) }.getOrNull() }
                    ?: AppLanguageMode.SYSTEM,
                themeMode = result.getString(RuleContract.KEY_THEME_MODE)
                    ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                    ?: AppThemeMode.SYSTEM,
                themeColor = ThemeColorPolicy.parse(
                    result.getString(RuleContract.KEY_THEME_COLOR),
                ),
                timeQuotesEnabled = result.getBoolean(
                    RuleContract.KEY_TIME_QUOTES_ENABLED,
                    true,
                ),
                builtInTimeQuotesEnabled = result.getBoolean(
                    RuleContract.KEY_BUILT_IN_TIME_QUOTES_ENABLED,
                    true,
                ),
                customTimeQuotes = TimeQuotePolicy.parseCustomQuotes(
                    result.getString(RuleContract.KEY_CUSTOM_TIME_QUOTES).orEmpty(),
                ),
                extensionCapability = result.takeIf { it.containsKey(RuleContract.KEY_EXTENSION_ENABLED) }
                    ?.getBoolean(RuleContract.KEY_EXTENSION_ENABLED),
                extensionMillis = result.getLong(
                    RuleContract.KEY_EXTENSION_SECONDS,
                    RuleRepository.DEFAULT_EXTENSION_SECONDS,
                ).coerceIn(
                    RuleRepository.MIN_EXTENSION_SECONDS,
                    RuleRepository.MAX_EXTENSION_SECONDS,
                ) * 1000L,
                extensionDailyLimit = result.getInt(
                    RuleContract.KEY_EXTENSION_DAILY_LIMIT,
                    ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT,
                ).coerceIn(1, ExtensionQuotaPolicy.MAX_DAILY_LIMIT),
                extensionSessionLimit = result.getInt(
                    RuleContract.KEY_EXTENSION_SESSION_LIMIT,
                    ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
                ).coerceIn(1, ExtensionQuotaPolicy.MAX_SESSION_LIMIT),
                extensionFreeDailyLimit = result.getInt(
                    RuleContract.KEY_EXTENSION_FREE_DAILY_LIMIT,
                    ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT,
                ).coerceIn(0, ExtensionQuotaPolicy.MAX_FREE_DAILY_LIMIT),
                extensionRemainingCount = result.getInt(
                    RuleContract.KEY_EXTENSION_REMAINING_COUNT,
                    ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT,
                ).coerceAtLeast(0),
                limitEnforcementMode = LimitEnforcementPolicy.parseMode(
                    result.getString(RuleContract.KEY_LIMIT_ENFORCEMENT_MODE),
                ),
                rootEnhancementEnabled = result.getBoolean(
                    RuleContract.KEY_ROOT_ENHANCEMENT_ENABLED,
                    false,
                ),
                diagnosticsEnabled = result.getBoolean(RuleContract.KEY_DIAGNOSTICS_ENABLED, true),
                pomodoroBlocked = result.getBoolean(RuleContract.KEY_POMODORO_BLOCKED, false),
                pomodoroSnapshot = com.liuml.apptimelimiter.ipc.PomodoroSnapshotCodec.decode(
                    result.getString(RuleContract.KEY_POMODORO_SNAPSHOT), packageName)?.copy(
                        snapshotConfirmedElapsed = SystemClock.elapsedRealtime(),
                        snapshotConfirmedBoot = runCatching { android.provider.Settings.Global.getInt(
                            context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)),
                controlPresentation = runCatching { com.liuml.apptimelimiter.core.ControlPresentation.valueOf(
                    result.getString("control_presentation").orEmpty()) }.getOrDefault(
                        com.liuml.apptimelimiter.core.ControlPresentation.EXTERNAL_COMPAT),
                usageStatsEnabled = result.getBoolean(RuleContract.KEY_USAGE_STATS_ENABLED, true),
                rulesetGeneration = result.getLong(
                    RuleContract.KEY_RULESET_GENERATION,
                    0L,
                ),
                source = "provider",
            )
            diagnosticsEnabled = rule.diagnosticsEnabled
            val effectiveRule = advanceDailyReduction(context, rule).copy(
                sessionReplan = selectSessionReplan(rule, mirror, readCachedRule(context)),
            )
            cacheRule(context, effectiveRule)
            lastLoadedRule = effectiveRule
            return effectiveRule
        }

        providerAttempt.exceptionOrNull()?.takeUnless { personalOffline || unifiedGate?.active == true }?.let {
            requestProviderAccessRecovery(context, force = false) { recovered, detail ->
                if (!recovered) return@requestProviderAccessRecovery
                if (unifiedGate?.active == true) return@requestProviderAccessRecovery
                val activity = activeActivity.get()?.takeIf { current ->
                    !current.isFinishing &&
                        !current.isDestroyed &&
                        resumedActivities.contains(current)
                } ?: return@requestProviderAccessRecovery
                diagnostic(
                    activity,
                    event = "RULE_PROVIDER_RECOVERY_RECHECK",
                    message = "Provider 通道恢复后立即重读规则；detail=${detail.take(80)}",
                )
                processResumedActivity(
                    activity = activity,
                    processWasForeground = true,
                    previousActivity = activity,
                    resumedDuringHandoff = false,
                )
            }
        }
        if (!providerFailureLogged) {
            providerFailureLogged = true
            val detail = providerAttempt.exceptionOrNull()?.let {
                "${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}"
            } ?: providerAttempt.getOrNull()?.getString(RuleContract.KEY_MESSAGE).orEmpty()
                .ifBlank { if (noConnectedClient) "no_connected_client" else "empty_or_denied" }
            logger.log(
                "AppTimeLimiter: PROVIDER_UNAVAILABLE package=$packageName process=$processName detail=$detail fallback=XSharedPreferences/local_cache",
            )
        }
        val rawSharedRule = mirror
        val cachedRule = readCachedRule(context)
        val sharedRule = if (
            rawSharedRule?.groupEnabled == true &&
            cachedRule?.groupEnabled == true &&
            rawSharedRule.groupIdentity() == cachedRule.groupIdentity()
        ) {
            val cooldownRule = if (
                RuleSnapshotSelectionPolicy.shouldUseSharedCooldown(
                    sharedEndsAtMillis = rawSharedRule.groupCooldownEndsAtMillis,
                    cachedEndsAtMillis = cachedRule.groupCooldownEndsAtMillis,
                )
            ) {
                rawSharedRule
            } else {
                cachedRule
            }
            rawSharedRule.copy(
                groupTodayUsedMillis = cachedRule.groupTodayUsedMillis,
                groupDayToken = cachedRule.groupDayToken,
                groupMeasuredAtElapsedMillis = cachedRule.groupMeasuredAtElapsedMillis,
                groupCooldownStartedAtMillis = cooldownRule.groupCooldownStartedAtMillis,
                groupCooldownEndsAtMillis = cooldownRule.groupCooldownEndsAtMillis,
                groupCooldownEndsAtElapsedMillis = cooldownRule.groupCooldownEndsAtElapsedMillis,
                groupCooldownBootCount = cooldownRule.groupCooldownBootCount,
                groupCooldownIncidentId = cooldownRule.groupCooldownIncidentId,
                groupCooldownSourcePackage = cooldownRule.groupCooldownSourcePackage,
            )
        } else {
            rawSharedRule
        }
        val rule = when {
            sharedRule != null && RuleSnapshotSelectionPolicy.shouldUseShared(
                sharedGeneration = sharedRule.rulesetGeneration,
                sharedVersion = sharedRule.version,
                cachedGeneration = cachedRule?.rulesetGeneration,
                cachedVersion = cachedRule?.version,
            ) -> {
                sharedRule
            }
            cachedRule != null -> cachedRule
            else -> unavailableRule().also {
                // All three sources are gone: fail open (no restriction) but leave a trace so the
                // missing channel is diagnosable instead of silently looking like "no rule".
                diagnostic(
                    context,
                    level = "WARN",
                    event = "RULE_FAIL_OPEN",
                    message = "source=unavailable; cached=false; shared=false",
                )
            }
        }
        diagnosticsEnabled = rule.diagnosticsEnabled
        val effectiveRule = advanceDailyReduction(context, rule).let { current ->
            val previous = lastLoadedRule ?: cachedRule
            if (current.pomodoroSnapshot == null && previous != null &&
                previous.rulesetGeneration == current.rulesetGeneration &&
                previous.version == current.version && previous.groupId == current.groupId &&
                previous.groupVersion == current.groupVersion &&
                previous.protectionModeGeneration == current.protectionModeGeneration) {
                current.copy(pomodoroSnapshot = previous.pomodoroSnapshot)
            } else current
        }.copy(sessionReplan = selectSessionReplan(rawSharedRule, cachedRule))
        lastLoadedRule = effectiveRule
        // Never persist a degraded placeholder: "enabled = false" written here would outlive the
        // outage and turn into a silent cache hit once the authority is reachable again.
        if (effectiveRule.isDegradedSnapshot()) {
            diagnostic(
                context,
                level = "WARN",
                event = "RULE_CACHE_SKIPPED",
                message = "source=${effectiveRule.source}",
            )
        } else {
            cacheRule(context, effectiveRule)
        }
        return effectiveRule
    }

    private fun selectSessionReplan(vararg rules: HookRule?): SessionReplanPolicy.Setting? {
        val snapshots = rules.filterNotNull().filterNot { it.isDegradedSnapshot() }.map { it.sessionReplan }
        if (snapshots.none { it != null }) return null
        return SessionReplanPolicy.newest(lastLoadedRule?.sessionReplan, *snapshots.toTypedArray())
    }

    private fun HookRule.isDegradedSnapshot(): Boolean =
        source == "unavailable" || source == "xsharedpreferences_reset"

    private fun readXSharedRule(): HookRule? {
        val prefix = "rule.$packageName."
        val rulesetGeneration = preferences.getLong(
            RuleRepository.KEY_RULESET_GENERATION,
            0L,
        )
        val storedVersion = preferences.getLong("${prefix}version", Long.MIN_VALUE)
        val membershipVersion = preferences.getLong(
            "${RuleRepository.KEY_PACKAGE_GROUP_VERSION_PREFIX}$packageName",
            Long.MIN_VALUE,
        )
        val groupId = preferences.getString(
            "${RuleRepository.KEY_PACKAGE_GROUP_PREFIX}$packageName",
            "",
        ).orEmpty()
        val groupPrefix = "group.$groupId."
        val groupMembers = if (groupId.isBlank()) {
            emptySet()
        } else {
            preferences.getStringSet("${groupPrefix}packages", emptySet()).orEmpty()
        }
        val groupAssigned = groupId.isNotBlank() && packageName in groupMembers
        val groupEnabled = groupAssigned &&
            preferences.getBoolean("${groupPrefix}enabled", false)
        val groupDailyEnabled = groupEnabled &&
            preferences.getBoolean("${groupPrefix}daily_enabled", true)
        if (storedVersion == Long.MIN_VALUE && membershipVersion == Long.MIN_VALUE && !groupAssigned) {
            return if (rulesetGeneration > 0L) {
                unavailableRule(
                    rulesetGeneration = rulesetGeneration,
                    source = "xsharedpreferences_reset",
                )
            } else {
                null
            }
        }
        val version = storedVersion.takeIf { it != Long.MIN_VALUE } ?: 0L
        val legacyEnabled = preferences.getBoolean("${prefix}enabled", false)
        val legacyLimitSeconds = preferences.getLong(
            "${prefix}limit_seconds",
            RuleRepository.DEFAULT_LIMIT_SECONDS,
        )
        val legacyDaily = preferences.getString("${prefix}mode", "DAILY") == "DAILY"
        val dailyLimitSeconds = preferences.getLong("${prefix}daily_limit_seconds", -1L)
        val perLaunchLimitSeconds = preferences.getLong("${prefix}per_launch_limit_seconds", -1L)
        val hasDualThresholdRule = dailyLimitSeconds >= 0L || perLaunchLimitSeconds >= 0L
        val rawDailyEnabled = if (hasDualThresholdRule) {
            preferences.getBoolean("${prefix}daily_enabled", false)
        } else {
            legacyEnabled && legacyDaily
        }
        val rawPerLaunchEnabled = if (hasDualThresholdRule) {
            preferences.getBoolean("${prefix}per_launch_enabled", false)
        } else {
            legacyEnabled && !legacyDaily
        }
        val rawScheduleEnabled = preferences.getBoolean("${prefix}schedule_enabled", false)
        val dailyEnabled = !groupAssigned && rawDailyEnabled
        val perLaunchEnabled = !groupAssigned && rawPerLaunchEnabled
        val scheduleEnabled = !groupAssigned && rawScheduleEnabled
        val groupPerLaunchEnabled = groupEnabled &&
            preferences.getBoolean("${groupPrefix}per_launch_enabled", false)
        // XSharedPreferences synchronizes reload and its reads on this instance.
        // Keep both default probes on the same loaded snapshot.
        val extensionCapability = synchronized(preferences) {
            MirrorFieldPolicy.readPlanExtensionCapability(packageName, preferences::getBoolean)
        }
        return HookRule(
            protectionMode = ProtectionModePolicy.parse(
                storedValue = preferences.getString(RuleRepository.KEY_PROTECTION_MODE, null),
                legacyNonRootEnabled = preferences.getBoolean(
                    RuleRepository.KEY_NON_ROOT_PROTECTION_ENABLED,
                    false,
                ),
                legacyShizukuEnabled = preferences.getBoolean(
                    RuleRepository.KEY_SHIZUKU_ENHANCEMENT_ENABLED,
                    false,
                ),
            ),
            protectionModeGeneration = preferences.getLong(
                RuleRepository.KEY_PROTECTION_MODE_GENERATION,
                RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION,
            ).coerceAtLeast(RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION),
            childLockEnabled = preferences.getBoolean(
                RuleRepository.KEY_CHILD_LOCK_ENABLED,
                false,
            ),
            enabled = if (groupAssigned) {
                groupEnabled
            } else {
                legacyEnabled && (dailyEnabled || perLaunchEnabled || scheduleEnabled ||
                    preferences.getBoolean("${prefix}session_planning_enabled", false) ||
                    preferences.getBoolean("${prefix}pre_open_wait_enabled", false) ||
                    preferences.getBoolean("${prefix}daily_launch_limit_enabled", false))
            },
            sessionPlanningEnabled = !groupAssigned && preferences.getBoolean(
                "${prefix}session_planning_enabled",
                false,
            ),
            preOpenWaitEnabled = preferences.getBoolean("${if (groupAssigned) groupPrefix else prefix}pre_open_wait_enabled", false),
            preOpenWaitSeconds = preferences.getLong("${if (groupAssigned) groupPrefix else prefix}pre_open_wait_seconds", 0L).coerceIn(0L, 300L),
            preOpenWaitEscalationEnabled = preferences.getBoolean("${if (groupAssigned) groupPrefix else prefix}pre_open_wait_escalation_enabled", false),
            preOpenWaitStepSeconds = preferences.getLong("${if (groupAssigned) groupPrefix else prefix}pre_open_wait_step_seconds", 5L).coerceIn(0L, 300L),
            preOpenWaitMaxSeconds = preferences.getLong("${if (groupAssigned) groupPrefix else prefix}pre_open_wait_max_seconds", 60L).coerceIn(0L, 300L),
            preOpenSkipAllowed = preferences.getBoolean("${if (groupAssigned) groupPrefix else prefix}pre_open_skip_allowed", true),
            dailyLaunchLimitEnabled = !groupAssigned && preferences.getBoolean("${prefix}daily_launch_limit_enabled", false),
            dailyLaunchLimit = preferences.getInt("${prefix}daily_launch_limit", 5).coerceIn(1, 50),
            dailyEnabled = dailyEnabled,
            dailyReductionPlan = com.liuml.apptimelimiter.core.DailyReductionPolicy.decode(preferences.getString("${prefix}daily_reduction", null)),
            dailyLimitMillis = (if (dailyLimitSeconds >= 0L) dailyLimitSeconds else legacyLimitSeconds)
                .coerceIn(
                    RuleRepository.MIN_LIMIT_SECONDS,
                    RuleRepository.MAX_LIMIT_SECONDS,
                ) * 1000L,
            systemTodayUsedMillis = -1L,
            systemUsageMeasuredAtElapsedMillis = SystemClock.elapsedRealtime(),
            systemUsagePending = false,
            groupEnabled = groupEnabled,
            groupId = groupId.takeIf { groupAssigned }.orEmpty(),
            groupName = preferences.getString("${groupPrefix}name", "").orEmpty(),
            groupDailyEnabled = groupDailyEnabled,
            groupDailyLimitMillis = preferences.getLong(
                "${groupPrefix}daily_limit_seconds",
                RuleRepository.DEFAULT_GROUP_LIMIT_SECONDS,
            ).coerceIn(
                RuleRepository.MIN_LIMIT_SECONDS,
                RuleRepository.MAX_LIMIT_SECONDS,
            ) * 1000L,
            groupTodayUsedMillis = -1L,
            groupVersion = if (groupEnabled) {
                preferences.getLong("${groupPrefix}version", membershipVersion.coerceAtLeast(0L))
            } else {
                // Membership edits remain evidence that the mirror has a record. They do not
                // constitute a group quota version for an ungrouped or inactive rule.
                0L
            },
            groupDayToken = LocalDate.now().toString(),
            groupMeasuredAtElapsedMillis = SystemClock.elapsedRealtime(),
            groupPerLaunchEnabled = groupPerLaunchEnabled,
            groupPerLaunchLimitMillis = preferences.getLong(
                "${groupPrefix}per_launch_limit_seconds",
                RuleRepository.DEFAULT_LIMIT_SECONDS,
            ).coerceIn(
                RuleRepository.MIN_LIMIT_SECONDS,
                RuleRepository.MAX_LIMIT_SECONDS,
            ) * 1000L,
            groupScheduleEnabled = groupEnabled &&
                preferences.getBoolean("${groupPrefix}schedule_enabled", false),
            groupScheduleMode = preferences.getString(
                "${groupPrefix}schedule_mode",
                ScheduleMode.BLOCK_DURING.name,
            )?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                ?: ScheduleMode.BLOCK_DURING,
            groupScheduleWindows = ScheduleCodec.decode(
                preferences.getString("${groupPrefix}schedule_windows", null),
            ),
            groupCooldownEnabled = groupEnabled &&
                (groupDailyEnabled || groupPerLaunchEnabled) &&
                preferences.getBoolean("${groupPrefix}cooldown_enabled", false),
            groupCooldownMillis = preferences.getLong(
                "${groupPrefix}cooldown_seconds",
                RuleRepository.DEFAULT_COOLDOWN_SECONDS,
            ).coerceIn(
                RuleRepository.MIN_COOLDOWN_SECONDS,
                RuleRepository.MAX_COOLDOWN_SECONDS,
            ) * 1000L,
            groupCooldownStartedAtMillis = preferences.getLong(
                "${groupPrefix}runtime_cooldown_started_at",
                0L,
            ),
            groupCooldownEndsAtMillis = preferences.getLong(
                "${groupPrefix}runtime_cooldown_ends_at",
                0L,
            ),
            groupCooldownIncidentId = preferences.getString(
                "${groupPrefix}runtime_cooldown_incident",
                "",
            ).orEmpty(),
            groupCooldownEndsAtElapsedMillis = preferences.getLong("${groupPrefix}runtime_cooldown_ends_elapsed_at", 0L),
            groupCooldownBootCount = preferences.getInt("${groupPrefix}runtime_cooldown_boot_count", -1),
            groupCooldownSourcePackage = preferences.getString(
                "${groupPrefix}runtime_cooldown_source_package",
                "",
            ).orEmpty(),
            perLaunchEnabled = perLaunchEnabled,
            perLaunchLimitMillis = (if (perLaunchLimitSeconds >= 0L) {
                perLaunchLimitSeconds
            } else {
                legacyLimitSeconds
            }).coerceIn(
                RuleRepository.MIN_LIMIT_SECONDS,
                RuleRepository.MAX_LIMIT_SECONDS,
            ) * 1000L,
            scheduleEnabled = scheduleEnabled,
            scheduleMode = preferences.getString(
                "${prefix}schedule_mode",
                ScheduleMode.BLOCK_DURING.name,
            )?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                ?: ScheduleMode.BLOCK_DURING,
            scheduleWindows = ScheduleCodec.decode(
                preferences.getString("${prefix}schedule_windows", null),
            ),
            cooldownEnabled = !groupAssigned &&
                (dailyEnabled || perLaunchEnabled) &&
                preferences.getBoolean("${prefix}cooldown_enabled", false),
            cooldownMillis = preferences.getLong(
                "${prefix}cooldown_seconds",
                RuleRepository.DEFAULT_COOLDOWN_SECONDS,
            ).coerceIn(
                RuleRepository.MIN_COOLDOWN_SECONDS,
                RuleRepository.MAX_COOLDOWN_SECONDS,
            ) * 1000L,
            version = version,
            runtimeRevision = preferences.getLong(
                "${prefix}${RuleContract.KEY_RUNTIME_REVISION}",
                RuntimeChangePolicy.UNKNOWN_REVISION,
            ),
            groupRuntimeRevision = if (groupAssigned) {
                preferences.getLong("${groupPrefix}${RuleContract.KEY_GROUP_RUNTIME_REVISION}", 0L)
            } else {
                0L
            },
            groupMembershipRevision = if (groupAssigned) {
                preferences.getLong(
                    "${groupPrefix}${RuleContract.KEY_GROUP_MEMBERSHIP_REVISION}",
                    0L,
                )
            } else {
                0L
            },
            exitWarningEnabled = preferences.getBoolean(RuleRepository.KEY_EXIT_WARNING_ENABLED, true),
            sessionReplan = runCatching { preferences.readSessionReplan() }.getOrNull(),
            fullScreenExitWarningEnabled = preferences.getBoolean(
                RuleRepository.KEY_FULL_SCREEN_EXIT_WARNING_ENABLED,
                false,
            ),
            exitWarningVibrationEnabled = preferences.getBoolean(
                RuleRepository.KEY_EXIT_WARNING_VIBRATION_ENABLED,
                false,
            ),
            usageMilestoneReminderEnabled = preferences.getBoolean(
                RuleRepository.KEY_USAGE_MILESTONE_REMINDER_ENABLED,
                false,
            ),
            languageMode = preferences.getString(
                RuleRepository.KEY_LANGUAGE_MODE,
                AppLanguageMode.SYSTEM.name,
            )?.let { runCatching { AppLanguageMode.valueOf(it) }.getOrNull() }
                ?: AppLanguageMode.SYSTEM,
            themeMode = preferences.getString(
                RuleRepository.KEY_THEME_MODE,
                AppThemeMode.SYSTEM.name,
            )?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.SYSTEM,
            themeColor = ThemeColorPolicy.parse(
                preferences.getString(RuleRepository.KEY_THEME_COLOR, null),
            ),
            timeQuotesEnabled = preferences.getBoolean(
                RuleRepository.KEY_TIME_QUOTES_ENABLED,
                true,
            ),
            builtInTimeQuotesEnabled = preferences.getBoolean(
                RuleRepository.KEY_BUILT_IN_TIME_QUOTES_ENABLED,
                true,
            ),
            customTimeQuotes = TimeQuotePolicy.parseCustomQuotes(
                preferences.getString(RuleRepository.KEY_CUSTOM_TIME_QUOTES, "").orEmpty(),
            ),
            extensionCapability = extensionCapability,
            extensionMillis = preferences.getLong(
                RuleRepository.KEY_EXTENSION_SECONDS,
                RuleRepository.DEFAULT_EXTENSION_SECONDS,
            ).coerceIn(
                RuleRepository.MIN_EXTENSION_SECONDS,
                RuleRepository.MAX_EXTENSION_SECONDS,
            ) * 1000L,
            extensionDailyLimit = preferences.getLong(
                RuleRepository.KEY_EXTENSION_DAILY_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT.toLong(),
            ).toInt().coerceIn(1, ExtensionQuotaPolicy.MAX_DAILY_LIMIT),
            extensionSessionLimit = preferences.getLong(
                RuleRepository.KEY_EXTENSION_SESSION_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT.toLong(),
            ).toInt().coerceIn(1, ExtensionQuotaPolicy.MAX_SESSION_LIMIT),
            extensionFreeDailyLimit = preferences.getLong(
                RuleRepository.KEY_EXTENSION_FREE_DAILY_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT.toLong(),
            ).toInt().coerceIn(0, ExtensionQuotaPolicy.MAX_FREE_DAILY_LIMIT),
            limitEnforcementMode = LimitEnforcementPolicy.parseMode(
                preferences.getString(RuleRepository.KEY_LIMIT_ENFORCEMENT_MODE, null),
            ),
            rootEnhancementEnabled = preferences.getBoolean(RuleRepository.KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED, false),
            diagnosticsEnabled = preferences.getBoolean(RuleRepository.KEY_DIAGNOSTICS_ENABLED, true),
            usageStatsEnabled = preferences.getBoolean(RuleRepository.KEY_USAGE_STATS_ENABLED, true),
            rulesetGeneration = rulesetGeneration,
            source = "xsharedpreferences",
        )
    }

    private fun advanceDailyReduction(context: Context, rule: HookRule): HookRule {
        val p = rule.dailyReductionPlan ?: return rule
        val today = LocalDate.now()
        return runCatching {
            LocalDailyReductionStore(context).use { store ->
                var next = store.advance(p, rule.version, today)
                if (rule.source == "provider" && next != p) {
                    val response = runCatching { automaticRuleCall(context,
                        "confirm_daily_reduction_progress", Bundle().apply {
                            putString("daily_reduction", com.liuml.apptimelimiter.core.DailyReductionPolicy.encode(next))
                            putLong("rule_version", rule.version)
                        }) }.getOrNull()
                    val confirmed = com.liuml.apptimelimiter.core.DailyReductionPolicy.decode(response?.getString("daily_reduction"))
                    if (confirmed != null) next = store.advance(confirmed, rule.version, today)
                }
                rule.copy(dailyReductionPlan = next,
                    dailyLimitMillis = com.liuml.apptimelimiter.core.DailyReductionPolicy.confirmedLimitSeconds(next) * 1000L)
            }
        }.getOrElse {
            rule.copy(dailyLimitMillis =
                com.liuml.apptimelimiter.core.DailyReductionPolicy.confirmedLimitSeconds(p) * 1000L)
        }
    }

    private fun cacheRule(context: Context, rule: HookRule) {
        val pomodoroSnapshot = rule.pomodoroSnapshot?.let {
            com.liuml.apptimelimiter.ipc.PomodoroSnapshotCodec.encode(it, packageName)
        }
        val signature = listOf(
            pomodoroSnapshot,
            rule.controlPresentation,
            rule.protectionMode,
            rule.protectionModeGeneration,
            rule.childLockEnabled,
            rule.enabled,
            rule.sessionPlanningEnabled,
            rule.dailyEnabled,
            rule.dailyLimitMillis,
            rule.groupEnabled,
            rule.groupId,
            rule.groupName,
            rule.groupDailyEnabled,
            rule.groupDailyLimitMillis,
            rule.groupTodayUsedMillis,
            rule.groupVersion,
            rule.groupDayToken,
            rule.groupMeasuredAtElapsedMillis,
            rule.groupPerLaunchEnabled,
            rule.groupPerLaunchLimitMillis,
            rule.groupScheduleEnabled,
            rule.groupScheduleMode.name,
            ScheduleCodec.encode(rule.groupScheduleWindows),
            rule.groupCooldownEnabled,
            rule.groupCooldownMillis,
            rule.groupCooldownStartedAtMillis,
            rule.groupCooldownEndsAtMillis,
            rule.groupCooldownEndsAtElapsedMillis,
            rule.groupCooldownBootCount,
            rule.groupCooldownIncidentId,
            rule.groupCooldownSourcePackage,
            rule.perLaunchEnabled,
            rule.perLaunchLimitMillis,
            rule.scheduleEnabled,
            rule.scheduleMode.name,
            ScheduleCodec.encode(rule.scheduleWindows),
            rule.cooldownEnabled,
            rule.cooldownMillis,
            rule.version,
            rule.runtimeRevision,
            rule.groupRuntimeRevision,
            rule.groupMembershipRevision,
            rule.exitWarningEnabled,
            rule.sessionReplan,
            rule.fullScreenExitWarningEnabled,
            rule.exitWarningVibrationEnabled,
            rule.usageMilestoneReminderEnabled,
            rule.languageMode.name,
            rule.themeMode.name,
            rule.themeColor.name,
            rule.timeQuotesEnabled,
            rule.builtInTimeQuotesEnabled,
            TimeQuotePolicy.encode(rule.customTimeQuotes),
            rule.extensionMillis,
            rule.extensionDailyLimit,
            rule.extensionSessionLimit,
            rule.extensionFreeDailyLimit,
            rule.limitEnforcementMode.name,
            rule.diagnosticsEnabled,
            rule.usageStatsEnabled,
            rule.rulesetGeneration,
        ).joinToString("|")
        val prefs = context.getSharedPreferences(RULE_CACHE_PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(CACHE_SIGNATURE, null) == signature) return
        prefs.edit()
            .putBoolean(CACHE_PRESENT, true)
            .putString(RuleContract.KEY_POMODORO_SNAPSHOT, pomodoroSnapshot)
            .putString("control_presentation", rule.controlPresentation.name)
            .putString(CACHE_PROTECTION_MODE, rule.protectionMode.name)
            .putLong(CACHE_PROTECTION_MODE_GENERATION, rule.protectionModeGeneration)
            .putBoolean(CACHE_CHILD_LOCK_ENABLED, rule.childLockEnabled)
            .putBoolean(CACHE_ENABLED, rule.enabled)
            .putBoolean(CACHE_SESSION_PLANNING_ENABLED, rule.sessionPlanningEnabled)
            .putBoolean("cache_daily_launch_limit_enabled", rule.dailyLaunchLimitEnabled)
            .putInt("cache_daily_launch_limit", rule.dailyLaunchLimit)
            .putInt("cache_daily_launch_used", rule.dailyLaunchUsed)
            .putBoolean(CACHE_DAILY_ENABLED, rule.dailyEnabled)
            .putLong(CACHE_DAILY_LIMIT_MS, rule.dailyLimitMillis)
            .putString("cache_daily_reduction", com.liuml.apptimelimiter.core.DailyReductionPolicy.encode(rule.dailyReductionPlan))
            .putBoolean(CACHE_GROUP_ENABLED, rule.groupEnabled)
            .putString(CACHE_GROUP_ID, rule.groupId)
            .putString(CACHE_GROUP_NAME, rule.groupName)
            .putBoolean(CACHE_GROUP_DAILY_ENABLED, rule.groupDailyEnabled)
            .putLong(CACHE_GROUP_DAILY_LIMIT_MS, rule.groupDailyLimitMillis)
            .putLong(CACHE_GROUP_TODAY_USED_MS, rule.groupTodayUsedMillis)
            .putLong(CACHE_GROUP_VERSION, rule.groupVersion)
            .putString(CACHE_GROUP_DAY_TOKEN, rule.groupDayToken)
            .putLong(CACHE_GROUP_MEASURED_AT_ELAPSED_MS, rule.groupMeasuredAtElapsedMillis)
            .putBoolean(CACHE_GROUP_PER_LAUNCH_ENABLED, rule.groupPerLaunchEnabled)
            .putLong(CACHE_GROUP_PER_LAUNCH_LIMIT_MS, rule.groupPerLaunchLimitMillis)
            .putBoolean(CACHE_GROUP_SCHEDULE_ENABLED, rule.groupScheduleEnabled)
            .putString(CACHE_GROUP_SCHEDULE_MODE, rule.groupScheduleMode.name)
            .putString(
                CACHE_GROUP_SCHEDULE_WINDOWS,
                ScheduleCodec.encode(rule.groupScheduleWindows),
            )
            .putBoolean(CACHE_GROUP_COOLDOWN_ENABLED, rule.groupCooldownEnabled)
            .putLong(CACHE_GROUP_COOLDOWN_MS, rule.groupCooldownMillis)
            .putLong(
                CACHE_GROUP_COOLDOWN_STARTED_AT_MS,
                rule.groupCooldownStartedAtMillis,
            )
            .putLong(CACHE_GROUP_COOLDOWN_ENDS_AT_MS, rule.groupCooldownEndsAtMillis)
            .putLong("cache_group_cooldown_ends_elapsed_ms", rule.groupCooldownEndsAtElapsedMillis)
            .putInt("cache_group_cooldown_boot_count", rule.groupCooldownBootCount)
            .putString(CACHE_GROUP_COOLDOWN_INCIDENT_ID, rule.groupCooldownIncidentId)
            .putString(
                CACHE_GROUP_COOLDOWN_SOURCE_PACKAGE,
                rule.groupCooldownSourcePackage,
            )
            .putBoolean(CACHE_PER_LAUNCH_ENABLED, rule.perLaunchEnabled)
            .putLong(CACHE_PER_LAUNCH_LIMIT_MS, rule.perLaunchLimitMillis)
            .putBoolean(CACHE_SCHEDULE_ENABLED, rule.scheduleEnabled)
            .putString(CACHE_SCHEDULE_MODE, rule.scheduleMode.name)
            .putString(CACHE_SCHEDULE_WINDOWS, ScheduleCodec.encode(rule.scheduleWindows))
            .putBoolean(CACHE_COOLDOWN_ENABLED, rule.cooldownEnabled)
            .putLong(CACHE_COOLDOWN_MS, rule.cooldownMillis)
            .putLong(CACHE_RULE_VERSION, rule.version)
            .putLong(CACHE_RUNTIME_REVISION, rule.runtimeRevision)
            .putLong(CACHE_GROUP_RUNTIME_REVISION, rule.groupRuntimeRevision)
            .putLong(CACHE_GROUP_MEMBERSHIP_REVISION, rule.groupMembershipRevision)
            .putBoolean(CACHE_EXIT_WARNING_ENABLED, rule.exitWarningEnabled)
            .putBoolean(SessionReplanPolicy.ENABLED_KEY, rule.sessionReplan?.enabled == true)
            .putLong(SessionReplanPolicy.REVISION_KEY, rule.sessionReplan?.revision ?: -1L)
            .putBoolean(
                CACHE_FULL_SCREEN_EXIT_WARNING_ENABLED,
                rule.fullScreenExitWarningEnabled,
            )
            .putBoolean(
                CACHE_EXIT_WARNING_VIBRATION_ENABLED,
                rule.exitWarningVibrationEnabled,
            )
            .putBoolean(
                CACHE_USAGE_MILESTONE_REMINDER_ENABLED,
                rule.usageMilestoneReminderEnabled,
            )
            .putString(CACHE_LANGUAGE_MODE, rule.languageMode.name)
            .putString(CACHE_THEME_MODE, rule.themeMode.name)
            .putString(CACHE_THEME_COLOR, rule.themeColor.name)
            .putBoolean(CACHE_TIME_QUOTES_ENABLED, rule.timeQuotesEnabled)
            .putBoolean(
                CACHE_BUILT_IN_TIME_QUOTES_ENABLED,
                rule.builtInTimeQuotesEnabled,
            )
            .putString(
                CACHE_CUSTOM_TIME_QUOTES,
                TimeQuotePolicy.encode(rule.customTimeQuotes),
            )
            .putLong(CACHE_EXTENSION_MS, rule.extensionMillis)
            .putInt(CACHE_EXTENSION_DAILY_LIMIT, rule.extensionDailyLimit)
            .putInt(CACHE_EXTENSION_SESSION_LIMIT, rule.extensionSessionLimit)
            .putInt(CACHE_EXTENSION_FREE_DAILY_LIMIT, rule.extensionFreeDailyLimit)
            .putString(CACHE_LIMIT_ENFORCEMENT_MODE, rule.limitEnforcementMode.name)
            .putBoolean(RuleRepository.KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED, rule.rootEnhancementEnabled)
            .putBoolean(CACHE_DIAGNOSTICS_ENABLED, rule.diagnosticsEnabled)
            .putBoolean(CACHE_USAGE_STATS_ENABLED, rule.usageStatsEnabled)
            .putLong(CACHE_RULESET_GENERATION, rule.rulesetGeneration)
            .putString(CACHE_SIGNATURE, signature)
            .commit()
    }

    private fun readCachedRule(context: Context): HookRule? {
        val prefs = context.getSharedPreferences(RULE_CACHE_PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(CACHE_PRESENT, false)) return null
        val groupEnabled = prefs.getBoolean(CACHE_GROUP_ENABLED, false)
        val groupAssigned = prefs.getString(CACHE_GROUP_ID, "").orEmpty().isNotBlank()
        val dailyEnabled = !groupAssigned && prefs.getBoolean(CACHE_DAILY_ENABLED, false)
        val perLaunchEnabled = !groupAssigned &&
            prefs.getBoolean(CACHE_PER_LAUNCH_ENABLED, false)
        val groupDailyEnabled = prefs.getBoolean(
            CACHE_GROUP_DAILY_ENABLED,
            groupEnabled,
        )
        val groupPerLaunchEnabled = prefs.getBoolean(
            CACHE_GROUP_PER_LAUNCH_ENABLED,
            false,
        )
        return HookRule(
            protectionMode = ProtectionModePolicy.parse(
                storedValue = prefs.getString(CACHE_PROTECTION_MODE, null),
                legacyNonRootEnabled = false,
                legacyShizukuEnabled = false,
            ),
            protectionModeGeneration = prefs.getLong(
                CACHE_PROTECTION_MODE_GENERATION,
                RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION,
            ).coerceAtLeast(RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION),
            childLockEnabled = prefs.getBoolean(CACHE_CHILD_LOCK_ENABLED, false),
            enabled = prefs.getBoolean(CACHE_ENABLED, false),
            sessionPlanningEnabled = !groupAssigned &&
                prefs.getBoolean(CACHE_SESSION_PLANNING_ENABLED, false),
            dailyLaunchLimitEnabled = prefs.getBoolean("cache_daily_launch_limit_enabled", false),
            dailyLaunchLimit = prefs.getInt("cache_daily_launch_limit", 5).coerceIn(1, 50),
            dailyLaunchUsed = prefs.getInt("cache_daily_launch_used", 0).coerceAtLeast(0),
            dailyLaunchLimitReached = prefs.getBoolean("cache_daily_launch_limit_enabled", false) &&
                prefs.getInt("cache_daily_launch_used", 0) >= prefs.getInt("cache_daily_launch_limit", 5).coerceIn(1, 50),
            dailyEnabled = dailyEnabled,
            dailyReductionPlan = com.liuml.apptimelimiter.core.DailyReductionPolicy.decode(prefs.getString("cache_daily_reduction", null)),
            dailyLimitMillis = prefs.getLong(
                CACHE_DAILY_LIMIT_MS,
                RuleRepository.DEFAULT_LIMIT_SECONDS * 1000L,
            ).coerceIn(
                RuleRepository.MIN_LIMIT_SECONDS * 1000L,
                RuleRepository.MAX_LIMIT_SECONDS * 1000L,
            ),
            systemTodayUsedMillis = -1L,
            systemUsageMeasuredAtElapsedMillis = SystemClock.elapsedRealtime(),
            systemUsagePending = false,
            groupEnabled = groupEnabled,
            groupId = prefs.getString(CACHE_GROUP_ID, "").orEmpty(),
            groupName = prefs.getString(CACHE_GROUP_NAME, "").orEmpty(),
            groupDailyEnabled = groupDailyEnabled,
            groupDailyLimitMillis = prefs.getLong(
                CACHE_GROUP_DAILY_LIMIT_MS,
                RuleRepository.DEFAULT_GROUP_LIMIT_SECONDS * 1000L,
            ).coerceIn(
                RuleRepository.MIN_LIMIT_SECONDS * 1000L,
                RuleRepository.MAX_LIMIT_SECONDS * 1000L,
            ),
            groupTodayUsedMillis = prefs.getLong(CACHE_GROUP_TODAY_USED_MS, -1L),
            groupVersion = prefs.getLong(CACHE_GROUP_VERSION, 0L),
            groupDayToken = prefs.getString(CACHE_GROUP_DAY_TOKEN, "").orEmpty(),
            groupMeasuredAtElapsedMillis = prefs.getLong(
                CACHE_GROUP_MEASURED_AT_ELAPSED_MS,
                SystemClock.elapsedRealtime(),
            ),
            groupPerLaunchEnabled = groupPerLaunchEnabled,
            groupPerLaunchLimitMillis = prefs.getLong(
                CACHE_GROUP_PER_LAUNCH_LIMIT_MS,
                RuleRepository.DEFAULT_LIMIT_SECONDS * 1000L,
            ).coerceIn(
                RuleRepository.MIN_LIMIT_SECONDS * 1000L,
                RuleRepository.MAX_LIMIT_SECONDS * 1000L,
            ),
            groupScheduleEnabled = prefs.getBoolean(CACHE_GROUP_SCHEDULE_ENABLED, false),
            groupScheduleMode = prefs.getString(
                CACHE_GROUP_SCHEDULE_MODE,
                ScheduleMode.BLOCK_DURING.name,
            )?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                ?: ScheduleMode.BLOCK_DURING,
            groupScheduleWindows = ScheduleCodec.decode(
                prefs.getString(CACHE_GROUP_SCHEDULE_WINDOWS, null),
            ),
            groupCooldownEnabled = (groupDailyEnabled || groupPerLaunchEnabled) &&
                prefs.getBoolean(CACHE_GROUP_COOLDOWN_ENABLED, false),
            groupCooldownMillis = prefs.getLong(
                CACHE_GROUP_COOLDOWN_MS,
                RuleRepository.DEFAULT_COOLDOWN_SECONDS * 1000L,
            ).coerceIn(
                RuleRepository.MIN_COOLDOWN_SECONDS * 1000L,
                RuleRepository.MAX_COOLDOWN_SECONDS * 1000L,
            ),
            groupCooldownStartedAtMillis = prefs.getLong(
                CACHE_GROUP_COOLDOWN_STARTED_AT_MS,
                0L,
            ),
            groupCooldownEndsAtMillis = prefs.getLong(
                CACHE_GROUP_COOLDOWN_ENDS_AT_MS,
                0L,
            ),
            groupCooldownIncidentId = prefs.getString(
                CACHE_GROUP_COOLDOWN_INCIDENT_ID,
                "",
            ).orEmpty(),
            groupCooldownEndsAtElapsedMillis = prefs.getLong("cache_group_cooldown_ends_elapsed_ms", 0L),
            groupCooldownBootCount = prefs.getInt("cache_group_cooldown_boot_count", -1),
            groupCooldownSourcePackage = prefs.getString(
                CACHE_GROUP_COOLDOWN_SOURCE_PACKAGE,
                "",
            ).orEmpty(),
            perLaunchEnabled = perLaunchEnabled,
            perLaunchLimitMillis = prefs.getLong(
                CACHE_PER_LAUNCH_LIMIT_MS,
                RuleRepository.DEFAULT_LIMIT_SECONDS * 1000L,
            ).coerceIn(
                RuleRepository.MIN_LIMIT_SECONDS * 1000L,
                RuleRepository.MAX_LIMIT_SECONDS * 1000L,
            ),
            scheduleEnabled = !groupAssigned && prefs.getBoolean(CACHE_SCHEDULE_ENABLED, false),
            scheduleMode = prefs.getString(CACHE_SCHEDULE_MODE, ScheduleMode.BLOCK_DURING.name)
                ?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
                ?: ScheduleMode.BLOCK_DURING,
            scheduleWindows = ScheduleCodec.decode(prefs.getString(CACHE_SCHEDULE_WINDOWS, null)),
            cooldownEnabled = !groupAssigned &&
                (dailyEnabled || perLaunchEnabled) &&
                prefs.getBoolean(CACHE_COOLDOWN_ENABLED, false),
            cooldownMillis = prefs.getLong(
                CACHE_COOLDOWN_MS,
                RuleRepository.DEFAULT_COOLDOWN_SECONDS * 1000L,
            ).coerceIn(
                RuleRepository.MIN_COOLDOWN_SECONDS * 1000L,
                RuleRepository.MAX_COOLDOWN_SECONDS * 1000L,
            ),
            version = prefs.getLong(CACHE_RULE_VERSION, 0L),
            runtimeRevision = prefs.getLong(
                CACHE_RUNTIME_REVISION,
                RuntimeChangePolicy.UNKNOWN_REVISION,
            ),
            groupRuntimeRevision = prefs.getLong(CACHE_GROUP_RUNTIME_REVISION, 0L),
            groupMembershipRevision = prefs.getLong(CACHE_GROUP_MEMBERSHIP_REVISION, 0L),
            exitWarningEnabled = prefs.getBoolean(CACHE_EXIT_WARNING_ENABLED, true),
            sessionReplan = SessionReplanPolicy.read(prefs.all),
            fullScreenExitWarningEnabled = prefs.getBoolean(
                CACHE_FULL_SCREEN_EXIT_WARNING_ENABLED,
                false,
            ),
            exitWarningVibrationEnabled = prefs.getBoolean(
                CACHE_EXIT_WARNING_VIBRATION_ENABLED,
                false,
            ),
            usageMilestoneReminderEnabled = prefs.getBoolean(
                CACHE_USAGE_MILESTONE_REMINDER_ENABLED,
                false,
            ),
            languageMode = prefs.getString(CACHE_LANGUAGE_MODE, AppLanguageMode.SYSTEM.name)
                ?.let { runCatching { AppLanguageMode.valueOf(it) }.getOrNull() }
                ?: AppLanguageMode.SYSTEM,
            themeMode = prefs.getString(CACHE_THEME_MODE, AppThemeMode.SYSTEM.name)
                ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.SYSTEM,
            themeColor = ThemeColorPolicy.parse(prefs.getString(CACHE_THEME_COLOR, null)),
            timeQuotesEnabled = prefs.getBoolean(CACHE_TIME_QUOTES_ENABLED, true),
            builtInTimeQuotesEnabled = prefs.getBoolean(
                CACHE_BUILT_IN_TIME_QUOTES_ENABLED,
                true,
            ),
            customTimeQuotes = TimeQuotePolicy.parseCustomQuotes(
                prefs.getString(CACHE_CUSTOM_TIME_QUOTES, "").orEmpty(),
            ),
            extensionMillis = prefs.getLong(
                CACHE_EXTENSION_MS,
                RuleRepository.DEFAULT_EXTENSION_SECONDS * 1000L,
            ).coerceIn(
                RuleRepository.MIN_EXTENSION_SECONDS * 1000L,
                RuleRepository.MAX_EXTENSION_SECONDS * 1000L,
            ),
            extensionDailyLimit = prefs.getInt(
                CACHE_EXTENSION_DAILY_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT,
            ).coerceIn(1, ExtensionQuotaPolicy.MAX_DAILY_LIMIT),
            extensionSessionLimit = prefs.getInt(
                CACHE_EXTENSION_SESSION_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
            ).coerceIn(1, ExtensionQuotaPolicy.MAX_SESSION_LIMIT),
            extensionFreeDailyLimit = prefs.getInt(
                CACHE_EXTENSION_FREE_DAILY_LIMIT,
                ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT,
            ).coerceIn(0, ExtensionQuotaPolicy.MAX_FREE_DAILY_LIMIT),
            limitEnforcementMode = LimitEnforcementPolicy.parseMode(
                prefs.getString(CACHE_LIMIT_ENFORCEMENT_MODE, null),
            ),
            rootEnhancementEnabled = prefs.getBoolean(RuleRepository.KEY_XPOSED_ROOT_ENHANCEMENT_ENABLED, false),
            diagnosticsEnabled = prefs.getBoolean(CACHE_DIAGNOSTICS_ENABLED, true),
            usageStatsEnabled = prefs.getBoolean(CACHE_USAGE_STATS_ENABLED, true),
            rulesetGeneration = prefs.getLong(CACHE_RULESET_GENERATION, 0L),
            source = "local_cache",
            controlPresentation = runCatching { com.liuml.apptimelimiter.core.ControlPresentation.valueOf(
                prefs.getString("control_presentation", "EXTERNAL_COMPAT").orEmpty()) }
                .getOrDefault(com.liuml.apptimelimiter.core.ControlPresentation.EXTERNAL_COMPAT),
            pomodoroSnapshot = com.liuml.apptimelimiter.ipc.PomodoroSnapshotCodec.decode(
                prefs.getString(RuleContract.KEY_POMODORO_SNAPSHOT, null), packageName),
        )
    }

    private fun unavailableRule(
        rulesetGeneration: Long = 0L,
        source: String = "unavailable",
    ) = HookRule(
        protectionMode = ProtectionMode.XPOSED,
        protectionModeGeneration = rulesetGeneration.coerceAtLeast(
            RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION,
        ),
        childLockEnabled = false,
        enabled = false,
        sessionPlanningEnabled = false,
        dailyEnabled = false,
        dailyLimitMillis = RuleRepository.DEFAULT_LIMIT_SECONDS * 1000L,
        systemTodayUsedMillis = -1L,
        systemUsageMeasuredAtElapsedMillis = SystemClock.elapsedRealtime(),
        systemUsagePending = false,
        groupEnabled = false,
        groupId = "",
        groupName = "",
        groupDailyEnabled = false,
        groupDailyLimitMillis = RuleRepository.DEFAULT_GROUP_LIMIT_SECONDS * 1000L,
        groupTodayUsedMillis = -1L,
        groupVersion = 0L,
        groupDayToken = "",
        groupMeasuredAtElapsedMillis = SystemClock.elapsedRealtime(),
        groupPerLaunchEnabled = false,
        groupPerLaunchLimitMillis = RuleRepository.DEFAULT_LIMIT_SECONDS * 1000L,
        groupScheduleEnabled = false,
        groupScheduleMode = ScheduleMode.BLOCK_DURING,
        groupScheduleWindows = emptyList(),
        groupCooldownEnabled = false,
        groupCooldownMillis = RuleRepository.DEFAULT_COOLDOWN_SECONDS * 1000L,
        groupCooldownStartedAtMillis = 0L,
        groupCooldownEndsAtMillis = 0L,
        groupCooldownIncidentId = "",
        groupCooldownSourcePackage = "",
        perLaunchEnabled = false,
        perLaunchLimitMillis = RuleRepository.DEFAULT_LIMIT_SECONDS * 1000L,
        scheduleEnabled = false,
        scheduleMode = ScheduleMode.BLOCK_DURING,
        scheduleWindows = emptyList(),
        cooldownEnabled = false,
        cooldownMillis = RuleRepository.DEFAULT_COOLDOWN_SECONDS * 1000L,
        version = Long.MIN_VALUE,
        exitWarningEnabled = true,
        fullScreenExitWarningEnabled = false,
        exitWarningVibrationEnabled = false,
        languageMode = AppLanguageMode.SYSTEM,
        themeMode = AppThemeMode.SYSTEM,
        themeColor = AppThemeColor.GREEN,
        timeQuotesEnabled = true,
        builtInTimeQuotesEnabled = true,
        customTimeQuotes = emptyList(),
        extensionMillis = RuleRepository.DEFAULT_EXTENSION_SECONDS * 1000L,
        extensionDailyLimit = ExtensionQuotaPolicy.DEFAULT_DAILY_LIMIT,
        extensionSessionLimit = ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
        extensionFreeDailyLimit = ExtensionQuotaPolicy.DEFAULT_FREE_DAILY_LIMIT,
        limitEnforcementMode = LimitEnforcementMode.FORCE_EXIT,
        diagnosticsEnabled = true,
        usageStatsEnabled = true,
        rulesetGeneration = rulesetGeneration,
        source = source,
    )

    private fun diagnostic(
        context: Context,
        level: String = "INFO",
        event: String,
        message: String,
    ) {
        if (!diagnosticsEnabled) return
        logger.log("AppTimeLimiter: $event package=$packageName process=$processName $message")
        if (appendDiagnostic(context, level, event, message)) {
            // Provider is reachable again: replay what accumulated while it was not.
            flushDiagnosticsBuffer(context)
            return
        }
        synchronized(diagnosticsLock) {
            val offered = diagnosticsBuffer.offer(
                com.liuml.apptimelimiter.core.HookDiagnostic(
                    event = event,
                    level = level,
                    message = message,
                    scope = packageName,
                ),
            )
            diagnosticsBuffer = offered.buffer
            if (offered.announcePending) {
                // Announce through logcat only: a normal diagnostic here would recurse.
                logger.log(
                    "AppTimeLimiter: HOOK_DIAGNOSTICS_BUFFERED pending=${offered.pending} " +
                        "dropped=${offered.dropped} package=$packageName process=$processName",
                )
            }
        }
    }

    private fun appendDiagnostic(
        context: Context,
        level: String,
        event: String,
        message: String,
    ): Boolean {
        val extras = Bundle().apply {
            putString(RuleContract.KEY_LEVEL, level)
            putString(RuleContract.KEY_EVENT, event)
            putString(RuleContract.KEY_MESSAGE, message)
        }
        return runCatching {
            automaticRuleCall(
                context,
                RuleContract.METHOD_APPEND_LOG,
                extras,
            ) != null
        }.getOrDefault(false)
    }

    private fun flushDiagnosticsBuffer(context: Context) {
        val snapshot = synchronized(diagnosticsLock) { diagnosticsBuffer }
        if (snapshot.entries.isEmpty()) return
        var firstUndelivered = snapshot.entries.size
        for (index in snapshot.entries.indices) {
            val entry = snapshot.entries[index]
            if (!appendDiagnostic(context, entry.level, entry.event, entry.message)) {
                firstUndelivered = index
                break
            }
        }
        synchronized(diagnosticsLock) {
            diagnosticsBuffer = if (firstUndelivered >= snapshot.entries.size) {
                snapshot.drained()
            } else {
                snapshot.restored(snapshot.entries.drop(firstUndelivered))
            }
        }
    }

    private fun activeSegmentMillis(): Long =
        if (foregroundStartedAt == NOT_RUNNING) 0L
        else (SystemClock.elapsedRealtime() - foregroundStartedAt).coerceAtLeast(0L)

    private fun dayToken(): Int {
        val calendar = Calendar.getInstance()
        return calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR)
    }

    private fun dateFromDayToken(token: Int): String? {
        val year = token / 1000
        val dayOfYear = token % 1000
        if (year <= 0 || dayOfYear <= 0) return null
        return runCatching { LocalDate.ofYearDay(year, dayOfYear).toString() }.getOrNull()
    }

    private data class HookRule(
        val protectionMode: ProtectionMode,
        val protectionModeGeneration: Long,
        val childLockEnabled: Boolean,
        val enabled: Boolean,
        val sessionPlanningEnabled: Boolean,
        val preOpenWaitEnabled: Boolean = false,
        val preOpenWaitSeconds: Long = 0L,
        val preOpenWaitEscalationEnabled: Boolean = false,
        val preOpenWaitStepSeconds: Long = 5L,
        val preOpenWaitMaxSeconds: Long = 60L,
        val preOpenSkipAllowed: Boolean = true,
        val dailyLaunchLimitEnabled: Boolean = false,
        val dailyLaunchLimit: Int = 5,
        val dailyLaunchUsed: Int = 0,
        val dailyLaunchLimitReached: Boolean = false,
        val dailyEnabled: Boolean,
        val dailyLimitMillis: Long,
        val dailyReductionPlan: com.liuml.apptimelimiter.core.DailyReductionPlan? = null,
        val systemTodayUsedMillis: Long,
        val systemUsageMeasuredAtElapsedMillis: Long,
        val systemUsagePending: Boolean,
        val groupEnabled: Boolean,
        val groupId: String,
        val groupName: String,
        val groupDailyEnabled: Boolean,
        val groupDailyLimitMillis: Long,
        val groupTodayUsedMillis: Long,
        val groupVersion: Long,
        val groupDayToken: String,
        val groupUsageVerified: Boolean = false,
        val groupMeasuredAtElapsedMillis: Long,
        val groupPerLaunchEnabled: Boolean,
        val groupPerLaunchLimitMillis: Long,
        val groupScheduleEnabled: Boolean,
        val groupScheduleMode: ScheduleMode,
        val groupScheduleWindows: List<ScheduleWindow>,
        val groupCooldownEnabled: Boolean,
        val groupCooldownMillis: Long,
        val groupCooldownStartedAtMillis: Long,
        val groupCooldownEndsAtMillis: Long,
        val groupCooldownEndsAtElapsedMillis: Long = 0L,
        val groupCooldownBootCount: Int = -1,
        val groupCooldownIncidentId: String,
        val groupCooldownSourcePackage: String,
        val perLaunchEnabled: Boolean,
        val perLaunchLimitMillis: Long,
        val scheduleEnabled: Boolean,
        val scheduleMode: ScheduleMode,
        val scheduleWindows: List<ScheduleWindow>,
        val cooldownEnabled: Boolean,
        val cooldownMillis: Long,
        /**
         * Control-semantic fingerprints. [RuntimeChangePolicy.UNKNOWN_REVISION] means the sender is
         * older than this build, never "no change". See [RuleRuntimeIdentity] and [applyRuntimeChange].
         */
        val runtimeRevision: Long = RuntimeChangePolicy.UNKNOWN_REVISION,
        val groupRuntimeRevision: Long = 0L,
        val groupMembershipRevision: Long = 0L,
        val version: Long,
        val exitWarningEnabled: Boolean,
        val sessionReplan: SessionReplanPolicy.Setting? = null,
        val fullScreenExitWarningEnabled: Boolean,
        val exitWarningVibrationEnabled: Boolean,
        val usageMilestoneReminderEnabled: Boolean = false,
        val languageMode: AppLanguageMode,
        val themeMode: AppThemeMode,
        val themeColor: AppThemeColor,
        val timeQuotesEnabled: Boolean,
        val builtInTimeQuotesEnabled: Boolean,
        val customTimeQuotes: List<String>,
        // Global settings may change without changing this package's rule version. A cached
        // rule can enforce its quotas but cannot offer a new extension.
        val extensionCapability: Boolean? = null,
        val extensionMillis: Long,
        val extensionDailyLimit: Int,
        val extensionSessionLimit: Int,
        val extensionFreeDailyLimit: Int,
        // -1 means "not reported by the authority"; a positive sentinel here leaked into the panel
        // as "today 2147483647 extensions left" when a cached rule was built without the field.
        val extensionRemainingCount: Int = -1,
        val limitEnforcementMode: LimitEnforcementMode,
        val rootEnhancementEnabled: Boolean = false,
        val diagnosticsEnabled: Boolean,
        val usageStatsEnabled: Boolean,
        val rulesetGeneration: Long,
        val source: String,
        val pomodoroBlocked: Boolean = false,
        val pomodoroSnapshot: com.liuml.apptimelimiter.core.PomodoroState? = null,
        val controlPresentation: com.liuml.apptimelimiter.core.ControlPresentation =
            com.liuml.apptimelimiter.core.ControlPresentation.EXTERNAL_COMPAT,
    ) {
        val extensionEnabled: Boolean get() = extensionCapability == true
        val preOpenGateEnabled: Boolean get() = enabled && (sessionPlanningEnabled || preOpenWaitEnabled)
    }

    private data class ThresholdRemaining(
        val label: String,
        val kind: QuotaKind,
        val isGroup: Boolean,
        val remainingMillis: Long,
    )

    private data class ThresholdStatus(
        val remainingMillis: Long,
        val reached: Boolean,
        val reachedLabels: String,
        val nextThresholdLabel: String,
        val groupOnlyReached: Boolean,
        val reachedKinds: Set<QuotaKind>,
        val hasThreshold: Boolean,
        val snapshot: RuleDecisionSnapshot = RuleDecisionSnapshot(),
    )

    private data class PendingLimitHitEvent(
        val dayToken: String,
        val increment: Int,
        val reminders: Int = 0,
    )

    /** Result kept local to the Hook process; provider data remains authoritative. */
    private data class ExtensionClaimResult(
        val accepted: Boolean,
        val requiresAd: Boolean,
        val quotaExhausted: Boolean,
        val providerUnavailable: Boolean,
        val grantedMillis: Long = 0L,
        val deadlineElapsedMillis: Long = 0L,
        val denialCode: String? = null,
    )

    private enum class ExtensionActionResult {
        GRANTED,
        REQUIRES_AD,
        RECOVERING_PROVIDER,
        REJECTED,
    }

    private data class ScheduleHitResult(
        val recorded: Boolean,
        val statsPersisted: Boolean,
    )

    private fun restrictionEntryScope(state: BlockingState, rule: HookRule, round: String): RestrictionEntryScope? =
        if (round.isBlank() || state.warningExtension != null) null else
            RestrictionEntryScope(round, state.token, processSessionId, rule.version, rule.groupVersion,
                rule.protectionModeGeneration)

    private data class RestrictionEntryScope(
        val round: String,
        val incident: String,
        val session: String,
        val ruleVersion: Long,
        val groupVersion: Long,
        val modeGeneration: Long,
    )

    private data class BlockingState(
        val reason: LimitBlockReason,
        val token: String,
        val ruleVersion: Long = Long.MIN_VALUE,
        val groupVersion: Long = Long.MIN_VALUE,
        val cooldownEndsAtMillis: Long = 0L,
        val reachedKinds: Set<QuotaKind> = emptySet(),
        val roundAtBlock: String = "",
        val warningExtension: WarningExtension? = null,
        val directExtension: Boolean = false,
        val managerDirectExtensionScope: RestrictionVisibilityDeadline.Scope? = null,
    )

    /** 仅绑定原返回 Activity 和规则。状态与固定截止仍由 Provider 确认。 */
    private data class FallbackParentOverrideScope(
        val activity: WeakReference<Activity>,
        val taskId: Int,
        val rule: HookRule,
        val pendingCreatedAt: Long,
        val pendingDeadline: Long,
        val binding: String,
    ) {
        fun matches(current: Activity, candidate: HookRule): Boolean =
            activity.get() === current && current.taskId == taskId && candidate.enabled &&
                candidate.protectionMode == ProtectionMode.XPOSED && candidate.version == rule.version &&
                candidate.groupId == rule.groupId && candidate.groupVersion == rule.groupVersion &&
                candidate.rulesetGeneration == rule.rulesetGeneration &&
                candidate.protectionModeGeneration == rule.protectionModeGeneration
    }

    private data class WarningExtension(val openedAt: Long, val deadline: Long)

    private data class QuotaIncidentClaim(
        val incidentId: String,
        val isNewIncident: Boolean,
        val cooldownStarted: Boolean,
        val cooldownStartedAtMillis: Long,
        val cooldownEndsAtMillis: Long,
    )

    private companion object {
        /** Module package holding the world-readable mirror; duplicated here because the hook's
         *  framework entry keeps its own package checks. */
        const val MODULE_PACKAGE_NAME = "com.liuml.apptimelimiter"
        const val NOT_RUNNING = -1L
        const val ACTIVITY_HANDOFF_GRACE_MS = 350L
        const val GROUP_SESSION_HANDOFF_REFRESH_MS = 600L
        const val SESSION_PLAN_PROMPT_STABLE_MS = 1_000L
        const val SESSION_PLAN_PROMPT_RETRY_MS = 1_000L
        const val STATE_PREFS = "__app_time_limiter_state__"
        const val RULE_CACHE_PREFS = "__app_time_limiter_rule_cache__"
        const val STATS_OUTBOX_PREFS = "__app_time_limiter_stats_outbox__"
        const val KEY_DAY = "day"
        const val KEY_VERSION = "rule_version"
        const val KEY_USED_MS = "used_ms"
        const val KEY_SCHEDULE_BLOCK_TOKEN = "schedule_block_token"
        const val CACHE_PRESENT = "present"
        const val CACHE_SIGNATURE = "signature"
        const val CACHE_PROTECTION_MODE = "protection_mode"
        const val CACHE_PROTECTION_MODE_GENERATION = "protection_mode_generation"
        const val CACHE_CHILD_LOCK_ENABLED = "child_lock_enabled"
        const val CACHE_ENABLED = "enabled"
        const val CACHE_SESSION_PLANNING_ENABLED = "session_planning_enabled"
        const val CACHE_DAILY_ENABLED = "daily_enabled"
        const val CACHE_DAILY_LIMIT_MS = "daily_limit_ms"
        const val CACHE_GROUP_ENABLED = "group_enabled"
        const val CACHE_GROUP_ID = "group_id"
        const val CACHE_GROUP_NAME = "group_name"
        const val CACHE_GROUP_DAILY_ENABLED = "group_daily_enabled"
        const val CACHE_GROUP_DAILY_LIMIT_MS = "group_daily_limit_ms"
        const val CACHE_GROUP_TODAY_USED_MS = "group_today_used_ms"
        const val CACHE_GROUP_VERSION = "group_version"
        const val CACHE_GROUP_DAY_TOKEN = "group_day_token"
        const val CACHE_GROUP_MEASURED_AT_ELAPSED_MS = "group_measured_at_elapsed_ms"
        const val CACHE_GROUP_PER_LAUNCH_ENABLED = "group_per_launch_enabled"
        const val CACHE_GROUP_PER_LAUNCH_LIMIT_MS = "group_per_launch_limit_ms"
        const val CACHE_GROUP_SCHEDULE_ENABLED = "group_schedule_enabled"
        const val CACHE_GROUP_SCHEDULE_MODE = "group_schedule_mode"
        const val CACHE_GROUP_SCHEDULE_WINDOWS = "group_schedule_windows"
        const val CACHE_GROUP_COOLDOWN_ENABLED = "group_cooldown_enabled"
        const val CACHE_GROUP_COOLDOWN_MS = "group_cooldown_ms"
        const val CACHE_GROUP_COOLDOWN_STARTED_AT_MS = "group_cooldown_started_at_ms"
        const val CACHE_GROUP_COOLDOWN_ENDS_AT_MS = "group_cooldown_ends_at_ms"
        const val CACHE_GROUP_COOLDOWN_INCIDENT_ID = "group_cooldown_incident_id"
        const val CACHE_GROUP_COOLDOWN_SOURCE_PACKAGE = "group_cooldown_source_package"
        const val CACHE_PER_LAUNCH_ENABLED = "per_launch_enabled"
        const val CACHE_PER_LAUNCH_LIMIT_MS = "per_launch_limit_ms"
        const val CACHE_SCHEDULE_ENABLED = "schedule_enabled"
        const val CACHE_SCHEDULE_MODE = "schedule_mode"
        const val CACHE_SCHEDULE_WINDOWS = "schedule_windows"
        const val CACHE_COOLDOWN_ENABLED = "cooldown_enabled"
        const val CACHE_COOLDOWN_MS = "cooldown_ms"
        const val CACHE_RULE_VERSION = "rule_version"
        const val CACHE_RUNTIME_REVISION = "runtime_revision"
        const val CACHE_GROUP_RUNTIME_REVISION = "group_runtime_revision"
        const val CACHE_GROUP_MEMBERSHIP_REVISION = "group_membership_revision"
        const val CACHE_EXIT_WARNING_ENABLED = "exit_warning_enabled"
        const val CACHE_FULL_SCREEN_EXIT_WARNING_ENABLED = "full_screen_exit_warning_enabled"
        const val CACHE_EXIT_WARNING_VIBRATION_ENABLED = "exit_warning_vibration_enabled"
        const val CACHE_USAGE_MILESTONE_REMINDER_ENABLED = "usage_milestone_reminder_enabled"
        const val CACHE_LANGUAGE_MODE = "language_mode"
        const val CACHE_THEME_MODE = "theme_mode"
        const val CACHE_THEME_COLOR = "theme_color"
        const val CACHE_TIME_QUOTES_ENABLED = "time_quotes_enabled"
        const val CACHE_BUILT_IN_TIME_QUOTES_ENABLED = "built_in_time_quotes_enabled"
        const val CACHE_CUSTOM_TIME_QUOTES = "custom_time_quotes"
        const val CACHE_EXTENSION_MS = "extension_ms"
        const val CACHE_EXTENSION_DAILY_LIMIT = "extension_daily_limit"
        const val CACHE_EXTENSION_SESSION_LIMIT = "extension_session_limit"
        const val CACHE_EXTENSION_FREE_DAILY_LIMIT = "extension_free_daily_limit"
        const val CACHE_LIMIT_ENFORCEMENT_MODE = "limit_enforcement_mode"
        const val CACHE_DIAGNOSTICS_ENABLED = "diagnostics_enabled"
        const val CACHE_USAGE_STATS_ENABLED = "usage_stats_enabled"
        const val CACHE_RULESET_GENERATION = "ruleset_generation"
        const val OUTBOX_PENDING = "pending"
        const val OUTBOX_DAYS = "days"
        const val OUTBOX_DURATION_MS = "duration_ms"
        const val OUTBOX_LAUNCHES = "launches"
        const val OUTBOX_LIMIT_HITS = "limit_hits"
        const val OUTBOX_REMINDERS = "reminders"
        const val OUTBOX_LIMIT_INCIDENTS = "limit_incidents"
        const val OUTBOX_LIMIT_DAY = "limit_day"
        const val OUTBOX_LIMIT_INCREMENT = "limit_increment"
        const val OUTBOX_EVENT_REMINDERS = "event_reminders"
        const val OUTBOX_STREAM = "usage_batch_stream"
        const val OUTBOX_SEQUENCE_DAYS = "usage_batch_sequence_days"
        const val OUTBOX_SEQUENCE = "usage_batch_sequence"
        const val OUTBOX_DELIVERY_DAYS = "usage_batch_delivery_days"
        const val OUTBOX_DELIVERY_SEQUENCE = "usage_batch_delivery_sequence"
        const val MAX_STATS_INCIDENT_ID_LENGTH = 160
        const val MAX_STATS_COUNTER_INCREMENT = 10
        const val LOGGABLE_SEGMENT_MS = 1_000L
        const val EXIT_DELAY_MS = 350L
        const val EXIT_DELAY_AFTER_STATS_FAILURE_MS = 1_500L
        const val ROOT_PROCESS_KILL_GRACE_MILLIS = 150L
        const val FINAL_STATS_RETRY_DELAY_MS = 250L
        const val EXIT_RECOVERY_DELAY_MS = 2_000L
        const val WARNING_LEAD_MS = 5_000L
        const val BANNER_VISIBILITY_TIMEOUT_MS = 2_000L
        const val EXTERNAL_BREAK_PAGE_VISIBILITY_TIMEOUT_MS = 2_500L
        const val USAGE_MILESTONE_BANNER_DURATION_MS = 5_000L
        const val EXIT_WARNING_VIBRATION_MS = 1_200L
        const val COUNTDOWN_REFRESH_MS = 1_000L
        const val PARENT_AUTH_POLL_MILLIS = 250L
        const val PARENT_AUTH_RETURN_GRACE_MS = 2_000L
        const val PARENT_OVERRIDE_RESUME_TIMEOUT_MS = 5_000L
        const val PARENT_AUTH_BOOTSTRAP_REQUEST_CODE = 0x5453
        const val PARENT_AUTH_TASK_ENTRY_REQUEST_CODE = 0x5456
        const val EXTENSION_BOOTSTRAP_REQUEST_CODE = 0x5454
        const val EXTENSION_PROVIDER_RETRY_DELAY_MILLIS = 250L
        const val EXTENSION_PROVIDER_RETRY_LIMIT = 12
        const val RESTRICTION_HOST_RECHECK_MILLIS = 300L
        const val RESTRICTION_FOCUS_FALLBACK_MILLIS = 900L
        // The authority needs 1.8-2.0 s on a cold start; four 600 ms retries cover it.
        const val BREAK_PAGE_TOKEN_ATTEMPTS = 4
        const val BREAK_PAGE_TOKEN_RETRY_DELAY_MILLIS = 600L
        const val PARENT_AUTH_BOOTSTRAP_POLL_MILLIS = 150L
        // REV-C4 / A-26: one bootstrap budget on both sides of the process boundary. The manager
        // side already waits up to 8 s (AuthorityStartup.awaitReady), so the old 3 s / 2.5 s
        // deadlines could only ever report a slow cold start as a failure.
        const val PARENT_AUTH_BOOTSTRAP_TIMEOUT_MILLIS = 8_000L
        const val PROVIDER_BOOTSTRAP_TIMEOUT_MILLIS = 8_000L
        const val PROVIDER_BOOTSTRAP_RETRY_MILLIS = 30_000L
        const val SCHEDULE_RECHECK_MAX_MS = 60_000L
        const val RULE_RECHECK_MAX_MS = 60_000L
        const val SYSTEM_USAGE_PENDING_RECHECK_MS = 1_000L
        const val GROUP_USAGE_SYNC_INTERVAL_MS = 15_000L
        const val HOOK_HEARTBEAT_MIN_INTERVAL_MS = 500L
        const val HOOK_STATUS_MIN_INTERVAL_MS = 500L
        const val MAX_STATS_RETRIES = 3
        const val MAX_STATS_DURATION_PER_DAY_MS = 24L * 60L * 60L * 1000L
        val STATS_RETRY_DELAYS_MS = longArrayOf(1_000L, 5_000L, 15_000L)
        const val MAX_TOTAL_EXTENSION_MS = 24L * 60L * 60L * 1000L
    }
}
