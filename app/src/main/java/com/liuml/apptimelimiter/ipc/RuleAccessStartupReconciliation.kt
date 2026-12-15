package com.liuml.apptimelimiter.ipc

import android.content.Context
import android.util.Log
import com.liuml.apptimelimiter.AuthorityStartup
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository

/** Boot and app-update requests survive a receiver wait timeout and process death. */
internal object RuleAccessStartupReconciliation {
    private const val PREFS = "rule_access_startup"
    private const val PENDING = "pending"
    private const val TAG = "TimeStop-RuleAccess"
    private val lock = Any()

    fun recordTrigger(context: Context, action: String) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pending = prefs.getStringSet(PENDING, emptySet()).orEmpty() + action
        val stored = prefs.edit().putStringSet(PENDING, pending).commit()
        Log.i(TAG, "RULE_PROVIDER_ACCESS_TRIGGER action=$action; pendingStored=$stored; ${bootContext(context)}")
    }

    fun reconcile(context: Context, fallbackAction: String? = null) = synchronized(lock) {
        if (!AuthorityStartup.isReady) return@synchronized
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pending = prefs.getStringSet(PENDING, emptySet()).orEmpty().toSet()
        val triggers = (pending + listOfNotNull(fallbackAction)).ifEmpty { setOf("authority_startup") }
        val repository = RuleRepository(context)
        val result = repository.reconcileRuleAccess()
        val detail = "trigger=${triggers.sorted().joinToString(",")}; " +
            "configured=${result.configuredPackages.size}; verified=${result.grantedPackages.size}; " +
            "failed=${result.failedPackages.sorted().joinToString(",")}; " +
            "notInstalled=${result.notInstalledPackages.size}; ${bootContext(context)}"
        Log.i(TAG, "RULE_PROVIDER_ACCESS_VERIFIED $detail")
        if (repository.getGlobalSettings().diagnosticsEnabled) {
            DiagnosticsRepository(context).append(
                level = if (result.failedPackages.isEmpty()) "INFO" else "WARN",
                packageName = context.packageName,
                event = "RULE_PROVIDER_ACCESS_VERIFIED",
                message = detail,
            )
        }
        if (result.failedPackages.isEmpty() && pending.isNotEmpty()) {
            if (!prefs.edit().remove(PENDING).commit()) Log.w(TAG, "Failed to clear pending trigger")
        }
    }

    private fun bootContext(context: Context): String {
        val unlocked = context.getSystemService(android.os.UserManager::class.java)?.isUserUnlocked
        val elapsed = android.os.SystemClock.elapsedRealtime()
        return "pid=${android.os.Process.myPid()}; unlocked=$unlocked; elapsedMs=$elapsed"
    }
}
