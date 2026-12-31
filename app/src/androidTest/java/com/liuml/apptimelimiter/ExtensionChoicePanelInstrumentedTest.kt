package com.liuml.apptimelimiter

import android.view.KeyEvent
import android.view.View
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.core.view.ViewCompat
import androidx.test.core.app.ActivityScenario
import com.liuml.apptimelimiter.xposed.EmbeddedControlTestActivity
import com.liuml.apptimelimiter.ui.ExtensionChoiceFlow
import com.liuml.apptimelimiter.ui.LocalExtensionChoice
import com.liuml.apptimelimiter.core.ExtensionOpportunity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.ui.ExtensionChoiceControls
import com.liuml.apptimelimiter.ui.TargetUiPalette
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExtensionChoicePanelInstrumentedTest {
    private fun assertHiddenEntry(entry: View) {
        assertEquals(View.INVISIBLE, entry.visibility)
        assertFalse(entry.isEnabled)
        assertFalse(entry.isClickable)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, entry.importantForAccessibility)
    }

    @Test fun usageRefreshKeepsSliderPositionSelectionAndDetailsStable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val panel = WindowRestrictionPanel(context, TargetUiPalette.resolve(context), false, {}, {}, {})
            panel.configureExtensionChoice({}, {}, {}, {})
            panel.setRestrictionDetails("冷却结束后重新检查额度")
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(10, 7))
            val selection = panel.extensionSelection()
            val slider = selection.descendants().filterIsInstance<SeekBar>().single()
            val width = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
            val height = View.MeasureSpec.makeMeasureSpec(1_280, View.MeasureSpec.EXACTLY)
            fun layout() {
                panel.measure(width, height)
                panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
            }

            panel.setUsageLines(listOf("规则：个人", "今日已用：74分25秒", "额度剩余：0分0秒"))
            layout()
            val sliderTop = selection.top + slider.top
            val details = panel.content.body.descendants().filterIsInstance<TextView>()
                .single { it.text.toString() == "展开限制详情" }
            val detailsTop = details.top

            panel.setUsageLines(listOf("规则：个人"))
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(10, 7))
            layout()
            assertSame(selection, panel.extensionSelection())
            assertSame(slider, selection.descendants().filterIsInstance<SeekBar>().single())
            assertEquals(7, slider.progress)
            assertEquals(sliderTop, selection.top + slider.top)
            assertEquals(detailsTop, details.top)
            assertFalse(panel.content.body.visibleTexts().any { it.contains("74分25秒") })

            panel.setRestrictionUsageText(null)
            layout()
            assertEquals(detailsTop, details.top)
        }
    }

    @Test fun translucentTargetPaletteCanRenderEverySliderValue() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val palette = TargetUiPalette.resolve(context).copy(
                primary = 0xfe5e4769.toInt(),
                danger = 0xfeae2020.toInt(),
            )
            val panel = WindowRestrictionPanel(context, palette, true, {}, {}, {})
            panel.configureExtensionChoice({}, {}, {}, {})
            for (minutes in 1..30) {
                panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(30, minutes))
                assertTrue("Extend by $minutes min" in panel.extensionSelection().visibleTexts())
            }
        }
    }

    @Test fun entryIsALabeledButtonAndCheckingUsesTheBodyInstead() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val panel = WindowRestrictionPanel(context, TargetUiPalette.resolve(context), false, {}, {}, {})
            var opened = 0
            panel.configureExtensionChoice({ opened++ }, {}, {}, {})

            panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry())
            val button = requireNotNull(panel.extensionEntryButton)
            assertEquals(View.VISIBLE, button.visibility)
            assertEquals("选择延时", button.text.toString())
            assertTrue(button.minimumHeight > 0)
            assertFalse(button.isClickable)
            button.performClick()
            assertEquals(0, opened)

            panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry(SystemClock.elapsedRealtime() + 5_000))
            button.performClick()
            assertEquals(1, opened)

            panel.renderExtensionChoice(ExtensionChoiceControls.State.Checking)
            assertHiddenEntry(button)
            assertTrue(panel.extensionSelection().visibleTexts().any { it == "正在检查延时资格…" })
        }
    }

    @Test fun checkingAndSelectionShareTheRestrictionBody() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val panel = WindowRestrictionPanel(context, TargetUiPalette.resolve(context), true, {}, {}, {})
            panel.configureExtensionChoice({}, {}, {}, {})

            panel.renderExtensionChoice(ExtensionChoiceControls.State.Checking)
            val selection = panel.extensionSelection()
            assertEquals(View.VISIBLE, selection.visibility)
            assertTrue(selection.visibleTexts().any { it.contains("Checking extension") })
            val slider = selection.descendants().filterIsInstance<SeekBar>().single()
            assertEquals(View.GONE, slider.visibility)

            panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(maxMinutes = 6))
            assertEquals(View.VISIBLE, slider.visibility)
            assertEquals(1, slider.progress)
            assertEquals(6, slider.max)
            assertTrue("Extend by 1 min" in selection.visibleTexts())
            assertFalse(selection.visibleTexts().any { it.contains("left to confirm") })

            panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
            assertEquals(View.GONE, selection.visibility)
        }
    }

    @Test fun nearDeadlineTapSurvivesHostReplacementAndAllowsOneLateConfirmation() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            val choice = LocalExtensionChoice(30) { true }
            val opened = CountDownLatch(1)
            var confirmations = 0
            lateinit var flow: ExtensionChoiceFlow
            lateinit var panel: WindowRestrictionPanel
            fun mount(activity: EmbeddedControlTestActivity) {
                panel = WindowRestrictionPanel(activity, TargetUiPalette.resolve(activity), true, {}, {}, {})
                activity.setContentView(panel)
                flow = ExtensionChoiceFlow(activity, "test", panel, "round", eligible = { true },
                    onConfirm = { confirmations++ }, onEnded = {}, requireWindowFocus = false, local = choice)
                flow.refresh()
            }
            scenario.onActivity(::mount)
            awaitEntry(scenario, choice)
            scenario.onActivity {
                Handler(Looper.getMainLooper()).postDelayed({
                    val entry = requireNotNull(panel.extensionEntryButton)
                    entry.performClick()
                    entry.performClick()
                    opened.countDown()
                }, (choice.state.deadline - SystemClock.elapsedRealtime() - 100L).coerceAtLeast(0L))
            }
            assertTrue(opened.await(6, TimeUnit.SECONDS))
            scenario.onActivity {
                assertEquals(ExtensionOpportunity.Phase.CHOOSING, choice.state.phase)
                assertHiddenEntry(requireNotNull(panel.extensionEntryButton))
                flow.detach()
                mount(it)
            }
            SystemClock.sleep(20_100L)
            scenario.onActivity {
                val selection = panel.extensionSelection()
                val confirm = selection.descendants().filterIsInstance<Button>().single { it.text.startsWith("Extend") }
                assertEquals(View.VISIBLE, selection.visibility)
                confirm.performClick()
                confirm.performClick()
                assertEquals(1, confirmations)
                flow.detach()
            }
        }
    }

    @Test fun cooldownHidesPendingChoiceAndDropsLateUiOwnership() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val panel = WindowRestrictionPanel(activity, TargetUiPalette.resolve(activity), true, {}, {}, {})
                activity.setContentView(panel)
                val choice = LocalExtensionChoice(6) { true }.apply {
                    state = ExtensionOpportunity(untimedChoice = true, phase = ExtensionOpportunity.Phase.CHOOSING)
                }
                var eligible = true
                var confirmations = 0
                val flow = ExtensionChoiceFlow(activity, "test", panel, "round", eligible = { eligible },
                    onConfirm = { confirmations++ }, onEnded = {}, requireWindowFocus = false, local = choice)
                flow.refresh()
                val selection = panel.extensionSelection()
                val confirm = selection.descendants().filterIsInstance<Button>().single { it.text.startsWith("Extend") }
                confirm.performClick()
                confirm.performClick()
                val pending = requireNotNull(choice.confirmation)
                assertEquals(1, confirmations)
                assertTrue(flow.ownsSubmission(pending))
                eligible = false
                flow.refresh()
                assertEquals(View.GONE, selection.visibility)
                assertFalse(flow.ownsSubmission(pending))
                flow.detach()
            }
        }
    }

    @Test fun anInvisibleEntryDoesNotForfeitAndGetsAFullWindowWhenVisible() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            val choice = LocalExtensionChoice(6) { true }
            var ended = 0
            lateinit var flow: ExtensionChoiceFlow
            lateinit var panel: WindowRestrictionPanel
            scenario.onActivity { activity ->
                panel = WindowRestrictionPanel(activity, TargetUiPalette.resolve(activity), true, {}, {}, {})
                panel.alpha = 0f
                activity.setContentView(panel)
                flow = ExtensionChoiceFlow(activity, "test", panel, "round", eligible = { true },
                    onConfirm = {}, onEnded = { ended++ }, requireWindowFocus = false, local = choice)
                flow.refresh()
            }
            SystemClock.sleep(ExtensionOpportunity.ENTRY_MILLIS + 500L)
            var shownAfter = 0L
            scenario.onActivity {
                assertEquals(0, ended)
                assertEquals(ExtensionOpportunity.Phase.NEW, choice.state.phase)
                assertFalse(panel.isExtensionEntryReady(false))
                shownAfter = SystemClock.elapsedRealtime()
                panel.alpha = 1f
                flow.refresh()
            }
            awaitEntry(scenario, choice)
            scenario.onActivity {
                assertTrue(panel.isExtensionEntryReady(false))
                assertTrue(choice.state.deadline >= shownAfter + ExtensionOpportunity.ENTRY_MILLIS)
                requireNotNull(panel.extensionEntryButton).performClick()
                assertEquals(ExtensionOpportunity.Phase.CHOOSING, choice.state.phase)
                flow.detach()
            }
        }
    }

    @Test fun rebuiltEntryKeepsDeadlineAndSameRoundExpiryLeavesPanelMounted() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            var choice = LocalExtensionChoice(6) { true }
            var expired = 0
            var ended = 0
            lateinit var flow: ExtensionChoiceFlow
            lateinit var panel: WindowRestrictionPanel
            fun mount(activity: EmbeddedControlTestActivity) {
                panel = WindowRestrictionPanel(activity, TargetUiPalette.resolve(activity), true, {}, {}, {})
                activity.setContentView(panel)
                flow = ExtensionChoiceFlow(activity, "test", panel, "round", eligible = { true },
                    onConfirm = {}, onEnded = { ended++ }, requireWindowFocus = false, local = choice,
                    onEntryExpired = { expired++ })
                flow.refresh()
            }
            scenario.onActivity(::mount)
            awaitEntry(scenario, choice)
            var deadline = 0L
            scenario.onActivity {
                deadline = choice.state.deadline
                flow.detach()
                mount(it)
                assertEquals(deadline, choice.state.deadline)
            }
            SystemClock.sleep((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 150L)
            scenario.onActivity {
                assertEquals(1, ended)
                assertEquals(1, expired)
                assertHiddenEntry(requireNotNull(panel.extensionEntryButton))
                assertTrue(panel.isShown)
                assertTrue("Extension offer expired" in panel.visibleTexts())
                flow.detach()
                mount(it)
                assertHiddenEntry(requireNotNull(panel.extensionEntryButton))
                assertTrue("Extension offer expired" in panel.visibleTexts())
                assertEquals(1, expired)
                flow.detach()
                choice = LocalExtensionChoice(6) { true }
                mount(it)
                assertFalse("Extension offer expired" in panel.visibleTexts())
                flow.detach()
            }
        }
    }

    @Test fun expiredEntryWithoutAnActionableFrameDoesNotClaimAnOfferWasShown() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val panel = WindowRestrictionPanel(activity, TargetUiPalette.resolve(activity), true, {}, {}, {})
                val choice = LocalExtensionChoice(6) { true }.apply {
                    state = ExtensionOpportunity(ExtensionOpportunity.Phase.ENTRY,
                        SystemClock.elapsedRealtime() - 1L, untimedChoice = true)
                }
                activity.setContentView(panel)
                var ended = 0
                val flow = ExtensionChoiceFlow(activity, "test", panel, "round", eligible = { true },
                    onConfirm = { error("Expired entry cannot be submitted") }, onEnded = { ended++ },
                    requireWindowFocus = false, local = choice)
                flow.refresh()
                assertEquals(1, ended)
                assertHiddenEntry(requireNotNull(panel.extensionEntryButton))
                assertFalse("Extension offer expired" in panel.visibleTexts())
            }
        }
    }

    @Test fun extensionSeekBarReportsRangeAndKeyboardIncrementsByOneMinute() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val panel = WindowRestrictionPanel(context, TargetUiPalette.resolve(context), true, {}, {}, {})
            var minutes = 0
            panel.configureExtensionChoice({}, { minutes = it }, {}, {})
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(30, 10))
            val slider = panel.extensionSelection().descendants().filterIsInstance<SeekBar>().single()
            assertEquals("Extension duration, 1 to 30 minutes", slider.contentDescription.toString())
            assertEquals("10 minutes", ViewCompat.getStateDescription(slider).toString())
            assertTrue(slider.onKeyDown(KeyEvent.KEYCODE_PLUS, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PLUS)))
            assertEquals(11, minutes)
            assertEquals("11 minutes", ViewCompat.getStateDescription(slider).toString())
        }
    }

    private fun WindowRestrictionPanel.extensionSelection(): ViewGroup =
        descendants().filterIsInstance<SeekBar>().single().parent as ViewGroup

    private fun View.descendants(): List<View> =
        listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).descendants() } else emptyList()

    private fun awaitEntry(scenario: ActivityScenario<EmbeddedControlTestActivity>, choice: LocalExtensionChoice) {
        val deadline = SystemClock.elapsedRealtime() + 3_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            scenario.onActivity { ready = choice.state.phase == ExtensionOpportunity.Phase.ENTRY }
            if (ready) return
            SystemClock.sleep(30L)
        }
        error("The attached entry never became actionable")
    }

    private fun View.visibleTexts(): List<String> {
        if (visibility != View.VISIBLE) return emptyList()
        return when (this) {
            is TextView -> listOf(text.toString())
            is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).visibleTexts() }
            else -> emptyList()
        }
    }
}
