package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.liuml.apptimelimiter.LocalPlanActivity
import com.liuml.apptimelimiter.TaskLocalPlanActivity
import com.liuml.apptimelimiter.TaskControlLaunch
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.ipc.LocalPlanBridge
import com.liuml.apptimelimiter.core.SessionPlanDialogGatePolicy
import com.liuml.apptimelimiter.ui.LocalPlanPanelFactory
import com.liuml.apptimelimiter.ui.PlanPopup
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import java.lang.ref.WeakReference
import java.util.UUID

internal enum class SessionPlanDialogMode { INITIAL, REPLAN }

/** One local choice survives host replacement and a one-way independent-page fallback.
 * The choice never grants extra quota: Hook revalidates it after the target resumes.
 */
internal class SessionPlanDialog private constructor(
    initialActivity: Activity, snapshot: Bundle,
    private val valid: () -> Boolean,
    private val trace: (String) -> Unit, private val onVisibility: (Boolean) -> Unit,
    private val onPresentationClosed: () -> Unit,
    private val onStart: (Long, Boolean?) -> Unit, private val onWithoutPlan: (Boolean?) -> Unit,
    private val onExit: () -> Unit,
    private val diagnosticCycle: Long?,
) {
    private val initial = !snapshot.getBoolean("replan")
    private val taskId = if (initial) initialActivity.taskId else -1
    private val managerUid = ModuleUid.resolve(initialActivity)
    private var covering = false
    private var hostPaused = false
    private val openingDay = java.time.LocalDate.now()
    fun ownsTask(current: Activity) = current.taskId == taskId
    val ownsTaskHandoff: Boolean get() = initial && covering && !closed
    private var activity = WeakReference(initialActivity)
    private var popup: Dialog? = null
    private var panel: SessionPlanPanel? = null
    private var owner = 0L
    private var foreground = true
    private var closed = false
    private var external = false
    private val main = Handler(Looper.getMainLooper())
    private val visibilityHeartbeat = object : Runnable {
        override fun run() {
            if (!foreground || closed || popup?.isShowing != true) return
            onVisibility(true)
            main.postDelayed(this, 2_000L)
        }
    }
    private var pending: Triple<String, Long, Boolean?>? = null
    private var draft: Long? = snapshot.getLong("draftMillis", -1L).takeIf { it > 0L }
    private val sessionId = snapshot.getString("sessionId").orEmpty()
    private val session = LocalPlanBridge.Session(
        // A target process may be denied visibility of the module package (Android 11+). That must
        // never abort the in-process local dialog: -1 makes the binder path reject every caller.
        managerUid,
        snapshot, { !closed && valid() },
        { action, millis, extensionChoice -> pending = Triple(action, millis, extensionChoice); if (foreground) deliver() },
        { closeFromPresentation() },
        canChoose = { !initial || hostPaused },
    )

    val isShowing: Boolean get() = !closed
    fun draftMillis(): Long? = panel?.draftMillis() ?: draft

    fun pause(current: Activity) {
        if (activity.get() !== current || closed) return
        foreground = false
        if (initial && !hostPaused) {
            hostPaused = true
            trace("target_paused;task=$taskId")
        }
        draft = panel?.draftMillis() ?: draft
        session.updateDraft(draft)
        clearPopup()
    }

    fun resume(current: Activity): Boolean {
        if (closed || !valid() || (initial && current.taskId != taskId)) { dismiss(); return false }
        if (initial) {
            activity = WeakReference(current)
            if (!covering) return launchTaskPage(current)
            if (!hostPaused) return true
            foreground = true
            if (pending == null || openingDay != java.time.LocalDate.now()) { dismiss(); return false }
            deliver()
            return true
        }
        val changed = activity.get() !== current
        activity = WeakReference(current)
        foreground = true
        if (pending != null) { deliver(); return true }
        if (external) return launchExternal(current)
        if (!changed && popup?.isShowing == true) return true
        draft = panel?.draftMillis() ?: draft
        clearPopup()
        val shown = runCatching {
            session.updateDraft(draft)
            owner = session.claimLocal()
            if (owner <= 0L) { dismiss(); return false }
            val expectedOwner = owner
            val snapshot = session.readLocal()
            val view = LocalPlanPanelFactory.create(current, snapshot, onClose = ::closePopupPresentation) { action, millis ->
                if (!foreground || closed || expectedOwner != owner || popup?.isShowing != true) return@create
                session.updateDraft(panel?.draftMillis())
                panel?.setActionState(true)
                val result = session.submitLocal(expectedOwner, UUID.randomUUID().toString(), action, millis)
                if (!result.getBoolean(LocalPlanBridge.KEY_OK)) panel?.setActionState(false,
                    if (snapshotEnglish()) "This choice expired. Reopen the app." else "本次选择已失效，请重新进入应用。")
            }
            panel = view
            val dialog = checkNotNull(PlanPopup.show(current, view, LocalPlanPanelFactory.colors(current, snapshot)))
            popup = dialog
            check(dialog.isShowing)
            trace("replan_presentation=target_dialog")
            visibilityHeartbeat.run()
        }.onFailure { trace("replan_target_dialog_failed=${it.javaClass.simpleName}") }.isSuccess
        if (!shown) fallback()
        return !closed
    }

    private fun closePopupPresentation() {
        if (foreground && !closed) session.closePresentationLocal()
    }

    private fun clearPopup() {
        val dialog = popup
        popup = null
        panel = null
        main.removeCallbacks(visibilityHeartbeat)
        if (dialog == null) return
        runCatching { dialog.dismiss() }
        onVisibility(false)
    }

    private fun snapshotEnglish() = session.readLocal().getBoolean("english")

    private fun deliver() {
        val decision = pending ?: return
        if (!foreground || closed) return
        pending = null
        dismiss()
        when (decision.first) {
            "CONFIRM" -> onStart(decision.second, decision.third)
            "SKIP" -> onWithoutPlan(decision.third)
            else -> onExit()
        }
    }

    private fun fallback() {
        if (closed) return
        draft = panel?.draftMillis() ?: draft
        session.updateDraft(draft)
        session.claimLocal() // Revoke callbacks from the embedded owner immediately.
        external = true
        clearPopup()
        if (foreground) activity.get()?.let(::launchExternal)
    }

    private fun launchTaskPage(current: Activity): Boolean {
        if (managerUid < 0) { dismiss(); return false }
        foreground = false
        covering = true
        return runCatching {
            val exit = TargetTaskExitBridge(current, managerUid, onConfirmedClosed = ::dismiss) { ownsTaskHandoff }
            val intent = LocalPlanActivity.createIntent(current, session.binder, sessionId)
                .putExtra("package", current.packageName)
                .putExtra(TargetTaskExitBridge.EXTRA, Bundle().apply { putBinder(TargetTaskExitBridge.EXTRA, exit) })
            diagnosticCycle?.let {
                intent.putExtra(com.liuml.apptimelimiter.PreOpenDecisionActivity.EXTRA_DIAGNOSTIC_CYCLE, it)
            }
            TaskControlLaunch.start(current, intent, TaskLocalPlanActivity::class.java)
            trace("initial_presentation=task_activity")
            true
        }.getOrElse {
            trace("initial_task_start_failed=${it.javaClass.simpleName}")
            dismiss()
            false
        }
    }

    private fun launchExternal(current: Activity): Boolean {
        // Multi-resume may keep the target Activity resumed while the manager gains focus.
        // A selected action is applied only at an explicit target resume continuation.
        foreground = false
        val ok = runCatching { current.startActivity(LocalPlanActivity.createIntent(current, session.binder, sessionId)) }.isSuccess
        if (ok) trace("replan_presentation=external")
        else { foreground = true; trace("replan_external_failed"); dismiss(); onExit() }
        return ok
    }

    fun dismiss() {
        if (closed) return
        draft = panel?.draftMillis() ?: draft
        closed = true
        session.invalidate()
        clearPopup()
        activity.clear()
    }

    private fun closeFromPresentation() {
        if (closed) return
        draft = panel?.draftMillis() ?: draft
        closed = true
        clearPopup()
        activity.clear()
        trace("replan_presentation_closed")
        runCatching(onPresentationClosed).onFailure {
            trace("replan_presentation_close_callback_failed")
        }
    }

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun show(activity: Activity, mode: SessionPlanDialogMode, english: Boolean,
            themeMode: AppThemeMode, themeColor: AppThemeColor, quote: String?,
            includeDebugChoice: Boolean, maxAllowedMillis: Long?, waitSeconds: Long = 0L,
            allowSkip: Boolean = true, planningEnabled: Boolean = true,
            usageLines: List<String> = emptyList(), preferEmbedded: Boolean = false,
            draftMillis: Long? = null, onVisibility: (Boolean) -> Unit = {},
            feedback: String? = null,
            trace: (String) -> Unit = {}, isCurrent: () -> Boolean = { true },
            onPresentationClosed: () -> Unit = {},
            diagnosticCycle: Long? = null,
            onStart: (Long, Boolean?) -> Unit, onWithoutPlan: (Boolean?) -> Unit, onExit: () -> Unit,
            extensionEnabled: Boolean? = null,
            extensionDraft: Boolean? = null,
        ): SessionPlanDialog? {
            // Degraded (INITIAL) and REPLAN prompts are both legitimate hosts of this dialog.
            // Only the activity lifecycle may block it; see SessionPlanDialogGatePolicy.
            if (!SessionPlanDialogGatePolicy.shouldShow(mode, activity.isFinishing, activity.isDestroyed)) return null
            return runCatching {
                SessionPlanDialog(activity, Bundle().apply {
                    putString("package", activity.packageName)
                    putString("sessionId", UUID.randomUUID().toString())
                    putBoolean("english", english)
                    putString("themeMode", themeMode.name)
                    putString("themeColor", themeColor.name)
                    putString("quote", quote)
                    putStringArrayList("usageLines", ArrayList(usageLines))
                    putLong("maxPlanMillis", maxAllowedMillis ?: -1L)
                    putLong("draftMillis", draftMillis ?: -1L)
                    if (mode == SessionPlanDialogMode.INITIAL) extensionEnabled?.let {
                        putBoolean(com.liuml.apptimelimiter.ipc.RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED, it)
                        extensionDraft?.let { draft -> putBoolean(LocalPlanBridge.KEY_DRAFT_EXTENSION, draft) }
                    }
                    putString("feedback", feedback)
                    putBoolean("replan", mode == SessionPlanDialogMode.REPLAN)
                    putBoolean("allowSkip", allowSkip)
                    if (mode == SessionPlanDialogMode.INITIAL) {
                        putLong("waitSeconds", waitSeconds)
                        putBoolean("planningEnabled", planningEnabled)
                    }
                }, isCurrent, trace, onVisibility, onPresentationClosed,
                    onStart, onWithoutPlan, onExit, diagnosticCycle)
                    .let { dialog ->
                        if (dialog.resume(activity)) {
                            dialog
                        } else {
                            // Silent nulls here used to look like "the dialog vanished": resume()
                            // rejects non-current hosts (valid()) as well as finished activities.
                            android.util.Log.w(
                                "AppTimeLimiter",
                                "session_plan_resume_rejected valid=${isCurrent()} " +
                                    "finishing=${activity.isFinishing} destroyed=${activity.isDestroyed}",
                            )
                            null
                        }
                    }
            }.getOrElse { failure ->
                // Swallowing this used to leave "prompt failed" with no cause: the fallback path is
                // exactly when the local dialog must render, so the reason has to reach the log.
                val summary = failure.javaClass.simpleName + ":" + failure.message?.take(200)
                trace("session_plan_show_failed=" + summary)
                // The trace channel goes through the provider, which is dead exactly when this
                // fallback runs. Logcat must carry the cause on its own.
                android.util.Log.w("AppTimeLimiter", "session_plan_show_failed=$summary", failure)
                null
            }
        }
    }
}
