package com.liuml.apptimelimiter.xposed

import android.content.Context
import android.os.Bundle
import com.liuml.apptimelimiter.ipc.RuleContract
import java.util.concurrent.Executors

/** Coalesced, bounded mailbox. No queue of per-frame heartbeats and no client-supplied duration. */
internal class ControlSurfaceUsageReporter(context: Context, private val packageName: String,
    private val sessionId: String, private val connectedCall: ((String, Bundle) -> Bundle?)? = null) {
    private val resolver = context.applicationContext.contentResolver
    private val io = Executors.newSingleThreadExecutor { Thread(it, "TimeStopSurface").apply { isDaemon = true } }
    private var pending: Bundle? = null
    private var running = false
    // A capability belongs to this exact process session. A replacement may revoke it;
    // do not register again after rejection and steal ownership from that newer session.
    private var capability = ""
    private var revoked = false

    @Synchronized fun report(visible: Boolean, ruleVersion: Long, groupVersion: Long, modeGeneration: Long) {
        pending = Bundle().apply {
            putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId)
            putLong(RuleContract.KEY_VERSION, ruleVersion)
            putLong(RuleContract.KEY_GROUP_VERSION, groupVersion)
            putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, modeGeneration)
            putBoolean("visible", visible)
        }
        if (running) return
        running = true
        io.execute {
            while (true) {
                val next = synchronized(this) {
                    val item = pending
                    pending = null
                    if (item == null) running = false
                    item
                } ?: break
                if (revoked) continue
                if (capability.isBlank()) {
                    capability = runCatching {
                        call(RuleContract.METHOD_REGISTER_CONTROL_RESUME,
                            Bundle().apply { putString(RuleContract.KEY_PROCESS_SESSION_ID, sessionId) })
                            ?.takeIf { it.getBoolean(RuleContract.KEY_OK) }
                            ?.getString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY).orEmpty()
                    }.getOrDefault("")
                }
                if (capability.isBlank()) continue
                next.putString(RuleContract.KEY_CONTROL_RESUME_CAPABILITY, capability)
                val result = runCatching { call(RuleContract.METHOD_REPORT_CONTROL_SURFACE, next) }.getOrNull()
                if (result?.getString(RuleContract.KEY_MESSAGE) == "control_surface_rejected") revoked = true
            }
        }
    }

    private fun call(method: String, extras: Bundle): Bundle? = if (connectedCall != null) {
        connectedCall.invoke(method, extras)
    } else resolver.call(RuleContract.CONTENT_URI, method, packageName, extras)
}
