package com.liuml.apptimelimiter.ipc

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import com.liuml.apptimelimiter.core.RestrictionExecutionResult
import com.liuml.apptimelimiter.core.RestrictionRequest
import com.liuml.apptimelimiter.nonroot.RootExecutor
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** No UI or authoritative stores run in this private process. */
class RootExecutionService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val active = AtomicInteger()
    private var bound = false
    private lateinit var worker: HandlerThread
    private lateinit var endpoint: Messenger
    private val exit = Runnable {
        if (!bound && active.get() == 0) {
            Log.i("TimeStop-RootSchedule", "ROOT_WORKER_EXIT pid=${Process.myPid()} uid=${Process.myUid()}")
            Process.killProcess(Process.myPid())
        }
    }

    override fun onCreate() {
        super.onCreate()
        worker = HandlerThread("TimeStop-su").apply { start() }
        endpoint = Messenger(Handler(worker.looper) { command ->
            if (command.what != EXECUTE || command.sendingUid != Process.myUid()) return@Handler true
            active.incrementAndGet()
            try {
                val data = command.data
                val pkg = data.getString("package").orEmpty()
                val request = RestrictionRequest(
                    packageName = pkg, userId = data.getInt("user", -1),
                    reason = "xposed_root", incidentId = data.getString("incident").orEmpty(),
                    ruleVersion = 0L, groupVersion = 0L, modeGeneration = 0L, foregroundPackage = pkg,
                    foregroundGeneration = 0L, sessionId = "", allowDelay = false, allowPin = false, allowAd = false,
                )
                val result = RootExecutor(this).executeAuthorized(request)
                command.replyTo?.send(Message.obtain(null, RESULT, result.ordinal, Process.myPid()))
            } catch (error: Exception) {
                Log.w("TimeStop-RootSchedule", "ROOT_WORKER_FAILED pid=${Process.myPid()}", error)
            } finally {
                active.decrementAndGet()
                main.post { if (!bound) scheduleExit() }
            }
            true
        })
    }

    override fun onBind(intent: Intent): IBinder {
        bound = true
        main.removeCallbacks(exit)
        return endpoint.binder
    }

    override fun onUnbind(intent: Intent): Boolean {
        bound = false
        scheduleExit()
        return true
    }

    override fun onRebind(intent: Intent) {
        bound = true
        main.removeCallbacks(exit)
    }

    override fun onDestroy() {
        bound = false
        worker.quitSafely()
        scheduleExit()
        super.onDestroy()
    }

    private fun scheduleExit() {
        main.removeCallbacks(exit)
        main.postDelayed(exit, 500L)
    }

    companion object {
        internal const val EXECUTE = 1
        internal const val RESULT = 2
    }
}

/** Hold the worker until the authority has committed the result and queued its next alarm. */
internal class RootExecutionSession(private val context: Context) : Closeable {
    private val connected = CountDownLatch(1)
    @Volatile private var endpoint: Messenger? = null
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            endpoint = Messenger(service)
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) { endpoint = null }
    }
    private var bound = false

    fun execute(request: RestrictionRequest, stillValid: () -> Boolean): RestrictionExecutionResult {
        return runCatching {
            if (!bound) bound = context.bindService(
                Intent(context, RootExecutionService::class.java), connection, Context.BIND_AUTO_CREATE,
            )
            if (!bound || !connected.await(1, TimeUnit.SECONDS)) return RestrictionExecutionResult.FALLBACK_REQUIRED
            if (!stillValid()) return RestrictionExecutionResult.REJECTED
            val remote = endpoint ?: return RestrictionExecutionResult.FALLBACK_REQUIRED
            val complete = CountDownLatch(1)
            var result = RestrictionExecutionResult.FALLBACK_REQUIRED
            val receiver = Messenger(Handler(Looper.getMainLooper()) { reply ->
                if (reply.what == RootExecutionService.RESULT && reply.sendingUid == Process.myUid()) {
                    result = RestrictionExecutionResult.entries.getOrElse(reply.arg1) { result }
                    Log.i("TimeStop-RootSchedule", "ROOT_WORKER_RESULT worker_pid=${reply.arg2} result=$result")
                    complete.countDown()
                }
                true
            })
            remote.send(Message.obtain(null, RootExecutionService.EXECUTE).apply {
                replyTo = receiver
                data = Bundle().apply {
                    putString("package", request.packageName)
                    putInt("user", request.userId)
                    putString("incident", request.incidentId)
                }
            })
            if (complete.await(4_500L, TimeUnit.MILLISECONDS)) result else RestrictionExecutionResult.FALLBACK_REQUIRED
        }.getOrDefault(RestrictionExecutionResult.FALLBACK_REQUIRED)
    }

    override fun close() {
        if (bound) context.unbindService(connection)
        bound = false
    }
}
