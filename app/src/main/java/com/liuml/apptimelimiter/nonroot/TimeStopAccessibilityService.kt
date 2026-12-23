package com.liuml.apptimelimiter.nonroot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.util.Log
import androidx.core.content.ContextCompat
import com.liuml.apptimelimiter.AuthorityStartup
import com.liuml.apptimelimiter.data.NonRootCompatibilityMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

class TimeStopAccessibilityService : AccessibilityService() {
    private var coordinator: ForegroundControlCoordinator? = null
    private var receiverRegistered = false
    private var packageReceiverRegistered = false
    private var compatibilityMode = NonRootCompatibilityMode.STANDARD
    private val startupWindows = AccessibilityStartupWindowBuffer()
    private val startup = AccessibilityCoordinatorStartup(
        CoroutineScope(Dispatchers.Main), AuthorityStartup.readiness, ::connectCoordinator,
    )

    private val environmentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    startupWindows.invalidate(SystemClock.uptimeMillis())
                    coordinator?.onScreenInteractiveChanged(false)
                }
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT,
                -> coordinator?.onScreenInteractiveChanged(isInteractive())
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_DATE_CHANGED,
                -> {
                    startupWindows.invalidate(SystemClock.uptimeMillis())
                    coordinator?.onTimeEnvironmentChanged()
                }
                com.liuml.apptimelimiter.ipc.PomodoroAlarmReceiver.ACTION_STATE_CHANGED ->
                    coordinator?.onPomodoroStateChanged()
            }
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            coordinator?.refreshHomePackages()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        startupWindows.start(SystemClock.uptimeMillis())
        registerEnvironmentReceiver()
        AuthorityStartup.ensureStarted(applicationContext)
        if (!AuthorityStartup.isReady) Log.i("TimeStop", "ACCESSIBILITY_AUTHORITY_PENDING")
        startup.start()
    }

    private fun connectCoordinator() {
        coordinator?.destroy()
        val connected = ForegroundControlCoordinator(this)
        coordinator = connected
        activeService = WeakReference(this)
        applyConfiguredEventTypes()
        registerPackageReceiver()
        val interactive = isInteractive()
        connected.onScreenInteractiveChanged(interactive)
        NonRootProtectionStatusRepository.get(this).notifyServiceConnectionChanged(true)
        val startupWindow = startupWindows.take(SystemClock.uptimeMillis(), interactive)
        Log.i("TimeStop", "ACCESSIBILITY_COORDINATOR_READY startupWindowPending=${startupWindow != null}")
        if (interactive) connected.recoverStartupForeground(startupWindow, ::isInteractive)
        if (RuleRepository(this).getGlobalSettings().diagnosticsEnabled) {
            DiagnosticsRepository(this).append(
                level = "INFO",
                packageName = packageName,
                event = "NON_ROOT_SERVICE_CONNECTED",
                message = "Accessibility service connected; content retrieval disabled",
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val active = coordinator
        val eventType = event.eventType
        if (active == null) {
            rememberStartupWindow(event, eventType)
            return
        }
        val source = ForegroundSignalPolicy.sourceForEvent(
            eventType = eventType,
            mode = compatibilityMode,
        ) ?: return
        NonRootProtectionStatusRepository.get(this).recordAccessibilitySignal(source)
        val packageName = AccessibilityForegroundEventPolicy.packageForForegroundEvent(
            eventType = eventType,
            packageName = event.packageName,
            ownPackageName = packageName,
            ignoreOwnPackageWindowEvent = active.shouldIgnoreOwnOverlayWindowEvents(),
            compatibilityMode = compatibilityMode,
        ) ?: return
        active.onForegroundSignal(
            packageName = packageName,
            eventType = eventType,
            source = source,
            observedAtMillis = System.currentTimeMillis(),
        )
    }

    private fun rememberStartupWindow(event: AccessibilityEvent, eventType: Int) {
        // Before authority is ready, accept only the window event types already enabled in
        // the service XML. Content events still use the configured, live confirmation path.
        val source = ForegroundSignalPolicy.sourceForEvent(eventType, NonRootCompatibilityMode.STANDARD) ?: return
        val packageName = AccessibilityForegroundEventPolicy.packageForForegroundEvent(
            eventType, event.packageName, packageName,
        )
        val nowUptime = SystemClock.uptimeMillis()
        val eventUptime = event.eventTime
        val window = packageName?.let { AccessibilityStartupWindowBuffer.Window(it, eventType, source) }
        startupWindows.offer(window, eventUptime, nowUptime, isInteractive())
    }

    override fun onInterrupt() {
        startupWindows.invalidate(SystemClock.uptimeMillis())
        coordinator?.onServiceInterrupted()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnectCoordinator()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnectCoordinator()
        if (receiverRegistered) {
            runCatching { unregisterReceiver(environmentReceiver) }
            receiverRegistered = false
        }
        if (packageReceiverRegistered) {
            runCatching { unregisterReceiver(packageReceiver) }
            packageReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun disconnectCoordinator() {
        startup.stop()
        startupWindows.stop()
        val published = activeService?.get() === this
        if (published) activeService = null
        coordinator?.destroy()
        coordinator = null
        if (published) {
            NonRootProtectionStatusRepository.get(this).notifyServiceConnectionChanged(false)
            Log.i("TimeStop", "ACCESSIBILITY_COORDINATOR_DISCONNECTED")
        }
    }

    private fun registerEnvironmentReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(com.liuml.apptimelimiter.ipc.PomodoroAlarmReceiver.ACTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(this, environmentReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    private fun registerPackageReceiver() {
        if (packageReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(packageReceiver, filter)
        }
        packageReceiverRegistered = true
    }

    private fun isInteractive(): Boolean =
        getSystemService(PowerManager::class.java)?.isInteractive == true &&
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true

    private fun applyConfiguredEventTypes() {
        val settings = RuleRepository(this).getGlobalSettings()
        val configured = settings.nonRootCompatibilityMode
        compatibilityMode = configured
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes =
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                if (configured == NonRootCompatibilityMode.ENHANCED_EVENTS) {
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                } else {
                    0
                }
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.notificationTimeout = ACCESSIBILITY_NOTIFICATION_TIMEOUT_MILLIS
        info.flags = 0
        runCatching { setServiceInfo(info) }
            .onFailure { error ->
                if (settings.diagnosticsEnabled) {
                    DiagnosticsRepository(this).append(
                        level = "ERROR",
                        packageName = packageName,
                        event = "NON_ROOT_SERVICE_INFO_APPLY_FAILED",
                        message = "mode=$configured, cause=${error.javaClass.name}",
                    )
                }
            }
    }

    companion object {
        @Volatile
        private var activeService: WeakReference<TimeStopAccessibilityService>? = null

        fun notifyRestrictionPageShown(targetPackage: String, attemptId: String): Boolean =
            activeService?.get()?.coordinator?.onRestrictionPageShown(targetPackage, attemptId) == true

        fun notifyRestrictionPageClosed(targetPackage: String) {
            activeService?.get()?.coordinator?.onRestrictionPageClosed(targetPackage)
        }

        fun refreshConfiguration() {
            val service = activeService?.get() ?: return
            if (Looper.myLooper() == Looper.getMainLooper()) {
                service.applyConfiguredEventTypes()
            } else {
                MAIN_HANDLER.post {
                    activeService?.get()
                        ?.takeIf { it === service }
                        ?.applyConfiguredEventTypes()
                }
            }
        }

        fun notifyProtectionModeChanged(
            mode: com.liuml.apptimelimiter.data.ProtectionMode,
            generation: Long,
        ) {
            activeService?.get()?.coordinator?.onProtectionModeChanged(mode, generation)
        }

        fun isServiceConnected(): Boolean = activeService?.get() != null

        private val MAIN_HANDLER = Handler(Looper.getMainLooper())
        private const val ACCESSIBILITY_NOTIFICATION_TIMEOUT_MILLIS = 100L
    }
}
