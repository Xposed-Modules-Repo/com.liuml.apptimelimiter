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
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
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
    private val value = ui.textView("", ControlPanelStyle.TextRole.VALUE).apply {
        gravity = Gravity.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val durationTitle = ui.textView(ui.text("本次延时时长", "Extension duration"), ControlPanelStyle.TextRole.LABEL).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val durationRow = ui.durationReadout(durationTitle, value)
    private val rangeStart = ui.durationEndpoint()
    private val rangeEnd = ui.durationEndpoint()
    private val range = ui.durationReadout(rangeStart, rangeEnd)
    private val confirm = ui.action("", primary = true, onClick = onConfirm)
    private val cancel = ui.action(ui.text("取消", "Cancel"), onClick = onCancel)
    private val slider = ui.minuteSeekBar(context, 1) { minutes ->
        renderSelectedMinutes(minutes, sliderMaxMinutes)
        onSelect(minutes)
    }.apply {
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
        addView(durationRow, ui.matchWrap(topMargin = 6, bottomMargin = 4))
        addView(slider)
        addView(range, ui.matchWrap(bottomMargin = 6))
        addView(buttonRow, ui.matchWrap())
        visibility = View.GONE
    }

    private fun showSelection(statusText: String, interactionsVisible: Boolean) {
        val newlyShown = selection.visibility != View.VISIBLE ||
            (interactionsVisible && buttonRow.visibility != View.VISIBLE)
        setVisible(selection, true)
        setVisible(durationRow, interactionsVisible)
        setVisible(slider, interactionsVisible)
        setVisible(range, interactionsVisible)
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
        val duration = RuntimeControlSpec.minutes(minutes.toLong(), ui.english)
        val label = ui.text("延时 $duration", "Extend by $duration")
        value.text = duration
        rangeStart.text = RuntimeControlSpec.minutes(1, ui.english)
        rangeEnd.text = RuntimeControlSpec.minutes(maxMinutes.toLong(), ui.english)
        setVisible(rangeEnd, maxMinutes > 1)
        ui.setMinuteSeekBarSemantics(slider, durationTitle.text.toString(), minutes)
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
        val foreground = if (whiteContrast >= blackContrast) Color.WHITE else Color.BLACK
        confirm.setTextColor(foreground)
        confirm.background = ui.actionRipple(fill, foreground)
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
        text = ui.text("选择延时", "Choose extension")
        isAllCaps = false
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setSingleLine(false)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        minHeight = ui.dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        minimumHeight = ui.dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        minWidth = ui.dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        minimumWidth = ui.dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        maxLines = Int.MAX_VALUE
        ellipsize = null
        setTextColor(labelColor)
        val countWidth = (entryBackground.countdownWidth + ui.dp(12)).coerceAtLeast(ui.dp(12))
        setPaddingRelative(ui.dp(12), ui.dp(9), countWidth, ui.dp(13))
        background = ui.actionRipple(ui.colors.primary, labelColor, entryBackground)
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

private class ExtensionEntryBackground(private val ui: ControlPanelStyle) : Drawable() {
    var deadlineElapsed: Long? = null
    private val area = RectF()
    private val radius = ui.dp(RuntimeControlSpec.ACTION_CORNER_DP).toFloat()
    private val margin = ui.dp(7).toFloat()
    private val trackHeight = ui.dp(2).toFloat()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.colors.primary }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.colors.onPrimary }
    private val countdown = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.colors.onPrimary
        typeface = Typeface.MONOSPACE
        textSize = ui.sp(12f)
    }
    val countdownWidth = countdown.measureText(label(5L)).toInt() + ui.dp(8)
    private fun label(seconds: Long) = ui.text("$seconds 秒", "${seconds}s")
    private val frame = Runnable { invalidateSelf() }

    override fun draw(canvas: Canvas) {
        val remaining = (deadlineElapsed ?: return) - SystemClock.elapsedRealtime()
        if (remaining <= 0L) return
        area.set(bounds)
        canvas.drawRoundRect(area, radius, radius, fill)
        val text = label((remaining + 999L) / 1_000L)
        val textWidth = countdown.measureText(text)
        val textX = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) area.left + margin
            else area.right - margin - textWidth
        val textY = area.centerY() - (countdown.ascent() + countdown.descent()) * .5f
        canvas.drawText(text, textX, textY, countdown)
        val width = (area.width() - 2f * margin).coerceAtLeast(0f)
        val y = area.bottom - margin
        val left = area.left + margin
        val fraction = (remaining.toFloat() / ExtensionOpportunity.ENTRY_MILLIS).coerceIn(0f, 1f)
        progressPaint.alpha = 85
        canvas.drawRect(left, y, left + width, y + trackHeight, progressPaint)
        progressPaint.alpha = 255
        canvas.drawRect(left, y, left + width * fraction, y + trackHeight, progressPaint)
        unscheduleSelf(frame)
        scheduleSelf(frame, SystemClock.uptimeMillis() + 16L)
    }

    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
}

