package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.ui.TargetUiPalette
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel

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

    internal fun mountRestrictionForInsets(): WindowRestrictionPanel {
        host.clear()
        retainOnResume = true
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // A preceding target child consumes dispatch. The restriction still needs the root snapshot.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { _, _ ->
            WindowInsetsCompat.CONSUMED
        }
        return WindowRestrictionPanel(this, TargetUiPalette.resolve(this, AppThemeMode.LIGHT, AppThemeColor.GREEN),
            english = true, onExit = {}, onPin = {}, onExtend = {}, windowInsetsHandledByHost = true,
        ).also {
            panel = it
            check(host.showRestriction(this, session, it) { fallbackCount++ })
            ViewCompat.requestApplyInsets(window.decorView)
        }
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
