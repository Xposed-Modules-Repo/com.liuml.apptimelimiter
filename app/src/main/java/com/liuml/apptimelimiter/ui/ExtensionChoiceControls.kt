package com.liuml.apptimelimiter.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.core.graphics.ColorUtils
import com.liuml.apptimelimiter.core.ExtensionOpportunity

/** Displays the host's extension opportunity. The host owns all deadlines, selection and claims. */
internal class ExtensionChoiceControls(
    context: Context,
    private val ui: ControlPanelStyle,
    onOpen: () -> Unit,
    onSelect: (Int) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    sealed interface State {
        data object Hidden : State
        data object Checking : State
        // Null reserves layout while the window becomes ready to show the entry.
        data class Entry(val deadlineElapsed: Long? = null) : State
        data class Choosing(val maxMinutes: Int, val selectedMinutes: Int = 1) : State
        data class Submitting(val maxMinutes: Int, val selectedMinutes: Int) : State
    }

    private val entryButton = ExtensionEntryButton(context, ui, onOpen)
    val entry: Button get() = entryButton

    private val status = ui.textView("", ControlPanelStyle.TextRole.LABEL).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val confirm = ui.action("", primary = true, onClick = onConfirm)
    private val cancel = ui.action(ui.text("取消", "Cancel"), onClick = onCancel)
    private val slider = ui.minuteSeekBar(context, 1) { minutes ->
        renderSelectedMinutes(minutes, sliderMaxMinutes)
        onSelect(minutes)
    }.apply {
        contentDescription = ui.text("延时时长（分钟）", "Extension duration in minutes")
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.parent?.requestDisallowInterceptTouchEvent(view.isEnabled)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }
    private var sliderMaxMinutes = 1
    private var confirmFill: Int? = null
    private val buttonRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
        addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(confirm, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply {
            marginStart = ui.dp(8)
        })
    }

    val selection = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val inset = ui.dp(10)
        setPadding(inset, ui.dp(8), inset, inset)
        background = ui.background(ui.colors.surfaceContainer)
        addView(status, ui.matchWrap())
        addView(slider, ui.matchWrap())
        addView(buttonRow, ui.matchWrap())
        visibility = View.GONE
    }

    private fun showSelection(statusText: String, interactionsVisible: Boolean) {
        val newlyShown = selection.visibility != View.VISIBLE ||
            (interactionsVisible && buttonRow.visibility != View.VISIBLE)
        setVisible(selection, true)
        setVisible(slider, interactionsVisible)
        setVisible(buttonRow, interactionsVisible)
        if (status.text.toString() != statusText) status.text = statusText
        if (newlyShown) selection.post {
            if (selection.isShown) selection.requestRectangleOnScreen(Rect(0, 0, selection.width, selection.height))
        }
    }

    fun render(state: State) {
        entryButton.render(state as? State.Entry)

        when (state) {
            State.Checking -> showSelection(ui.text("正在检查延时资格…", "Checking extension availability…"), false)
            is State.Choosing -> {
                if (state.maxMinutes < 1) {
                    setVisible(selection, false)
                    return
                }
                renderSelection(
                    state.maxMinutes, state.selectedMinutes,
                    ui.text("选择延时时长", "Choose how long to extend"),
                    submitting = false,
                )
            }
            is State.Submitting -> renderSelection(
                state.maxMinutes.coerceAtLeast(1), state.selectedMinutes,
                ui.text("正在申请延时…", "Requesting extension…"),
                submitting = true,
            )
            else -> setVisible(selection, false)
        }
    }

    private fun renderSelection(maxMinutes: Int, selectedMinutes: Int, status: String, submitting: Boolean) {
        showSelection(status, true)
        val minutes = selectedMinutes.coerceIn(1, maxMinutes)
        sliderMaxMinutes = maxMinutes
        if (slider.max != maxMinutes) slider.max = maxMinutes
        if (slider.progress != minutes) slider.progress = minutes
        slider.isEnabled = maxMinutes > 1 && !submitting
        ui.setActionEnabled(confirm, !submitting)
        ui.setActionEnabled(cancel, !submitting)
        renderSelectedMinutes(minutes, maxMinutes)
    }

    private fun renderSelectedMinutes(minutes: Int, maxMinutes: Int) {
        val label = ui.text("延时 ${minutes} 分钟", "Extend ${minutes} min")
        if (confirm.text.toString() != label) confirm.text = label
        // Keep one minute on the action color, including the single-value case.
        val fraction = if (maxMinutes == 1) 0f else (minutes - 1).toFloat() / (maxMinutes - 1)
        val surface = ColorUtils.compositeColors(
            ui.colors.surfaceContainer, ColorUtils.setAlphaComponent(ui.colors.surface, 255),
        )
        val fill = ColorUtils.compositeColors(
            ColorUtils.blendARGB(ui.colors.primary, ui.colors.danger, fraction), surface,
        )
        if (confirmFill == fill) return
        confirmFill = fill
        val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, fill)
        val blackContrast = ColorUtils.calculateContrast(Color.BLACK, fill)
        confirm.setTextColor(if (whiteContrast >= blackContrast) Color.WHITE else Color.BLACK)
        confirm.background = RippleDrawable(
            ColorStateList.valueOf(ui.colors.outline), ui.background(fill, 14f), null,
        )
        confirm.backgroundTintList = null
    }

    fun isEntryLaidOut(requireWindowFocus: Boolean): Boolean =
        (!requireWindowFocus || entry.hasWindowFocus()) && ControlPanelMount.isActuallyVisible(entry)

    fun isEntryReady(requireWindowFocus: Boolean): Boolean =
        isEntryLaidOut(requireWindowFocus) && entry.isEnabled && entry.isClickable &&
            entry.currentTextColor != Color.TRANSPARENT

    fun isSelectionOperable(requireWindowFocus: Boolean): Boolean =
        isOperable(confirm, requireWindowFocus) && (sliderMaxMinutes == 1 || isOperable(slider, requireWindowFocus))

    private fun isOperable(view: View, requireWindowFocus: Boolean): Boolean {
        if (!view.isEnabled || (requireWindowFocus && !view.hasWindowFocus()) ||
            !ControlPanelMount.isActuallyVisible(view)) return false
        return true
    }

    private fun setVisible(view: View, visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        if (view.visibility != visibility) view.visibility = visibility
    }
}

