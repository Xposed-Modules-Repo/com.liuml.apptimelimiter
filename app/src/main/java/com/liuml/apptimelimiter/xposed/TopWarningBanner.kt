package com.liuml.apptimelimiter.xposed

import android.animation.LayoutTransition
import android.app.Activity
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.core.WarningBannerLayoutPolicy
import com.liuml.apptimelimiter.core.WindowVisibilitySnapshot
import com.liuml.apptimelimiter.ui.RuntimeControlSpec
import com.liuml.apptimelimiter.ui.TargetUiColors
import com.liuml.apptimelimiter.ui.TargetUiPalette
import java.lang.ref.WeakReference
import kotlin.math.max

internal enum class WarningBannerKind {
    TIME_LIMIT,
    SCHEDULE,
    SESSION_PLAN,
    USAGE_MILESTONE,
    LIMIT_TIP,
}

internal data class BannerVisibilitySnapshot(
    val rootAttached: Boolean,
    val rootShown: Boolean,
    val rootLaidOut: Boolean,
    val rootWidth: Int,
    val rootHeight: Int,
    val rootAlpha: Float,
    val rootTransitionAlpha: Float,
    val rootTranslationX: Float,
    val rootTranslationY: Float,
    val rootScaleX: Float,
    val rootScaleY: Float,
    val rootLayoutParams: String,
    val rootVisibility: Int,
    val rootWindowVisibility: Int,
    val rootParent: String,
    val rootIndex: Int,
    val decorAttached: Boolean,
    val decorShown: Boolean,
    val decorWidth: Int,
    val decorHeight: Int,
    val decorAlpha: Float,
    val decorVisibility: Int,
    val decorWindowVisibility: Int,
    val decorParent: String,
    val decorChildCount: Int,
    val decorHasLayoutTransition: Boolean,
    val decorAppearingTransitionEnabled: Boolean,
    val rootHasWindowFocus: Boolean = true,
    val decorHasWindowFocus: Boolean = true,
) {
    val isVisible: Boolean
        get() = WindowVisibilitySnapshot(
            hasWindowFocus = rootHasWindowFocus,
            attachedToWindow = rootAttached,
            shown = rootShown,
            width = rootWidth,
            height = rootHeight,
            alpha = minOf(rootAlpha, rootTransitionAlpha),
        ).isActuallyVisible() && WindowVisibilitySnapshot(
            hasWindowFocus = decorHasWindowFocus,
            attachedToWindow = decorAttached,
            shown = decorShown,
            width = decorWidth,
            height = decorHeight,
            alpha = decorAlpha,
        ).isActuallyVisible()

    fun describe(): String = buildString {
        append("root(attached=$rootAttached,shown=$rootShown,laidOut=$rootLaidOut,")
        append("size=${rootWidth}x$rootHeight,alpha=$rootAlpha,transitionAlpha=$rootTransitionAlpha,")
        append("translation=($rootTranslationX,$rootTranslationY),scale=($rootScaleX,$rootScaleY),")
        append("layoutParams=$rootLayoutParams,visibility=$rootVisibility,")
        append("windowVisibility=$rootWindowVisibility,parent=$rootParent,index=$rootIndex);")
        append("decor(attached=$decorAttached,shown=$decorShown,")
        append("size=${decorWidth}x$decorHeight,alpha=$decorAlpha,visibility=$decorVisibility,")
        append("windowVisibility=$decorWindowVisibility,parent=$decorParent,")
        append("children=$decorChildCount,layoutTransition=$decorHasLayoutTransition,")
        append("appearingTransition=$decorAppearingTransitionEnabled,")
        append("rootFocus=$rootHasWindowFocus,decorFocus=$decorHasWindowFocus);visible=$isVisible")
    }
}

