package com.liuml.apptimelimiter.ipc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.nonroot.NonRootProtectionStatusRepository
import com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pendingResult = goAsync()
        val work = com.liuml.apptimelimiter.HeadlessRootExit.beginWork()
        Thread {
            try {
                RuleAccessStartupReconciliation.recordTrigger(context, action)
                if (!com.liuml.apptimelimiter.AuthorityStartup.awaitReady(context)) {
                    android.util.Log.w("TimeStop-RuleAccess", "RULE_PROVIDER_ACCESS_WAIT action=$action; authorityReady=false")
                    return@Thread
                }
                val repository = RuleRepository(context)
                RuleAccessStartupReconciliation.reconcile(context, action)
                val settings = repository.getGlobalSettings()
                XposedRootSchedule.refresh(context)
                runCatching { PomodoroRuntimeRepository(context).restoreReminders() }.onFailure {
                    android.util.Log.w("TimeStop-Pomodoro", "Could not restore phase reminders", it)
                }
                if (settings.diagnosticsEnabled) {
                    val event = if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                        "RULE_PROVIDER_ACCESS_RECONCILED_AFTER_UPDATE"
                    } else {
                        "BOOT_COMPLETED"
                    }
                    val bootCount = Settings.Global.getInt(
                        context.contentResolver,
                        Settings.Global.BOOT_COUNT,
                        -1,
                    )
                    DiagnosticsRepository(context).append(
                        level = "INFO",
                        packageName = context.packageName,
                        event = event,
                        message = "bootCount=$bootCount, elapsed=${SystemClock.elapsedRealtime()}ms, mode=${settings.protectionMode}, modeGeneration=${settings.protectionModeGeneration}, compatibility=${settings.nonRootCompatibilityMode}, accessibility=${NonRootProtectionStatusRepository.isAccessibilityEnabled(context)}, usageAccess=${DeviceUsageStatsRepository(context).hasUsageAccess()}",
                    )
                }
            } catch (error: Exception) {
                android.util.Log.e("TimeStop-Boot", "Runtime restoration failed", error)
            } finally {
                pendingResult.finish()
                work.close()
            }
        }.apply {
            isDaemon = true
            name = "TimeStop-RuleAccessReconcile"
            start()
        }
    }
}
