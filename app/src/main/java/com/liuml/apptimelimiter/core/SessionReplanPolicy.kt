package com.liuml.apptimelimiter.core

object SessionReplanPolicy {
    const val ENABLED_KEY = "global.session_replan_enabled"
    const val REVISION_KEY = "global.session_replan_revision"

    data class Setting(val enabled: Boolean = true, val revision: Long = 0L)

    fun newest(vararg candidates: Setting?): Setting? =
        candidates.filterNotNull().maxWithOrNull(
            compareBy<Setting> { it.revision }.thenBy { !it.enabled },
        )

    fun read(values: Map<String, *>): Setting? {
        val enabled = values[ENABLED_KEY]
        val revision = values[REVISION_KEY]
        if (enabled == null && revision == null) return Setting()
        if (enabled !is Boolean || revision !is Long || revision < 0L) return null
        return Setting(enabled, revision)
    }

    fun change(previous: Setting, enabled: Boolean, wallClockMillis: Long): Setting =
        if (previous.enabled == enabled) previous
        else Setting(enabled, maxOf(wallClockMillis, previous.revision + 1))
}
