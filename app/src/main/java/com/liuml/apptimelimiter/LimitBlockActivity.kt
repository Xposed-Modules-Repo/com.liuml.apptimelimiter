package com.liuml.apptimelimiter

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.os.ResultReceiver
import android.os.SystemClock
import com.liuml.apptimelimiter.ipc.ExtensionEndReceipt
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.graphics.Typeface
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.liuml.apptimelimiter.core.BreakSessionPolicy
import com.liuml.apptimelimiter.core.BreakPageSnapshotPolicy
import com.liuml.apptimelimiter.core.DirectExitExtensionPagePolicy
import com.liuml.apptimelimiter.core.ControlUsageSnapshot
import com.liuml.apptimelimiter.core.ExtensionQuotaDecision
import com.liuml.apptimelimiter.core.QuotaKind
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.core.RuleDecisionSnapshot
import com.liuml.apptimelimiter.core.RuntimeChangePolicy
import com.liuml.apptimelimiter.core.RuleUsageMeasurement
import com.liuml.apptimelimiter.core.RuleAvailabilityPolicy
import com.liuml.apptimelimiter.core.RestrictionPagePresentationPolicy
import com.liuml.apptimelimiter.core.RestrictionReason
import com.liuml.apptimelimiter.core.RestrictionReasonText
import com.liuml.apptimelimiter.core.ParentOverrideDurationPolicy
import com.liuml.apptimelimiter.core.ScheduleConstraint
import com.liuml.apptimelimiter.core.ScheduleEvaluator
import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.TimeQuotePolicy
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.core.RestrictionUsageDisplay
import com.liuml.apptimelimiter.ui.UsageLineText
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.LimitEnforcementMode
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.ScheduleCodec
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.core.SharedExtensionIdentity
import com.liuml.apptimelimiter.core.SharedExtensionPageProof
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import com.liuml.apptimelimiter.nonroot.NonRootProtectionStatusRepository
import com.liuml.apptimelimiter.nonroot.NonRootRuntimeStore
import com.liuml.apptimelimiter.nonroot.TimeStopAccessibilityService
import com.liuml.apptimelimiter.security.ChildLockRepository
import com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository
import com.liuml.apptimelimiter.statistics.UsageStatsRepository
import com.liuml.apptimelimiter.ui.TargetUiPalette
import com.liuml.apptimelimiter.ui.ControlPanelView
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel
import com.liuml.apptimelimiter.ui.ExtensionChoiceFlow
import com.liuml.apptimelimiter.ui.ExtensionEntryPresentation
import com.liuml.apptimelimiter.ui.ExtensionConfirmation
import com.liuml.apptimelimiter.ui.ControlPanelMount
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import com.liuml.apptimelimiter.security.ControlActivityGuard

/**
 * Optional standalone break page. It intentionally belongs to Time Stop so Android pauses the
 * target Activity. Some vendor ROMs may show an associated-launch confirmation before opening it.
 */
