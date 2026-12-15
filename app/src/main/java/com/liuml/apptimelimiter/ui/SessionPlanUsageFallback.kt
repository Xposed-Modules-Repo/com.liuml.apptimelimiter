package com.liuml.apptimelimiter.ui

/**
 * Last-resort usage line for panels that have neither provider-formatted rows nor legacy sentences.
 *
 * These are module constants on purpose: the panel runs inside the target process, where resolving a
 * `R.string` id against the host's resources throws `Resources$NotFoundException` and kills the app.
 */
object SessionPlanUsageFallback {
    const val ENGLISH = "Usage is unavailable right now"
    const val CHINESE = "暂时读不到用量"

    fun text(english: Boolean): String = if (english) ENGLISH else CHINESE
}
