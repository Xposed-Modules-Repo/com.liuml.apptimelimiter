package com.liuml.apptimelimiter.ipc

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.*
import com.liuml.apptimelimiter.core.TargetTaskExitPolicy
import com.liuml.apptimelimiter.core.TargetWindowMode
import com.liuml.apptimelimiter.core.IndependentExtensionBinding

/** A capability for one original task. The manager cannot supply another task or a command. */
class TargetTaskExitBridge internal constructor(
    activity: Activity,
    private val managerUid: Int,
    private val onConfirmedClosed: (() -> Unit)? = null,
    private val isAcceptedPresentation: ((IndependentExtensionBinding) -> Boolean)? = null,
    private val stillCurrent: () -> Boolean,
) : Binder() {
    private val context = activity.applicationContext
    val boundTaskId = activity.taskId
    val windowMode: TargetWindowMode = activityMode(activity)
    private val handler = Handler(Looper.getMainLooper())
    private var closing = false
    private var confirmedClosed = false
    private var unverifiedCallerLogged = false

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == CHECK_ORIGINAL_TASK) {
            if (managerUid <= 0 || Binder.getCallingUid() != managerUid) return false
            val acceptedPresentation = isAcceptedPresentation ?: return false
            data.enforceInterface(DESCRIPTOR)
            val requested = IndependentExtensionBinding(data.readString().orEmpty(), data.readString().orEmpty(),
                data.readInt(), data.readInt())
            val deadline = data.readLong()
            val receiver = ResultReceiver.CREATOR.createFromParcel(data)
            handler.post {
                val observed = runCatching {
                    if (deadline - SystemClock.elapsedRealtime() !in 1L..CHECK_TIMEOUT_MILLIS ||
                        closing || confirmedClosed || !stillCurrent() || requested.originalTask != boundTaskId ||
                        !acceptedPresentation(requested)) return@runCatching 0L
                    val manager = context.getSystemService(ActivityManager::class.java) ?: return@runCatching 0L
                    val info = manager.appTasks.singleOrNull { taskId(it.taskInfo) == boundTaskId }?.taskInfo
                        ?: return@runCatching 0L
                    if (!TargetTaskExitPolicy.matches(context.packageName, boundTaskId, Process.myUid() / 100000,
                            info.baseActivity?.packageName, taskId(info), Process.myUid() / 100000)) return@runCatching 0L
                    SystemClock.elapsedRealtime().takeIf { it < deadline } ?: 0L
                }.getOrDefault(0L)
                receiver.send(if (observed > 0L) TASK_PRESENT else FAILED, Bundle().apply {
                    putLong(TASK_OBSERVED, observed)
                })
            }
            return true
        }
        if (code == RETURN) {
            // Returning to a window requires an authenticated manager caller and this task only.
            if (managerUid <= 0 || Binder.getCallingUid() != managerUid) return false
            data.enforceInterface(DESCRIPTOR)
            val expiresAt = data.readLong()
            val receiver = ResultReceiver.CREATOR.createFromParcel(data)
            handler.post {
                val returned = runCatching {
                    if (expiresAt - SystemClock.elapsedRealtime() !in 1L..1_500L ||
                        closing || confirmedClosed || !stillCurrent()) return@runCatching false
                    val manager = context.getSystemService(ActivityManager::class.java) ?: return@runCatching false
                    val task = manager.appTasks.singleOrNull { taskId(it.taskInfo) == boundTaskId }
                        ?: return@runCatching false
                    val info = task.taskInfo ?: return@runCatching false
                    if (!TargetTaskExitPolicy.matches(context.packageName, boundTaskId,
                            Process.myUid() / 100000, info.baseActivity?.packageName,
                            taskId(info), Process.myUid() / 100000)) return@runCatching false
                    task.moveToFront()
                    true
                }.getOrDefault(false)
                receiver.send(if (returned) RETURN_REQUESTED else FAILED, null)
            }
            return true
        }
        if (code != CLOSE) return false
        // An unknown manager uid (the module package may be invisible to the target, Android 11+)
        // must not disable the exit capability: the caller is still bound by `stillCurrent()` and
        // TargetTaskExitPolicy, and closes only the task this bridge was created for.
        if (managerUid > 0 && Binder.getCallingUid() != managerUid) return false
        if (managerUid <= 0 && !unverifiedCallerLogged) {
            unverifiedCallerLogged = true
            android.util.Log.w(
                "AppTimeLimiter",
                "EXIT_BRIDGE_UNVERIFIED_CALLER caller=${Binder.getCallingUid()} task=$boundTaskId",
            )
        }
        data.enforceInterface(DESCRIPTOR)
        val receiver = ResultReceiver.CREATOR.createFromParcel(data)
        handler.post {
            if (confirmedClosed) { receiver.send(CLOSED, null); return@post }
            if (!stillCurrent()) { receiver.send(FAILED, null); return@post }
            val manager = context.getSystemService(ActivityManager::class.java)
                ?: run { receiver.send(FAILED, null); return@post }
            val task = runCatching { manager.appTasks.singleOrNull { taskId(it.taskInfo) == boundTaskId } }
                .getOrElse { receiver.send(FAILED, null); return@post }
            if (task == null) { confirmClosed(receiver); return@post }
            val info = runCatching { task.taskInfo }.getOrNull()
            // A target at the top does not prove ownership of the task below it.
            val owner = info?.baseActivity?.packageName
            if (info == null || !TargetTaskExitPolicy.matches(context.packageName, boundTaskId,
                    Process.myUid() / 100000, owner, taskId(info), Process.myUid() / 100000)) {
                receiver.send(FAILED, null); return@post
            }
            if (!closing) {
                closing = true
                if (runCatching { task.finishAndRemoveTask() }.isFailure) {
                    closing = false; receiver.send(FAILED, null); return@post
                }
            }
            fun confirm(attempt: Int) {
                val remaining = runCatching { manager.appTasks.any { taskId(it.taskInfo) == boundTaskId } }.getOrNull()
                when {
                    remaining == false -> confirmClosed(receiver)
                    // finishAndRemoveTask is asynchronous on some OEM task managers.
                    // Keep the capability in-flight long enough to observe the removal
                    // instead of reporting a false failure that invites repeated taps.
                    attempt >= 30 || remaining == null -> { closing = false; receiver.send(FAILED, null) }
                    else -> handler.postDelayed({ confirm(attempt + 1) }, 100L)
                }
            }
            confirm(0)
        }
        return true
    }

    private fun confirmClosed(receiver: ResultReceiver) {
        if (!confirmedClosed && onConfirmedClosed != null) {
            confirmedClosed = true
            runCatching(onConfirmedClosed)
        }
        receiver.send(CLOSED, null)
    }

    companion object {
        const val EXTRA = "target_task_exit_bridge"
        const val MODE = "target_window_mode"
        const val TASK_ID = "target_task_id"
        const val CLOSED = 1
        const val FAILED = 0
        const val REQUEST_DEADLINE_MILLIS = 6_000L
        const val CONFIRMATION_TIMEOUT_MILLIS = 6_000L
        private const val CLOSE = IBinder.FIRST_CALL_TRANSACTION
        private const val RETURN = CLOSE + 1
        private const val RETURN_REQUESTED = 2
        private const val CHECK_ORIGINAL_TASK = RETURN + 1
        private const val TASK_PRESENT = 3
        private const val TASK_OBSERVED = "observed"
        private const val CHECK_TIMEOUT_MILLIS = 750L
        internal const val PRESENTATION_REPLY = "visibility_acceptance_reply"
        internal const val PRESENTATION_ACCEPTED = 1
        private const val PRESENTATION_ID = "visibility_presentation"
        private const val PRESENTATION_TASK = "visibility_page_task"
        private const val DESCRIPTOR = "com.liuml.apptimelimiter.TargetTaskExit"

        internal fun writePresentation(to: Bundle, binding: IndependentExtensionBinding) {
            to.putString(com.liuml.apptimelimiter.LimitBlockActivity.EXTRA_LAUNCH_ATTEMPT_ID, binding.attempt)
            to.putString(PRESENTATION_ID, binding.presentation)
            to.putInt(PRESENTATION_TASK, binding.pageTask)
            to.putInt(TASK_ID, binding.originalTask)
        }

        internal fun readPresentation(from: Bundle?): IndependentExtensionBinding? = from?.let {
            IndependentExtensionBinding(
                it.getString(com.liuml.apptimelimiter.LimitBlockActivity.EXTRA_LAUNCH_ATTEMPT_ID).orEmpty(),
                it.getString(PRESENTATION_ID).orEmpty(), it.getInt(PRESENTATION_TASK, -1), it.getInt(TASK_ID, -1),
            )
        }

        internal fun readPresentationReply(from: Bundle?): ResultReceiver? = runCatching {
            @Suppress("DEPRECATION")
            (from?.getParcelable(PRESENTATION_REPLY) as? ResultReceiver)
        }.getOrNull()

        /** One-way request. Neither main queue waits for the other, including on timeout. */
        internal fun checkOriginalTask(
            binder: IBinder, binding: IndependentExtensionBinding, handler: Handler, complete: (Long) -> Unit,
        ) {
            val started = SystemClock.elapsedRealtime()
            val deadline = started + CHECK_TIMEOUT_MILLIS
            var finished = false
            fun deliver(observed: Long) {
                if (finished) return
                finished = true
                complete(observed)
            }
            val receiver = object : ResultReceiver(handler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    val now = SystemClock.elapsedRealtime()
                    val observed = resultData?.getLong(TASK_OBSERVED) ?: 0L
                    deliver(if (resultCode == TASK_PRESENT && observed in started..now && now < deadline) observed else 0L)
                }
            }
            val data = Parcel.obtain()
            val sent = try {
                data.writeInterfaceToken(DESCRIPTOR)
                data.writeString(binding.attempt)
                data.writeString(binding.presentation)
                data.writeInt(binding.pageTask)
                data.writeInt(binding.originalTask)
                data.writeLong(deadline)
                receiver.writeToParcel(data, 0)
                binder.transact(CHECK_ORIGINAL_TASK, data, null, IBinder.FLAG_ONEWAY)
            } catch (_: Exception) { false } finally { data.recycle() }
            if (sent) handler.postDelayed({ deliver(0L) }, CHECK_TIMEOUT_MILLIS) else deliver(0L)
        }

        /** Manager-owned capability: the caller cannot choose a package, user or task. */
        fun managerBridge(executor: java.util.concurrent.Executor, stillCurrent: () -> Boolean,
            close: () -> Boolean): IBinder = object : Binder() {
            private val main = Handler(Looper.getMainLooper())
            private var inFlight = false
            private var closed = false
            private val receivers = mutableListOf<ResultReceiver>()
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != CLOSE || Binder.getCallingUid() != Process.myUid()) return false
                data.enforceInterface(DESCRIPTOR)
                val receiver = ResultReceiver.CREATOR.createFromParcel(data)
                main.post {
                    if (closed) { receiver.send(CLOSED, null); return@post }
                    if (!stillCurrent() || receivers.size >= 8) { receiver.send(FAILED, null); return@post }
                    receivers.add(receiver)
                    if (inFlight) return@post
                    inFlight = true
                    val latestStart = SystemClock.elapsedRealtime() + REQUEST_DEADLINE_MILLIS
                    runCatching { executor.execute {
                        // Do not start a late Root/Shizuku action after the page timed out.
                        val result = SystemClock.elapsedRealtime() <= latestStart && runCatching(close).getOrDefault(false)
                        main.post {
                            inFlight = false
                            closed = result
                            // Task removal itself changes foreground state. Report confirmed
                            // closure even then; the page's generation guards stale callbacks.
                            receivers.toList().forEach { it.send(if (result) CLOSED else FAILED, null) }
                            receivers.clear()
                        }
                    } }.onFailure {
                        inFlight = false
                        receivers.toList().forEach { it.send(FAILED, null) }
                        receivers.clear()
                    }
                }
                return true
            }
        }

        fun transport(source: Bundle?): Bundle = runCatching { Bundle().apply {
            putBinder(EXTRA, source?.getBinder(EXTRA))
            putString(MODE, source?.getString(MODE))
            putInt(TASK_ID, source?.getInt(TASK_ID, -1) ?: -1)
        } }.getOrDefault(Bundle())
        @Suppress("DEPRECATION")
        private fun taskId(info: ActivityManager.RecentTaskInfo?): Int {
            checkNotNull(info) { "task_info_unavailable" }
            return if (Build.VERSION.SDK_INT >= 29) info.taskId else info.id
        }

        internal fun returnToTarget(
            binder: IBinder, handler: Handler, receiptExpiresAt: Long, complete: (Boolean) -> Unit,
        ) {
            var finished = false
            fun deliver(result: Boolean) {
                if (finished) return
                finished = true
                complete(result)
            }
            val receiver = object : ResultReceiver(handler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) =
                    deliver(resultCode == RETURN_REQUESTED)
            }
            val data = Parcel.obtain()
            val sent = try {
                data.writeInterfaceToken(DESCRIPTOR)
                data.writeLong(minOf(receiptExpiresAt, SystemClock.elapsedRealtime() + 1_500L))
                receiver.writeToParcel(data, 0)
                binder.transact(RETURN, data, null, IBinder.FLAG_ONEWAY)
            } catch (_: Exception) { false } finally { data.recycle() }
            if (sent) handler.postDelayed({ deliver(false) }, 1_500L) else deliver(false)
        }

        fun request(binder: IBinder, receiver: ResultReceiver): Boolean {
            val data = Parcel.obtain()
            return try {
                data.writeInterfaceToken(DESCRIPTOR)
                // Marshal the framework receiver directly, never its app-specific subclass name.
                receiver.writeToParcel(data, 0)
                binder.transact(CLOSE, data, null, IBinder.FLAG_ONEWAY)
            } catch (_: Exception) { false } finally { data.recycle() }
        }

        fun request(binder: IBinder, handler: Handler, result: (Int) -> Unit): Boolean =
            request(binder, object : ResultReceiver(handler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) { result(resultCode) }
            })

        fun activityMode(activity: Activity): TargetWindowMode {
            val multi = activity.isInMultiWindowMode || activity.isInPictureInPictureMode
            val mode = windowingMode(activity)
            // Keep the existing exit policy independent of the Activity presentation policy.
            val windowedConfiguration = mode == 0 && com.liuml.apptimelimiter.core.WindowRestrictionPolicy
                .configurationIsWindowed(activity.resources.configuration.toString())
            val explicitFullscreen = mode == 0 && Regex("\\bmWindowingMode=fullscreen\\b")
                .containsMatchIn(activity.resources.configuration.toString())
            return TargetTaskExitPolicy.mode(if (explicitFullscreen) 1 else mode, multi || windowedConfiguration)
        }

        internal fun controlWindow(activity: Activity) =
            com.liuml.apptimelimiter.core.TaskControlWindowPolicy.classify(
                windowingMode(activity), activity.isInMultiWindowMode, activity.isInPictureInPictureMode,
                activity.resources.configuration.toString(),
            )

        private fun windowingMode(activity: Activity): Int =
            runCatching {
                val field = android.content.res.Configuration::class.java.getField("windowConfiguration")
                val window = field.get(activity.resources.configuration)
                window.javaClass.getMethod("getWindowingMode").invoke(window) as Int
            }.getOrDefault(0)
    }
}
