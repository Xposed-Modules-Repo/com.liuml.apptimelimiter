package com.liuml.apptimelimiter

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Rect
import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.os.Bundle
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.ui.ExtensionChoiceControls
import com.liuml.apptimelimiter.ui.SessionPlanPanel
import com.liuml.apptimelimiter.ui.PreOpenPanelFactory
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ui.SessionPlanPanelCopy
import com.liuml.apptimelimiter.ui.TargetUiPalette
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Isolated View contracts only: no targetContext, Activity, Provider, rules, settings or data writes.
 * These unattached Views are measured on the main thread; no heartbeat/attach timer is started.
 * Window-level input injection, platform insets, lifecycle reattachment and screenshots need device acceptance.
 */
@RunWith(AndroidJUnit4::class)
class ControlPanelInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Actions {
        val starts = mutableListOf<Long>()
        var skips = 0
        var exits = 0
        var closes = 0
        var pins = 0
        var extensions = 0
    }

    /** Fail immediately if a future panel change attempts to open persistent application state. */
    private class ViewOnlyContext(base: Context) : ContextThemeWrapper(base, android.R.style.Theme_Material_Light_NoActionBar) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = error("View test cannot open preferences")
        override fun openFileOutput(name: String, mode: Int): FileOutputStream = error("View test cannot write files")
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            error("View test cannot open databases")
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
            errorHandler: DatabaseErrorHandler?): SQLiteDatabase = error("View test cannot open databases")
    }

    private fun <T> main(block: () -> T): T {
        val task = FutureTask<T> {
            check(Looper.myLooper() == Looper.getMainLooper())
            block()
        }
        instrumentation.runOnMainSync(task)
        // FutureTask retains AssertionErrors instead of throwing them out of the main Looper.
        return try { task.get() } catch (failure: java.util.concurrent.ExecutionException) {
            throw checkNotNull(failure.cause)
        }
    }

    private fun context(
        widthDp: Int = 360,
        heightDp: Int = 640,
        fontScale: Float = 1f,
        densityDpi: Int? = null,
    ): Context {
        check(Looper.myLooper() == Looper.getMainLooper())
        val testContext = instrumentation.context
        val configuration = Configuration(testContext.resources.configuration).apply {
            this.fontScale = fontScale
            if (densityDpi != null) this.densityDpi = densityDpi
            screenWidthDp = widthDp
            screenHeightDp = heightDp
            smallestScreenWidthDp = minOf(widthDp, heightDp)
            orientation = if (widthDp > heightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            setLocale(Locale.US)
        }
        return ViewOnlyContext(testContext.createConfigurationContext(configuration))
    }

    private fun plan(
        context: Context = context(),
        actions: Actions = Actions(),
        maximum: Long? = 10 * 60_000L,
        waitSeconds: Long = 0L,
        deadline: Long? = null,
        planning: Boolean = true,
        allowSkip: Boolean = true,
        fullPage: Boolean = false,
        english: Boolean = true,
        usage: List<String> = emptyList(),
        canChooseExtension: Boolean? = null,
        limitSliderToAllowance: Boolean = false,
    ) = SessionPlanPanel(
        context = context, colors = TargetUiPalette.resolve(context), english = english,
        copy = SessionPlanPanelCopy(
            eyebrow = "TEST · SESSION", title = "Choose a foreground session",
            description = "Review usage and choose how long to continue. ".repeat(8),
            skipLabel = if (english) "Continue without plan" else "不设计划继续打开",
            targetPackageName = null, usageLines = usage,
        ),
        quote = "Pause before continuing. ".repeat(4), includeDebugChoice = false,
        maxAllowedMillis = maximum, onStart = { actions.starts.add(it) },
        onSkip = { actions.skips++ }, onExit = { actions.exits++ }, onClose = { actions.closes++ },
        waitSeconds = waitSeconds, allowSkip = allowSkip, planningEnabled = planning,
        fullPage = fullPage, waitDeadlineElapsed = deadline, extensionChoiceEnabled = canChooseExtension,
        limitSliderToAllowance = limitSliderToAllowance,
    )

    private class Restriction(val panel: WindowRestrictionPanel, val actions: Actions) {
        fun update(busy: Boolean = false, pin: Boolean = true, extend: Boolean = true,
                   extendEnabled: Boolean = extend, detail: String? = null) {
            panel.update("Usage restricted", "The current session needs a decision. ".repeat(12), pin, extend, busy,
                extensionLabel = "Extend 15 min", extensionDetail = detail, extensionEnabled = extendEnabled)
        }
    }

    private fun restriction(context: Context = context(), english: Boolean = true): Restriction {
        val actions = Actions()
        lateinit var fixture: Restriction
        val panel = WindowRestrictionPanel(context, TargetUiPalette.resolve(context), english,
            // The owner publishes busy synchronously, as required by this presentation API.
            onExit = { actions.exits++; fixture.update(busy = true) },
            onPin = { actions.pins++; fixture.update(busy = true) },
            onExtend = { actions.extensions++; fixture.update(busy = true) },
        )
        fixture = Restriction(panel, actions)
        panel.setAppIdentity(null, "Isolated test application")
        fixture.update()
        return fixture
    }

    private fun descendants(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (index in 0 until root.childCount) yieldAll(descendants(root.getChildAt(index)))
    }

    private fun button(root: View, text: String): Button = descendants(root).filterIsInstance<Button>()
        .single { it.text.toString() == text && it.visibility == View.VISIBLE }

    private fun text(root: View, value: String): Boolean = descendants(root).filterIsInstance<TextView>()
        .any { it.visibility == View.VISIBLE && it.text.toString() == value }

    @Test fun pendingSnapshotHidesOldPositiveCapAndKeepsSkipSubjectToTheExistingWait() = main {
        val ctx = context()
        val actions = mutableListOf<Pair<String, Long>>()
        var retries = 0
        val ticket = planTicket(55 * 60_000L).apply {
            putLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS, 30L)
            putBoolean(RuleContract.KEY_GROUP_USAGE_PENDING, true)
        }
        val panel = PreOpenPanelFactory.create(ctx, ticket, TargetUiPalette.resolve(ctx), false,
            { action, millis -> actions += action to millis }, {}, { retries++ })
        assertTrue(text(panel, "分组今日用量待确认，请重试或退出应用。"))
        assertFalse(descendants(panel).any { it is SeekBar })
        assertFalse(descendants(panel).filterIsInstance<TextView>().any {
            it.text.toString().contains("55") || it.text.toString() in setOf("开始计划", "使用剩余时间")
        })
        assertFalse(button(panel, "不计划，继续").isEnabled)
        assertTrue(button(panel, "退出应用").isEnabled)
        button(panel, "重试核对用量").performClick()
        assertEquals(1, retries)
        assertTrue(actions.isEmpty())

        val expiredWait = Bundle(ticket).apply {
            putLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED, SystemClock.elapsedRealtime() - 30_001L)
        }
        val ready = PreOpenPanelFactory.create(ctx, expiredWait, TargetUiPalette.resolve(ctx), false,
            { action, millis -> actions += action to millis }, {}, {})
        assertTrue(button(ready, "不计划，继续").isEnabled)
        button(ready, "不计划，继续").performClick()
        assertEquals(listOf("SKIP" to 0L), actions)
    }

    @Test fun liveLossAndReadRecoveryKeepTheDraftAndVerifiedZeroStaysDistinct() = main {
        val ctx = context()
        val actions = mutableListOf<Pair<String, Long>>()
        fun view(ticket: Bundle) = PreOpenPanelFactory.create(ctx, ticket, TargetUiPalette.resolve(ctx), false,
            { action, millis -> actions += action to millis }, {}, {})
        val verifiedTicket = planTicket(55 * 60_000L)
        val verified = view(verifiedTicket)
        verified.restoreDraft(7 * 60_000L)
        assertTrue(text(verified, "当前最多可计划 55 分钟 · 仅计算前台使用时间"))
        val pending = view(PreOpenPanelFactory.awaitingUsage(verifiedTicket))
        pending.restoreDraft(verified.draftMillis())
        assertFalse(text(pending, "当前最多可计划 55 分钟 · 仅计算前台使用时间"))

        val recoveredTicket = Bundle(verifiedTicket).apply {
            putLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, 24 * 60_000L)
        }
        assertTrue(PreOpenPanelFactory.isSameOpening(verifiedTicket, recoveredTicket))
        assertFalse(PreOpenPanelFactory.isSameOpening(verifiedTicket, Bundle(recoveredTicket).apply {
            putLong(RuleContract.KEY_GATE_OWNER_GENERATION, 9L)
        }))
        val recovered = view(recoveredTicket)
        recovered.restoreDraft(pending.draftMillis())
        assertEquals(7 * 60_000L, recovered.draftMillis())
        assertTrue(text(recovered, "当前最多可计划 24 分钟 · 仅计算前台使用时间"))
        button(recovered, "开始计划").performClick()
        assertEquals(listOf("CONFIRM" to 7 * 60_000L), actions)

        val exhausted = view(planTicket(0L))
        assertTrue(text(exhausted, "当前没有可计划的剩余时间"))
        assertFalse(button(exhausted, "开始计划").isEnabled)
        assertFalse(descendants(exhausted).filterIsInstance<Button>().any { it.text == "重试核对用量" })
    }

    private fun planTicket(cap: Long) = Bundle().apply {
        putString("package", "dev.timestop.scheduleqa")
        putString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID, "view-test-session")
        putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, "view-test-ticket")
        putLong(RuleContract.KEY_GATE_OWNER_GENERATION, 2L)
        putLong(RuleContract.KEY_PRE_OPEN_GATE_CREATED_ELAPSED, SystemClock.elapsedRealtime())
        putLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, cap)
        putBoolean(RuleContract.KEY_PRE_OPEN_GATE_PLANNING_ENABLED, true)
        putBoolean(RuleContract.KEY_PRE_OPEN_GATE_ALLOW_SKIP, true)
    }

    private fun measure(root: View, widthDp: Int, heightDp: Int) {
        val width = dp(root, widthDp)
        val height = dp(root, heightDp)
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        assertEquals(width, root.measuredWidth)
        assertEquals(height, root.measuredHeight)
    }

    private fun dp(view: View, value: Int): Int = (value * view.resources.displayMetrics.density + .5f).toInt()

    private fun boundsIn(root: View, descendant: View): Rect {
        var left = 0
        var top = 0
        var node = descendant
        while (node !== root) {
            val parent = node.parent as? View ?: error("View is outside the measured root")
            left += node.left - parent.scrollX
            top += node.top - parent.scrollY
            node = parent
        }
        return Rect(left, top, left + descendant.width, top + descendant.height)
    }

    /** Scroll the actual action ancestor, then verify a usable target and its unclipped label. */
    private fun assertReachable(root: View, target: Button) {
        assertTrue(target.isEnabled)
        assertEquals(View.VISIBLE, target.visibility)
        val scroller = generateSequence(target.parent) { it.parent }.filterIsInstance<ScrollView>().first()
        assertTrue("Action viewport must have height", scroller.height >= dp(root, 48))
        scroller.scrollTo(0, 0)
        val contentBounds = boundsIn(scroller, target)
        scroller.scrollTo(0, (contentBounds.bottom - scroller.height + scroller.paddingBottom).coerceAtLeast(0))
        val bounds = boundsIn(root, target)
        val visible = Rect(bounds)
        var ancestor = target.parent as View
        while (true) {
            val clip = boundsIn(root, ancestor)
            clip.left += ancestor.paddingLeft
            clip.top += ancestor.paddingTop
            clip.right -= ancestor.paddingRight
            clip.bottom -= ancestor.paddingBottom
            assertTrue("Button clipped outside ${ancestor.javaClass.simpleName}", visible.intersect(clip))
            if (ancestor === root) break
            ancestor = ancestor.parent as View
        }
        assertTrue("Button needs a 48dp visible touch target", visible.width() >= dp(root, 48) && visible.height() >= dp(root, 48))
        assertTrue("Button center must be reachable after scrolling", visible.contains(bounds.centerX(), bounds.centerY()))
        val layout = target.layout
        assertNotNull("Button text must be laid out", layout)
        assertTrue("Text must fit inside the button", layout.height <= target.height - target.compoundPaddingTop - target.compoundPaddingBottom)
        for (line in 0 until layout.lineCount) assertEquals("Button label must not be ellipsized", 0, layout.getEllipsisCount(line))
    }

    @Test fun zeroSecondsDisablesEveryPlanSubmission() = main {
        val actions = Actions()
        val panel = plan(actions = actions, maximum = 0L, allowSkip = false)
        val start = button(panel, "Start plan")
        assertFalse(start.isEnabled)
        start.performClick()
        descendants(panel.body).filterIsInstance<Button>().forEach { assertFalse(it.isEnabled); it.performClick() }
        assertTrue(actions.starts.isEmpty())
        assertTrue(text(panel, "No remaining allowance is available"))
        assertTrue(button(panel, "Exit app").isEnabled)
    }

    @Test fun oneSecondSubmitsExactRemainingMillis() = main { assertRemainder(1_000L, "1 sec") }

    @Test fun fiftyNineSecondsSubmitsExactRemainingMillis() = main { assertRemainder(59_000L, "59 sec") }

    private fun assertRemainder(millis: Long, label: String) {
        val actions = Actions()
        val panel = plan(actions = actions, maximum = millis)
        assertEquals(millis, panel.draftMillis())
        assertTrue(text(panel, label))
        assertFalse(descendants(panel).any { it is SeekBar })
        val submit = button(panel.actions, "Use remaining time")
        assertTrue(submit.isEnabled)
        submit.performClick()
        submit.performClick()
        assertEquals(listOf(millis), actions.starts)
    }

    @Test fun sixtySecondsOffersOneMinuteWithoutRoundingUp() = main {
        val actions = Actions()
        val panel = plan(actions = actions, maximum = 60_000L)
        assertEquals(60_000L, panel.draftMillis())
        assertTrue(text(panel, "1 min"))
        assertEquals(1, descendants(panel).filterIsInstance<SeekBar>().single().progress)
        assertTrue(descendants(panel).filterIsInstance<Button>().none {
            it.text.toString() in setOf("5 min", "10 min", "15 min", "30 min")
        })
        button(panel.actions, "Start plan").performClick()
        assertEquals(listOf(60_000L), actions.starts)
    }

    @Test fun positiveMillisecondRemaindersKeepExactSubmissionDespiteRoundedLabels() = main {
        assertRemainder(1L, "1 sec")
        assertRemainder(999L, "1 sec")
        assertRemainder(59_999L, "60 sec")
    }

    @Test fun busySessionBlocksAllActionsAndBackUntilOwnerClearsIt() = main {
        val actions = Actions()
        val panel = plan(actions = actions)
        panel.setActionState(true, "Submitting")
        descendants(panel).filterIsInstance<Button>().forEach { assertFalse(it.isEnabled); it.performClick() }
        assertFalse(descendants(panel).filterIsInstance<SeekBar>().single().isEnabled)
        assertTrue(panel.handleBack())
        assertEquals(listOf(0, 0, 0, 0), listOf(actions.starts.size, actions.skips, actions.exits, actions.closes))
        assertTrue(text(panel, "Submitting"))
        panel.setActionState(false, "Try again")
        assertTrue(button(panel.actions, "Start plan").isEnabled)
        assertTrue(descendants(panel).filterIsInstance<SeekBar>().single().isEnabled)
    }

    @Test fun backSubmitsOnlyOneSkipAcrossCompactAndFullPanels() = main {
        for (fullPage in listOf(false, true)) {
            val actions = Actions()
            val panel = plan(actions = actions, fullPage = fullPage)
            repeat(2) { assertTrue(panel.handleBack()) }
            assertEquals(1, actions.skips)
            assertEquals(0, actions.closes + actions.exits + actions.starts.size)
        }
    }

    @Test fun backIsConsumedWhileWaitingOrWhenPlanningIsRequired() = main {
        val waiting = Actions()
        val waitPanel = plan(actions = waiting, waitSeconds = 60L)
        assertTrue(waitPanel.handleBack())
        assertTrue(text(waitPanel, "Keep waiting, or choose to exit the app."))
        assertEquals(0, waiting.skips + waiting.closes + waiting.exits)
        val required = Actions()
        val requiredPanel = plan(actions = required, allowSkip = false)
        assertTrue(requiredPanel.handleBack())
        assertTrue(text(requiredPanel, "Choose a required plan, or exit the app."))
        assertEquals(0, required.skips + required.closes + required.exits)
    }

    @Test fun disabledExtensionShowsReasonWithoutEnablingTheOption() = main {
        val panel = plan(canChooseExtension = false, fullPage = true)
        assertTrue(text(panel, "Extensions are off"))
        val checkbox = descendants(panel).filterIsInstance<android.widget.CheckBox>().single()
        assertFalse(checkbox.isEnabled)
        assertFalse(checkbox.isChecked)
        assertEquals(false, panel.extensionChoiceDraft())
    }

    @Test fun repeatedStartAndCompetingActionsInvokeOnlyOneCallbackPerAttempt() = main {
        val actions = Actions()
        val panel = plan(actions = actions)
        val start = button(panel.actions, "Start plan")
        repeat(3) { start.performClick() }
        button(panel.actions, "Continue without plan").performClick()
        button(panel, "Exit app").performClick()
        panel.handleBack()
        assertEquals(listOf(300_000L), actions.starts)
        assertEquals(listOf(0, 0, 0), listOf(actions.skips, actions.exits, actions.closes))
        panel.setActionState(false, "Retry after failure")
        start.performClick()
        assertEquals(listOf(300_000L, 300_000L), actions.starts)
    }

    @Test fun skipExitAndCloseEachLatchBusyAfterFirstClick() = main {
        listOf("Continue without plan", "Exit app", "×").forEach { label ->
            val actions = Actions()
            val panel = plan(actions = actions)
            repeat(3) { button(panel, label).performClick() }
            assertEquals(1, actions.skips + actions.exits + actions.closes)
            assertTrue(actions.starts.isEmpty())
        }
    }

    @Test fun restrictionBusyStateBlocksAllCallbacksAndBack() = main {
        val fixture = restriction()
        fixture.update(busy = true)
        descendants(fixture.panel).filterIsInstance<Button>().forEach { assertFalse(it.isEnabled); it.performClick() }
        assertTrue(fixture.panel.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
        assertTrue(fixture.panel.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)))
        assertEquals(listOf(0, 0, 0), listOf(fixture.actions.pins, fixture.actions.extensions, fixture.actions.exits))
    }

    @Test fun restrictionOwnerBusyUpdateRejectsDuplicateClicksAndAllowsRetry() = main {
        listOf("Unlock with PIN", "Extend 15 min", "Close this app window").forEach { label ->
            val fixture = restriction()
            val target = button(fixture.panel, label)
            repeat(3) { target.performClick() }
            assertEquals(1, fixture.actions.pins + fixture.actions.extensions + fixture.actions.exits)
            fixture.update()
            assertTrue(target.isEnabled)
            target.performClick()
            assertEquals(2, fixture.actions.pins + fixture.actions.extensions + fixture.actions.exits)
        }
    }

    @Test fun restrictionEligibilityHidesUnavailableActionsAndRestoresThem() = main {
        val fixture = restriction()
        val pin = button(fixture.panel, "Unlock with PIN")
        val extend = button(fixture.panel, "Extend 15 min")
        fixture.update(pin = false, extend = false)
        assertEquals(View.GONE, pin.visibility)
        assertEquals(View.GONE, extend.visibility)
        assertTrue(button(fixture.panel, "Close this app window").isEnabled)
        fixture.update()
        assertEquals(View.VISIBLE, pin.visibility)
        assertEquals(View.VISIBLE, extend.visibility)
    }

    @Test fun exhaustedExtensionStaysVisibleWithReasonAndYieldsPrimaryRank() = main {
        val fixture = restriction()
        fixture.update(extendEnabled = false, detail = "Today's extensions are used up")
        val extend = button(fixture.panel, "Extend 15 min")
        assertEquals(View.VISIBLE, extend.visibility)
        assertFalse(extend.isEnabled)
        assertTrue(text(fixture.panel, "Today's extensions are used up"))
        extend.performClick()
        assertEquals(0, fixture.actions.extensions)
        fixture.update(detail = "3 left today · 2 this session")
        assertTrue(extend.isEnabled)
        assertTrue(text(fixture.panel, "3 left today · 2 this session"))
        extend.performClick()
        assertEquals(1, fixture.actions.extensions)
    }

    @Test fun unknownSessionUsageIsExplicitInBothLanguages() = main {
        listOf(true, false).forEach { english ->
            val panel = plan(english = english, usage = listOf("", "  "))
            assertTrue(text(panel, if (english) "Usage: temporarily unavailable" else "用量：暂不可用"))
            panel.setUsageLines(listOf("Today: 17 min", "Remaining: 59 sec"))
            assertTrue(text(panel, "Today: 17 min\nRemaining: 59 sec"))
            panel.setUsageLines(null)
            assertTrue(text(panel, if (english) "Usage: temporarily unavailable" else "用量：暂不可用"))
        }
    }

    @Test fun unknownRestrictionUsageNeverReusesPreviouslyKnownMeasurement() = main {
        listOf(true, false).forEach { english ->
            val fixture = restriction(english = english)
            fixture.panel.setUsageLines(listOf("Used: 17 min"))
            assertTrue(text(fixture.panel, "Used: 17 min"))
            listOf(null, emptyList(), listOf("", " ")).forEach { unknown ->
                fixture.panel.setUsageLines(unknown)
                assertTrue(text(fixture.panel, if (english) "Usage: temporarily unavailable" else "用量：暂不可用"))
                assertFalse(text(fixture.panel, "Used: 17 min"))
            }
        }
    }

    @Test fun zeroWaitAllowsContinueWithoutCreatingPlanDraft() = main {
        val actions = Actions()
        val panel = plan(actions = actions, planning = false, waitSeconds = 0L)
        assertEquals(null, panel.draftMillis())
        val skip = button(panel, "Continue without plan")
        assertTrue(skip.isEnabled)
        repeat(2) { skip.performClick() }
        assertEquals(1, actions.skips)
    }

    @Test fun positiveWaitBlocksPlanAndSkipButKeepsExitAvailable() = main {
        listOf(1L, 59L, 60L).forEach { seconds ->
            val actions = Actions()
            val panel = plan(actions = actions, waitSeconds = seconds)
            assertFalse(button(panel.actions, "Start plan").isEnabled)
            assertFalse(button(panel, "Continue without plan").isEnabled)
            descendants(panel.body).filterIsInstance<Button>().forEach { assertFalse(it.isEnabled) }
            button(panel.actions, "Start plan").performClick()
            button(panel, "Continue without plan").performClick()
            assertTrue(actions.starts.isEmpty())
            assertEquals(0, actions.skips)
            button(panel, "Exit app").performClick()
            assertEquals(1, actions.exits)
        }
    }

    @Test fun expiredSharedDeadlineDoesNotRestartConfiguredSixtySecondWait() = main {
        val panel = plan(waitSeconds = 60L, deadline = (SystemClock.elapsedRealtime() - 1L).coerceAtLeast(0L))
        assertTrue(button(panel.actions, "Start plan").isEnabled)
        assertTrue(button(panel, "Continue without plan").isEnabled)
        assertTrue(text(panel, "Ready; choose a plan"))
    }

    @Test fun deadlineSurvivesFeedbackRemeasureDraftRestoreAndPanelReconstruction() {
        val actions = Actions()
        val (panel, deadline) = main {
            val until = SystemClock.elapsedRealtime() + 1_500L
            val view = plan(actions = actions, waitSeconds = 60L, deadline = until)
            view.restoreDraft(120_000L)
            view.setActionState(true, "Pending")
            measure(view, 360, 640)
            view.setActionState(false, "Retry")
            measure(view, 640, 240)
            view to until
        }
        // Never block the main Looper. We wait only for the supplied short absolute deadline.
        SystemClock.sleep((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 30L)
        main {
            panel.restoreDraft(120_000L)
            panel.setActionState(false)
            measure(panel, 240, 260)
            assertTrue(button(panel.actions, "Start plan").isEnabled)
            val restored = plan(actions = actions, waitSeconds = 60L, deadline = deadline)
            restored.restoreDraft(panel.draftMillis())
            assertTrue(button(restored.actions, "Start plan").isEnabled)
            button(restored.actions, "Start plan").performClick()
            assertEquals(listOf(120_000L), actions.starts)
        }
    }

    @Test fun restoreDraftPreservesShorterSubMinuteValueThroughReconstruction() = main {
        val actions = Actions()
        val original = plan(maximum = 59_999L)
        original.restoreDraft(12_345L)
        val restored = plan(actions = actions, maximum = 59_999L)
        restored.restoreDraft(original.draftMillis())
        measure(restored, 360, 640)
        assertEquals(12_345L, restored.draftMillis())
        assertTrue(text(restored, "13 sec"))
        button(restored.actions, "Start plan").performClick()
        assertEquals(listOf(12_345L), actions.starts)
    }

    @Test fun restoreDraftRejectsInvalidValuesAndClampsToReducedAllowance() = main {
        listOf<Long?>(null, 0L, -1L, 120_000L, Long.MAX_VALUE).forEach { draft ->
            val actions = Actions()
            val panel = plan(actions = actions, maximum = 45_001L)
            panel.restoreDraft(draft)
            assertEquals(45_001L, panel.draftMillis())
            button(panel.actions, "Use remaining time").performClick()
            assertEquals(listOf(45_001L), actions.starts)
        }
        val empty = plan(maximum = 0L)
        empty.restoreDraft(1_000L)
        assertFalse(button(empty.actions, "Start plan").isEnabled)
    }

    @Test fun restoreDraftKeepsWholeMinuteSliderAndSubmissionInSync() = main {
        val actions = Actions()
        val panel = plan(actions = actions)
        panel.restoreDraft(7L * 60_000L)
        assertEquals(7, descendants(panel).filterIsInstance<SeekBar>().single().progress)
        assertTrue(text(panel, "7 min"))
        button(panel.actions, "Start plan").performClick()
        assertEquals(listOf(420_000L), actions.starts)
    }

    @Test fun planSeekBarAcceptsOffsetTouchesAndSubmitsTheSelectedEndpoint() = main {
        val actions = Actions()
        val panel = plan(
            context = context(densityDpi = 420), maximum = 10 * 60_000L, actions = actions,
            limitSliderToAllowance = true,
        )
        val slider = descendants(panel).filterIsInstance<SeekBar>().single()
        assertOffsetTouchEndpoints(panel, slider, 10)
        assertEquals(600_000L, panel.draftMillis())
        assertTrue(text(panel, "10 min"))
        button(panel.actions, "Start plan").performClick()
        assertEquals(listOf(600_000L), actions.starts)
    }

    @Test fun planSeekBarWithoutClippingKeepsFullRangeAndEnforcesTheAllowance() = main {
        val actions = Actions()
        val panel = plan(maximum = 10 * 60_000L, actions = actions, limitSliderToAllowance = false)
        val slider = descendants(panel).filterIsInstance<SeekBar>().single()
        measure(panel, 360, 640)
        assertEquals(1, slider.min)
        assertEquals(60, slider.max)
        val bounds = visibleSeekBarBounds(panel, slider)
        val centerY = bounds.exactCenterY()
        val left = bounds.left + slider.paddingLeft
        val trackWidth = bounds.width() - slider.paddingLeft - slider.paddingRight
        val elevenMinutes = 11
        val fraction = (elevenMinutes - slider.min).toFloat() / (slider.max - slider.min)
        tapSeekBar(panel, left + trackWidth * fraction, centerY, centerY)
        assertEquals(elevenMinutes, slider.progress)
        assertEquals(660_000L, panel.draftMillis())
        assertFalse(button(panel.actions, "Start plan").isEnabled)
        assertTrue(actions.starts.isEmpty())

        // A nearby tap can grab the thumb without moving it. Use one user key step instead.
        assertEquals(1, slider.keyProgressIncrement)
        // This detached fixture has no window to switch out of touch mode.
        slider.isFocusableInTouchMode = true
        assertTrue("Slider did not receive keyboard focus", slider.requestFocus())
        val decrement = if (slider.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            KeyEvent.KEYCODE_DPAD_RIGHT
        } else {
            KeyEvent.KEYCODE_DPAD_LEFT
        }
        val keyDown = KeyEvent(KeyEvent.ACTION_DOWN, decrement)
        assertTrue("Slider did not handle the decrement key", slider.dispatchKeyEvent(keyDown))
        slider.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, decrement))
        assertEquals(10, slider.progress)
        assertEquals(600_000L, panel.draftMillis())
        val start = button(panel.actions, "Start plan")
        assertTrue(start.isEnabled)
        start.performClick()
        assertEquals(listOf(600_000L), actions.starts)
    }

    @Test fun extensionSeekBarAcceptsOffsetTouchesAndKeepsTheWholeMinuteEndpoints() = main {
        val panel = restriction(context(densityDpi = 420)).panel
        val selected = mutableListOf<Int>()
        var confirmed = 0
        panel.configureExtensionChoice({}, { selected += it }, { confirmed++ }, {})
        panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(10, 5))
        val slider = descendants(panel).filterIsInstance<SeekBar>().single()
        assertOffsetTouchEndpoints(panel, slider, 10)
        assertEquals(listOf(1, 10), selected)
        button(panel, "Extend by 10 min").performClick()
        assertEquals(1, confirmed)
    }

    private fun assertOffsetTouchEndpoints(panel: ViewGroup, slider: SeekBar, maximum: Int) {
        measure(panel, 360, 640)
        assertEquals(420, slider.resources.displayMetrics.densityDpi)
        assertEquals(dp(panel, 48), slider.height)
        val track = slider.progressDrawable as LayerDrawable
        assertEquals(dp(panel, 4), track.getLayerHeight(0))
        assertEquals(dp(panel, 4), track.getLayerHeight(1))
        assertEquals(dp(panel, 20), slider.thumb.intrinsicHeight)
        assertEquals(dp(panel, 20), slider.thumb.intrinsicWidth)
        assertEquals(1, slider.min)
        assertEquals(maximum, slider.max)
        val bounds = visibleSeekBarBounds(panel, slider)
        val centerY = bounds.exactCenterY()
        val yOffset = 17 * panel.resources.displayMetrics.density
        assertTrue("Use a starting value that distinguishes a successful hit", slider.progress in 2 until maximum)
        tapSeekBar(panel, (bounds.left + slider.paddingLeft).toFloat(), centerY - yOffset, centerY)
        assertEquals(1, slider.progress)
        tapSeekBar(panel, (bounds.right - slider.paddingRight).toFloat(), centerY + yOffset, centerY)
        assertEquals(maximum, slider.progress)
    }

    private fun visibleSeekBarBounds(panel: ViewGroup, slider: SeekBar): Rect {
        val scroll = generateSequence(slider.parent) { it.parent }.filterIsInstance<ScrollView>().first()
        val sliderInScroll = boundsIn(scroll, slider)
        scroll.scrollBy(0, sliderInScroll.centerY() - scroll.height / 2)
        return boundsIn(panel, slider)
    }

    private fun tapSeekBar(panel: ViewGroup, x: Float, y: Float, centerY: Float) {
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(time, time, action, x, y, 0)
            try {
                assertTrue("Touch at offset ${y - centerY} was not routed", panel.dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
    }

    @Test fun sessionActionsRemainReachableAtExtraLargeFont() = main { sessionLayout(360, 640, 3.2f) }
    @Test fun sessionActionsRemainReachableInLandscape() = main { sessionLayout(640, 240, 1.8f) }
    @Test fun sessionActionsRemainReachableInSmallWindow() = main { sessionLayout(240, 260, 1.3f) }
    @Test fun restrictionActionsRemainReachableAtExtraLargeFont() = main { restrictionLayout(360, 640, 3.2f) }
    @Test fun restrictionActionsRemainReachableInLandscape() = main { restrictionLayout(640, 240, 1.8f) }
    @Test fun restrictionActionsRemainReachableInSmallWindow() = main { restrictionLayout(240, 260, 1.3f) }

    private fun sessionLayout(width: Int, height: Int, scale: Float) {
        listOf(true, false).forEach { english ->
            listOf(true, false).forEach { fullPage ->
                val actions = Actions()
                val ctx = context(width, height, scale)
                assertEquals(scale, ctx.resources.configuration.fontScale, 0f)
                val panel = plan(context = ctx, actions = actions, english = english, fullPage = fullPage)
                measure(panel, width, height)
                descendants(panel.actions).filterIsInstance<Button>().toList().forEach { action ->
                    panel.setActionState(false)
                    assertReachable(panel, action)
                    action.performClick()
                }
                assertEquals(1, actions.starts.size)
                assertEquals(1, actions.skips)
                assertEquals(1, actions.exits)
            }
        }
    }

    private fun restrictionLayout(width: Int, height: Int, scale: Float) {
        listOf(true, false).forEach { english ->
            val ctx = context(width, height, scale)
            assertEquals(scale, ctx.resources.configuration.fontScale, 0f)
            val fixture = restriction(ctx, english)
            measure(fixture.panel, width, height)
            descendants(fixture.panel).filterIsInstance<Button>().toList().forEach { action ->
                fixture.update()
                assertReachable(fixture.panel, action)
                action.performClick()
            }
            assertEquals(1, fixture.actions.pins)
            assertEquals(1, fixture.actions.extensions)
            assertEquals(1, fixture.actions.exits)
        }
    }

    @Test fun sameWidthWindowShrinkRecalculatesActionViewportForBothPanels() = main {
        val ctx = context(360, 800, 2f)
        val planActions = Actions()
        val session = plan(context = ctx, actions = planActions, english = false)
        val restriction = restriction(ctx, english = false)
        listOf(session, restriction.panel).forEach { panel ->
            measure(panel, 360, 800)
            measure(panel, 360, 260)
            val exit = button(panel, if (panel === session) "退出应用" else "关闭此应用窗口")
            assertReachable(panel, exit)
            exit.performClick()
        }
        assertEquals(1, planActions.exits)
        assertEquals(1, restriction.actions.exits)
    }
}
