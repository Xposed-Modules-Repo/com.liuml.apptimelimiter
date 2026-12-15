package com.liuml.apptimelimiter.core

import java.time.LocalDate

enum class ReductionPause { MANUAL, DAILY_DISABLED, GROUP }
enum class ReductionStage { NOT_STARTED, RUNNING, PAUSED, MAINTENANCE }

/** Portable configuration plus confirmed calendar progress; no usage or authorizations. */
data class DailyReductionPlan(
    val id: String,
    val startSeconds: Long,
    val targetSeconds: Long,
    val stepSeconds: Long,
    val intervalDays: Int,
    val startDay: Long,
    val fallbackSeconds: Long,
    val checkpointDay: Long,
    val elapsedDays: Long,
    val pauses: Set<ReductionPause> = emptySet(),
    val notifyChanges: Boolean = true,
)

data class DailyReductionView(
    val plan: DailyReductionPlan,
    val limitSeconds: Long,
    val stage: ReductionStage,
    val nextDay: LocalDate?,
    val nextSeconds: Long?,
    val targetDay: LocalDate?,
)

object DailyReductionPolicy {
    const val MIN_SECONDS = 60L
    const val MAX_SECONDS = 86_400L
    private const val MAX_DAYS = 31_536_000L

    fun valid(p: DailyReductionPlan): Boolean =
        p.id.matches(Regex("[a-zA-Z0-9_-]{1,64}")) &&
            p.startSeconds in MIN_SECONDS..MAX_SECONDS &&
            p.targetSeconds in MIN_SECONDS until p.startSeconds &&
            p.stepSeconds in MIN_SECONDS..MAX_SECONDS && p.intervalDays in 1..365 &&
            p.fallbackSeconds in MIN_SECONDS..MAX_SECONDS &&
            p.startDay in -365_000..365_000 && p.checkpointDay in -365_000..365_000 &&
            p.elapsedDays in -365_000..MAX_DAYS

    fun create(start: Long, target: Long, step: Long, interval: Int, date: LocalDate,
               fallback: Long, today: LocalDate = LocalDate.now()): DailyReductionPlan {
        require(!date.isBefore(today)) { "start_in_past" }
        return DailyReductionPlan(java.util.UUID.randomUUID().toString(), start, target, step,
            interval, date.toEpochDay(), fallback, today.toEpochDay(), today.toEpochDay() - date.toEpochDay())
            .also { require(valid(it)) { "invalid_reduction" } }
    }

    /** Never subtract confirmed days after a clock rollback. Paused days never accrue. */
    fun advance(p: DailyReductionPlan, today: LocalDate): DailyReductionPlan {
        require(valid(p)) { "invalid_reduction" }
        val day = today.toEpochDay()
        val delta = (day - p.checkpointDay).coerceAtLeast(0L).coerceAtMost(MAX_DAYS)
        return p.copy(checkpointDay = maxOf(day, p.checkpointDay),
            elapsedDays = if (p.pauses.isEmpty()) (p.elapsedDays + delta).coerceAtMost(MAX_DAYS) else p.elapsedDays)
    }

    /** Advance under the OLD reasons, then change reasons. Resume preserves days to next cut. */
    fun pause(p: DailyReductionPlan, reasons: Set<ReductionPause>, today: LocalDate): DailyReductionPlan =
        advance(p, today).copy(pauses = reasons)

    fun forRule(p: DailyReductionPlan, dailyEnabled: Boolean, grouped: Boolean,
                today: LocalDate = LocalDate.now()): DailyReductionPlan = pause(p, buildSet {
        if (ReductionPause.MANUAL in p.pauses) add(ReductionPause.MANUAL)
        if (!dailyEnabled) add(ReductionPause.DAILY_DISABLED)
        if (grouped) add(ReductionPause.GROUP)
    }, today)

    /** A saved plan owns progress. A draft can change the reminder and the manual pause. */
    fun forSave(
        draft: DailyReductionPlan,
        saved: DailyReductionPlan?,
        dailyEnabled: Boolean,
        grouped: Boolean,
        today: LocalDate,
    ): DailyReductionPlan {
        if (saved == null || saved.id != draft.id) return forRule(draft, dailyEnabled, grouped, today)
        return pause(saved, buildSet {
            if (ReductionPause.MANUAL in draft.pauses) add(ReductionPause.MANUAL)
            if (!dailyEnabled) add(ReductionPause.DAILY_DISABLED)
            if (grouped) add(ReductionPause.GROUP)
        }, today).copy(notifyChanges = draft.notifyChanges)
    }

