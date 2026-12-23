package com.liuml.apptimelimiter.ipc

import android.content.ContentResolver
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import com.liuml.apptimelimiter.core.DailyLaunchAdmissionPolicy as Admission
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** Drives the bounded retry on a worker, delivering at most one result to its original owner. */
internal class DailyLaunchAdmissionCall(
    private val resolver: ContentResolver,
    private val handler: Handler,
    private val executor: Executor,
    private val packageName: String,
    val request: Admission.Request,
    private val nonRoot: Boolean = false,
) {
    private val finished = AtomicBoolean()
    private var timeout: Runnable? = null
    private var retry: Runnable? = null

    fun cancel() {
        finished.set(true)
        timeout?.let(handler::removeCallbacks)
        retry?.let(handler::removeCallbacks)
    }

    fun start(isCurrent: () -> Boolean, onResult: (Admission.Decision) -> Unit) {
        val deadline = SystemClock.elapsedRealtime() + Admission.TIMEOUT_MILLIS
        fun complete(decision: Admission.Decision) {
            if (!finished.get()) {
                cancel()
                onResult(if (isCurrent()) decision else Admission.Decision.Invalidated(Admission.CONTEXT_CHANGED))
            }
        }
        val timedOut = Admission.Decision.Temporary(Admission.TemporaryCause.UNCONFIRMED)
        fun runAttempt(number: Int) {
            if (finished.get()) return
            if (!isCurrent()) {
                complete(Admission.Decision.Invalidated(Admission.CONTEXT_CHANGED))
                return
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                complete(timedOut)
                return
            }
            try {
                executor.execute {
                    if (finished.get() || SystemClock.elapsedRealtime() >= deadline) return@execute
                    val reply = runCatching {
                        resolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_RECORD_DAILY_LAUNCH,
                            packageName, Bundle().apply {
                                putString(RuleContract.KEY_DAILY_LAUNCH_REQUEST_ID, request.id)
                                putString(RuleContract.KEY_DAILY_LAUNCH_REQUEST_DAY, request.day.toString())
                                putLong(RuleContract.KEY_VERSION, request.ruleVersion)
                                putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, request.modeGeneration)
                                putLong(RuleContract.KEY_RULESET_GENERATION, request.rulesetGeneration)
                                putLong(RuleContract.KEY_DAILY_LAUNCH_DEADLINE_ELAPSED, deadline)
                                if (nonRoot) putBoolean(RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT, true)
                            })?.let {
                            Admission.Reply(it.getBoolean(RuleContract.KEY_OK, false),
                                it.getInt(RuleContract.KEY_DAILY_LAUNCH_USED, -1),
                                it.getInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT, -1),
                                it.getString("reason").orEmpty())
                        }
                    }.getOrNull()
                    handler.post {
                        if (finished.get()) return@post
                        if (SystemClock.elapsedRealtime() >= deadline) {
                            complete(timedOut)
                            return@post
                        }
                        when (val decision = Admission.decide(reply, number)) {
                            is Admission.Decision.Retry -> {
                                retry = Runnable { runAttempt(number + 1) }.also {
                                    handler.postDelayed(it, decision.afterMillis)
                                }
                            }
                            else -> complete(decision)
                        }
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                complete(timedOut)
            }
        }
        timeout = Runnable { complete(timedOut) }.also { handler.postDelayed(it, Admission.TIMEOUT_MILLIS) }
        runAttempt(1)
    }
}
