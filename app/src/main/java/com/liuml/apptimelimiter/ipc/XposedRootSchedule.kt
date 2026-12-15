package com.liuml.apptimelimiter.ipc

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.liuml.apptimelimiter.AuthorityStartup
import com.liuml.apptimelimiter.core.RestrictionExecutionResult
import com.liuml.apptimelimiter.core.RestrictionRequest
import com.liuml.apptimelimiter.core.ScheduleConstraint
import com.liuml.apptimelimiter.core.ScheduleEvaluator
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.LimitEnforcementMode
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.nonroot.RootExecutor
import com.liuml.apptimelimiter.security.ParentAuthStore
import com.liuml.apptimelimiter.security.PomodoroAlarmScheduler
import java.time.ZonedDateTime
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** The manager's rule and authorization stores are the authority for both entry points. */
internal object XposedRootSchedule {
    private const val ACTION = "com.liuml.apptimelimiter.action.ROOT_SCHEDULE"
    private const val TAG = "TimeStop-RootSchedule"
    private const val USER_RANGE = 100_000
    private const val RETRY_MILLIS = 30_000L
    private val executor = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(16)) {
        Thread(it, "TimeStop-RootExecution").apply { isDaemon = true }
    }
    private var ledgerHealthy = true

    fun enabled(settings: GlobalSettings): Boolean = settings.protectionMode == ProtectionMode.XPOSED &&
        settings.xposedRootEnhancementEnabled && settings.limitEnforcementMode == LimitEnforcementMode.FORCE_EXIT

    fun refresh(context: Context) {
        val app = context.applicationContext
        submit {
            if (AuthorityStartup.awaitReady(app)) reconcile(app, runDue = false)
        }
    }

    fun receive(context: Context, intent: Intent, done: () -> Unit) {
        val app = context.applicationContext
        if (!submit {
                try {
                    if (AuthorityStartup.awaitReady(app, 2_000L)) reconcile(app, runDue = intent.action == ACTION)
                    else arm(app, System.currentTimeMillis() + RETRY_MILLIS)
                } finally { done() }
            }) {
            arm(app, System.currentTimeMillis() + RETRY_MILLIS)
            done()
        }
    }

    fun enqueue(context: Context, request: RestrictionRequest, schedule: Boolean): Boolean {
        if (currentRequest(context, request, schedule) == null) return false
        return submit {
            // Save the next wakeup before entering su, including a foreground/receiver race.
            reconcile(context, runDue = false)
            RootExecutionSession(context).use { session ->
                execute(context, request, schedule, session, foreground = true)
                reconcile(context, runDue = false)
            }
        }
    }

    private fun submit(block: () -> Unit): Boolean = runCatching {
        val work = com.liuml.apptimelimiter.HeadlessRootExit.beginWork()
        try {
            executor.execute {
                work.use {
                    runCatching(block).onFailure { Log.w(TAG, "ROOT_WORK_FAILED pid=${Process.myPid()}", it) }
                }
            }
        } catch (error: RuntimeException) {
            work.close()
            throw error
        }
    }.isSuccess

    private fun constraints(repo: RuleRepository, pkg: String): List<ScheduleConstraint> = buildList {
        val rule = repo.getRule(pkg)
        if (rule.enabled && rule.scheduleEnabled) add(ScheduleConstraint(rule.scheduleMode, rule.scheduleWindows))
        val group = repo.groupForPackage(pkg)
        if (group != null && group.enabled && group.scheduleEnabled) {
            add(ScheduleConstraint(group.scheduleMode, group.scheduleWindows))
        }
    }

    private fun request(repo: RuleRepository, pkg: String, settings: GlobalSettings) = RestrictionRequest(
        packageName = pkg, userId = Process.myUid() / USER_RANGE, reason = "xposed_schedule",
        incidentId = "schedule", ruleVersion = repo.getRule(pkg).version,
        groupVersion = repo.groupForPackage(pkg)?.version ?: 0L, modeGeneration = settings.protectionModeGeneration,
        foregroundPackage = pkg, foregroundGeneration = 0L, sessionId = "",
        allowDelay = false, allowPin = false, allowAd = false,
    )

    private fun currentRequest(context: Context, request: RestrictionRequest, schedule: Boolean): RestrictionRequest? {
        val repo = RuleRepository(context)
        val settings = repo.getGlobalSettings()
        if (!enabled(settings) || request.userId != Process.myUid() / USER_RANGE ||
            request.packageName !in repo.configuredPackages()) return null
        val current = request(repo, request.packageName, settings)
        if (current.ruleVersion != request.ruleVersion || current.groupVersion != request.groupVersion ||
            current.modeGeneration != request.modeGeneration || !RootExecutor(context).canExecute(request)) return null
        if (settings.childLockEnabled && ParentAuthStore.hasPackageAllowance(
                request.packageName, current.ruleVersion, current.groupVersion, current.modeGeneration,
                SystemClock.elapsedRealtime(),
            ) != false) return null
        if (!schedule) return request
        val interval = ScheduleEvaluator.currentBlockedInterval(constraints(repo, request.packageName), ZonedDateTime.now())
            ?: return null
        return request.copy(reason = "xposed_schedule", incidentId = "schedule:$interval")
    }

    private fun ledger(context: Context) = context.getSharedPreferences("xposed_root_results", Context.MODE_PRIVATE)

    private fun key(request: RestrictionRequest) = "${request.userId}|${request.packageName}|${request.incidentId}"

    private fun execute(
        context: Context, original: RestrictionRequest, schedule: Boolean,
        session: RootExecutionSession, foreground: Boolean,
    ) {
        val request = currentRequest(context, original, schedule) ?: return
        if (!ledgerHealthy) return
        val prefs = ledger(context)
        val intervalKey = key(request)
        val key = if (foreground && schedule) "$intervalKey|${original.incidentId}" else intervalKey
        val previous = prefs.getInt(key, 0)
        if (previous < 0 || previous >= 2) return
        val diagnostic = DiagnosticsRepository(context)
        diagnostic.recordIncident(request.packageName, request.incidentId, "ROOT_QUEUE_ACCEPTED", "EXECUTING", request.reason)
        val result = session.execute(request) { currentRequest(context, original, schedule) == request }
        val editor = prefs.edit().putInt(key, if (result == RestrictionExecutionResult.EXECUTED) -1 else previous + 1)
        if (result == RestrictionExecutionResult.EXECUTED && schedule) editor.putInt(intervalKey, -1)
        diagnostic.recordIncident(request.packageName, request.incidentId, "ROOT_FORCE_STOP_RESULT", result.name, request.reason)
        val old = prefs.all.keys.filter { it != key }
        if (old.size >= 512) {
            // Preserve today's scheduled intervals when pruning ordinary historical requests.
            old.sortedBy { it.substringAfterLast("schedule:", "").toLongOrNull() ?: Long.MIN_VALUE }
                .take(old.size - 511).forEach(editor::remove)
        }
        ledgerHealthy = editor.commit()
        Log.i(TAG, "ROOT_RESULT pkg=${request.packageName} reason=${request.reason} incident=${request.incidentId} result=$result persisted=$ledgerHealthy pid=${Process.myPid()} uid=${Process.myUid()}")
        if (ledgerHealthy && result == RestrictionExecutionResult.EXECUTED) {
            com.liuml.apptimelimiter.HeadlessRootExit.afterSuccess()
        }
    }

    private fun reconcile(context: Context, runDue: Boolean) {
        val repo = RuleRepository(context)
        val settings = repo.getGlobalSettings()
        if (!enabled(settings)) {
            arm(context, null)
            return
        }
        val now = ZonedDateTime.now()
        val wall = now.toInstant().toEpochMilli()
        var next: Long? = null
        fun include(time: Long?) { if (time != null) next = minOf(next ?: time, time) }
        val due = mutableListOf<RestrictionRequest>()
        for (pkg in repo.configuredPackages().sorted()) {
            val windows = constraints(repo, pkg)
            if (windows.isEmpty()) continue
            val decision = ScheduleEvaluator.evaluateAll(windows, now)
            val nextProhibition = if (decision.allowed) decision.nextTransition
                else decision.nextTransition?.let { ScheduleEvaluator.evaluateAll(windows, it).nextTransition }
            include(nextProhibition?.toInstant()?.toEpochMilli())
            if (decision.allowed || !ledgerHealthy) continue
            val candidate = currentRequest(context, request(repo, pkg, settings), schedule = true)
            if (candidate == null) {
                // A current PIN grant can expire inside the same prohibited interval.
                if (settings.childLockEnabled) include(wall + RETRY_MILLIS)
                continue
            }
            val attempt = ledger(context).getInt(key(candidate), 0)
            if (attempt in 0..1) {
                due += candidate
                include(wall + if (!runDue && attempt == 0) 1_000L else RETRY_MILLIS)
            }
        }
        arm(context, next)
        if (runDue && due.isNotEmpty()) {
            val stopAt = SystemClock.elapsedRealtime() + 7_000L
            RootExecutionSession(context).use { session ->
                for (target in due) {
                    if (SystemClock.elapsedRealtime() >= stopAt) break
                    execute(context, target, schedule = true, session, foreground = false)
                }
                reconcile(context, runDue = false)
            }
        }
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun arm(context: Context, wall: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, XposedRootScheduleReceiver::class.java).setAction(ACTION)
        val token = PendingIntent.getBroadcast(
            context, 0x5253, intent, PendingIntent.FLAG_IMMUTABLE or
                if (wall == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT,
        ) ?: return
        if (wall == null) {
            alarms.cancel(token)
            token.cancel()
            Log.i(TAG, "ROOT_ALARM_CANCELLED pid=${Process.myPid()}")
            return
        }
        val exact = PomodoroAlarmScheduler.canScheduleExact(context) && runCatching {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wall, token)
        }.isSuccess
        if (!exact) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wall, token)
        Log.i(TAG, "ROOT_ALARM_SCHEDULED at=$wall exact=$exact pid=${Process.myPid()}")
    }
}

class XposedRootScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        XposedRootSchedule.receive(context, intent, pending::finish)
    }
}
