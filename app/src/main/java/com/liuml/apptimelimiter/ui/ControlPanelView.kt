package com.liuml.apptimelimiter.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.liuml.apptimelimiter.core.EmbeddedSafeAreaPolicy.Edges

/** Display only: owners supply authoritative copy, action eligibility and completion. */
@SuppressLint("ViewConstructor")
open class ControlPanelView(
    context: Context,
    palette: TargetUiColors,
    english: Boolean,
    private val fullPage: Boolean = true,
    private val compact: Boolean = false,
    private val windowInsetsHandledByHost: Boolean = false,
) : LinearLayout(context) {
    val ui = ControlPanelStyle(context, palette, english)
    val statusView = ui.textView("", ControlPanelStyle.TextRole.LABEL)
    val titleView = ui.textView("", ControlPanelStyle.TextRole.TITLE).apply {
        ViewCompat.setAccessibilityHeading(this, true)
    }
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
    private val bodyHost = FrameLayout(context)
    private val pickerScroll = ScrollView(context).apply { visibility = GONE }
    private val pinnedAction = FrameLayout(context).apply { visibility = GONE }
    private var pinnedEntry: View? = null
    private var pinnedOutcome: View? = null
    private var showPinnedEntry = false
    private var showPinnedOutcome = false
    private val bodyParams = ui.matchWrap()
    private val shortWindow = resources.configuration.screenHeightDp in 1..420
    private val baseHorizontal = ui.dp(if (compact && shortWindow) 12 else 18)
    private val baseVertical = ui.dp(if (compact && shortWindow) 6 else 12)
    private var identityKey: Pair<String?, String?>? = null

    init {
        orientation = VERTICAL
        isClickable = true
        setPadding(baseHorizontal, baseVertical, baseHorizontal, baseVertical)
        background = ui.background(palette.surface, if (fullPage) 0f else if (compact) 8f else 24f)
        if (fullPage && !windowInsetsHandledByHost) {
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val safe = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime(),
                )
                view.setPadding(baseHorizontal + safe.left, baseVertical + safe.top,
                    baseHorizontal + safe.right, baseVertical + safe.bottom)
                insets
            }
        }
        val identity = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val iconSize = ui.dp(if (compact) 32 else 40)
            addView(appIcon, LayoutParams(iconSize, iconSize))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(ui.dp(10), 0, ui.dp(8), 0)
                addView(appNameView, ui.matchWrap())
                addView(statusView, ui.matchWrap(topMargin = 2))
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(headerActions, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        header.addView(identity, ui.matchWrap())
        if (compact) {
            header.addView(divider(), LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(1)).apply {
                topMargin = ui.dp(if (shortWindow) 4 else 8)
                bottomMargin = ui.dp(2)
            })
            titleView.textSize = if (shortWindow) 23f else 28f
            body.addView(titleView, ui.matchWrap(topMargin = 8, bottomMargin = 6))
        } else {
            header.addView(titleView, ui.matchWrap(topMargin = 10, bottomMargin = 8))
        }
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
            if (compact) addView(divider(), LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(1)))
            addView(feedbackView, ui.matchWrap(bottomMargin = 8))
            addView(actions, ui.matchWrap())
        }
        actionScroll.addView(actionContent, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(headerScroll, ui.matchWrap())
        if (compact) {
            bodyHost.addView(bodyScroll, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            bodyHost.addView(pickerScroll, FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
            ))
            addView(bodyHost, bodyParams)
            addView(pinnedAction, ui.matchWrap(topMargin = 4))
        } else {
            addView(bodyScroll, bodyParams)
        }
        addView(actionScroll, ui.matchWrap(topMargin = 8))
        setAppIdentity(null)
        setUsageLines(emptyList())
    }

    internal fun applyEmbeddedSafeArea(safe: Edges): Boolean {
        if (!windowInsetsHandledByHost) return false
        val left = baseHorizontal + safe.left
        val top = baseVertical + safe.top
        val right = baseHorizontal + safe.right
        val bottom = baseVertical + safe.bottom
        if (paddingLeft == left && paddingTop == top && paddingRight == right && paddingBottom == bottom) {
            return false
        }
        setPadding(left, top, right, bottom)
        return true
    }

    private fun divider() = View(context).apply {
        setBackgroundColor(ui.colors.outline)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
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

    internal fun setCompactExtensionControls(entry: View, selection: View) {
        pinnedEntry?.let(pinnedAction::removeView)
        pinnedEntry = entry
        pinnedAction.addView(entry, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        pickerScroll.removeAllViews()
        pickerScroll.addView(selection, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    internal fun setCompactExtensionOutcome(view: View) {
        pinnedOutcome?.let(pinnedAction::removeView)
        pinnedOutcome = view
        pinnedAction.addView(view, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        updatePinnedAction()
    }

    internal fun showCompactExtensionOutcome(show: Boolean) {
        showPinnedOutcome = show
        updatePinnedAction()
    }

    internal fun showCompactExtensionControls(entry: Boolean, selection: Boolean) {
        showPinnedEntry = entry
        pickerScroll.visibility = if (selection) VISIBLE else GONE
        bodyScroll.visibility = if (selection) GONE else VISIBLE
        updatePinnedAction()
    }

    private fun updatePinnedAction() {
        val outcome = showPinnedOutcome && !showPinnedEntry && pickerScroll.visibility != VISIBLE
        pinnedOutcome?.visibility = if (outcome) VISIBLE else GONE
        pinnedAction.visibility = if (showPinnedEntry || outcome) VISIBLE else GONE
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
        val selecting = pickerScroll.visibility == VISIBLE
        headerScroll.maximumHeight = (available * if (selecting) .20f else .30f).toInt()
        actionScroll.maximumHeight = (available * if (selecting) .30f else .45f).toInt()
        // Mutate the installed parameters without requesting another traversal from onMeasure.
        bodyParams.height = LayoutParams.WRAP_CONTENT
        bodyParams.weight = 0f
        bodyScroll.forceLayout()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        if (mode == MeasureSpec.EXACTLY || measuredHeight > limit) {
            bodyParams.height = 0
            bodyParams.weight = 1f
            bodyHost.forceLayout()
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
    internal val english: Boolean,
) {
    private val actionRanks = java.util.WeakHashMap<TextView, Boolean>()
    enum class TextRole { LABEL, APP_NAME, TITLE, BODY, HELPER, VALUE }
    fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
    internal fun sp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics)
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
        minHeight = dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        minimumHeight = dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        minWidth = dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        minimumWidth = dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        setSingleLine(false)
        maxLines = Int.MAX_VALUE
        ellipsize = null
        setPadding(dp(14), dp(12), dp(14), dp(12))
        stateListAnimator = null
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
        view.background = actionRipple(
            fill = if (primary) colors.primary else colors.primaryContainer,
            foreground = if (primary) colors.onPrimary else colors.onPrimaryContainer,
            outlined = !primary,
        )
        view.backgroundTintList = null
    }

    internal fun actionRipple(
        fill: Int, foreground: Int, fillDrawable: Drawable? = null, outlined: Boolean = false,
    ): RippleDrawable {
        val radius = RuntimeControlSpec.ACTION_CORNER_DP.toFloat()
        val pressed = ColorUtils.setAlphaComponent(foreground, 51)
        val focused = ColorUtils.setAlphaComponent(foreground, 36)
        return RippleDrawable(
            ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focused, pressed)),
            fillDrawable ?: background(fill, radius).apply {
                if (outlined) setStroke(dp(1), this@ControlPanelStyle.colors.outline)
            },
            background(Color.WHITE, radius),
        )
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
