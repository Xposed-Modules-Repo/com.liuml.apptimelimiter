package com.liuml.apptimelimiter

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.liuml.apptimelimiter.core.ControlUsageSnapshot
import com.liuml.apptimelimiter.core.PomodoroPhase
import com.liuml.apptimelimiter.core.PomodoroPolicy
import com.liuml.apptimelimiter.core.PomodoroState
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.ipc.PomodoroAlarmReceiver
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import com.liuml.apptimelimiter.localization.UiLanguage
import com.liuml.apptimelimiter.security.FocusBlockCallPolicy
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository
import com.liuml.apptimelimiter.ui.TargetUiPalette
import com.liuml.apptimelimiter.ui.FocusPanelCopy
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel
import java.util.concurrent.Executors
import com.liuml.apptimelimiter.security.ControlActivityGuard

/** Focus-only blocker; authority reads never run on the UI thread or spend ordinary quotas. */
open class FocusBlockActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var target: FocusTarget? = null
    private var pendingLaunch: Intent? = null
    private var targetExitTransport: Bundle? = null
    private var receiverRegistered = false
    private var resumed = false
    private var readGeneration = 0L
    private var readInFlight = false
    private var readFailed = false
    private var english = false
    private var appliedTheme = ""
    private var panel: WindowRestrictionPanel? = null
    private var snapshot: FocusSnapshot? = null
    private var exitRequested = false
    private var exitAttempt: RetainedTargetExit? = null
    private val tick = Runnable { requestRefresh() }
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            readGeneration++
            handler.removeCallbacks(tick)
            requestRefresh()
        }
    }

    private data class FocusTarget(val packageName: String, val runId: String, val usageLines: List<String>)
    private data class FocusSnapshot(val state: PomodoroState, val settings: GlobalSettings,
        val label: String, val usage: ControlUsageSnapshot)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (this is TaskFocusBlockActivity && !TaskControlLaunch.matches(this, firstCreation = savedInstanceState == null)) {
            TaskControlLaunch.report(intent, false)
            finish()
            return
        }
        val callerAdmitted = if (this is TaskFocusBlockActivity) {
            ControlActivityGuard.admitTaskCaller(this, intent.getStringExtra(EXTRA_PACKAGE))
        } else ControlActivityGuard.admit(this, savedInstanceState != null)
        if (!callerAdmitted) {
            if (this is TaskFocusBlockActivity) {
                TaskControlLaunch.report(intent, false)
                finish()
            }
            return
        }
        target = parseTarget(intent)?.takeIf { this is TaskFocusBlockActivity || callerMayShow(it.packageName) }
            ?: run { finish(); return }
        val restore = savedInstanceState?.getString(STATE_TARGET) == target?.packageName &&
            savedInstanceState?.getString(STATE_RUN) == target?.runId
        targetExitTransport = TargetTaskExitBridge.transport(
            if (restore) savedInstanceState?.getBundle(EXTRA_BRIDGE)
            else runCatching { intent.getBundleExtra(EXTRA_BRIDGE) }.getOrNull(),
        )
        if (restore) {
            @Suppress("DEPRECATION")
            val incoming = savedInstanceState?.getParcelable<Intent>(STATE_PENDING_LAUNCH)
            pendingLaunch = incoming?.takeIf { parseTarget(it) != null }
            exitRequested = savedInstanceState?.getBoolean(STATE_EXIT_PENDING) == true
        }
        exitAttempt = (lastNonConfigurationInstance as? RetainedTargetExit)?.takeIf {
            it.matches(exitIdentity(target), targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA))
        }
        if (exitAttempt != null) exitRequested = false
        // REV-C4: the page follows the same language answer as every other screen (an explicit
        // appearance setting wins over the system locale); "!= zh" used to disagree for any third
        // language and could not see the toggle at all.
        english = UiLanguage.isEnglish(this)
        configureWindow()
        ensurePanel(null)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { /* Only authority or confirmed target closure dismisses this page. */ }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!checkTaskWindow()) return
        if (target == null || isFinishing) return
        resumed = true
        readGeneration++
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(this, stateReceiver,
                IntentFilter(PomodoroAlarmReceiver.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        requestRefresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (this is TaskFocusBlockActivity && hasFocus && resumed && !isFinishing) {
            window.decorView.post {
                if (hasWindowFocus() && !isFinishing && panel?.isActuallyVisible() == true) {
                    TaskControlLaunch.report(intent, true)
                }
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
        if (this is TaskFocusBlockActivity && !isFinishing && !TaskControlLaunch.matches(this)) {
            TaskControlLaunch.report(intent, false)
            finish()
            return false
        }
        return !isFinishing
    }

    override fun onPause() {
        resumed = false
        readGeneration++
        handler.removeCallbacks(tick)
        exitAttempt?.observe(null)
        if (receiverRegistered) {
            unregisterReceiver(stateReceiver)
            receiverRegistered = false
        }
        super.onPause()
    }

    override fun onDestroy() {
        resumed = false
        readGeneration++
        handler.removeCallbacks(tick)
        exitAttempt?.observe(null)
        if (!isChangingConfigurations) exitAttempt?.dispose()
        if (receiverRegistered) runCatching { unregisterReceiver(stateReceiver) }
        receiverRegistered = false
        io.shutdown()
        super.onDestroy()
    }

    /** The retained operation contains no Activity/View; a rotation keeps its original receipt. */
    override fun onRetainNonConfigurationInstance(): Any? = exitAttempt

    @Deprecated("Back must not dismiss the focus block")
    override fun onBackPressed() = Unit

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (this is TaskFocusBlockActivity) return
        // A replacement launch has to pass the same caller attestation as the first one.
        if (parseTarget(intent)?.takeIf { callerMayShow(it.packageName) } == null) return
        // Validate a replacement off-thread before replacing the currently authoritative page.
        pendingLaunch = Intent(intent)
        readGeneration++
        handler.removeCallbacks(tick)
        renderSnapshot()
        requestRefresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_TARGET, target?.packageName)
        outState.putString(STATE_RUN, target?.runId)
        outState.putBundle(EXTRA_BRIDGE, targetExitTransport)
        outState.putParcelable(STATE_PENDING_LAUNCH, pendingLaunch)
        outState.putBoolean(STATE_EXIT_PENDING, exitRequested || exitAttempt != null)
        super.onSaveInstanceState(outState)
    }

    private fun parseTarget(source: Intent): FocusTarget? = runCatching {
        val pkg = source.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val run = source.getStringExtra(EXTRA_RUN_ID).orEmpty()
        if (pkg.isBlank() || run.isBlank() || source.getLongExtra(EXTRA_GENERATION, -1L) < 0L) null
        else FocusTarget(
            pkg,
            run,
            source.getStringArrayListExtra(EXTRA_USAGE_LINES).orEmpty().asSequence()
                .filter(String::isNotBlank)
                .take(8)
                .map { it.take(256) }
                .toList(),
        )
    }.getOrNull()

    /**
     * REV-C4 / A-25: this page stays exported because the LSPosed hook launches it from inside the
     * target process; `android:exported="false"` would silently disable every focus block on that
     * path and the manifest cannot grant a signature permission to a foreign app either. The
     * caller therefore has to prove it is the very package named in the intent, or this app itself
     * (the accessibility fallback starts it in-process). Anything else - a shell `am start`, an
     * unrelated app, a replayed intent from another package - is dropped before any UI exists and
     * never reaches the authority reads below.
     */
    @Suppress("DEPRECATION")
    private fun callerMayShow(expectedPackage: String): Boolean {
        val caller = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launchedFromPackage
        } else {
            callingPackage
        }
        if (FocusBlockCallPolicy.isTrusted(caller, expectedPackage, packageName)) {
            if (FocusBlockCallPolicy.isUnattested(caller)) {
                android.util.Log.i("TimeStop", "focus_block_unattested expected=$expectedPackage")
            }
            return true
        }
        android.util.Log.w("TimeStop", "focus_block_rejected caller=$caller expected=$expectedPackage")
        return false
    }

    private fun requestRefresh() {
        if (!resumed || readInFlight || isFinishing || isDestroyed || io.isShutdown) return
        val incoming = pendingLaunch
        val requested = incoming?.let(::parseTarget) ?: target ?: return
        val expected = readGeneration
        readInFlight = true
        val app = applicationContext
        io.execute {
            val result = runCatching {
                check(AuthorityStartup.awaitReady(app))
                val repo = RuleRepository(app)
                val state = PomodoroRuntimeRepository(app).state()
                val group = repo.groupForPackage(requested.packageName)
                if (!state.active || state.phase != PomodoroPhase.FOCUS || state.runId != requested.runId ||
                    !RuleActivationPolicy.hasEffectiveRule(repo.getRule(requested.packageName), group) ||
                    !PomodoroPolicy.blocksApps(state, requested.packageName, true)) null
                else FocusSnapshot(state, repo.getGlobalSettings(), runCatching {
                    app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(requested.packageName, 0)).toString()
                }.getOrDefault(requested.packageName), ControlUsageSnapshot(sourceName = group?.name))
            }
            handler.post {
                readInFlight = false
                if (isFinishing || isDestroyed) return@post
                if (!resumed || expected != readGeneration) {
                    if (resumed) requestRefresh()
                    return@post
                }
                if (result.isFailure) {
                    readFailed = true
                    exitRequested = false
                    if (incoming != null) pendingLaunch = null
                    renderSnapshot()
                    panel?.showStatus(if (english) "Focus status is temporarily unavailable. Retrying…"
                        else "专注状态暂不可用，正在重试…")
                    scheduleRefresh()
                    return@post
                }
                val current = result.getOrNull()
                if (current == null) {
                    if (incoming != null) {
                        pendingLaunch = null
                        readGeneration++
                        requestRefresh()
                    } else finish()
                    return@post
                }
                if (incoming != null) {
                    val replacementBridge = TargetTaskExitBridge.transport(
                        runCatching { incoming.getBundleExtra(EXTRA_BRIDGE) }.getOrNull(),
                    )
                    if (exitAttempt?.matches(exitIdentity(requested), replacementBridge.getBinder(TargetTaskExitBridge.EXTRA)) != true) {
                        exitAttempt?.dispose()
                        exitAttempt = null
                        exitRequested = false
                    }
                    target = requested
                    targetExitTransport = replacementBridge
                    pendingLaunch = null
                    setIntent(incoming)
                    panel?.showStatus("")
                }
                snapshot = current
                ensurePanel(current.settings)
                if (readFailed) {
                    readFailed = false
                    panel?.showStatus("")
                }
                renderSnapshot()
                if (exitAttempt != null) observeExit()
                else if (exitRequested) beginVerifiedExit()
                scheduleRefresh()
            }
        }
    }

    private fun scheduleRefresh() {
        handler.removeCallbacks(tick)
        if (resumed && !isFinishing && !isDestroyed) handler.postDelayed(tick, 1_000L)
    }

    private fun ensurePanel(settings: GlobalSettings?) {
        // Same answer as onCreate, but from the settings snapshot this refresh already carries:
        // an explicit mode wins, SYSTEM follows the system locale (never a bare "!= zh" test).
        if (settings != null) english = UiLanguage.isEnglish(settings.languageMode, this)
        val colors = if (settings == null) TargetUiPalette.resolve(this)
            else TargetUiPalette.resolve(this, settings.themeMode, settings.themeColor)
        val theme = "$colors/$english"
        if (panel != null && theme == appliedTheme) return
        appliedTheme = theme
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !colors.isDark
            isAppearanceLightNavigationBars = !colors.isDark
        }
        panel = WindowRestrictionPanel(this, colors, english,
            onExit = {
                if (resumed && pendingLaunch == null && exitAttempt == null && !exitRequested) {
                    exitRequested = true
                    renderSnapshot()
                    requestRefresh()
                }
            }, onPin = {}, onExtend = {}).also { setContentView(it) }
        renderSnapshot()
    }

    private fun renderSnapshot() {
        val current = snapshot
        val label = current?.label ?: target?.packageName.orEmpty()
        panel?.setAppIdentity(target?.packageName, label)
        panel?.setUsageLines(target?.usageLines?.takeIf { it.isNotEmpty() }
            ?: (current?.usage ?: ControlUsageSnapshot()).lines(english))
        val remaining = ((current?.state?.phaseEndElapsed ?: 0L) - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val busy = exitRequested || exitAttempt != null || pendingLaunch != null
        if (current == null) panel?.update(FocusPanelCopy.title(english),
            if (english) "Checking current rules…" else "正在核对当前规则…",
            pinAllowed = false, extensionAllowed = false, busy = busy)
        else panel?.updateFocus(remaining, busy)
    }

    private fun beginVerifiedExit() {
        exitRequested = false
        val current = target ?: return
        val bridge = targetExitTransport?.getBinder(TargetTaskExitBridge.EXTRA)
        if (bridge == null) { renderSnapshot(); showExitFailure(); return }
        val attempt = RetainedTargetExit(exitIdentity(current), bridge)
        exitAttempt = attempt
        renderSnapshot()
        panel?.showStatus(if (english) "Closing the target app window…" else "正在关闭目标应用窗口…")
        observeExit()
        attempt.start()
    }

    private fun observeExit() {
        val attempt = exitAttempt ?: return
        attempt.observe { result ->
            if (!resumed || exitAttempt !== attempt || pendingLaunch != null || isFinishing || isDestroyed) return@observe
            exitAttempt = null
            attempt.dispose()
            if (result == TargetTaskExitBridge.CLOSED) finish()
            else { renderSnapshot(); showExitFailure() }
        }
    }

    private fun showExitFailure() {
        panel?.showStatus(if (english) "Unable to confirm that this app window closed. Close it manually or retry."
            else "暂时无法确认目标应用窗口已关闭，请手动关闭该窗口或重试。")
    }

    private fun exitIdentity(value: FocusTarget?): List<String> =
        listOf("focus", value?.packageName.orEmpty(), value?.runId.orEmpty())

    private fun configureWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
    }

    companion object {
        const val EXTRA_BRIDGE = "focus_exit_bridge"
        const val EXTRA_PACKAGE = "focus_package"
        const val EXTRA_GENERATION = "focus_generation"
        const val EXTRA_RUN_ID = "focus_run_id"
        const val EXTRA_USAGE_LINES = "focus_usage_lines"
        private const val STATE_TARGET = "focus_saved_target"
        private const val STATE_RUN = "focus_saved_run"
        private const val STATE_PENDING_LAUNCH = "focus_pending_launch"
        private const val STATE_EXIT_PENDING = "focus_exit_pending"
        fun createIntent(context: Context, packageName: String, state: PomodoroState) =
            Intent().setClassName("com.liuml.apptimelimiter", FocusBlockActivity::class.java.name).apply {
                putExtra(EXTRA_PACKAGE, packageName)
                putExtra(EXTRA_GENERATION, state.generation)
                putExtra(EXTRA_RUN_ID, state.runId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            }
    }
}

