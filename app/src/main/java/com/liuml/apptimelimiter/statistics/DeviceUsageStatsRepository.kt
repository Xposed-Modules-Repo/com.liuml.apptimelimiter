package com.liuml.apptimelimiter.statistics

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import java.time.LocalDate
import java.time.ZoneId

/** Reads Android's usage database on demand; it does not keep a background service alive. */
class DeviceUsageStatsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val controlUsageLedger = ControlUsageLedger(appContext)
    private var summariesCache: CachedSummaries? = null

    fun hasUsageAccess(): Boolean {
        val appOps = appContext.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun todayUsageSummaries(packageNames: Collection<String>): Map<String, CalculatedUsageSummary> {
        return todayUsageSnapshot(packageNames).summaries
    }

    fun todayUsageSnapshot(packageNames: Collection<String>): CalculatedUsageSnapshot {
        return usageSnapshot(packageNames, LocalDate.now())
    }

    fun usageSnapshot(
        packageNames: Collection<String>, date: LocalDate, reuseCached: Boolean = true,
    ): CalculatedUsageSnapshot = usageSnapshot(packageNames, date, reuseCached, presentation = false)

    /** Activity-class repair is restricted to the statistics views. Enforcement keeps its input. */
    fun statisticsSnapshot(packageNames: Collection<String>, date: LocalDate): CalculatedUsageSnapshot =
        usageSnapshot(packageNames, date, reuseCached = true, presentation = true)

    private fun usageSnapshot(
        packageNames: Collection<String>, date: LocalDate, reuseCached: Boolean, presentation: Boolean,
    ): CalculatedUsageSnapshot {
        if (packageNames.isEmpty() || !hasUsageAccess() ||
            appContext.getSystemService(android.os.UserManager::class.java)?.isUserUnlocked != true
        ) return CalculatedUsageSnapshot()
        val now = System.currentTimeMillis()
        val tracked = packageNames.toSet()
        val useActivityClass = presentation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val zone = ZoneId.systemDefault()
        val zoneId = zone.id
        val nowElapsed = SystemClock.elapsedRealtime()
        val startOfDay = date
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val endOfDay = date.plusDays(1L)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val queryEnd = minOf(now, endOfDay)
        if (queryEnd <= startOfDay) return CalculatedUsageSnapshot()
        val boot = runCatching {
            Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        // Re-read before using a cache: visible/hide reports and clock invalidation must take
        // effect immediately, including reports made by a different repository instance.
        val exclusions = runCatching {
            controlUsageLedger.intervals(tracked, startOfDay, queryEnd, nowElapsed, now, boot)
        }.getOrDefault(emptyMap())
        if (reuseCached) synchronized(this) {
            summariesCache?.takeIf {
                it.day == date && it.zoneId == zoneId && it.packageNames == tracked &&
                    it.useActivityClass == useActivityClass &&
                    it.boot == boot && it.exclusions == exclusions &&
                    nowElapsed - it.measuredAtElapsedMillis in 0L..PROVIDER_CACHE_MS &&
                    now - it.measuredAtWallMillis in 0L..PROVIDER_CACHE_MS
            }?.let { return it.snapshot }
        }
        val manager = appContext.getSystemService(UsageStatsManager::class.java)
            ?: return CalculatedUsageSnapshot()
        val usageEvents = runCatching {
            manager.queryEvents((startOfDay - EVENT_LOOKBACK_MS).coerceAtLeast(0L), queryEnd)
        }.getOrNull() ?: return CalculatedUsageSnapshot()
        // A successful device-wide event query covers every requested member. Failed/null queries
        // leave the map empty rather than running the calculator on fabricated absence.
        val transitions = runCatching { buildList<UsageTimelineEvent> {
            val event = UsageEvents.Event()
            while (usageEvents.hasNextEvent()) {
                check(usageEvents.getNextEvent(event))
                @Suppress("DEPRECATION")
                when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> if (event.packageName in tracked) {
                        add(UsageTransition(event.packageName, event.timeStamp, true,
                            event.className.takeIf { useActivityClass }))
                    }

                    UsageEvents.Event.MOVE_TO_BACKGROUND -> if (event.packageName in tracked) {
                        add(UsageTransition(event.packageName, event.timeStamp, false,
                            event.className.takeIf { useActivityClass }))
                    }

                    UsageEvents.Event.ACTIVITY_STOPPED -> if (useActivityClass && event.packageName in tracked) {
                        add(UsageTransition(event.packageName, event.timeStamp, false, event.className, stopped = true))
                    }

                    else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        when (event.eventType) {
                            UsageEvents.Event.SCREEN_INTERACTIVE -> {
                                add(ScreenInteractiveTransition(event.timeStamp, true))
                            }

                            UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                                add(ScreenInteractiveTransition(event.timeStamp, false))
                            }
                        }
                    }
                }
            }
        } }.getOrElse { return CalculatedUsageSnapshot() }
        val calculated = UsageEventDurationCalculator.calculateSnapshot(
            tracked,
            startOfDay,
            queryEnd,
            transitions,
            exclusions = exclusions,
        ).copy(queryWindow = StatisticsSystemQueryWindow(startOfDay, queryEnd))
        synchronized(this) {
            summariesCache = CachedSummaries(date, zoneId, tracked, useActivityClass, nowElapsed, now, boot, exclusions, calculated)
        }
        return calculated
    }

    fun todayDurations(packageNames: Collection<String>): Map<String, Long> =
        todayUsageSummaries(packageNames).mapValues { it.value.durationMillis }

    fun todayDuration(packageName: String): Long? {
        if (packageName.isBlank() || !hasUsageAccess()) return null
        return todayUsageSummaries(listOf(packageName))[packageName]?.durationMillis
    }

    /**
     * One-shot recovery used when the accessibility service is recreated. This is not polled.
     * A later accessibility window event remains authoritative.
     */
    fun currentForegroundPackage(): String? {
        return currentForegroundSnapshot()?.packageName
    }

    fun currentForegroundSnapshot(): ForegroundUsageSnapshot? {
        if (!hasUsageAccess()) return null
        val manager = appContext.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        // Include the previous day so an Activity that stayed resumed across midnight can still
        // be reconstructed after Android recreates the accessibility service.
        val recoveryStart = LocalDate.now()
            .minusDays(1L)
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val events = runCatching {
            manager.queryEvents(recoveryStart.coerceAtLeast(0L), now)
        }.getOrNull() ?: return null
        var current: ForegroundUsageSnapshot? = null
        var interactive = true
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            @Suppress("DEPRECATION")
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    current = event.packageName?.takeIf(String::isNotBlank)?.let {
                        ForegroundUsageSnapshot(it, event.timeStamp)
                    }
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    if (current?.packageName == event.packageName) current = null
                }
                else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    when (event.eventType) {
                        UsageEvents.Event.SCREEN_INTERACTIVE -> interactive = true
                        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                            interactive = false
                            current = null
                        }
                    }
                }
            }
        }
        return current?.takeIf { interactive }
    }

    /**
     * A bounded one-shot query for reconciling a recent accessibility foreground signal.
     * A null result means no recent transition was available and must not clear a valid signal.
     */
    fun recentForegroundSnapshot(
        lookbackMillis: Long = RECENT_FOREGROUND_LOOKBACK_MS,
    ): ForegroundUsageSnapshot? {
        if (!hasUsageAccess()) return null
        val manager = appContext.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val start = (now - lookbackMillis.coerceIn(1_000L, EVENT_LOOKBACK_MS))
            .coerceAtLeast(0L)
        val events = runCatching { manager.queryEvents(start, now) }.getOrNull() ?: return null
        var current: ForegroundUsageSnapshot? = null
        var interactive = true
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            @Suppress("DEPRECATION")
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    current = event.packageName?.takeIf(String::isNotBlank)?.let {
                        ForegroundUsageSnapshot(it, event.timeStamp)
                    }
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    if (current?.packageName == event.packageName) current = null
                }
                else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    when (event.eventType) {
                        UsageEvents.Event.SCREEN_INTERACTIVE -> interactive = true
                        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                            interactive = false
                            current = null
                        }
                    }
                }
            }
        }
        return current?.takeIf { interactive }
    }

    fun openUsageAccessSettings() {
        val packagePage = Intent(
            Settings.ACTION_USAGE_ACCESS_SETTINGS,
            Uri.parse("package:${appContext.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(packagePage) }
            .recoverCatching { appContext.startActivity(fallback) }
    }

    private companion object {
        const val EVENT_LOOKBACK_MS = 24L * 60L * 60L * 1000L
        const val PROVIDER_CACHE_MS = 5_000L
        const val RECENT_FOREGROUND_LOOKBACK_MS = 15_000L
    }

    private data class CachedSummaries(
        val day: LocalDate,
        val zoneId: String,
        val packageNames: Set<String>,
        val useActivityClass: Boolean,
        val measuredAtElapsedMillis: Long,
        val measuredAtWallMillis: Long,
        val boot: Int,
        val exclusions: Map<String, List<ControlUsageInterval>>,
        val snapshot: CalculatedUsageSnapshot,
    )
}

data class ForegroundUsageSnapshot(
    val packageName: String,
    val observedAtMillis: Long,
)