/** The elapsed deadline is authoritative. Animation frames only redraw its remaining fraction. */
// LSPosed constructs this view inside arbitrary target themes, including non-AppCompat themes.
@SuppressLint("AppCompatCustomView")
private class ExtensionEntryButton(
    context: Context,
    ui: ControlPanelStyle,
    onOpen: () -> Unit,
) : Button(context) {
    private var deadlineElapsed: Long? = null
    private val labelColor = ui.colors.onPrimary
    private val entryBackground = ExtensionEntryBackground(ui)

    init {
        text = ui.text("延时", "Extend")
        isAllCaps = false
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setSingleLine(true)
        setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP)
        setTextColor(labelColor)
        setPadding(ui.dp(7), ui.dp(7), ui.dp(7), ui.dp(7))
        background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(labelColor, 64)),
            entryBackground,
            InsetDrawable(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }, ui.dp(6)),
        )
        stateListAnimator = null
        backgroundTintList = null
        clipToOutline = false
        visibility = View.INVISIBLE
        setOnClickListener {
            if (isEnabled && visibility == View.VISIBLE &&
                deadlineElapsed?.let { SystemClock.elapsedRealtime() < it } == true
            ) onOpen()
        }
    }

    fun render(entry: ExtensionChoiceControls.State.Entry?) {
        deadlineElapsed = entry?.deadlineElapsed
        val actionable = deadlineElapsed?.let { SystemClock.elapsedRealtime() < it } == true
        entryBackground.deadlineElapsed = deadlineElapsed
        setTextColor(if (actionable) labelColor else Color.TRANSPARENT)
        isEnabled = actionable
        isClickable = actionable
        isFocusable = actionable
        importantForAccessibility = if (actionable) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = if (entry != null && (deadlineElapsed == null || actionable)) View.VISIBLE else View.INVISIBLE
        entryBackground.invalidateSelf()
    }
}

private class ExtensionEntryBackground(ui: ControlPanelStyle) : Drawable() {
    var deadlineElapsed: Long? = null
    private val ringBounds = RectF()
    private val ringInset = ui.dp(4).toFloat()
    private val fillInset = ui.dp(6).toFloat()
    private val surface = ColorUtils.setAlphaComponent(ui.colors.surface, 255)
    private val ringColor = if (ColorUtils.calculateContrast(Color.WHITE, surface) >=
        ColorUtils.calculateContrast(Color.BLACK, surface)) Color.WHITE else Color.BLACK
    private val ringTrack = ColorUtils.setAlphaComponent(ringColor, 70)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.colors.primary }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ui.dp(2).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val frame = Runnable { invalidateSelf() }

    override fun draw(canvas: Canvas) {
        val remaining = (deadlineElapsed ?: return) - SystemClock.elapsedRealtime()
        if (remaining <= 0L) return
        ringBounds.set(bounds)
        ringBounds.inset(fillInset, fillInset)
        canvas.drawOval(ringBounds, fillPaint)
        ringBounds.inset(ringInset - fillInset, ringInset - fillInset)
        val progress = (remaining.toFloat() / ExtensionOpportunity.ENTRY_MILLIS).coerceIn(0f, 1f)
        ringPaint.color = ringTrack
        canvas.drawOval(ringBounds, ringPaint)
        if (progress > 0f) {
            ringPaint.color = ringColor
            canvas.drawArc(ringBounds, -90f, 360f * progress, false, ringPaint)
        }
        unscheduleSelf(frame)
        scheduleSelf(frame, SystemClock.uptimeMillis() + 16L)
    }

    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
}

/** Integer-minute slider shared by the plan and extension panels. */
internal fun ControlPanelStyle.minuteSeekBar(
    context: Context,
    maximum: Int,
    initial: Int = 1,
    onSelect: (Int) -> Unit,
): SeekBar = SeekBar(context).apply {
    max = maximum
    min = 1
    progress = initial
    minimumHeight = dp(48)
    splitTrack = false
    progressTintList = ColorStateList.valueOf(colors.primary)
    progressBackgroundTintList = ColorStateList.valueOf(colors.outline)
    thumbTintList = ColorStateList.valueOf(colors.primary)
    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(view: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser && view?.isEnabled == true) onSelect(progress)
        }
        override fun onStartTrackingTouch(view: SeekBar?) = Unit
        override fun onStopTrackingTouch(view: SeekBar?) = Unit
    })
}