/**
 * Shared manager-page exit receipt. All methods are called on main; the retained object owns
 * only copied identity strings, the original Binder and a terminal result, never an Activity.
 * Hosts detach their observer on pause, retain on rotation, and rebind only after checking
 * identity. start() is idempotent: reattachment never sends another exit or restarts its timeout.
 */
internal class RetainedTargetExit(identity: List<String>, private val bridge: IBinder, val reason: String = "") {
    private val identity = identity.toList()
    private val handler = Handler(Looper.getMainLooper())
    private var observer: ((Int) -> Unit)? = null
    private var outcome: Int? = null
    private var started = false
    private var disposed = false
    private val timeout = Runnable { complete(TargetTaskExitBridge.FAILED) }

    fun matches(candidate: List<String>, binder: IBinder?): Boolean = identity == candidate && bridge == binder
    fun observe(listener: ((Int) -> Unit)?) {
        if (disposed) return
        observer = listener
        outcome?.let { listener?.invoke(it) }
    }
    fun start() {
        if (started || disposed) return
        started = true
        handler.postDelayed(timeout, TargetTaskExitBridge.CONFIRMATION_TIMEOUT_MILLIS)
        if (!TargetTaskExitBridge.request(bridge, handler, ::complete)) complete(TargetTaskExitBridge.FAILED)
    }
    private fun complete(result: Int) {
        if (disposed || outcome != null) return
        outcome = result
        handler.removeCallbacks(timeout)
        observer?.invoke(result)
    }
    fun dispose() {
        disposed = true
        observer = null
        handler.removeCallbacksAndMessages(null)
    }
}
