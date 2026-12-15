package com.liuml.apptimelimiter.core

enum class QuotaKind {
    APP_DAILY,
    APP_PER_LAUNCH,
    GROUP_DAILY,
    GROUP_PER_LAUNCH,
    APP_DAILY_LAUNCH,
}

data class SharedCooldownRecord(
    val startedAtMillis: Long = 0L,
    val endsAtMillis: Long = 0L,
    val incidentId: String = "",
    val sourcePackage: String = "",
    val startedAtElapsedMillis: Long = 0L,
    val endsAtElapsedMillis: Long = 0L,
    val bootCount: Int = -1,
    // In-memory proof supplied by the boot-validating read boundary; never deserialize this.
    val validatedBootCount: Int = -1,
)

enum class SharedCooldownClaimStatus {
    STARTED,
    ABSORBED_BY_ACTIVE,
    ALREADY_HANDLED,
    HANDLED_WITHOUT_COOLDOWN,
}

data class SharedCooldownClaim(
    val status: SharedCooldownClaimStatus,
    val record: SharedCooldownRecord,
    val handledIncidentIds: List<String>,
) {
    val isNewIncident: Boolean
        get() = status != SharedCooldownClaimStatus.ALREADY_HANDLED

    val cooldownStarted: Boolean
        get() = status == SharedCooldownClaimStatus.STARTED
}

object QuotaIncidentPolicy {
    fun incidentId(
        packageName: String,
        groupId: String,
        dayToken: String,
        processSessionId: String,
        reachedKinds: Set<QuotaKind>,
    ): String? = when {
        // Rule and group versions are deliberately absent: saving a setting bumps them, and a
        // bumped id made an already-handled quota incident look brand new, which armed a second
        // full-length cooldown for the same exhausted quota.
        QuotaKind.GROUP_DAILY in reachedKinds ->
            "group-daily|$groupId|$dayToken"
        QuotaKind.GROUP_PER_LAUNCH in reachedKinds ->
            "group-launch|$groupId|$processSessionId"
        QuotaKind.APP_DAILY in reachedKinds ->
            "app-daily|$packageName|$dayToken"
        QuotaKind.APP_DAILY_LAUNCH in reachedKinds ->
            "app-open|$packageName|$dayToken"
        QuotaKind.APP_PER_LAUNCH in reachedKinds ->
            "app-launch|$packageName|$processSessionId"
        else -> null
    }
}

object SharedCooldownPolicy {
    const val MAX_HANDLED_INCIDENTS = 64

    fun claim(
        existingRecord: SharedCooldownRecord,
        handledIncidentIds: List<String>,
        incidentId: String,
        sourcePackage: String,
        occurredAtMillis: Long,
        durationMillis: Long,
        nowMillis: Long,
        nowElapsedMillis: Long = 0L,
        nowBootCount: Int = -1,
    ): SharedCooldownClaim {
        val handled = handledIncidentIds
            .asSequence()
            .filter(String::isNotBlank)
            .distinct()
            .toList()
            .takeLast(MAX_HANDLED_INCIDENTS)
            .toMutableList()
        if (handled.any { equivalentIncident(it, incidentId) }) {
            return SharedCooldownClaim(
                SharedCooldownClaimStatus.ALREADY_HANDLED,
                existingRecord,
                handled,
            )
        }
        appendBounded(handled, incidentId)
        if (durationMillis <= 0L) {
            return SharedCooldownClaim(
                SharedCooldownClaimStatus.HANDLED_WITHOUT_COOLDOWN,
                SharedCooldownRecord(),
                handled,
            )
        }
        val activeRemaining = remainingMillisDual(existingRecord, nowMillis, nowElapsedMillis, nowBootCount)
        if (activeRemaining > 0L) {
            return SharedCooldownClaim(
                SharedCooldownClaimStatus.ABSORBED_BY_ACTIVE,
                existingRecord,
                handled,
            )
        }
        val safeStart = occurredAtMillis.coerceIn(
            (nowMillis - durationMillis).coerceAtLeast(0L),
            nowMillis,
        )
        val safeEnd = safeAdd(safeStart, durationMillis)
        val record = if (safeEnd > nowMillis) {
            SharedCooldownRecord(
                startedAtMillis = safeStart,
                endsAtMillis = safeEnd,
                incidentId = incidentId,
                sourcePackage = sourcePackage,
                bootCount = nowBootCount,
                validatedBootCount = nowBootCount,
                startedAtElapsedMillis = nowElapsedMillis,
                endsAtElapsedMillis = if (nowElapsedMillis > 0L) {
                    safeAdd(nowElapsedMillis, safeEnd - nowMillis)
                } else {
                    0L
                },
            )
        } else {
            SharedCooldownRecord()
        }
        return SharedCooldownClaim(
            if (record.endsAtMillis > nowMillis) {
                SharedCooldownClaimStatus.STARTED
            } else {
                SharedCooldownClaimStatus.HANDLED_WITHOUT_COOLDOWN
            },
            record,
            handled,
        )
    }

    fun remainingMillis(record: SharedCooldownRecord, nowMillis: Long): Long =
        (record.endsAtMillis - nowMillis).coerceAtLeast(0L)

