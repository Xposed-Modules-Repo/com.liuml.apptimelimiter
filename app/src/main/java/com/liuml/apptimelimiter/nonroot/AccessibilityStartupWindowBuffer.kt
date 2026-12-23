package com.liuml.apptimelimiter.nonroot

/**
 * Retains only the latest foreground window event during the current service binding's startup.
 * Event ages use uptime. Unknown, superseding or interrupted focus invalidates the previous event.
 * A UsageStats or content event cannot supply startup window evidence.
 */
internal class AccessibilityStartupWindowBuffer {
    data class Window(
        val packageName: String,
        val type: Int,
        val source: ForegroundSignalSource,
    )

    data class CapturedWindow(val window: Window, val eventUptimeMillis: Long) {
        fun matchesCurrentForeground(packageName: String, nowUptimeMillis: Long, interactive: Boolean): Boolean =
            interactive && window.packageName == packageName && isFresh(nowUptimeMillis)

        fun isFresh(nowUptimeMillis: Long): Boolean =
            nowUptimeMillis - eventUptimeMillis in 0L..WINDOW_MAX_AGE_MILLIS
    }

    private var binding = false
    private var orderFloor = 0L
    private var pending: CapturedWindow? = null

    fun start(uptimeMillis: Long) {
        binding = true
        orderFloor = uptimeMillis
        pending = null
    }

    fun offer(
        window: Window?,
        eventUptimeMillis: Long,
        nowUptimeMillis: Long,
        interactive: Boolean,
    ) {
        if (!binding || eventUptimeMillis < orderFloor || eventUptimeMillis > nowUptimeMillis) return
        orderFloor = eventUptimeMillis
        pending = if (interactive && eventUptimeMillis > 0L &&
            nowUptimeMillis - eventUptimeMillis <= WINDOW_MAX_AGE_MILLIS &&
            window != null && window.packageName.isNotBlank() &&
            (window.source == ForegroundSignalSource.ACCESSIBILITY_WINDOW_STATE ||
                window.source == ForegroundSignalSource.ACCESSIBILITY_WINDOWS_CHANGED)
        ) CapturedWindow(window, eventUptimeMillis) else null
    }

    fun invalidate(nowUptimeMillis: Long) {
        if (!binding) return
        // A queued event from before, or concurrent with, the screen or clock transition cannot
        // restore a previous foreground after the transition.
        orderFloor = maxOf(orderFloor, nowUptimeMillis + 1L)
        pending = null
    }

    fun take(nowUptimeMillis: Long, interactive: Boolean): CapturedWindow? {
        val latest = pending
        stop()
        return latest?.takeIf { interactive && it.isFresh(nowUptimeMillis) }
    }

    fun stop() {
        binding = false
        pending = null
    }

    companion object {
        private const val WINDOW_MAX_AGE_MILLIS = 750L
    }
}
