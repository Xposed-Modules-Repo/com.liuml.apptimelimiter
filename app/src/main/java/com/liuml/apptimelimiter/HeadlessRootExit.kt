package com.liuml.apptimelimiter

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.xposedstatus.ScopeSyncCoordinator
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Only a successful Root job can request exit, and only in a headless, OS-cached process. */
internal object HeadlessRootExit {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var openedUi = false
    private var activityTracking = false
    private var inFlight = 0
    private var generation = 0L

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) { openedUi = true }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        activityTracking = true
    }

    fun beginWork(): AutoCloseable {
        synchronized(lock) { inFlight++; generation++ }
        val open = AtomicBoolean(true)
        return AutoCloseable {
            if (open.compareAndSet(true, false)) synchronized(lock) { inFlight--; generation++ }
        }
    }

    fun afterSuccess() {
        val attempts = AtomicInteger()
        var lastIdleGeneration = -1L
        val probe = object : Runnable {
            override fun run() {
                if (!activityTracking || openedUi) {
                    Log.i(TAG, "ROOT_AUTHORITY_RETAINED reason=activity_or_unknown pid=${Process.myPid()}")
                    return
                }
                synchronized(lock) {
                    val state = ActivityManager.RunningAppProcessInfo()
                    val cached = runCatching {
                        ActivityManager.getMyMemoryState(state)
                        state.pid == Process.myPid() &&
                            state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
                    }.getOrDefault(false)
                    val idle = cached && inFlight == 0 && AuthorityStartup.state.value &&
                        AuthorityStartup.isReady && DiagnosticsRepository.writerIdle() &&
                        ScopeSyncCoordinator.initializedWorkIdle()
                    if (idle && generation == lastIdleGeneration) {
                        Log.i(TAG, "ROOT_AUTHORITY_EXIT pid=${Process.myPid()} importance=${state.importance}")
                        Process.killProcess(Process.myPid())
                        return
                    }
                    lastIdleGeneration = if (idle) generation else -1L
                    if (attempts.incrementAndGet() < 12) main.postDelayed(this, 750L)
                    else Log.i(TAG, "ROOT_AUTHORITY_RETAINED reason=busy_or_unknown pid=${Process.myPid()} importance=${state.importance} tasks=$inFlight")
                }
            }
        }
        main.postDelayed(probe, 750L)
    }

    private const val TAG = "TimeStop-RootSchedule"
}
