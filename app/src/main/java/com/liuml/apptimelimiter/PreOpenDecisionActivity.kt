package com.liuml.apptimelimiter

import com.liuml.apptimelimiter.localization.UiLanguage
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.liuml.apptimelimiter.core.ControlGateResultPolicy
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.ipc.PreOpenGateClient
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import com.liuml.apptimelimiter.ui.PreOpenPanelFactory
import com.liuml.apptimelimiter.ui.ControlPanelView
import com.liuml.apptimelimiter.ui.PlanPageWindow
import com.liuml.apptimelimiter.ipc.LocalPlanBridge
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import com.liuml.apptimelimiter.ui.TargetUiPalette
import com.liuml.apptimelimiter.ui.TargetUiColors
import java.util.UUID
import java.util.concurrent.Executors
import com.liuml.apptimelimiter.security.ControlActivityGuard

/** Independent host of the same snapshot/view/actions used by the embedded target surface. */
open class PreOpenDecisionActivity : Activity() {
    private val sameTask get() = this is TaskPreOpenDecisionActivity
    private var taskGate: android.os.IBinder? = null
    private var taskGateReady = false
    private var taskReadsReceiptOnResume = false
    private var reloadReadyTask = false
    private var loadingGate = false
    private var validating = false
    private var recheckOnResume = false
    private var submissionLease: Bundle? = null
    private val draftTargetTask: Int
        get() = if (sameTask) taskId else intent.getBundleExtra(EXTRA_BRIDGE)
            ?.getInt(TargetTaskExitBridge.TASK_ID, -1) ?: -1
    private val poll = Runnable { pollTaskGate("READ") }
    private val verifyWindow = Runnable { verifyTask() }
    private fun verifyTask(first: Boolean = false): Boolean =
        !sameTask || TaskControlLaunch.matches(this, first).also { if (!it) finish() }

