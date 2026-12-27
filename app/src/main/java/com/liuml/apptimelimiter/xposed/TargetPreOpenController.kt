package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.PreOpenDecisionActivity
import com.liuml.apptimelimiter.TaskControlLaunch
import com.liuml.apptimelimiter.TaskPreOpenDecisionActivity
import com.liuml.apptimelimiter.core.ControlGateResultPolicy
import com.liuml.apptimelimiter.core.ControlSessionIdentity
import com.liuml.apptimelimiter.core.PreOpenProviderWait
import com.liuml.apptimelimiter.ipc.LocalPlanBridge
import com.liuml.apptimelimiter.ipc.PreOpenGateClient
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors

/** Target owns the opening and issues its ticket. The opaque page owns the presentation. */
internal class TargetPreOpenController(
    initialActivity: Activity,
    private val identity: ControlSessionIdentity,
    private val maxPlanMillis: Long?,
    private val legacyWaitSeconds: Long,
    private val onComplete: (Activity, Bundle) -> Unit,
    private val onExit: (Activity) -> Unit,
    private val onRefresh: (Activity, String) -> Unit,
    private val providerKnownUnavailable: Boolean,
    private val recoverInBackground: (Activity, (Boolean) -> Unit) -> Unit,
    private val trace: (String) -> Unit,
    private val diagnosticCycle: Long?,
    private val extensionRound: String? = null,
) {
    var active = true
        private set
    private val taskId = initialActivity.taskId
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { task -> Thread(task, "TimeStopGate").apply { isDaemon = true } }
    private val client = PreOpenGateClient(initialActivity.applicationContext, identity.packageName, trace)
    private val token = UUID.randomUUID().toString()
    private val openingDay = LocalDate.now()
    private var activity = WeakReference(initialActivity)
    private var paused = false
    private var launchElapsed = 0L
    private var issued = false
    private var legacy = false
    private var attempted = false
    private var failure: String? = null
    private var busy = false
    private var receipt: Bundle? = null
    private var receiptRead: Runnable? = null
    private var receiptReadHost = WeakReference<Activity>(null)
    private var deadline = 0L
    private var retryCount = 0
    private var bridgeRequested = false
    private var bridgeReady = false
    private var earlyBoot = false
    private val retry = Runnable { retryCount++; issue() }
    private val watchdog = Runnable { startBridge() }
    private val uid = ModuleUid.resolve(initialActivity)
    private val page = LocalPlanBridge.endpoint(uid, ::pageRequest)

    fun matches(ruleVersion: Long, groupId: String, groupVersion: Long, modeGeneration: Long): Boolean =
        identity.ruleVersion == ruleVersion && identity.groupId == groupId &&
            identity.groupVersion == groupVersion && identity.modeGeneration == modeGeneration

    fun start() {
        val current = activity.get() ?: return
        runCatching {
            check(uid > 0)
            val bridge = TargetTaskExitBridge(current, uid, onConfirmedClosed = ::cancel) { active }
            val intent = PreOpenDecisionActivity.createIntent(current, token, Bundle().apply {
                putBinder(TargetTaskExitBridge.EXTRA, bridge)
            }).putExtra("package", identity.packageName)
                .putExtra(PreOpenDecisionActivity.EXTRA_TASK_GATE, Bundle().apply {
                    putBinder(PreOpenDecisionActivity.EXTRA_TASK_GATE, page)
                })
            diagnosticCycle?.let { intent.putExtra(PreOpenDecisionActivity.EXTRA_DIAGNOSTIC_CYCLE, it) }
            launchElapsed = SystemClock.elapsedRealtime()
            TaskControlLaunch.start(current, intent, TaskPreOpenDecisionActivity::class.java)
            trace("provider_wait_requested;presentation=task_activity")
        }.onFailure {
            trace("external_failed;cause=${it.javaClass.simpleName}")
            cancel()
            onExit(current)
        }
    }

    fun pause(current: Activity) {
        if (receiptReadHost.get() === current) stopReceiptRead()
        if (!active || activity.get() !== current) return
        paused = true
        trace("target_paused;task=$taskId")
        beginWait()
    }

    fun ownsTask(current: Activity): Boolean = current.taskId == taskId

    fun resume(current: Activity) {
        if (!active) return
        if (current.taskId == taskId && activity.get() === current && !paused) return
        val openingMatches = current.taskId == taskId && paused
        val bridged = receipt.takeIf { openingDay == LocalDate.now() }
        when (ControlGateResultPolicy.resumeSource(openingMatches, bridged != null, issued && !legacy)) {
            ControlGateResultPolicy.ResumeSource.BRIDGED -> completeResume(current, checkNotNull(bridged), "bridge")
            ControlGateResultPolicy.ResumeSource.PROVIDER -> readReceiptOnResume(current)
            ControlGateResultPolicy.ResumeSource.REJECT ->
                rejectResume(current, if (openingMatches) "receipt_missing" else "opening_changed")
        }
    }

    private fun readReceiptOnResume(current: Activity) {
        if (receiptReadHost.get() === current && receiptRead != null) return
        stopReceiptRead()
        val host = WeakReference(current)
        val timeout = Runnable {
            val resumed = host.get()
            if (resumed == null) cancel() else rejectResume(resumed, "timeout")
        }
        receiptRead = timeout
        receiptReadHost = host
        main.postDelayed(timeout, LocalPlanBridge.REQUEST_TIMEOUT_MILLIS)
        io.execute {
            val result = client.read(token)
            main.post {
                if (!active || receiptRead !== timeout) return@post
                stopReceiptRead()
                val resumed = host.get()
                when {
                    resumed == null || resumed.isFinishing || resumed.isDestroyed -> cancel()
                    openingDay == LocalDate.now() && result != null && accepts(result) ->
                        completeResume(resumed, result, "provider")
                    result?.getString(RuleContract.KEY_GATE_RESULT_CODE) in setOf("EXPIRED", "STATE_CHANGED") -> {
                        val code = checkNotNull(result).getString(RuleContract.KEY_GATE_RESULT_CODE).orEmpty()
                        cancel()
                        onRefresh(resumed, code)
                    }
                    else -> rejectResume(resumed, "receipt_unverified")
                }
            }
        }
    }

    private fun stopReceiptRead() {
        receiptRead?.let(main::removeCallbacks)
        receiptRead = null
        receiptReadHost = WeakReference(null)
    }

    private fun rejectResume(current: Activity, reason: String) {
        trace("decision_resume_rejected;reason=$reason")
        cancel()
        onExit(current)
    }

    private fun completeResume(current: Activity, result: Bundle, source: String) {
        active = false
        stopReceiptRead()
        stopRetries()
        io.shutdown()
        activity.clear()
        trace("decision_complete;source=$source;action=${result.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION)}")
        onComplete(current, result)
    }

    private fun pageRequest(method: String, extras: Bundle): Bundle {
        if (!active || extras.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) != token) return Bundle()
        when (method) {
            "RETRY" -> if (paused && !issued && (failure == "UNAVAILABLE" || timedOut())) beginWait(reset = true)
            "RECEIPT" -> {
                val result = extras.getBundle("receipt")
                val accepted = issued && paused && openingDay == LocalDate.now() && result != null && accepts(result)
                if (accepted && receipt == null) receipt = Bundle(result!!)
                return Bundle().apply { putBoolean(LocalPlanBridge.KEY_OK, accepted) }
            }
        }
        return Bundle().apply {
            putBoolean(LocalPlanBridge.KEY_OK, true)
            putBoolean(PreOpenGateClient.KEY_READ_RECEIPT_ON_RESUME, issued && !legacy)
            putString("state", when {
                issued -> "READY"
                failure != null -> failure
                !paused && SystemClock.elapsedRealtime() - launchElapsed >= 5_000L -> "UNAVAILABLE"
                timedOut() -> "UNAVAILABLE"
                else -> "WAIT"
            })
        }
    }

    private fun accepts(result: Bundle): Boolean {
        if (!result.getBoolean(RuleContract.KEY_OK) || result.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) != token)
            return false
        val actual = identityOf(result)
        return actual == identity && ControlGateResultPolicy.isAdmission(
            result.getString(RuleContract.KEY_PRE_OPEN_GATE_ACTION),
            result.getLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, -1L))
    }

    private fun identityOf(result: Bundle) = ControlSessionIdentity(result.getString("package").orEmpty(),
        result.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID).orEmpty(),
        result.getLong(RuleContract.KEY_PRE_OPEN_GATE_RULE_VERSION, -1L),
        result.getString(RuleContract.KEY_PRE_OPEN_GATE_GROUP_ID).orEmpty(),
        result.getLong(RuleContract.KEY_PRE_OPEN_GATE_GROUP_VERSION, -1L),
        result.getLong(RuleContract.KEY_PRE_OPEN_GATE_MODE_GENERATION, -1L))

    private fun timedOut(): Boolean = deadline > 0L && PreOpenProviderWait.remaining(deadline, SystemClock.elapsedRealtime()) == 0L

    private fun beginWait(reset: Boolean = false) {
        if (!active || issued || (!reset && deadline != 0L)) return
        val now = SystemClock.elapsedRealtime()
        earlyBoot = PreOpenProviderWait.useEarlyBootBudget(now, !attempted, providerKnownUnavailable)
        deadline = PreOpenProviderWait.deadline(0L, now, earlyBoot)
        failure = null
        retryCount = 0
        bridgeRequested = false
        bridgeReady = false
        stopRetries()
        if (providerKnownUnavailable) startBridge()
        else PreOpenProviderWait.bridgeDelay(deadline, now)?.let { main.postDelayed(watchdog, it) }
        issue()
    }

    private fun issue() {
        if (!active || !paused || issued || busy || timedOut()) return
        busy = true
        attempted = true
        val useLegacy = legacy
        io.execute {
            var legacyReply = useLegacy
            var state = if (useLegacy) client.read(token)?.takeIf { it.getBoolean(RuleContract.KEY_OK) }
                ?: client.createLegacy(token, identity.sessionId, maxPlanMillis, legacyWaitSeconds)
                else client.create(token, identity.sessionId, maxPlanMillis, extensionRound = extensionRound)
            if (!BuildConfig.MODERN_XPOSED_ENABLED && !useLegacy && state == null) {
                val capabilities = client.capabilities()
                if (capabilities?.getBoolean(RuleContract.KEY_OK) == true &&
                    capabilities.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 0) < 2) {
                    legacyReply = true
                    state = client.createLegacy(token, identity.sessionId, maxPlanMillis, legacyWaitSeconds)
                }
            }
            main.post {
                if (!active) return@post
                busy = false
                legacy = legacyReply
                val code = state?.getString(RuleContract.KEY_GATE_RESULT_CODE)
                when {
                    state?.getBoolean(RuleContract.KEY_OK) == true -> {
                        if (identityOf(state) != identity) failure = "STATE_CHANGED"
                        else issued = true
                        stopRetries()
                    }
                    state == null || PreOpenProviderWait.retryableReply(code, state.getString("reason"), true) -> {
                        startBridge()
                        scheduleRetry()
                    }
                    else -> {
                        failure = code ?: "UNAVAILABLE"
                        stopRetries()
                    }
                }
            }
        }
    }

    private fun startBridge() {
        val host = activity.get() ?: return
        if (!active || !paused || issued || bridgeRequested || timedOut()) return
        bridgeRequested = true
        val started = deadline
        recoverInBackground(host) { recovered ->
            if (!active || issued || deadline != started || !recovered) return@recoverInBackground
            deadline = PreOpenProviderWait.deadlineAfterBridge(started, SystemClock.elapsedRealtime())
            bridgeReady = true
            if (!busy) scheduleRetry()
        }
    }

    private fun scheduleRetry() {
        val delay = PreOpenProviderWait.retryDelay(retryCount, deadline, SystemClock.elapsedRealtime(), bridgeReady, earlyBoot)
            ?: return
        bridgeReady = false
        main.removeCallbacks(retry)
        main.postDelayed(retry, delay)
    }

    private fun stopRetries() {
        main.removeCallbacks(retry)
        main.removeCallbacks(watchdog)
    }

    fun cancel() {
        if (!active) return
        active = false
        stopReceiptRead()
        stopRetries()
        if (attempted) io.execute {
            // The page may have claimed the lease. The target must never revoke that owner.
            if (legacy) client.cancelLegacy(token) else client.cancel(token)
        }
        io.shutdown()
        activity.clear()
    }
}
