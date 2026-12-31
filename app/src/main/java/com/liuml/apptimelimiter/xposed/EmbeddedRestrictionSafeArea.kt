package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.graphics.Point
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.liuml.apptimelimiter.core.EmbeddedSafeAreaPolicy
import com.liuml.apptimelimiter.core.EmbeddedSafeAreaPolicy.Bounds
import com.liuml.apptimelimiter.core.EmbeddedSafeAreaPolicy.Edges
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel

/**
 * The LSPosed restriction is a direct child of the target DecorView. That sibling can miss
 * inset dispatch after target content has consumed it. Read the raw window snapshot before the
 * restriction draws, and offset only its interactive content. The background still fills the host.
 */
internal class EmbeddedRestrictionSafeArea(
    private val activity: Activity,
    private val root: View,
    private val panel: WindowRestrictionPanel,
) : View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private val location = IntArray(2)
    private var observer: ViewTreeObserver? = null
    private var cachedDecor: Bounds? = null
    private var cachedWindow: Bounds? = null
    private var metricsInsets: WindowInsetsCompat? = null

    fun install() {
        root.addOnAttachStateChangeListener(this)
        if (root.isAttachedToWindow) onViewAttachedToWindow(root)
    }

    fun invalidateWindowBounds() {
        cachedDecor = null
    }

    override fun onViewAttachedToWindow(view: View) {
        invalidateWindowBounds()
        observer = view.viewTreeObserver.also { it.addOnPreDrawListener(this) }
    }

    override fun onViewDetachedFromWindow(view: View) {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        observer = null
    }

    override fun onPreDraw(): Boolean {
        val decor = activity.window.decorView
        val decorBounds = boundsOf(decor)
        val panelBounds = boundsOf(panel)
        if (!decorBounds.valid || !panelBounds.valid) return true
        if (cachedDecor != decorBounds) {
            cachedDecor = decorBounds
            cachedWindow = windowBounds(decor, decorBounds)
        }
        val insets = ViewCompat.getRootWindowInsets(decor) ?: metricsInsets
            ?: return !panel.applyEmbeddedSafeArea(Edges())
        val safe = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.systemGestures() or WindowInsetsCompat.Type.ime(),
        )
        val remaining = EmbeddedSafeAreaPolicy.remaining(cachedWindow ?: decorBounds, panelBounds,
            Edges(safe.left, safe.top, safe.right, safe.bottom))
        // setPadding requests a new layout. Skip the old frame so it cannot briefly draw through the bars.
        return !panel.applyEmbeddedSafeArea(remaining)
    }

    private fun boundsOf(view: View): Bounds {
        view.getLocationOnScreen(location)
        return Bounds(location[0], location[1], location[0] + view.width, location[1] + view.height)
    }

    @Suppress("DEPRECATION")
    private fun windowBounds(decor: View, actual: Bounds): Bounds {
        metricsInsets = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // WindowMetrics bounds and getLocationOnScreen share the logical display coordinate
            // space. Origin can be non-zero in a freeform/split-screen task.
            runCatching { activity.windowManager.currentWindowMetrics }.getOrNull()?.let { metrics ->
                metricsInsets = WindowInsetsCompat.toWindowInsetsCompat(metrics.windowInsets)
                val bounds = metrics.bounds
                Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom).takeIf { it.valid }?.let { return it }
            }
        }
        if (!activity.isInMultiWindowMode && !activity.isInPictureInPictureMode) {
            val display = Point()
            decor.display?.getRealSize(display)
            Bounds(0, 0, display.x, display.y).takeIf { it.valid }?.let { return it }
        }
        // Legacy multi-window has no WindowMetrics. Use the DecorView's actual window origin.
        // Screen coordinates outside that smaller task frame cannot describe its system edges.
        decor.getLocationInWindow(location)
        return Bounds(actual.left - location[0], actual.top - location[1], actual.right, actual.bottom)
    }
}
