package com.liuml.apptimelimiter.ipc

import com.liuml.apptimelimiter.core.PomodoroConfig
import com.liuml.apptimelimiter.core.PomodoroPhase
import com.liuml.apptimelimiter.core.PomodoroState
import org.json.JSONObject

/** Execution snapshot for one caller. Never publishes other apps' exclusion preferences. */
object PomodoroSnapshotCodec {
    fun encode(state: PomodoroState, packageName: String): String = JSONObject()
        .put("active", state.active).put("phase", state.phase.name)
        .put("rounds", state.completedFocusRounds).put("generation", state.generation)
        .put("run", state.runId).put("focus", state.config.focusMinutes)
        .put("short", state.config.shortBreakMinutes).put("long", state.config.longBreakMinutes)
        .put("interval", state.config.longBreakInterval)
        .put("excluded", packageName in state.config.excludedPackages)
        .put("startElapsed", state.phaseStartElapsed).put("endElapsed", state.phaseEndElapsed)
        .put("startWall", state.phaseStartWall).put("endWall", state.phaseEndWall)
        .put("boot", state.bootCount).put("lastWall", state.lastObservedWall)
        .put("confirmedElapsed", state.snapshotConfirmedElapsed)
        .put("confirmedBoot", state.snapshotConfirmedBoot).toString()

    fun decode(raw: String?, packageName: String): PomodoroState? = runCatching {
        if (raw.isNullOrBlank() || raw.length > 4096) return null
        val json = JSONObject(raw)
        val config = PomodoroConfig(json.getInt("focus"), json.getInt("short"),
            json.getInt("long"), json.getInt("interval"),
            if (json.getBoolean("excluded")) setOf(packageName) else emptySet())
        require(config.isValid())
        PomodoroState(
            active = json.getBoolean("active"), phase = PomodoroPhase.valueOf(json.getString("phase")),
            completedFocusRounds = json.getInt("rounds").also { require(it >= 0) },
            generation = json.getLong("generation").also { require(it >= 0) },
            runId = json.getString("run").also { require(it.length <= 64) }, config = config,
            phaseStartElapsed = json.getLong("startElapsed"), phaseEndElapsed = json.getLong("endElapsed"),
            phaseStartWall = json.getLong("startWall"), phaseEndWall = json.getLong("endWall"),
            bootCount = json.getInt("boot"), lastObservedWall = json.getLong("lastWall"),
            snapshotConfirmedElapsed = json.optLong("confirmedElapsed", -1L),
            snapshotConfirmedBoot = json.optInt("confirmedBoot", -1),
        ).also {
            require(!it.active || (it.runId.isNotBlank() && it.phaseEndElapsed > it.phaseStartElapsed &&
                it.phaseEndWall > it.phaseStartWall))
        }
    }.getOrNull()
}
