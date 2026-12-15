package com.liuml.apptimelimiter.core

/** One opportunity per persisted round. V2 times only the entrance and an in-flight confirmation. */
data class ExtensionOpportunity(
    val phase: Phase = Phase.NEW,
    val deadline: Long = 0L,
    val minutes: Int = 1,
    val untimedChoice: Boolean = false,
    val choosingSince: Long = 0L,
) {
    enum class Phase { NEW, ENTRY, CHOOSING_HIDDEN, CHOOSING, CLOSED }

    fun advance(action: String, now: Long, maxMinutes: Int, selected: Int = 1): ExtensionOpportunity {
        if (phase == Phase.CLOSED) return this
        if (action == "close" || action == "forfeit" || (action != "read" && maxMinutes < 1)) {
            return copy(phase = Phase.CLOSED)
        }
        return when (action) {
            "visible" -> if (phase == Phase.NEW) copy(phase = Phase.ENTRY, deadline = now + ENTRY_MILLIS) else this
            "open" -> if (phase != Phase.ENTRY) this else if (now < deadline)
                if (untimedChoice) copy(phase = Phase.CHOOSING, deadline = 0L, choosingSince = now)
                else copy(phase = Phase.CHOOSING_HIDDEN, deadline = now + RECOVERY_MILLIS)
            else copy(phase = Phase.CLOSED)
            "opened_visible" -> if (phase != Phase.CHOOSING_HIDDEN) this else if (now < deadline)
                copy(phase = Phase.CHOOSING, deadline = now + CHOICE_MILLIS)
            else copy(phase = Phase.CLOSED)
            "select" -> if (phase == Phase.CHOOSING && (untimedChoice || now < deadline) && selected in 1..maxMinutes)
                copy(minutes = selected) else this
            else -> this
        }
    }

    fun accepts(confirmedAt: Long, now: Long, requested: Int, maxMinutes: Int): Boolean =
        phase == Phase.CHOOSING && (untimedChoice || requested == minutes) && requested in 1..maxMinutes &&
            (if (untimedChoice) choosingSince > 0L && confirmedAt >= choosingSince
             else confirmedAt >= deadline - CHOICE_MILLIS && confirmedAt < deadline) &&
            now >= confirmedAt && now - confirmedAt <= RECOVERY_MILLIS

    companion object {
        const val ENTRY_MILLIS = 5_000L
        const val CHOICE_MILLIS = 10_000L
        const val RECOVERY_MILLIS = 15_000L

        /** The head start remains ordinary usage. The deadline stays exclusive at both ends. */
        fun frozenOrdinaryMillis(openedAt: Long, quotaDeadline: Long): Long? =
            if (openedAt > 0L && quotaDeadline > openedAt)
                (quotaDeadline - openedAt).takeIf { it <= ENTRY_MILLIS }
            else null
    }
}
