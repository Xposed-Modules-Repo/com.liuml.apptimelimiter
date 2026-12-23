package com.liuml.apptimelimiter.ipc

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.security.MessageDigest

/** App-private fixture. A successful drop can only remove the result of the genuine call. */
internal object DailyLaunchTransportQa {
    private val fault = DailyLaunchTransportFault()

    fun dispatch(
        context: Context,
        scope: () -> DailyLaunchTransportScope?,
        hasCommittedReceipt: (DailyLaunchTransportScope) -> Boolean,
        normalCall: () -> Bundle?,
    ): Bundle? {
        if (Build.HARDWARE !in setOf("ranchu", "goldfish")) return normalCall()
        val marker = context.filesDir.resolve("qa-daily-launch-transport")
        if (!marker.isFile && !fault.hasPending(SystemClock.elapsedRealtime())) return normalCall()
        val request = runCatching(scope).getOrNull() ?: return normalCall()
        val now = SystemClock.elapsedRealtime()
        val retry = fault.takeRetry(request, now)
        val boot = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }
            .getOrDefault(-1)
        val ticket = if (retry != null) null else fault.claim(request, boot, now, {
            runCatching {
                if (marker.length() !in 1L..512L) null else DailyLaunchTransportFault.Arm.parse(marker.readText())
            }.getOrNull()
        }, { runCatching { marker.delete() }.getOrDefault(false) })
        val result = fault.dispatch(
            first = ticket,
            normalCall = normalCall,
            hasNewCommittedReply = { reply ->
                reply.getBoolean(RuleContract.KEY_OK) && reply.getString("reason") == "" &&
                    reply.getInt(RuleContract.KEY_DAILY_LAUNCH_USED, 0) in 1..50 &&
                    runCatching { hasCommittedReceipt(request) }.getOrDefault(false)
            },
            dropped = { first, committedReply ->
                val detail = if (first.phase == DailyLaunchTransportFault.Phase.BEFORE_DISPATCH) {
                    "dispatched=false"
                } else {
                    "receipt=true used=${committedReply?.getInt(RuleContract.KEY_DAILY_LAUNCH_USED)}"
                }
                trace(first.phase.name, request, detail)
            },
        )
        if (retry != null) {
            val accepted = result?.getBoolean(RuleContract.KEY_OK) == true
            val used = result?.getInt(RuleContract.KEY_DAILY_LAUNCH_USED, -1) ?: -1
            val duplicate = result?.getString("reason") == "duplicate"
            trace("RETRY_RESULT", request, "after=${retry.phase} accepted=$accepted used=$used duplicate=$duplicate")
        } else if (ticket?.phase == DailyLaunchTransportFault.Phase.AFTER_COMMIT && result != null) {
            trace("AFTER_COMMIT_NOT_DROPPED", request, "receipt_or_new_commit_unverified")
        }
        return result
    }

    private fun trace(stage: String, request: DailyLaunchTransportScope, detail: String) {
        // This is only a test correlation tag. Never write the request ID itself to the log.
        val tag = MessageDigest.getInstance("SHA-256").digest(request.requestId.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        Log.i("TimeStop-DailyLaunchQA", "$stage mode=${request.mode} date=${request.day} requestTag=$tag $detail")
    }
}