/** Integer-minute slider for the LinearLayout rows in the plan and extension panels. */
internal fun ControlPanelStyle.minuteSeekBar(
    context: Context,
    maximum: Int,
    initial: Int = 1,
    onSelect: (Int) -> Unit,
): SeekBar = SeekBar(context).apply {
    max = maximum
    min = 1
    progress = initial
    keyProgressIncrement = 1
    // AbsSeekBar's WRAP_CONTENT height follows the track and thumb, ignoring View.minimumHeight.
    // Keep a separate layout height for touch so enlarging it never requires thicker visuals.
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP),
    )
    isFocusable = true
    splitTrack = false
    val thickness = dp(RuntimeControlSpec.TRACK_DP)
    val diameter = dp(RuntimeControlSpec.THUMB_DP)
    progressDrawable = LayerDrawable(arrayOf(
        background(colors.outline, RuntimeControlSpec.TRACK_DP / 2f),
        ClipDrawable(background(colors.primary, RuntimeControlSpec.TRACK_DP / 2f), Gravity.START, ClipDrawable.HORIZONTAL),
    )).apply {
        setId(0, android.R.id.background)
        setId(1, android.R.id.progress)
        for (index in 0..1) {
            setLayerHeight(index, thickness)
            setLayerGravity(index, Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)
        }
    }
    thumb = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(this@minuteSeekBar.colors.primary)
        setSize(diameter, diameter)
    }
    val enabledTint = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(colors.textSecondary, colors.primary),
    )
    progressTintList = enabledTint
    thumbTintList = enabledTint
    thumbOffset = diameter / 2
    setPaddingRelative(thumbOffset, paddingTop, thumbOffset, paddingBottom)
    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(view: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser && view?.isEnabled == true) onSelect(progress)
        }
        override fun onStartTrackingTouch(view: SeekBar?) = Unit
        override fun onStopTrackingTouch(view: SeekBar?) = Unit
    })
}

internal fun ControlPanelStyle.durationEndpoint() = textView("", ControlPanelStyle.TextRole.HELPER).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

internal fun ControlPanelStyle.durationReadout(start: TextView, end: TextView) = LinearLayout(start.context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    end.gravity = Gravity.END or Gravity.CENTER_VERTICAL
    addView(start, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    addView(end, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
}

/** Keep the platform SeekBar role and range actions so keys and TalkBack can change the value. */
internal fun ControlPanelStyle.setMinuteSeekBarSemantics(slider: SeekBar, label: String, minutes: Int) {
    slider.keyProgressIncrement = 1
    val range = RuntimeControlSpec.spokenRange(slider.min, slider.max, english)
    val description = "$label, $range"
    if (slider.contentDescription != description) slider.contentDescription = description
    val value = RuntimeControlSpec.spokenMinutes(minutes, english)
    if (ViewCompat.getStateDescription(slider) != value) ViewCompat.setStateDescription(slider, value)
}
