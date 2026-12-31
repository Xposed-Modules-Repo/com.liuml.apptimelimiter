package com.liuml.apptimelimiter.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import com.liuml.apptimelimiter.core.PreOpenFallbackPolicy
import com.liuml.apptimelimiter.core.SessionPlanDurationPolicy
import com.liuml.apptimelimiter.core.UsageRowWirePolicy

data class SessionPlanPanelCopy(
    val eyebrow: String,
    val title: String,
    val description: String,
    val skipLabel: String,
    val targetPackageName: String? = null,
    val usageLines: List<String> = emptyList(),
    /**
     * Finished usage sentences from the manager; takes precedence over [usageLines] when not
     * empty. Deliberately text-only: this panel is created inside a target application's process,
     * where the module's string ids do not resolve at all (a `getString` here killed the host
     * app), so no `labelKey`/`args` ever reaches it.
     */
    val usageTexts: List<UsageRowWirePolicy.TextRow> = emptyList(),
    val appLabel: String? = null,
)

/** Shared View presentation; only its owner may dismiss it after an authoritative result. */
@SuppressLint("ViewConstructor")
class SessionPlanPanel(
    context: Context,
    val colors: TargetUiColors,
    private val english: Boolean,
    private val copy: SessionPlanPanelCopy,
    private val quote: String?,
    private val includeDebugChoice: Boolean,
    private val maxAllowedMillis: Long?,
    private val onStart: (Long) -> Unit,
    private val onSkip: () -> Unit,
    private val onExit: () -> Unit,
    private val onClose: () -> Unit,
    private val waitSeconds: Long = 0L,
    private val allowSkip: Boolean = true,
    private val planningEnabled: Boolean = true,
    private val fullPage: Boolean = false,
    waitDeadlineElapsed: Long? = null,
    limitSliderToAllowance: Boolean = false,
    private val groupUsagePending: Boolean = false,
    private val onRetryGroupUsage: (() -> Unit)? = null,
    extensionChoiceEnabled: Boolean? = null,
    extensionChoiceUnknown: Boolean = false,
) : ControlPanelView(context, colors, english, fullPage, compact = true) {
    private val waitHandler = Handler(Looper.getMainLooper())
    private val createdAtElapsed = SystemClock.elapsedRealtime()
    private val initialWaitMillis = waitSeconds.coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L
    // Capture once. Re-measurement, feedback and reattachment never move the deadline.
    private val waitDeadline = waitDeadlineElapsed?.coerceAtLeast(0L)
        ?: (createdAtElapsed + initialWaitMillis.coerceAtMost(Long.MAX_VALUE - createdAtElapsed))
    private val waitDurationMillis = maxOf(initialWaitMillis, remainingWaitMillis())
    private val remainingOnly = maxAllowedMillis?.takeIf { it in 1L until 60_000L }
    private val sliderMaximum = if (limitSliderToAllowance) {
        SessionPlanDurationPolicy.maxSelectableMinutes(maxAllowedMillis)
    } else SessionPlanDurationPolicy.MAX_TOTAL_MINUTES
    private var selectedMillis = defaultDraft()
    private var pendingDraft: Long? = null
    private var busy = false
    private var validating = false
    private var renderedWaitReady = false
    private val backWaitMessage get() =
        ui.text("等待尚未结束，暂不能继续。可选择退出应用。", "Keep waiting, or choose to exit the app.")
    private val canChooseExtension = extensionChoiceEnabled?.takeIf { fullPage && planningEnabled }
    private var extensionCheck: CheckBox? = null
    private var waitLabel: TextView? = null
    private var waitProgress: ProgressBar? = null
    private var customValue: TextView? = null
    private var helper: TextView? = null
    private var slider: SeekBar? = null
    private var startButton: Button? = null
    private var skipButton: Button? = null
    private var closeButton: Button? = null
    private lateinit var exitButton: Button
    private val quickActions = mutableListOf<Pair<Button, Long>>()
    private val waitTick = object : Runnable {
        override fun run() {
            updateWait()
            val remaining = remainingWaitMillis()
            if ((remaining == 0L) != renderedWaitReady) updateActions()
            if (remaining > 0L && isAttachedToWindow) {
                waitHandler.postDelayed(this, minOf(250L, remaining))
            }
        }
    }

    init {
        statusView.text = copy.eyebrow
        titleView.text = copy.title
        titleView.visibility = if (copy.title.isBlank()) GONE else VISIBLE
        descriptionView.text = copy.description
        descriptionView.visibility = if (copy.description.isBlank()) GONE else VISIBLE
        setAppIdentity(copy.targetPackageName, copy.appLabel)
        when {
            copy.usageTexts.isNotEmpty() -> setUsageText(renderUsageRows(copy.usageTexts))
            copy.usageLines.isNotEmpty() -> setUsageLines(copy.usageLines)
            else -> {
                // Degraded paths have no provider to format rows and may have no legacy sentences
                // either. A panel that renders nothing is worse than one honest line, and this line
                // must stay a module constant: resolving a string id with the target's resources is
                // exactly what crashed the host process.
                setUsageLines(listOf(SessionPlanUsageFallback.text(english)))
            }
        }
        if (!fullPage) {
            closeButton = ui.action("×", onClick = { requestAction(onClose) }).apply {
                contentDescription = ui.text("关闭本次计划", "Close session plan")
                setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8))
            }.also { headerActions.addView(it, LayoutParams(ui.dp(48), LayoutParams.WRAP_CONTENT)) }
        }
        if (waitDurationMillis > 0L) buildWaitCard()
        quote?.takeIf(String::isNotBlank)?.let { value ->
            body.addView(ui.textView("“$value”", ControlPanelStyle.TextRole.HELPER).apply {
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                background = ui.background(colors.surfaceContainer)
            }, ui.matchWrap(bottomMargin = 12))
        }
        if (planningEnabled && !groupUsagePending) buildPlanChoices()
        else if (!planningEnabled) body.addView(ui.textView(
            ui.text("等待结束后点击“继续打开”", "Tap Continue after the wait ends"),
            ControlPanelStyle.TextRole.HELPER,
        ), ui.matchWrap(bottomMargin = 8))
        canChooseExtension?.let(::buildExtensionChoice)
        if (fullPage && planningEnabled && extensionChoiceUnknown && canChooseExtension == null) {
            body.addView(ui.textView(
                ui.text("暂时无法确认延时设置，仍可继续本次计划。", "Extension settings are unavailable. You can still continue."),
                ControlPanelStyle.TextRole.HELPER,
            ), ui.matchWrap(bottomMargin = 8))
        }
        if (groupUsagePending && onRetryGroupUsage != null) {
            startButton = addAction(ui.text("重试核对用量", "Retry checking usage"), primary = true) {
                requestAction(onRetryGroupUsage)
            }
        } else if (planningEnabled && !groupUsagePending) {
            startButton = addAction(
                if (remainingOnly != null) ui.text("使用剩余时间", "Use remaining time")
                else ui.text("开始计划", "Start plan"),
                primary = true,
            ) { select(selectedMillis) }
        }
        if (allowSkip) skipButton = addAction(copy.skipLabel, primary = !planningEnabled, onClick = ::skipWhenReady)
        exitButton = addAction(ui.text("退出应用", "Exit app")) { requestAction(onExit) }
        updateWait()
        updateActions()
    }

    /** The owner clears busy on failure, or removes the panel after a confirmed success. */
    fun setActionState(busy: Boolean, feedback: String? = null) {
        this.busy = busy
        setFeedback(feedback ?: if (groupUsagePending) {
            PreOpenPanelFactory.feedback("UNAVAILABLE", english, groupUsagePending = true)
        } else null)
        updateActions()
    }

    fun setValidationInProgress(value: Boolean) {
        validating = value
        updateActions()
    }

    /** Includes an exact sub-minute remainder; no minute rounding occurs at submission. */
    fun draftMillis(): Long? = if (groupUsagePending) pendingDraft else selectedMillis.takeIf { planningEnabled }

    fun restoreDraft(durationMillis: Long?) {
        if (groupUsagePending) {
            pendingDraft = durationMillis?.takeIf { it > 0L && planningEnabled }
            return
        }
        selectedMillis = SessionPlanDraftPolicy.restore(durationMillis, maxAllowedMillis)
        slider?.progress = SessionPlanDurationPolicy.normalizeSliderMinutes((selectedMillis / 60_000L).toInt())
        updateActions()
    }

    /** Returns true when Back was consumed; this View never dismisses its container. */
    fun extensionChoiceDraft(): Boolean? = canChooseExtension?.let { it && extensionCheck?.isChecked == true }

    fun restoreExtensionChoice(choice: Boolean?) {
        if (canChooseExtension == true && choice != null) extensionCheck?.isChecked = choice
    }

    private fun buildExtensionChoice(enabled: Boolean) {
        val label = ui.text("允许本次延时", "Allow extension for this session")
        val hint = ui.text("未开启延时功能", "Extensions are off")
        val check = CheckBox(context).apply {
            text = label
            setTextColor(colors.textPrimary)
            buttonTintList = ColorStateList.valueOf(if (enabled) colors.primary else colors.outline)
            isChecked = enabled
            minHeight = ui.dp(48)
        }
        extensionCheck = check
        if (enabled) {
            body.addView(check, ui.matchWrap(bottomMargin = 8))
        } else {
            check.isEnabled = false
            check.isClickable = false
            check.isFocusable = false
            check.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            check.alpha = 0.55f
            val row = LinearLayout(context).apply {
                orientation = VERTICAL
                isFocusable = true
                contentDescription = "$label, " + ui.text("未选中", "Unchecked") + ", $hint"
                addView(check, ui.matchWrap())
                addView(ui.textView(hint, ControlPanelStyle.TextRole.HELPER).apply {
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, ui.matchWrap())
                setOnClickListener { Toast.makeText(context, hint, Toast.LENGTH_SHORT).show() }
            }
            body.addView(row, ui.matchWrap(bottomMargin = 8))
        }
    }

    fun handleBack(): Boolean {
        when (PreOpenFallbackPolicy.backAction(
            remainingWaitMillis = remainingWaitMillis(), allowSkip = allowSkip, actionInProgress = busy || validating,
        )) {
            PreOpenFallbackPolicy.BackAction.SKIP -> skipWhenReady()
            PreOpenFallbackPolicy.BackAction.WAIT -> setFeedback(backWaitMessage)
            PreOpenFallbackPolicy.BackAction.PLAN_REQUIRED ->
                setFeedback(ui.text("本次必须先设置计划，或退出应用。", "Choose a required plan, or exit the app."))
            PreOpenFallbackPolicy.BackAction.IN_PROGRESS -> Unit
        }
        return true
    }

    /** The host uses this label when it can only guide the user to close the target. */
    fun useManualExitLabel() {
        exitButton.text = ui.text("手动关闭应用", "Close the app manually")
    }

    private fun skipWhenReady() {
        if (allowSkip && remainingWaitMillis() == 0L) requestAction(onSkip)
    }

    private fun defaultDraft(): Long = SessionPlanDraftPolicy.restore(null, maxAllowedMillis)

    private fun remainingWaitMillis(): Long = (waitDeadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

    /**
     * Renders the manager's finished sentences. This class never computes usage, never formats
     * numbers and never resolves a string resource: it runs inside the target app, whose
     * `Resources` do not contain the module's ids, and one lookup there killed the host process.
     */
    private fun renderUsageRows(rows: List<UsageRowWirePolicy.TextRow>): CharSequence {
        val builder = SpannableStringBuilder()
        rows.forEachIndexed { index, row ->
            if (index > 0) builder.append('\n')
            val start = builder.length
            builder.append(row.text)
            val color = when (UsageLineText.style(row)) {
                UsageLineText.Style.DEPLETED -> colors.danger
                UsageLineText.Style.WARNING -> colors.primary
                UsageLineText.Style.MISSING -> colors.textSecondary
                UsageLineText.Style.NORMAL -> colors.textPrimary
            }
            if (UsageLineText.isBold(row)) {
                builder.setSpan(
                    StyleSpan(Typeface.BOLD),
                    start,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            builder.setSpan(
                ForegroundColorSpan(color),
                start,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return builder
    }

    private fun requestAction(action: () -> Unit) {
        if (busy || validating) return
        setActionState(true)
        action()
    }

    private fun select(durationMillis: Long) {
        if (busy || validating || groupUsagePending || remainingWaitMillis() > 0L || !planningEnabled ||
            !SessionPlanDurationPolicy.durationAllowed(durationMillis, maxAllowedMillis)) return
        selectedMillis = durationMillis
        slider?.progress = SessionPlanDurationPolicy.normalizeSliderMinutes((selectedMillis / 60_000L).toInt())
        requestAction { onStart(durationMillis) }
    }

    private fun buildWaitCard() {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            background = ui.background(colors.primaryContainer)
        }
        waitLabel = ui.textView("", ControlPanelStyle.TextRole.APP_NAME).also {
            // Do not have TalkBack announce four changes every second.
            card.addView(it, ui.matchWrap())
        }
        card.addView(ui.textView(ui.text("等待期间不会计入使用时间", "Waiting time is not counted"),
            ControlPanelStyle.TextRole.HELPER), ui.matchWrap(topMargin = 4))
        waitProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(colors.primary)
            progressBackgroundTintList = ColorStateList.valueOf(colors.outline)
        }.also { card.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(4)).apply { topMargin = ui.dp(10) }) }
        body.addView(card, ui.matchWrap(bottomMargin = 12))
    }

    private fun buildPlanChoices() {
        val value = ui.textView("", ControlPanelStyle.TextRole.VALUE)
        customValue = value
        if (remainingOnly == null && sliderMaximum > 0) {
            val title = ui.textView(ui.text("本次计划时长", "Planned duration"), ControlPanelStyle.TextRole.LABEL).apply {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            value.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            body.addView(ui.durationReadout(title, value), ui.matchWrap(topMargin = 6, bottomMargin = 4))
        } else {
            value.gravity = Gravity.CENTER
            body.addView(value, ui.matchWrap(topMargin = 6, bottomMargin = 4))
        }
        if (remainingOnly == null && sliderMaximum > 0) {
            slider = ui.minuteSeekBar(
                context, sliderMaximum, (selectedMillis / 60_000L).toInt(),
            ) { progress ->
                if (!busy) {
                    selectedMillis = SessionPlanDurationPolicy.normalizeSliderMinutes(progress) * 60_000L
                    updateActions()
                }
            }.also { body.addView(it) }
            body.addView(ui.durationReadout(
                ui.durationEndpoint().apply { text = RuntimeControlSpec.minutes(1, ui.english) },
                ui.durationEndpoint().apply {
                    text = RuntimeControlSpec.minutes(sliderMaximum.toLong(), ui.english)
                    if (sliderMaximum == 1) visibility = GONE
                },
            ), ui.matchWrap())
        }
        helper = ui.textView("", ControlPanelStyle.TextRole.HELPER).also {
            body.addView(it, ui.matchWrap(topMargin = 6, bottomMargin = 8))
        }
        if (includeDebugChoice) {
            val debug = ui.action(ui.text("调试 · 10 秒", "DEBUG · 10 sec")) { select(10_000L) }
            quickActions.add(debug to 10_000L)
            body.addView(debug, ui.matchWrap(bottomMargin = 8))
        }
    }

    private fun updateWait() {
        val remaining = remainingWaitMillis()
        if (remaining == 0L && feedbackView.text.toString() == backWaitMessage) setFeedback(null)
        val seconds = remaining / 1000L + if (remaining % 1000L > 0L) 1L else 0L
        val label = when {
            remaining > 0L -> ui.text("打开前等待 $seconds 秒", "Wait $seconds seconds before opening")
            planningEnabled && groupUsagePending -> ui.text("等待结束，分组用量待确认", "Wait complete; group usage is unverified")
            planningEnabled -> ui.text("等待结束，请选择计划", "Ready; choose a plan")
            else -> ui.text("等待结束，可以继续打开", "Ready to continue")
        }
        if (waitLabel?.text?.toString() != label) waitLabel?.text = label
        waitProgress?.progress = if (waitDurationMillis <= 0L) 100
            else ((1.0 - remaining.toDouble() / waitDurationMillis.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }

    private fun updateActions() {
        renderedWaitReady = remainingWaitMillis() == 0L
        val ready = renderedWaitReady && !busy && !validating
        startButton?.let {
            if (groupUsagePending) {
                ui.setActionEnabled(it, !busy && !validating)
            } else {
                it.text = if (selectedMillis == remainingOnly) ui.text("使用剩余时间", "Use remaining time")
                    else ui.text("开始计划", "Start plan")
                ui.setActionEnabled(it, ready && SessionPlanDurationPolicy.durationAllowed(selectedMillis, maxAllowedMillis))
            }
        }
        skipButton?.let { ui.setActionEnabled(it, ready) }
        if (::exitButton.isInitialized) ui.setActionEnabled(exitButton, !busy)
        closeButton?.let { ui.setActionEnabled(it, !busy) }
        quickActions.forEach { (button, duration) ->
            ui.setActionEnabled(button, ready && SessionPlanDurationPolicy.durationAllowed(duration, maxAllowedMillis))
        }
        slider?.isEnabled = !busy
        if (canChooseExtension == true) extensionCheck?.isEnabled = !busy
        val allowed = SessionPlanDurationPolicy.durationAllowed(selectedMillis, maxAllowedMillis)
        val durationLabel = if (selectedMillis % 60_000L == 0L) {
            RuntimeControlSpec.minutes(selectedMillis / 60_000L, ui.english)
        } else {
            // The displayed rounded seconds do not alter the exact positive millisecond draft.
            val seconds = selectedMillis / 1000L + if (selectedMillis % 1000L > 0L) 1L else 0L
            ui.text("$seconds 秒", "$seconds sec")
        }
        customValue?.text = durationLabel
        customValue?.setTextColor(if (allowed) colors.primary else colors.textSecondary)
        slider?.let {
            ui.setMinuteSeekBarSemantics(it, ui.text("本次计划时长", "Planned duration"), it.progress)
        }
        helper?.text = when {
            remainingOnly != null -> ui.text("剩余额度不足 1 分钟，可选择使用剩余时间", "Less than one minute remains; you can choose the remaining allowance")
            !allowed && maxAllowedMillis == 0L -> ui.text("当前没有可计划的剩余时间", "No remaining allowance is available")
            !allowed -> ui.text("所选时长超过剩余额度，请缩短计划", "This plan exceeds the remaining allowance; choose a shorter duration")
            maxAllowedMillis != null -> {
                val maximum = SessionPlanDurationPolicy.maxSelectableMinutes(maxAllowedMillis)
                ui.text("当前最多可计划 $maximum 分钟 · 仅计算前台使用时间", "Up to $maximum min · Foreground time only")
            }
            else -> ui.text("仅计算前台使用时间", "Foreground time only")
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        waitHandler.removeCallbacks(waitTick)
        waitTick.run()
    }

    override fun onDetachedFromWindow() {
        waitHandler.removeCallbacks(waitTick)
        super.onDetachedFromWindow()
    }
}

/** Preserve a valid choice exactly, including a shorter debug/custom sub-minute draft. */
internal object SessionPlanDraftPolicy {
    fun restore(durationMillis: Long?, maxAllowedMillis: Long?): Long {
        if (durationMillis != null && SessionPlanDurationPolicy.durationAllowed(durationMillis, maxAllowedMillis)) {
            return durationMillis
        }
        return maxAllowedMillis?.takeIf { it in 1L until 60_000L }
            ?: (SessionPlanDurationPolicy.defaultSliderMinutes(maxAllowedMillis) * 60_000L)
    }
}
