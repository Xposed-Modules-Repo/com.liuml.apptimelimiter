package com.liuml.apptimelimiter.core

/** Both bounds are window/display coordinates before any control-panel padding is applied. */
internal object EmbeddedSafeAreaPolicy {
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val valid: Boolean get() = right > left && bottom > top
    }

    data class Edges(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

    /** The host adds only the part of each unsafe edge its actual mount has not already avoided. */
    fun remaining(window: Bounds, panel: Bounds, unsafe: Edges): Edges {
        if (!window.valid || !panel.valid) return Edges()
        fun need(inset: Int, alreadyAvoided: Int) = (inset - alreadyAvoided.coerceAtLeast(0)).coerceAtLeast(0)
        return Edges(
            left = need(unsafe.left, panel.left - window.left),
            top = need(unsafe.top, panel.top - window.top),
            right = need(unsafe.right, window.right - panel.right),
            bottom = need(unsafe.bottom, window.bottom - panel.bottom),
        )
    }
}