internal class TopWarningBanner private constructor(
    val kind: WarningBannerKind,
    private val hostActivity: WeakReference<Activity>,
    private val root: FrameLayout,
    private val titleView: TextView,
    private val messageView: TextView,
    private val progressView: ProgressBar,
    private val maxProgressMillis: Long,
    private val primaryAction: View?,
) {
    fun revealPrimaryAction() {
        primaryAction?.visibility = View.VISIBLE
    }
    private val visibilityHandler = Handler(Looper.getMainLooper())
    private var visibilityWaitCheck: Runnable? = null
    private var visibilityWaitPending = false
    private var visibilityWaitGeneration = 0L
    private var removed = false

    val isAttached: Boolean
        get() = root.isAttachedToWindow

    fun hostActivityOrNull(): Activity? = hostActivity.get()

    /**
     * Some hosts run a parent LayoutTransition when a child is added. That transition can
     * temporarily force our overlay alpha to zero even though it is attached and laid out.
     * The banner has no authored entrance animation, so keep its effective alpha opaque while
     * waiting for the host window to become genuinely visible.
     */
    private fun ensureBannerDrawnOpaque() {
        if (!root.isAttachedToWindow || !root.isShown()) return
        val transitionAlphaHidden = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            root.transitionAlpha < 1f
        if (root.alpha >= 1f && !transitionAlphaHidden) return
        root.animate().cancel()
        root.alpha = 1f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            root.transitionAlpha = 1f
        }
    }

    fun visibilitySnapshot(): BannerVisibilitySnapshot {
        val activityDecor = hostActivity.get()?.window?.decorView as? ViewGroup
        val decor = activityDecor ?: root.parent as? ViewGroup
        return BannerVisibilitySnapshot(
            rootAttached = root.isAttachedToWindow,
            rootShown = root.isShown,
            rootLaidOut = root.isLaidOut,
            rootWidth = root.width,
            rootHeight = root.height,
            rootAlpha = root.alpha,
            rootTransitionAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                root.transitionAlpha
            } else {
                root.alpha
            },
            rootTranslationX = root.translationX,
            rootTranslationY = root.translationY,
            rootScaleX = root.scaleX,
            rootScaleY = root.scaleY,
            rootLayoutParams = root.layoutParams?.toString() ?: "null",
            rootVisibility = root.visibility,
            rootWindowVisibility = root.windowVisibility,
            rootParent = root.parent?.javaClass?.name ?: "null",
            rootIndex = decor?.indexOfChild(root) ?: -1,
            decorAttached = decor?.isAttachedToWindow == true,
            decorShown = decor?.isShown == true,
            decorWidth = decor?.width ?: 0,
            decorHeight = decor?.height ?: 0,
            decorAlpha = decor?.alpha ?: 0f,
            decorVisibility = decor?.visibility ?: View.GONE,
            decorWindowVisibility = decor?.windowVisibility ?: View.GONE,
            decorParent = decor?.parent?.javaClass?.name ?: "null",
            decorChildCount = decor?.childCount ?: 0,
            decorHasLayoutTransition = decor?.layoutTransition != null,
            decorAppearingTransitionEnabled = decor?.layoutTransition
                ?.isTransitionTypeEnabled(LayoutTransition.APPEARING) == true,
            rootHasWindowFocus = root.hasWindowFocus(),
            decorHasWindowFocus = decor?.hasWindowFocus() == true,
        )
    }

    fun isActuallyVisible(): Boolean = visibilitySnapshot().isVisible

    fun isVisibilityPending(): Boolean = !removed && visibilityWaitPending

    fun awaitVisible(
        timeoutMillis: Long,
        onSample: ((BannerVisibilitySnapshot) -> Unit)? = null,
        callback: (Boolean) -> Unit,
    ): Boolean {
        if (removed) return false
        val generation = ++visibilityWaitGeneration
        visibilityWaitPending = true
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val poll = object : Runnable {
            override fun run() {
                if (removed || generation != visibilityWaitGeneration) return
                ensureBannerDrawnOpaque()
                val snapshot = visibilitySnapshot()
                onSample?.invoke(snapshot)
                if (snapshot.isVisible) {
                    finishVisibilityWait(generation, callback, true)
                    return
                }
                if (android.os.SystemClock.elapsedRealtime() - startedAt >= timeoutMillis) {
                    finishVisibilityWait(generation, callback, false)
                    return
                }
                visibilityHandler.postDelayed(this, VISIBILITY_POLL_INTERVAL_MS)
            }
        }
        visibilityWaitCheck = poll
        visibilityHandler.post(poll)
        return true
    }

    private fun finishVisibilityWait(
        generation: Long,
        callback: (Boolean) -> Unit,
        visible: Boolean,
    ) {
        if (generation != visibilityWaitGeneration) return
        visibilityWaitGeneration++
        visibilityWaitPending = false
        visibilityWaitCheck = null
        callback(visible)
    }

    fun update(title: String, message: String, remainingMillis: Long) {
        if (kind == WarningBannerKind.USAGE_MILESTONE) {
            val lines = message.lines().filter { it.isNotBlank() }
            titleView.text = lines.firstOrNull() ?: title
            messageView.text = lines.drop(1).joinToString("\n")
            messageView.visibility = if (lines.size > 1) View.VISIBLE else View.GONE
        } else {
            titleView.text = title
            messageView.text = message
        }
        progressView.progress = remainingMillis.coerceIn(0L, maxProgressMillis).toInt()
        root.contentDescription = "$title，$message"
    }

    fun remove() {
        removed = true
        visibilityWaitGeneration++
        visibilityWaitPending = false
        visibilityWaitCheck?.let(visibilityHandler::removeCallbacks)
        visibilityWaitCheck = null
        (root.parent as? ViewGroup)?.removeView(root)
    }

    companion object {
        fun attach(
            activity: Activity,
            kind: WarningBannerKind,
            title: String,
            message: String,
            remainingMillis: Long,
            maxProgressMillis: Long,
            fullScreen: Boolean = false,
            themeMode: AppThemeMode = AppThemeMode.SYSTEM,
            themeColor: AppThemeColor = AppThemeColor.GREEN,
            quote: String? = null,
            actionLabel: String? = null,
            deferPrimaryAction: Boolean = false,
            actionContentDescription: String? = null,
            onAction: (() -> Unit)? = null,
            secondaryActionLabel: String? = null,
            secondaryActionContentDescription: String? = null,
            onSecondaryAction: (() -> Unit)? = null,
            exitLabel: String? = null,
            exitContentDescription: String? = null,
            onExit: (() -> Unit)? = null,
        ): TopWarningBanner {
            val decor = activity.window.decorView as ViewGroup
            val colors = TargetUiPalette.resolve(activity, themeMode, themeColor)
            val density = activity.resources.displayMetrics.density
            fun dp(value: Int): Int = (value * density + 0.5f).toInt()
            val availableWidthDp = (windowWidth(activity) / density).toInt()
            val passiveReminder = kind == WarningBannerKind.LIMIT_TIP ||
                kind == WarningBannerKind.USAGE_MILESTONE && !fullScreen
            var primaryAction: View? = null
            val actionCount = listOf(
                exitLabel to onExit,
                actionLabel to onAction,
                secondaryActionLabel to onSecondaryAction,
            ).count { (label, action) -> label != null && action != null }
            val stackCompactActions = WarningBannerLayoutPolicy.shouldStackActions(
                fullScreen = fullScreen,
                availableWidthDp = availableWidthDp,
                actionCount = actionCount,
                fontScale = activity.resources.configuration.fontScale,
            )

            val root = FrameLayout(activity).apply {
                setPadding(
                    dp(if (fullScreen) FULL_SCREEN_PADDING_DP else 16),
                    dp(if (fullScreen) FULL_SCREEN_PADDING_DP else if (passiveReminder) 10 else 12),
                    dp(if (fullScreen) FULL_SCREEN_PADDING_DP else 12),
                    dp(if (fullScreen) FULL_SCREEN_PADDING_DP else 8),
                )
                background = roundedBackground(
                    color = if (fullScreen) colors.background else colors.primaryContainer,
                    radius = dp(if (fullScreen) 0 else 20).toFloat(),
                    strokeWidth = if (fullScreen) 0 else dp(1),
                    strokeColor = if (fullScreen) Color.TRANSPARENT else colors.outline,
                )
                elevation = if (fullScreen) 0f else dp(if (passiveReminder) 4 else 12).toFloat()
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                isClickable = fullScreen
                isFocusable = fullScreen
            }

            val contentColumn = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (fullScreen) Gravity.CENTER_HORIZONTAL else Gravity.NO_GRAVITY
                isClickable = false
                isFocusable = false
            }
            val contentRow = LinearLayout(activity).apply {
                orientation = if (fullScreen || stackCompactActions) {
                    LinearLayout.VERTICAL
                } else {
                    LinearLayout.HORIZONTAL
                }
                gravity = if (fullScreen) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
                isClickable = false
                isFocusable = false
            }
            val textColumn = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (fullScreen) Gravity.CENTER_HORIZONTAL else Gravity.NO_GRAVITY
                isClickable = false
                isFocusable = false
            }
            val titleView = TextView(activity).apply {
                setTextColor(if (fullScreen) colors.textPrimary else colors.onPrimaryContainer)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (fullScreen) 28f else 15f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                maxLines = if (passiveReminder) Int.MAX_VALUE else 2
                if (passiveReminder) includeFontPadding = false
                ellipsize = if (passiveReminder) null else TextUtils.TruncateAt.END
                gravity = if (fullScreen) Gravity.CENTER else Gravity.NO_GRAVITY
            }
            val messageView = TextView(activity).apply {
                setTextColor(colors.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (fullScreen) 16f else 12.5f)
                maxLines = if (passiveReminder) Int.MAX_VALUE else if (fullScreen) 3 else 2
                if (passiveReminder) includeFontPadding = false
                ellipsize = if (passiveReminder) null else TextUtils.TruncateAt.END
                gravity = if (fullScreen) Gravity.CENTER else Gravity.NO_GRAVITY
                setPadding(0, dp(if (fullScreen) 8 else 2), 0, 0)
            }
            textColumn.addView(
                titleView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            textColumn.addView(
                messageView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            if (fullScreen && !quote.isNullOrBlank()) {
                textColumn.addView(
                    TextView(activity).apply {
                        text = "“$quote”"
                        setTextColor(colors.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        gravity = Gravity.CENTER
                        maxLines = 2
                        setPadding(dp(14), dp(9), dp(14), dp(9))
                        background = roundedBackground(
                            color = colors.surfaceContainer,
                            radius = dp(16).toFloat(),
                            strokeWidth = 0,
                            strokeColor = Color.TRANSPARENT,
                        )
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(18) },
                )
            }
            // Normal windows show every line. Tiny windows bound the occupied area,
            // but preserve the complete text through local scrolling instead of truncation.
            val textContent: View = if (passiveReminder) {
                object : ScrollView(activity) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val windowHeight = decor.height.takeIf { it > 0 }
                            ?: activity.resources.displayMetrics.heightPixels
                        val limit = minOf(dp(220), (windowHeight * 0.4f).toInt()).coerceAtLeast(1)
                        val available = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED)
                            limit else minOf(limit, View.MeasureSpec.getSize(heightMeasureSpec))
                        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST))
                    }
                }.apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    isVerticalScrollBarEnabled = true
                    addView(textColumn, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ))
                }
            } else textColumn
            contentRow.addView(
                textContent,
                if (fullScreen || stackCompactActions) {
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                } else {
                    LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f,
                    )
                },
            )

            if (!fullScreen && (
                    exitLabel != null || actionLabel != null || secondaryActionLabel != null
                )
            ) {
                val actionColumn = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL or Gravity.END
                }
                fun compactActionParams(hasPrevious: Boolean): LinearLayout.LayoutParams =
                    if (stackCompactActions) {
                        LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            1f,
                        ).apply { if (hasPrevious) marginStart = dp(6) }
                    } else {
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { if (hasPrevious) marginStart = dp(8) }
                    }
                var hasPreviousAction = false
                if (exitLabel != null && onExit != null) {
                    actionColumn.addView(
                        actionTextView(activity, exitLabel, prominent = false, colors = colors, dp = ::dp).apply {
                            contentDescription = exitContentDescription ?: exitLabel
                            setOnClickListener { onExit() }
                        },
                        compactActionParams(hasPreviousAction),
                    )
                    hasPreviousAction = true
                }
                if (actionLabel != null && onAction != null) {
                    actionColumn.addView(
                        actionTextView(activity, actionLabel, prominent = true, colors = colors, dp = ::dp).apply {
                            contentDescription = actionContentDescription ?: actionLabel
                            setOnClickListener { onAction() }
                            primaryAction = this
                            if (deferPrimaryAction) visibility = View.GONE
                        },
                        compactActionParams(hasPreviousAction),
                    )
                    hasPreviousAction = true
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    actionColumn.addView(
                        actionTextView(
                            activity,
                            secondaryActionLabel,
                            prominent = false,
                            colors = colors,
                            dp = ::dp,
                        ).apply {
                            contentDescription = secondaryActionContentDescription ?: secondaryActionLabel
                            setOnClickListener { onSecondaryAction() }
                        },
                        compactActionParams(hasPreviousAction),
                    )
                }
                contentRow.addView(
                    actionColumn,
                    LinearLayout.LayoutParams(
                        if (stackCompactActions) {
                            ViewGroup.LayoutParams.MATCH_PARENT
                        } else {
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        },
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (stackCompactActions) {
                            topMargin = dp(8)
                        } else {
                            marginStart = dp(10)
                        }
                    },
                )
            }

            val progressView = ProgressBar(
                activity,
                null,
                android.R.attr.progressBarStyleHorizontal,
            ).apply {
                isIndeterminate = false
                max = maxProgressMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                progressTintList = ColorStateList.valueOf(colors.primary)
                progressBackgroundTintList = ColorStateList.valueOf(colors.outline)
                isClickable = false
                isFocusable = false
                if (passiveReminder) visibility = View.GONE
            }
            contentColumn.addView(
                contentRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            contentColumn.addView(
                progressView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(if (fullScreen) 5 else 3),
                ).apply { topMargin = dp(if (fullScreen) 24 else 8) },
            )
            root.addView(
                contentColumn,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    if (fullScreen) Gravity.CENTER else Gravity.TOP,
                ),
            )

            if (fullScreen && actionLabel != null && onAction != null) {
                val actionHitTarget = FrameLayout(activity).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = actionContentDescription ?: actionLabel
                    setOnClickListener { onAction() }
                    primaryAction = this
                    if (deferPrimaryAction) visibility = View.GONE
                }
                exposeActionRole(actionHitTarget)
                actionHitTarget.addView(
                    actionTextView(activity, actionLabel, prominent = false, colors = colors, dp = ::dp).apply {
                        isDuplicateParentStateEnabled = true
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    ),
                )
                root.addView(
                    actionHitTarget,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(FULL_SCREEN_ACTION_TOUCH_DP),
                        Gravity.TOP or Gravity.END,
                    ),
                )
            }
            if (fullScreen && secondaryActionLabel != null && onSecondaryAction != null) {
                val secondaryHitTarget = FrameLayout(activity).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = secondaryActionContentDescription ?: secondaryActionLabel
                    setOnClickListener { onSecondaryAction() }
                }
                exposeActionRole(secondaryHitTarget)
                secondaryHitTarget.addView(
                    actionTextView(
                        activity,
                        secondaryActionLabel,
                        prominent = false,
                        colors = colors,
                        dp = ::dp,
                    ).apply {
                        isDuplicateParentStateEnabled = true
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    ),
                )
                root.addView(
                    secondaryHitTarget,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(FULL_SCREEN_ACTION_TOUCH_DP),
                        Gravity.TOP or Gravity.END,
                    ).apply { topMargin = dp(FULL_SCREEN_ACTION_TOUCH_DP + 4) },
                )
            }
            if (fullScreen && exitLabel != null && onExit != null) {
                val exitHitTarget = FrameLayout(activity).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = exitContentDescription ?: exitLabel
                    setOnClickListener { onExit() }
                }
                exposeActionRole(exitHitTarget)
                exitHitTarget.addView(
                    actionTextView(activity, exitLabel, prominent = false, colors = colors, dp = ::dp).apply {
                        isDuplicateParentStateEnabled = true
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    ),
                )
                root.addView(
                    exitHitTarget,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(FULL_SCREEN_ACTION_TOUCH_DP),
                        Gravity.TOP or Gravity.START,
                    ),
                )
            }

            val horizontalMargin = dp(
                if (activity.resources.configuration.orientation ==
                    Configuration.ORIENTATION_LANDSCAPE
                ) {
                    LANDSCAPE_MARGIN_DP
                } else {
                    PORTRAIT_MARGIN_DP
                },
            )
            val isLandscape =
                activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val windowWidth = windowWidth(activity)
            val maxLandscapeWidth = dp(MAX_LANDSCAPE_WIDTH_DP)
            val layoutParams = if (fullScreen) {
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            } else {
                FrameLayout.LayoutParams(
                    bannerWidth(isLandscape, windowWidth, horizontalMargin, maxLandscapeWidth),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                ).apply {
                    topMargin = dp(TOP_MARGIN_DP)
                    leftMargin = horizontalMargin
                    rightMargin = horizontalMargin
                }
            }
            root.setOnApplyWindowInsetsListener { view, insets ->
                if (fullScreen) {
                    applyFullScreenInsets(view, insets, dp(FULL_SCREEN_PADDING_DP))
                } else {
                    applySafeInsets(
                        view,
                        insets,
                        dp(TOP_MARGIN_DP),
                        horizontalMargin,
                        isLandscape,
                        windowWidth,
                        maxLandscapeWidth,
                    )
                }
                insets
            }
            addBannerWithoutAppearingTransition(decor, root, layoutParams)
            root.requestApplyInsets()
            return TopWarningBanner(
                kind,
                WeakReference(activity),
                root,
                titleView,
                messageView,
                progressView,
                maxProgressMillis,
                primaryAction,
            ).also { it.update(title, message, remainingMillis) }
        }

        /**
         * The overlay must be visible immediately. Suppress only the host parent's one-shot
         * APPEARING transition while attaching it, then restore the parent's exact prior setting.
         */
        private fun addBannerWithoutAppearingTransition(
            decor: ViewGroup,
            root: View,
            layoutParams: ViewGroup.LayoutParams,
        ) {
            val transition = decor.layoutTransition
            val restoreAppearing = transition?.isTransitionTypeEnabled(
                LayoutTransition.APPEARING,
            ) == true
            if (restoreAppearing) {
                transition?.disableTransitionType(LayoutTransition.APPEARING)
            }
            try {
                root.alpha = 1f
                decor.addView(root, layoutParams)
                root.alpha = 1f
            } finally {
                if (restoreAppearing) {
                    transition?.enableTransitionType(LayoutTransition.APPEARING)
                }
            }
        }

        private fun exposeActionRole(view: View) {
            view.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (host.isClickable) info.className = android.widget.Button::class.java.name
                }
            }
        }

        private fun actionTextView(
            activity: Activity,
            label: String,
            prominent: Boolean,
            colors: TargetUiColors,
            dp: (Int) -> Int,
        ) = TextView(activity).apply {
            text = label
            setTextColor(if (prominent) colors.onPrimary else colors.onPrimaryContainer)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
            setPadding(dp(if (prominent) 13 else 10), 0, dp(if (prominent) 13 else 10), 0)
            val radius = dp(RuntimeControlSpec.ACTION_CORNER_DP).toFloat()
            val rippleColor = if (prominent) colors.onPrimary else colors.onPrimaryContainer
            background = RippleDrawable(
                ColorStateList.valueOf((rippleColor and 0x00ffffff) or 0x33000000),
                roundedBackground(
                    color = if (prominent) colors.primary else colors.primaryContainer,
                    radius = radius,
                    strokeWidth = if (prominent) 0 else dp(1),
                    strokeColor = if (prominent) Color.TRANSPARENT else colors.outline,
                ),
                roundedBackground(Color.WHITE, radius),
            )
            exposeActionRole(this)
            isClickable = false
            isFocusable = false
        }

        private fun roundedBackground(
            color: Int,
            radius: Float,
            strokeWidth: Int = 0,
            strokeColor: Int = Color.TRANSPARENT,
        ) = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radius
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }

        private fun bannerWidth(
            isLandscape: Boolean,
            windowWidth: Int,
            margin: Int,
            maxLandscapeWidth: Int,
        ): Int = if (!isLandscape) {
            ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            (windowWidth - margin * 2).coerceAtMost(maxLandscapeWidth).coerceAtLeast(1)
        }

        private fun windowWidth(activity: Activity): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.windowManager.currentWindowMetrics.bounds.width()
            } else {
                @Suppress("DEPRECATION")
                activity.resources.displayMetrics.widthPixels
            }

        @Suppress("DEPRECATION")
        private fun applyFullScreenInsets(view: View, insets: WindowInsets, basePadding: Int) {
            val systemInsets = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                ).let { SafeInsets(it.left, it.top, it.right, it.bottom) }
            } else {
                SafeInsets(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
            }
            view.setPadding(
                basePadding + systemInsets.left,
                basePadding + systemInsets.top,
                basePadding + systemInsets.right,
                basePadding + systemInsets.bottom,
            )
        }

        @Suppress("DEPRECATION")
        private fun applySafeInsets(
            view: View,
            insets: WindowInsets,
            baseTopMargin: Int,
            baseHorizontalMargin: Int,
            isLandscape: Boolean,
            windowWidth: Int,
            maxLandscapeWidth: Int,
        ) {
            val systemInsets = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                ).let { SafeInsets(it.left, it.top, it.right) }
            } else {
                SafeInsets(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                )
            }
            val cutoutInsets = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                displayCutoutInsets(insets)
            } else {
                SafeInsets.NONE
            }
            val safeLeft = max(systemInsets.left, cutoutInsets.left)
            val safeTop = max(systemInsets.top, cutoutInsets.top)
            val safeRight = max(systemInsets.right, cutoutInsets.right)
            val params = view.layoutParams as? FrameLayout.LayoutParams ?: return
            val newLeft = baseHorizontalMargin + safeLeft
            val newRight = baseHorizontalMargin + safeRight
            val newWidth = if (isLandscape) {
                (windowWidth - newLeft - newRight)
                    .coerceAtMost(maxLandscapeWidth)
                    .coerceAtLeast(1)
            } else {
                ViewGroup.LayoutParams.MATCH_PARENT
            }
            params.width = newWidth
            params.leftMargin = newLeft
            params.topMargin = baseTopMargin + safeTop
            params.rightMargin = newRight
            view.layoutParams = params
        }

        @SuppressLint("NewApi")
        private fun displayCutoutInsets(insets: WindowInsets): SafeInsets {
            val cutout = insets.displayCutout ?: return SafeInsets.NONE
            return SafeInsets(cutout.safeInsetLeft, cutout.safeInsetTop, cutout.safeInsetRight)
        }

        private data class SafeInsets(
            val left: Int,
            val top: Int,
            val right: Int,
            val bottom: Int = 0,
        ) {
            companion object {
                val NONE = SafeInsets(0, 0, 0)
            }
        }

        private const val PORTRAIT_MARGIN_DP = 12
        private const val LANDSCAPE_MARGIN_DP = 16
        private const val TOP_MARGIN_DP = 10
        private const val MAX_LANDSCAPE_WIDTH_DP = 520
        private const val FULL_SCREEN_PADDING_DP = 20
        private const val FULL_SCREEN_ACTION_TOUCH_DP = RuntimeControlSpec.ACTION_MIN_HEIGHT_DP
        private const val VISIBILITY_POLL_INTERVAL_MS = 25L
    }
}