    override fun onMultiWindowModeChanged(inMultiWindow: Boolean, config: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(inMultiWindow, config)
        main.removeCallbacks(verifyWindow)
        main.post(verifyWindow)
    }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var token = ""
    private var target = ""
    private var generation = 0L
    private var owner = 0L
    private var protocol = 1
    private var busy = false
    private var finishedAction = false
    private var ticketCancelled = false
    private var exitBridge: android.os.IBinder? = null
    private var panel: SessionPlanPanel? = null
    private var activeTicket: Bundle? = null
    private var draft: Long? = null
    private var draftExtension: Boolean? = null
    private var requestedExtension: Boolean? = null
    private var requestId = ""
    private var requestedAction = ""
    private var requestedMillis = 0L
    private var requestedOwner = 0L
    private var english = false
    private var exitAttempt: ExitAttempt? = null
    private var resumed = false
    private var decisionVisibilityLogged = false
    private var missingUsageRows = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ControlActivityGuard.admit(this, savedInstanceState != null, requireResultCaller = sameTask) ||
            (sameTask && !ControlActivityGuard.admitTaskCaller(this, intent.getStringExtra("package"))) ||
            !verifyTask(savedInstanceState == null)) {
            finish()
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { handlePlanBack() }
        }
        token = intent.getStringExtra(EXTRA_TOKEN).orEmpty()
        exitBridge = intent.getBundleExtra(EXTRA_BRIDGE)?.getBinder(TargetTaskExitBridge.EXTRA)
        if (sameTask) {
            target = callingPackage.orEmpty()
            taskGate = intent.getBundleExtra(EXTRA_TASK_GATE)?.getBinder(EXTRA_TASK_GATE)
            if (taskGate == null || exitBridge == null) { finish(); return }
        }
        val saved = savedInstanceState?.takeIf { it.getString("state_token") == token }
        ticketCancelled = saved?.getBoolean("ticket_cancelled") == true
        taskReadsReceiptOnResume = sameTask && saved?.getBoolean(PreOpenGateClient.KEY_READ_RECEIPT_ON_RESUME) == true
        taskGateReady = taskReadsReceiptOnResume
        reloadReadyTask = taskGateReady
        draftExtension = saved?.takeIf { it.containsKey("draft_extension") }?.getBoolean("draft_extension")
        requestedExtension = saved?.takeIf { it.containsKey("requested_extension") }?.getBoolean("requested_extension")
        draft = (saved?.getLong("draft", -1) ?: intent.getLongExtra("pre_open_plan_draft", -1)).takeIf { it > 0 }
        requestId = saved?.getString("request_id").orEmpty()
        requestedAction = saved?.getString("requested_action").orEmpty()
        requestedMillis = saved?.getLong("requested_millis") ?: 0L
        requestedOwner = saved?.getLong("requested_owner") ?: 0L
        submissionLease = saved?.getBundle("submission_lease")
        exitAttempt = (lastNonConfigurationInstance as? ExitAttempt)?.takeIf { it.matches(token, exitBridge) }
        english = UiLanguage.isEnglish(this)
        if (token.length !in 32..64) { finish(); return }
        if (ticketCancelled) showFailure(if (english) "Close the target app manually." else "请手动关闭目标应用。")
        else {
            showLoading()
            if (!sameTask) loadTicket()
        }
    }

    private fun showLoading() {
        val colors = TargetUiPalette.resolve(this, AppThemeMode.SYSTEM, AppThemeColor.GREEN)
        val view = ControlPanelView(this, colors, english, fullPage = true)
        view.setAppIdentity(target.takeIf { it.isNotBlank() })
        view.titleView.text = if (english) "Before opening" else "打开前决策"
        view.descriptionView.text = if (english) "Connecting to Time Stop…" else "正在连接时停…"
        if (exitBridge != null) view.addAction(if (english) "Exit app" else "退出应用", onClick = ::exitTarget)
        setContentView(view)
        PlanPageWindow.configure(window, colors)
    }

    private fun taskRequest(method: String, receipt: Bundle? = null, callback: (Bundle) -> Unit) {
        val binder = taskGate ?: return
        val expected = generation
        LocalPlanBridge.request(binder, method, Bundle().apply {
            putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, token)
            if (receipt != null) putBundle("receipt", receipt)
        }, main) { response ->
            if (expected == generation && !isDestroyed && !isFinishing) callback(response)
        }
    }

    private fun pollTaskGate(method: String) {
        if (!resumed || busy || loadingGate || finishedAction || exitAttempt != null || !verifyTask()) return
        loadingGate = true
        taskRequest(method) { result ->
            loadingGate = false
            if (!resumed || busy || finishedAction || ticketCancelled || exitAttempt != null) return@taskRequest
            val code = result.getString("state")
            when (code) {
                "WAIT" -> main.postDelayed(poll, 250L)
                "READY" -> {
                    taskGateReady = true
                    taskReadsReceiptOnResume = result.getBoolean(PreOpenGateClient.KEY_READ_RECEIPT_ON_RESUME)
                    loadTicket()
                }
                else -> showFailure(PreOpenPanelFactory.exitOnlyFeedback(code, english),
                    retry = code == null || code == "UNAVAILABLE")
            }
        }
    }

    private fun finishWithReceipt(receipt: Bundle) {
        if (!sameTask) {
            finishedAction = true
            finish()
            return
        }
        // The target may be frozen under this Activity. It can read the committed ticket after Android resumes it.
        if (taskReadsReceiptOnResume && receipt.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION) >= 2 &&
            receipt.getBoolean(RuleContract.KEY_OK) && receipt.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) == token &&
            receipt.getString("package") == target && ControlGateResultPolicy.isAdmission(
                receipt.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION),
                receipt.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, -1L))) {
            if (!verifyTask()) return
            finishedAction = true
            finish()
            return
        }
        busy = true
        taskRequest("RECEIPT", receipt) { result ->
            busy = false
            if (result.getBoolean(LocalPlanBridge.KEY_OK)) {
                finishedAction = true
                finish()
            } else showFailure(PreOpenPanelFactory.exitOnlyFeedback("UNAVAILABLE", english), retry = true)
        }
    }

    private fun loadTicket(revalidating: Boolean = false) {
        if (busy || validating || (sameTask && !taskGateReady)) return
        validating = true
        panel?.setValidationInProgress(true)
        val expected = ++generation
        val recoverSubmission = requestId.isNotBlank() && requestedAction in setOf("CONFIRM", "USE_REMAINDER", "SKIP")
        val oldLease = submissionLease
        val oldRequest = requestId
        val oldPackage = oldLease?.getString("package").orEmpty()
        val oldOwner = owner
        io.execute {
            if (!AuthorityStartup.awaitReady(applicationContext)) {
                main.post {
                    if (expected != generation || isDestroyed || isFinishing) return@post
                    validating = false
                    showFailure(
                        if (english) {
                            "Time Stop could not verify this session."
                        } else {
                            "时停暂时无法校验本次使用。"
                        },
                        retry = true,
                    )
                }
                return@execute
            }
            val settings = runCatching { RuleRepository(this).getGlobalSettings() }.getOrNull()
            val queried = if (recoverSubmission && oldLease != null && oldPackage.isNotBlank() &&
                (!sameTask || oldPackage == target)
            ) PreOpenGateClient(applicationContext, oldPackage).query(token, oldRequest, oldLease) else null
            val read = call(RuleContract.METHOD_GET_PRE_OPEN_GATE) ?: run {
                android.os.SystemClock.sleep(350L)
                call(RuleContract.METHOD_GET_PRE_OPEN_GATE)
            }
            val pkg = read?.getString("package").orEmpty()
            val v = read?.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 1) ?: 1
            val packageMatches = !sameTask || pkg == target
            val alreadyComplete = !read?.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).isNullOrEmpty()
            val ticket = if (v >= 2 && packageMatches && pkg.isNotBlank() && !alreadyComplete &&
                !recoverSubmission && !revalidating && read?.getBoolean(RuleContract.KEY_OK) == true
            ) PreOpenGateClient(applicationContext, pkg).claim(token, read) else read
            main.post {
                if (expected != generation || isDestroyed || isFinishing) return@post
                validating = false
                if (revalidating) traceRecovery("resume", ticket?.getString(RuleContract.KEY_GATE_RESULT_CODE))
                if (queried?.getBoolean(RuleContract.KEY_OK) == true &&
                    ControlGateResultPolicy.isAdmission(queried.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION),
                        queried.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, -1L))
                ) {
                    target = oldPackage
                    finishWithReceipt(queried)
                    return@post
                }
                if (ticket?.getBoolean(RuleContract.KEY_OK) != true || pkg.isBlank() || !packageMatches) {
                    val code = ticket?.getString(RuleContract.KEY_GATE_RESULT_CODE)
                    if (refreshInvalidTicket(code)) return@post
                    showFailure(PreOpenPanelFactory.exitOnlyFeedback(code, english),
                        retry = sameTask && (code == null || code == "UNAVAILABLE"))
                    return@post
                }
                target = pkg
                if (alreadyComplete) {
                    if (ControlGateResultPolicy.isAdmission(ticket.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION),
                            ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, -1L)
                        )) finishWithReceipt(ticket)
                    else showFailure(PreOpenPanelFactory.exitOnlyFeedback("STATE_CHANGED", english))
                    return@post
                }
                protocol = v
                owner = ticket.getLong(RuleContract.KEY_GATE_OWNER_GENERATION)
                if (settings != null) english = UiLanguage.isEnglish(settings.languageMode, this)
                if (v >= 2 && ((revalidating && owner != oldOwner) ||
                        (recoverSubmission && (requestedOwner <= 0L || owner != requestedOwner)))
                ) {
                    showFailure(PreOpenPanelFactory.exitOnlyFeedback("STATE_CHANGED", english))
                    return@post
                }
                if (recoverSubmission && (v < 2 || queried == null ||
                        queried.getString(RuleContract.KEY_GATE_REQUEST_ID) != oldRequest ||
                        queried.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) != token)
                ) {
                    showFailure(PreOpenPanelFactory.exitOnlyFeedback("UNAVAILABLE", english), retry = true)
                    return@post
                }
                if (recoverSubmission) clearPendingSubmission()
                renderTicket(ticket, TargetUiPalette.resolve(this,
                    settings?.themeMode ?: AppThemeMode.SYSTEM, settings?.themeColor ?: AppThemeColor.GREEN))
            }
        }
    }

    private fun traceRecovery(stage: String, code: String?) {
        // Only log stable result names returned by the authority, never request or lease data.
        val reason = code?.let { runCatching { com.liuml.apptimelimiter.core.ControlActionResult.valueOf(it).name }.getOrNull() }
        android.util.Log.i("AppTimeLimiter", "PRE_OPEN_GATE_RECOVERY stage=$stage result=${reason ?: "UNAVAILABLE"}")
    }

    private fun clearPendingSubmission() {
        requestId = ""
        requestedOwner = 0L
        submissionLease = null
    }

    private fun refreshInvalidTicket(code: String?): Boolean {
        if (code !in setOf("EXPIRED", "STATE_CHANGED") || !verifyTask() ||
            target.isBlank() || (sameTask && !taskReadsReceiptOnResume)
        ) return false
        val duration = panel?.draftMillis() ?: draft
        val extension = panel?.extensionChoiceDraft() ?: draftExtension
        if (draftTargetTask >= 0 && (duration != null || extension != null)) {
            refreshedDraft = RefreshDraft(target, draftTargetTask, android.os.SystemClock.elapsedRealtime() + 30_000L,
                duration, extension)
        }
        traceRecovery("refresh_requested", code)
        finishedAction = true
        finish()
        return true
    }

    private fun renderTicket(ticket: Bundle, colors: TargetUiColors) {
        draft = panel?.draftMillis() ?: draft
        draftExtension = panel?.extensionChoiceDraft() ?: draftExtension
        if (draftTargetTask >= 0) {
            val carried = refreshedDraft
            if (carried != null && (carried.expiresAt <= android.os.SystemClock.elapsedRealtime() ||
                    (carried.target == target && carried.task == draftTargetTask))
            ) {
                refreshedDraft = null
                if (carried.expiresAt > android.os.SystemClock.elapsedRealtime()) {
                    draft = draft ?: carried.duration
                    draftExtension = draftExtension ?: carried.extension
                }
            }
        }
        activeTicket = ticket
        android.util.Log.i("AppTimeLimiter", "PRE_OPEN_WAIT_SOURCE source=provider;waitedMs=" +
            (ticket.getLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS) * 1_000L))
        val view = PreOpenPanelFactory.create(this, ticket, colors, english, ::complete, ::exitTarget, ::retryUsage, fullPage = true)
        view.restoreDraft(draft)
        view.restoreExtensionChoice(draftExtension)
        panel = view
        missingUsageRows = com.liuml.apptimelimiter.ipc.PreOpenGateSnapshot.fromBundle(ticket).usageTexts.count { it.missing }
        setContentView(view)
        PlanPageWindow.configure(window, colors)
        view.post { reportDecisionVisible() }
    }

    private fun retryUsage() {
        val previous = activeTicket ?: return
        val view = panel ?: return
        if (busy || finishedAction || ticketCancelled || !PreOpenPanelFactory.isUsagePending(previous)) return
        busy = true
        val expected = generation
        io.execute {
            val fresh = call(RuleContract.METHOD_GET_PRE_OPEN_GATE)
            main.post {
                if (generation != expected || isDestroyed || isFinishing) return@post
                busy = false
                val code = fresh?.getString(RuleContract.KEY_GATE_RESULT_CODE)
                if (fresh?.getBoolean(RuleContract.KEY_OK) == true) {
                    if (!PreOpenPanelFactory.isSameOpening(previous, fresh)) {
                        showFailure(PreOpenPanelFactory.exitOnlyFeedback("STATE_CHANGED", english))
                    } else if (!fresh.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION).isNullOrEmpty()) {
                        finishWithReceipt(fresh)
                    } else {
                        renderTicket(fresh, view.colors)
                    }
                } else if (code in setOf("EXPIRED", "STATE_CHANGED", "QUOTA_EXHAUSTED")) {
                    showFailure(PreOpenPanelFactory.exitOnlyFeedback(code, english))
                } else {
                    view.setActionState(false, PreOpenPanelFactory.feedback(code, english))
                }
            }
        }
    }

    private fun complete(action: String, millis: Long) {
        if (!resumed || validating || !hasWindowFocus() || !verifyTask()) return
        submitPlan(action, millis)
    }

    private fun submitPlan(action: String, millis: Long) {
        if (busy || finishedAction || ticketCancelled || !verifyTask()) return
        val lease = activeTicket ?: return
        busy = true
        draft = panel?.draftMillis() ?: draft
        draftExtension = panel?.extensionChoiceDraft() ?: draftExtension
        val proposedExtension = panel?.extensionChoiceDraft()
        if (requestId.isEmpty() || requestedAction != action || requestedMillis != millis ||
            requestedExtension != proposedExtension
        ) {
            requestedExtension = proposedExtension
            requestId = UUID.randomUUID().toString()
            requestedAction = action
            requestedMillis = millis
            requestedOwner = owner
        }
        submissionLease = Bundle(lease)
        val id = requestId
        val submitOwner = requestedOwner
        val submittedExtension = requestedExtension
        val expected = generation
        panel?.setActionState(true)
        io.execute {
            val client = PreOpenGateClient(applicationContext, target)
            val result = if (protocol >= 2) {
                val submitted = client.submit(token, submitOwner, id, action, millis, lease, submittedExtension)
                if (submitted?.getBoolean(RuleContract.KEY_OK) == true) submitted
                else client.query(token, id, lease)?.takeIf { it.getBoolean(RuleContract.KEY_OK) } ?: submitted
            } else call(RuleContract.METHOD_COMPLETE_PRE_OPEN_GATE, Bundle().apply {
                putString(RuleContract.KEY_PRE_OPEN_GATE_ACTION, action)
                putLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, millis)
            })
            main.post {
                if (generation != expected || isDestroyed || isFinishing) return@post
                busy = false
                if (result?.getBoolean(RuleContract.KEY_OK) == true) {
                    finishWithReceipt(result)
                } else {
                    val code = result?.getString(RuleContract.KEY_GATE_RESULT_CODE)
                    if (code != null && (code != "UNAVAILABLE" || PreOpenPanelFactory.isUsagePending(result))) {
                        clearPendingSubmission()
                    }
                    if (code in setOf("EXPIRED", "STATE_CHANGED")) {
                        // Re-read to distinguish an invalidated lease from a rejected choice on a live lease.
                        traceRecovery("submit_recheck", code)
                        panel?.setActionState(false)
                        loadTicket(revalidating = true)
                    } else if (result == null || (code == "UNAVAILABLE" && !PreOpenPanelFactory.isUsagePending(result)) ||
                        result.getString("reason") in setOf("authority_not_ready", "migration_not_ready")
                    ) {
                        showFailure(if (english) "Time Stop could not verify this session." else "时停暂时无法校验本次使用。", retry = true)
                    } else if (code == "QUOTA_EXHAUSTED") {
                        showFailure(PreOpenPanelFactory.exitOnlyFeedback(code, english))
                    } else {
                        val view = panel
                        if (PreOpenPanelFactory.isUsagePending(result) && view != null &&
                            code !in setOf("QUOTA_EXHAUSTED", "EXPIRED", "STATE_CHANGED")) {
                            activeTicket?.let { renderTicket(PreOpenPanelFactory.awaitingUsage(it), view.colors) }
                        }
                        panel?.setActionState(false, if (code == "UNAVAILABLE" &&
                            PreOpenPanelFactory.isUsagePending(activeTicket)) null
                        else PreOpenPanelFactory.feedback(code, english))
                    }
                }
            }
        }
    }

    private fun exitTarget() {
        if (busy || finishedAction) return
        if (validating) {
            validating = false
            generation++
            busy = true
            startTaskExit()
            return
        }
        busy = true
        panel?.setActionState(true)
        val expected = generation
        if (requestedAction != "CANCEL" || requestId.isBlank()) {
            requestId = UUID.randomUUID().toString()
            requestedAction = "CANCEL"
            requestedMillis = 0L
        }
        val cancelId = requestId
        main.removeCallbacks(poll)
        if (sameTask && activeTicket == null && !taskGateReady) {
            // Exiting the connection screen must work even if the authority cannot answer.
            startTaskExit()
            return
        }
        io.execute {
            val cancelled = if (ticketCancelled) true else {
                val result = if (protocol >= 2 && target.isNotBlank())
                    PreOpenGateClient(applicationContext, target).submit(token, owner, cancelId, "CANCEL", 0L)
                else call(RuleContract.METHOD_CANCEL_PRE_OPEN_GATE)
                result?.getBoolean(RuleContract.KEY_OK) == true
            }
            main.post {
                if (expected != generation || isDestroyed || isFinishing) return@post
                ticketCancelled = cancelled
                // Cancelling an unconfirmed ticket is best effort. The bound task can still
                // be closed when authority is offline, without admitting or counting a launch.
                startTaskExit()
            }
        }
    }

    private fun startTaskExit() {
        val binder = exitBridge
        if (binder == null) {
            busy = false
            showFailure(if (english) "Unable to identify the target window. Close it manually." else "无法确认目标窗口，请手动关闭目标应用。")
            return
        }
        val attempt = ExitAttempt(token, binder)
        exitAttempt = attempt
        observeExit()
        attempt.start()
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || !verifyTask()) return
        resumed = true
        if (exitAttempt != null) { busy = true; observeExit() }
        else if (recheckOnResume && !busy && !finishedAction && !ticketCancelled) {
            recheckOnResume = false
            loadTicket(revalidating = true)
        }
        else if (sameTask && !ticketCancelled) {
            if (!taskGateReady) pollTaskGate("READ")
            else if (reloadReadyTask) {
                reloadReadyTask = false
                loadTicket()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) reportDecisionVisible()
    }

    private fun reportDecisionVisible() {
        val cycle = intent.getLongExtra(EXTRA_DIAGNOSTIC_CYCLE, -1L)
        if (decisionVisibilityLogged || !resumed || !hasWindowFocus() || panel?.isShown != true) return
        decisionVisibilityLogged = true
        android.util.Log.i("AppTimeLimiter", "PRE_OPEN_GATE_SHOWN package=$target cycle=$cycle " +
            "presentation=fullscreen_activity;task=$taskId;sameTask=$sameTask;usageRowsMissing=$missingUsageRows")
    }

    override fun onPause() {
        resumed = false
        recheckOnResume = activeTicket != null
        main.removeCallbacks(poll)
        exitAttempt?.observe(null)
        super.onPause()
    }

    override fun onRetainNonConfigurationInstance(): Any? = exitAttempt

    private fun observeExit() {
        val attempt = exitAttempt ?: return
        attempt.observe { code ->
            if (!resumed || exitAttempt !== attempt || isDestroyed || isFinishing) return@observe
            exitAttempt = null
            attempt.dispose()
            busy = false
            if (code == TargetTaskExitBridge.CLOSED) { finishedAction = true; finish() }
            else showFailure(if (english) "Close the target app manually." else "请手动关闭目标应用。")
        }
    }

    private class ExitAttempt(private val token: String, private val binder: android.os.IBinder) {
        private val handler = Handler(Looper.getMainLooper())
        private var observer: ((Int) -> Unit)? = null
        private var outcome: Int? = null
        private val timeout = Runnable { complete(TargetTaskExitBridge.FAILED) }
        fun matches(value: String, transport: android.os.IBinder?) = token == value && binder == transport
        fun observe(listener: ((Int) -> Unit)?) { observer = listener; outcome?.let { listener?.invoke(it) } }
        fun start() {
            handler.postDelayed(timeout, TargetTaskExitBridge.CONFIRMATION_TIMEOUT_MILLIS)
            if (!TargetTaskExitBridge.request(binder, handler, ::complete)) complete(TargetTaskExitBridge.FAILED)
        }
        private fun complete(result: Int) {
            if (outcome != null) return
            outcome = result
            handler.removeCallbacks(timeout)
            observer?.invoke(result)
        }
        fun dispose() { observer = null; handler.removeCallbacksAndMessages(null) }
    }

    private fun call(method: String, extra: Bundle = Bundle()): Bundle? = runCatching {
        extra.putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, token)
        contentResolver.call(RuleContract.CONTENT_URI, method, null, extra)
    }.getOrNull()

    private fun showFailure(message: String, retry: Boolean = false) {
        draft = panel?.draftMillis() ?: draft
        draftExtension = panel?.extensionChoiceDraft() ?: draftExtension
        panel = null
        activeTicket = null
        val colors = TargetUiPalette.resolve(this, AppThemeMode.SYSTEM, AppThemeColor.GREEN)
        val view = ControlPanelView(this, colors, english, fullPage = true)
        view.setAppIdentity(target.takeIf { it.isNotBlank() })
        view.titleView.text = if (english) "Usage paused" else "使用已暂停"
        view.descriptionView.text = message
        if (retry && !ticketCancelled) view.addAction(if (english) "Retry" else "重试") {
            if (!busy && resumed) {
                showLoading()
                if (!sameTask || taskGateReady) loadTicket() else pollTaskGate("RETRY")
            }
        }
        if (exitBridge != null) {
            view.addAction(if (english) "Exit app" else "退出应用", onClick = ::exitTarget)
        } else {
            view.addAction(if (english) "Close" else "关闭") { finish() }
        }
        setContentView(view)
        PlanPageWindow.configure(window, colors)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() = handlePlanBack()

    private fun handlePlanBack() {
        if (resumed && !busy && !finishedAction && !ticketCancelled) panel?.handleBack()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("state_token", token)
        outState.putBoolean("ticket_cancelled", ticketCancelled)
        outState.putBoolean(PreOpenGateClient.KEY_READ_RECEIPT_ON_RESUME, taskReadsReceiptOnResume)
        outState.putLong("draft", panel?.draftMillis() ?: draft ?: -1L)
        (panel?.extensionChoiceDraft() ?: draftExtension)?.let { outState.putBoolean("draft_extension", it) }
        requestedExtension?.let { outState.putBoolean("requested_extension", it) }
        outState.putString("request_id", requestId)
        outState.putString("requested_action", requestedAction)
        outState.putLong("requested_millis", requestedMillis)
        outState.putLong("requested_owner", requestedOwner)
        submissionLease?.let { outState.putBundle("submission_lease", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        if (sameTask) {
            super.onNewIntent(intent)
            return
        }
        super.onNewIntent(intent)
        if (intent.getStringExtra(EXTRA_TOKEN) == token) {
            intent.getBundleExtra(EXTRA_BRIDGE)?.getBinder(TargetTaskExitBridge.EXTRA)?.let { exitBridge = it }
            setIntent(intent)
            if (!busy && !finishedAction && !ticketCancelled) loadTicket()
            return
        }
        generation++
        exitAttempt?.dispose()
        exitAttempt = null
        setIntent(intent)
        recreate()
    }

    override fun onDestroy() {
        resumed = false
        exitAttempt?.observe(null)
        if (!isChangingConfigurations) exitAttempt?.dispose()
        generation++
        io.shutdown()
        main.removeCallbacksAndMessages(null)
        panel = null
        super.onDestroy()
    }

    private data class RefreshDraft(val target: String, val task: Int, val expiresAt: Long,
        val duration: Long?, val extension: Boolean?)

    companion object {
        private var refreshedDraft: RefreshDraft? = null
        const val EXTRA_TOKEN = "pre_open_gate_token"
        const val EXTRA_TASK_GATE = "pre_open_task_gate"
        const val EXTRA_BRIDGE = "pre_open_gate_exit_bridge"
        const val EXTRA_DIAGNOSTIC_CYCLE = "pre_open_gate_diagnostic_cycle"
        fun createIntent(context: Context, token: String, bridge: Bundle? = null): Intent =
            Intent().setClassName("com.liuml.apptimelimiter", PreOpenDecisionActivity::class.java.name).apply {
                putExtra(EXTRA_TOKEN, token)
                if (bridge != null) putExtra(EXTRA_BRIDGE, bridge)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
