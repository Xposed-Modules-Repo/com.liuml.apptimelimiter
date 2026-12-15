package com.liuml.apptimelimiter.core

object WindowRestrictionPolicy {
    fun configurationIsWindowed(description: String): Boolean = Regex(
        "mWindowingMode=(freeform|multi-window|pinned|zoom)(?=[ ,}])"
    ).containsMatchIn(description)
    /**
     * A floating/split target only accepts an in-window panel; a standalone Activity cannot
     * cover it. Fullscreen targets still honour the per-app compatibility choice.
     */
    fun useEmbeddedPanel(presentation: ControlPresentation, windowed: Boolean = false): Boolean =
        windowed || presentation == ControlPresentation.EMBEDDED_FIRST
    fun canExtend(enabled: Boolean, scheduleBlocked: Boolean, cooldownRemainingMillis: Long,
        remainingCount: Int): Boolean = enabled && !scheduleBlocked && cooldownRemainingMillis <= 0L && remainingCount > 0
}

data class WindowVisibilitySnapshot(
    val attachedToWindow: Boolean,
    val shown: Boolean,
    val width: Int,
    val height: Int,
    val alpha: Float,
    val hasWindowFocus: Boolean = true,
) {
    fun isActuallyVisible(): Boolean =
        attachedToWindow && shown && width > 0 && height > 0 && alpha > 0f
}
