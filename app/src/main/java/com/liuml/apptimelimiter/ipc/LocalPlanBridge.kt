package com.liuml.apptimelimiter.ipc

import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import android.os.SystemClock
import com.liuml.apptimelimiter.core.LocalPlanSessionPolicy
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Process-local display capability. A submitted choice is NOT a manager authorization. */
object LocalPlanBridge {
    const val READ = "READ"
    const val RECEIPT = "RECEIPT"
    const val CLAIM = "CLAIM"
    const val SUBMIT = "SUBMIT"
    const val DRAFT = "DRAFT"
    const val CLOSE = "CLOSE"
    const val KEY_SESSION_ID = "sessionId"
    const val KEY_OWNER = "owner"
    const val KEY_REQUEST_ID = "requestId"
    const val KEY_ACTION = "action"
    const val KEY_MILLIS = "millis"
    const val KEY_DRAFT_MILLIS = "draftMillis"
    const val KEY_DRAFT_EXTENSION = "draftExtension"
    const val KEY_OK = "ok"
    const val KEY_REASON = "reason"
    const val KEY_COMPLETED_ACTION = "completedAction"
    const val KEY_PLAN_MILLIS = "planMillis"
    const val KEY_CREATED_ELAPSED = "createdElapsed"
    const val KEY_EXPIRES_ELAPSED = "expiresElapsed"
    const val KEY_BOOT = "boot"
    const val RECEIPT_FOUND = "receipt_found"
    const val RECEIPT_NOT_FOUND = "receipt_not_found"
    const val REQUEST_TIMEOUT_MILLIS = 5_000L
    private const val DESCRIPTOR = "com.liuml.apptimelimiter.LocalPlanBridge"
    private const val TRANSACTION = IBinder.FIRST_CALL_TRANSACTION
    private const val MAX_PARCEL_BYTES = 65_536
    // A process incarnation, not Settings.BOOT_COUNT. A Binder cannot survive process death/reboot.
    private val processBoot = UUID.randomUUID().toString()
    private val transport = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS,
        ArrayBlockingQueue(32), { runnable -> Thread(runnable, "local-plan-bridge").apply { isDaemon = true } })
        .apply { allowCoreThreadTimeOut(true) }

    class Session(
        private val managerUid: Int,
        initial: Bundle,
        private val isCurrent: () -> Boolean,
        private val onDecision: (String, Long, Boolean?) -> Unit,
        private val onPresentationClosed: () -> Unit,
        private val canChoose: () -> Boolean = { true },
    ) {
        private val main = Handler(Looper.getMainLooper())
        private val display: Bundle
        private val policy: LocalPlanSessionPolicy

        init {
            requireMain()
            // The module package may be invisible to the target process (Android 11 package
            // visibility), so resolving it must never abort the in-process local dialog. The uid is
            // only used to vet binder callers; when it cannot be resolved the binder path rejects
            // every caller instead of trusting them.
            display = displayPayload(initial)
            val session = display.getString(KEY_SESSION_ID).orEmpty()
            require(runCatching { UUID.fromString(session).toString() == session }.getOrDefault(false)) {
                "invalid_session_id"
            }
            policy = LocalPlanSessionPolicy(SystemClock.elapsedRealtime(),
                display.takeIf { it.containsKey("maxPlanMillis") }?.getLong("maxPlanMillis")?.takeIf { it >= 0L },
                display.getBoolean("allowSkip", false), display.getLong("waitSeconds") * 1_000L,
                display.getBoolean("planningEnabled", true),
                display.takeIf { it.containsKey(RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED) }
                    ?.getBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED))
        }

        val binder = endpoint(managerUid, ::remote)

        fun readLocal(): Bundle {
            requireMain()
            return snapshot(policy.read(SystemClock.elapsedRealtime(), current()))
        }

        /** Returns zero after invalidation/expiry/completion. Only an unfinished session can claim. */
        fun claimLocal(): Long {
            requireMain()
            val result = policy.claim(SystemClock.elapsedRealtime(), current())
            return result.owner.takeIf { result.ok && result.completedAction == null } ?: 0L
        }

        fun submitLocal(owner: Long, requestId: String, action: String, millis: Long, extensionChoice: Boolean? = null): Bundle {
            requireMain()
            if (action != "EXIT" && !canChoose()) return failure("target_not_paused")
            val result = policy.submit(owner, requestId, action, millis, SystemClock.elapsedRealtime(), current(), extensionChoice)
            if (result.deliver) {
                if (runCatching { onDecision(action, millis, result.extensionChoice) }.isFailure) {
                    policy.deliveryFailed()
                    return snapshot(policy.read(SystemClock.elapsedRealtime(), true))
                }
                policy.deliverySucceeded()
            }
            return snapshot(result)
        }

        fun updateDraft(millis: Long?) {
            requireMain()
            val state = policy.read(SystemClock.elapsedRealtime(), current())
            if (!state.ok || state.completedAction != null || !validDraft(millis)) return
            setDraft(millis)
        }

        fun invalidate() { requireMain(); policy.invalidate() }

        fun closePresentationLocal(): Bundle {
            requireMain()
            if (policy.dismissPresentation()) runCatching { onPresentationClosed() }
            return snapshot(policy.read(SystemClock.elapsedRealtime(), true))
        }

        private fun current(): Boolean = runCatching(isCurrent).getOrDefault(false)

        private fun remote(method: String, extras: Bundle): Bundle = runCatching {
            requireMain()
            if (extras.getString(KEY_SESSION_ID) != display.getString(KEY_SESSION_ID))
                return@runCatching failure("session_changed")
            when (method) {
                READ -> readLocal()
                RECEIPT -> readReceipt(extras)
                CLAIM -> snapshot(policy.claim(SystemClock.elapsedRealtime(), current()))
                SUBMIT -> submitLocal(extras.getLong(KEY_OWNER), extras.getString(KEY_REQUEST_ID).orEmpty(),
                    extras.getString(KEY_ACTION).orEmpty(), extras.getLong(KEY_MILLIS),
                    extras.takeIf { it.containsKey(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE) }
                        ?.getBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE))
                DRAFT -> {
                    val state = policy.edit(extras.getLong(KEY_OWNER), SystemClock.elapsedRealtime(), current())
                    val value = extras.takeIf { it.containsKey(KEY_DRAFT_MILLIS) }?.getLong(KEY_DRAFT_MILLIS)
                    if (!state.ok) snapshot(state)
                    else if (!validDraft(value)) snapshot(state.copy(ok = false, reason = "invalid_selection"))
                    else {
                        setDraft(value)
                        if (display.containsKey(RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED) &&
                            extras.containsKey(KEY_DRAFT_EXTENSION))
                            display.putBoolean(KEY_DRAFT_EXTENSION, extras.getBoolean(KEY_DRAFT_EXTENSION))
                        snapshot(state)
                    }
                }
                CLOSE -> closePresentationLocal()
                else -> failure("invalid_method")
            }
        }.getOrElse { failure("invalid_request") }

        private fun readReceipt(extras: Bundle): Bundle {
            val owner = extras.getLong(KEY_OWNER)
            val requestId = extras.getString(KEY_REQUEST_ID).orEmpty()
            val action = extras.getString(KEY_ACTION).orEmpty()
            if (owner <= 0L || !LocalPlanSessionPolicy.validRequestId(requestId) ||
                action !in setOf("CONFIRM", "SKIP", "EXIT")) return failure("invalid_request")
            val delivered = policy.deliveredAction(owner, requestId, action)
            return Bundle().apply {
                putString(KEY_SESSION_ID, display.getString(KEY_SESSION_ID))
                putString(KEY_BOOT, processBoot)
                putLong(KEY_OWNER, owner)
                putString(KEY_REQUEST_ID, requestId)
                putString(KEY_ACTION, action)
                putBoolean(KEY_OK, delivered != null)
                putString(KEY_REASON, if (delivered != null) RECEIPT_FOUND else RECEIPT_NOT_FOUND)
                putString(KEY_COMPLETED_ACTION, delivered)
            }
        }

        private fun setDraft(value: Long?) {
            if (value == null) display.remove(KEY_DRAFT_MILLIS) else display.putLong(KEY_DRAFT_MILLIS, value)
        }

        private fun snapshot(result: LocalPlanSessionPolicy.Result): Bundle = Bundle(display).apply {
            // Do not share the mutable list with local callers or the original initial Bundle.
            display.getStringArrayList("usageLines")?.let { putStringArrayList("usageLines", ArrayList(it)) }
            putLong(KEY_OWNER, result.owner)
            putString(KEY_COMPLETED_ACTION, result.completedAction)
            putLong(KEY_PLAN_MILLIS, result.planMillis)
            result.extensionChoice?.let { putBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE, it) }
            putBoolean(KEY_OK, result.ok)
            putString(KEY_REASON, result.reason)
            putLong(KEY_CREATED_ELAPSED, policy.createdElapsed)
            putLong(KEY_EXPIRES_ELAPSED, policy.expiresElapsed)
            putString(KEY_BOOT, processBoot)
        }
    }

    internal fun endpoint(managerUid: Int, remote: (String, Bundle) -> Bundle): IBinder {
        val main = Handler(Looper.getMainLooper())
        val pendingTransport = AtomicInteger()
        return object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != TRANSACTION || flags and IBinder.FLAG_ONEWAY == 0 ||
                    Binder.getCallingUid() != managerUid || data.dataSize() > MAX_PARCEL_BYTES) return false
                return runCatching {
                    data.enforceInterface(DESCRIPTOR)
                    val receiver = ResultReceiver.CREATOR.createFromParcel(data)
                    val method = data.readString().orEmpty()
                    val deadline = data.readLong()
                    val extras = data.readBundle(LocalPlanBridge::class.java.classLoader) ?: Bundle()
                    if (data.dataAvail() != 0) return@runCatching false
                    if (pendingTransport.incrementAndGet() > 16) {
                        pendingTransport.decrementAndGet()
                        receiver.send(0, failure("busy"))
                        return@runCatching true
                    }
                    val posted = main.post {
                        try {
                            val now = SystemClock.elapsedRealtime()
                            val result = if (now >= deadline || deadline - now > REQUEST_TIMEOUT_MILLIS)
                                failure("timeout") else runCatching { remote(method, extras) }.getOrElse { failure("invalid_request") }
                            runCatching { receiver.send(if (result.getBoolean(KEY_OK)) 1 else 0, result) }
                        } finally { pendingTransport.decrementAndGet() }
                    }
                    if (!posted) pendingTransport.decrementAndGet()
                    posted
                }.getOrDefault(false)
            }
        }

    }

    /** Never waits for Binder or a reply on the caller thread. callback runs once on handler. */
    @JvmStatic
    fun request(binder: IBinder, method: String, extras: Bundle, handler: Handler, callback: (Bundle) -> Unit) {
        val deadline = SystemClock.elapsedRealtime() + REQUEST_TIMEOUT_MILLIS
        val payload = runCatching { Bundle(extras) }.getOrNull()
        handler.post {
            var done = false
            lateinit var timeout: Runnable
            fun complete(result: Bundle) {
                if (done) return
                done = true
                handler.removeCallbacks(timeout)
                callback(result)
            }
            timeout = Runnable { complete(failure("timeout")) }
            handler.postDelayed(timeout, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            if (payload == null) { complete(failure("invalid_request")); return@post }
            val receiver = object : ResultReceiver(handler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    complete(resultData ?: failure("unavailable"))
                }
            }
            runCatching {
                transport.execute {
                    val data = Parcel.obtain()
                    val reason = try {
                        if (SystemClock.elapsedRealtime() >= deadline) "timeout"
                        else if (!binder.isBinderAlive) "dead_process"
                        else {
                            data.writeInterfaceToken(DESCRIPTOR)
                            receiver.writeToParcel(data, 0)
                            data.writeString(method)
                            data.writeLong(deadline)
                            data.writeBundle(payload)
                            if (data.dataSize() > MAX_PARCEL_BYTES) "invalid_request"
                            else if (!binder.transact(TRANSACTION, data, null, IBinder.FLAG_ONEWAY)) "transport_failed"
                            else null
                        }
                    } catch (_: android.os.DeadObjectException) { "dead_process" }
                    catch (_: Exception) { "transport_failed" }
                    finally { data.recycle() }
                    if (reason != null) handler.post { complete(failure(reason)) }
                }
            }.onFailure { complete(failure("busy")) }
        }
    }

    private fun validDraft(value: Long?): Boolean = value == null || value in 1L..LocalPlanSessionPolicy.MAX_PLAN_MILLIS
    private fun requireMain() = check(Looper.myLooper() == Looper.getMainLooper()) { "local_plan_requires_main" }
    private fun failure(reason: String) = Bundle().apply { putBoolean(KEY_OK, false); putString(KEY_REASON, reason) }

    /** Copy only the public presentation contract; never export arbitrary host extras. */
    private fun displayPayload(initial: Bundle): Bundle = Bundle().apply {
        listOf("package", "themeMode", "themeColor", "quote", "feedback", KEY_SESSION_ID).forEach { key ->
            if (initial.containsKey(key)) {
                val value = initial.getString(key)
                require(value == null || value.length <= 2_048) { "display_string_too_long" }
                putString(key, value)
            }
        }
        listOf("english", "allowSkip", "replan", "planningEnabled", RuleContract.KEY_PRE_OPEN_EXTENSION_ENABLED, KEY_DRAFT_EXTENSION).forEach { if (initial.containsKey(it)) putBoolean(it, initial.getBoolean(it)) }
        putLong("waitSeconds", initial.getLong("waitSeconds").coerceIn(0L, 300L))
        listOf("maxPlanMillis", KEY_DRAFT_MILLIS).forEach { if (initial.containsKey(it)) putLong(it, initial.getLong(it)) }
        if (initial.containsKey("usageLines")) {
            val lines = initial.getStringArrayList("usageLines")
            require(lines == null || (lines.size <= 32 && lines.all { it.length <= 1_024 })) { "usage_lines_too_long" }
            putStringArrayList("usageLines", lines?.let { ArrayList(it) })
        }
    }
}