open class LimitBlockActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var refreshGeneration = 0L
    private var refreshReadInFlight = false
    private var parentAuthGeneration = 0L
    private var parentAuthReadInFlight = false
    private var startupPending = false
    private var startupSavedState: Bundle? = null
    private lateinit var controlPanel: ControlPanelView
    private lateinit var messageView: TextView
    private lateinit var restrictionPanel: WindowRestrictionPanel
    private var restrictionSnapshot: RuleDecisionSnapshot? = null
    private val restrictionDailyRow = RestrictionUsageDisplay<UsageLine>()
    private val restrictionRemainingRow = RestrictionUsageDisplay<UsageLine>()
    private var restrictionUsage = ControlUsageSnapshot()
    private var restrictionNextAvailable: ZonedDateTime? = null
    private var restrictionAvailability: com.liuml.apptimelimiter.core.AvailabilityForecast? = null
    private lateinit var actionFeedbackView: TextView
    private lateinit var exitView: TextView
    private lateinit var extensionView: TextView
    private var extensionRoundId = ""
    private var extensionFlow: ExtensionChoiceFlow? = null
    private var extensionEntryScope: RestrictionEntryScope? = null
    private var extensionEntryPresentation = ExtensionEntryPresentation()
    private var importedExpiredEntryScope: RestrictionEntryScope? = null
    private var extensionFlowEligible = false
    private var directExtensionVerified = false
    private lateinit var parentUnlockView: TextView
    private var targetPackage = ""
    private var launchAttemptId = ""
    private var confirmedAttemptId = ""
    private var initialRuleVersion = Long.MIN_VALUE
    private var initialGroupVersion = Long.MIN_VALUE
    private var initialRuntimeRevision = Long.MIN_VALUE
    private var initialGroupRuntimeRevision = Long.MIN_VALUE
    private var cooldownEndsAtMillis = 0L
    private var sessionResetAtMillis = 0L
    private var reachedKinds = emptySet<QuotaKind>()
    private var hasReachedKinds = false
    private var initialDayToken = ""
    private var english = false
    private var authorized = false
    private var nonRoot = false
    private var adOnly = false
    private var restrictionIncidentId = ""
    private var controlSessionId = ""
    private var visibilityReceiver: ResultReceiver? = null
    private var visibilityAttemptId = ""
    private var visibilityResultSent = false
    private var pendingDuplicateVisibility: PendingDuplicateVisibility? = null
    private var duplicateVisibilityTimeout: Runnable? = null
    private var taskFrontFallback: Runnable? = null

    private data class PendingDuplicateVisibility(
        val receiver: ResultReceiver,
        val attemptId: String,
        val deadlineElapsed: Long,
    )
    private var ruleReadFailures = 0
    private var lastRestrictionState = ""
    private var lastActionLayoutSignature = ""
    private var appliedThemeKey = ""
    private var parentAuthInFlight = false
    private var parentAuthToken = ""
    private var parentAuthSessionId = ""
    private var parentAuthDeadlineElapsed = 0L
    private var parentAuthPoll: Runnable? = null
    private var runtimeIdentity: Bundle? = null
    private var parentRestrictionPageClaim: ParentRestrictionPageClaim? = null
    private var restrictionUiOwned = false
    private var resumed = false
    private var runtimeRenewedAt = 0L
    private var targetExitTransport: Bundle? = null
    internal data class SharedPageCheckpoint(
        val identity: SharedExtensionIdentity,
        val binder: android.os.IBinder,
        val attempt: String,
        val pageTask: Int,
        val savedId: String = java.util.UUID.randomUUID().toString(),
        val needsIndependentAcceptance: Boolean = false,
    ) {
        val independent = if (needsIndependentAcceptance)
            com.liuml.apptimelimiter.core.IndependentExtensionPresentation(
                com.liuml.apptimelimiter.core.IndependentExtensionBinding(
                    attempt, savedId, pageTask, identity.originalTaskId,
                ),
            ) else null
    }
    private data class RetainedPage(
        val exit: RetainedTargetExit?,
        val shared: SharedPageCheckpoint?,
        val entryScope: RestrictionEntryScope?,
        val entryPresentation: ExtensionEntryPresentation,
        val submission: SharedSubmission?,
    )

    internal class SharedSubmission(
        val page: SharedPageCheckpoint,
        val choice: ExtensionConfirmation,
    ) {
        @Volatile var outcome: Result<Bundle?>? = null
        var attempts = 0
    }

    private var sharedSubmission: SharedSubmission? = null
    private var checkingSharedReceipt = false
    private var sharedPageCheckpoint: SharedPageCheckpoint? = null
    private var sharedExitForfeit: Any? = null
    private var sharedPagePreDraw: android.view.ViewTreeObserver.OnPreDrawListener? = null
    @Volatile private var visibleSharedPage: SharedExtensionPageProof? = null
    private var watchedTargetBinder: IBinder? = null
    private val targetProcessDeath = IBinder.DeathRecipient {
        handler.post { finishAfterTargetProcessDeath() }
    }
    private var taskExitInFlight = false
    private var taskExitFailedReason = ""
    private var taskExitPendingReason = ""
    private var taskExitAttempt: RetainedTargetExit? = null
    private val deviceUsageStatsRepository by lazy {
        DeviceUsageStatsRepository(applicationContext)
    }

    private data class RestrictionRead(
        val rule: Bundle?,
        /** Provider-owned restriction facts; null when the authority is unreachable. */
        val snapshot: Bundle?,
        val settings: GlobalSettings,
        val privatePinReady: Boolean,
        val pinQuotaAvailable: Boolean?,
        val nonRootReady: Boolean,
        val extensionAllowed: Boolean,
        val extensionNeedsCooldown: Boolean,
        val extensionQuota: ExtensionQuotaDecision?,
    )
    private var restrictionRead: RestrictionRead? = null
    private val refresh = Runnable { requestRestrictionRefresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(STATE_VISIBILITY_RESULT_SENT) != true &&
            rejectLateInitialVisibility(savedInstanceState)
        ) return
        if (this is TaskLimitBlockActivity && !TaskControlLaunch.matches(this, firstCreation = savedInstanceState == null)) {
            restoreVisibilityAttempt(savedInstanceState, intent)
            failVisibility("target_task_mismatch")
            finish()
            return
        }
        val callerAdmitted = ControlActivityGuard.admit(
            this,
            restoring = savedInstanceState != null,
            requireResultCaller = this is TaskLimitBlockActivity,
        )
        if (!callerAdmitted) {
            if (this is TaskLimitBlockActivity) {
                restoreVisibilityAttempt(savedInstanceState, intent)
                failVisibility("caller_not_admitted")
            } else {
                // A rejected standalone page must close its blank window and report failure
                // to the originating attempt. No restriction content has been authorized.
                runCatching {
                    restoreVisibilityAttempt(savedInstanceState, intent)
                    android.util.Log.w("TimeStop", "BREAK_PAGE_STANDALONE_CALLER_REJECTED " +
                        "attempt=${visibilityAttemptId.take(12)}, task=$taskId")
                    failVisibility("caller_not_admitted")
                }
            }
            finish()
            return
        }
        if (AuthorityStartup.isReady) {
            initializePage(savedInstanceState)
            return
        }
        // A restored page must not initialize private repositories ahead of authority migration.
        startupPending = true
        startupSavedState = savedInstanceState?.let { Bundle(it) }
        restoreVisibilityAttempt(savedInstanceState, intent)
        val startupWaitStartedAt = SystemClock.elapsedRealtime()
        val taskAttempt = visibilityAttemptId.takeIf { this is TaskLimitBlockActivity }.orEmpty()
        if (taskAttempt.isNotBlank()) {
            android.util.Log.i("TimeStop", "BREAK_PAGE_AUTHORITY_WAIT task=$taskId attempt=$taskAttempt")
        }
        buildContent(GlobalSettings())
        showConfirmingCopy()
        parentUnlockView.visibility = View.GONE
        exitView.isEnabled = false
        val app = applicationContext
        io.execute {
            val ready = AuthorityStartup.awaitReady(app)
            handler.post {
                if (isFinishing || isDestroyed) return@post
                startupPending = false
                if (taskAttempt.isNotBlank()) {
                    val waitedMs = SystemClock.elapsedRealtime() - startupWaitStartedAt
                    android.util.Log.i("TimeStop", "BREAK_PAGE_AUTHORITY_RESULT task=$taskId attempt=$taskAttempt ready=$ready elapsedMs=$waitedMs")
                }
                if (!ready) {
                    failVisibility("authority_not_ready")
                    finishWithoutAnimation("authority_not_ready")
                    return@post
                }
                val saved = startupSavedState
                startupSavedState = null
                initializePage(saved)
                if (resumed && authorized && !isFinishing) resumeAuthorizedPage()
            }
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        checkTaskWindow()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        checkTaskWindow()
    }

    private fun checkTaskWindow(): Boolean {
        if (this is TaskLimitBlockActivity && !isFinishing && !TaskControlLaunch.matches(this)) {
            failVisibility("target_became_windowed")
            finishWithoutAnimation("target_became_windowed")
            return false
        }
        return !isFinishing
    }

    private fun initializePage(savedInstanceState: Bundle?) {
        if (savedInstanceState?.getBoolean(STATE_VISIBILITY_RESULT_SENT) != true &&
            rejectLateInitialVisibility(savedInstanceState)
        ) return
        restoreVisibilityAttempt(savedInstanceState, intent)
        if (this is TaskLimitBlockActivity &&
            !ControlActivityGuard.admitTaskCaller(this, intent.getStringExtra(EXTRA_TARGET_PACKAGE))
        ) {
            failVisibility("caller_not_admitted")
            finishWithoutAnimation("caller_not_admitted")
            return
        }
        savedInstanceState?.let { saved ->
            readResultReceiver(saved, STATE_DUPLICATE_RECEIVER)?.let { receiver ->
                pendingDuplicateVisibility = PendingDuplicateVisibility(receiver,
                    saved.getString(STATE_DUPLICATE_ATTEMPT).orEmpty(), saved.getLong(STATE_DUPLICATE_DEADLINE))
            }
        }

        runtimeIdentity = savedInstanceState?.getBundle("control_runtime_identity")
        targetExitTransport = savedInstanceState?.getBundle("target_exit_transport")
        taskExitPendingReason = savedInstanceState?.getString("target_exit_pending_reason").orEmpty()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) {
                onBackPressed()
            }
        }
        val restored = restoreTrustedState(savedInstanceState)
        if (restored) restoreParentAuthState(savedInstanceState)
        if (!restored && !consumeBreakSession(intent)) {
            diagnostic(
                "WARN",
                intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty(),
                "BREAK_PAGE_TOKEN_REJECTED",
                "source=onCreate, nonRoot=${intent.getBooleanExtra(EXTRA_NON_ROOT, false)}",
            )
            failVisibility("token_rejected")
            finishWithoutAnimation("token_rejected")
            return
        }
        if (!claimActivePage()) {
            diagnostic(
                "INFO",
                intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty(),
                "BREAK_PAGE_DUPLICATE_SUPPRESSED",
                "source=onCreate",
            )
            failVisibility("duplicate_break_page")
            finishWithoutAnimation("duplicate_break_page")
            return
        }
        authorized = true
        val retained = lastNonConfigurationInstance as? RetainedPage
        taskExitAttempt = retained?.exit?.takeIf {
            it.matches(exitIdentity(),
                targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA))
        }
        taskExitAttempt?.let {
            taskExitInFlight = true
            taskExitPendingReason = it.reason
        }
        buildContent()
        if (restored) {
            applyPageCopy(RuleRepository(this).getGlobalSettings())
            showConfirmingCopy()
        } else {
            applyTrustedIntent(intent)
        }
        // A pre-0.11 Hook process sends no control session id, so the provider claim can never
        // succeed for it. That page only carries restart guidance (no PIN entry), and closing it
        // instantly would hide the very instructions it exists to show.
        if (controlSessionId.isNotBlank()) {
            val failure = claimRestrictionUiFailure()
            if (failure != null) {
                diagnostic("INFO", targetPackage, "BREAK_PAGE_CLAIM_REJECTED", "reason=$failure")
                failVisibility(failure)
                finishWithoutAnimation(failure)
                return
            }
        }
        if (restored) restoreSharedPageCheckpoint(savedInstanceState, retained)
        if (this is TaskLimitBlockActivity && !watchTargetProcess()) return
        diagnostic(
            "INFO",
            targetPackage,
            if (restored) "BREAK_PAGE_ACTIVITY_RECREATED" else "BREAK_PAGE_ACTIVITY_CREATED",
            "attempt=${launchAttemptId.take(12)}, nonRoot=$nonRoot, restored=$restored, " +
                "round=${extensionRoundId.ifBlank { controlSessionId }}, instance=${System.identityHashCode(this)}",
        )
    }

    private fun watchTargetProcess(): Boolean {
        val transport = targetExitTransport ?: return true
        if (transport.getInt(TargetTaskExitBridge.TASK_ID, -1) != taskId) return true
        val binder = transport.getBinder(TargetTaskExitBridge.EXTRA) ?: return true
        watchedTargetBinder = binder
        return try {
            binder.linkToDeath(targetProcessDeath, 0)
            true
        } catch (_: RemoteException) {
            finishAfterTargetProcessDeath()
            false
        }
    }

    private fun finishAfterTargetProcessDeath() {
        if (watchedTargetBinder == null || !authorized || isFinishing || isDestroyed) return
        // This page belongs to the original caller. Leaving it in the task can consume the
        // next launcher entry after Android removes the original target Activity.
        failVisibility("target_process_died")
        finishWithoutAnimation("target_process_died")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (startupPending) {
            startupSavedState?.let(outState::putAll)
            super.onSaveInstanceState(outState)
            return
        }
        outState.putBundle("target_exit_transport", targetExitTransport)
        outState.putString(STATE_VISIBILITY_ATTEMPT_ID, visibilityAttemptId)
        outState.putParcelable(STATE_VISIBILITY_RECEIVER, visibilityReceiver)
        outState.putBoolean(STATE_VISIBILITY_RESULT_SENT, visibilityResultSent)
        sharedPageCheckpoint?.takeIf(::matchesSharedPageCheckpoint)?.let {
            outState.putString(STATE_SHARED_PAGE_CHECKPOINT, it.savedId)
        }
        pendingDuplicateVisibility?.let { pending ->
            outState.putParcelable(STATE_DUPLICATE_RECEIVER, pending.receiver)
            outState.putString(STATE_DUPLICATE_ATTEMPT, pending.attemptId)
            outState.putLong(STATE_DUPLICATE_DEADLINE, pending.deadlineElapsed)
        }
        outState.putString("target_exit_pending_reason",
            taskExitPendingReason.takeIf { taskExitInFlight || sharedExitForfeit != null || it == "user_exit" })
        super.onSaveInstanceState(outState)

        outState.putString(STATE_EXTENSION_ROUND_ID, extensionRoundId)
        outState.putBoolean(EXTRA_EXTENSION_ENTRY_EXPIRED, entryExpiredFor(currentRestrictionEntryScope()))
        outState.putBundle("control_runtime_identity", runtimeIdentity)
        if (parentAuthInFlight && parentAuthToken.isNotBlank()) {
            outState.putString(STATE_PARENT_AUTH_TOKEN, parentAuthToken)
            outState.putString(STATE_PARENT_AUTH_SESSION, parentAuthSessionId)
            outState.putLong(STATE_PARENT_AUTH_DEADLINE, parentAuthDeadlineElapsed)
        }
        if (!BreakSessionPolicy.mayRestoreAuthorizedActivity(authorized, targetPackage)) return
        outState.putBoolean(STATE_AUTHORIZED, true)
        outState.putString(STATE_TARGET_PACKAGE, targetPackage)
        outState.putString(STATE_LAUNCH_ATTEMPT_ID, launchAttemptId)
        outState.putString(STATE_CONFIRMED_ATTEMPT_ID, confirmedAttemptId)
        outState.putLong(STATE_RULE_VERSION, initialRuleVersion)
        outState.putLong(STATE_GROUP_VERSION, initialGroupVersion)
        outState.putLong(STATE_RUNTIME_REVISION, initialRuntimeRevision)
        outState.putLong(STATE_GROUP_RUNTIME_REVISION, initialGroupRuntimeRevision)
        outState.putLong(STATE_COOLDOWN_ENDS_AT, cooldownEndsAtMillis)
        outState.putLong(STATE_SESSION_RESET_AT, sessionResetAtMillis)
        outState.putString(STATE_REACHED_KINDS, reachedKinds.joinToString(",") { it.name })
        outState.putBoolean(STATE_HAS_REACHED_KINDS, hasReachedKinds)
        outState.putString(STATE_DAY_TOKEN, initialDayToken)
        outState.putBoolean(STATE_ENGLISH, english)
        outState.putBoolean(STATE_NON_ROOT, nonRoot)
        outState.putBoolean(STATE_AD_ONLY, adOnly)
        outState.putString(STATE_INCIDENT_ID, restrictionIncidentId)
        outState.putString(STATE_CONTROL_SESSION_ID, controlSessionId)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (visibilityDeadlinePassed(intent)) {
            failIncomingVisibility(intent, "visibility_deadline_elapsed")
            return
        }
        if (this is TaskLimitBlockActivity) {
            failIncomingVisibility(intent, "task_page_requires_fresh_launch")
            return
        }
        if (startupPending) {
            failIncomingVisibility(intent, "authority_starting")
            return
        }
        if (!consumeBreakSession(intent)) {
            diagnostic(
                "WARN",
                intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty(),
                "BREAK_PAGE_TOKEN_REJECTED",
                "source=onNewIntent, nonRoot=${intent.getBooleanExtra(EXTRA_NON_ROOT, false)}",
            )
            failIncomingVisibility(intent, "token_rejected")
            return
        }
        val previousSessionId = controlSessionId
        val incomingPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
        val incomingSessionId = intent.getStringExtra(EXTRA_CONTROL_SESSION_ID).orEmpty()
        val incomingRuleVersion = intent.getLongExtra(EXTRA_RULE_VERSION, Long.MIN_VALUE)
        val incomingGroupVersion = intent.getLongExtra(EXTRA_GROUP_VERSION, Long.MIN_VALUE)
        if (parentAuthInFlight && (incomingSessionId != parentAuthSessionId ||
                incomingRuleVersion != initialRuleVersion || incomingGroupVersion != initialGroupVersion)) {
            failIncomingVisibility(intent, "parent_auth_handoff_active")
            return
        }
        val incomingIncidentId = intent.getStringExtra(EXTRA_INCIDENT_ID)
            .orEmpty()
            .ifBlank {
                intent.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID)
                    .orEmpty()
                    .ifBlank { "break:$incomingPackage:$incomingSessionId" }
            }
        val sharedHandoff = incomingPackage != targetPackage && !parentAuthInFlight &&
            replacesSharedRestriction(this, intent)
        if (incomingPackage != targetPackage && !sharedHandoff) {
            diagnostic(
                "INFO",
                incomingPackage,
                "BREAK_PAGE_DUPLICATE_SUPPRESSED",
                "source=onNewIntent active=${restrictionIncidentId.take(48)} incoming=${incomingIncidentId.take(48)}",
            )
            failIncomingVisibility(intent, "duplicate_break_page")
            return
        }
        val previousRuntime = if (sharedHandoff && restrictionUiOwned)
            Triple(targetPackage, restrictionIncidentId, runtimeIdentity) else null
        // Same rule as onCreate: a legacy Hook process has no session id to claim with.
        val claimFailure = if (incomingSessionId.isNotBlank()) claimRestrictionUiFailure(
                incomingPackage,
                incomingIncidentId,
                incomingSessionId,
                incomingRuleVersion,
                incomingGroupVersion,
            ) else null
        if (claimFailure != null) {
            val existingPageIsAuthoritative = claimFailure == "duplicate_restriction_ui" &&
                authorized && incomingIncidentId == restrictionIncidentId
            diagnostic(
                "INFO",
                incomingPackage,
                "BREAK_PAGE_DUPLICATE_SUPPRESSED",
                "source=onNewIntent active=${restrictionIncidentId.take(48)} incoming=${incomingIncidentId.take(48)} existingPageIsAuthoritative=$existingPageIsAuthoritative",
            )
            if (existingPageIsAuthoritative && intent.getBooleanExtra(EXTRA_INDEPENDENT_VISIBILITY_ACCEPTANCE, false)) {
                // The duplicate was not admitted as this page's opening. It cannot borrow its proof.
                revokeSharedPagePresentation()
                sharedPageCheckpoint = null
                extensionFlow?.refresh()
                failIncomingVisibility(intent, claimFailure)
            } else if (existingPageIsAuthoritative) {
                queueDuplicateVisibility(intent)
            } else {
                failIncomingVisibility(intent, claimFailure)
            }
            return
        }
        previousRuntime?.let { (pkg, incident, identity) -> sendRestrictionUiRelease(pkg, incident, identity) }
        setIntent(intent)
        val incomingAttemptId = intent.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID).orEmpty()
        if (visibilityAttemptId.isNotBlank() && visibilityAttemptId != incomingAttemptId) {
            completeVisibility(false, "replaced_by_new_attempt")
        }
        applyTrustedIntent(intent)
        scheduleTaskFrontFallback()
        diagnostic(
            "INFO",
            targetPackage,
            "BREAK_PAGE_ACTIVITY_NEW_INTENT",
            "attempt=${launchAttemptId.take(12)}, sessionAdopted=${incomingSessionId != previousSessionId}, nonRoot=$nonRoot",
        )
        handler.post { confirmNonRootForegroundIfReady() }
    }

    override fun onResume() {
        super.onResume()
        if (!checkTaskWindow()) return
        if (watchedTargetBinder?.isBinderAlive == false) {
            finishAfterTargetProcessDeath()
            return
        }
        resumed = true
        if (!authorized) return
        resumeAuthorizedPage()
    }

    private fun resumeAuthorizedPage() {
        activeRestrictionTarget = targetPackage
        ensureCurrentTheme()
        diagnostic(
            "INFO",
            targetPackage,
            "BREAK_PAGE_ACTIVITY_RESUMED",
            "attempt=${launchAttemptId.take(12)}, hasFocus=${hasWindowFocus()}",
        )
        confirmVisibilityOnNextFrame()
        confirmDuplicateVisibilityOnNextFrame()
        scheduleDuplicateVisibilityTimeout()
        handler.post { confirmNonRootForegroundIfReady() }
        if (parentAuthInFlight && parentAuthToken.isNotBlank()) scheduleParentAuthPoll(parentAuthToken)
        observeTaskExit()
        if (taskExitPendingReason.isNotBlank() && !taskExitInFlight && sharedExitForfeit == null) {
            val reason = taskExitPendingReason
            taskExitPendingReason = ""
            handler.post { exitBoundTarget(reason) }
        }
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    override fun onPause() {
        revokeSharedPagePresentation()
        resumed = false
        invalidateRestrictionRead()
        taskExitAttempt?.observe(null)
        cancelTaskFrontFallback("activity_paused", reportSkipped = false)
        handler.removeCallbacks(refresh)
        clearActiveRestrictionTarget()
        if (authorized) {
            diagnostic(
                "INFO",
                targetPackage,
                "BREAK_PAGE_ACTIVITY_PAUSED",
                "attempt=${launchAttemptId.take(12)}, finishing=$isFinishing",
            )
        }
        super.onPause()
    }

    override fun onStop() {
        if (!isChangingConfigurations && !parentAuthInFlight) {
            extensionFlow?.closeOnDeparture()
            if (usesSharedExtensionHandoff()) extensionFlow = null
        }
        super.onStop()
    }

    override fun onDestroy() {
        revokeSharedPagePresentation()
        watchedTargetBinder?.let { binder ->
            runCatching { binder.unlinkToDeath(targetProcessDeath, 0) }
        }
        watchedTargetBinder = null
        resumed = false
        extensionFlow?.detach()
        extensionFlow = null
        invalidateRestrictionRead()
        parentAuthGeneration++
        taskExitAttempt?.observe(null)
        if (!isChangingConfigurations) taskExitAttempt?.dispose()
        cancelTaskFrontFallback("activity_destroyed", reportSkipped = false)
        if (isFinishing) failVisibility("activity_destroyed_before_visible")
        if (isFinishing) {
            pendingDuplicateVisibility?.let { pending ->
                sendVisibilityResult(
                    pending.receiver,
                    pending.attemptId,
                    false,
                    "activity_destroyed_before_visible",
                )
            }
        }
        pendingDuplicateVisibility = null
        duplicateVisibilityTimeout?.let(handler::removeCallbacks)
        duplicateVisibilityTimeout = null
        handler.removeCallbacksAndMessages(null)
        parentAuthPoll = null
        clearActiveRestrictionTarget()
        releaseActivePage()
        if (isFinishing) releaseRestrictionUi()
        if (authorized && nonRoot && isFinishing) {
            TimeStopAccessibilityService.notifyRestrictionPageClosed(targetPackage)
        }
        io.shutdown()
        super.onDestroy()
    }

    override fun onRetainNonConfigurationInstance(): Any? = RetainedPage(
        taskExitAttempt, sharedPageCheckpoint?.takeIf { isChangingConfigurations && !isFinishing },
        extensionEntryScope, extensionEntryPresentation, sharedSubmission,
    )

    private fun clearActiveRestrictionTarget() {
        synchronized(ACTIVE_PAGE_LOCK) {
            if (activePage?.get() === this && activeRestrictionTarget == targetPackage) activeRestrictionTarget = null
        }
    }

    private fun usesSharedExtensionHandoff(): Boolean = !nonRoot && initialGroupVersion > 0L &&
        extensionRoundId.isNotBlank()

    private fun replacesSharedRestriction(existing: LimitBlockActivity, source: android.content.Intent = intent): Boolean {
        if (!existing.usesSharedExtensionHandoff() || source.getBooleanExtra(EXTRA_NON_ROOT, false)) return false
        val incoming = source.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
        val round = source.getStringExtra(EXTRA_EXTENSION_ROUND_ID).orEmpty()
        val process = source.getStringExtra(EXTRA_CONTROL_SESSION_ID).orEmpty()
        if (round.isBlank() || round != existing.extensionRoundId || process.isBlank()) return false
        return runCatching {
            val repo = RuleRepository(applicationContext)
            val group = repo.groupForPackage(incoming) ?: return@runCatching false
            val sameGroup = repo.groupForPackage(existing.targetPackage)?.id == group.id
            val active = repo.getGroupPerLaunchSession(group.id)
            sameGroup && group.enabled && group.perLaunchEnabled && active.sessionId == round &&
                active.bootCount == com.liuml.apptimelimiter.core.CooldownClock.bootCount(applicationContext) &&
                active.groupVersion == source.getLongExtra(EXTRA_GROUP_VERSION, -1L) &&
                active.activeOwnerId.startsWith("$incoming|$process:")
        }.getOrDefault(false)
    }

    private fun claimActivePage(): Boolean = synchronized(ACTIVE_PAGE_LOCK) {
        val existing = activePage?.get()
        if (existing != null && existing !== this && !existing.isFinishing && !existing.isDestroyed) {
            if (!replacesSharedRestriction(existing)) return false
            existing.extensionFlow?.detach()
            existing.extensionFlow = null
            existing.finishWithoutAnimation("group_restriction_handoff")
        }
        activePage = WeakReference(this)
        true
    }

    private fun releaseActivePage() = synchronized(ACTIVE_PAGE_LOCK) {
        if (activePage?.get() === this) activePage = null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && requiresIndependentAcceptance()) revokeSharedPagePresentation()
        extensionFlow?.refresh()
        if (hasFocus) {
            cancelTaskFrontFallback("window_focused", reportSkipped = true)
            confirmVisibilityOnNextFrame()
            confirmDuplicateVisibilityOnNextFrame()
            confirmNonRootForegroundIfReady()
            reconcileSharedSubmission()
        }
    }

    private fun scheduleTaskFrontFallback() {
        if (this is TaskLimitBlockActivity) return
        if (isFinishing || isDestroyed || parentAuthInFlight) return
        if (isWindowActuallyVisible()) {
            diagnostic(
                "INFO",
                targetPackage,
                "BREAK_PAGE_TASK_FRONT_SKIPPED",
                "reason=already_visible, taskId=$taskId",
            )
            return
        }
        taskFrontFallback?.let(handler::removeCallbacks)
        val fallback = Runnable {
            taskFrontFallback = null
            if (isFinishing || isDestroyed || !resumed || parentAuthInFlight) return@Runnable
            if (isWindowActuallyVisible()) {
                diagnostic(
                    "INFO",
                    targetPackage,
                    "BREAK_PAGE_TASK_FRONT_SKIPPED",
                    "reason=visible_before_fallback, taskId=$taskId",
                )
                return@Runnable
            }
            val moved = runCatching {
                val manager = getSystemService(ActivityManager::class.java)
                    ?: error("activity_manager_unavailable")
                manager.moveTaskToFront(taskId, ActivityManager.MOVE_TASK_NO_USER_ACTION)
            }.isSuccess
            diagnostic(
                if (moved) "INFO" else "WARN",
                targetPackage,
                if (moved) "BREAK_PAGE_TASK_FRONT_FALLBACK" else "BREAK_PAGE_TASK_FRONT_FALLBACK_FAILED",
                "taskId=$taskId, hasFocus=false",
            )
        }
        taskFrontFallback = fallback
        handler.postDelayed(fallback, TASK_FRONT_FALLBACK_DELAY_MS)
    }

    private fun cancelTaskFrontFallback(reason: String, reportSkipped: Boolean) {
        val pending = taskFrontFallback ?: return
        handler.removeCallbacks(pending)
        taskFrontFallback = null
        if (reportSkipped) {
            diagnostic(
                "INFO",
                targetPackage,
                "BREAK_PAGE_TASK_FRONT_SKIPPED",
                "reason=$reason, taskId=$taskId",
            )
        }
    }

    private fun restoreVisibilityAttempt(state: Bundle?, source: Intent) {
        val restoredAttemptId = state?.getString(STATE_VISIBILITY_ATTEMPT_ID).orEmpty()
        if (restoredAttemptId.isNotBlank()) {
            visibilityAttemptId = restoredAttemptId
            visibilityReceiver = state?.let { readResultReceiver(it, STATE_VISIBILITY_RECEIVER) }
            visibilityResultSent = state?.getBoolean(STATE_VISIBILITY_RESULT_SENT, false) == true
            return
        }
        visibilityAttemptId = source.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID).orEmpty()
        visibilityReceiver = readResultReceiver(source, EXTRA_VISIBILITY_RECEIVER)
        visibilityResultSent = false
    }

    private fun readResultReceiver(source: Intent, key: String): ResultReceiver? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            source.getParcelableExtra(key, ResultReceiver::class.java)
        } else {
            @Suppress("DEPRECATION")
            source.getParcelableExtra(key)
        }

    private fun readResultReceiver(source: Bundle, key: String): ResultReceiver? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            source.getParcelable(key, ResultReceiver::class.java)
        } else {
            @Suppress("DEPRECATION")
            source.getParcelable(key)
        }

    private fun hasConfirmedRestrictionVisibility(): Boolean =
        if (nonRoot) launchAttemptId.isBlank() || confirmedAttemptId == launchAttemptId
        else visibilityReceiver == null || visibilityResultSent

    private fun visibilityDeadlinePassed(source: Intent): Boolean =
        SystemClock.elapsedRealtime() >= source.getLongExtra(EXTRA_VISIBILITY_DEADLINE, Long.MAX_VALUE)

    private fun rejectLateInitialVisibility(state: Bundle?): Boolean {
        if (!visibilityDeadlinePassed(intent)) return false
        restoreVisibilityAttempt(state, intent)
        finishWithoutAnimation("visibility_deadline_elapsed")
        failVisibility("visibility_deadline_elapsed")
        return true
    }

    private fun confirmVisibilityOnNextFrame() {
        if (!authorized || visibilityAttemptId.isBlank()) return
        if (visibilityResultSent) {
            confirmSharedPageFrame()
            return
        }
        window.decorView.post {
            if (isFinishing || isDestroyed || visibilityResultSent) return@post
            if (rejectLateInitialVisibility(null)) return@post
            if (isDirectExtensionLaunch() && !directExtensionVerified) return@post
            if (isWindowActuallyVisible()) completeVisibility(true, "attached_and_visible", SystemClock.elapsedRealtime())
        }
    }

    // The hint selects a stricter presentation policy. It cannot admit a caller or grant time.
    private fun isDirectExtensionLaunch(): Boolean =
        !nonRoot && !adOnly && intent.getBooleanExtra(EXTRA_DIRECT_EXIT_EXTENSION, false)

    private fun requiresIndependentAcceptance(): Boolean = this !is TaskLimitBlockActivity &&
        isDirectExtensionLaunch() && usesSharedExtensionHandoff() &&
        !intent.getStringExtra(EXTRA_SHARED_EXTENSION_LAUNCH).isNullOrBlank()

    private fun sharedEntryProof(): SharedExtensionPageProof? = visibleSharedPage?.takeIf {
        it.isLive() && it.independent?.entryIsCurrent(SystemClock.elapsedRealtime()) != false
    }

    private fun isWindowActuallyVisible(): Boolean = ControlPanelMount.isActuallyVisible(window.decorView)

    private fun queueDuplicateVisibility(source: Intent) {
        val attemptId = source.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID).orEmpty()
        val receiver = readResultReceiver(source, EXTRA_VISIBILITY_RECEIVER) ?: return
        pendingDuplicateVisibility?.let { previous ->
            sendVisibilityResult(
                previous.receiver,
                previous.attemptId,
                false,
                "replaced_by_new_duplicate_attempt",
            )
        }
        duplicateVisibilityTimeout?.let(handler::removeCallbacks)
        val pending = PendingDuplicateVisibility(receiver, attemptId,
            minOf(SystemClock.elapsedRealtime() + DUPLICATE_VISIBILITY_TIMEOUT_MS,
                source.getLongExtra(EXTRA_VISIBILITY_DEADLINE, Long.MAX_VALUE)))
        pendingDuplicateVisibility = pending
        confirmDuplicateVisibilityOnNextFrame()
        scheduleDuplicateVisibilityTimeout()
    }

    private fun scheduleDuplicateVisibilityTimeout() {
        val pending = pendingDuplicateVisibility ?: return
        duplicateVisibilityTimeout?.let(handler::removeCallbacks)
        val timeout = Runnable {
            if (pendingDuplicateVisibility !== pending) return@Runnable
            pendingDuplicateVisibility = null
            duplicateVisibilityTimeout = null
            sendVisibilityResult(
                pending.receiver,
                pending.attemptId,
                false,
                "duplicate_break_page_not_visible",
            )
        }
        duplicateVisibilityTimeout = timeout
        handler.postDelayed(timeout, (pending.deadlineElapsed - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L))
    }

    private fun confirmDuplicateVisibilityOnNextFrame() {
        val pending = pendingDuplicateVisibility ?: return
        window.decorView.post {
            if (pendingDuplicateVisibility !== pending) return@post
            if (!authorized || isFinishing || isDestroyed || !isWindowActuallyVisible() ||
                (isDirectExtensionLaunch() && !directExtensionVerified) ||
                SystemClock.elapsedRealtime() >= pending.deadlineElapsed
            ) return@post
            pendingDuplicateVisibility = null
            duplicateVisibilityTimeout?.let(handler::removeCallbacks)
            duplicateVisibilityTimeout = null
            sendVisibilityResult(
                pending.receiver,
                pending.attemptId,
                true,
                "duplicate_existing_page_visible",
            )
        }
    }

    private fun failVisibility(reason: String) = completeVisibility(false, reason)

    private fun failIncomingVisibility(source: Intent, reason: String) {
        val attemptId = source.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID).orEmpty()
        val receiver = readResultReceiver(source, EXTRA_VISIBILITY_RECEIVER) ?: return
        sendVisibilityResult(receiver, attemptId, false, reason)
    }

    private fun completeVisibility(shown: Boolean, reason: String, observed: Long = 0L) {
        if (visibilityResultSent) return
        val receiver = visibilityReceiver ?: return
        visibilityResultSent = true
        if (shown && requiresIndependentAcceptance()) {
            val identity = sharedPageIdentity()
            val binder = targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA)
            val checkpoint = if (identity != null && binder != null)
                SharedPageCheckpoint(identity, binder, visibilityAttemptId, taskId, needsIndependentAcceptance = true)
                    .takeIf(::matchesSharedPageCheckpoint) else null
            if (checkpoint == null) {
                sendVisibilityResult(receiver, visibilityAttemptId, false, "independent_presentation_unbound")
                return
            }
            val presentation = checkNotNull(checkpoint.independent)
            sharedPageCheckpoint = checkpoint
            val reply = object : ResultReceiver(handler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    val accepted = TargetTaskExitBridge.readPresentation(resultData) ?: return
                    if (resultCode != TargetTaskExitBridge.PRESENTATION_ACCEPTED || !presentation.acknowledge(accepted)) return
                    if (sharedPageCheckpoint === checkpoint && !isDestroyed) confirmSharedPageFrame()
                }
            }
            sendVisibilityResult(receiver, visibilityAttemptId, true, reason, observed) { payload ->
                TargetTaskExitBridge.writePresentation(payload, presentation.binding)
                payload.putParcelable(TargetTaskExitBridge.PRESENTATION_REPLY, reply)
            }
            return
        }
        if (shown) {
            val identity = sharedPageIdentity()
            val binder = targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA)
            if (identity != null && binder != null) {
                val checkpoint = SharedPageCheckpoint(identity, binder, visibilityAttemptId, taskId)
                if (matchesSharedPageCheckpoint(checkpoint)) {
                    sharedPageCheckpoint = checkpoint
                    publishSharedPage(checkpoint)
                }
            }
        }
        sendVisibilityResult(receiver, visibilityAttemptId, shown, reason)
        if (shown) extensionFlow?.refresh()
    }

    private fun restoreSharedPageCheckpoint(state: Bundle?, retained: RetainedPage?) {
        if (state?.getBoolean(STATE_VISIBILITY_RESULT_SENT) != true || retained == null) return
        val checkpoint = retained.shared ?: return
        if (state.getString(STATE_SHARED_PAGE_CHECKPOINT) != checkpoint.savedId ||
            !matchesSharedPageCheckpoint(checkpoint)) return
        sharedPageCheckpoint = checkpoint
        sharedSubmission = retained.submission?.takeIf { it.page === checkpoint }
        // This exact opening had a committed visible frame before the original tap.
        // A quota preview after commit must not end a recreated direct page before receipt lookup.
        if (isDirectExtensionLaunch() && sharedSubmission != null) directExtensionVerified = true
        if (retained.entryScope != null && retained.entryScope == currentRestrictionEntryScope()) {
            extensionEntryScope = retained.entryScope
            extensionEntryPresentation = retained.entryPresentation
        }
    }

    private fun confirmSharedPageFrame() {
        val checkpoint = sharedPageCheckpoint ?: return
        val decor = window.decorView
        if (checkpoint.independent?.isAcknowledged() == false ||
            visibleSharedPage?.isLive() == true || sharedPagePreDraw != null ||
            !resumed || !hasWindowFocus() || !decor.isAttachedToWindow) return
        val observer = decor.viewTreeObserver
        sharedPagePreDraw = android.view.ViewTreeObserver.OnPreDrawListener {
            if (checkpoint === sharedPageCheckpoint && hasWindowFocus() && isWindowActuallyVisible() &&
                (!isDirectExtensionLaunch() || directExtensionVerified)) {
                clearSharedPagePreDraw()
                val publish = Runnable {
                    if (checkpoint === sharedPageCheckpoint && hasWindowFocus()) publishSharedPage(checkpoint)
                }
                if (Build.VERSION.SDK_INT >= 29 && decor.isHardwareAccelerated) {
                    observer.registerFrameCommitCallback { decor.post(publish) }
                } else {
                    decor.post(publish)
                }
            }
            true
        }.also(observer::addOnPreDrawListener)
        decor.invalidate()
    }

    private fun clearSharedPagePreDraw() {
        val listener = sharedPagePreDraw ?: return
        val observer = window.decorView.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(listener)
        sharedPagePreDraw = null
    }

    private fun sharedPageIdentity(): SharedExtensionIdentity? {
        if (!authorized || !restrictionUiOwned || !usesSharedExtensionHandoff()) return null
        val generation = runtimeIdentity?.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, Long.MIN_VALUE)
            ?.takeIf { it >= 0L } ?: return null
        val originalTask = targetExitTransport?.getInt(TargetTaskExitBridge.TASK_ID, -1)
            ?.takeIf { it >= 0 } ?: return null
        val handoff = intent.getStringExtra(EXTRA_SHARED_EXTENSION_LAUNCH).orEmpty()
        if (handoff.isBlank() || handoff.length > 64) return null
        return SharedExtensionIdentity(targetPackage, controlSessionId, restrictionIncidentId, extensionRoundId,
            "$initialRuleVersion|$initialGroupVersion|$generation", originalTask, handoff)
    }

    private fun matchesSharedPageCheckpoint(checkpoint: SharedPageCheckpoint): Boolean {
        val intentTarget = TargetTaskExitBridge.transport(intent.extras)
        return checkpoint.pageTask == taskId && checkpoint.attempt == visibilityAttemptId &&
            checkpoint.attempt == launchAttemptId && checkpoint.attempt == intent.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID) &&
            checkpoint.identity == sharedPageIdentity() &&
            checkpoint.identity.packageName == intent.getStringExtra(EXTRA_TARGET_PACKAGE) &&
            checkpoint.identity.processSession == intent.getStringExtra(EXTRA_CONTROL_SESSION_ID) &&
            checkpoint.identity.incident == intent.getStringExtra(EXTRA_INCIDENT_ID) &&
            checkpoint.identity.round == intent.getStringExtra(EXTRA_EXTENSION_ROUND_ID) &&
            checkpoint.binder == targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA) &&
            checkpoint.binder == intentTarget.getBinder(TargetTaskExitBridge.EXTRA) &&
            checkpoint.identity.originalTaskId == intentTarget.getInt(TargetTaskExitBridge.TASK_ID, -1) &&
            checkpoint.binder.isBinderAlive
    }

    private fun publishSharedPage(checkpoint: SharedPageCheckpoint) {
        if (visibleSharedPage?.isLive() == true || !resumed || isFinishing || isDestroyed ||
            (isDirectExtensionLaunch() && !directExtensionVerified) || !isWindowActuallyVisible() ||
            !matchesSharedPageCheckpoint(checkpoint)) return
        if (requiresIndependentAcceptance() &&
            (checkpoint.independent?.isAcknowledged() != true || !hasWindowFocus())) return
        val proof = SharedExtensionPageProof(checkpoint.identity, java.util.UUID.randomUUID().toString(),
            checkpoint.independent) { checkpoint.binder.isBinderAlive }
        synchronized(ACTIVE_PAGE_LOCK) {
            if (activePage?.get() !== this || activeRestrictionTarget != targetPackage) return
            visibleSharedPage = proof
        }
        if (checkpoint.independent != null) checkIndependentEntry(checkpoint, proof)
        extensionFlow?.refresh()
        reconcileSharedSubmission()
    }

    private fun currentIndependentPage(checkpoint: SharedPageCheckpoint, proof: SharedExtensionPageProof): Boolean =
        sharedPageCheckpoint === checkpoint && visibleSharedPage === proof && proof.isLive() &&
            resumed && !isFinishing && !isDestroyed && hasWindowFocus() && isWindowActuallyVisible() &&
            matchesSharedPageCheckpoint(checkpoint)

    private val refreshIndependentEntry = Runnable {
        val checkpoint = sharedPageCheckpoint ?: return@Runnable
        val proof = visibleSharedPage ?: return@Runnable
        checkIndependentEntry(checkpoint, proof)
    }

    private fun checkIndependentEntry(checkpoint: SharedPageCheckpoint, proof: SharedExtensionPageProof) {
        val presentation = checkpoint.independent ?: return
        if (!currentIndependentPage(checkpoint, proof)) return
        TargetTaskExitBridge.checkOriginalTask(checkpoint.binder, presentation.binding, handler) { observed ->
            if (!currentIndependentPage(checkpoint, proof)) return@checkOriginalTask
            presentation.updateEntry(observed)
            if (observed == 0L) presentation.invalidateProbes()
            extensionFlow?.refresh()
            handler.removeCallbacks(refreshIndependentEntry)
            handler.postDelayed(refreshIndependentEntry, 500L)
        }
    }

    private fun revokeSharedPagePresentation() {
        handler.removeCallbacks(refreshIndependentEntry)
        visibleSharedPage?.revoke()
        sharedPageCheckpoint?.independent?.invalidateProbes()
        visibleSharedPage = null
        clearSharedPagePreDraw()
    }

    private fun sendVisibilityResult(
        receiver: ResultReceiver,
        attemptId: String,
        shown: Boolean,
        reason: String,
        observed: Long = 0L,
        extra: (Bundle) -> Unit = {},
    ) {
        val payload = Bundle().apply {
            putString(EXTRA_LAUNCH_ATTEMPT_ID, attemptId)
            putString(EXTRA_VISIBILITY_RESULT_REASON, reason)
            putLong(EXTRA_VISIBILITY_RECORDED_ELAPSED, if (observed == 0L) SystemClock.elapsedRealtime() else observed)
            extra(this)
        }
        runCatching {
            receiver.send(
                if (shown) RESULT_VISIBILITY_SHOWN else RESULT_VISIBILITY_FAILED,
                payload,
            )
        }.onFailure {
            diagnostic(
                "WARN",
                targetPackage,
                "BREAK_PAGE_VISIBILITY_RECEIPT_FAILED",
                "attempt=${attemptId.take(12)}, shown=$shown, reason=$reason, error=${it.javaClass.simpleName}",
            )
        }
        diagnostic(
            "INFO",
            targetPackage,
            if (shown) "BREAK_PAGE_VISIBILITY_CONFIRMED" else "BREAK_PAGE_VISIBILITY_REJECTED",
            "attempt=${attemptId.take(12)}, reason=$reason",
        )
    }

    private fun confirmNonRootForegroundIfReady() {
        if (
            !hasWindowFocus() ||
            !isWindowActuallyVisible() ||
            !authorized ||
            !nonRoot ||
            launchAttemptId.isBlank() ||
            confirmedAttemptId == launchAttemptId
        ) return
        confirmedAttemptId = launchAttemptId
        diagnostic(
            "INFO",
            targetPackage,
            "BREAK_PAGE_ACTIVITY_FOCUSED",
            "attempt=${launchAttemptId.take(12)}",
        )
        if (
            !TimeStopAccessibilityService.notifyRestrictionPageShown(
                targetPackage,
                launchAttemptId,
            )
        ) {
            diagnostic(
                "WARN",
                targetPackage,
                "BREAK_PAGE_ACTIVITY_REJECTED",
                "attempt=${launchAttemptId.take(12)}, reason=stale_or_cancelled",
            )
            finishWithoutAnimation("stale_non_root_attempt")
        } else extensionFlow?.refresh()
    }

    @Deprecated("Back closes the active extension opportunity without leaving the break page.")
    override fun onBackPressed() {
        if (extensionFlowEligible) extensionFlow?.close()
    }

    private fun buildContent(
        settings: GlobalSettings = RuleRepository(this).getGlobalSettings(),
    ) {
        extensionFlow?.detach()
        extensionFlow = null
        val colors = TargetUiPalette.resolve(this, settings.themeMode, settings.themeColor)
        appliedThemeKey = "${settings.themeMode}/${settings.themeColor}/${colors.isDark}"
        window.statusBarColor = colors.background
        window.navigationBarColor = colors.background
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !colors.isDark
            isAppearanceLightNavigationBars = !colors.isDark
        }
        restrictionPanel = WindowRestrictionPanel(this, colors, intent.getBooleanExtra(EXTRA_ENGLISH, english),
            onExit = {
                leaveToHome()
            },
            onPin = {
                extensionFlow?.close()
                startParentUnlock()
            },
            onExtend = {},
        )
        controlPanel = restrictionPanel.content
        restrictionPanel.setAppIdentity(targetPackage)
        messageView = controlPanel.descriptionView
        extensionView = restrictionPanel.extendButton
        parentUnlockView = restrictionPanel.pinButton
        actionFeedbackView = controlPanel.feedbackView
        exitView = restrictionPanel.exitButton
        setContentView(restrictionPanel)
    }

    private fun consumeBreakSession(source: android.content.Intent): Boolean {
        val requestedPackage = source.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
        val token = source.getStringExtra(EXTRA_BREAK_SESSION_TOKEN).orEmpty()
        if (requestedPackage.isBlank()) return false
        if (token.isBlank()) {
            if (!source.getBooleanExtra(EXTRA_TOKENLESS_LAUNCH, false)) return false
            return if (this is TaskLimitBlockActivity) acceptSameTaskLaunch(source, requestedPackage)
            else acceptTokenlessLaunch(requestedPackage)
        }
        val extras = Bundle().apply {
            putString(RuleContract.KEY_BREAK_SESSION_TOKEN, token)
        }
        return runCatching {
            contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_CONSUME_BREAK_SESSION,
                requestedPackage,
                extras,
            )
        }.getOrNull()?.getBoolean(RuleContract.KEY_OK, false) == true
    }

    private fun acceptSameTaskLaunch(source: Intent, requestedPackage: String): Boolean {
        // onCreate already verified the task/window and Android's result caller. Recheck the
        // current rule after authority startup before accepting the Hook's restriction session.
        val session = source.getStringExtra(EXTRA_CONTROL_SESSION_ID).orEmpty()
        val admitted = session.isNotBlank() && !source.getBooleanExtra(EXTRA_NON_ROOT, false) &&
            !source.getBooleanExtra(EXTRA_AD_ONLY, false) && runCatching {
                val repository = RuleRepository(this)
                val settings = repository.getGlobalSettings()
                settings.protectionMode == ProtectionMode.XPOSED &&
                    settings.limitEnforcementMode == LimitEnforcementMode.EXTERNAL_BREAK_PAGE &&
                    RuleActivationPolicy.hasEffectiveRule(
                        repository.getRule(requestedPackage),
                        repository.groupForPackage(requestedPackage),
                    )
            }.getOrDefault(false)
        diagnostic(
            if (admitted) "INFO" else "WARN",
            requestedPackage,
            "BREAK_PAGE_TASK_AUTH",
            "task=$taskId, attempt=${source.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID).orEmpty().take(12)}, admitted=$admitted",
        )
        return admitted
    }

    /**
     * The authority cannot always mint a token: OEM startup managers (ColorOS among them) block a
     * cold provider start requested by another app, so the hook has no token when a limit fires.
     * Such a launch is only honoured when it provably comes from the blocked package itself and
     * that package is still a configured, enabled rule. The page then reads the authority from this
     * process, so no title, body or number is taken from the caller's intent.
     */
    private fun acceptTokenlessLaunch(requestedPackage: String): Boolean {
        val launchedFrom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launchedFromPackage
        } else {
            null
        }
        if (launchedFrom != requestedPackage) {
            diagnostic(
                "WARN",
                requestedPackage,
                "BREAK_PAGE_TOKENLESS_REJECTED",
                "reason=caller_mismatch, launchedFrom=$launchedFrom",
            )
            return false
        }
        val trusted = runCatching {
            val repository = RuleRepository(this)
            val rule = repository.getRule(requestedPackage)
            rule.enabled && requestedPackage in repository.configuredPackages()
        }.getOrDefault(false)
        if (!trusted) {
            diagnostic(
                "WARN",
                requestedPackage,
                "BREAK_PAGE_TOKENLESS_REJECTED",
                "reason=rule_not_configured",
            )
            return false
        }
        diagnostic(
            "INFO",
            requestedPackage,
            "BREAK_PAGE_TOKENLESS_ACCEPTED",
            "launchedFrom=$launchedFrom",
        )
        return true
    }

    private fun applyTrustedIntent(source: android.content.Intent) {
        revokeSharedPagePresentation()
        sharedPageCheckpoint = null
        if (sharedExitForfeit != null) taskExitPendingReason = ""
        sharedExitForfeit = null
        sharedSubmission = null
        invalidateRestrictionRead()
        directExtensionVerified = false
        restrictionRead = null
        restrictionDailyRow.clear()
        restrictionRemainingRow.clear()
        extensionFlow?.detach()
        extensionFlow = null
        extensionFlowEligible = false
        taskExitAttempt?.dispose()
        taskExitAttempt = null
        restrictionSnapshot = null
        restrictionNextAvailable = null
        restrictionUsage = ControlUsageSnapshot()
        targetPackage = source.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
        targetExitTransport = com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.transport(source.extras)
        taskExitInFlight = false
        taskExitFailedReason = ""
        taskExitPendingReason = ""
        launchAttemptId = source.getStringExtra(EXTRA_LAUNCH_ATTEMPT_ID).orEmpty()
        visibilityAttemptId = launchAttemptId
        visibilityReceiver = readResultReceiver(source, EXTRA_VISIBILITY_RECEIVER)
        visibilityResultSent = false
        lastRestrictionState = ""
        initialRuleVersion = source.getLongExtra(EXTRA_RULE_VERSION, Long.MIN_VALUE)
        initialGroupVersion = source.getLongExtra(EXTRA_GROUP_VERSION, Long.MIN_VALUE)
        initialRuntimeRevision = source.getLongExtra(EXTRA_RUNTIME_REVISION, Long.MIN_VALUE)
        initialGroupRuntimeRevision = source.getLongExtra(
            EXTRA_GROUP_RUNTIME_REVISION,
            Long.MIN_VALUE,
        )
        cooldownEndsAtMillis = source.getLongExtra(EXTRA_COOLDOWN_ENDS_AT, 0L)
        sessionResetAtMillis = source.getLongExtra(EXTRA_SESSION_RESET_AT, 0L)
        reachedKinds = source.getStringExtra(EXTRA_REACHED_KINDS)
            .orEmpty()
            .split(',')
            .mapNotNull { raw -> runCatching { QuotaKind.valueOf(raw) }.getOrNull() }
            .toSet()
        hasReachedKinds = source.hasExtra(EXTRA_REACHED_KINDS)
        initialDayToken = source.getStringExtra(EXTRA_DAY_TOKEN).orEmpty()
        english = source.getBooleanExtra(EXTRA_ENGLISH, false)
        nonRoot = source.getBooleanExtra(EXTRA_NON_ROOT, false)
        adOnly = source.getBooleanExtra(EXTRA_AD_ONLY, false)
        controlSessionId = source.getStringExtra(EXTRA_CONTROL_SESSION_ID).orEmpty()
        val incomingRound = source.getStringExtra(EXTRA_EXTENSION_ROUND_ID).orEmpty()

        extensionRoundId = incomingRound
        restrictionIncidentId = source.getStringExtra(EXTRA_INCIDENT_ID)
            .orEmpty()
            .ifBlank { launchAttemptId.ifBlank { "break:$targetPackage:$controlSessionId" } }
        val entryScope = currentRestrictionEntryScope()
        importedExpiredEntryScope = entryScope?.takeIf {
            source.getBooleanExtra(EXTRA_EXTENSION_ENTRY_EXPIRED, false) || importedExpiredEntryScope == it
        }
        val settings = RuleRepository(this).getGlobalSettings()
        val privatePinReady = ChildLockRepository(this).isEnabled()
        ensureCurrentTheme(settings, privatePinReady, renderCopy = false)
        applyPageCopy(settings, privatePinReady)
        // The target process can request a token for its own configured package. Never display
        // caller-provided copy, even with a valid token; all restriction text is derived from the
        // Provider snapshot below.
        showConfirmingCopy()
        scheduleRestrictionRefresh(0L)
    }

    private fun restoreTrustedState(state: Bundle?): Boolean {
        if (state == null) return false
        val restoredTarget = state.getString(STATE_TARGET_PACKAGE).orEmpty()
        if (
            !BreakSessionPolicy.mayRestoreAuthorizedActivity(
                savedAuthorized = state.getBoolean(STATE_AUTHORIZED, false),
                targetPackage = restoredTarget,
            )
        ) return false
        targetPackage = restoredTarget
        launchAttemptId = state.getString(STATE_LAUNCH_ATTEMPT_ID).orEmpty()
        visibilityAttemptId = state.getString(STATE_VISIBILITY_ATTEMPT_ID).orEmpty().ifBlank { launchAttemptId }
        visibilityReceiver = readResultReceiver(state, STATE_VISIBILITY_RECEIVER)
        visibilityResultSent = state.getBoolean(STATE_VISIBILITY_RESULT_SENT, false)
        confirmedAttemptId = state.getString(STATE_CONFIRMED_ATTEMPT_ID).orEmpty()
        initialRuleVersion = state.getLong(STATE_RULE_VERSION, Long.MIN_VALUE)
        initialGroupVersion = state.getLong(STATE_GROUP_VERSION, Long.MIN_VALUE)
        initialRuntimeRevision = state.getLong(STATE_RUNTIME_REVISION, Long.MIN_VALUE)
        initialGroupRuntimeRevision = state.getLong(STATE_GROUP_RUNTIME_REVISION, Long.MIN_VALUE)
        cooldownEndsAtMillis = state.getLong(STATE_COOLDOWN_ENDS_AT, 0L)
        sessionResetAtMillis = state.getLong(STATE_SESSION_RESET_AT, 0L)
        reachedKinds = state.getString(STATE_REACHED_KINDS)
            .orEmpty()
            .split(',')
            .mapNotNull { raw -> runCatching { QuotaKind.valueOf(raw) }.getOrNull() }
            .toSet()
        hasReachedKinds = state.getBoolean(STATE_HAS_REACHED_KINDS)
        initialDayToken = state.getString(STATE_DAY_TOKEN).orEmpty()
        english = state.getBoolean(STATE_ENGLISH, false)
        nonRoot = state.getBoolean(STATE_NON_ROOT, false)
        adOnly = state.getBoolean(STATE_AD_ONLY, false)
        restrictionIncidentId = state.getString(STATE_INCIDENT_ID).orEmpty()
        controlSessionId = state.getString(STATE_CONTROL_SESSION_ID).orEmpty()
        extensionRoundId = state.getString(STATE_EXTENSION_ROUND_ID).orEmpty()
        if (state.getBoolean(EXTRA_EXTENSION_ENTRY_EXPIRED)) {
            importedExpiredEntryScope = currentRestrictionEntryScope()
        }
        lastRestrictionState = ""
        return true
    }

    private fun showConfirmingCopy() {
        updateText(
            if (english) "Confirming restriction" else "正在确认限制状态",
            if (english) "Reading the current Time Stop rule…" else "正在读取时停中的当前规则…",
        )
    }

    private fun restoreParentAuthState(state: Bundle?) {
        val token = state?.getString(STATE_PARENT_AUTH_TOKEN).orEmpty()
        val session = state?.getString(STATE_PARENT_AUTH_SESSION).orEmpty()
        val deadline = state?.getLong(STATE_PARENT_AUTH_DEADLINE) ?: 0L
        if (token.isBlank() || session != controlSessionId || deadline <= 0L) return
        parentAuthToken = token
        parentAuthSessionId = session
        parentAuthDeadlineElapsed = deadline
        parentAuthInFlight = true
    }

    private fun ensureCurrentTheme(
        settings: GlobalSettings = RuleRepository(this).getGlobalSettings(),
        privatePinReady: Boolean = ChildLockRepository(this).isEnabled(),
        renderCopy: Boolean = true,
    ) {
        val colors = TargetUiPalette.resolve(this, settings.themeMode, settings.themeColor)
        val currentKey = "${settings.themeMode}/${settings.themeColor}/${colors.isDark}"
        if (currentKey == appliedThemeKey) return
        buildContent(settings)
        if (renderCopy && targetPackage.isNotBlank()) applyPageCopy(settings, privatePinReady)
    }

    private fun applyPageCopy(settings: GlobalSettings, privatePinReady: Boolean = ChildLockRepository(this).isEnabled()) {
        controlPanel.setAppIdentity(targetPackage)
        restrictionPanel.setExtensionOfferExpired(entryExpiredFor(currentRestrictionEntryScope()))
        renderRestrictionDetails()
        val quote = TimeQuotePolicy.select(
            enabled = settings.timeQuotesEnabled,
            builtInEnabled = settings.builtInTimeQuotesEnabled,
            customQuotes = settings.customTimeQuotes,
            english = english,
            seed = "break:$targetPackage:$launchAttemptId:$initialDayToken",
        )
        val baseHint = RestrictionPagePresentationPolicy.backgroundMediaHint(english)
        val sessionReady = controlSessionId.isNotBlank()
        val hint = when {
            settings.childLockEnabled && !privatePinReady -> if (english) {
                "$baseHint\nControl Lock PIN data is unavailable. Open Time Stop and set the PIN again."
            } else {
                "$baseHint\n管控锁 PIN 数据不可用，请打开时停重新设置 PIN"
            }
            settings.childLockEnabled && !sessionReady -> if (english) {
                "$baseHint\nThe target app is still using an older Hook. Force stop and reopen it to use PIN unlock."
            } else {
                "$baseHint\n目标应用仍在运行旧版 Hook，强停并重新打开后才能使用 PIN 解锁"
            }
            else -> baseHint
        }
        restrictionPanel.setAuxiliaryCopy(quote, hint)
        exitView.text = taskExitActionLabel()
        parentUnlockView.text = if (english) "Unlock with PIN" else "PIN 临时放行"
        parentUnlockView.visibility = if (
            settings.childLockEnabled && privatePinReady && sessionReady && restrictionRead?.pinQuotaAvailable != false &&
                (!isDirectExtensionLaunch() || directExtensionVerified)
        ) View.VISIBLE else View.GONE
        updateTemporaryAccessSection()
        bindPendingActions()
    }

    private fun invalidateRestrictionRead() {
        refreshGeneration++
        handler.removeCallbacks(refresh)
        // Keep the in-flight latch until its result returns; pause/resume must not queue reads.
    }

    private fun canRefreshRestriction(): Boolean = resumed && authorized &&
        !parentAuthInFlight && !taskExitInFlight && sharedExitForfeit == null &&
        !isFinishing && !isDestroyed && !io.isShutdown

    private fun scheduleRestrictionRefresh(delayMillis: Long = REFRESH_INTERVAL_MS) {
        handler.removeCallbacks(refresh)
        if (canRefreshRestriction()) handler.postDelayed(refresh, delayMillis)
    }

    private fun requestRestrictionRefresh() {
        if (!canRefreshRestriction() || refreshReadInFlight) return
        if (targetPackage.isBlank()) {
            finishWithoutAnimation("blank_target")
            return
        }
        val expected = refreshGeneration
        val requestedPackage = targetPackage
        val requestedSession = controlSessionId
        val requestedRound = extensionRoundId.ifBlank { requestedSession }
        val requestedNonRoot = nonRoot
        val app = applicationContext
        refreshReadInFlight = true
        io.execute {
            val result = runCatching {
                check(AuthorityStartup.awaitReady(app))
                val repository = RuleRepository(app)
                val settings = repository.getGlobalSettings()
                val prerequisites = !requestedNonRoot || (settings.protectionMode.usesNonRoot &&
                    NonRootProtectionStatusRepository.isAccessibilityEnabled(app) &&
                    deviceUsageStatsRepository.hasUsageAccess())
                val rule = runCatching {
                    app.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_GET_RULE,
                        requestedPackage, if (requestedNonRoot) Bundle().apply {
                            putBoolean(RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT, true)
                        } else null)
                }.getOrNull()?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
                // The snapshot carries the persisted cooldown and incident, which survive rule
                // edits. Without it a saved rule would look like "restriction ended" here.
                val snapshot = runCatching {
                    app.contentResolver.call(
                        RuleContract.CONTENT_URI,
                        RuleContract.METHOD_GET_RESTRICTION_SNAPSHOT,
                        requestedPackage,
                        null,
                    )
                }.getOrNull()?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
                val pinQuotaAvailable = if (settings.childLockEnabled) {
                    com.liuml.apptimelimiter.security.ParentAuthStore.quotaAvailableForNewChallenge(
                        System.currentTimeMillis(), SystemClock.elapsedRealtime(),
                    )
                } else null
                RestrictionRead(rule, snapshot, settings, ChildLockRepository(app).isEnabled(), pinQuotaAvailable, prerequisites,
                    repository.ordinaryExtensionAllowed(requestedPackage) &&
                        !repository.preOpenExtensionDenied(requestedPackage, requestedRound),
                    repository.extensionRequiresCooldown(requestedPackage),
                    runCatching { repository.previewExtension(requestedPackage, requestedRound) }.getOrNull())
            }
            handler.post {
                refreshReadInFlight = false
                if (!canRefreshRestriction()) return@post
                if (expected != refreshGeneration || requestedPackage != targetPackage ||
                    requestedSession != controlSessionId || requestedNonRoot != nonRoot) {
                    scheduleRestrictionRefresh(0L)
                    return@post
                }
                applyRestrictionRead(result.getOrNull())
                scheduleRestrictionRefresh()
            }
        }
    }

    /** Reads are batched on IO; lease/authorization mutations and all UI actions stay on main. */
    private fun applyRestrictionRead(read: RestrictionRead?) {
        if (read != null && !read.nonRootReady) {
            finishWithoutAnimation("non_root_prerequisite_lost")
            return
        }
        val rule = read?.rule
        if (read == null || rule == null) {
            // A submitted extension already has a bounded retry and owns its completion.
            if (isDirectExtensionLaunch() && directExtensionVerified && (extensionFlow?.isSubmitting == true || sharedSubmission != null)) return
            ruleReadFailures++
            diagnostic(
                "WARN",
                targetPackage,
                "BREAK_PAGE_RULE_READ_FAILED",
                "attempt=$ruleReadFailures/${BreakSessionPolicy.MAX_RULE_READ_FAILURES}",
            )
            if (BreakSessionPolicy.shouldFailClosedAfterRuleReadFailure(ruleReadFailures)) {
                leaveToHomeAndFinish("rule_read_failed")
            }
            return
        }
        ruleReadFailures = 0
        // A worker must never renew an old incident after a main-thread release/new Intent.
        // Reuse its read-only rule snapshot, then renew synchronously after the generation check.
        if (android.os.SystemClock.elapsedRealtime() - runtimeRenewedAt >= 30_000L &&
            claimRestrictionUiFailure(ruleSnapshot = rule) != null) {
            leaveToHomeAndFinish("runtime_lease_expired")
            return
        }
        restrictionRead = read
        ensureCurrentTheme(read.settings, read.privatePinReady)
        applyPageCopy(read.settings, read.privatePinReady)
        val ruleGroupId = rule.getString(RuleContract.KEY_GROUP_ID).orEmpty()
        if (!adOnly && !rule.getBoolean(RuleContract.KEY_ENABLED, false)) {
            finishWithoutAnimation("rule_disabled")
            return
        }
        if (
            !nonRoot && !adOnly &&
            !DirectExitExtensionPagePolicy.matchesEnforcement(
                rule.getString(RuleContract.KEY_LIMIT_ENFORCEMENT_MODE),
                isDirectExtensionLaunch(),
            )
        ) {
            finishWithoutAnimation("enforcement_mode_changed")
            return
        }
        val nowMillis = System.currentTimeMillis()
        val currentRuleVersion = rule.getLong(RuleContract.KEY_VERSION, Long.MIN_VALUE)
        val currentGroupVersion = rule.getLong(RuleContract.KEY_GROUP_VERSION, Long.MIN_VALUE)
        // Compare control semantics, not the edit counter: saving a theme or a reminder must not
        // make this page believe an active restriction ended. Legacy bundles fall back to version.
        val currentRuntimeRevision = BreakPageSnapshotPolicy.runtimeRevisionOrVersion(
            rule.getLong(
                RuleContract.KEY_RUNTIME_REVISION,
                RuntimeChangePolicy.UNKNOWN_REVISION,
            ),
            currentRuleVersion,
        )
        val currentGroupRuntimeRevision = BreakPageSnapshotPolicy.runtimeRevisionOrVersion(
            rule.getLong(
                RuleContract.KEY_GROUP_RUNTIME_REVISION,
                RuntimeChangePolicy.UNKNOWN_REVISION,
            ),
            currentGroupVersion,
        )
        val expectedRuntimeRevision = initialRuntimeRevision.takeIf { it != Long.MIN_VALUE }
            ?: initialRuleVersion
        val expectedGroupRuntimeRevision = initialGroupRuntimeRevision
            .takeIf { it != Long.MIN_VALUE } ?: initialGroupVersion
        val ruleVersionUnchanged = currentRuntimeRevision == expectedRuntimeRevision
        val groupVersionUnchanged = currentGroupRuntimeRevision == expectedGroupRuntimeRevision
        fun snapshotKindsOf(key: String): Set<QuotaKind> =
            read.snapshot?.getString(key)
                .orEmpty()
                .split(',')
                .mapNotNull { raw -> runCatching { QuotaKind.valueOf(raw) }.getOrNull() }
                .toSet()
        // Group events and application-level events are persisted by different owners, so the
        // snapshot reports them separately; the page only ever joins the two.
        val snapshotKinds = snapshotKindsOf(RuleContract.KEY_SNAPSHOT_REACHED_KINDS) +
            snapshotKindsOf(RuleContract.KEY_SNAPSHOT_APP_REACHED_KINDS)
        val snapshotCooldownEnd = read.snapshot?.getLong(
            RuleContract.KEY_SNAPSHOT_COOLDOWN_ENDS_AT_MS,
            0L,
        ) ?: 0L
        val authoritativeKinds = BreakPageSnapshotPolicy.mergeReachedKinds(reachedKinds, snapshotKinds)
        if (adOnly) {
            leaveToHomeAndFinish("legacy_ad_request_rejected")
            return
        }
        val grouped = !rule.getString(RuleContract.KEY_GROUP_ID).isNullOrBlank()
        val constraints = buildList {
            if (!grouped && rule.getBoolean(RuleContract.KEY_SCHEDULE_ENABLED, false)) {
                add(
                    ScheduleConstraint(
                        parseMode(rule.getString(RuleContract.KEY_SCHEDULE_MODE)),
                        ScheduleCodec.decode(rule.getString(RuleContract.KEY_SCHEDULE_WINDOWS)),
                    ),
                )
            }
            if (rule.getBoolean(RuleContract.KEY_GROUP_SCHEDULE_ENABLED, false)) {
                add(
                    ScheduleConstraint(
                        parseMode(rule.getString(RuleContract.KEY_GROUP_SCHEDULE_MODE)),
                        ScheduleCodec.decode(
                            rule.getString(RuleContract.KEY_GROUP_SCHEDULE_WINDOWS),
                        ),
                    ),
                )
            }
        }
        val scheduleDecision = ScheduleEvaluator.evaluateAll(
            constraints,
            ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMillis), java.time.ZoneId.systemDefault()),
        )
        val scheduleBlocked = constraints.isNotEmpty() && !scheduleDecision.allowed
        val sharedCooldownEnd = rule.getLong(
            RuleContract.KEY_GROUP_COOLDOWN_ENDS_AT_MS,
            0L,
        )
        val configuredCooldown = rule.getBoolean(RuleContract.KEY_COOLDOWN_ENABLED, false) ||
            rule.getBoolean(RuleContract.KEY_GROUP_COOLDOWN_ENABLED, false)
        // A cooldown is an absolute deadline: it must not be dropped because a rule was saved,
        // and the provider snapshot keeps it visible even when the target process lost its counters.
        val effectiveCooldownEnd = BreakPageSnapshotPolicy.effectiveCooldownEndMillis(
            configuredCooldown = configuredCooldown,
            incomingEndMillis = cooldownEndsAtMillis,
            sharedEndMillis = sharedCooldownEnd,
            snapshotEndMillis = snapshotCooldownEnd,
        )
        val cooldownActive = effectiveCooldownEnd > nowMillis
        val sameDay = initialDayToken == LocalDate.now().toString()
        val groupDailyEnabled = grouped && rule.getBoolean(RuleContract.KEY_GROUP_DAILY_ENABLED, false)
        val groupSampleToday = rule.getString(RuleContract.KEY_GROUP_DAY_TOKEN) == LocalDate.now().toString()
        val groupUsageVerified = groupSampleToday && rule.getBoolean(RuleContract.KEY_GROUP_USAGE_VERIFIED) &&
            (SystemClock.elapsedRealtime() - rule.getLong(RuleContract.KEY_GROUP_MEASURED_AT_ELAPSED_MS, -1L)) in 0L..15_000L
        val groupDailyReached = dailyQuotaReached(
            enabled = groupDailyEnabled && groupSampleToday,
            usedMillis = rule.getLong(RuleContract.KEY_GROUP_TODAY_USED_MS, -1L),
            limitSeconds = rule.getLong(
                RuleContract.KEY_GROUP_DAILY_LIMIT_SECONDS,
                RuleRepository.DEFAULT_GROUP_LIMIT_SECONDS,
            ),
        ) || (
            QuotaKind.GROUP_DAILY in authoritativeKinds &&
                sameDay &&
                groupVersionUnchanged
            )
        val appDailyReached = dailyQuotaReached(
            enabled = rule.getBoolean(RuleContract.KEY_DAILY_ENABLED, false),
            usedMillis = rule.getLong(RuleContract.KEY_SYSTEM_TODAY_USED_MS, -1L),
            limitSeconds = rule.getLong(
                RuleContract.KEY_DAILY_LIMIT_SECONDS,
                RuleRepository.DEFAULT_LIMIT_SECONDS,
            ),
        ) || (
            QuotaKind.APP_DAILY in authoritativeKinds &&
                sameDay &&
                ruleVersionUnchanged
            )
        val groupPerReached = QuotaKind.GROUP_PER_LAUNCH in authoritativeKinds &&
            groupVersionUnchanged && rule.getBoolean(RuleContract.KEY_GROUP_PER_LAUNCH_ENABLED, false)
        val appPerReached = QuotaKind.APP_PER_LAUNCH in authoritativeKinds &&
            !grouped && ruleVersionUnchanged && rule.getBoolean(RuleContract.KEY_PER_LAUNCH_ENABLED, false)
        val dailyLaunchLimit = rule.getInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, 5).coerceIn(1, 50)
        val dailyLaunchUsed = rule.getInt(RuleContract.KEY_DAILY_LAUNCH_USED, -1).takeIf { it >= 0 }
        val dailyLaunchReached = !grouped && rule.getBoolean(RuleContract.KEY_DAILY_LAUNCH_LIMIT_ENABLED, false) &&
            !hasReachedKinds && dailyLaunchUsed != null && dailyLaunchUsed >= dailyLaunchLimit && sameDay && ruleVersionUnchanged
        val perSessionStillBlocked = (nonRoot && sessionResetAtMillis > nowMillis) ||
            cooldownActive || effectiveCooldownEnd <= 0L
        val snapshot = RuleDecisionSnapshot(
            scheduleBlocked = scheduleBlocked,
            cooldownRemainingMillis = (effectiveCooldownEnd - nowMillis).coerceAtLeast(0L),
            appDailyRemainingMillis = 0L.takeIf { appDailyReached },
            groupDailyRemainingMillis = 0L.takeIf { groupDailyReached },
            appPerLaunchRemainingMillis = 0L.takeIf { appPerReached && perSessionStillBlocked },
            groupPerLaunchRemainingMillis = 0L.takeIf { groupPerReached && perSessionStillBlocked },
            grouped = grouped,
            appDailyMeasurement = if (!grouped && rule.getBoolean(RuleContract.KEY_DAILY_ENABLED, false)) {
                RuleUsageMeasurement.fromProvider(
                    rule.getLong(RuleContract.KEY_SYSTEM_TODAY_USED_MS, -1L),
                    rule.getLong(RuleContract.KEY_DAILY_LIMIT_SECONDS, -1L),
                    RuleRepository.MIN_LIMIT_SECONDS, RuleRepository.MAX_LIMIT_SECONDS,
                )
            } else null,
            groupDailyUsagePending = groupDailyEnabled && !groupUsageVerified && !groupDailyReached,
            groupDailyMeasurement = if (groupDailyEnabled) {
                RuleUsageMeasurement.fromProvider(
                    rule.getLong(RuleContract.KEY_GROUP_TODAY_USED_MS, -1L)
                        .takeIf { groupUsageVerified } ?: -1L,
                    rule.getLong(RuleContract.KEY_GROUP_DAILY_LIMIT_SECONDS, -1L),
                    RuleRepository.MIN_LIMIT_SECONDS, RuleRepository.MAX_LIMIT_SECONDS,
                )
            } else null,
            dailyLaunchLimitReached = dailyLaunchReached ||
                (QuotaKind.APP_DAILY_LAUNCH in authoritativeKinds && sameDay && ruleVersionUnchanged),
            dailyLaunchUsed = dailyLaunchUsed.takeIf { rule.getBoolean(RuleContract.KEY_DAILY_LAUNCH_LIMIT_ENABLED, false) },
            dailyLaunchLimit = dailyLaunchLimit.takeIf { rule.getBoolean(RuleContract.KEY_DAILY_LAUNCH_LIMIT_ENABLED, false) },
            availabilityKnown = if (grouped) {
                !groupDailyEnabled || groupDailyReached || groupUsageVerified
            } else {
                !rule.getBoolean(RuleContract.KEY_DAILY_ENABLED, false) || appDailyReached ||
                    rule.getLong(RuleContract.KEY_SYSTEM_TODAY_USED_MS, -1L) >= 0L
            },
        )
        if (isDirectExtensionLaunch()) {
            val pageDecision = DirectExitExtensionPagePolicy.decide(
                ownsRestriction = restrictionUiOwned && runtimeIdentity != null,
                hookModeActive = read.settings.protectionMode == ProtectionMode.XPOSED,
                hasBoundExit = targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA)?.isBinderAlive == true &&
                    readResultReceiver(intent, EXTRA_EXTENSION_ENDED_RECEIVER) != null,
                quotaIncident = restrictionIncidentId.startsWith("quota:$initialRuleVersion:$initialGroupVersion:"),
                activeRound = extensionRoundId.isNotBlank() && sameDay && !entryExpiredFor(currentRestrictionEntryScope()),
                reachedKinds = snapshot.reachedKinds,
                blockedByScheduleOrCooldown = scheduleBlocked || cooldownActive,
                extensionAllowed = read.extensionAllowed && read.settings.extensionSeconds >= 60L &&
                    !intent.getBooleanExtra(EXTRA_PRE_OPEN_EXTENSION_DENIED, false) &&
                    !intent.getBooleanExtra(EXTRA_EXTENSION_FORFEITED, false),
                quotaAvailable = read.extensionQuota?.allowed,
                submissionInFlight = directExtensionVerified &&
                    (extensionFlow?.isSubmitting == true || sharedSubmission != null),
            )
            if (pageDecision == DirectExitExtensionPagePolicy.PageDecision.WAIT) return
            if (pageDecision == DirectExitExtensionPagePolicy.PageDecision.END) {
                extensionFlowEligible = false
                extensionFlow?.detach()
                extensionFlow = null
                extensionView.isEnabled = false
                if (directExtensionVerified) exitBoundTarget("direct_extension_unavailable")
                else {
                    failVisibility("direct_extension_unavailable")
                    finishWithoutAnimation("direct_extension_unavailable")
                }
                return
            }
            if (!directExtensionVerified) {
                directExtensionVerified = true
                applyPageCopy(read.settings, read.privatePinReady)
            }
            confirmVisibilityOnNextFrame()
            confirmDuplicateVisibilityOnNextFrame()
        }
        restrictionSnapshot = snapshot
        val measurement = if (snapshot.grouped) snapshot.groupDailyMeasurement else snapshot.appDailyMeasurement
        restrictionUsage = ControlUsageSnapshot(
            sourceName = rule.getString(RuleContract.KEY_GROUP_NAME).takeIf { snapshot.grouped },
            usedMillis = measurement?.usedMillis,
            remainingMillis = snapshot.quotaRemainingMillis,
            launchUsed = snapshot.dailyLaunchUsed.takeUnless { snapshot.grouped },
            launchLimit = snapshot.dailyLaunchLimit.takeUnless { snapshot.grouped },
        )
        val nowZoned = ZonedDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(nowMillis),
            java.time.ZoneId.systemDefault(),
        )
        restrictionAvailability = RuleAvailabilityPolicy.forecast(
            snapshot,
            nowZoned,
            constraints,
            // Only the non-root adapter knows a fixed session reset. Hook reset stays conditional.
            sessionResetAt = sessionResetAtMillis.takeIf { nonRoot && it > nowMillis }?.let {
                ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), java.time.ZoneId.systemDefault())
            },
            // The daily bucket can only clear at the next midnight, so the page must not present a
            // cooldown-only time when the allowance itself is the last blocker (BUG-5).
            dailyDay = LocalDate.now(),
            cooldownEndsAtMillis = effectiveCooldownEnd.takeIf { it > nowMillis },
        )
        restrictionNextAvailable = restrictionAvailability?.availableAt
        renderRestrictionDetails()
        when {
            snapshot.primaryReason == RestrictionReason.SCHEDULE -> updateRestrictionState(
                "SCHEDULE",
                if (english) "Unavailable at this time" else "当前时段不可使用",
                scheduleDecision.nextTransition?.format(
                    if (english) {
                        DateTimeFormatter.ofPattern("MMM d, E HH:mm", Locale.ENGLISH)
                    } else {
                        DateTimeFormatter.ofPattern("M月d日 E HH:mm", Locale.CHINA)
                    },
                )?.let { nextAllowed ->
                    if (english) {
                        "Next available: $nextAllowed"
                    } else {
                        "下次可用：$nextAllowed"
                    }
                } ?: if (english) {
                    "Wait until the configured available period."
                } else {
                    "请等待允许使用时段"
                },
            )
            snapshot.displayReason == RestrictionReason.COOLDOWN -> {
                val seconds =
                    ((effectiveCooldownEnd - nowMillis + 999L) / 1000L).coerceAtLeast(1L)
                updateRestrictionState(
                    "COOLDOWN:$effectiveCooldownEnd",
                    if (english) "Take a break" else "休息一下",
                    if (english) {
                        "Cooldown ends in ${formatRemaining(seconds)}; other limits will be checked again."
                    } else {
                        "冷却还剩${formatRemaining(seconds)}，结束后重新检查其他限制"
                    },
                )
            }
            snapshot.displayReason == RestrictionReason.GROUP_DAILY -> updateRestrictionState(
                "GROUP_DAILY:${LocalDate.now()}",
                if (english) "Group allowance exhausted" else "今日分组额度已耗尽",
                if (english) "Wait for the daily reset; other rules still apply." else "请等待每日额度重置，其他管控规则仍然有效",
            )
            snapshot.displayReason == RestrictionReason.APP_DAILY -> updateRestrictionState(
                "APP_DAILY:${LocalDate.now()}",
                if (english) "Daily allowance exhausted" else "今日使用额度已耗尽",
                if (english) "Wait for the daily reset; other rules still apply." else "请等待每日额度重置，其他管控规则仍然有效",
            )
            snapshot.primaryReason == RestrictionReason.APP_DAILY_LAUNCH_LIMIT -> updateRestrictionState(
                "DAILY_LAUNCH_LIMIT:${LocalDate.now()}",
                if (english) "Daily open limit reached" else "今日启动次数已达到上限",
                if (english) "Wait for the daily reset; other rules still apply."
                    else "请等待每日启动次数重置，其他管控规则仍然有效",
            )
            nonRoot && (groupPerReached || appPerReached) &&
                sessionResetAtMillis > nowMillis -> {
                val seconds =
                    ((sessionResetAtMillis - nowMillis + 999L) / 1000L).coerceAtLeast(1L)
                updateRestrictionState(
                    "SESSION_GRACE:$sessionResetAtMillis",
                    if (english) "Take a break" else "休息一下",
                    if (english) {
                        "A new session starts in ${formatRemaining(seconds)}"
                    } else {
                        "${formatRemaining(seconds)}后开始新的使用会话"
                    },
                )
            }
            nonRoot && (groupPerReached || appPerReached) &&
                sessionResetAtMillis > 0L -> {
                NonRootRuntimeStore(this).clearSession(targetPackage)
                finishWithoutAnimation("single_session_reset")
            }
            (groupPerReached || appPerReached) && effectiveCooldownEnd <= 0L ->
                updateRestrictionState(
                "PER_SESSION",
                if (english) "Session allowance exhausted" else "本次使用额度已耗尽",
                if (english) {
                    "End this app process to start a new session."
                } else {
                    "结束当前应用进程后可开始新的使用会话"
                },
                )
            else -> finishWithoutAnimation("restriction_cleared")
        }
    }

    private fun dailyQuotaReached(
        enabled: Boolean,
        usedMillis: Long,
        limitSeconds: Long,
    ): Boolean {
        if (!enabled || usedMillis < 0L) return false
        val safeSeconds = limitSeconds.coerceIn(
            RuleRepository.MIN_LIMIT_SECONDS,
            RuleRepository.MAX_LIMIT_SECONDS,
        )
        return usedMillis >= safeSeconds * 1000L
    }

    private fun updateText(title: String, message: String, countdown: String? = null) {
        restrictionPanel.setRestrictionHeading(title)
        if (messageView.text.toString() != message) messageView.text = message
        restrictionPanel.setCooldownCountdown(countdown)
        val description = listOfNotNull(title, countdown, message.takeIf(String::isNotBlank)).joinToString("，")
        if (window.decorView.contentDescription?.toString() != description) {
            window.decorView.contentDescription = description
        }
    }

    /**
     * Both protection modes use the page's restriction snapshot. The pre-open plan rows
     * cannot observe the current foreground session.
     */
    private fun usageRowsOf(read: RestrictionRead): List<UsageLine> {
        val snapshot = restrictionSnapshot ?: return emptyList()
        val rule = read.rule ?: return emptyList()
        val scope = RestrictionUsageDisplay.Scope(
            LocalDate.now().toString(),
            targetPackage,
            rule.getString(RuleContract.KEY_GROUP_ID).orEmpty(),
            rule.getLong(RuleContract.KEY_VERSION, Long.MIN_VALUE),
            rule.getLong(RuleContract.KEY_GROUP_VERSION, Long.MIN_VALUE),
            listOf(restrictionIncidentId, extensionRoundId, controlSessionId, sessionResetAtMillis.toString()),
        )
        val nowElapsed = SystemClock.elapsedRealtime()
        val rows = SessionPlanUsagePolicy.restrictionLines(snapshot, restrictionNextAvailable)
        val dailyKey = if (snapshot.grouped) SessionPlanUsagePolicy.KEY_GROUP_DAILY else SessionPlanUsagePolicy.KEY_DAILY
        val remainingKey = SessionPlanUsagePolicy.KEY_QUOTA_REMAINING
        return listOfNotNull(
            if (snapshot.groupDailyUsagePending) rows.firstOrNull { it.labelKey == dailyKey }
            else restrictionDailyRow.resolve(scope, nowElapsed, rows.firstOrNull { it.labelKey == dailyKey }),
            if (snapshot.groupDailyUsagePending) rows.firstOrNull { it.labelKey == remainingKey }
            else restrictionRemainingRow.resolve(scope, nowElapsed, rows.firstOrNull { it.labelKey == remainingKey }),
        ) + rows.filterNot { it.labelKey == dailyKey || it.labelKey == remainingKey }
    }

    /** Depleted rows are bold and use the error tone, so the block survives colour-blind viewing. */
    private fun usageText(read: RestrictionRead): CharSequence? {
        val rows = usageRowsOf(read).filterNot {
            (it.isMissing && it.labelKey != SessionPlanUsagePolicy.KEY_GROUP_DAILY) ||
                it.labelKey == SessionPlanUsagePolicy.KEY_COOLDOWN ||
                it.labelKey == SessionPlanUsagePolicy.KEY_SCHEDULE ||
                (it.labelKey == SessionPlanUsagePolicy.KEY_NEXT_WINDOW && restrictionAvailability != null)
        }
        if (rows.isEmpty()) return null
        val rowResources = restrictionUsageResources(this, english)
        val builder = SpannableStringBuilder()
        rows.forEachIndexed { index, line ->
            if (index > 0) builder.append('\n')
            val start = builder.length
            builder.append(UsageLineText.format(rowResources, line))
            val color = when (UsageLineText.style(line)) {
                UsageLineText.Style.DEPLETED, UsageLineText.Style.WARNING -> controlPanel.ui.colors.danger
                UsageLineText.Style.NORMAL, UsageLineText.Style.MISSING -> controlPanel.ui.colors.textSecondary
            }
            builder.setSpan(
                ForegroundColorSpan(color),
                start,
                builder.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            if (UsageLineText.isBold(line)) {
                builder.setSpan(
                    StyleSpan(Typeface.BOLD),
                    start,
                    builder.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        return builder
    }

    private fun renderRestrictionDetails() {
        if (!::restrictionPanel.isInitialized) return
        val snapshot = restrictionSnapshot
        val usageText = restrictionRead?.let(::usageText)
        restrictionPanel.setRestrictionUsageText(usageText)
        restrictionPanel.setRestrictionDetails(snapshot?.takeIf { it.primaryReason != null }
            ?.let { RestrictionPagePresentationPolicy.additionalRestrictions(it, english) })
    }

    private fun startParentUnlock() {
        if (parentAuthInFlight || taskExitInFlight || sharedExitForfeit != null || sharedSubmission != null ||
            (isDirectExtensionLaunch() && !directExtensionVerified)) return
        diagnostic(
            "INFO",
            targetPackage,
            "PARENT_AUTH_BUTTON_TAPPED",
            "source=break_page state=${lastRestrictionState.take(80)}",
        )
        val settings = RuleRepository(this).getGlobalSettings()
        val privatePinReady = ChildLockRepository(this).isEnabled()
        if (!settings.childLockEnabled || !privatePinReady || controlSessionId.isBlank()) {
            val failure = when {
                !settings.childLockEnabled -> "child_lock_disabled"
                !privatePinReady -> "child_lock_pin_missing"
                else -> "legacy_hook_session_missing"
            }
            showParentAuthFeedback(
                when {
                    !settings.childLockEnabled && english -> "Control Lock is disabled in Time Stop settings"
                    !settings.childLockEnabled -> "管控锁尚未开启，请先在时停设置中开启"
                    !privatePinReady && english -> "Control Lock PIN data is unavailable. Set the PIN again in Time Stop."
                    !privatePinReady -> "管控锁 PIN 数据不可用，请打开时停重新设置 PIN"
                    english -> "The target app is using an older Hook. Force stop and reopen it."
                    else -> "目标应用仍在运行旧版 Hook，请强停并重新打开后再试"
                },
            )
            diagnostic(
                "WARN",
                targetPackage,
                "PARENT_AUTH_UI_REJECTED",
                "source=break_page reason=$failure childLock=${settings.childLockEnabled} " +
                    "privatePinReady=$privatePinReady sessionBlank=${controlSessionId.isBlank()}",
            )
            return
        }
        setParentAuthBusy(true)
        val runtime = runtimeIdentity
        val page = if (!nonRoot && !adOnly && authorized && restrictionUiOwned && resumed &&
            !isFinishing && !isDestroyed && isWindowActuallyVisible() && runtime != null
        ) ParentRestrictionPageClaim(java.util.UUID.randomUUID().toString(), targetPackage, controlSessionId,
            restrictionIncidentId, runtime.getLong(RuleContract.KEY_VERSION, Long.MIN_VALUE),
            runtime.getLong(RuleContract.KEY_GROUP_VERSION, Long.MIN_VALUE),
            runtime.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, Long.MIN_VALUE)) else null
        // Only this synchronous click may present the current visible owner to the Provider.
        val offeredPage = synchronized(ACTIVE_PAGE_LOCK) {
            page?.takeIf { activePage?.get() === this && activeRestrictionTarget == targetPackage }
                .also { parentRestrictionPageClaim = it }
        }
        val result = runCatching {
            try {
                contentResolver.call(
                    RuleContract.CONTENT_URI,
                    RuleContract.METHOD_CREATE_PARENT_AUTH_CHALLENGE,
                    targetPackage,
                    Bundle().apply {
                        putString(RuleContract.KEY_PROCESS_SESSION_ID, controlSessionId)
                        putString(
                            RuleContract.KEY_INCIDENT_ID,
                            "break-page:$targetPackage:$lastRestrictionState",
                        )
                        putString(
                            RuleContract.KEY_PARENT_AUTH_REASON,
                            lastRestrictionState.substringBefore(':').ifBlank { "RESTRICTION" },
                        )
                        offeredPage?.let {
                            putString(RuleContract.KEY_PARENT_RESTRICTION_PAGE_PROOF, it.proof)
                            putString(RuleContract.KEY_PARENT_RESTRICTION_PAGE_INCIDENT, it.incident)
                        }
                    },
                )
            } finally {
                synchronized(ACTIVE_PAGE_LOCK) { parentRestrictionPageClaim = null }
            }
        }.onFailure { error ->
            diagnostic(
                "ERROR",
                targetPackage,
                "PARENT_AUTH_CHALLENGE_FAILED",
                "source=break_page exception=${error.javaClass.simpleName}:${error.message}",
            )
        }.getOrNull()
        val token = result?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) }
            ?.getString(RuleContract.KEY_PARENT_AUTH_TOKEN).orEmpty()
        if (token.isBlank()) {
            val failure = result?.getString(RuleContract.KEY_MESSAGE).orEmpty().ifBlank { "unknown" }
            diagnostic(
                "ERROR",
                targetPackage,
                "PARENT_AUTH_CHALLENGE_FAILED",
                "source=break_page reason=${failure.take(120)}",
            )
            setParentAuthBusy(false, preservePending = failure == "parent_daily_limit_reached" ||
                failure == "parent_quota_unavailable")
            if (failure == "parent_daily_limit_reached") parentUnlockView.visibility = View.GONE
            showParentAuthFeedback(parentAuthFailureMessage(failure))
            return
        }
        parentAuthToken = token
        parentAuthSessionId = controlSessionId
        parentAuthDeadlineElapsed = android.os.SystemClock.elapsedRealtime() + ParentUnlockActivity.MAX_WAIT_MILLIS + 1_000L
        val intent = Intent(this, ParentUnlockActivity::class.java).apply {
            putExtra(ParentUnlockActivity.EXTRA_TOKEN, token)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PARENT_UNLOCK)
        }.onSuccess {
            diagnostic(
                "INFO",
                targetPackage,
                "PARENT_AUTH_ACTIVITY_LAUNCH_REQUESTED",
                "source=break_page",
            )
            scheduleParentAuthPoll(token)
        }.onFailure { error ->
            diagnostic(
                "ERROR",
                targetPackage,
                "PARENT_AUTH_ACTIVITY_FAILED",
                "source=break_page exception=${error.javaClass.simpleName}:${error.message}",
            )
            setParentAuthBusy(false)
            showParentAuthFeedback(
                if (english) "Unable to open PIN verification" else "无法打开 PIN 验证页面",
            )
        }
    }

    @Deprecated("Legacy result callback is sufficient for this private activity flow.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PARENT_UNLOCK || !parentAuthInFlight) return
        // Activity results carry no session identity. Re-read the bound private challenge.
        scheduleParentAuthPoll(parentAuthToken)
    }

    private fun scheduleParentAuthPoll(token: String, delayMillis: Long = 0L) {
        parentAuthPoll?.let(handler::removeCallbacks)
        val poll = Runnable { pollParentAuthStatus(token) }
        parentAuthPoll = poll
        handler.postDelayed(poll, delayMillis)
    }

    private fun pollParentAuthStatus(token: String) {
        if (!parentAuthInFlight || token != parentAuthToken || parentAuthSessionId != controlSessionId ||
            parentAuthReadInFlight || isFinishing || isDestroyed || io.isShutdown) return
        if (token.isBlank()) {
            if (android.os.SystemClock.elapsedRealtime() >= parentAuthDeadlineElapsed) setParentAuthBusy(false)
            else scheduleParentAuthPoll(token, PARENT_AUTH_POLL_MILLIS)
            return
        }
        val expected = parentAuthGeneration
        val requestedPackage = targetPackage
        val requestedSession = parentAuthSessionId
        val app = applicationContext
        parentAuthReadInFlight = true
        io.execute {
            val status = runCatching {
                app.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_GET_PARENT_AUTH_STATUS,
                    requestedPackage, Bundle().apply {
                        putString(RuleContract.KEY_PARENT_AUTH_TOKEN, token)
                        putString(RuleContract.KEY_PROCESS_SESSION_ID, requestedSession)
                    })
            }.getOrNull()?.getString(RuleContract.KEY_PARENT_AUTH_STATUS).orEmpty()
            val allowance = if (status == "GRANTED") readParentAllowance(requestedPackage, requestedSession) else null
            handler.post {
                parentAuthReadInFlight = false
                if (isFinishing || isDestroyed || !parentAuthInFlight) return@post
                if (expected != parentAuthGeneration || token != parentAuthToken ||
                    requestedPackage != targetPackage || requestedSession != parentAuthSessionId ||
                    requestedSession != controlSessionId) {
                    scheduleParentAuthPoll(parentAuthToken)
                    return@post
                }
                // This private handoff deliberately continues while the PIN Activity is resumed.
                // It has its own generation and the original absolute deadline, not the UI tick's.
                val retry = android.os.SystemClock.elapsedRealtime() < parentAuthDeadlineElapsed
                if (!applyParentAuthStatus(status, allowance, retry)) {
                    scheduleParentAuthPoll(token, PARENT_AUTH_POLL_MILLIS)
                }
            }
        }
    }

    /** Returns true when the attempt reached a terminal state. Called only on main. */
    private fun applyParentAuthStatus(status: String, allowance: Boolean?, allowRetry: Boolean): Boolean {
        return when (status) {
            "GRANTED" -> {
                if (allowance == null && allowRetry) return false
                if (allowance == true) completeParentOverride()
                else {
                    setParentAuthBusy(false, preservePending = allowance == null)
                    showParentAuthFeedback(if (english) "The control session changed; PIN access is unavailable."
                        else "管控状态已变化，本次 PIN 放行不可用。")
                }
                true
            }
            "VERIFIED_WAITING_AD", "AD_REWARDED" -> { setParentAuthBusy(false); true }
            "DENIED", "TIMED_OUT", "INVALID" -> {
                diagnostic(
                    "WARN",
                    targetPackage,
                    if (status == "TIMED_OUT") "PARENT_AUTH_TIMEOUT" else "PARENT_AUTH_FAILED",
                    "source=break_page status=$status",
                )
                setParentAuthBusy(false)
                true
            }
            else -> {
                if (!allowRetry) {
                    diagnostic(
                        "WARN",
                        targetPackage,
                        "PARENT_AUTH_TIMEOUT",
                        "source=break_page status_poll_timeout",
                    )
                    // An unavailable status is not a denial. Do not overwrite an override
                    // that may already have committed while its receipt was unavailable.
                    setParentAuthBusy(false, preservePending = status.isBlank())
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun completeParentOverride() {
        if (!parentAuthInFlight) return
        diagnostic(
            "INFO",
            targetPackage,
            "TEMPORARY_OVERRIDE_ACTIVATED",
            "source=break_page session=${controlSessionId.take(40)}",
        )
        setParentAuthBusy(false, preservePending = true)
        finishWithoutAnimation("parent_override_granted")
    }

    private fun setParentAuthBusy(busy: Boolean, preservePending: Boolean = false) {
        if (parentAuthInFlight != busy) {
            parentAuthGeneration++
            invalidateRestrictionRead()
        }
        parentAuthInFlight = busy
        if (!busy) {
            parentAuthToken = ""
            parentAuthSessionId = ""
            parentAuthDeadlineElapsed = 0L
            parentAuthPoll?.let(handler::removeCallbacks)
            parentAuthPoll = null
        }
        if (busy) cancelTaskFrontFallback("parent_auth_handoff", reportSkipped = false)
        parentUnlockView.isEnabled = !busy && !taskExitInFlight
        parentUnlockView.alpha = if (busy) 0.6f else 1f
        parentUnlockView.text = when {
            busy && english -> "Opening verification…"
            busy -> "正在打开验证…"
            english -> "Unlock with PIN"
            else -> "PIN 临时放行"
        }
        if (::actionFeedbackView.isInitialized) {
            actionFeedbackView.visibility = if (busy) View.VISIBLE else actionFeedbackView.visibility
            if (busy) {
                actionFeedbackView.text = if (english) {
                    "PIN verification is in progress. Keep this page open."
                } else {
                    "正在验证 PIN，请保持当前页面。"
                }
            }
        }
        exitView.isEnabled = !busy && !taskExitInFlight
        if (busy) extensionView.isEnabled = false
        if (!busy && !preservePending) restoreRuntimeRestriction()
        if (!busy) scheduleRestrictionRefresh(0L)
    }

    private fun hasCurrentParentAllowance(): Boolean? {
        if (!authorized || controlSessionId.isBlank()) return false
        return readParentAllowance(targetPackage, controlSessionId)
    }

    private fun readParentAllowance(packageName: String, sessionId: String): Boolean? {
        val result = runCatching {
            applicationContext.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_HAS_PARENT_OVERRIDE,
                packageName, Bundle().apply { putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId) })
        }.getOrNull() ?: return null
        return result.getBoolean(RuleContract.KEY_OK) &&
            (result.getBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED) || result.getBoolean(RuleContract.KEY_PARENT_OVERRIDE_PENDING))
    }

    private fun bindPendingActions() {
        if (parentAuthInFlight) setParentAuthBusy(true)
        if (taskExitInFlight) {
            listOf(exitView, parentUnlockView, extensionView).forEach { it.isEnabled = false }
            exitView.text = if (english) "Closing window…" else "正在关闭窗口…"
            controlPanel.setFeedback(if (english) "Closing the app window. Please wait…" else "正在关闭应用窗口，请稍候…")
        }
    }

    private fun showParentAuthFeedback(message: String) {
        if (::actionFeedbackView.isInitialized) {
            actionFeedbackView.visibility = View.VISIBLE
            actionFeedbackView.text = message
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun parentAuthFailureMessage(reason: String): String = when (reason) {
        "parent_daily_limit_reached" -> if (english) "Today's PIN unlock limit has been reached" else "今日 PIN 解锁次数已用完"
        "parent_quota_unavailable" -> if (english) "PIN unlock availability could not be checked. Please retry."
            else "暂时无法确认 PIN 放行次数，请重试"
        "child_lock_disabled" -> if (english) {
            "Control Lock is disabled in Time Stop settings"
        } else {
            "管控锁尚未开启，请先在时停设置中开启"
        }
        "child_lock_pin_missing" -> if (english) {
            "Control Lock PIN data is unavailable. Set the PIN again in Time Stop."
        } else {
            "管控锁 PIN 数据不可用，请打开时停重新设置 PIN"
        }
        "invalid_challenge_fields" -> if (english) {
            "The control session is outdated. Force stop and reopen the target app."
        } else {
            "当前管控会话已过期，请强停并重新打开目标应用"
        }
        "hook_not_controller" -> if (english) {
            "The protection mode changed. Force stop and reopen the target app."
        } else {
            "保护模式已经切换，请强停并重新打开目标应用"
        }
        else -> if (english) {
            "Could not open parent verification. Check Control Lock settings."
        } else {
            "无法打开PIN 验证，请检查管控锁设置"
        }
    }

    private fun updateRestrictionState(
        state: String,
        title: String,
        message: String,
    ) {
        if (state != lastRestrictionState) {
            lastRestrictionState = state
            diagnostic(
                "INFO",
                targetPackage,
                "BREAK_PAGE_RESTRICTION_STATE",
                "state=$state",
            )
        }
        val copy = RestrictionPagePresentationPolicy.copy(restrictionSnapshot, restrictionAvailability, title, message, english)
        updateText(copy.title, copy.message, copy.cooldown)
        restrictionPanel.setRestrictionDetails(copy.details)
        val read = restrictionRead ?: return
        val settings = read.settings
        val quota = read.extensionQuota
        val extensionState = com.liuml.apptimelimiter.core.RestrictionActionPolicy.extensionAction(
            extensionEnabled = read.extensionAllowed && !intent.getBooleanExtra(EXTRA_PRE_OPEN_EXTENSION_DENIED, false),
            stateOffersExtension = state.startsWith("APP_DAILY") || state.startsWith("APP_SESSION") ||
                state.startsWith("GROUP_") || state.contains("PLAN") ||
                state.contains("PER_SESSION") || state.contains("SESSION_GRACE"),
            scheduleBlocked = state.contains("SCHEDULE"),
            // The Hook already passed the real deadline; a placeholder blocked extension for every
            // rule that merely enables "rest after the limit", even long after the rest ended.
            cooldownRemainingMillis = (cooldownEndsAtMillis - System.currentTimeMillis()).coerceAtLeast(0L),
            remainingToday = quota?.remainingCount,
            remainingSession = quota?.remainingSessionCount,
            dailyLaunchBlocked = launchLimitBlocksExtension(),
            dailyTimeBlocked = restrictionSnapshot?.reachedKinds.orEmpty().any {
                it == QuotaKind.APP_DAILY || it == QuotaKind.GROUP_DAILY
            },
        )
        val snapshot = restrictionSnapshot
        val perLaunchReached = snapshot?.reachedKinds?.any { it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH } == true
        extensionFlowEligible = extensionState.enabled && !intent.getBooleanExtra(EXTRA_EXTENSION_FORFEITED, false) &&
            settings.extensionSeconds >= 60L && perLaunchReached &&
            snapshot?.reasons?.contains(RestrictionReason.SESSION_PLAN) != true
        if (sharedSubmission != null) {
            reconcileSharedSubmission()
            return
        }
        val round = extensionRoundId.ifBlank { controlSessionId }
        val entryScope = currentRestrictionEntryScope()
        if (extensionEntryScope != entryScope || extensionFlow?.session != round) {
            extensionFlow?.detach()
            extensionFlow = null
        }
        if (extensionEntryScope != entryScope) {
            extensionEntryScope = entryScope
            extensionEntryPresentation = ExtensionEntryPresentation()
        }
        if (round.isNotBlank() && extensionFlow == null) {
            extensionFlow = ExtensionChoiceFlow(
                this, targetPackage, restrictionPanel, round, controlSessionId, restrictionIncidentId,
                eligible = { resumed && authorized && hasConfirmedRestrictionVisibility() && extensionFlowEligible &&
                    (!usesSharedExtensionHandoff() || sharedEntryProof() != null) &&
                    !taskExitInFlight && sharedExitForfeit == null && !parentAuthInFlight },
                submissionEligible = { resumed && authorized && hasConfirmedRestrictionVisibility() && extensionFlowEligible &&
                    sharedExitForfeit == null && (!usesSharedExtensionHandoff() || sharedEntryProof() != null) },
                sharedHandoff = usesSharedExtensionHandoff(),
                managerPresentation = if (usesSharedExtensionHandoff())
                    ({ sharedEntryProof()?.stamp }) else null,
                entryPresentation = extensionEntryPresentation,
                trace = { evidence ->
                    diagnostic("INFO", targetPackage, "EXTENSION_ENTRY_STATE", evidence)
                    logActionLayout("state")
                },
                onConfirm = { requestFreeExtension(it) },
                onEnded = {
                    extensionFlowEligible = false
                    val hook = readResultReceiver(intent, EXTRA_EXTENSION_ENDED_RECEIVER)
                    if (hook != null) {
                        val reply = object : ResultReceiver(handler) {
                            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                                if (targetPackage.isBlank() || round != extensionRoundId.ifBlank { controlSessionId } || isDestroyed) return
                                val end = resultData?.getLong(EXTRA_COOLDOWN_ENDS_AT) ?: return
                                if (end <= System.currentTimeMillis()) return
                                cooldownEndsAtMillis = end
                                scheduleRestrictionRefresh(0L)
                            }
                        }
                        hook.send(0, ExtensionEndReceipt.create(round, reply).apply {
                            putBoolean(EXTRA_EXTENSION_ENTRY_EXPIRED, entryExpiredFor(entryScope))
                        })
                    }
                },
            )
        }
        val entryExpired = entryExpiredFor(entryScope)
        restrictionPanel.setExtensionOfferExpired(entryExpired)
        if (entryExpired) {
            extensionFlow?.detach()
        } else {
            extensionFlow?.refresh()
        }
        restrictionPanel.post { logActionLayout("state") }
    }

    /**
     * Bounded, deduplicated evidence for "the button existed but was not noticed": visibility,
     * enabled state, layout size and the on-screen rectangle of every restriction action.
     */
    private fun logActionLayout(reason: String) {
        if (!::extensionView.isInitialized || !::parentUnlockView.isInitialized || !::exitView.isInitialized) return
        fun describe(name: String, view: TextView): String {
            val rect = android.graphics.Rect()
            val visible = view.getGlobalVisibleRect(rect)
            return "$name=v${view.visibility}/shown=${view.isShown}/enabled=${view.isEnabled}/" +
                "${view.width}x${view.height}/rect=${if (visible) "${rect.left},${rect.top},${rect.right},${rect.bottom}" else "none"}/" +
                "text=${view.text.toString().take(40)}"
        }
        val signature = listOf(
            restrictionPanel.extensionEntryButton?.let { describe("extend", it) } ?: "extend=unbound",
            describe("pin", parentUnlockView),
            describe("exit", exitView),
        ).joinToString("; ")
        if (reason == "state" && signature == lastActionLayoutSignature) return
        lastActionLayoutSignature = signature
        diagnostic("INFO", targetPackage, "BREAK_PAGE_ACTION_LAYOUT", "reason=$reason; $signature")
    }

    private fun launchLimitBlocksExtension(): Boolean =
        restrictionSnapshot?.reachedKinds?.contains(QuotaKind.APP_DAILY_LAUNCH) == true

    private fun requestFreeExtension(confirmation: ExtensionConfirmation, attempt: Int = 0) {
        if (taskExitInFlight || sharedExitForfeit != null || parentAuthInFlight) {
            diagnostic(
                "INFO",
                targetPackage,
                "USER_EXTENSION_IGNORED",
                "taskExit=$taskExitInFlight; parentAuth=$parentAuthInFlight",
            )
            return
        }
        if (launchLimitBlocksExtension()) {
            extensionFlow?.submissionFinished(false)
            return
        }
        logActionLayout("user_tap")
        diagnostic(
            "INFO",
            targetPackage,
            "USER_EXTENSION_REQUESTED",
            "source=break_page; state=$lastRestrictionState",
        )
        invalidateRestrictionRead()
        extensionView.isEnabled = false
        val proof = sharedEntryProof()
        val request = Bundle().apply {
            putString(RuleContract.KEY_PROCESS_SESSION_ID, controlSessionId)
            putString(RuleContract.KEY_INCIDENT_ID, restrictionIncidentId)
            putString(RuleContract.KEY_EXTENSION_REQUEST_ID, confirmation.requestId)
            proof?.let { putString(RuleContract.KEY_EXTENSION_MANAGER_PRESENTATION, it.stamp) }
            putString(RuleContract.KEY_EXTENSION_SESSION_ID, confirmation.session)
            putInt(RuleContract.KEY_EXTENSION_MINUTES, confirmation.minutes)
            putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_UNTIMED)
            putLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, confirmation.elapsed)
            putString(RuleContract.KEY_DAY_TOKEN, confirmation.day)
        }
        val origin = extensionFlow
        val shared = usesSharedExtensionHandoff()
        if (shared) {
            val page = sharedPageCheckpoint
            if (proof == null || page == null || proof.identity != page.identity ||
                !matchesSharedPageCheckpoint(page) || sharedSubmission != null) {
                origin?.submissionFinished(false)
                scheduleRestrictionRefresh(0L)
                return
            }
            val pending = SharedSubmission(page, confirmation)
            sharedSubmission = pending
            fun submit() = dispatchSharedExtensionCall("request_free_extension", request, completedOnWorker = {
                    pending.outcome = it
                }) { reconcileSharedSubmission() }
            val presentation = page.independent
            if (presentation == null) submit()
            else TargetTaskExitBridge.checkOriginalTask(page.binder, presentation.binding, handler) { observed ->
                if (sharedSubmission !== pending) return@checkOriginalTask
                if (observed > 0L && currentIndependentPage(page, proof)) {
                    presentation.updateClaim(confirmation.requestId, observed)
                    submit()
                } else {
                    pending.outcome = Result.success(Bundle().apply { putBoolean(RuleContract.KEY_OK, false) })
                    reconcileSharedSubmission()
                }
            }
        } else {
            handleExtensionResult(confirmation, attempt, runCatching {
                contentResolver.call(RuleContract.CONTENT_URI, "request_free_extension", targetPackage, request)
            }, null)
        }
    }

    private fun dispatchSharedExtensionCall(
        method: String, extras: Bundle,
        completedOnWorker: (Result<Bundle?>) -> Unit = {},
        receive: (Result<Bundle?>) -> Unit,
    ) {
        val pkg = targetPackage
        val resolver = applicationContext.contentResolver
        try {
            io.execute {
                val result = runCatching { resolver.call(RuleContract.CONTENT_URI, method, pkg, extras) }
                completedOnWorker(result)
                handler.post { receive(result) }
            }
        } catch (rejected: java.util.concurrent.RejectedExecutionException) {
            val failure = Result.failure<Bundle?>(rejected)
            completedOnWorker(failure)
            receive(failure)
        }
    }

    private fun reconcileSharedSubmission() {
        val request = sharedSubmission ?: return
        if (checkingSharedReceipt || !resumed || !hasWindowFocus() || isFinishing || isDestroyed ||
            sharedPageCheckpoint !== request.page || !matchesSharedPageCheckpoint(request.page)) return
        val proof = visibleSharedPage?.takeIf { it.isLive() && it.identity == request.page.identity } ?: return
        extensionView.isEnabled = false
        restrictionPanel.renderExtensionChoice(
            com.liuml.apptimelimiter.ui.ExtensionChoiceControls.State.Submitting(
                request.choice.minutes, request.choice.minutes,
            ),
        )
        if (request.outcome == null) {
            handler.removeCallbacks(sharedReceiptRetry)
            handler.postDelayed(sharedReceiptRetry, 250L)
            return
        }
        checkingSharedReceipt = true
        val app = applicationContext
        io.execute {
            val result = runCatching {
                RuleRepository(app).currentSharedSubmissionReceipt(
                    request.page.identity, request.choice.day, request.choice.requestId, request.choice.minutes,
                )
            }
            handler.post {
                checkingSharedReceipt = false
                if (sharedSubmission !== request || !resumed || !hasWindowFocus() || isFinishing || isDestroyed ||
                    !matchesSharedPageCheckpoint(request.page) || visibleSharedPage !== proof || !proof.isLive()) {
                    reconcileSharedSubmission()
                    return@post
                }
                val receipt = result.getOrNull()
                if (receipt != null && receipt.deadlineElapsedMillis > android.os.SystemClock.elapsedRealtime()) {
                    returnAfterSharedGrant(request, receipt.deadlineElapsedMillis)
                } else if (result.isFailure && ++request.attempts < 4) {
                    handler.postDelayed(sharedReceiptRetry, 500L)
                } else {
                    sharedSubmission = null
                    extensionFlow?.detach()
                    extensionFlow = null
                    restrictionPanel.renderExtensionChoice(com.liuml.apptimelimiter.ui.ExtensionChoiceControls.State.Hidden)
                    val reported = request.outcome?.getOrNull()
                    val uncertain = result.isFailure || reported == null || reported.getBoolean(RuleContract.KEY_OK)
                    actionFeedbackView.visibility = View.VISIBLE
                    actionFeedbackView.text = if (uncertain) {
                        if (english) "The extension could not be confirmed." else "未能确认本次延时。"
                    } else {
                        if (english) "Extension not granted." else "本次延时未获批准。"
                    }
                    scheduleRestrictionRefresh(0L)
                }
            }
        }
    }

    private val sharedReceiptRetry = Runnable { reconcileSharedSubmission() }

    private fun returnAfterSharedGrant(request: SharedSubmission, expiresAt: Long) {
        if (taskId == request.page.identity.originalTaskId) {
            finishSharedGrant()
            return
        }
        // The manager's separate task must not reveal an unrelated task underneath it.
        checkingSharedReceipt = true
        TargetTaskExitBridge.returnToTarget(request.page.binder, handler, expiresAt) { returned ->
            checkingSharedReceipt = false
            if (sharedSubmission !== request || !matchesSharedPageCheckpoint(request.page) ||
                isDestroyed || isFinishing) return@returnToTarget
            if (returned) finishSharedGrant()
            else {
                sharedSubmission = null
                extensionFlow?.detach()
                extensionFlow = null
                restrictionPanel.renderExtensionChoice(com.liuml.apptimelimiter.ui.ExtensionChoiceControls.State.Hidden)
                actionFeedbackView.visibility = View.VISIBLE
                actionFeedbackView.text = if (english) "Extension granted. Reopen the original app window."
                    else "延时已生效，请打开原应用窗口。"
                scheduleRestrictionRefresh(0L)
            }
        }
    }

    private fun finishSharedGrant() {
        sharedSubmission = null
        Toast.makeText(this, if (english) "Extension granted." else "延时已生效。", Toast.LENGTH_SHORT).show()
        finishWithoutAnimation("free_extension_granted")
    }

    private fun handleExtensionResult(
        confirmation: ExtensionConfirmation, attempt: Int, outcome: Result<Bundle?>, proof: SharedExtensionPageProof?,
    ) {
        val response = outcome.getOrNull()
        if (response == null && attempt < 4) {
            val origin = extensionFlow
            handler.postDelayed({
                if (extensionFlow === origin && !isFinishing && !isDestroyed) {
                    if (proof == null || (visibleSharedPage === proof && proof.isLive())) {
                        requestFreeExtension(confirmation, attempt + 1)
                    } else {
                        origin?.submissionFinished(false)
                        scheduleRestrictionRefresh(0L)
                    }
                }
            }, 500L)
            return
        }
        val granted = response?.getBoolean(RuleContract.KEY_OK, false) == true
        diagnostic(
            "INFO",
            targetPackage,
            "USER_EXTENSION_RESULT",
            buildString {
                append("ok=").append(granted)
                append("; message=").append(response?.getString(RuleContract.KEY_MESSAGE).orEmpty())
                append("; providerUnavailable=").append(response == null)
                outcome.exceptionOrNull()?.let { error ->
                    append("; error=").append(error.javaClass.simpleName).append(':')
                        .append(error.message.orEmpty().take(120))
                }
            },
        )
        if (granted) {
            if (resumed && extensionFlow?.ownsSubmission(confirmation) == true) finishWithoutAnimation("free_extension_granted")
            else {
                if (proof != null) extensionFlow?.submissionFinished(false)
                scheduleRestrictionRefresh(0L)
            }
        } else {
            extensionFlow?.submissionFinished(allowReselect = response != null)
            actionFeedbackView.visibility = View.VISIBLE
            actionFeedbackView.text = when (response?.getString(RuleContract.KEY_MESSAGE)) {
                "group_usage_pending" -> if (english) "Today's group usage is pending. Try again shortly."
                    else "分组今日用量待确认，请稍后重试。"
                "extension_limit_reached" -> if (english) "Daily or session extension limit reached" else "每日或本轮延时次数已用完"
                "daily_launch_limit_reached" -> if (english) "Daily open limit reached" else "今日启动次数已达到上限"
                "cooldown_required" -> if (english) "Please wait for the cooling-off period" else "当前需完成冷却后才能继续使用"
                "schedule_blocked" -> if (english) "Extensions are unavailable during a blocked period" else "禁止时段不可延时"
                "stale_session" -> if (english) "This control session has changed. Reopen the target app." else "本次管控状态已变化，请重新打开目标应用"
                "rule_not_configured" -> if (english) "The controlling rule has changed." else "管控规则已变化，请重新打开目标应用"
                else -> if (english) "Extension not granted. No time has been added; try again later." else "延时未成功，未增加使用时间，请稍后重试"
            }
            scheduleRestrictionRefresh(0L)
        }
    }

    private fun updateTemporaryAccessSection() {
        if (::restrictionPanel.isInitialized) restrictionPanel.updateTemporaryAccessSection()
    }

    private fun formatRemaining(totalSeconds: Long): String {
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return if (english) {
            buildList {
                if (hours > 0L) add("$hours hr")
                if (minutes > 0L) add("$minutes min")
                if (seconds > 0L || isEmpty()) add("$seconds sec")
            }.joinToString(" ")
        } else {
            buildString {
                if (hours > 0L) append(hours).append("小时")
                if (minutes > 0L) append(minutes).append("分")
                if (seconds > 0L || isEmpty()) append(seconds).append("秒")
            }
        }
    }

    private fun finishWithoutAnimation(reason: String) {
        diagnostic(
            "INFO",
            targetPackage,
            "BREAK_PAGE_ACTIVITY_FINISHING",
            "reason=$reason, attempt=${launchAttemptId.take(12)}, nonRoot=$nonRoot",
        )
        releaseRestrictionUi()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun leaveToHome() {
        val flow = extensionFlow
        if (flow?.isSubmitting == true || sharedSubmission != null || sharedExitForfeit != null) return
        if (nonRoot && !hasTargetExitBridge()) {
            // The guidance neither closes the target nor abandons an open extension choice.
            showManualCloseGuidance()
            return
        }
        val quotaReached = restrictionSnapshot?.reachedKinds.orEmpty().any {
            it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH
        }
        if (usesSharedExtensionHandoff() && (quotaReached || sharedPageCheckpoint != null)) {
            leaveSharedRound()
            return
        }
        if (flow != null && quotaReached) {
            val request = Bundle().apply {
                putString(RuleContract.KEY_EXTENSION_SESSION_ID, flow.session)
                putString(RuleContract.KEY_PROCESS_SESSION_ID, controlSessionId)
                putString(RuleContract.KEY_INCIDENT_ID, restrictionIncidentId)
                putString(RuleContract.KEY_EXTENSION_ACTION, "forfeit")
            }
            runCatching { contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY,
                targetPackage, request) }
            flow.close()
        }
        finishUserExit()
    }

    private fun leaveSharedRound() {
        val page = sharedPageCheckpoint?.takeIf(::matchesSharedPageCheckpoint)
        val mode = runtimeIdentity?.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, -1L) ?: -1L
        if (page == null || mode < 0L) {
            // There is no verified opening to forfeit. The bound exit is still available.
            finishUserExit()
            return
        }
        val expected = exitIdentity()
        val forfeit = Any()
        sharedExitForfeit = forfeit
        taskExitPendingReason = "user_exit"
        invalidateRestrictionRead()
        extensionFlow?.detach()
        extensionFlow = null
        restrictionPanel.renderExtensionChoice(com.liuml.apptimelimiter.ui.ExtensionChoiceControls.State.Hidden)
        com.liuml.apptimelimiter.data.SharedExtensionDepartures.begin(page.identity, mode)
        val app = applicationContext
        val request = Bundle().apply {
            putString(RuleContract.KEY_EXTENSION_SESSION_ID, page.identity.round)
            putString(RuleContract.KEY_PROCESS_SESSION_ID, page.identity.processSession)
            putString(RuleContract.KEY_INCIDENT_ID, page.identity.incident)
            putString(RuleContract.KEY_EXTENSION_ACTION, "forfeit")
            putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_UNTIMED)
            putBoolean(RuleContract.KEY_EXTENSION_SHARED_HANDOFF, true)
            visibleSharedPage?.takeIf { it.isLive() }?.let {
                putString(RuleContract.KEY_EXTENSION_MANAGER_PRESENTATION, it.stamp)
            }
        }
        fun proceed(status: String) {
            if (sharedExitForfeit !== forfeit || isDestroyed || isFinishing) return
            sharedExitForfeit = null
            if (exitIdentity() != expected || !matchesSharedPageCheckpoint(page)) {
                taskExitPendingReason = ""
                scheduleRestrictionRefresh(0L)
                return
            }
            diagnostic(if (status == "confirmed") "INFO" else "WARN", targetPackage,
                "SHARED_EXTENSION_USER_EXIT", "forfeit=$status")
            if (resumed) {
                taskExitPendingReason = ""
                finishUserExit()
            }
        }
        handler.postDelayed({ proceed("pending_storage") }, 1_500L)
        val resolver = app.contentResolver
        try {
            io.execute {
                val saved = com.liuml.apptimelimiter.data.SharedExtensionDepartures.persist(app, page.identity, mode)
                val response = runCatching {
                    resolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY,
                        page.identity.packageName, request)
                }.getOrNull()
                val closed = response?.getBoolean(RuleContract.KEY_OK) == true &&
                    response.getString(RuleContract.KEY_EXTENSION_PHASE) == "CLOSED"
                handler.post {
                    proceed(when {
                        saved && closed -> "confirmed"
                        saved -> "durable_denial"
                        closed -> "ledger_closed"
                        else -> "pending_storage"
                    })
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            com.liuml.apptimelimiter.data.SharedExtensionDepartures.retry(app, page.identity, mode)
            proceed("pending_storage")
        }
    }

    private fun finishUserExit() {
        diagnostic(
            "INFO",
            targetPackage,
            "USER_EXIT_REQUESTED",
            "source=break_page, nonRoot=$nonRoot",
        )
        exitBoundTarget("user_exit")
    }

    private fun claimRestrictionUiFailure(
        packageName: String = targetPackage,
        incidentId: String = restrictionIncidentId,
        sessionId: String = controlSessionId,
        ruleVersion: Long = initialRuleVersion,
        groupVersion: Long = initialGroupVersion,
        ruleSnapshot: Bundle? = null,
    ): String? {
        if (packageName.isBlank() || incidentId.isBlank() || sessionId.isBlank()) return "invalid_control_identity"
        val rule = ruleSnapshot ?: runCatching { contentResolver.call(RuleContract.CONTENT_URI,
            RuleContract.METHOD_GET_RULE, packageName, null) }.getOrNull()
            ?.takeIf { it.getBoolean(RuleContract.KEY_OK, false) } ?: return "restriction_rule_unavailable"
        val candidateIdentity = Bundle().apply {
            putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId)
            putLong(RuleContract.KEY_VERSION, ruleVersion)
            putLong(RuleContract.KEY_GROUP_VERSION, groupVersion)
            putLong(
                RuleContract.KEY_PROTECTION_MODE_GENERATION,
                rule.getLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, Long.MIN_VALUE),
            )
        }
        val response = runCatching {
            contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_CLAIM_RESTRICTION_UI,
                packageName,
                Bundle(candidateIdentity).apply { putString(RuleContract.KEY_INCIDENT_ID, incidentId) },
            )
        }.getOrNull() ?: return "restriction_claim_unavailable"
        if (!response.getBoolean(RuleContract.KEY_OK, false)) {
            return when (response.getString(RuleContract.KEY_MESSAGE)) {
                RuleContract.REASON_STALE_CONTROL_IDENTITY -> RuleContract.REASON_STALE_CONTROL_IDENTITY
                "restriction_ui_active" -> "duplicate_restriction_ui"
                else -> "restriction_claim_rejected"
            }
        }
        val claimedIncidentId = response.getString(RuleContract.KEY_INCIDENT_ID).orEmpty()
        if (claimedIncidentId != incidentId) return "restriction_incident_mismatch"
        if (controlSessionId != sessionId || restrictionIncidentId != incidentId ||
            initialRuleVersion != ruleVersion || initialGroupVersion != groupVersion) {
            revokeSharedPagePresentation()
            sharedPageCheckpoint = null
        }
        controlSessionId = sessionId
        initialRuleVersion = ruleVersion
        initialGroupVersion = groupVersion
        // Re-claiming the UI adopts the revision the rule is actually at now; otherwise the next
        // refresh compares a stale baseline against the fresh snapshot and closes the page.
        initialRuntimeRevision = rule.getLong(
            RuleContract.KEY_RUNTIME_REVISION,
            RuntimeChangePolicy.UNKNOWN_REVISION,
        )
        initialGroupRuntimeRevision = rule.getLong(
            RuleContract.KEY_GROUP_RUNTIME_REVISION,
            RuntimeChangePolicy.UNKNOWN_REVISION,
        )
        runtimeIdentity = candidateIdentity
        restrictionIncidentId = claimedIncidentId
        runtimeRenewedAt = android.os.SystemClock.elapsedRealtime()
        restrictionUiOwned = true
        return null
    }

    private fun transitionRuntime(next: String): Boolean {
        val identity = runtimeIdentity ?: return false
        return runCatching { contentResolver.call(RuleContract.CONTENT_URI,
            RuleContract.METHOD_TRANSITION_CONTROL_RUNTIME, targetPackage, Bundle(identity).apply {
                putString(RuleContract.KEY_INCIDENT_ID, restrictionIncidentId)
                putString(RuleContract.KEY_CONTROL_RUNTIME_STATE, next)
            })?.getBoolean(RuleContract.KEY_OK, false) == true }.getOrDefault(false)
    }

    private fun restoreRuntimeRestriction() {
        if (!transitionRuntime("EXECUTING_RESTRICTION") || !transitionRuntime("RESTRICTION_VISIBLE")) {
            leaveToHomeAndFinish("runtime_restore_failed")
        }
    }

    private fun releaseRestrictionUi() {
        revokeSharedPagePresentation()
        sharedPageCheckpoint = null
        if (!restrictionUiOwned || targetPackage.isBlank() || restrictionIncidentId.isBlank()) return
        // finish() and onDestroy() may both reach here; never cancel a successor's same incident.
        restrictionUiOwned = false
        sendRestrictionUiRelease(targetPackage, restrictionIncidentId, runtimeIdentity)
    }

    private fun sendRestrictionUiRelease(pkg: String, incident: String, identity: Bundle?) {
        runCatching {
            contentResolver.call(
                RuleContract.CONTENT_URI,
                RuleContract.METHOD_RELEASE_RESTRICTION_UI,
                pkg,
                Bundle(identity ?: Bundle()).apply { putString(RuleContract.KEY_INCIDENT_ID, incident) },
            )
        }
    }

    private fun leaveToHomeAndFinish(reason: String) {
        diagnostic(
            "WARN",
            targetPackage,
            "BREAK_PAGE_FAIL_CLOSED",
            "reason=$reason, nonRoot=$nonRoot",
        )
        exitBoundTarget(reason)
    }

    private fun exitBoundTarget(reason: String) {
        if (taskExitInFlight || parentAuthInFlight || isFinishing || isDestroyed) return
        if (reason != "user_exit" && taskExitFailedReason == reason) return
        val mode = targetExitTransport?.getString(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.MODE)
            ?.let { runCatching { com.liuml.apptimelimiter.core.TargetWindowMode.valueOf(it) }.getOrNull() }
            ?: com.liuml.apptimelimiter.core.TargetWindowMode.UNKNOWN
        // Always use the original-task capability. A task can become windowed after the
        // page opens; its old FULLSCREEN snapshot must never authorize global Home.
        val bridge = targetExitTransport?.getBinder(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.EXTRA)
        diagnostic("INFO", targetPackage, "TARGET_TASK_EXIT_REQUESTED",
            "mode=$mode, task=${targetExitTransport?.getInt(com.liuml.apptimelimiter.ipc.TargetTaskExitBridge.TASK_ID, -1)}, reason=$reason")
        if (bridge == null) {
            taskExitFailedReason = reason
            showTaskExitFailure()
            return
        }
        taskExitInFlight = true
        invalidateRestrictionRead()
        taskExitPendingReason = reason
        exitView.isEnabled = false
        exitView.text = if (english) "Closing window…" else "正在关闭窗口…"
        parentUnlockView.isEnabled = false
        extensionView.isEnabled = false
        actionFeedbackView.visibility = View.VISIBLE
        actionFeedbackView.text = if (english) {
            "Closing the app window. Please wait…"
        } else {
            "正在关闭应用窗口，请稍候…"
        }
        val attempt = RetainedTargetExit(exitIdentity(), bridge, reason)
        taskExitAttempt = attempt
        observeTaskExit()
        attempt.start()
    }

    private fun observeTaskExit() {
        val attempt = taskExitAttempt ?: return
        if (!resumed || isFinishing || isDestroyed) return
        attempt.observe { result ->
            if (!resumed || taskExitAttempt !== attempt || isFinishing || isDestroyed) return@observe
            taskExitAttempt = null
            attempt.dispose()
            taskExitInFlight = false
            taskExitPendingReason = ""
            exitView.isEnabled = true
            parentUnlockView.isEnabled = !parentAuthInFlight
            diagnostic(if (result == TargetTaskExitBridge.CLOSED) "INFO" else "WARN", targetPackage,
                "TARGET_TASK_EXIT_RESULT", "task=${targetExitTransport?.getInt(TargetTaskExitBridge.TASK_ID, -1)} result=$result")
            if (result == TargetTaskExitBridge.CLOSED) finishWithoutAnimation(attempt.reason)
            else {
                taskExitFailedReason = attempt.reason
                exitView.text = taskExitActionLabel()
                showTaskExitFailure()
                scheduleRestrictionRefresh(0L)
            }
        }
    }

    private fun currentRestrictionEntryScope(): RestrictionEntryScope? {
        val round = extensionRoundId.ifBlank { controlSessionId }
        if (targetPackage.isBlank() || restrictionIncidentId.isBlank() || round.isBlank()) return null
        return RestrictionEntryScope(targetPackage, round, restrictionIncidentId, controlSessionId,
            initialRuleVersion, initialGroupVersion, initialDayToken)
    }

    private fun entryExpiredFor(scope: RestrictionEntryScope?): Boolean =
        scope != null && (scope == importedExpiredEntryScope ||
            (scope == extensionEntryScope && extensionEntryPresentation.expired))

    private data class RestrictionEntryScope(
        val target: String,
        val round: String,
        val incident: String,
        val session: String,
        val ruleVersion: Long,
        val groupVersion: Long,
        val day: String,
    )

    private fun exitIdentity(): List<String> = listOf("limit", targetPackage, controlSessionId, restrictionIncidentId)

    private fun hasTargetExitBridge(): Boolean =
        targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA) != null

    private fun taskExitActionLabel(): String = when {
        nonRoot && !hasTargetExitBridge() -> if (english) "Close the app manually" else "手动关闭应用"
        nonRoot && taskExitFailedReason.isNotBlank() -> if (english) "Retry closing the window" else "重试关闭窗口"
        else -> if (english) "Close this app window" else "关闭此应用窗口"
    }

    private fun showManualCloseGuidance() {
        controlPanel.setFeedback(
            if (english) "Close the target app from Recents or use its window controls."
            else "请从最近任务关闭目标应用，或使用小窗的关闭按钮。"
        )
    }

    private fun showTaskExitFailure() {
        if (::actionFeedbackView.isInitialized) {
            if (nonRoot && !hasTargetExitBridge()) {
                showManualCloseGuidance()
                return
            }
            actionFeedbackView.text = if (english) "Unable to close the target window. Close it manually or retry. Other apps will stay open."
                else "无法自动关闭目标窗口，请手动关闭或重试。其他应用会保持打开。"
            actionFeedbackView.visibility = View.VISIBLE
        }
    }

    private fun parseMode(raw: String?): ScheduleMode =
        raw?.let { runCatching { ScheduleMode.valueOf(it) }.getOrNull() }
            ?: ScheduleMode.BLOCK_DURING

    companion object {
        private data class ParentRestrictionPageClaim(
            val proof: String,
            val packageName: String,
            val session: String,
            val incident: String,
            val ruleVersion: Long,
            val groupVersion: Long,
            val modeGeneration: Long,
        )

        internal fun matchesParentRestrictionPage(
            proof: String, token: com.liuml.apptimelimiter.core.ControlSessionToken, incident: String,
        ): Boolean = synchronized(ACTIVE_PAGE_LOCK) {
            activeRestrictionTarget == token.packageName &&
                activePage?.get()?.parentRestrictionPageClaim == ParentRestrictionPageClaim(
                    proof, token.packageName, token.sessionId, incident,
                    token.ruleVersion, token.groupVersion, token.modeGeneration,
                )
        }

        /** Usage strings follow the accepted page language even when the Activity locale differs. */
        internal fun restrictionUsageResources(context: Context, english: Boolean): Resources =
            AppLocaleController.wrap(context,
                if (english) AppLanguageMode.ENGLISH else AppLanguageMode.SIMPLIFIED_CHINESE).resources

        @Volatile
        private var activeRestrictionTarget: String? = null
        private val ACTIVE_PAGE_LOCK = Any()
        private var activePage: WeakReference<LimitBlockActivity>? = null

        /** Closes a stale standalone page when parent authentication grants the override. */
        fun finishAuthorizedPageForTarget(target: String, reason: String) {
            if (target.isBlank()) return
            val page = synchronized(ACTIVE_PAGE_LOCK) { activePage?.get() }
            if (page == null || page.isFinishing || page.isDestroyed || page.targetPackage != target) return
            page.handler.post {
                if (activePage?.get() !== page || page.isFinishing || page.isDestroyed ||
                    page.hasCurrentParentAllowance() != true) return@post
                page.diagnostic("INFO", target, "BREAK_PAGE_CLOSED_AFTER_PARENT_AUTH", "reason=${reason.take(80)}")
                page.setParentAuthBusy(false, preservePending = true)
                page.finishWithoutAnimation("parent_override_granted")
            }
        }

        internal fun verifiedSharedPage(packageName: String): SharedExtensionPageProof? = synchronized(ACTIVE_PAGE_LOCK) {
            if (activeRestrictionTarget != packageName) return@synchronized null
            activePage?.get()?.visibleSharedPage?.takeIf { it.identity.packageName == packageName && it.isLive() }
        }

        fun isRestrictionPageForegroundFor(packageName: String): Boolean =
            packageName.isNotBlank() && activeRestrictionTarget == packageName

        const val EXTRA_TARGET_PACKAGE = "target_package"
        const val EXTRA_BREAK_SESSION_TOKEN = "break_session_token"
        const val EXTRA_LAUNCH_ATTEMPT_ID = "launch_attempt_id"
        const val EXTRA_SHARED_EXTENSION_LAUNCH = "shared_extension_launch"
        const val EXTRA_VISIBILITY_DEADLINE = "visibility_deadline_elapsed"
        const val EXTRA_VISIBILITY_RECORDED_ELAPSED = "visibility_recorded_elapsed"
        internal const val EXTRA_INDEPENDENT_VISIBILITY_ACCEPTANCE = "independent_visibility_acceptance"
        const val EXTRA_RULE_VERSION = "rule_version"
        const val EXTRA_GROUP_VERSION = "group_version"
        const val EXTRA_RUNTIME_REVISION = "runtime_revision"
        const val EXTRA_GROUP_RUNTIME_REVISION = "group_runtime_revision"
        const val EXTRA_COOLDOWN_ENDS_AT = "cooldown_ends_at"
        const val EXTRA_EXTENSION_ENDED_RECEIVER = ExtensionEndReceipt.REPLY_RECEIVER
        internal const val EXTRA_DIRECT_EXIT_EXTENSION = "direct_exit_extension"
        /** Set when the hook could not mint a break-session token and the page must verify the caller. */
        const val EXTRA_TOKENLESS_LAUNCH = "tokenless_launch"
        const val EXTRA_SESSION_RESET_AT = "session_reset_at"
        const val EXTRA_REACHED_KINDS = "reached_kinds"
        const val EXTRA_EXTENSION_ROUND_ID = "extension_round_id"
        const val EXTRA_PRE_OPEN_EXTENSION_DENIED = "pre_open_extension_denied"
        const val EXTRA_EXTENSION_FORFEITED = "extension_forfeited"
        internal const val EXTRA_EXTENSION_ENTRY_EXPIRED = "extension_entry_expired"
        const val EXTRA_DAY_TOKEN = "day_token"
        const val EXTRA_ENGLISH = "english"
        const val EXTRA_NON_ROOT = "non_root"
        const val EXTRA_AD_ONLY = "ad_only"
        const val EXTRA_INCIDENT_ID = "incident_id"
        const val EXTRA_CONTROL_SESSION_ID = "control_session_id"
        const val EXTRA_VISIBILITY_RECEIVER = "visibility_receiver"
        const val EXTRA_VISIBILITY_RESULT_REASON = "visibility_result_reason"
        const val RESULT_VISIBILITY_SHOWN = 1
        const val RESULT_VISIBILITY_FAILED = 2
        private const val STATE_VISIBILITY_ATTEMPT_ID = "state_visibility_attempt_id"
        private const val STATE_VISIBILITY_RECEIVER = "state_visibility_receiver"
        private const val STATE_SHARED_PAGE_CHECKPOINT = "state_shared_page_checkpoint"
        private const val STATE_VISIBILITY_RESULT_SENT = "state_visibility_result_sent"
        private const val STATE_DUPLICATE_RECEIVER = "state_duplicate_receiver"
        private const val STATE_DUPLICATE_ATTEMPT = "state_duplicate_attempt"
        private const val STATE_DUPLICATE_DEADLINE = "state_duplicate_deadline"
        private const val STATE_AUTHORIZED = "state_authorized"
        private const val STATE_TARGET_PACKAGE = "state_target_package"
        private const val STATE_LAUNCH_ATTEMPT_ID = "state_launch_attempt_id"
        private const val STATE_CONFIRMED_ATTEMPT_ID = "state_confirmed_attempt_id"
        private const val STATE_RULE_VERSION = "state_rule_version"
        private const val STATE_GROUP_VERSION = "state_group_version"
        private const val STATE_RUNTIME_REVISION = "state_runtime_revision"
        private const val STATE_GROUP_RUNTIME_REVISION = "state_group_runtime_revision"
        private const val STATE_COOLDOWN_ENDS_AT = "state_cooldown_ends_at"
        private const val STATE_SESSION_RESET_AT = "state_session_reset_at"
        private const val STATE_REACHED_KINDS = "state_reached_kinds"
        private const val STATE_EXTENSION_ROUND_ID = "state_extension_round_id"
        private const val STATE_HAS_REACHED_KINDS = "state_has_reached_kinds"
        private const val STATE_DAY_TOKEN = "state_day_token"
        private const val STATE_ENGLISH = "state_english"
        private const val STATE_NON_ROOT = "state_non_root"
        private const val STATE_AD_ONLY = "state_ad_only"
        private const val STATE_INCIDENT_ID = "state_incident_id"
        private const val STATE_CONTROL_SESSION_ID = "state_control_session_id"
        private const val STATE_PARENT_AUTH_TOKEN = "state_parent_auth_token"
        private const val STATE_PARENT_AUTH_SESSION = "state_parent_auth_session"
        private const val STATE_PARENT_AUTH_DEADLINE = "state_parent_auth_deadline"
        private const val REQUEST_PARENT_UNLOCK = 901
        private const val PARENT_AUTH_POLL_MILLIS = 250L
        private const val REFRESH_INTERVAL_MS = 1_000L
        private const val DUPLICATE_VISIBILITY_TIMEOUT_MS = 1_500L
        private const val TASK_FRONT_FALLBACK_DELAY_MS = 750L
    }

    private fun diagnostic(
        level: String,
        packageName: String,
        event: String,
        message: String,
    ) {
        if (io.isShutdown) return
        val app = applicationContext
        val incident = restrictionIncidentId.takeIf { it.isNotBlank() }
        io.execute {
            runCatching {
                if (AuthorityStartup.isReady && RuleRepository(app).getGlobalSettings().diagnosticsEnabled) {
                    DiagnosticsRepository(app).append(level = level,
                        packageName = packageName.ifBlank { app.packageName }, event = event,
                        message = message, incidentId = incident)
                }
            }
        }
    }
}
