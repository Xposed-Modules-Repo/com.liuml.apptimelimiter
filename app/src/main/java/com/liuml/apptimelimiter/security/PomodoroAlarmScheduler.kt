package com.liuml.apptimelimiter.security

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.liuml.apptimelimiter.core.PomodoroAlarmKey
import com.liuml.apptimelimiter.core.PomodoroState
import com.liuml.apptimelimiter.ipc.PomodoroAlarmReceiver

object PomodoroAlarmScheduler {
    fun canScheduleExact(context: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    @SuppressLint("ScheduleExactAlarm")
    internal fun schedule(context: Context, state: PomodoroState) {
        if (!state.active) return
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        // Replace the token rather than updating its extras. A broadcast already queued with
        // the old token must never acquire the replacement phase's identity.
        val pending = requireNotNull(pendingIntent(context, PomodoroAlarmKey.from(state), PendingIntent.FLAG_CANCEL_CURRENT))
        val trigger = state.phaseEndElapsed.coerceAtLeast(android.os.SystemClock.elapsedRealtime() + 1_000L)
        if (Build.VERSION.SDK_INT >= 23 && canScheduleExact(context)) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending)
            } catch (_: SecurityException) {
                // Special access can be revoked between checking and scheduling.
                alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending)
            }
        } else {
            alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending)
        }
    }

    internal fun cancel(context: Context) {
        val pending = pendingIntent(context, null, PendingIntent.FLAG_NO_CREATE) ?: return
        context.getSystemService(AlarmManager::class.java)?.cancel(pending)
        pending.cancel()
    }

    private fun pendingIntent(context: Context, key: PomodoroAlarmKey?, flags: Int): PendingIntent? = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, PomodoroAlarmReceiver::class.java).setAction(PomodoroAlarmReceiver.ACTION).apply {
            if (key != null) {
                putExtra(PomodoroAlarmReceiver.EXTRA_GENERATION, key.generation)
                putExtra(PomodoroAlarmReceiver.EXTRA_RUN_ID, key.runId)
                putExtra(PomodoroAlarmReceiver.EXTRA_PHASE_END, key.phaseEndElapsed)
            }
        },
        flags or PendingIntent.FLAG_IMMUTABLE,
    )

    private const val REQUEST_CODE = 0x504f4d
}
