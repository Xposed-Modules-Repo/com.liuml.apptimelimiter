package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

data class ScheduleDecision(
    val allowed: Boolean,
    val nextTransition: ZonedDateTime?,
) {
    fun millisUntilTransition(now: ZonedDateTime): Long? = nextTransition
        ?.let { Duration.between(now, it).toMillis().coerceAtLeast(0L) }
}

data class ScheduleConstraint(
    val mode: ScheduleMode,
    val windows: List<ScheduleWindow>,
)

object ScheduleEvaluator {
    fun evaluate(
        mode: ScheduleMode,
        windows: List<ScheduleWindow>,
        now: ZonedDateTime,
    ): ScheduleDecision {
        val validWindows = windows.filter(ScheduleWindow::isValid)
        val allowedNow = isAllowed(mode, validWindows, now)
        val transition = transitionCandidates(validWindows, now.toLocalDate(), now.zone)
            .asSequence()
            .filter { it.isAfter(now) }
            .distinct()
            .sorted()
            .firstOrNull { candidate ->
                val justAfter = candidate.plusNanos(1_000_000)
                isAllowed(mode, validWindows, justAfter) != allowedNow
            }
        return ScheduleDecision(allowedNow, transition)
    }

    fun isAllowed(
        mode: ScheduleMode,
        windows: List<ScheduleWindow>,
        now: ZonedDateTime,
    ): Boolean {
        val insideWindow = windows.any { contains(it, now) }
        return when (mode) {
            ScheduleMode.ALLOW_ONLY -> insideWindow
            ScheduleMode.BLOCK_DURING -> !insideWindow
        }
    }

    /**
     * Intersects multiple schedules and skips boundaries where the combined state does not change.
     * This keeps "next available" stable when app and group windows overlap.
     */
    fun evaluateAll(
        constraints: List<ScheduleConstraint>,
        now: ZonedDateTime,
    ): ScheduleDecision {
        val validConstraints = constraints.mapNotNull { constraint ->
            constraint.windows.filter(ScheduleWindow::isValid)
                .takeIf(List<ScheduleWindow>::isNotEmpty)
                ?.let { constraint.copy(windows = it) }
        }
        if (validConstraints.isEmpty()) {
            return ScheduleDecision(allowed = true, nextTransition = null)
        }
        val allowedNow = validConstraints.all { isAllowed(it.mode, it.windows, now) }
        val transition = transitionCandidates(
            windows = validConstraints.flatMap(ScheduleConstraint::windows),
            today = now.toLocalDate(),
            zone = now.zone,
        )
            .asSequence()
            .filter { it.isAfter(now) }
            .distinct()
            .sorted()
            .firstOrNull { candidate ->
                val justAfter = candidate.plusNanos(1_000_000L)
                validConstraints.all { isAllowed(it.mode, it.windows, justAfter) } != allowedNow
            }
        return ScheduleDecision(allowedNow, transition)
    }

    /** Identity of the active combined prohibition, shared by foreground and background checks. */
    fun currentBlockedInterval(constraints: List<ScheduleConstraint>, now: ZonedDateTime): Long? {
        val valid = constraints.map { it.copy(windows = it.windows.filter(ScheduleWindow::isValid)) }
            .filter { it.windows.isNotEmpty() }
        fun allowed(at: ZonedDateTime) = valid.all { isAllowed(it.mode, it.windows, at) }
        if (allowed(now)) return null
        val windows = valid.flatMap { it.windows }
        return transitionCandidates(windows, now.toLocalDate().minusDays(7), now.zone)
            .asSequence()
            .filter { !it.isAfter(now) && allowed(it.minusNanos(1)) && !allowed(it) }
            .maxOrNull()?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
    }

    private fun contains(window: ScheduleWindow, now: ZonedDateTime): Boolean {
        if (!window.isValid()) return false
        val day = now.dayOfWeek.value
        val previousDay = if (day == 1) 7 else day - 1
        val minute = now.hour * 60 + now.minute
        return if (!window.crossesMidnight) {
            day in window.daysOfWeek && minute in window.startMinute until window.endMinute
        } else {
            (day in window.daysOfWeek && minute >= window.startMinute) ||
                (previousDay in window.daysOfWeek && minute < window.endMinute)
        }
    }

    private fun transitionCandidates(
        windows: List<ScheduleWindow>,
        today: LocalDate,
        zone: java.time.ZoneId,
    ): List<ZonedDateTime> {
        if (windows.isEmpty()) return emptyList()
        val rules = zone.rules
        return buildList {
            for (offset in -1L..8L) {
                val date = today.plusDays(offset)
                val day = date.dayOfWeek.value
                windows.filter { day in it.daysOfWeek }.forEach { window ->
                    val start = date.atMinute(window.startMinute)
                    rules.getValidOffsets(start).forEach { add(ZonedDateTime.ofStrict(start, it, zone)) }
                    val endDate = if (window.crossesMidnight) date.plusDays(1) else date
                    val end = endDate.atMinute(window.endMinute)
                    rules.getValidOffsets(end).forEach { add(ZonedDateTime.ofStrict(end, it, zone)) }
                }
            }
            // The local clock can enter/leave a window at the offset change itself,
            // including a skipped boundary in spring or the repeated hour in autumn.
            val horizon = today.plusDays(10).atStartOfDay(zone).toInstant()
            var transition = rules.nextTransition(today.minusDays(1).atStartOfDay(zone).toInstant())
            while (transition != null && transition.instant.isBefore(horizon)) {
                add(transition.instant.atZone(zone))
                transition = rules.nextTransition(transition.instant)
            }
        }
    }

    private fun LocalDate.atMinute(minute: Int) = atTime(
        LocalTime.of(minute / 60, minute % 60),
    )
}
