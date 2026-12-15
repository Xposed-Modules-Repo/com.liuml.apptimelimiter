package com.liuml.apptimelimiter.core

/**
 * The one reason set a block page, its details and the incident ledger all read.
 *
 * [primary] is the reason the user is told about: the block page title and the first line of the
 * detail list. Every other blocking reason is listed as "also active" instead of competing for the
 * same slot, and [reachedKinds] is derived from exactly these reasons so statistics can never
 * attribute a hit to a reason the page did not show.
 */
data class LimitReason(
    val primary: RestrictionReason,
    val alsoActive: List<RestrictionReason>,
) {
    /** Ledger attribution: derived here only, never from a second list of reasons. */
    val reachedKinds: Set<QuotaKind> = java.util.Collections.unmodifiableSet(
        (listOf(primary) + alsoActive).mapNotNull { it.quotaKind }.toSet(),
    )

    companion object {
        /**
         * A cooldown expiry must not promise access while a daily allowance remains exhausted, and
         * an exhausted allowance is the reason a user can actually act on, so it outranks the
         * earlier-ordered cooldown. A closed schedule still wins over both: nothing else matters
         * while the app is not allowed at all.
         */
        fun of(reasons: List<RestrictionReason>): LimitReason? {
            if (reasons.isEmpty()) return null
            val primary = reasons.firstOrNull { it == RestrictionReason.SCHEDULE }
                ?: reasons.firstOrNull {
                    it == RestrictionReason.APP_DAILY || it == RestrictionReason.GROUP_DAILY
                }
                ?: reasons.first()
            return LimitReason(
                primary,
                java.util.Collections.unmodifiableList(reasons.filter { it != primary }),
            )
        }
    }
}