    /** Accept a complete later checkpoint only if it belongs to this unchanged plan. */
    fun mergeConfirmedProgress(current: DailyReductionPlan, reported: DailyReductionPlan): DailyReductionPlan {
        if (!valid(reported) || reported.checkpointDay <= current.checkpointDay) return current
        val expected = advance(current, LocalDate.ofEpochDay(reported.checkpointDay))
        return if (reported == expected) expected else current
    }

    fun confirmedLimitSeconds(p: DailyReductionPlan): Long {
        if (p.elapsedDays < 0) return p.fallbackSeconds
        val cuts = (p.elapsedDays / p.intervalDays).coerceAtMost(cutsNeeded(p))
        return maxOf(p.targetSeconds, p.startSeconds - cuts * p.stepSeconds)
    }

    private fun cutsNeeded(p: DailyReductionPlan): Long =
        (p.startSeconds - p.targetSeconds + p.stepSeconds - 1) / p.stepSeconds

    fun view(p: DailyReductionPlan, today: LocalDate = LocalDate.now()): DailyReductionView {
        val current = advance(p, today)
        val cutsNeeded = cutsNeeded(p)
        val cuts = (current.elapsedDays.coerceAtLeast(0) / p.intervalDays).coerceAtMost(cutsNeeded)
        val limit = confirmedLimitSeconds(current)
        val stage = when {
            current.pauses.isNotEmpty() -> ReductionStage.PAUSED
            current.elapsedDays < 0 -> ReductionStage.NOT_STARTED
            cuts >= cutsNeeded -> ReductionStage.MAINTENANCE
            else -> ReductionStage.RUNNING
        }
        val base = maxOf(today.toEpochDay(), current.checkpointDay)
        val active = current.pauses.isEmpty()
        val next = if (active && cuts < cutsNeeded)
            LocalDate.ofEpochDay(base + (cuts + 1) * p.intervalDays - current.elapsedDays) else null
        val target = if (active) LocalDate.ofEpochDay(base + cutsNeeded * p.intervalDays - current.elapsedDays) else null
        return DailyReductionView(current, limit, stage, next,
            if (next != null) maxOf(p.targetSeconds, p.startSeconds - (cuts + 1) * p.stepSeconds) else null, target)
    }

    /**
     * Storage encoding: every field, because [decode] has to rebuild the plan exactly.
     * Do not use this for identity — see [encodeSemantics].
     */
    fun encode(p: DailyReductionPlan?): String = p?.let {
        require(valid(it))
        listOf(it.id, it.startSeconds, it.targetSeconds, it.stepSeconds, it.intervalDays,
            it.startDay, it.fallbackSeconds, it.checkpointDay, it.elapsedDays,
            it.pauses.sortedBy { reason -> reason.name }.joinToString(","), it.notifyChanges).joinToString("|")
    }.orEmpty()

    /**
     * Control-semantic encoding for runtime identity: what the plan will do, never where it is.
     *
     * `id`, `checkpointDay`, `elapsedDays` and `notifyChanges` are calendar progress, bookkeeping and
     * a display switch — advancing the reduction or flipping the reminder must not reset cooldowns,
     * granted extensions or shared group sessions. `startDay` stays in: it anchors the whole ladder.
     *
     * No `require(valid(...))` here on purpose: this runs on plans already read back from storage,
     * and an out-of-range calendar value must not turn identity computation into a crash.
     */
    fun encodeSemantics(p: DailyReductionPlan?): String = p?.let {
        listOf(it.startSeconds, it.targetSeconds, it.stepSeconds, it.intervalDays,
            it.startDay, it.fallbackSeconds,
            it.pauses.sortedBy { pause -> pause.name }.joinToString(",")).joinToString("|")
    }.orEmpty()

    fun reminder(p: DailyReductionPlan, english: Boolean): String {
        val v = view(p)
        val today = if (english) "Today's daily allowance: ${v.limitSeconds / 60} min"
            else "今日每日额度：${v.limitSeconds / 60} 分钟"
        return today + (v.nextDay?.let {
            if (english) "\nNext reduction: $it, ${v.nextSeconds!! / 60} min"
            else "\n下次递减：$it，降至 ${v.nextSeconds!! / 60} 分钟"
        } ?: if (english) "\nCurrent allowance remains in effect." else "\n继续执行当前额度。")
    }

    fun decode(value: String?): DailyReductionPlan? = runCatching {
        if (value.isNullOrBlank() || value.length > 1024) return null
        val s = value.split('|'); require(s.size == 11)
        DailyReductionPlan(s[0], s[1].toLong(), s[2].toLong(), s[3].toLong(), s[4].toInt(),
            s[5].toLong(), s[6].toLong(), s[7].toLong(), s[8].toLong(),
            s[9].split(',').filter { it.isNotEmpty() }.map { ReductionPause.valueOf(it) }.toSet(),
            s[10].toBooleanStrict()).also { require(valid(it)) }
    }.getOrNull()
}
