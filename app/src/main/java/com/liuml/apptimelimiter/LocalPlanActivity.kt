package com.liuml.apptimelimiter

import com.liuml.apptimelimiter.localization.UiLanguage
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.liuml.apptimelimiter.core.TaskLocalPlanLifetimePolicy
import com.liuml.apptimelimiter.core.LocalPlanSessionPolicy
import com.liuml.apptimelimiter.ipc.LocalPlanBridge
import com.liuml.apptimelimiter.ui.LocalPlanPanelFactory
import com.liuml.apptimelimiter.ui.PlanPopup
import com.liuml.apptimelimiter.ui.PlanPageWindow
import com.liuml.apptimelimiter.ui.ControlPanelView
import com.liuml.apptimelimiter.ui.TargetUiColors
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import com.liuml.apptimelimiter.ui.TargetUiPalette
import java.util.UUID
import com.liuml.apptimelimiter.security.ControlActivityGuard

/** Display-only host. It neither requests a manager allowance nor applies a target plan. */
open class LocalPlanActivity : Activity() {
    private val sameTask get() = this is TaskLocalPlanActivity
    private var exitBridge: IBinder? = null
    private val exitTimeout = Runnable {
        if (closing && !isFinishing && !isDestroyed) {
            closing = false
            handleExitFailure()
        }
    }
    private fun verifyTask(first: Boolean = false): Boolean =
        !sameTask || TaskControlLaunch.matches(this, first).also { if (!it) finish() }

    override fun onMultiWindowModeChanged(inMultiWindow: Boolean, config: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(inMultiWindow, config)
        verifyTask()
    }