    /** Uses the monotonic clock while it is trustworthy, and the wall clock as a bounded check. */
    fun remainingMillisDual(
        record: SharedCooldownRecord,
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        nowBootCount: Int = record.validatedBootCount,
    ): Long {
        val duration = (record.endsAtMillis - record.startedAtMillis.coerceAtLeast(0L)).coerceAtLeast(0L)
        val wallRemaining = (record.endsAtMillis - nowWallMillis.coerceAtLeast(0L)).coerceIn(0L, duration)
        // An unavailable boot identity must never validate an old monotonic timestamp, but it
        // must not turn a decaying deadline into a permanent full-length one either: without a
        // boot identity the wall clock is the only evidence left, and it decays with time.
        if (nowBootCount < 0) return wallRemaining
        if (record.endsAtMillis <= 0L) return 0L
        val elapsedRemaining = if (
            record.bootCount >= 0 && record.bootCount == nowBootCount &&
            record.startedAtElapsedMillis >= 0L &&
            record.endsAtElapsedMillis >= record.startedAtElapsedMillis &&
            nowElapsedMillis >= record.startedAtElapsedMillis
        ) {
            (record.endsAtElapsedMillis - nowElapsedMillis).coerceAtLeast(0L)
        } else {
            wallRemaining
        }
        // Wall-clock changes cannot shorten or extend a valid monotonic deadline.
        return elapsedRemaining
    }

    /** Persist the returned value before exposing it to callers. Wall fields retain incident time. */
    fun rebase(record: SharedCooldownRecord, nowWallMillis: Long, nowElapsedMillis: Long,
        nowBootCount: Int): SharedCooldownRecord {
        if (record.endsAtMillis <= 0L) return record
        // Unknown boot identity is a degraded environment, not a corrupt record. Keep the wall
        // deadline untouched (validatedBootCount = -1) and never re-anchor a fresh full window
        // from `now`: that would restart the cooldown on every open.
        if (nowBootCount < 0) return record.copy(validatedBootCount = -1)
        if (record.bootCount == nowBootCount && record.startedAtElapsedMillis >= 0L &&
            record.endsAtElapsedMillis >= record.startedAtElapsedMillis &&
            nowElapsedMillis >= record.startedAtElapsedMillis) return record.copy(validatedBootCount = nowBootCount)
        val remaining = remainingMillisDual(record, nowWallMillis, nowElapsedMillis, nowBootCount)
        return record.copy(startedAtElapsedMillis = nowElapsedMillis,
            endsAtElapsedMillis = safeAdd(nowElapsedMillis, remaining), bootCount = nowBootCount,
            validatedBootCount = nowBootCount)
    }

    fun wallAndElapsedAreConsistent(
        record: SharedCooldownRecord,
        nowWallMillis: Long,
        nowElapsedMillis: Long,
    ): Boolean {
        if (record.startedAtElapsedMillis <= 0L || record.endsAtElapsedMillis <= 0L) return true
        val elapsed = (nowElapsedMillis - record.startedAtElapsedMillis).coerceAtLeast(0L)
        val wall = (nowWallMillis - record.startedAtMillis).coerceAtLeast(0L)
        return kotlin.math.abs(elapsed - wall) <= CLOCK_SKEW_TOLERANCE_MILLIS
    }

    private fun appendBounded(target: MutableList<String>, incidentId: String) {
        target.remove(incidentId)
        target.add(incidentId)
        while (target.size > MAX_HANDLED_INCIDENTS) target.removeAt(0)
    }

    /** Ids written by older builds carry the rule/group version as a numeric third field. */
    private fun normalizeIncidentId(incidentId: String): String {
        val parts = incidentId.split('|')
        if (parts.size != 4 || parts[2].toLongOrNull() == null) return incidentId
        return "${parts[0]}|${parts[1]}|${parts[3]}"
    }

    /** Stable ids are bound to a package/group; numeric positions cannot match other incidents. */
    fun usesStableIdentity(incidentId: String): Boolean = incidentId.split('|').size == 3

    /** Exact old-format prefix only; never wildcard the trailing day/session token. */
    fun legacyIncidentLike(incidentId: String): String {
        val parts = incidentId.split('|')
        return if (parts.size == 3) "${parts[0]}|${parts[1]}|%|${parts[2]}" else incidentId
    }

    /**
     * Old ids carried the rule version as an extra segment (`prefix|subject|version|token`).
     * Treating such a row as the same incident keeps a handled quota from arming a fresh
     * full-length cooldown after the app starts writing version-free ids.
     */
    private fun equivalentIncident(stored: String, current: String): Boolean {
        if (stored == current) return true
        val storedParts = stored.split('|')
        val currentParts = current.split('|')
        if (storedParts.size == currentParts.size) return false
        val longer = if (storedParts.size > currentParts.size) storedParts else currentParts
        val shorter = if (storedParts.size > currentParts.size) currentParts else storedParts
        if (longer.size != shorter.size + 1 || shorter.size != 3) return false
        return longer[0] == shorter[0] && longer[1] == shorter[1] &&
            longer[longer.lastIndex] == shorter[shorter.lastIndex]
    }

    private fun safeAdd(left: Long, right: Long): Long =
        if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right

    private const val CLOCK_SKEW_TOLERANCE_MILLIS = 5_000L
}
