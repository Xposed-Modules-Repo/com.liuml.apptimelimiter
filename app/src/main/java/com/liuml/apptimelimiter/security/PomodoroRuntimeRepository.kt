package com.liuml.apptimelimiter.security

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.os.SystemClock
import com.liuml.apptimelimiter.core.PomodoroAlarmKey
import com.liuml.apptimelimiter.core.PomodoroClock
import com.liuml.apptimelimiter.core.PomodoroConfig
import com.liuml.apptimelimiter.core.PomodoroPolicy
import com.liuml.apptimelimiter.core.PomodoroState
import com.liuml.apptimelimiter.core.PomodoroTransition
import com.liuml.apptimelimiter.ipc.PomodoroAlarmReceiver
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.nonroot.PomodoroNotifier
import org.json.JSONArray
import org.json.JSONObject

class PomodoroRuntimeRepository(
    context: Context,
    private val database: ManagerControlDatabase = ManagerControlDatabase.get(context.applicationContext),
) {
    private val appContext = context.applicationContext

    fun clock(): PomodoroClock = PomodoroClock(
        SystemClock.elapsedRealtime(), System.currentTimeMillis(),
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1),
    )

    fun state(): PomodoroState = reconcile().state

    /** Gate authority may be read inside a larger transaction. It must not publish side effects. */
    fun stateForGate(): PomodoroState = PomodoroPolicy.reconcile(readPersisted(), clock()).state

    fun reconcile(): PomodoroTransition = checkRuntime()!!

    internal fun handleAlarm(key: PomodoroAlarmKey) {
        checkRuntime(alarm = key)
    }

    /** Restore an alarm after boot or an app replacement. */
    fun restoreReminders() {
        checkRuntime(restoreReminders = true)
    }

    internal fun rearmReminder(expected: PomodoroState): Boolean = synchronized(REMINDER_LOCK) {
        val current = readPersisted()
        if (!PomodoroAlarmKey.from(expected).matches(current)) return@synchronized true
        publishReminders(current, stateChanged = false)
    }

    // Retain the Pomodoro lock after SQLite commits so other Pomodoro mutations cannot race the
    // alarm or notification update. Gate authority reads use stateForGate inside DB transactions.
    private fun checkRuntime(
        alarm: PomodoroAlarmKey? = null,
        restoreReminders: Boolean = false,
    ): PomodoroTransition? = synchronized(REMINDER_LOCK) {
        var reminderChanged = false
        val transition = database.transaction {
            val prefs = database.preferences(NAMESPACE)
            val old = readPersisted(prefs)
            if (alarm != null && !alarm.matches(old)) return@transaction null
            val transition = PomodoroPolicy.reconcile(old, clock())
            if (transition.state != old) {
                write(prefs, transition.state)
                reminderChanged = PomodoroAlarmKey.from(old) != PomodoroAlarmKey.from(transition.state)
            }
            transition
        } ?: return@synchronized null
        if (reminderChanged || restoreReminders || alarm != null) {
            publishReminders(transition.state, stateChanged = reminderChanged, showPhase = transition.changedStages > 0)
        }
        transition
    }

    data class StartResult(val state: PomodoroState, val alreadyRunning: Boolean)

    fun start(config: PomodoroConfig): PomodoroState = tryStart(config).state

    internal fun startWithReminders(config: PomodoroConfig): Pair<StartResult, Boolean> = synchronized(REMINDER_LOCK) {
        val result = tryStart(config)
        result to (result.alreadyRunning || publishReminders(result.state, stateChanged = true))
    }

    /** A duplicate request is read-only: keep the run, phase, deadlines and generation intact. */
    fun tryStart(config: PomodoroConfig): StartResult = synchronized(REMINDER_LOCK) {
        database.transaction {
            val prefs = database.preferences(NAMESPACE)
            val old = readPersisted(prefs)
            if (old.active) return@transaction StartResult(old, alreadyRunning = true)
            // A stale caller's draft is irrelevant to an existing run. Validate only a new start.
            require(config.isValid())
            StartResult(
                PomodoroPolicy.start(config, clock(), old.generation).also { write(prefs, it) },
                alreadyRunning = false,
            )
        }
    }

    fun stop(expectedGeneration: Long): PomodoroState? = synchronized(REMINDER_LOCK) {
        database.transaction {
            val prefs = database.preferences(NAMESPACE)
            val old = readPersisted(prefs)
            if (!old.active || old.generation != expectedGeneration) return@transaction null
            PomodoroPolicy.stop(old).also { write(prefs, it) }
        }
    }

    internal fun stopWithReminders(expectedGeneration: Long): Pair<PomodoroState?, Boolean> = synchronized(REMINDER_LOCK) {
        val state = stop(expectedGeneration) ?: return@synchronized null to false
        state to publishReminders(state, stateChanged = true)
    }

    private fun publishReminders(state: PomodoroState, stateChanged: Boolean, showPhase: Boolean = false): Boolean {
        val alarm = reminderOperation("phase alarm") {
            if (state.active) PomodoroAlarmScheduler.schedule(appContext, state)
            else PomodoroAlarmScheduler.cancel(appContext)
        }
        val notification = reminderOperation("phase notification") {
            if (!state.active) PomodoroNotifier(appContext).cancel()
            else if (showPhase) PomodoroNotifier(appContext).show(state)
        }
        val broadcast = !stateChanged || reminderOperation("manager invalidation") {
            appContext.sendBroadcast(Intent(PomodoroAlarmReceiver.ACTION_STATE_CHANGED).setPackage(appContext.packageName))
        }
        val observers = !stateChanged || reminderOperation("target invalidation") {
            appContext.contentResolver.notifyChange(RuleContract.POMODORO_STATE_URI, null, 0)
        }
        return alarm && notification && broadcast && observers
    }

    private inline fun reminderOperation(operation: String, block: () -> Unit): Boolean = try {
        block()
        true
    } catch (error: Exception) {
        android.util.Log.w("TimeStop-Pomodoro", "Could not publish $operation", error)
        false
    }

    private fun readPersisted(prefs: android.content.SharedPreferences = database.preferences(NAMESPACE)): PomodoroState =
        read(prefs.getString(STATE_KEY, null)) ?: PomodoroState()

    private fun write(prefs: android.content.SharedPreferences, state: PomodoroState) {
        check(prefs.edit().putString(STATE_KEY, encode(state)).commit())
    }

    private fun encode(state: PomodoroState): String = JSONObject()
        .put("active", state.active).put("phase", state.phase.name)
        .put("completed", state.completedFocusRounds).put("generation", state.generation)
        .put("runId", state.runId).put("focus", state.config.focusMinutes)
        .put("short", state.config.shortBreakMinutes).put("long", state.config.longBreakMinutes)
        .put("interval", state.config.longBreakInterval)
        .put("excluded", JSONArray(state.config.excludedPackages.sorted()))
        .put("startElapsed", state.phaseStartElapsed).put("endElapsed", state.phaseEndElapsed)
        .put("startWall", state.phaseStartWall).put("endWall", state.phaseEndWall)
        .put("boot", state.bootCount).put("lastWall", state.lastObservedWall).toString()

    private fun read(raw: String?): PomodoroState? = if (raw == null) null else runCatching {
        val json = JSONObject(raw)
        val config = PomodoroConfig(
            json.getInt("focus"), json.getInt("short"), json.getInt("long"), json.getInt("interval"),
            json.optJSONArray("excluded")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
        )
        require(config.isValid())
        PomodoroState(
            active = json.getBoolean("active"),
            phase = runCatching { com.liuml.apptimelimiter.core.PomodoroPhase.valueOf(json.getString("phase")) }
                .getOrDefault(com.liuml.apptimelimiter.core.PomodoroPhase.FOCUS),
            completedFocusRounds = json.optInt("completed", 0).coerceAtLeast(0),
            generation = json.optLong("generation", 0L).coerceAtLeast(0L),
            runId = json.optString("runId"), config = config,
            phaseStartElapsed = json.optLong("startElapsed", 0L),
            phaseEndElapsed = json.optLong("endElapsed", 0L),
            phaseStartWall = json.optLong("startWall", 0L),
            phaseEndWall = json.optLong("endWall", 0L),
            bootCount = json.optInt("boot", -1), lastObservedWall = json.optLong("lastWall", 0L),
        )
    }.getOrElse { throw IllegalStateException("pomodoro_runtime_corrupt", it) }

    companion object {
        private val REMINDER_LOCK = Any()
        private const val NAMESPACE = "pomodoro_runtime_v1"
        private const val STATE_KEY = "state"
    }
}
