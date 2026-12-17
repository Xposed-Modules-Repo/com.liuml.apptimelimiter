package com.liuml.apptimelimiter

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.os.SystemClock
import android.widget.FrameLayout
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.ipc.ResultReceiverTransport
import com.liuml.apptimelimiter.security.ControlActivityGuard
import com.liuml.apptimelimiter.xposed.TopWarningBanner
import com.liuml.apptimelimiter.xposed.WarningBannerKind

class TaskWarningActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var upstream: ResultReceiver? = null
    private var banner: TopWarningBanner? = null
    private var deadline = 0L
    private var announced = false
    private var actionSent = false
    private val update = Runnable { renderCountdown() }
    private val startupTimeout = Runnable {
        if (deadline == 0L) {
            upstream?.send(TaskControlLaunch.REJECTED, null)
            finish()
        }
    }
    private val callback = object : ResultReceiver(handler) {
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            if (isDestroyed || isFinishing) return
            when (resultCode) {
                CLOCK -> {
                    deadline = resultData?.getLong(DEADLINE) ?: 0L
                    renderCountdown()
                }
                CHALLENGE -> {
                    val token = resultData?.getString(ParentUnlockActivity.EXTRA_TOKEN).orEmpty()
                    if (token.isBlank() || runCatching {
                        startActivity(Intent(this@TaskWarningActivity, ParentUnlockActivity::class.java)
                            .putExtra(ParentUnlockActivity.EXTRA_TOKEN, token))
                    }.isFailure) upstream?.send(TaskControlLaunch.PIN_UNAVAILABLE, null)
                }
                DISMISS -> finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        upstream = TaskControlLaunch.receiver(intent)
        if (!TaskControlLaunch.matches(this, firstCreation = savedInstanceState == null) ||
            !ControlActivityGuard.admitTaskCaller(this, intent.getStringExtra("target_package")) ||
            upstream == null) {
            upstream?.send(TaskControlLaunch.REJECTED, null)
            finish()
            return
        }
        setContentView(FrameLayout(this))
        handler.postDelayed(startupTimeout, 6_000L)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { act(TaskControlLaunch.EXIT) }
        }
        val duration = intent.getLongExtra(DURATION, 5_000L)
        val mounted = runCatching {
            TopWarningBanner.attach(this, WarningBannerKind.TIME_LIMIT,
                title(), message(duration),
                remainingMillis = duration, maxProgressMillis = duration, fullScreen = true,
                themeMode = enumValues<AppThemeMode>().find { it.name == intent.getStringExtra(THEME_MODE) } ?: AppThemeMode.SYSTEM,
                themeColor = enumValues<AppThemeColor>().find { it.name == intent.getStringExtra(THEME_COLOR) } ?: AppThemeColor.GREEN,
                quote = intent.getStringExtra(QUOTE),
                actionLabel = "PIN", actionContentDescription = "PIN",
                onAction = { act(TaskControlLaunch.PIN) },
                exitLabel = if (english()) "Exit" else "退出",
                exitContentDescription = if (english()) "Exit app now" else "立即退出应用",
                onExit = { act(TaskControlLaunch.EXIT) })
        }.getOrNull()
        if (mounted == null) {
            upstream?.send(TaskControlLaunch.REJECTED, null)
            finish()
        } else banner = mounted
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.post {
            if (!hasWindowFocus() || isFinishing || banner?.isActuallyVisible() != true) return@post
            announced = true
            upstream?.send(TaskControlLaunch.SHOWN, Bundle().apply {
                ResultReceiverTransport.put(this, CALLBACK, callback)
            })
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        checkTaskWindow()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        checkTaskWindow()
    }

    override fun onResume() {
        super.onResume()
        checkTaskWindow()
    }

    private fun checkTaskWindow() {
        if (!isFinishing && !TaskControlLaunch.matches(this)) {
            upstream?.send(TaskControlLaunch.REJECTED, null)
            finish()
        }
    }

    @Deprecated("The current warning owns Back until the target exits.")
    override fun onBackPressed() = act(TaskControlLaunch.EXIT)

    override fun onDestroy() {
        handler.removeCallbacks(update)
        handler.removeCallbacks(startupTimeout)
        banner?.remove()
        super.onDestroy()
    }

    private fun act(code: Int) {
        if (!announced || deadline <= 0L || actionSent || !hasWindowFocus()) return
        actionSent = true
        upstream?.send(code, null)
    }

    private fun renderCountdown() {
        if (deadline <= 0L) return
        handler.removeCallbacks(update)
        val left = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        banner?.update(title(), message(left), left)
        if (left > 0L) handler.postDelayed(update, minOf(200L, left))
    }

    private fun english() = intent.getBooleanExtra(ENGLISH, false)
    private fun title() = if (english()) "Limit reached" else "限制已触发"
    private fun message(left: Long): String {
        val seconds = (left + 999L) / 1_000L
        return if (english()) "Exit in $seconds seconds · parent PIN available" else "$seconds 秒后退出 · 家长可输入 PIN 临时放行"
    }

    companion object {
        const val CALLBACK = "warning_callback"
        const val DURATION = "warning_duration"
        const val DEADLINE = "warning_deadline"
        const val ENGLISH = "warning_english"
        const val THEME_MODE = "warning_theme_mode"
        const val THEME_COLOR = "warning_theme_color"
        const val QUOTE = "warning_quote"
        const val CLOCK = 1
        const val CHALLENGE = 2
        const val DISMISS = 3
    }
}
