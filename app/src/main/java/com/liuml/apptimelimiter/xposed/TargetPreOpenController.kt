package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.PreOpenDecisionActivity
import com.liuml.apptimelimiter.core.ControlSessionIdentity
import com.liuml.apptimelimiter.core.ControlPresentation
import com.liuml.apptimelimiter.core.PreOpenProviderWait
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.ipc.PreOpenGateClient
import com.liuml.apptimelimiter.ipc.PreOpenGateSnapshot
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import com.liuml.apptimelimiter.security.ControlActivityTokens
import com.liuml.apptimelimiter.ui.PreOpenPanelFactory
import com.liuml.apptimelimiter.ui.PlanPopup
import com.liuml.apptimelimiter.ui.ControlPanelView
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import com.liuml.apptimelimiter.ui.TargetUiPalette
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors

/** One gate survives host replacement; all Provider calls run off the host main thread. */
internal class TargetPreOpenController(
    initialActivity: Activity,
    private val identity: ControlSessionIdentity,
    private val presentation: ControlPresentation,
    private val themeMode: AppThemeMode,
    private val themeColor: AppThemeColor,
    private val english: Boolean,
    private val maxPlanMillis: Long?,
    private val legacy: (Activity) -> Boolean,
    private val onComplete: (Activity, Bundle) -> Unit,
    private val onExit: (Activity) -> Unit,
    private val providerKnownUnavailable: Boolean,
    private val recoverInBackground: (Activity, (Boolean) -> Unit) -> Unit,
    private val recheckAuthority: (Activity) -> Boolean,
    private val trace: (String) -> Unit,
    private val onVisibility: (Boolean) -> Unit,
    private val onDecisionShown: (Activity, Int) -> Unit,
    private val diagnosticCycle: Long?,
) {
    var active = true
        private set
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { task -> Thread(task, "TimeStopGate").apply { isDaemon = true } }
    private val client = PreOpenGateClient(initialActivity.applicationContext, identity.packageName, trace)
    private val token = UUID.randomUUID().toString()
    private var activity = WeakReference(initialActivity)
    private var ticket: Bundle? = null
    private var completedResult: Bundle? = null
    private var panel: SessionPlanPanel? = null
    private var owner = 0L
    private var requestId: String? = null
    private var usageRejectedRequestId: String? = null
    private var pendingAction: Pair<String, Long>? = null
    private val openingDay = LocalDate.now()
    private var receiptWaitRenewed = false
    private var busy = false
    private var external = presentation == ControlPresentation.EXTERNAL_COMPAT
    private var dialog: Dialog? = null
    private var dialogHost = WeakReference<Activity>(null)
    private var providerWaitDeadline = 0L
    private var earlyBootWait = false
    private var recoveryReason: String? = null
    private var retries = 0
    private var bridgeRequested = false
    private var bridgeReady = false
    private var connecting = false
    private var readingAfterResume = false
    private var issueAttempted = false
    private val autoRetry = Runnable {
        val current = activity.get() ?: return@Runnable
        if (!active || !foreground || busy ||
            PreOpenProviderWait.remaining(providerWaitDeadline, SystemClock.elapsedRealtime()) == 0L
        ) return@Runnable
        trace("provider_auto_retry;attempt=${++retries}")
        bridgeReady = false
        retry(current)
    }
    private val providerWaitTimeout = Runnable { expireProviderWait() }
    private val bridgeWatchdog = Runnable {
        activity.get()?.takeIf { active && foreground && busy }?.let(::startBridge)
    }
    private val dialogHeartbeat = object : Runnable {
        override fun run() {
            if (!foreground || dialog?.isShowing != true) return
            onVisibility(true)
            main.postDelayed(this, 2_000L)
        }
    }
    private var draft: Long? = null
    private var foreground = true
    private var legacyPending = false
    private var legacyAttempted = false

    fun matches(ruleVersion: Long, groupId: String, groupVersion: Long, modeGeneration: Long): Boolean =
        identity.ruleVersion == ruleVersion && identity.groupId == groupId &&
            identity.groupVersion == groupVersion && identity.modeGeneration == modeGeneration

    fun start() {
        if (!active || busy) return
        val current = activity.get() ?: return
        if (!beginProviderWait(current)) return
        busy = true
        if (providerKnownUnavailable) startBridge(current)
        val recoveringIssue = issueAttempted
        issueAttempted = true
        io.execute {
            val issued = runCatching {
                // The current authority can reissue the same live lease without re-reserving.
                // Older providers may still require an explicit lookup on an ambiguous retry.
                val saved = if (recoveringIssue && !BuildConfig.MODERN_XPOSED_ENABLED) client.read(token) else null
                if (saved != null && saved.getString(RuleContract.KEY_GATE_RESULT_CODE) != "EXPIRED") saved
                else client.create(token, identity.sessionId, maxPlanMillis)
            }
            val capabilities = if (!BuildConfig.MODERN_XPOSED_ENABLED &&
                issued.getOrNull() == null && !recoveringIssue) client.capabilities() else null
            main.post {
                if (!acceptProviderWaitReply()) return@post
                busy = false
                if (capabilities?.getBoolean(RuleContract.KEY_OK) == true &&
                    capabilities.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 0) < 2) {
                    legacyPending = true
                    panel = null
                    runLegacyFallback()
                    return@post
                }
                val current = activity.get() ?: return@post
                if (issued.isFailure || isTransportUnavailable(issued.getOrNull(), initialTicket = true)) {
                    transportFailure(current)
                    return@post
                }
                val ticketState = issued.getOrNull()
                if (ticketState?.getBoolean(RuleContract.KEY_OK) == true) {
                    ticket = ticketState
                    if (foreground && PreOpenProviderWait.remaining(
                            providerWaitDeadline, SystemClock.elapsedRealtime(),
                        ) > 0L
                    ) {
                        recoveryReason = null
                        resume(current)
                    }
                } else {
                    showError(ticketState?.getString(RuleContract.KEY_GATE_RESULT_CODE))
                }
            }
        }
    }

    fun hasSubmittedDecision(): Boolean =
        active && ticket != null && pendingAction != null && requestId != null && openingDay == LocalDate.now()

    fun resume(current: Activity, recoverSubmittedDecision: Boolean = false) {
        if (!active) return
        foreground = true
        val changedHost = activity.get() !== current
        if (changedHost) {
            draft = panel?.draftMillis() ?: draft
            dismissDialog()
            panel = null
        }
        activity = WeakReference(current)
        if (recoverSubmittedDecision && hasSubmittedDecision() && !receiptWaitRenewed &&
            PreOpenProviderWait.remaining(providerWaitDeadline, SystemClock.elapsedRealtime()) == 0L
        ) {
            receiptWaitRenewed = true
            recoveryReason = null
            clearProviderWait()
        }
        completedResult?.let {
            completedResult = null
            finishResult(it)
            return
        }
        recoveryReason?.let {
            showRecovery(it)
            return
        }
        if (legacyPending) {
            runLegacyFallback()
            return
        }
        if (busy) {
            if (providerWaitDeadline > 0L || recoverSubmittedDecision) beginProviderWait(current)
            return
        }
        if (ticket == null) { start(); return }
        if (!beginProviderWait(current)) return
        val needsClaim = changedHost || owner <= 0L
        val pending = pendingAction
        val pendingId = requestId?.takeUnless { it == usageRejectedRequestId }
        val lease = ticket
        val pendingOwner = owner
        busy = true
        panel?.setActionState(true)
        io.execute {
            val receipt = if (pendingId != null) client.query(token, pendingId, lease) else null
            val state = if (receipt?.getBoolean(RuleContract.KEY_OK) == true) receipt
                else if (needsClaim && lease != null && pendingId == null) lease
                else client.read(token)
            val completed = !state?.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).isNullOrEmpty()
            val claimed = if (state?.getBoolean(RuleContract.KEY_OK) != true || completed || external) state
                else if (pendingId != null && pending != null) {
                    // Preserve the original lease, action and request ID. A changed owner is denied.
                    client.submit(token, pendingOwner, pendingId, pending.first, pending.second, lease)
                } else if (needsClaim) client.claim(token, state) else state
            main.post {
                if (!acceptProviderWaitReply()) return@post
                busy = false
                if (state == null || isTransportUnavailable(state)) {
                    activity.get()?.let(::transportFailure)
                    return@post
                }
                if (!state.getBoolean(RuleContract.KEY_OK)) {
                    showError(state.getString(RuleContract.KEY_GATE_RESULT_CODE))
                    return@post
                }
                if (completed) { finishResult(state); return@post }
                if (isTransportUnavailable(claimed)) {
                    activity.get()?.let(::transportFailure)
                    return@post
                }
                if (claimed?.getBoolean(RuleContract.KEY_OK) != true) {
                    requestId = null
                    pendingAction = null
                    showError(claimed?.getString(RuleContract.KEY_GATE_RESULT_CODE))
                    return@post
                }
                if (pendingId != null && !claimed.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).isNullOrEmpty()) {
                    finishResult(claimed)
                    return@post
                }
                val host = activity.get() ?: return@post
                if (!recheckAuthority(host)) {
                    if (active) transportFailure(host)
                    return@post
                }
                val wasPending = PreOpenPanelFactory.isUsagePending(ticket)
                ticket = claimed
                owner = claimed.getLong(RuleContract.KEY_GATE_OWNER_GENERATION)
                if (!foreground) return@post
                if (external) launchExternal()
                else if (!needsClaim && panel != null && !wasPending && !PreOpenPanelFactory.isUsagePending(claimed)) {
                    clearProviderWait()
                    panel?.setActionState(false)
                } else render()
            }
        }
    }

    fun pause(current: Activity) {
        if (activity.get() !== current) return
        foreground = false
        if (busy) readingAfterResume = true
        main.removeCallbacks(autoRetry)
        if (dialog != null) {
            draft = panel?.draftMillis() ?: draft
            dismissDialog()
            panel = null
        }
    }

    private fun render() {
        val current = activity.get()?.takeUnless { it.isDestroyed || it.isFinishing } ?: return
        val state = ticket ?: return
        recoveryReason = null
        // The ticket carries the authoritative wait; log it so a device log can prove the panel
        // never re-derives an escalated wait inside the target process.
        android.util.Log.i("AppTimeLimiter", "PRE_OPEN_WAIT_SOURCE source=provider;waitedMs=" +
            (state.getLong(com.liuml.apptimelimiter.ipc.RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS) * 1_000L))
        val view = PreOpenPanelFactory.create(current, state,
            TargetUiPalette.resolve(current, themeMode, themeColor), english, ::submit, ::exit, ::retryUsage)
        view.restoreDraft(draft)
        panel = view
        if (showDialog(current, view)) {
            clearProviderWait()
            val missingCount = PreOpenGateSnapshot.fromBundle(state).usageTexts.count { it.missing }
            onDecisionShown(current, missingCount)
        } else {
            external = true
            panel = null
            launchExternal()
        }
    }

    private fun retryUsage() {
        val previous = ticket ?: return
        val view = panel ?: return
        val current = activity.get() ?: return
        if (!active || busy || external || !foreground || !PreOpenPanelFactory.isUsagePending(previous) ||
            dialog?.isShowing != true || !view.isAttachedToWindow || !beginProviderWait(current)) return
        busy = true
        draft = view.draftMillis() ?: draft
        io.execute {
            val fresh = client.read(token)
            main.post {
                if (!acceptProviderWaitReply()) return@post
                busy = false
                if (isTransportUnavailable(fresh)) {
                    activity.get()?.let(::transportFailure)
                    return@post
                }
                clearProviderWait()
                val code = fresh?.getString(RuleContract.KEY_GATE_RESULT_CODE)
                if (fresh?.getBoolean(RuleContract.KEY_OK) == true) {
                    if (!PreOpenPanelFactory.isSameOpening(previous, fresh)) {
                        panel = null
                        showError("STATE_CHANGED")
                    } else if (!fresh.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).isNullOrEmpty()) {
                        finishResult(fresh)
                    } else {
                        val host = activity.get() ?: return@post
                        if (!recheckAuthority(host)) {
                            if (active) transportFailure(host)
                            return@post
                        }
                        ticket = fresh
                        render()
                    }
                } else if (code in setOf("EXPIRED", "STATE_CHANGED", "QUOTA_EXHAUSTED")) {
                    panel = null
                    showError(code)
                } else {
                    view.setActionState(false, PreOpenPanelFactory.feedback(code, english))
                }
            }
        }
    }

    private fun showDialog(current: Activity, view: View): Boolean {
        val existing = dialog?.takeIf { it.isShowing && dialogHost.get() === current }
        if (existing != null) {
            return runCatching {
                existing.setContentView(view)
                PlanPopup.configure(existing.window, TargetUiPalette.resolve(current, themeMode, themeColor))
                true
            }.getOrDefault(false)
        }
        dismissDialog()
        dialog = PlanPopup.show(current, view, TargetUiPalette.resolve(current, themeMode, themeColor)) {
            if (recoveryReason != null) exit() else if (!busy) panel?.handleBack()
        }
            ?: return false
        dialogHost = WeakReference(current)
        trace("presentation=provider_dialog")
        main.post(dialogHeartbeat)
        return true
    }

    private fun dismissDialog() {
        val current = dialog
        dialog = null
        dialogHost.clear()
        main.removeCallbacks(dialogHeartbeat)
        if (current != null) onVisibility(false)
        runCatching { current?.dismiss() }
    }

    /** Switches to the v1 surface only from a live, resumed host, and only once. */
    private fun runLegacyFallback() {
        if (!active || !legacyPending || legacyAttempted || !foreground) return
        val current = activity.get()?.takeUnless { it.isDestroyed || it.isFinishing } ?: return
        legacyAttempted = true
        legacyPending = false
        clearProviderWait()
        dismissDialog()
        panel = null
        busy = false
        active = false
        io.shutdown()
        if (!runCatching { legacy(current) }.getOrDefault(false)) onExit(current)
    }

    private fun submit(action: String, millis: Long) {
        if (!active || busy || external || !foreground) return
        val view = panel ?: return
        if (dialog?.isShowing != true || !view.isAttachedToWindow) return
        val current = activity.get() ?: return
        if (!beginProviderWait(current)) return
        busy = true
        draft = view.draftMillis()
        val selection = action to millis
        if (pendingAction != selection) {
            requestId = UUID.randomUUID().toString()
            pendingAction = selection
            usageRejectedRequestId = null
            receiptWaitRenewed = false
        }
        val id = requestId ?: UUID.randomUUID().toString().also { requestId = it }
        val lease = ticket
        val ownerAtSubmit = owner
        view.setActionState(true)
        io.execute {
            val submitted = client.submit(token, ownerAtSubmit, id, action, millis, lease)
            val result = if (submitted?.getBoolean(RuleContract.KEY_OK) == true) submitted
                else if (isTransportUnavailable(submitted)) client.query(token, id, lease)
                    ?.takeIf { it.getBoolean(RuleContract.KEY_OK) } ?: submitted
                else submitted
            main.post {
                val code = result?.getString(RuleContract.KEY_GATE_RESULT_CODE)
                val usagePending = result?.getBoolean(RuleContract.KEY_OK) != true &&
                    PreOpenPanelFactory.isUsagePending(result) &&
                    code !in setOf("QUOTA_EXHAUSTED", "EXPIRED", "STATE_CHANGED")
                if (active && usagePending) {
                    ticket = ticket?.let(PreOpenPanelFactory::awaitingUsage)
                    if (code == "UNAVAILABLE" && action in setOf("CONFIRM", "USE_REMAINDER")) {
                        usageRejectedRequestId = id
                    }
                }
                if (!acceptProviderWaitReply()) return@post
                busy = false
                if (result?.getBoolean(RuleContract.KEY_OK) == true) finishResult(result)
                else {
                    if (isTransportUnavailable(result)) {
                        activity.get()?.let(::transportFailure)
                        return@post
                    }
                    clearProviderWait()
                    if (code == "QUOTA_EXHAUSTED" || code == "STATE_CHANGED") {
                        val host = activity.get() ?: return@post
                        if (!recheckAuthority(host)) return@post
                    }
                    // A transport failure keeps the request ID for an idempotent retry.
                    if (code != null && code != "UNAVAILABLE") { requestId = null; pendingAction = null }
                    if (code == "QUOTA_EXHAUSTED") {
                        panel = null
                        if (foreground) showError(code)
                        return@post
                    }
                    if (foreground && !external && (usagePending || panel !== view)) render()
                    panel?.setActionState(false, if (code == "UNAVAILABLE" && usagePending) null
                        else PreOpenPanelFactory.feedback(code, english))
                    if (external && foreground) launchExternal()
                }
            }
        }
    }

    private fun finishResult(result: Bundle) {
        val valid = com.liuml.apptimelimiter.core.ControlGateResultPolicy.accepts(identity,
            ControlSessionIdentity(result.getString("package").orEmpty(),
                result.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID).orEmpty(),
                result.getLong(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION, -1),
                result.getString(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID).orEmpty(),
                result.getLong(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION, -1),
                result.getLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION, -1)),
            result.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION),
            result.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, -1))
        if (!valid) { showError("STATE_CHANGED"); return }
        val current = activity.get() ?: return
        val action = result.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION)
        if (action !in setOf("CONFIRM", "SKIP", "CANCEL")) { showError("UNAVAILABLE"); return }
        if (!foreground) { completedResult = result; return }
        clearProviderWait()
        recoveryReason = null
        active = false
        dismissDialog()
        io.shutdown()
        trace("decision_complete;action=$action")
        if (action == "CANCEL") onExit(current) else onComplete(current, result)
    }

    private fun launchExternal() {
        if (!foreground || !active || busy) return
        val current = activity.get() ?: return
        if (!beginProviderWait(current)) return
        busy = true
        io.execute {
            val entryToken = client.issueControlEntryToken()
            main.post {
                if (!acceptProviderWaitReply()) return@post
                busy = false
                if (entryToken == null) {
                    activity.get()?.let(::transportFailure)
                    return@post
                }
                val current = activity.get()?.takeUnless { it.isFinishing || it.isDestroyed } ?: return@post
                if (!foreground) return@post
                val bridge = runCatching {
                    TargetTaskExitBridge(current, ModuleUid.resolve(current)) { active }
                }.getOrNull()
                val transport = Bundle().apply { putBinder(TargetTaskExitBridge.EXTRA, bridge) }
                val intent = PreOpenDecisionActivity.createIntent(current, token, transport)
                    .putExtra("package", identity.packageName)
                    .putExtra("pre_open_plan_draft", draft ?: -1L)
                diagnosticCycle?.let { intent.putExtra(PreOpenDecisionActivity.EXTRA_DIAGNOSTIC_CYCLE, it) }
                intent.putExtra(ControlActivityTokens.EXTRA_TOKEN, entryToken)
                if (runCatching { current.startActivity(intent) }.isFailure) {
                    trace("external_failed")
                    showRecovery("external_failed")
                } else {
                    clearProviderWait()
                    trace("presentation=external")
                }
            }
        }
    }

    private fun showError(code: String?) {
        trace("decision_unavailable;reason=${code?.take(32) ?: "UNAVAILABLE"}")
        val current = activity.get() ?: return
        clearProviderWait()
        recoveryReason = null
        if (!foreground) return
        if ((code == "QUOTA_EXHAUSTED" || code == "STATE_CHANGED") && !recheckAuthority(current) && !active) return
        if (panel != null) {
            panel?.setActionState(false, PreOpenPanelFactory.feedback(code, english))
            return
        }
        val view = ControlPanelView(current,
            TargetUiPalette.resolve(current, themeMode, themeColor), english, fullPage = false)
        view.setAppIdentity(identity.packageName)
        view.statusView.text = if (english) "TIME STOP · BEFORE OPENING" else "时停 · 打开前决策"
        view.titleView.text = if (english) "Usage paused" else "使用已暂停"
        view.descriptionView.text = PreOpenPanelFactory.exitOnlyFeedback(code, english)
        view.addAction(if (english) "Exit app" else "退出应用", onClick = ::exit)
        if (!showDialog(current, view)) {
            cancel()
            onExit(current)
        }
    }

    private fun showRecovery(reason: String) {
        recoveryReason = reason
        draft = panel?.draftMillis() ?: draft
        panel = null
        if (!foreground) return
        val current = activity.get()?.takeUnless { it.isDestroyed || it.isFinishing } ?: return
        val view = ControlPanelView(current,
            TargetUiPalette.resolve(current, themeMode, themeColor), english, fullPage = false)
        view.setAppIdentity(identity.packageName)
        view.titleView.text = if (english) "Usage paused" else "使用已暂停"
        view.descriptionView.text = PreOpenPanelFactory.exitOnlyFeedback(null, english)
        view.addAction(if (english) "Exit app" else "退出应用", onClick = ::exit)
        if (showDialog(current, view)) {
            trace("provider_recovery_visible;reason=$reason;pending=$busy")
        } else {
            trace("provider_recovery_surface_failed;reason=$reason")
            android.widget.Toast.makeText(current, view.descriptionView.text, android.widget.Toast.LENGTH_LONG).show()
            exit()
        }
    }

    private fun retry(current: Activity) {
        if (busy || !active || !foreground || activity.get() !== current) return
        recoveryReason = null
        if (providerWaitDeadline == 0L) connecting = false
        if (ticket == null) start() else resume(current)
    }

    private fun exit() {
        val current = activity.get() ?: return
        cancel()
        onExit(current)
    }

    fun cancel() {
        if (!active) return
        active = false
        clearProviderWait()
        dismissDialog()
        io.execute { client.cancel(token) }
        io.shutdown()
        panel = null
        activity.clear()
    }

    private fun beginProviderWait(current: Activity): Boolean {
        val now = SystemClock.elapsedRealtime()
        val newWait = providerWaitDeadline == 0L
        if (newWait) {
            earlyBootWait = PreOpenProviderWait.useEarlyBootBudget(now,
                initialTicket = ticket == null && requestId == null && !issueAttempted,
                providerKnownUnavailable = providerKnownUnavailable)
        }
        providerWaitDeadline = PreOpenProviderWait.deadline(providerWaitDeadline, now, earlyBootWait)
        if (newWait && earlyBootWait) trace("provider_early_boot_wait;remainingMs=${providerWaitDeadline - now}")
        if (newWait) {
            retries = 0
            bridgeRequested = false
            bridgeReady = false
            PreOpenProviderWait.bridgeDelay(providerWaitDeadline, now)?.let {
                main.postDelayed(bridgeWatchdog, it)
            }
        }
        val remaining = PreOpenProviderWait.remaining(providerWaitDeadline, now)
        if (remaining == 0L) {
            expireProviderWait()
            return false
        }
        if (!foreground) return true
        if (dialog?.isShowing != true || dialogHost.get() !== current || (!connecting && panel == null)) {
            val waiting = ControlPanelView(current,
                TargetUiPalette.resolve(current, themeMode, themeColor), english, fullPage = false)
            waiting.setAppIdentity(identity.packageName)
            waiting.titleView.text = if (english) "Connecting to Time Stop…" else "正在连接时停…"
            if (!showDialog(current, waiting)) {
                trace("provider_wait_surface_failed")
                exit()
                return false
            }
            trace("provider_wait_visible")
            connecting = true
        }
        main.removeCallbacks(providerWaitTimeout)
        main.postDelayed(providerWaitTimeout, remaining)
        return true
    }

    private fun acceptProviderWaitReply(): Boolean {
        // A slow response still belongs to this ticket. In particular a submitted decision can
        // have committed even though the waiting UI already timed out.
        if (!active) return false
        if (readingAfterResume || !foreground) {
            busy = false
            readingAfterResume = false
            // Query the same ticket on return. Never deliver a result to the departed host.
            if (foreground) activity.get()?.let { resume(it) }
            return false
        }
        return true
    }

    private fun expireProviderWait() {
        if (!active || providerWaitDeadline == 0L || !foreground) return
        val remaining = PreOpenProviderWait.remaining(providerWaitDeadline, SystemClock.elapsedRealtime())
        if (remaining > 0L) {
            main.postDelayed(providerWaitTimeout, remaining)
            return
        }
        if (recoveryReason == "provider_wait_timeout") return
        trace("provider_wait_timeout;action=recovery")
        // Preserve the current wait identity for its bounded bridge callback and any receipt.
        connecting = false
        main.removeCallbacks(autoRetry)
        main.removeCallbacks(bridgeWatchdog)
        showRecovery("provider_wait_timeout")
    }

    private fun clearProviderWait() {
        providerWaitDeadline = 0L
        earlyBootWait = false
        connecting = false
        main.removeCallbacks(providerWaitTimeout)
        main.removeCallbacks(autoRetry)
        main.removeCallbacks(bridgeWatchdog)
    }

    private fun transportFailure(current: Activity) {
        if (PreOpenProviderWait.remaining(providerWaitDeadline, SystemClock.elapsedRealtime()) == 0L) {
            showRecovery(recoveryReason ?: "provider_unreachable")
            return
        }
        if (panel != null) {
            draft = panel?.draftMillis() ?: draft
            panel = null
            connecting = false
            if (!beginProviderWait(current)) return
        }
        startBridge(current)
        scheduleRetry()
    }

    private fun startBridge(current: Activity) {
        val deadline = providerWaitDeadline
        if (!bridgeRequested && PreOpenProviderWait.remaining(deadline, SystemClock.elapsedRealtime()) > 0L) {
            bridgeRequested = true
            trace("provider_auto_bridge_requested")
            recoverInBackground(current) { recovered ->
                if (active && foreground && recovered && providerWaitDeadline == deadline &&
                    activity.get()?.let { !it.isFinishing && !it.isDestroyed } == true
                ) {
                    val now = SystemClock.elapsedRealtime()
                    val followUpDeadline = PreOpenProviderWait.deadlineAfterBridge(deadline, now)
                    val remaining = PreOpenProviderWait.remaining(followUpDeadline, now)
                    if (remaining == 0L) return@recoverInBackground
                    providerWaitDeadline = followUpDeadline
                    bridgeReady = true
                    trace("provider_auto_bridge_ready")
                    main.removeCallbacks(providerWaitTimeout)
                    main.postDelayed(providerWaitTimeout, remaining)
                    if (followUpDeadline > deadline) {
                        trace("provider_recovery_budget;remainingMs=$remaining")
                    }
                    if (!busy) scheduleRetry()
                }
            }
        }
    }

    private fun scheduleRetry() {
        val delay = PreOpenProviderWait.retryDelay(retries, providerWaitDeadline,
            SystemClock.elapsedRealtime(), bridgeReady, earlyBootWait) ?: return
        main.removeCallbacks(autoRetry)
        main.postDelayed(autoRetry, delay)
    }

    private fun isTransportUnavailable(result: Bundle?, initialTicket: Boolean = false): Boolean =
        result == null || PreOpenProviderWait.retryableReply(
            result.getString(RuleContract.KEY_GATE_RESULT_CODE), result.getString("reason"), initialTicket,
        )

}
