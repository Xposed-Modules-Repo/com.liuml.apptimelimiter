package com.liuml.apptimelimiter.ui

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.liuml.apptimelimiter.core.EmbeddedSafeAreaPolicy.Edges
import com.liuml.apptimelimiter.core.RestrictionPagePresentationPolicy

/** The restriction surface shared by target windows and independent Activity hosts. */
class WindowRestrictionPanel(
    context: Context,
    colors: TargetUiColors,
    private val english: Boolean,
    onExit: () -> Unit,
    onPin: () -> Unit,
    onExtend: () -> Unit,
    private val windowInsetsHandledByHost: Boolean = false,
) : FrameLayout(context) {
    internal val content = ControlPanelView(
        context, colors, english, compact = true, windowInsetsHandledByHost = windowInsetsHandledByHost,
    )

    private var embeddedSafeAreaReady = !windowInsetsHandledByHost

    internal fun applyEmbeddedSafeArea(safe: Edges): Boolean {
        val awaitingLayout = content.applyEmbeddedSafeArea(safe)
        embeddedSafeAreaReady = !awaitingLayout
        return awaitingLayout
    }

    override fun onDetachedFromWindow() {
        if (windowInsetsHandledByHost) embeddedSafeAreaReady = false
        super.onDetachedFromWindow()
    }
    private var extensionChoice: ExtensionChoiceControls? = null
    private var selectionOwnsHeading = false
    private var restrictionHeading: CharSequence = ""
    private val restrictionDetails = content.ui.textView("", ControlPanelStyle.TextRole.HELPER).apply {
        setPadding(0, content.ui.dp(10), 0, content.ui.dp(10))
        visibility = View.GONE
        isFocusable = true
        minimumHeight = content.ui.dp(RuntimeControlSpec.ACTION_MIN_HEIGHT_DP)
        ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        })
        setTextColor(colors.primary)
        setOnClickListener {
            restrictionDetailsExpanded = !restrictionDetailsExpanded
            renderRestrictionDetails()
        }
    }
    private var restrictionDetailsText: String? = null
    private var restrictionDetailsExpanded = false
    private val quote = content.ui.textView("", ControlPanelStyle.TextRole.HELPER).apply {
        setPadding(content.ui.dp(14), content.ui.dp(10), content.ui.dp(14), content.ui.dp(10))
        visibility = View.GONE
        background = content.ui.background(colors.surfaceContainer)
    }
    private val cooldown = content.ui.textView("", ControlPanelStyle.TextRole.VALUE).apply {
        visibility = View.GONE
        fontFeatureSettings = "tnum"
    }
    private val hint = content.ui.textView("", ControlPanelStyle.TextRole.HELPER).apply { visibility = View.GONE }
    private val temporaryAccessTitle = content.ui.textView(
        if (english) "Temporary access" else "临时放行", ControlPanelStyle.TextRole.LABEL,
    ).apply { visibility = View.GONE }
    // Extension ranks first: in a small window the reachable primary action must be "delay",
    // not the destructive "close". Rank is re-applied in update().
    internal val extendButton = content.addAction(
        if (english) "Extend use" else "延时使用",
        primary = true,
        onClick = onExtend,
    ).apply { visibility = View.GONE }
    private val extendDetail = content.ui.textView("", ControlPanelStyle.TextRole.HELPER).apply {
        visibility = View.GONE
        setPadding(content.ui.dp(14), content.ui.dp(6), content.ui.dp(14), 0)
    }
    internal val pinButton = content.addAction(if (english) "Unlock with PIN" else "PIN 临时放行", onClick = onPin)
        .apply { visibility = View.GONE }
    internal val exitButton = content.addAction(if (english) "Close this app window" else "关闭此应用窗口",
        primary = true, onClick = onExit)

    init {
        content.keepRestrictionUsageSpace()
        content.setCompactExtensionOutcome(content.ui.textView(
            content.ui.text("延时机会已过期", "Extension offer expired"),
            ControlPanelStyle.TextRole.HELPER,
        ).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(content.ui.dp(8), content.ui.dp(8), content.ui.dp(8), content.ui.dp(8))
        })
        isClickable = true
        isFocusableInTouchMode = true
        setBackgroundColor(colors.background)
        setOnKeyListener { _, key, _ -> key == KeyEvent.KEYCODE_BACK }
        content.statusView.text = if (english) "TIME STOP · RESTRICTED" else "时停 · 使用受限"
        content.setAppIdentity(context.packageName.takeUnless { it == "com.liuml.apptimelimiter" })
        content.addBeforeUsage(cooldown, content.ui.matchWrap(bottomMargin = 6))
        content.body.addView(restrictionDetails, content.ui.matchWrap())
        content.body.addView(quote, content.ui.matchWrap(topMargin = 10))
        content.body.addView(hint, content.ui.matchWrap(topMargin = 12, bottomMargin = 12))
        // Keep the reason directly under its own button, above PIN and exit.
        content.actions.addView(temporaryAccessTitle, 0, content.ui.matchWrap())
        content.actions.addView(extendDetail, 2, content.ui.matchWrap())
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * [extensionAllowed] only means the host offers the action. When it is still offered but
     * cannot succeed, pass [extensionEnabled] = false plus a reason in [extensionDetail] so the
     * button stays visible instead of silently disappearing.
     */
    fun update(
        title: String,
        message: String,
        pinAllowed: Boolean,
        extensionAllowed: Boolean,
        busy: Boolean,
        extensionLabel: String? = null,
        extensionDetail: String? = null,
        extensionEnabled: Boolean = extensionAllowed,
    ) {
        setRestrictionHeading(title)
        if (content.descriptionView.text.toString() != message) content.descriptionView.text = message
        pinButton.visibility = if (pinAllowed) View.VISIBLE else View.GONE
        updateExtension(extensionAllowed, extensionEnabled && !busy, extensionLabel, extensionDetail)
        content.ui.setActionEnabled(exitButton, !busy)
        content.ui.setActionEnabled(pinButton, !busy)
    }

    internal fun updateExtension(extensionAllowed: Boolean, extensionEnabled: Boolean,
        extensionLabel: String?, extensionDetail: String?) {
        if (extensionChoice != null) return
        extendButton.visibility = if (extensionAllowed) View.VISIBLE else View.GONE
        if (!extensionLabel.isNullOrBlank() && extendButton.text.toString() != extensionLabel) {
            extendButton.text = extensionLabel
        }
        val detail = extensionDetail.takeIf { extensionAllowed && !it.isNullOrBlank() }
        if (this.extendDetail.text.toString() != detail.orEmpty()) this.extendDetail.text = detail.orEmpty()
        this.extendDetail.visibility = if (detail != null) View.VISIBLE else View.GONE
        val extendUsable = extensionAllowed && extensionEnabled
        content.ui.setActionPrimary(extendButton, extendUsable)
        content.ui.setActionPrimary(exitButton, !extendUsable)
        content.ui.setActionEnabled(extendButton, extendUsable)
        updateTemporaryAccessSection()
    }

    internal fun configureExtensionChoice(
        onOpen: () -> Unit,
        onSelect: (Int) -> Unit,
        onConfirm: () -> Unit,
        onCancel: () -> Unit,
    ) {
        val controls = ExtensionChoiceControls(context, content.ui, onOpen, onSelect, onConfirm, onCancel)
        extensionChoice = controls
        content.setCompactExtensionControls(controls.entry, controls.selection)
        content.showCompactExtensionControls(entry = false, selection = false)
        extendButton.visibility = View.GONE
        extendDetail.visibility = View.GONE
        content.ui.setActionPrimary(exitButton, true)
        updateTemporaryAccessSection()
    }

    internal fun renderExtensionChoice(state: ExtensionChoiceControls.State) {
        val selection = state is ExtensionChoiceControls.State.Choosing ||
            state is ExtensionChoiceControls.State.Submitting
        if (selectionOwnsHeading != selection) {
            selectionOwnsHeading = selection
            renderRestrictionHeading()
        }
        val controls = extensionChoice ?: return
        controls.render(state)
        content.showCompactExtensionControls(
            entry = state is ExtensionChoiceControls.State.Entry && controls.entry.visibility == View.VISIBLE,
            selection = controls.selection.visibility == View.VISIBLE,
        )
    }

    /** Fixed to the host's current restriction round. This acknowledgement grants nothing. */
    internal fun setExtensionOfferExpired(expired: Boolean) {
        content.showCompactExtensionOutcome(expired)
        val entry = extensionChoice?.entry ?: return
        if (!expired || !exitButton.isEnabled) return
        if (entry.hasFocus()) exitButton.requestFocus()
        if (entry.createAccessibilityNodeInfo().isAccessibilityFocused) {
            exitButton.performAccessibilityAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_ACCESSIBILITY_FOCUS.id, null)
        }
    }

    internal fun setRestrictionHeading(title: CharSequence) {
        restrictionHeading = title
        renderRestrictionHeading()
    }

    private fun renderRestrictionHeading() {
        val title = if (selectionOwnsHeading) content.ui.text("选择延时时长", "Choose how long to extend")
            else restrictionHeading
        if (content.titleView.text.toString() != title.toString()) content.titleView.text = title
    }

    // A touchable accessibility overlay with FLAG_NOT_FOCUSABLE still accepts pointer input.
    internal val extensionEntryButton: android.widget.Button? get() = extensionChoice?.entry

    internal fun isExtensionEntryLaidOut(requireWindowFocus: Boolean): Boolean =
        embeddedSafeAreaReady && extensionChoice?.isEntryLaidOut(requireWindowFocus) == true

    internal fun isExtensionEntryReady(requireWindowFocus: Boolean = true): Boolean =
        embeddedSafeAreaReady && extensionChoice?.isEntryReady(requireWindowFocus) == true

    internal fun isExtensionSelectionOperable(requireWindowFocus: Boolean = true): Boolean =
        embeddedSafeAreaReady && extensionChoice?.isSelectionOperable(requireWindowFocus) == true

    internal fun updateTemporaryAccessSection() {
        temporaryAccessTitle.visibility = if (RestrictionPagePresentationPolicy.showTemporaryAccess(
                allowPin = pinButton.visibility == View.VISIBLE, allowExtension = extendButton.visibility == View.VISIBLE,
            )) View.VISIBLE else View.GONE
    }

    internal fun setCooldownCountdown(countdown: String?) {
        cooldown.visibility = if (countdown == null) View.GONE else View.VISIBLE
        if (cooldown.text.toString() != countdown.orEmpty()) cooldown.text = countdown.orEmpty()
    }

    fun setRestrictionDetails(details: String?) {
        val resolved = details?.takeIf(String::isNotBlank)
        if (restrictionDetailsText == resolved) return
        restrictionDetailsText = resolved
        if (restrictionDetailsText == null) restrictionDetailsExpanded = false
        renderRestrictionDetails()
    }

    private fun renderRestrictionDetails() {
        val details = restrictionDetailsText
        restrictionDetails.visibility = if (details == null) View.GONE else View.VISIBLE
        val toggle = if (english) {
            if (restrictionDetailsExpanded) "Hide restriction details" else "Show restriction details"
        } else if (restrictionDetailsExpanded) "收起限制详情" else "展开限制详情"
        val text = if (restrictionDetailsExpanded && details != null) "$toggle\n$details" else toggle
        if (restrictionDetails.text.toString() != text) restrictionDetails.text = text
    }

    fun setAuxiliaryCopy(quoteText: String?, hintText: String?) {
        quote.text = quoteText?.let { "“$it”" }.orEmpty()
        quote.visibility = if (quoteText.isNullOrBlank()) View.GONE else View.VISIBLE
        hint.text = hintText.orEmpty()
        hint.visibility = if (hintText.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    /** Shared focus copy and actions for embedded and independent hosts. */
    fun updateFocus(remainingMillis: Long, busy: Boolean = false) = update(
        FocusPanelCopy.title(english), FocusPanelCopy.message(remainingMillis, english),
        pinAllowed = false, extensionAllowed = false, busy = busy,
    )

    /** Accessibility overlays should supply the target identity instead of their service package. */
    fun setAppIdentity(packageName: String?, displayName: String? = null) = content.setAppIdentity(packageName, displayName)
    fun setUsageLines(lines: List<String>?) = content.setUsageLines(lines)
    fun setRestrictionUsageText(text: CharSequence?) {
        content.setUsageText(text)
        content.setUsageTextVisible(text != null)
    }
    fun showStatus(message: String) = content.setFeedback(message)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (event.keyCode == KeyEvent.KEYCODE_BACK) true else super.dispatchKeyEvent(event)
    fun detach() = ControlPanelMount.detach(this)
    fun isActuallyVisible(): Boolean = ControlPanelMount.isActuallyVisible(this)

    companion object {
        fun attach(activity: android.app.Activity, panel: WindowRestrictionPanel): Boolean =
            ControlPanelMount.attach(activity, panel)
    }
}

/** Pure formatting; neither host can accidentally select a different focus title or duration. */
object FocusPanelCopy {
    fun title(english: Boolean): String = if (english) "Focus active" else "专注中"

    fun message(remainingMillis: Long, english: Boolean): String {
        val remaining = remainingMillis.coerceAtLeast(0L)
        val seconds = remaining / 1_000L + if (remaining % 1_000L > 0L) 1L else 0L
        val duration = if (english) "${seconds / 60L} min ${seconds % 60L} sec"
            else "${seconds / 60L} 分 ${seconds % 60L} 秒"
        return if (english) "$duration left. Normal rules still apply during breaks."
            else "本阶段剩余 $duration。休息开始后仍需遵守普通规则。"
    }
}
