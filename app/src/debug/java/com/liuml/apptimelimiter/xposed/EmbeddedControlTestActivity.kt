package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/** Debug-only window fixture. No rule, permission, database or preference writes. */
class EmbeddedControlTestActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val host = EmbeddedControlHost(handler, { traces.add(it) })
    private val traces = mutableListOf<String>()
    private lateinit var panel: View
    private var session = "test-session"
    private var repeat: Runnable? = null
    private var retainOnResume = false
    var fallbackCount = 0
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(FrameLayout(this))
        panel = FrameLayout(this).apply { setBackgroundColor(0xfff4f4f4.toInt()) }
    }

    override fun onResume() {
        super.onResume()
        if (retainOnResume) host.onResumed(this) else showAgain()
    }
    override fun onPause() { host.onPaused(this); super.onPause() }
    override fun onDestroy() {
        repeat?.let(handler::removeCallbacks)
        host.clear()
        super.onDestroy()
    }

    fun showAgain(): Boolean = host.show(this, session, panel) { fallbackCount++ }
    fun hidePanel() { panel.visibility = View.INVISIBLE }
    fun removePanel() { (panel.parent as? ViewGroup)?.removeView(panel) }
    fun panelIsAttached(): Boolean = panel.isAttachedToWindow
    fun retainedContainer(): View? = panel.parent as? View
    fun useRetainedResume() { retainOnResume = true }
    fun detachWhilePaused() { host.onPaused(this); host.detachIfMounted(panel) }
    fun visibilityConfirmedCount(): Int = traces.count { it.startsWith("visible;") }
    fun reattachments(): Int = traces.count { it.startsWith("host_removed;") }
    fun verification(value: Boolean) { host.setVerificationHandoff(value) }
    fun external(): Boolean = host.usesExternal(session)
    fun newSession() { session += "-next"; panel.visibility = View.VISIBLE; showAgain() }
    fun repeatShow() {
        val task = object : Runnable {
            override fun run() { showAgain(); handler.postDelayed(this, 80L) }
        }
        repeat = task
        handler.post(task)
    }
}
