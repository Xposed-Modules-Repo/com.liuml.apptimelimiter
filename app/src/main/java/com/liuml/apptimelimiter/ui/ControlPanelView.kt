package com.liuml.apptimelimiter.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Display only: owners supply authoritative copy, action eligibility and completion. */
@SuppressLint("ViewConstructor")
open class ControlPanelView(
    context: Context,
    palette: TargetUiColors,
    english: Boolean,
    private val fullPage: Boolean = true,
) : LinearLayout(context) {
    val ui = ControlPanelStyle(context, palette, english)
    val statusView = ui.textView("", ControlPanelStyle.TextRole.LABEL)
    val titleView = ui.textView("", ControlPanelStyle.TextRole.TITLE)
    val descriptionView = ui.textView("", ControlPanelStyle.TextRole.BODY)
    val body = LinearLayout(context).apply { orientation = VERTICAL }
    val actions = LinearLayout(context).apply { orientation = VERTICAL }
    val feedbackView = ui.textView("", ControlPanelStyle.TextRole.BODY).apply {
        visibility = GONE
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val headerActions = LinearLayout(context).apply { orientation = HORIZONTAL }
    private val appNameView = ui.textView("", ControlPanelStyle.TextRole.APP_NAME)
    private val appIcon = ImageView(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    private val usageView = ui.textView("", ControlPanelStyle.TextRole.BODY)
    private val usageRegion = UsageRegion(context).apply {
        addView(usageView, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    private val header = LinearLayout(context).apply { orientation = VERTICAL }
    private val headerScroll = CappedScrollView(context)
    private val actionScroll = CappedScrollView(context)
    private val bodyScroll = ScrollView(context)
    private val bodyParams = ui.matchWrap()
    private var identityKey: Pair<String?, String?>? = null

    init {
        orientation = VERTICAL
        isClickable = true
        val horizontal = ui.dp(18)
        val vertical = ui.dp(12)
        setPadding(horizontal, vertical, horizontal, vertical)
        background = ui.background(palette.surface, if (fullPage) 0f else 24f)
        if (fullPage) {
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val safe = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime(),
                )
                view.setPadding(horizontal + safe.left, vertical + safe.top,
                    horizontal + safe.right, vertical + safe.bottom)
                insets
            }
        }
        val identity = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(appIcon, LayoutParams(ui.dp(40), ui.dp(40)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(ui.dp(10), 0, ui.dp(8), 0)
                addView(appNameView, ui.matchWrap())
                addView(statusView, ui.matchWrap(topMargin = 2))
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(headerActions, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        header.addView(identity, ui.matchWrap())
        header.addView(titleView, ui.matchWrap(topMargin = 10, bottomMargin = 8))
        headerScroll.addView(header, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        body.addView(descriptionView, ui.matchWrap(bottomMargin = 10))
        body.addView(usageRegion, ui.matchWrap(bottomMargin = 12))
        bodyScroll.apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(body, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        val actionContent = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(feedbackView, ui.matchWrap(bottomMargin = 8))
            addView(actions, ui.matchWrap())
        }
        actionScroll.addView(actionContent, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(headerScroll, ui.matchWrap())
        addView(bodyScroll, bodyParams)
        addView(actionScroll, ui.matchWrap(topMargin = 8))
        setAppIdentity(null)
        setUsageLines(emptyList())
    }

    fun setAppIdentity(packageName: String?, displayName: String? = null) {
        val key = packageName to displayName
        if (identityKey == key) return
        identityKey = key
        val info = packageName?.takeIf(String::isNotBlank)?.let {
            runCatching { context.packageManager.getApplicationInfo(it, 0) }.getOrNull()
        }
        appNameView.text = displayName?.takeIf(String::isNotBlank)
            ?: info?.let { runCatching { context.packageManager.getApplicationLabel(it).toString() }.getOrNull() }
            ?: packageName?.takeIf(String::isNotBlank)
            ?: ui.text("目标应用", "Target app")
        appIcon.setImageDrawable(info?.let {
            runCatching { context.packageManager.getApplicationIcon(it) }.getOrNull()
        } ?: FunctionIconDrawable("shield", ui.colors.primary))
    }

    /** Empty/missing measurements must never be displayed as zero usage. */
    fun setUsageLines(lines: List<String>?) {
        val text = lines.orEmpty().filter(String::isNotBlank).joinToString("\n")
            .ifBlank { ui.text("用量：暂不可用", "Usage: temporarily unavailable") }
        if (usageView.text.toString() != text) usageView.text = text
    }

    /** Pre-rendered usage rows (styled spans) from resource keys; empty falls back to the placeholder. */
    fun setUsageText(text: CharSequence?) {
        val resolved = text?.takeIf(CharSequence::isNotBlank)
            ?: ui.text("用量：暂不可用", "Usage: temporarily unavailable")
        if (usageView.text?.toString() != resolved.toString()) usageView.text = resolved
    }

    /**
     * Hides the usage block entirely. Used when every measurement is unknown: showing the
     * placeholder would claim the numbers are unavailable rather than simply not collected.
     */
    fun setUsageTextVisible(visible: Boolean) {
        usageView.visibility = if (visible) VISIBLE else if (usageRegion.reserveHeight) INVISIBLE else GONE
    }

    internal fun keepRestrictionUsageSpace() {
        usageRegion.reserveHeight = true
    }

    internal fun addBeforeUsage(view: View, params: LayoutParams) {
        // The description can also wrap as a countdown changes. Keep controls above both.
        body.addView(view, body.indexOfChild(descriptionView), params)
    }

    private class UsageRegion(context: Context) : android.widget.FrameLayout(context) {
        var reserveHeight = false
        private var measuredWidthSpec: Int? = null
        private var reservedHeight = 0

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            if (!reserveHeight) return
            if (measuredWidthSpec != widthMeasureSpec) {
                measuredWidthSpec = widthMeasureSpec
                reservedHeight = 0
            }
            reservedHeight = maxOf(reservedHeight, measuredHeight)
            setMeasuredDimension(measuredWidthAndState, resolveSizeAndState(reservedHeight, heightMeasureSpec, 0))
        }
    }

    fun setFeedback(message: String?) {
        feedbackView.text = message.orEmpty()
        feedbackView.visibility = if (message.isNullOrBlank()) GONE else VISIBLE
        if (feedbackView.visibility == VISIBLE) actionScroll.smoothScrollTo(0, 0)
    }

    fun addAction(label: String, primary: Boolean = false, onClick: () -> Unit): Button =
        ui.action(label, primary, onClick = onClick).also {
            actions.addView(it, ui.matchWrap(topMargin = 6))
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (fullPage) ViewCompat.requestApplyInsets(this)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val screenLimit = (resources.displayMetrics.heightPixels * if (fullPage) 1f else .88f).toInt()
        val limit = when (mode) {
            MeasureSpec.UNSPECIFIED -> screenLimit
            else -> MeasureSpec.getSize(heightMeasureSpec)
        }.coerceAtLeast(0)
        val available = (limit - paddingTop - paddingBottom - ui.dp(8)).coerceAtLeast(0)
        // Headers and actions can themselves scroll at large font sizes. Reserve room for the
        // middle section, and never give buttons a fixed text-clipping height.
        headerScroll.maximumHeight = (available * .30f).toInt()
        actionScroll.maximumHeight = (available * .45f).toInt()
        // Mutate the installed parameters without requesting another traversal from onMeasure.
        bodyParams.height = LayoutParams.WRAP_CONTENT
        bodyParams.weight = 0f
        bodyScroll.forceLayout()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        if (mode == MeasureSpec.EXACTLY || measuredHeight > limit) {
            bodyParams.height = 0
            bodyParams.weight = 1f
            bodyScroll.forceLayout()
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.EXACTLY))
        }
    }

    private class CappedScrollView(context: Context) : ScrollView(context) {
        var maximumHeight = Int.MAX_VALUE
            set(value) {
                if (field == value) return
                field = value
                // The outer window can shrink without changing this child's UNSPECIFIED spec.
                // Invalidate its measurement cache even when width remains unchanged.
                forceLayout()
            }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val limit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maximumHeight
                else minOf(maximumHeight, MeasureSpec.getSize(heightMeasureSpec))
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        }
    }
}

/** One type scale and action construction path for both manager and target-process Views. */
class ControlPanelStyle(
    private val context: Context,
    val colors: TargetUiColors,
    private val english: Boolean,
) {
    private val actionRanks = java.util.WeakHashMap<TextView, Boolean>()
    enum class TextRole { LABEL, APP_NAME, TITLE, BODY, HELPER, VALUE }
    fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
    fun text(chinese: String, englishText: String) = if (english) englishText else chinese

    fun textView(value: String, role: TextRole = TextRole.BODY) = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, when (role) {
            TextRole.LABEL, TextRole.HELPER -> 13f
            TextRole.APP_NAME -> 17f
            TextRole.TITLE -> 24f
            TextRole.BODY -> 16f
            TextRole.VALUE -> 30f
        })
        setTextColor(when (role) {
            TextRole.LABEL, TextRole.VALUE -> colors.primary
            TextRole.HELPER, TextRole.BODY -> colors.textSecondary
            else -> colors.textPrimary
        })
        if (role != TextRole.BODY && role != TextRole.HELPER) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(dp(2).toFloat(), 1f)
    }

    fun action(label: String, primary: Boolean = false, enabled: Boolean = true,
        onClick: () -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.DEFAULT_BOLD
        minHeight = dp(48)
        minimumHeight = dp(48)
        minWidth = 0
        minimumWidth = 0
        setSingleLine(false)
        maxLines = Int.MAX_VALUE
        ellipsize = null
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setActionPrimary(this, primary)
        setOnClickListener { if (isEnabled) onClick() }
        setActionEnabled(this, enabled)
    }

    /** One action can change rank as eligibility changes, e.g. delay available vs exhausted. */
    fun setActionPrimary(view: TextView, primary: Boolean) {
        if (actionRanks[view] == primary) return
        actionRanks[view] = primary
        view.setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(colors.textSecondary, if (primary) colors.onPrimary else colors.onPrimaryContainer),
        ))
        view.background = RippleDrawable(ColorStateList.valueOf(colors.outline),
            background(if (primary) colors.primary else colors.primaryContainer, 14f), null)
        view.backgroundTintList = null
    }

    fun setActionEnabled(view: TextView, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else .5f
    }

    fun background(color: Int, radiusDp: Float = 16f) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * context.resources.displayMetrics.density
    }

    fun matchWrap(topMargin: Int = 0, bottomMargin: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        this.topMargin = dp(topMargin)
        this.bottomMargin = dp(bottomMargin)
    }
}

/** Mount only; no lifecycle, rule, task-exit or success policy is inferred here. */
object ControlPanelMount {
    fun attach(activity: Activity, panel: View): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val decor = activity.window.decorView as? ViewGroup ?: return false
        if (panel.parent != null && panel.parent !== decor) return false
        if (panel.parent == null) decor.addView(panel, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        panel.bringToFront()
        panel.requestLayout()
        panel.requestFocus()
        ViewCompat.requestApplyInsets(panel)
        return panel.parent === decor
    }

    fun detach(panel: View) { (panel.parent as? ViewGroup)?.removeView(panel) }

    /** Focus changes from IME, PIN verification or another window do not mean detachment. */
    fun isActuallyVisible(panel: View): Boolean {
        if (panel.parent == null || !panel.isAttachedToWindow || !panel.isShown ||
            panel.windowVisibility != View.VISIBLE || panel.width <= 0 || panel.height <= 0) return false
        var ancestor: View? = panel
        while (ancestor != null) {
            if (ancestor.visibility != View.VISIBLE || ancestor.alpha <= 0f) return false
            ancestor = ancestor.parent as? View
        }
        val visible = Rect()
        return panel.getGlobalVisibleRect(visible) && !visible.isEmpty
    }
}
