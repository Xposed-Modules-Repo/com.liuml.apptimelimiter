package com.liuml.apptimelimiter.statistics

import android.content.Context
import android.content.SharedPreferences
import com.liuml.apptimelimiter.core.AppUsagePolicy
import com.liuml.apptimelimiter.core.MirrorUsagePolicy
import com.liuml.apptimelimiter.core.UsageMilestonePolicy
import java.time.LocalDate

data class AppUsageSummary(
    val packageName: String,
    val durationMillis: Long,
    val launchCount: Int,
    val limitHitCount: Int,
    val lastUsedAtMillis: Long,
    val lastHookEventAtMillis: Long = 0L,
    val hookVersionCode: Int = 0,
    val hookModeGeneration: Long = 0L,
    val reminderCount: Int = 0,
    val parentUnlockCount: Int = 0,
    val extensionCount: Int = 0,
    val displaySources: StatisticsAppSources? = null,
)

internal data class ControlUsageMeasurement(
    val durationMillis: Long,
    val measuredAtMillis: Long,
    val launchCount: Int,
)

class UsageStatsRepository internal constructor(
    private val prefs: SharedPreferences,
    private val localToday: () -> LocalDate,
    private val wallMillis: () -> Long,
    private val refreshUsageProjection: () -> Unit = {},
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        { LocalDate.now() },
        { System.currentTimeMillis() },
        { com.liuml.apptimelimiter.data.RuleRepository(context.applicationContext).refreshUsageProjection() },
    )

    // SharedPreferences changes its in-memory map even when commit fails. Never acknowledge
    // that speculative state, including through a newly constructed repository in this process.
    private fun SharedPreferences.Editor.durableCommit(): Boolean {
        if (prefs in FAILED_STORES) return false
        val success = runCatching { commit() }.getOrDefault(false)
        if (!success) FAILED_STORES.add(prefs)
        return success
    }

    private fun prepareLedger(): Boolean {
        if (prefs in FAILED_STORES) return false
        val today = localToday()
        val floor = StatisticsLedgerPolicy.floor(prefs.getLong(KEY_FLOOR, Long.MIN_VALUE), today)
        val editor = prefs.edit()
        var changed = false
        if (!prefs.getBoolean(KEY_LEDGER_READY, false)) {
            editor.putBoolean(KEY_LEDGER_READY, true)
            changed = true
        }
        // Keep the old bounded set as an immutable compatibility shard. Missing/evicted IDs
        // cannot be distinguished from genuinely new requests: accept them and deduplicate
        // subsequent retries in the durable ledger. Never freeze an entire upgrade day.
        if (prefs.contains(KEY_LEGACY_THROUGH)) {
            editor.remove(KEY_LEGACY_THROUGH) // Also repair an already-initialized draft store.
            changed = true
        }
        if (prefs.contains("processed_events") && !prefs.contains(KEY_LEGACY_LAST_DAY)) {
            editor.putLong(KEY_LEGACY_LAST_DAY, today.plusDays(1).toEpochDay())
            changed = true
        }
        if (prefs.contains(KEY_LEGACY_LAST_DAY) && floor > prefs.getLong(KEY_LEGACY_LAST_DAY, Long.MAX_VALUE)) {
            editor.remove("processed_events").remove(KEY_LEGACY_LAST_DAY)
            changed = true
        }
        if (floor != prefs.getLong(KEY_FLOOR, Long.MIN_VALUE)) {
            editor.putLong(KEY_FLOOR, floor)
            prefs.all.keys.filter {
                it.startsWith(EVENTS_PREFIX) || it.startsWith(RESERVATIONS_PREFIX) ||
                    it.startsWith(ORDINARY_WATERMARK_PREFIX)
            }
                .forEach { key ->
                    val epoch = key.substringAfterLast('.').toLongOrNull()
                    if (epoch != null && epoch < floor) editor.remove(key)
                }
            prefs.all.keys.filter { it.startsWith(LEGACY_LIMIT_OWNERS_PREFIX) }
                .forEach { key ->
                    val day = runCatching { LocalDate.parse(key.removePrefix(LEGACY_LIMIT_OWNERS_PREFIX)) }.getOrNull()
                    if (day == null || day.isBefore(today.minusDays(1))) editor.remove(key)
                }
            prefs.all.keys.filter { it.startsWith(CONTROL_USAGE_PREFIX) || it.startsWith(CONTROL_PIN_PREFIX) }
                .forEach { key ->
                    val day = key.substringAfter('.').substringBefore('.')
                    val epoch = runCatching { LocalDate.parse(day).toEpochDay() }.getOrNull()
                    if (epoch != null && epoch < floor) editor.remove(key)
                }
            changed = true
        }
        return !changed || editor.durableCommit()
    }

    private fun acceptsNew(day: String): Boolean = StatisticsLedgerPolicy.accepts(
        LocalDate.parse(day), localToday(), prefs.getLong(KEY_FLOOR, Long.MIN_VALUE),
    )

    private fun eventsKey(day: String) = EVENTS_PREFIX + LocalDate.parse(day).toEpochDay()
    private fun reservationsKey(day: String) = RESERVATIONS_PREFIX + LocalDate.parse(day).toEpochDay()

    init {
        recoverPendingWrite()
    }

    internal fun recordUsageBatch(
        packageName: String,
        dayToken: String,
        stream: String,
        sequence: Long,
        durationMillis: Long,
        launchIncrement: Int,
        limitHitIncrement: Int,
        reminderIncrement: Int,
    ): UsageReportStreamPolicy.Result {
        val day = dayToken.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (packageName.isBlank() || packageName.length > 255 || day == null ||
            !UsageReportStreamPolicy.validStream(stream) || sequence < 1L
        ) return UsageReportStreamPolicy.Result(UsageReportStreamPolicy.Status.INVALID)
        val result = synchronized(LOCK) {
            if (!recoverPendingWrite()) return@synchronized UsageReportStreamPolicy.Result(UsageReportStreamPolicy.Status.RETRY)
            val floor = prefs.getLong(KEY_FLOOR, Long.MIN_VALUE)
            if (day.toEpochDay() < floor) {
                return@synchronized UsageReportStreamPolicy.Result(UsageReportStreamPolicy.Status.EXPIRED, floor)
            }
            if (!acceptsNew(day.toString())) {
                return@synchronized UsageReportStreamPolicy.Result(UsageReportStreamPolicy.Status.RETRY, floor)
            }
            val watermarkKey = "$ORDINARY_WATERMARK_PREFIX$packageName.${day.toEpochDay()}"
            val entries = prefs.getStringSet(watermarkKey, emptySet()).orEmpty()
            val admission = UsageReportStreamPolicy.admit(entries, stream, sequence)
            val updated = admission.updated
                ?: return@synchronized UsageReportStreamPolicy.Result(admission.status, floor)
            // A single durable commit writes both the usage row and the sequence watermark.
            // On storage failure the client still owns the original immutable batch.
            val applied = applyRecord(
                packageName, durationMillis, launchIncrement, limitHitIncrement,
                0, 0L, day.toString(), normalizedEventId = null,
                reminderIncrement = reminderIncrement, clearPending = false,
                ordinaryWatermark = watermarkKey to updated,
            )
            UsageReportStreamPolicy.Result(
                if (applied) UsageReportStreamPolicy.Status.APPLIED else UsageReportStreamPolicy.Status.RETRY,
                floor,
            )
        }
        if (result.status == UsageReportStreamPolicy.Status.APPLIED && durationMillis > 0L &&
            day == localToday()
        ) refreshProjectionAfterUsage()
        return result
    }

    fun record(
        packageName: String,
        durationMillis: Long,
        launchIncrement: Int,
        limitHitIncrement: Int,
        hookVersionCode: Int,
        hookModeGeneration: Long = 0L,
        dayToken: String? = null,
        eventId: String? = null,
        reminderIncrement: Int = 0,
        parentUnlockIncrement: Int = 0,
        extensionIncrement: Int = 0,
        requireNewEvent: Boolean = false,
    ): Boolean {
        if (packageName.isBlank() || packageName.length > 255) return false
        val day = normalizedUsageDayToken(dayToken, localToday()) ?: return false
        if (eventId != null && !StatisticsEventIdentity.isValid(eventId)) return false
        val applied = synchronized(LOCK) {
            if (!recoverPendingWrite()) return false
            val normalizedEventId = eventId?.trim()?.takeIf { it.isNotEmpty() && it.length <= 160 }
            if (normalizedEventId != null && isProcessed(day, packageName, normalizedEventId)) {
                return !requireNewEvent
            }
            if (!acceptsNew(day)) return false
            if (normalizedEventId != null && !StatisticsLedgerPolicy.canInsert(
                    prefs.getStringSet(eventsKey(day), emptySet()).orEmpty().size, false,
                    StatisticsLedgerPolicy.MAX_EVENTS_PER_DAY)) return false
            // Stage the complete provider request first. If this process is killed after the
            // stage commit, the next provider instance replays it before serving new requests.
            if (!stagePendingWrite(day, packageName, durationMillis, launchIncrement, limitHitIncrement,
                    hookVersionCode, hookModeGeneration, normalizedEventId, reminderIncrement,
                    parentUnlockIncrement, extensionIncrement)) return false
            applyRecord(
                packageName = packageName,
                durationMillis = durationMillis,
                launchIncrement = launchIncrement,
                limitHitIncrement = limitHitIncrement,
                hookVersionCode = hookVersionCode,
                hookModeGeneration = hookModeGeneration,
                day = day,
                normalizedEventId = normalizedEventId,
                reminderIncrement = reminderIncrement,
                parentUnlockIncrement = parentUnlockIncrement,
                extensionIncrement = extensionIncrement,
                clearPending = true,
            )
        }
        // Rule storage can read the statistics ledger while refreshing the mirror. Release the
        // ledger lock before taking the rule storage lock. The refresh reads the latest totals.
        if (applied && durationMillis > 0L && day == localToday().toString()) {
            refreshProjectionAfterUsage()
        }
        return applied
    }

    private fun refreshProjectionAfterUsage() {
        runCatching { refreshUsageProjection() }.onFailure { failure ->
            android.util.Log.w(
                "UsageStatsRepository",
                "USAGE_PROJECTION_TRIGGER_FAILED=${failure.javaClass.simpleName}",
            )
        }
    }

    internal fun recordOrdinaryQuotaHit(
        packageName: String,
        day: LocalDate,
        incidentId: String,
        groupMembers: Set<String>,
    ): OrdinaryQuotaHitResult = synchronized(LOCK) {
        val kind = incidentId.substringBefore('|')
        val shared = kind == "group-daily" || kind == "group-launch"
        val perLaunch = kind == "group-launch" || kind == "app-launch"
        val dayToken = day.toString()
        if (packageName.isBlank() || packageName.length > 255 || incidentId.isBlank() ||
            normalizedUsageDayToken(dayToken, localToday()) == null || !recoverPendingWrite()
        ) return@synchronized OrdinaryQuotaHitResult.FAILED

        // The stats row belongs to the first blocked package, while group identity is shared.
        val owner = if (shared) ORDINARY_GROUP_QUOTA_OWNER else packageName
        val eventId = StatisticsEventIdentity.transport("nonroot-quota:$incidentId")
        val days = if (perLaunch) listOf(dayToken, day.minusDays(1).toString()) else listOf(dayToken)
        if (days.any { isProcessed(it, owner, eventId) }) {
            return@synchronized OrdinaryQuotaHitResult.ALREADY_RECORDED
        }
        // Match D6 ledger IDs so an already counted hit is not counted on upgrade. Include
        // former members with a positive row, since membership can change before upgrade.
        for (candidateDay in days) {
            val oldPackages = if (shared) {
                val prefix = "$candidateDay."
                val former = prefs.all.asSequence()
                    .filter { (key, value) -> key.startsWith(prefix) && key.endsWith(".limit_hits") &&
                        (value as? Int ?: 0) > 0 }
                    .map { (key, _) -> key.removePrefix(prefix).removeSuffix(".limit_hits") }
                val retained = prefs.getStringSet("$LEGACY_LIMIT_OWNERS_PREFIX$candidateDay", emptySet()).orEmpty()
                sequenceOf(packageName) + groupMembers.asSequence() + retained.asSequence() + former
            } else sequenceOf(packageName)
            if (oldPackages.distinct().any {
                isProcessed(candidateDay, it, "nonroot-limit:${it.take(80)}:$incidentId")
            }) return@synchronized OrdinaryQuotaHitResult.ALREADY_RECORDED
        }

        if (!StatisticsEventIdentity.isValid(eventId) || !acceptsNew(dayToken) ||
            !StatisticsLedgerPolicy.canInsert(
                prefs.getStringSet(eventsKey(dayToken), emptySet()).orEmpty().size, false,
                StatisticsLedgerPolicy.MAX_EVENTS_PER_DAY,
            ) || !stagePendingWrite(
                dayToken, packageName, 0L, 0, 1, 0, 0L, eventId, 0, 0, 0,
                eventOwner = owner,
                tallyOnly = true,
            )
        ) return@synchronized OrdinaryQuotaHitResult.FAILED
        val applied = applyRecord(
            packageName = packageName,
            durationMillis = 0L,
            launchIncrement = 0,
            limitHitIncrement = 1,
            hookVersionCode = 0,
            hookModeGeneration = 0L,
            day = dayToken,
            normalizedEventId = eventId,
            clearPending = true,
            eventOwner = owner,
            tallyOnly = true,
        )
        if (applied) OrdinaryQuotaHitResult.RECORDED else OrdinaryQuotaHitResult.FAILED
    }

    private fun applyRecord(
        packageName: String,
        durationMillis: Long,
        launchIncrement: Int,
        limitHitIncrement: Int,
        hookVersionCode: Int,
        hookModeGeneration: Long,
        day: String,
        normalizedEventId: String?,
        reminderIncrement: Int = 0,
        parentUnlockIncrement: Int = 0,
        extensionIncrement: Int = 0,
        clearPending: Boolean,
        eventOwner: String = packageName,
        tallyOnly: Boolean = false,
        ordinaryWatermark: Pair<String, Set<String>>? = null,
    ): Boolean {
            val processedEventsKey = eventsKey(day)
            val processedEvents = prefs.getStringSet(processedEventsKey, emptySet()).orEmpty().toMutableSet()
            if (normalizedEventId != null && isProcessed(day, eventOwner, normalizedEventId)) {
                return !clearPending || prefs.edit().putBoolean(KEY_PENDING, false).durableCommit()
            }
            if (!acceptsNew(day)) {
                // An expired pending increment must never be replayed.
                return clearPending && prefs.edit().putBoolean(KEY_PENDING, false).durableCommit()
            }
            if (normalizedEventId != null && processedEvents.size >= StatisticsLedgerPolicy.MAX_EVENTS_PER_DAY) return false
            val prefix = "$day.$packageName."
            // ContentProvider calls can cold-start this process for a single short write.
            // Commit synchronously so Android cannot kill the process before apply() flushes it.
            val editor = prefs.edit()
                .putLong(
                    "${prefix}duration_ms",
                    safeAdd(
                        prefs.getLong("${prefix}duration_ms", 0L).coerceAtLeast(0L),
                        durationMillis.coerceAtLeast(0L),
                    ),
                )
                .putInt(
                    "${prefix}launches",
                    safeAdd(
                        prefs.getInt("${prefix}launches", 0).coerceAtLeast(0),
                        launchIncrement.coerceAtLeast(0),
                    ),
                )
                .putInt(
                    "${prefix}limit_hits",
                    safeAdd(
                        prefs.getInt("${prefix}limit_hits", 0).coerceAtLeast(0),
                        limitHitIncrement.coerceAtLeast(0),
                    ),
                )
                .putInt(
                    "${prefix}reminders",
                    safeAdd(prefs.getInt("${prefix}reminders", 0).coerceAtLeast(0), reminderIncrement.coerceAtLeast(0)),
                )
                .putInt(
                    "${prefix}parent_unlocks",
                    safeAdd(prefs.getInt("${prefix}parent_unlocks", 0).coerceAtLeast(0), parentUnlockIncrement.coerceAtLeast(0)),
                )
                .putInt(
                    "${prefix}extensions",
                    safeAdd(prefs.getInt("${prefix}extensions", 0).coerceAtLeast(0), extensionIncrement.coerceAtLeast(0)),
                )
            if (!tallyOnly) editor.putLong("${prefix}last_used_at", wallMillis())
            if (hookVersionCode > 0) {
                editor
                    .putLong("heartbeat.$packageName", wallMillis())
                    .putInt("hook_version.$packageName", hookVersionCode)
                    .putLong(
                        "hook_mode_generation.$packageName",
                        hookModeGeneration.coerceAtLeast(0L),
                    )
            }
            if (normalizedEventId != null) {
                processedEvents += StatisticsLedgerPolicy.identity(day, eventOwner, normalizedEventId)
                editor.putStringSet(processedEventsKey, processedEvents)
            }
            if (clearPending) editor.putBoolean(KEY_PENDING, false)
            ordinaryWatermark?.let { (key, streams) -> editor.putStringSet(key, streams) }
            return editor.durableCommit()
    }

    private fun stagePendingWrite(
        day: String,
        packageName: String,
        durationMillis: Long,
        launchIncrement: Int,
        limitHitIncrement: Int,
        hookVersionCode: Int,
        hookModeGeneration: Long,
        eventId: String?,
        reminderIncrement: Int,
        parentUnlockIncrement: Int,
        extensionIncrement: Int,
        eventOwner: String? = null,
        tallyOnly: Boolean = false,
    ): Boolean = prefs.edit()
        .putBoolean(KEY_PENDING, true)
        .putString(KEY_PENDING_DAY, day)
        .putString(KEY_PENDING_PACKAGE, packageName)
        .putLong(KEY_PENDING_DURATION, durationMillis.coerceAtLeast(0L))
        .putInt(KEY_PENDING_LAUNCHES, launchIncrement.coerceAtLeast(0))
        .putInt(KEY_PENDING_LIMIT_HITS, limitHitIncrement.coerceAtLeast(0))
        .putInt(KEY_PENDING_REMINDERS, reminderIncrement.coerceAtLeast(0))
        .putInt(KEY_PENDING_PARENT_UNLOCKS, parentUnlockIncrement.coerceAtLeast(0))
        .putInt(KEY_PENDING_EXTENSIONS, extensionIncrement.coerceAtLeast(0))
        .putInt(KEY_PENDING_HOOK_VERSION, hookVersionCode.coerceAtLeast(0))
        .putLong(KEY_PENDING_MODE_GENERATION, hookModeGeneration.coerceAtLeast(0L))
        .putString(KEY_PENDING_EVENT_ID, eventId)
        .putString(KEY_PENDING_EVENT_OWNER, eventOwner)
        .putBoolean(KEY_PENDING_TALLY_ONLY, tallyOnly)
        .durableCommit()

    private fun isProcessed(day: String, packageName: String, eventId: String): Boolean {
        val processed = if (LocalDate.parse(day).toEpochDay() <= prefs.getLong(KEY_LEGACY_LAST_DAY, Long.MIN_VALUE))
            prefs.getStringSet("processed_events", emptySet()).orEmpty() else emptySet()
        // Recognize legacy unscoped records during upgrade without creating any new ones.
        return eventId in processed || StatisticsEventIdentity.scoped(day, packageName, eventId) in processed ||
            StatisticsLedgerPolicy.identity(day, packageName, eventId) in
            prefs.getStringSet(eventsKey(day), emptySet()).orEmpty()
    }

    private fun legacyReservation(packageName: String, eventId: String): String? {
        val key = "milestone_reservation.$packageName"
        return prefs.getString("$key.owner", null)
            .takeIf { prefs.getString("$key.event", null) == eventId }
    }

    private fun recoverPendingWrite(): Boolean = synchronized(LOCK) {
        if (!prepareLedger()) return@synchronized false
        if (!prefs.getBoolean(KEY_PENDING, false)) return@synchronized true
        val packageName = prefs.getString(KEY_PENDING_PACKAGE, null).orEmpty()
        val day = normalizedUsageDayToken(prefs.getString(KEY_PENDING_DAY, null), localToday())
        if (packageName.isBlank() || day == null) {
            return@synchronized prefs.edit().putBoolean(KEY_PENDING, false).durableCommit()
        }
        applyRecord(
            packageName = packageName,
            durationMillis = prefs.getLong(KEY_PENDING_DURATION, 0L),
            launchIncrement = prefs.getInt(KEY_PENDING_LAUNCHES, 0),
            limitHitIncrement = prefs.getInt(KEY_PENDING_LIMIT_HITS, 0),
            hookVersionCode = prefs.getInt(KEY_PENDING_HOOK_VERSION, 0),
            hookModeGeneration = prefs.getLong(KEY_PENDING_MODE_GENERATION, 0L),
            day = day,
            normalizedEventId = prefs.getString(KEY_PENDING_EVENT_ID, null),
            reminderIncrement = prefs.getInt(KEY_PENDING_REMINDERS, 0),
            parentUnlockIncrement = prefs.getInt(KEY_PENDING_PARENT_UNLOCKS, 0),
            extensionIncrement = prefs.getInt(KEY_PENDING_EXTENSIONS, 0),
            clearPending = true,
            eventOwner = prefs.getString(KEY_PENDING_EVENT_OWNER, null) ?: packageName,
            tallyOnly = prefs.getBoolean(KEY_PENDING_TALLY_ONLY, false),
        )
    }

    /** Unfiltered upgrade-only count, including system and uninstalled packages. */
    fun allParentUnlocksForDay(date: LocalDate): Int = synchronized(LOCK) {
        check(recoverPendingWrite()) { "Statistics storage is unavailable" }
        prefs.all.entries.asSequence()
            .filter { it.key.startsWith("$date.") && it.key.endsWith(".parent_unlocks") }
            .map { (it.value as? Int ?: 0).coerceAtLeast(0) }
            .fold(prefs.getInt("$CONTROL_PIN_PREFIX$date", 0).coerceAtLeast(0), ::safeAdd)
    }

    fun summaryToday(packageName: String): AppUsageSummary {
        return summaryForDay(packageName, localToday())
    }

    fun summaryForDay(packageName: String, date: LocalDate): AppUsageSummary = synchronized(LOCK) {
        check(recoverPendingWrite()) { "Statistics storage is unavailable" }
        val prefix = "$date.$packageName."
        AppUsageSummary(
            packageName = packageName,
            durationMillis = prefs.getLong("${prefix}duration_ms", 0L).coerceAtLeast(0L),
            launchCount = prefs.getInt("${prefix}launches", 0).coerceAtLeast(0),
            limitHitCount = prefs.getInt("${prefix}limit_hits", 0).coerceAtLeast(0),
            lastUsedAtMillis = prefs.getLong("${prefix}last_used_at", 0L).coerceAtLeast(0L),
            lastHookEventAtMillis = if (date == localToday()) prefs.getLong("heartbeat.$packageName", 0L).coerceAtLeast(0L) else 0L,
            hookVersionCode = if (date == localToday()) prefs.getInt("hook_version.$packageName", 0).coerceAtLeast(0) else 0,
            hookModeGeneration = if (date == localToday()) prefs.getLong("hook_mode_generation.$packageName", 0L).coerceAtLeast(0L) else 0L,
            reminderCount = prefs.getInt("${prefix}reminders", 0).coerceAtLeast(0),
            parentUnlockCount = prefs.getInt("${prefix}parent_unlocks", 0).coerceAtLeast(0),
            extensionCount = prefs.getInt("${prefix}extensions", 0).coerceAtLeast(0),
        )
    }

    fun summariesToday(packageNames: Collection<String>): List<AppUsageSummary> =
        packageNames.map(::summaryToday)

    private fun readDurationLocked(shownPrefix: String): Long =
        safeAdd(prefs.getLong("$CONTROL_USAGE_PREFIX${shownPrefix}duration_ms", 0L).coerceAtLeast(0),
            prefs.getLong("${shownPrefix}duration_ms", 0L).coerceAtLeast(0))

    private fun controlUsageLocked(packageName: String, date: LocalDate): ControlUsageMeasurement {
        val shown = "$date.$packageName."
        val retained = "$CONTROL_USAGE_PREFIX$shown"
        fun read(key: String): Long = prefs.getLong(key, 0L).coerceAtLeast(0)
        return ControlUsageMeasurement(
            readDurationLocked(shown),
            // A subsequent real statistics record supersedes the retained timestamp. Clearing
            // does not write a new measurement time, even for a counters-only row.
            if (prefs.contains(shown + "last_used_at")) read(shown + "last_used_at")
            else read(retained + "last_used_at"),
            safeAdd(prefs.getInt(retained + "launches", 0).coerceAtLeast(0),
                prefs.getInt(shown + "launches", 0).coerceAtLeast(0)),
        )
    }

    internal fun controlUsageForDay(packageName: String, date: LocalDate): ControlUsageMeasurement =
        synchronized(LOCK) {
            check(recoverPendingWrite()) { "Statistics storage is unavailable" }
            controlUsageLocked(packageName, date)
        }

    internal fun controlUsageForDay(packageNames: Collection<String>, date: LocalDate): Map<String, ControlUsageMeasurement> =
        synchronized(LOCK) {
            check(recoverPendingWrite()) { "Statistics storage is unavailable" }
            packageNames.associateWith { controlUsageLocked(it, date) }
        }

    internal fun authoritativePersonalDurationForDay(packageName: String, date: LocalDate, systemMillis: Long): Long =
        AppUsagePolicy.authoritativeTotalMillis(systemMillis, controlUsageForDay(packageName, date).durationMillis)

    internal fun controlUsageMirrorEntry(packageName: String, date: LocalDate, nowWallMillis: Long): ControlUsageMeasurement? =
        controlUsageForDay(packageName, date).takeIf {
            val day = date.toString()
            MirrorUsagePolicy.isFresh(day, it.measuredAtMillis, day, nowWallMillis)
        }

    internal fun controlDurationsToday(packageNames: Collection<String>): Map<String, Long> = synchronized(LOCK) {
        check(recoverPendingWrite()) { "Statistics storage is unavailable" }
        val date = localToday()
        packageNames.associateWith { readDurationLocked("$date.$it.") }
    }

    /** Reports persisted positive control evidence only. No row is not measured zero. */
    fun recordedDurationsForDay(packageNames: Collection<String>, date: LocalDate): Map<String, Long> = synchronized(LOCK) {
        check(recoverPendingWrite()) { "Statistics storage is unavailable" }
        packageNames.mapNotNull { pkg ->
            runCatching { readDurationLocked("$date.$pkg.") }.getOrNull()
                ?.takeIf { it > 0L }?.let { pkg to it }
        }.toMap()
    }

    fun summariesForDay(packageNames: Collection<String>, date: LocalDate): List<AppUsageSummary> =
        packageNames.map { summaryForDay(it, date) }

    fun summariesBetween(
        startDate: LocalDate,
        endDate: LocalDate,
        packageNames: Collection<String>,
    ): Map<LocalDate, List<AppUsageSummary>> {
        if (packageNames.isEmpty() || endDate.isBefore(startDate)) return emptyMap()
        return generateSequence(startDate) { it.plusDays(1L).takeIf { day -> !day.isAfter(endDate) } }
            .associateWith { date -> summariesForDay(packageNames, date) }
    }

    fun recordReminderEvent(packageName: String, day: LocalDate, eventId: String): Boolean =
        record(packageName, 0L, 0, 0, 0, dayToken = day.toString(), eventId = "reminder:$eventId", reminderIncrement = 1)

    /** At-most-once display attempt: durable reservation survives death, timeout and reboot.
     * Only an explicit confirm counts a display. Cancel leaves a tombstone too: a caller
     * cannot prove that nothing reached the screen before dying or losing its response.
     */
    @Suppress("UNUSED_PARAMETER")
    fun reserveUsageMilestone(packageName: String, day: LocalDate, index: Int,
        owner: String, phase: String, nowElapsed: Long): Boolean = synchronized(LOCK) {
        if (packageName.isBlank() || packageName.length > 255 ||
            !UsageMilestonePolicy.isValidMilestoneIndex(index) || owner.isBlank() || owner.length > 160 ||
            !recoverPendingWrite()) return@synchronized false
        val eventId = UsageMilestonePolicy.eventId(packageName, day.toString(), index)
        val key = reservationsKey(day.toString())
        val reservations = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        val identity = StatisticsLedgerPolicy.identity(day.toString(), packageName, eventId)
        val reservation = "$identity:${StatisticsLedgerPolicy.digest(owner)}"
        when (phase) {
            "reserve" -> {
                if (!acceptsNew(day.toString())) return@synchronized false
                if (isProcessed(day.toString(), packageName, eventId)) return@synchronized false
                if (legacyReservation(packageName, eventId) != null) return@synchronized false
                if (reservations.any { it.startsWith("$identity:") } ||
                    reservations.size >= StatisticsLedgerPolicy.MAX_RESERVATIONS_PER_DAY) return@synchronized false
                reservations.add(reservation)
                prefs.edit().putStringSet(key, reservations).durableCommit()
            }
            "confirm", "cancel" -> {
                if (reservation !in reservations && legacyReservation(packageName, eventId) != owner) return@synchronized false
                if (phase == "cancel") return@synchronized true
                record(packageName, 0, 0, 0, 0,
                    dayToken = day.toString(), eventId = eventId, reminderIncrement = 1)
            }
            else -> false
        }
    }

    fun claimUsageMilestoneReminder(
        packageName: String,
        day: LocalDate,
        milestoneIndex: Int,
    ): Boolean = synchronized(LOCK) {
        if (!UsageMilestonePolicy.isValidMilestoneIndex(milestoneIndex) || !recoverPendingWrite()) return@synchronized false
        val eventId = UsageMilestonePolicy.eventId(packageName, day.toString(), milestoneIndex)
        val identity = StatisticsLedgerPolicy.identity(day.toString(), packageName, eventId)
        if (legacyReservation(packageName, eventId) != null) return@synchronized false
        // Older callers must not bypass a new caller's unconfirmed reservation.
        if (prefs.getStringSet(reservationsKey(day.toString()), emptySet()).orEmpty()
                .any { it.startsWith("$identity:") }) return@synchronized false
        record(
            packageName = packageName,
            durationMillis = 0L,
            launchIncrement = 0,
            limitHitIncrement = 0,
            hookVersionCode = 0,
            dayToken = day.toString(),
            eventId = eventId,
            reminderIncrement = 1,
            requireNewEvent = true,
        )
    }

    fun recordParentUnlockEvent(packageName: String, day: LocalDate, eventId: String): Boolean =
        record(packageName, 0L, 0, 0, 0, dayToken = day.toString(), eventId = "unlock:$eventId", parentUnlockIncrement = 1)

    fun recordExtensionEvent(packageName: String, day: LocalDate, eventId: String): Boolean =
        record(packageName, 0L, 0, 0, 0, dayToken = day.toString(), eventId = "extension:$eventId", extensionIncrement = 1)

    fun totalToday(packageNames: Collection<String>): Long =
        packageNames.fold(0L) { total, packageName ->
            safeAdd(total, summaryToday(packageName).durationMillis)
        }

    fun verifiedHookPackages(
        packageNames: Collection<String>,
        minimumVersionCode: Int,
    ): Set<String> = packageNames.filterTo(mutableSetOf()) { packageName ->
        prefs.getLong("heartbeat.$packageName", 0L) > 0L &&
            prefs.getInt("hook_version.$packageName", 0) >= minimumVersionCode
    }

    fun hookHeartbeatMillis(packageName: String): Long =
        prefs.getLong("heartbeat.$packageName", 0L).coerceAtLeast(0L)

    fun recordHookHeartbeat(
        packageName: String,
        hookVersionCode: Int,
        hookModeGeneration: Long,
        preserveNewerGeneration: Boolean = false,
    ): Boolean {
        if (packageName.isBlank() || hookVersionCode <= 0) return false
        return synchronized(LOCK) {
            if (!recoverPendingWrite()) return@synchronized false
            if (preserveNewerGeneration && hookModeGeneration < prefs.getLong("hook_mode_generation.$packageName", 0L)) {
                return@synchronized false
            }
            prefs.edit()
                .putLong("heartbeat.$packageName", wallMillis())
                .putInt("hook_version.$packageName", hookVersionCode)
                .putLong(
                    "hook_mode_generation.$packageName",
                    hookModeGeneration.coerceAtLeast(0L),
                )
                .durableCommit()
        }
    }

    fun clearDisplayHistory() = synchronized(LOCK) {
        // Hold the same lock from replay through the clear commit. Otherwise a staged event
        // can be replayed after the clear or lose the control usage it already contributed.
        check(recoverPendingWrite()) { "Statistics clear failed" }
        val today = localToday()
        val editor = prefs.edit()
        val retainedPackages = linkedSetOf<Pair<LocalDate, String>>()
        val pinSeeds = linkedMapOf<LocalDate, Int>()
        val legacyLimitOwners = linkedMapOf<LocalDate, MutableSet<String>>()
        val lastAcceptedDay = today.plusDays(MAX_FUTURE_DAYS)
        for ((key, value) in prefs.all) {
            val match = DISPLAY_KEY.matchEntire(key) ?: continue
            val (dayToken, packageName, field) = match.destructured
            val day = runCatching { LocalDate.parse(dayToken) }.getOrNull() ?: continue
            editor.remove(key)
            // Cleared positive rows can name former members for exact legacy ledger lookups.
            // Retain package names only, never amounts or proof inferred from a name alone.
            if (field == "limit_hits" && (value as? Int ?: 0) > 0 &&
                !day.isBefore(today.minusDays(1)) && !day.isAfter(lastAcceptedDay)
            ) legacyLimitOwners.getOrPut(day) { linkedSetOf() }.add(packageName)
            // Record accepts a one-day future skew. Preserve that positive evidence under its
            // own day rather than mixing it into today's quota or losing it at tomorrow's read.
            if (day < today || day > lastAcceptedDay) continue
            when (field) {
                "duration_ms", "last_used_at", "launches" -> retainedPackages.add(day to packageName)
                "parent_unlocks" -> {
                    val old = pinSeeds[day] ?: prefs.getInt("$CONTROL_PIN_PREFIX$day", 0).coerceAtLeast(0)
                    pinSeeds[day] = safeAdd(old, (value as? Int ?: 0).coerceAtLeast(0))
                }
            }
        }
        for ((day, packageName) in retainedPackages) {
            val usage = controlUsageLocked(packageName, day)
            val key = "$CONTROL_USAGE_PREFIX$day.$packageName."
            editor.putLong(key + "duration_ms", usage.durationMillis)
            editor.putLong(key + "last_used_at", usage.measuredAtMillis)
            editor.putInt(key + "launches", usage.launchCount)
        }
        for ((day, observed) in legacyLimitOwners) {
            val key = "$LEGACY_LIMIT_OWNERS_PREFIX$day"
            val existing = prefs.getStringSet(key, emptySet()).orEmpty()
            val bounded = (existing.asSequence().sorted() + observed.asSequence().sorted())
                .distinct().take(StatisticsLedgerPolicy.MAX_EVENTS_PER_DAY).toSet()
            editor.putStringSet(key, bounded)
        }
        for ((day, seed) in pinSeeds) if (seed > 0) editor.putInt("$CONTROL_PIN_PREFIX$day", seed)
        check(editor.durableCommit()) { "Statistics clear failed" }
    }

    private companion object {
        const val PREFS_NAME = "usage_statistics"
        const val ORDINARY_WATERMARK_PREFIX = "ordinary_usage_watermark."
        const val CONTROL_USAGE_PREFIX = "control_usage."
        const val CONTROL_PIN_PREFIX = "control_pin_seed."
        const val LEGACY_LIMIT_OWNERS_PREFIX = "legacy_limit_owners."
        private val DISPLAY_KEY = Regex(
            """(\d{4}-\d{2}-\d{2})\.(.{1,255})\.(duration_ms|launches|limit_hits|last_used_at|reminders|parent_unlocks|extensions)""",
        )
        const val EVENTS_PREFIX = "event_ledger."
        const val RESERVATIONS_PREFIX = "reminder_ledger."
        const val KEY_LEDGER_READY = "event_ledger_ready"
        const val KEY_FLOOR = "event_ledger_floor"
        const val KEY_LEGACY_THROUGH = "event_ledger_legacy_through"
        const val KEY_LEGACY_LAST_DAY = "event_ledger_legacy_last_day"
        val FAILED_STORES = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<SharedPreferences, Boolean>(),
        )
        val LOCK = Any()
        const val KEY_PENDING = "provider_outbox_pending"
        const val KEY_PENDING_DAY = "provider_outbox_day"
        const val KEY_PENDING_PACKAGE = "provider_outbox_package"
        const val KEY_PENDING_DURATION = "provider_outbox_duration"
        const val KEY_PENDING_LAUNCHES = "provider_outbox_launches"
        const val KEY_PENDING_LIMIT_HITS = "provider_outbox_limit_hits"
        const val KEY_PENDING_REMINDERS = "provider_outbox_reminders"
        const val KEY_PENDING_PARENT_UNLOCKS = "provider_outbox_parent_unlocks"
        const val KEY_PENDING_EXTENSIONS = "provider_outbox_extensions"
        const val KEY_PENDING_HOOK_VERSION = "provider_outbox_hook_version"
        const val KEY_PENDING_MODE_GENERATION = "provider_outbox_mode_generation"
        const val KEY_PENDING_EVENT_ID = "provider_outbox_event_id"
        const val KEY_PENDING_EVENT_OWNER = "provider_outbox_event_owner"
        const val KEY_PENDING_TALLY_ONLY = "provider_outbox_tally_only"
        // Outside the Android package namespace, used only by the local ordinary quota writer.
        const val ORDINARY_GROUP_QUOTA_OWNER = "#nonroot-group-quota"
    }
}

private fun safeAdd(current: Long, increment: Long): Long =
    if (increment > Long.MAX_VALUE - current) Long.MAX_VALUE else current + increment

private fun safeAdd(current: Int, increment: Int): Int =
    if (increment > Int.MAX_VALUE - current) Int.MAX_VALUE else current + increment

internal fun normalizedUsageDayToken(
    value: String?,
    today: LocalDate = LocalDate.now(),
): String? {
    if (value.isNullOrBlank()) return today.toString()
    val parsed = runCatching { LocalDate.parse(value) }.getOrNull() ?: return null
    return parsed.toString().takeIf {
        !parsed.isBefore(today.minusDays(MAX_PENDING_DAYS)) &&
            !parsed.isAfter(today.plusDays(MAX_FUTURE_DAYS))
    }
}

private const val MAX_PENDING_DAYS = 31L
private const val MAX_FUTURE_DAYS = 1L

internal enum class OrdinaryQuotaHitResult { RECORDED, ALREADY_RECORDED, FAILED }
