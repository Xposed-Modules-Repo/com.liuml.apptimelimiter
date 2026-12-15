package com.liuml.apptimelimiter.ipc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.liuml.apptimelimiter.core.PomodoroAlarmKey
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository

class PomodoroAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val generation = intent.getLongExtra(EXTRA_GENERATION, -1L)
        val runId = intent.getStringExtra(EXTRA_RUN_ID)?.takeIf(String::isNotBlank) ?: return
        val phaseEnd = intent.getLongExtra(EXTRA_PHASE_END, -1L)
        if (generation < 0 || phaseEnd <= 0) return
        val key = PomodoroAlarmKey(runId, generation, phaseEnd)
        val pending = goAsync()
        val work = com.liuml.apptimelimiter.HeadlessRootExit.beginWork()
        Thread {
            try {
                if (!com.liuml.apptimelimiter.AuthorityStartup.awaitReady(context)) return@Thread
                PomodoroRuntimeRepository(context).handleAlarm(key)
            } catch (error: Exception) {
                android.util.Log.e("TimeStop-Pomodoro", "Phase alarm reconciliation failed", error)
            } finally {
                pending.finish()
                work.close()
            }
        }.apply { name = "TimeStop-PomodoroAlarm"; isDaemon = true; start() }
    }

    companion object {
        const val ACTION = "com.liuml.apptimelimiter.action.POMODORO_ALARM"
        const val ACTION_STATE_CHANGED = "com.liuml.apptimelimiter.action.POMODORO_STATE_CHANGED"
        const val EXTRA_GENERATION = "generation"
        const val EXTRA_RUN_ID = "run_id"
        const val EXTRA_PHASE_END = "phase_end_elapsed"
    }
}
