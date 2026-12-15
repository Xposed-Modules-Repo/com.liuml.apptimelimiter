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
import com.liuml.apptimelimiter.ipc.LocalPlanBridge
import com.liuml.apptimelimiter.ui.LocalPlanPanelFactory
import com.liuml.apptimelimiter.ui.PlanPopup
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import com.liuml.apptimelimiter.ui.TargetUiPalette
import java.util.UUID
import com.liuml.apptimelimiter.security.ControlActivityGuard

/** Display-only host. It neither requests a manager allowance nor applies a target plan. */
class LocalPlanActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var bridge: IBinder? = null
    private var sessionId = ""
    private var boot: String? = null
    private var owner = 0L
    private var generation = 0L
    private var resumed = false
    private var busy = false
    private var failed = false
    private var completed = false
    private var closing = false
    private var submitInFlight = false
    private var closeAfterSubmit = false
    private var english = false
    private var panel: SessionPlanPanel? = null
    private var draft: Long? = null
    private var requestId = ""
    private var requestedAction = ""
    private var requestedMillis = 0L
    private var requestedOwner = 0L
    private var expiresElapsed = 0L
    private val refresh = Runnable { refreshVisibleSession() }
    private val closeFallback = Runnable {
        if (closing && !completed && !isFinishing && !isDestroyed) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ControlActivityGuard.admit(this, savedInstanceState != null)) return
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
            draft = saved.getLong("savedDraft", -1L).takeIf { it > 0L }
            requestId = saved.getString("savedRequest").orEmpty()
            requestedAction = saved.getString("savedAction").orEmpty()
            requestedMillis = saved.getLong("savedMillis")
            requestedOwner = saved.getLong("savedOwner")
            boot = saved.getString("savedBoot")
        }
        if (bridge == null || !runCatching { UUID.fromString(sessionId).toString() == sessionId }.getOrDefault(false)) {
            showFailure("invalid_request")
        } else showMessage(text("正在恢复本次计划…", "Restoring this plan…"))
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (!failed && !closing && !completed) loadSession()
    }

    private fun loadSession() {
        if (!resumed || busy || closing || completed || bridge == null) return
        failed = false
        busy = true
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
            if (!snapshot.getBoolean(LocalPlanBridge.KEY_OK)) {
                showFailure(snapshot.getString(LocalPlanBridge.KEY_REASON).orEmpty())
                return@runCatching false
            }
            val receivedBoot = snapshot.getString(LocalPlanBridge.KEY_BOOT)
            val created = snapshot.getLong(LocalPlanBridge.KEY_CREATED_ELAPSED, -1L)
            val expires = snapshot.getLong(LocalPlanBridge.KEY_EXPIRES_ELAPSED, -1L)
            val now = SystemClock.elapsedRealtime()
            if (snapshot.getString(LocalPlanBridge.KEY_SESSION_ID) != sessionId || receivedBoot.isNullOrBlank() ||
                (boot != null && boot != receivedBoot) || created < 0L || now < created ||
                expires <= now || expires - created != 600_000L) {
                showFailure("session_changed")
                return@runCatching false
            }
            boot = receivedBoot
            expiresElapsed = expires
            english = snapshot.getBoolean("english", english)
            true
        }.getOrElse { showFailure("invalid_request"); false }
    }

    private fun finishCompleted(snapshot: Bundle): Boolean {
        val action = snapshot.getString(LocalPlanBridge.KEY_COMPLETED_ACTION)
        if (action.isNullOrEmpty()) return false
        if (action !in setOf("CONFIRM", "SKIP", "EXIT")) { showFailure("invalid_request"); return true }
        // The target Session already delivered the choice once. Closing only resumes its host.
        busy = false
        completed = true
        closing = false
        submitInFlight = false
        closeAfterSubmit = false
        main.removeCallbacks(refresh)
        main.removeCallbacks(closeFallback)
        finish()
        return true
    }

    private fun showPanel(snapshot: Bundle) {
        runCatching {
            val view = LocalPlanPanelFactory.create(this, snapshot, ::requestClose, ::submit)
            draft?.let(view::restoreDraft)
            panel = view
            draft = view.draftMillis()
            setContentView(view)
            PlanPopup.configure(window, LocalPlanPanelFactory.colors(this, snapshot))
            scheduleRefresh()
        }.onFailure { showFailure("unavailable") }
    }

    private fun submit(action: String, millis: Long) {
        if (!resumed || busy || failed || owner <= 0L) return
        draft = panel?.draftMillis() ?: draft
        requestId = UUID.randomUUID().toString()
        requestedAction = action
        requestedMillis = millis
        requestedOwner = owner
        busy = true
        main.removeCallbacks(refresh)
        panel?.setActionState(true)
        sendPending()
    }

    private fun sendPending() {
        if (completed || closing) return
        submitInFlight = true
        val extras = Bundle().apply {
            putLong(LocalPlanBridge.KEY_OWNER, requestedOwner)
            putString(LocalPlanBridge.KEY_REQUEST_ID, requestId)
            putString(LocalPlanBridge.KEY_ACTION, requestedAction)
            putLong(LocalPlanBridge.KEY_MILLIS, requestedMillis)
        }
        request(LocalPlanBridge.SUBMIT, extras) { result ->
            submitInFlight = false
            if (completed || closing) return@request
            if (!accept(result)) {
                if (closeAfterSubmit) closePresentation()
                return@request
            }
            if (!finishCompleted(result)) {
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
            if (expected == generation && resumed && !closing && !completed &&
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
        draft = panel?.draftMillis() ?: draft
        val binder = bridge ?: return
        if (owner <= 0L || requestedAction.isNotEmpty() || failed) return
        val extras = Bundle().apply {
            putString(LocalPlanBridge.KEY_SESSION_ID, sessionId)
            putLong(LocalPlanBridge.KEY_OWNER, owner)
            draft?.let { putLong(LocalPlanBridge.KEY_DRAFT_MILLIS, it) }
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
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        draft = panel?.draftMillis() ?: draft
        outState.putString(EXTRA_SESSION_ID, sessionId)
        draft?.let { outState.putLong("savedDraft", it) }
        outState.putString("savedRequest", requestId)
        outState.putString("savedAction", requestedAction)
        outState.putLong("savedMillis", requestedMillis)
        outState.putLong("savedOwner", requestedOwner)
        outState.putString("savedBoot", boot)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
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
        completed = false
        closing = false
        submitInFlight = false
        closeAfterSubmit = false
        panel = null
        draft = null
        requestId = ""
        requestedAction = ""
        requestedMillis = 0L
        requestedOwner = 0L
        readIntent(null)
        if (resumed && !failed) loadSession()
    }

    override fun onDestroy() {
        generation++
        main.removeCallbacksAndMessages(null)
        main.removeCallbacks(closeFallback)
        panel = null
        bridge = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() = handlePlanBack()

    private fun handlePlanBack() {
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

    private fun showFailure(reason: String) {
        busy = false
        failed = true
        main.removeCallbacks(refresh)
        draft = panel?.draftMillis() ?: draft
        panel = null
        val message = when (reason) {
            "expired" -> text("本次计划选择已超时，请关闭页面后重新选择。", "This plan selection expired. Close this page and choose again.")
            "dead_process" -> text("目标进程已结束，本次计划已失效。", "The target process ended. This plan is no longer available.")
            "timeout", "transport_failed", "busy" -> text("暂时无法确认选择结果。可重试读取结果或关闭页面。", "The result is unavailable. Retry reading it or close this page.")
            "delivery_failed" -> text("无法交付本次选择，请关闭页面。", "This choice could not be delivered. Close this page.")
            else -> text("本次计划会话已失效，请关闭页面。", "This plan session is no longer available. Close this page.")
        }
        showMessage(message, retry = reason in setOf("timeout", "transport_failed", "busy"))
    }

    private fun showMessage(message: String, retry: Boolean = false) {
        val colors = TargetUiPalette.resolve(this)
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
        PlanPopup.configure(window, colors)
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