    private fun configure(colors: TargetUiColors) {
        if (sameTask) PlanPageWindow.configure(window, colors) else PlanPopup.configure(window, colors)
    }
    private val main = Handler(Looper.getMainLooper())
    private var bridge: IBinder? = null
    private var bridgeDeathRecipient: IBinder.DeathRecipient? = null
    private var sessionId = ""
    private var boot: String? = null
    private var owner = 0L
    private var generation = 0L
    private var resumed = false
    private var busy = false
    private var failed = false
    private var retryableFailure = false
    private var completed = false
    private var closing = false
    private var submitInFlight = false
    private var closeAfterSubmit = false
    private var english = false
    private var panel: SessionPlanPanel? = null
    private var draft: Long? = null
    private var draftExtension: Boolean? = null
    private var requestedExtension: Boolean? = null
    private var requestId = ""
    private var requestedAction = ""
    private var requestedMillis = 0L
    private var requestedOwner = 0L
    private var expiresElapsed = 0L
    private var terminalReceiptReason: String? = null
    private var receiptReadStarted = false
    private var decisionVisibilityLogged = false
    private val refresh = Runnable { refreshVisibleSession() }
    private val taskPageExpiry = Runnable { retireStaleTaskPage() }
    private val closeFallback = Runnable {
        if (closing && !completed && !isFinishing && !isDestroyed) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ControlActivityGuard.admit(this, savedInstanceState != null, requireResultCaller = sameTask) ||
            (sameTask && !ControlActivityGuard.admitTaskCaller(this, intent.getStringExtra("package"))) ||
            !verifyTask(savedInstanceState == null)) {
            finish()
            return
        }
        exitBridge = intent.getBundleExtra(TargetTaskExitBridge.EXTRA)?.getBinder(TargetTaskExitBridge.EXTRA)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { handlePlanBack() }
        }
        english = UiLanguage.isEnglish(this)
        readIntent(savedInstanceState)
    }

    private fun readIntent(saved: Bundle?) {
        bridge = runCatching { intent.getBundleExtra(EXTRA_BRIDGE)?.getBinder(EXTRA_BRIDGE) }.getOrNull()
        sessionId = runCatching { intent.getStringExtra(EXTRA_SESSION_ID).orEmpty() }.getOrDefault("")
        if (saved?.getString(EXTRA_SESSION_ID) == sessionId) {
            draftExtension = saved.takeIf { it.containsKey("savedDraftExtension") }?.getBoolean("savedDraftExtension")
            requestedExtension = saved.takeIf { it.containsKey("savedRequestExtension") }?.getBoolean("savedRequestExtension")
            draft = saved.getLong("savedDraft", -1L).takeIf { it > 0L }
            requestId = saved.getString("savedRequest").orEmpty()
            requestedAction = saved.getString("savedAction").orEmpty()
            requestedMillis = saved.getLong("savedMillis")
            requestedOwner = saved.getLong("savedOwner")
            boot = saved.getString("savedBoot")
            if (sameTask && !boot.isNullOrBlank()) expiresElapsed = saved.getLong("savedLeaseExpiry")
        }
        if (bridge == null || !runCatching { UUID.fromString(sessionId).toString() == sessionId }.getOrDefault(false)) {
            showFailure("invalid_request")
        } else {
            observeTaskBridgeDeath()
            if (!isFinishing) showMessage(text("正在恢复本次计划…", "Restoring this plan…"))
        }
    }

    private fun observeTaskBridgeDeath() {
        if (!sameTask) return
        val originalBridge = bridge ?: return
        val deathRecipient = IBinder.DeathRecipient {
            main.post {
                if (bridge === originalBridge) finishStaleTaskPage("bridge_died")
            }
        }
        try {
            originalBridge.linkToDeath(deathRecipient, 0)
            bridgeDeathRecipient = deathRecipient
        } catch (_: android.os.RemoteException) {
            finishStaleTaskPage("bridge_died")
        }
    }

    private fun retireStaleTaskPage(): Boolean {
        if (!sameTask) return false
        if (isFinishing || isDestroyed) return true
        if (bridge?.isBinderAlive == false) {
            finishStaleTaskPage("bridge_died")
            return true
        }
        if (!completed && (terminalReceiptReason != null ||
                (expiresElapsed > 0L && SystemClock.elapsedRealtime() >= expiresElapsed))) {
            retireOrReconcile(terminalReceiptReason ?: "lease_expired")
            return true
        }
        return false
    }

    private fun retireOrReconcile(reason: String) {
        terminalReceiptReason = reason
        if (requestedOwner <= 0L || !LocalPlanSessionPolicy.validRequestId(requestId) ||
            requestedAction !in setOf("CONFIRM", "SKIP", "EXIT")) {
            finishStaleTaskPage(reason)
        } else if (resumed && !receiptReadStarted) {
            reconcilePendingReceipt()
        }
    }

    private fun reconcilePendingReceipt() {
        receiptReadStarted = true
        val requestedBoot = boot
        val expectedSession = sessionId
        val expectedOwner = requestedOwner
        val expectedId = requestId
        val expectedAction = requestedAction
        // Ignore remaining normal replies from this Activity generation. The read-only
        // request is queued behind any earlier submit to the original target.
        generation++
        busy = true
        submitInFlight = false
        main.removeCallbacks(taskPageExpiry)
        main.removeCallbacks(refresh)
        panel?.setValidationInProgress(true)
        val extras = Bundle().apply {
            putLong(LocalPlanBridge.KEY_OWNER, expectedOwner)
            putString(LocalPlanBridge.KEY_REQUEST_ID, expectedId)
            putString(LocalPlanBridge.KEY_ACTION, expectedAction)
        }
        request(LocalPlanBridge.RECEIPT, extras) { reply ->
            if (bridge?.isBinderAlive == false) {
                finishStaleTaskPage("bridge_died")
                return@request
            }
            val matched = TaskLocalPlanLifetimePolicy.matchesReceipt(
                session = expectedSession, receivedSession = reply.getString(LocalPlanBridge.KEY_SESSION_ID),
                boot = requestedBoot, receivedBoot = reply.getString(LocalPlanBridge.KEY_BOOT),
                owner = expectedOwner, receivedOwner = reply.getLong(LocalPlanBridge.KEY_OWNER),
                requestId = expectedId, receivedRequestId = reply.getString(LocalPlanBridge.KEY_REQUEST_ID),
                action = expectedAction, receivedAction = reply.getString(LocalPlanBridge.KEY_ACTION),
            )
            val ok = reply.getBoolean(LocalPlanBridge.KEY_OK)
            val reason = reply.getString(LocalPlanBridge.KEY_REASON)
            val delivered = reply.getString(LocalPlanBridge.KEY_COMPLETED_ACTION)
            when {
                matched && ok && reason == LocalPlanBridge.RECEIPT_FOUND && delivered == expectedAction -> {
                    android.util.Log.i("AppTimeLimiter",
                        "LOCAL_PLAN_RECEIPT_RECONCILED task=$taskId outcome=delivered action=$expectedAction")
                    completeSelection(expectedAction)
                }
                matched && !ok && reason == LocalPlanBridge.RECEIPT_NOT_FOUND && delivered == null -> {
                    android.util.Log.i("AppTimeLimiter",
                        "LOCAL_PLAN_RECEIPT_RECONCILED task=$taskId outcome=absent")
                    finishStaleTaskPage(terminalReceiptReason ?: "receipt_not_found")
                }
                else -> showFailure("timeout", checkStale = false)
            }
        }
    }

    private fun finishStaleTaskPage(reason: String) {
        if (!sameTask || isFinishing || isDestroyed) return
        generation++
        completed = true
        closing = false
        submitInFlight = false
        main.removeCallbacks(taskPageExpiry)
        main.removeCallbacks(refresh)
        main.removeCallbacks(exitTimeout)
        android.util.Log.i("AppTimeLimiter", "LOCAL_PLAN_STALE_PAGE_FINISHED task=$taskId reason=$reason")
        // The task number may now refer to another target incarnation. Retire this presentation
        // without invoking either the exit capability or any plan selection.
        finish()
    }

    private fun scheduleTaskPageExpiry() {
        main.removeCallbacks(taskPageExpiry)
        if (sameTask && resumed && expiresElapsed > 0L) {
            main.postDelayed(taskPageExpiry, (expiresElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || !verifyTask()) return
        resumed = true
        receiptReadStarted = false
        if (retireStaleTaskPage()) return
        scheduleTaskPageExpiry()
        if ((!failed || (sameTask && retryableFailure)) && !closing && !completed) loadSession()
    }

    private fun loadSession() {
        if (!resumed || busy || closing || completed || bridge == null || retireStaleTaskPage()) return
        failed = false
        retryableFailure = false
        busy = true
        panel?.setValidationInProgress(true)
        generation++
        main.removeCallbacks(refresh)
        request(LocalPlanBridge.READ) { snapshot ->
            if (!accept(snapshot)) return@request
            if (finishCompleted(snapshot)) return@request
            if (requestedAction.isNotEmpty()) {
                // A previous Activity may have submitted before rotation. Never replace its ID
                // or acquire a new owner while its outcome is unknown.
                if (snapshot.getLong(LocalPlanBridge.KEY_OWNER) != requestedOwner) {
                    showFailure("owner_changed")
                } else sendPending()
            } else {
                request(LocalPlanBridge.CLAIM) { claimed ->
                    if (!accept(claimed) || finishCompleted(claimed)) return@request
                    owner = claimed.getLong(LocalPlanBridge.KEY_OWNER)
                    if (owner <= 0L) { showFailure("owner_changed"); return@request }
                    busy = false
                    showPanel(claimed)
                }
            }
        }
    }

    private fun accept(snapshot: Bundle): Boolean {
        return runCatching {
            val receivedBoot = snapshot.getString(LocalPlanBridge.KEY_BOOT)
            val created = snapshot.getLong(LocalPlanBridge.KEY_CREATED_ELAPSED, -1L)
            val expires = snapshot.getLong(LocalPlanBridge.KEY_EXPIRES_ELAPSED, -1L)
            val now = SystemClock.elapsedRealtime()
            val matchesLease = TaskLocalPlanLifetimePolicy.matchesLease(
                sessionMatches = snapshot.getString(LocalPlanBridge.KEY_SESSION_ID) == sessionId,
                incarnationMatches = !receivedBoot.isNullOrBlank() && (boot == null || boot == receivedBoot),
                originalTargetMatches = !sameTask ||
                    (!callingPackage.isNullOrBlank() && !snapshot.getBoolean("replan", true) &&
                        snapshot.getString("package") == callingPackage),
                created = created, expires = expires, now = now,
            )
            if (!snapshot.getBoolean(LocalPlanBridge.KEY_OK)) {
                val reason = snapshot.getString(LocalPlanBridge.KEY_REASON).orEmpty()
                if (sameTask && matchesLease && TaskLocalPlanLifetimePolicy.isTerminalSessionReason(reason)) {
                    retireOrReconcile(reason)
                } else showFailure(reason)
                return@runCatching false
            }
            if (!matchesLease || expires <= now) {
                if (sameTask && matchesLease) retireOrReconcile("lease_expired") else showFailure("session_changed")
                return@runCatching false
            }
            boot = receivedBoot
            expiresElapsed = expires
            scheduleTaskPageExpiry()
            english = snapshot.getBoolean("english", english)
            true
        }.getOrElse { showFailure("invalid_request"); false }
    }

    private fun finishCompleted(snapshot: Bundle, exactSubmission: Boolean = false): Boolean {
        val action = snapshot.getString(LocalPlanBridge.KEY_COMPLETED_ACTION)
        if (action.isNullOrEmpty()) return false
        if (action !in setOf("CONFIRM", "SKIP", "EXIT")) { showFailure("invalid_request"); return true }
        if (sameTask && (!exactSubmission || action != requestedAction)) {
            retireOrReconcile("receipt_required")
        } else {
            completeSelection(action)
        }
        return true
    }

    private fun completeSelection(action: String) {
        // The target Session already delivered the choice once. Closing only resumes its host.
        busy = false
        completed = true
        closing = false
        submitInFlight = false
        closeAfterSubmit = false
        main.removeCallbacks(refresh)
        main.removeCallbacks(closeFallback)
        if (sameTask && action == "EXIT") exitTask() else finish()
    }

    private fun exitTask() {
        if (retireStaleTaskPage()) return
        val binder = exitBridge
        closing = true
        main.postDelayed(exitTimeout, TargetTaskExitBridge.CONFIRMATION_TIMEOUT_MILLIS)
        if (binder != null && TargetTaskExitBridge.request(binder, main) { result ->
                if (isDestroyed || isFinishing || !closing) return@request
                main.removeCallbacks(exitTimeout)
                if (result == TargetTaskExitBridge.CLOSED) finish()
                else {
                    closing = false
                    handleExitFailure()
                }
            }) return
        main.removeCallbacks(exitTimeout)
        closing = false
        handleExitFailure()
    }

    private fun handleExitFailure() {
        if (sameTask && completed && terminalReceiptReason != null) {
            finishStaleTaskPage("completed_exit_unavailable")
        } else {
            showFailure("exit_failed")
        }
    }

    private fun showPanel(snapshot: Bundle) {
        runCatching {
            val view = LocalPlanPanelFactory.create(this, snapshot, sameTask, ::requestClose, ::submit)
            draft?.let(view::restoreDraft)
            view.restoreExtensionChoice(draftExtension)
            panel = view
            draft = view.draftMillis()
            setContentView(view)
            configure(LocalPlanPanelFactory.colors(this, snapshot))
            if (sameTask) view.post(::reportDecisionVisible)
            scheduleRefresh()
        }.onFailure { showFailure("unavailable") }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && sameTask) reportDecisionVisible()
    }

    private fun reportDecisionVisible() {
        if (decisionVisibilityLogged || !resumed || !hasWindowFocus() || panel?.isShown != true) return
        decisionVisibilityLogged = true
        val cycle = intent.getLongExtra(PreOpenDecisionActivity.EXTRA_DIAGNOSTIC_CYCLE, -1L)
        android.util.Log.i("AppTimeLimiter", "PRE_OPEN_GATE_SHOWN package=$callingPackage cycle=$cycle " +
            "presentation=local_task_activity;task=$taskId")
    }

    private fun submit(action: String, millis: Long) {
        if (!resumed || busy || failed || owner <= 0L ||
            (sameTask && (!hasWindowFocus() || !verifyTask() || retireStaleTaskPage()))) return
        draft = panel?.draftMillis() ?: draft
        draftExtension = panel?.extensionChoiceDraft() ?: draftExtension
        requestId = UUID.randomUUID().toString()
        requestedAction = action
        requestedExtension = draftExtension.takeUnless { action == "EXIT" }
        requestedMillis = millis
        requestedOwner = owner
        busy = true
        main.removeCallbacks(refresh)
        panel?.setActionState(true)
        sendPending()
    }

    private fun sendPending() {
        if (completed || closing || retireStaleTaskPage()) return
        submitInFlight = true
        val extras = Bundle().apply {
            putLong(LocalPlanBridge.KEY_OWNER, requestedOwner)
            putString(LocalPlanBridge.KEY_REQUEST_ID, requestId)
            putString(LocalPlanBridge.KEY_ACTION, requestedAction)
            putLong(LocalPlanBridge.KEY_MILLIS, requestedMillis)
            requestedExtension?.let { putBoolean(com.liuml.apptimelimiter.ipc.RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE, it) }
        }
        request(LocalPlanBridge.SUBMIT, extras) { result ->
            submitInFlight = false
            if (completed || closing) return@request
            if (sameTask && result.getString(LocalPlanBridge.KEY_REASON) in setOf("wait_pending", "target_not_paused")) {
                requestedAction = ""
                requestedOwner = 0L
                busy = false
                panel?.setActionState(false, text("请等待本次使用可以开始。", "Wait until this session can start."))
                scheduleRefresh()
                return@request
            }
            if (!accept(result)) {
                if (closeAfterSubmit) closePresentation()
                return@request
            }
            if (!finishCompleted(result, exactSubmission = true)) {
                showFailure("unavailable")
                if (closeAfterSubmit) closePresentation()
            }
        }
    }

    private fun request(method: String, extras: Bundle = Bundle(), result: (Bundle) -> Unit) {
        val binder = bridge ?: run { showFailure("dead_process"); return }
        val expected = generation
        extras.putString(LocalPlanBridge.KEY_SESSION_ID, sessionId)
        LocalPlanBridge.request(binder, method, extras, main) { response ->
            if (TaskLocalPlanLifetimePolicy.isCurrentCallback(expected, generation, binder === bridge, resumed) &&
                !closing && !completed &&
                !isFinishing && !isDestroyed) result(response)
        }
    }

    private fun refreshVisibleSession() {
        if (!resumed || failed || busy || panel == null) return
        request(LocalPlanBridge.READ) { snapshot ->
            if (!accept(snapshot) || finishCompleted(snapshot)) return@request
            if (snapshot.getLong(LocalPlanBridge.KEY_OWNER) != owner) showFailure("owner_changed")
            else scheduleRefresh()
        }
    }

    private fun scheduleRefresh() {
        main.removeCallbacks(refresh)
        if (resumed && !failed && !busy) main.postDelayed(refresh,
            (expiresElapsed - SystemClock.elapsedRealtime()).coerceIn(1L, 2_000L))
    }

    private fun saveDraftToSession() {
        if (completed) return
        draft = panel?.draftMillis() ?: draft
        draftExtension = panel?.extensionChoiceDraft() ?: draftExtension
        val binder = bridge ?: return
        if (owner <= 0L || requestedAction.isNotEmpty() || failed) return
        val extras = Bundle().apply {
            putString(LocalPlanBridge.KEY_SESSION_ID, sessionId)
            putLong(LocalPlanBridge.KEY_OWNER, owner)
            draft?.let { putLong(LocalPlanBridge.KEY_DRAFT_MILLIS, it) }
            draftExtension?.let { putBoolean(LocalPlanBridge.KEY_DRAFT_EXTENSION, it) }
        }
        LocalPlanBridge.request(binder, LocalPlanBridge.DRAFT, extras, main) { /* no UI ownership after Pause */ }
    }

    override fun onPause() {
        saveDraftToSession()
        resumed = false
        generation++
        busy = false
        submitInFlight = false
        main.removeCallbacks(refresh)
        main.removeCallbacks(taskPageExpiry)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        draft = panel?.draftMillis() ?: draft
        draftExtension = panel?.extensionChoiceDraft() ?: draftExtension
        outState.putString(EXTRA_SESSION_ID, sessionId)
        draft?.let { outState.putLong("savedDraft", it) }
        draftExtension?.let { outState.putBoolean("savedDraftExtension", it) }
        requestedExtension?.let { outState.putBoolean("savedRequestExtension", it) }
        outState.putString("savedRequest", requestId)
        outState.putString("savedAction", requestedAction)
        outState.putLong("savedMillis", requestedMillis)
        outState.putLong("savedOwner", requestedOwner)
        outState.putString("savedBoot", boot)
        if (sameTask && expiresElapsed > 0L) outState.putLong("savedLeaseExpiry", expiresElapsed)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        if (sameTask) {
            super.onNewIntent(intent)
            return
        }
        saveDraftToSession()
        super.onNewIntent(intent)
        setIntent(intent)
        generation++
        main.removeCallbacks(refresh)
        main.removeCallbacks(closeFallback)
        bridge = null
        boot = null
        owner = 0L
        busy = false
        failed = false
        retryableFailure = false
        completed = false
        closing = false
        submitInFlight = false
        closeAfterSubmit = false
        panel = null
        draft = null
        draftExtension = null
        requestedExtension = null
        requestId = ""
        requestedAction = ""
        requestedMillis = 0L
        requestedOwner = 0L
        readIntent(null)
        if (resumed && !failed) loadSession()
    }

    override fun onDestroy() {
        generation++
        bridgeDeathRecipient?.let { recipient ->
            // A previously delivered death can already have removed this registration.
            runCatching { bridge?.unlinkToDeath(recipient, 0) }
        }
        bridgeDeathRecipient = null
        main.removeCallbacksAndMessages(null)
        main.removeCallbacks(closeFallback)
        panel = null
        bridge = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() = handlePlanBack()

    private fun handlePlanBack() {
        if (sameTask && terminalReceiptReason != null && failed && !busy) {
            finishStaleTaskPage("abandoned_receipt_read")
            return
        }
        if (retireStaleTaskPage()) return
        if (resumed && !busy && !completed && !closing && !failed) panel?.handleBack()
    }

    private fun requestClose() {
        // Closing presentation is not an EXIT/CONFIRM selection or a quota authorization.
        if (completed || closing) return
        if (submitInFlight) {
            // Let an in-flight idempotent submission resolve before closing the presentation.
            closeAfterSubmit = true
            return
        }
        closePresentation()
    }

    private fun closePresentation() {
        if (sameTask) { if (!closing) exitTask(); return }
        if (completed || closing) return
        closing = true
        closeAfterSubmit = false
        busy = false
        main.removeCallbacks(refresh)
        val binder = bridge
        if (binder == null) {
            finishAfterClose()
            return
        }
        main.removeCallbacks(closeFallback)
        main.postDelayed(closeFallback, CLOSE_UI_TIMEOUT_MILLIS)
        val extras = Bundle().apply { putString(LocalPlanBridge.KEY_SESSION_ID, sessionId) }
        // This request deliberately bypasses the lifecycle-generation callback guard. A close
        // decision must reach the target while the page is still resumed, with a local timeout.
        LocalPlanBridge.request(binder, LocalPlanBridge.CLOSE, extras, main) {
            if (closing && !completed && !isFinishing && !isDestroyed) finishAfterClose()
        }
    }

    private fun finishAfterClose() {
        if (completed) return
        closing = false
        main.removeCallbacks(closeFallback)
        finish()
    }

    private fun showFailure(reason: String, checkStale: Boolean = true) {
        if (checkStale && retireStaleTaskPage()) return
        busy = false
        failed = true
        retryableFailure = TaskLocalPlanLifetimePolicy.canRetryRead(reason)
        main.removeCallbacks(refresh)
        draft = panel?.draftMillis() ?: draft
        draftExtension = panel?.extensionChoiceDraft() ?: draftExtension
        panel = null
        val message = when (reason) {
            "exit_failed" -> text("未能退出目标应用，请重试或手动关闭。", "Could not exit the target app. Retry or close it manually.")
            "expired" -> text("本次计划选择已超时，请关闭页面后重新选择。", "This plan selection expired. Close this page and choose again.")
            "dead_process" -> text("目标进程已结束，本次计划已失效。", "The target process ended. This plan is no longer available.")
            "timeout", "transport_failed", "busy" -> text("暂时无法确认选择结果。可重试读取结果或关闭页面。", "The result is unavailable. Retry reading it or close this page.")
            "delivery_failed" -> text("无法交付本次选择，请关闭页面。", "This choice could not be delivered. Close this page.")
            else -> text("本次计划会话已失效，请关闭页面。", "This plan session is no longer available. Close this page.")
        }
        showMessage(message, retry = retryableFailure)
    }

    private fun showMessage(message: String, retry: Boolean = false) {
        val colors = TargetUiPalette.resolve(this)
        if (sameTask) {
            val view = ControlPanelView(this, colors, english, fullPage = true)
            view.setAppIdentity(callingPackage)
            view.titleView.text = text("打开前决策", "Before opening")
            view.descriptionView.text = message
            if (retry) view.addAction(text("重新读取结果", "Read result again")) {
                failed = false
                receiptReadStarted = false
                loadSession()
            }
            if (terminalReceiptReason != null) {
                view.addAction(text("关闭页面", "Close page")) { finishStaleTaskPage("abandoned_receipt_read") }
            } else {
                view.addAction(text("退出应用", "Exit app")) { closePresentation() }
            }
            setContentView(view)
            configure(colors)
            return
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(colors.surface)
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(TextView(context).apply { text = message; textSize = 18f; setTextColor(colors.textPrimary) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            if (retry) addView(Button(context).apply {
                text = this@LocalPlanActivity.text("重新读取结果", "Read result again")
                setOnClickListener { failed = false; loadSession() }
            })
            addView(Button(context).apply {
                text = this@LocalPlanActivity.text("关闭页面", "Close page")
                setOnClickListener { closePresentation() }
            })
        })
        configure(colors)
    }

    private fun text(zh: String, en: String) = if (english) en else zh

    companion object {
        const val EXTRA_BRIDGE = "local_plan_bridge"
        const val EXTRA_SESSION_ID = "local_plan_session_id"
        private const val CLOSE_UI_TIMEOUT_MILLIS = 1_500L

        @JvmStatic
        fun createIntent(context: Context, binder: IBinder, sessionId: String): Intent =
            Intent().setClassName(BuildConfig.APPLICATION_ID, LocalPlanActivity::class.java.name)
                .putExtra(EXTRA_BRIDGE, Bundle().apply { putBinder(EXTRA_BRIDGE, binder) })
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
}
