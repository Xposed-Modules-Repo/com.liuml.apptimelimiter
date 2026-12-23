package com.liuml.apptimelimiter.nonroot

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.LinearLayout
import android.widget.TextView
import com.liuml.apptimelimiter.core.TimeQuotePolicy
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import com.liuml.apptimelimiter.ui.PreOpenPanelFactory
import com.liuml.apptimelimiter.ui.TargetUiColors
import com.liuml.apptimelimiter.ui.TargetUiPalette

class NonRootSessionPlanOverlay(
    private val service: AccessibilityService,
    private val onControlVisibility: (String, Boolean) -> Unit = { _, _ -> },
    private val diagnostic: (
        level: String,
        packageName: String,
        event: String,
        message: String,
    ) -> Unit = { _, _, _, _ -> },
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var attachedView: View? = null
    private var surfacePulse: Runnable? = null
    private fun stopSurfacePulse(view: View?, packageName: String) {
        surfacePulse?.let { view?.removeCallbacks(it) }
        surfacePulse = null
        if (packageName.isNotBlank()) onControlVisibility(packageName, false)
    }
    private fun startSurfacePulse(view: View, packageName: String, kind: String) {
        if (kind !in setOf("WINDOW_RESTRICTION", "SESSION_PLAN", "MANUAL_EXIT_BLOCK")) return
        val pulse = object : Runnable {
            override fun run() {
                if (attachedView !== view) return
                onControlVisibility(packageName, view.isAttachedToWindow && view.isShown && view.width > 0 && view.height > 0)
                view.postDelayed(this, 2_000L)
            }
        }
        surfacePulse = pulse
        view.post(pulse)
    }
    private var attachedPackageName = ""
    private var attachedKind = ""
    private var ignoreOwnWindowEventsUntilElapsedMillis = 0L

    val isShowing: Boolean get() = attachedView != null
    fun isShowing(packageName: String, kind: String): Boolean =
        attachedView != null && attachedPackageName == packageName && attachedKind == kind
    val isWindowRestrictionShowing: Boolean get() = attachedKind == "WINDOW_RESTRICTION"
    fun dismissWindowRestriction(packageName: String, reason: String) {
        if (isWindowRestrictionShowing && attachedPackageName == packageName) dismiss(reason)
    }

    fun showExtensionChoice(packageName: String, panel: com.liuml.apptimelimiter.ui.WindowRestrictionPanel,
        onDetach: () -> Unit): Boolean =
        attach(packageName, "WARNING_EXTENSION", panel, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        ), onShown = {}, onUnexpectedDetach = onDetach)

    fun showWindowRestriction(packageName: String, bounds: com.liuml.apptimelimiter.core.TargetWindowBounds,
        panel: com.liuml.apptimelimiter.ui.WindowRestrictionPanel): Boolean {
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(size)
        if (!bounds.fits(size.x, size.y)) return false
        return attach(packageName, "WINDOW_RESTRICTION", panel, WindowManager.LayoutParams(
            bounds.right - bounds.left, bounds.bottom - bounds.top,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.LEFT; x = bounds.left; y = bounds.top }, onShown = {})
    }
    val shouldIgnoreOwnWindowEvents: Boolean
        get() = isShowing ||
            SystemClock.elapsedRealtime() <= ignoreOwnWindowEventsUntilElapsedMillis

    /** Fails closed without minimizing any unrelated task under a floating app. */
    fun showManualExitBlock(packageName: String, english: Boolean): Boolean {
        if (attachedPackageName == packageName && attachedKind == "MANUAL_EXIT_BLOCK") return true
        dismiss()
        val settings = RuleRepository(service).getGlobalSettings()
        val root = com.liuml.apptimelimiter.ui.ControlPanelView(service,
            TargetUiPalette.resolve(service, settings.themeMode, settings.themeColor), english)
        root.setAppIdentity(packageName)
        root.statusView.text = if (english) "TIME STOP · RESTRICTED" else "时停 · 使用受限"
        root.titleView.text = if (english) "Close this app window manually" else "请手动关闭受限应用窗口"
        root.descriptionView.text = if (english)
            "The target window could not be confirmed. Close it using its window control or Recents."
            else "暂时无法确认目标窗口，请使用该应用的小窗关闭按钮或最近任务关闭。"
        root.setFeedback(if (english) "Ordinary restrictions remain active." else "普通管控规则继续生效。")
        return attach(packageName, "MANUAL_EXIT_BLOCK", root, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        ), onShown = {})
    }

    fun showDailyLaunchAdmission(
        packageName: String, english: Boolean, terminalMessage: String?,
        bounds: com.liuml.apptimelimiter.core.TargetWindowBounds?,
    ): Boolean {
        dismiss()
        val settings = RuleRepository(service).getGlobalSettings()
        val root = com.liuml.apptimelimiter.ui.ControlPanelView(service,
            TargetUiPalette.resolve(service, settings.themeMode, settings.themeColor), english)
        root.setAppIdentity(packageName)
        root.setUsageTextVisible(false)
        root.statusView.text = if (english) "TIME STOP" else "时停"
        root.titleView.text = terminalMessage ?: if (english) "Confirming today's open count…" else "正在确认今日启动次数…"
        if (terminalMessage != null) {
            root.descriptionView.text = if (english) "Close this app window, then open it again to retry."
                else "请关闭此应用窗口，再重新打开。"
        }
        if (bounds != null) {
            val size = android.graphics.Point()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(size)
            if (!bounds.fits(size.x, size.y)) return false
        }
        val params = WindowManager.LayoutParams(
            bounds?.let { it.right - it.left } ?: WindowManager.LayoutParams.MATCH_PARENT,
            bounds?.let { it.bottom - it.top } ?: WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        )
        if (bounds != null) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            params.gravity = Gravity.TOP or Gravity.LEFT
            params.x = bounds.left
            params.y = bounds.top
        }
        return attach(packageName, "DAILY_LAUNCH_ADMISSION", root, params, onShown = {})
    }

    fun showUsageTip(packageName: String, message: String, english: Boolean, limitTip: Boolean = false): Boolean {
        if (limitTip && isShowing(packageName, "USAGE_TIP")) dismiss("limit_tip_priority")
        if (isShowing || message.isBlank()) return false
        val settings = RuleRepository(service).getGlobalSettings()
        val ui = OverlayUi(service, english, TargetUiPalette.resolve(service, settings.themeMode, settings.themeColor))
        val view = TextView(service).apply {
            text = message
            textSize = 14f
            setTextColor(ui.colors.onPrimaryContainer)
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
            background = ui.rounded(ui.colors.primaryContainer, 16)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        return attach(packageName, if (limitTip) "LIMIT_TIP" else "USAGE_TIP", view, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP; y = ui.dp(32) }, onShown = {
            view.postDelayed(
                { if (attachedView === view) dismiss("usage_tip_expired") },
                if (limitTip) com.liuml.apptimelimiter.core.LimitTipPolicy.DISPLAY_MILLIS
                else com.liuml.apptimelimiter.core.OpenUsageTipPolicy.DISPLAY_MILLIS,
            )
        })
    }

    fun showPlan(
        packageName: String,
        english: Boolean,
        quoteSeed: String,
        maxAllowedMillis: Long?,
        waitSeconds: Long = 0L,
        allowSkip: Boolean = true,
        planningEnabled: Boolean = true,
        replan: Boolean = false,
        onShown: () -> Unit,
        onSelected: (Long) -> Unit,
        onSkipped: () -> Unit,
        onExit: () -> Unit,
        onUnexpectedDetach: () -> Unit,
    ): Boolean {
        dismiss()
        val settings = RuleRepository(service).getGlobalSettings()
        val ui = OverlayUi(
            service,
            english,
            TargetUiPalette.resolve(service, settings.themeMode, settings.themeColor),
        )
        val root = object : LinearLayout(service) {
            private var unregisterBack: (() -> Unit)? = null

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                if (Build.VERSION.SDK_INT >= 33) {
                    findOnBackInvokedDispatcher()?.let { dispatcher ->
                        val callback = OnBackInvokedCallback { handlePlanBack() }
                        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                        unregisterBack = { dispatcher.unregisterOnBackInvokedCallback(callback) }
                    }
                }
            }

            override fun onDetachedFromWindow() {
                unregisterBack?.invoke()
                unregisterBack = null
                super.onDetachedFromWindow()
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handlePlanBack()
                return true
            }

            private fun handlePlanBack() { (getChildAt(0) as? SessionPlanPanel)?.handleBack() }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            setBackgroundColor(ui.colors.scrim)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val panel = SessionPlanPanel(
            context = service,
            colors = ui.colors,
            english = english,
            copy = PreOpenPanelFactory.copy(
                english = english,
                planning = planningEnabled,
                appLabel = runCatching {
                    val pm = service.packageManager
                    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                }.getOrDefault(packageName),
                targetPackageName = packageName,
                usageLines = listOfNotNull(
                    maxAllowedMillis?.let {
                        val minutes = ((it.coerceAtLeast(0L) + 59_999L) / 60_000L)
                        ui.text("当前可计划上限 $minutes 分钟", "Plan allowance up to $minutes min")
                    },
                ),
            ).let { copy -> if (replan) copy.copy(
                eyebrow = ui.text("本次使用计划", "Session plan"),
                skipLabel = ui.text("保留原计划", "Keep original plan"),
            ) else copy },
            quote = TimeQuotePolicy.select(
                enabled = settings.timeQuotesEnabled,
                builtInEnabled = settings.builtInTimeQuotesEnabled,
                customQuotes = settings.customTimeQuotes,
                english = english,
                seed = quoteSeed,
            ),
            includeDebugChoice = false,
            maxAllowedMillis = maxAllowedMillis,
            waitSeconds = waitSeconds,
            allowSkip = allowSkip,
            planningEnabled = planningEnabled,
            onStart = {
                dismiss()
                onSelected(it)
            },
            onSkip = {
                dismiss()
                onSkipped()
            },
            onExit = {
                dismiss()
                onExit()
            },
            onClose = {
                dismiss()
                if (replan) onSkipped() else onExit()
            },
        )
        root.addView(
            panel,
            LinearLayout.LayoutParams(
                minOf((service.resources.displayMetrics.widthPixels * 0.90f).toInt(), ui.dp(480)),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        return attach(
            packageName = packageName,
            kind = "SESSION_PLAN",
            view = root,
            params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.CENTER },
            onShown = onShown,
            onUnexpectedDetach = onUnexpectedDetach,
        )
    }

    fun showExpiryWarning(
        packageName: String,
        english: Boolean,
        onReplan: (() -> Unit)?,
        onExit: () -> Unit,
        title: String? = null,
        extension: Boolean = false,
        fullScreen: Boolean = false,
        onShown: () -> Unit = {},
    ): Boolean {
        dismiss()
        val settings = RuleRepository(service).getGlobalSettings()
        val ui = OverlayUi(
            service,
            english,
            TargetUiPalette.resolve(service, settings.themeMode, settings.themeColor),
        )
        val root = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(16), ui.dp(10), ui.dp(10), ui.dp(10))
            background = ui.rounded(ui.colors.primaryContainer, 18, ui.colors.outline)
        }
        root.addView(
            TextView(service).apply {
                text = title ?: ui.text("本次计划时间即将结束", "This session plan is about to end")
                setTextColor(ui.colors.onPrimaryContainer)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        root.addView(
            ui.compactAction(ui.text("退出", "Exit"), filled = false) {
                dismiss()
                onExit()
            },
        )
        if (onReplan != null) root.addView(
            ui.compactAction(if (extension) ui.text("延时", "Extend") else ui.text("重计划", "Replan"), filled = true) {
                dismiss()
                onReplan()
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                ui.dp(40),
            ).apply { marginStart = ui.dp(8) },
        )
        return attach(
            packageName = packageName,
            kind = "EXPIRY_WARNING",
            view = if (fullScreen) android.widget.FrameLayout(service).apply {
                setBackgroundColor(ui.colors.scrim)
                isClickable = true
                addView(root, android.widget.FrameLayout.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
                ))
            } else root,
            params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                if (fullScreen) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP
                x = ui.dp(12)
                y = ui.dp(12)
            },
            onShown = onShown,
        )
    }

    fun showParentUnlockWarning(
        packageName: String,
        english: Boolean,
        onPinUnlock: () -> Unit,
        onExit: () -> Unit,
    ): Boolean {
        dismiss()
        val settings = RuleRepository(service).getGlobalSettings()
        val ui = OverlayUi(
            service,
            english,
            TargetUiPalette.resolve(service, settings.themeMode, settings.themeColor),
        )
        val root = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(16), ui.dp(10), ui.dp(10), ui.dp(10))
            background = ui.rounded(ui.colors.primaryContainer, 18, ui.colors.outline)
        }
        root.addView(
            TextView(service).apply {
                text = ui.text(
                    "限制已触发，5 秒后执行 · 家长可输入 PIN 临时放行",
                    "Limit reached. Enforcing in 5 seconds · parent PIN available",
                )
                setTextColor(ui.colors.onPrimaryContainer)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        root.addView(
            ui.compactAction(ui.text("退出", "Exit"), filled = false) {
                dismiss()
                onExit()
            },
        )
        root.addView(
            ui.compactAction(ui.text("PIN 解锁", "PIN unlock"), filled = true) {
                dismiss()
                onPinUnlock()
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                ui.dp(40),
            ).apply { marginStart = ui.dp(8) },
        )
        return attach(
            packageName = packageName,
            kind = "PARENT_UNLOCK_WARNING",
            view = root,
            params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP
                x = ui.dp(12)
                y = ui.dp(12)
            },
            onShown = {},
        )
    }

    fun dismiss(reason: String = "requested") {
        val view = attachedView ?: return
        val packageName = attachedPackageName
        val kind = attachedKind
        stopSurfacePulse(view, packageName)
        attachedView = null
        attachedPackageName = ""
        attachedKind = ""
        ignoreOwnWindowEventsUntilElapsedMillis =
            SystemClock.elapsedRealtime() + OWN_WINDOW_EVENT_SETTLE_MILLIS
        runCatching { windowManager.removeViewImmediate(view) }
            .onSuccess {
                diagnostic("INFO", packageName, "NON_ROOT_OVERLAY_DISMISSED", "kind=$kind, reason=$reason")
            }
            .onFailure {
                diagnostic(
                    "WARN",
                    packageName,
                    "NON_ROOT_OVERLAY_REMOVE_FAILED",
                    "kind=$kind, reason=$reason, error=${describeThrowable(it)}",
                )
            }
    }

    private fun attach(
        packageName: String,
        kind: String,
        view: View,
        params: WindowManager.LayoutParams,
        onShown: () -> Unit,
        onUnexpectedDetach: () -> Unit = {},
    ): Boolean {
        dismiss("replace_before_attach")
        diagnostic("INFO", packageName, "NON_ROOT_OVERLAY_ADD_REQUESTED", windowSummary(kind, params))
        return try {
            var shownNotified = false
            view.addOnAttachStateChangeListener(
                object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(attached: View) = Unit

                    override fun onViewDetachedFromWindow(detached: View) {
                        if (attachedView !== detached) return
                        stopSurfacePulse(detached, packageName)
                        attachedView = null
                        attachedPackageName = ""
                        attachedKind = ""
                        ignoreOwnWindowEventsUntilElapsedMillis =
                            SystemClock.elapsedRealtime() + OWN_WINDOW_EVENT_SETTLE_MILLIS
                        diagnostic(
                            "WARN",
                            packageName,
                            "NON_ROOT_OVERLAY_DETACHED",
                            "kind=$kind, shownNotified=$shownNotified",
                        )
                        onUnexpectedDetach()
                    }
                },
            )
            windowManager.addView(view, params)
            attachedView = view
            attachedPackageName = packageName
            attachedKind = kind
            if (kind == "SESSION_PLAN") view.requestFocus()
            diagnostic("INFO", packageName, "NON_ROOT_OVERLAY_ADD_ACCEPTED", windowSummary(kind, params))
            view.post {
                if (attachedView === view) {
                    val attached = view.isAttachedToWindow
                    diagnostic(
                        if (attached) "INFO" else "WARN",
                        packageName,
                        "NON_ROOT_OVERLAY_ATTACH_STATE",
                        "kind=$kind, attached=$attached, shown=${view.isShown}, " +
                            "visibility=${view.visibility}, windowVisibility=${view.windowVisibility}, " +
                            "size=${view.width}x${view.height}",
                    )
                    if (!attached) {
                        attachedView = null
                        attachedPackageName = ""
                        attachedKind = ""
                        onUnexpectedDetach()
                        return@post
                    }
                    try {
                        shownNotified = true
                        onShown()
                        startSurfacePulse(view, packageName, kind)
                    } catch (callbackError: Throwable) {
                        attachedView = null
                        attachedPackageName = ""
                        attachedKind = ""
                        runCatching { windowManager.removeViewImmediate(view) }
                        diagnostic(
                            "ERROR",
                            packageName,
                            "NON_ROOT_OVERLAY_CALLBACK_FAILED",
                            "kind=$kind, error=${describeThrowable(callbackError)}",
                        )
                        onUnexpectedDetach()
                    }
                }
            }
            true
        } catch (error: Throwable) {
            attachedView = null
            attachedPackageName = ""
            attachedKind = ""
            diagnostic(
                "ERROR",
                packageName,
                "NON_ROOT_OVERLAY_ADD_FAILED",
                "${windowSummary(kind, params)}, error=${describeThrowable(error)}",
            )
            false
        }
    }

    private fun windowSummary(
        kind: String,
        params: WindowManager.LayoutParams,
    ): String = "kind=$kind, type=${params.type}, flags=0x${params.flags.toString(16)}, " +
        "size=${params.width}x${params.height}, sdk=${Build.VERSION.SDK_INT}, " +
        "device=${Build.MANUFACTURER}/${Build.MODEL}"

    private fun describeThrowable(error: Throwable): String {
        val cause = error.cause
        return buildString {
            append(error.javaClass.name)
            error.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            if (cause != null && cause !== error) {
                append("; cause=").append(cause.javaClass.name)
                cause.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            }
        }
    }

    private class OverlayUi(
        private val service: AccessibilityService,
        private val english: Boolean,
        val colors: TargetUiColors,
    ) {
        fun dp(value: Int): Int =
            (value * service.resources.displayMetrics.density + 0.5f).toInt()

        fun text(chinese: String, englishText: String): String = if (english) englishText else chinese

        fun rounded(color: Int, radius: Int, stroke: Int = Color.TRANSPARENT) =
            GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(radius).toFloat()
                if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
            }

        fun compactAction(label: String, filled: Boolean, onClick: () -> Unit) =
            actionView(label, filled, 12f, onClick).apply {
                minWidth = dp(54)
                minHeight = dp(40)
            }

        private fun actionView(label: String, filled: Boolean, size: Float, onClick: () -> Unit) =
            TextView(service).apply {
                text = label
                gravity = Gravity.CENTER
                setTextColor(if (filled) colors.onPrimary else colors.onPrimaryContainer)
                textSize = size
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12), dp(4), dp(12), dp(4))
                background = rounded(
                    if (filled) colors.primary else colors.primaryContainer,
                    15,
                    if (filled) Color.TRANSPARENT else colors.outline,
                )
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }

    }

    private companion object {
        const val OWN_WINDOW_EVENT_SETTLE_MILLIS = 500L
    }
}
