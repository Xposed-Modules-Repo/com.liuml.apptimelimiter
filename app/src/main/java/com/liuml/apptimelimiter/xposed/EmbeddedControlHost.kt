package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.os.Handler
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import com.liuml.apptimelimiter.core.ControlVisibilityPolicy
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel
import java.lang.ref.WeakReference

/** One local surface owner. Never changes the target's Activity lifecycle or task. */
internal class EmbeddedControlHost(private val handler: Handler, private val trace: (String) -> Unit,
    private val onVisibility: (Boolean) -> Unit = {}) {
    private var session = ""
    private var generation = 0L
    private var external = false
    private var reattachments = 0
    private var activity = WeakReference<Activity>(null)
    private var container: FrameLayout? = null
    private var content: View? = null
    private var fallback: (() -> Unit)? = null
    var onRestrictionBack: (() -> Unit)? = null
    private var foreground = false
    private var handoff = false
    private var visibleSince = 0L
    private var confirmed = false
    private var lastHeartbeat = Long.MIN_VALUE
    private var poll: Runnable? = null

    fun usesExternal(sessionId: String): Boolean = session == sessionId && external

    fun show(host: Activity, sessionId: String, view: View, onFallback: () -> Unit): Boolean =
        show(host, sessionId, view, null, onFallback)

    fun showRestriction(host: Activity, sessionId: String, panel: WindowRestrictionPanel,
        onFallback: () -> Unit): Boolean = show(host, sessionId, panel, panel, onFallback)

    private fun show(host: Activity, sessionId: String, view: View, insetPanel: WindowRestrictionPanel?,
        onFallback: () -> Unit): Boolean {
        if (session != sessionId) {
            clear()
            session = sessionId
        }
        if (external) return false
        if (activity.get() === host && content === view && container != null) {
            if (!foreground) {
                lastHeartbeat = Long.MIN_VALUE
                visibleSince = SystemClock.elapsedRealtime()
                confirmed = false
            }
            foreground = true
            fallback = onFallback
            schedule()
            return true
        }
        detach()
        generation++
        foreground = true
        lastHeartbeat = Long.MIN_VALUE
        activity = WeakReference(host)
        fallback = onFallback
        var safeArea: EmbeddedRestrictionSafeArea? = null
        val root = object : FrameLayout(host) {
            override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
                safeArea?.invalidateWindowBounds()
                return super.onApplyWindowInsets(insets)
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onRestrictionBack?.invoke()
                return true
            }
        }.apply {
            isClickable = true
            isFocusableInTouchMode = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            elevation = 100_000f
        }
        (view.parent as? ViewGroup)?.removeView(view)
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        safeArea = insetPanel?.let { EmbeddedRestrictionSafeArea(host, root, it).also { area -> area.install() } }
        container = root
        content = view
        val ok = attach(host, root)
        if (!ok) {
            external = true
            detach()
            trace("attach_failed;fallback=external")
            return false
        }
        visibleSince = SystemClock.elapsedRealtime()
        confirmed = false
        trace("mounted;generation=$generation")
        schedule()
        return true
    }

    fun onPaused(host: Activity) {
        if (activity.get() !== host) return
        foreground = false
        lastHeartbeat = Long.MIN_VALUE
        onVisibility(false)
        poll?.let(handler::removeCallbacks)
        poll = null
    }

    fun onResumed(host: Activity) {
        if (activity.get() !== host || container == null || foreground) return
        foreground = true
        visibleSince = SystemClock.elapsedRealtime()
        confirmed = false
        schedule()
    }

    fun detachIfMounted(view: View) {
        if (content === view) detach()
    }

    fun setVerificationHandoff(value: Boolean) {
        if (handoff == value) return
        handoff = value
        visibleSince = SystemClock.elapsedRealtime()
        if (value) onVisibility(false) else if (foreground && container != null) schedule()
    }

    fun forceExternal() { external = true; detach() }

    /** Detach a dead Activity without forgetting the session's fallback/reattach budget. */
    fun detach() {
        generation++
        poll?.let(handler::removeCallbacks)
        poll = null
        container?.let { (it.parent as? ViewGroup)?.removeView(it) }
        container = null
        content = null
        activity.clear()
        fallback = null
        foreground = false
        lastHeartbeat = Long.MIN_VALUE
        onVisibility(false)
    }

    fun clear() { detach(); session = ""; external = false; reattachments = 0; handoff = false }

    private fun attach(host: Activity, root: FrameLayout): Boolean = runCatching {
        if (host.isFinishing || host.isDestroyed) return false
        val decor = host.window.decorView as? ViewGroup ?: return false
        if (root.parent !== decor) {
            (root.parent as? ViewGroup)?.removeView(root)
            decor.addView(root, ViewGroup.LayoutParams(-1, -1))
        }
        root.bringToFront()
        root.requestLayout()
        root.requestFocus()
        root.parent === decor
    }.getOrDefault(false)

    private fun schedule() {
        poll?.let(handler::removeCallbacks)
        val expected = generation
        val task = object : Runnable {
            override fun run() {
                if (generation != expected || external) return
                val host = activity.get() ?: return
                val root = container ?: return
                if (host.isFinishing || host.isDestroyed) { detach(); return }
                val now = SystemClock.elapsedRealtime()
                val child = content ?: return
                val attached = root.parent != null && child.parent === root
                val visible = attached && root.isAttachedToWindow && root.isShown && root.alpha > 0f &&
                    child.isShown && child.width > 0 && child.height > 0 && child.alpha > 0f &&
                    child.getGlobalVisibleRect(android.graphics.Rect())
                val decision = ControlVisibilityPolicy.decide(foreground, handoff,
                    attached, visible, true, reattachments, now - visibleSince)
                when (decision) {
                    ControlVisibilityPolicy.Decision.SUSPEND -> { visibleSince = now; onVisibility(false); return }
                    ControlVisibilityPolicy.Decision.VISIBLE -> {
                        visibleSince = now
                        if (!confirmed) { confirmed = true; trace("visible;generation=$generation") }
                        if (lastHeartbeat == Long.MIN_VALUE || now - lastHeartbeat >= 2_000L) {
                            lastHeartbeat = now
                            onVisibility(true)
                        }
                    }
                    ControlVisibilityPolicy.Decision.REATTACH -> {
                        reattachments++
                        confirmed = false
                        visibleSince = now
                        trace("host_removed;reattach=$reattachments")
                        if (child.parent !== root) {
                            (child.parent as? ViewGroup)?.removeView(child)
                            root.addView(child, FrameLayout.LayoutParams(-1, -1))
                        }
                        if (!attach(host, root)) { fail(); return }
                    }
                    ControlVisibilityPolicy.Decision.FALLBACK -> { fail(); return }
                    ControlVisibilityPolicy.Decision.WAIT -> Unit
                }
                handler.postDelayed(this, if (confirmed) 500L else 100L)
            }
        }
        poll = task
        handler.post(task)
    }

    private fun fail() {
        val callback = fallback
        trace("visibility_failed;fallback=external;generation=$generation")
        external = true
        detach()
        callback?.invoke()
    }
}
