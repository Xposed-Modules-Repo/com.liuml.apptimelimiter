package com.liuml.apptimelimiter

import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.liuml.apptimelimiter.xposed.EmbeddedControlTestActivity
import com.liuml.apptimelimiter.ui.WindowRestrictionPanel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises real DecorView/lifecycle ownership without changing application rules or data. */
@RunWith(AndroidJUnit4::class)
class EmbeddedControlHostInstrumentedTest {
    private fun await(scenario: ActivityScenario<EmbeddedControlTestActivity>,
        timeout: Long = 4_000L, predicate: (EmbeddedControlTestActivity) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        do {
            var matched = false
            scenario.onActivity { matched = predicate(it) }
            if (matched) return
            SystemClock.sleep(50L)
        } while (SystemClock.elapsedRealtime() < deadline)
        scenario.onActivity { assertTrue("Window state did not converge within ${timeout}ms", predicate(it)) }
    }

    @Test fun invisibleChildCannotBeHiddenByVisibleRootOrRepeatedShow() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            await(scenario) { it.panelIsAttached() }
            scenario.onActivity { it.hidePanel(); it.repeatShow() }
            await(scenario) { it.fallbackCount == 1 }
            scenario.onActivity { assertTrue(it.external()); assertFalse(it.showAgain()) }
            SystemClock.sleep(300L)
            scenario.onActivity { assertEquals(1, it.fallbackCount) }
        }
    }

    @Test fun removedChildGetsOneReattachmentThenOneWayFallback() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            await(scenario) { it.panelIsAttached() }
            scenario.onActivity { it.removePanel() }
            await(scenario) { it.reattachments() == 1 && it.panelIsAttached() }
            scenario.onActivity { it.removePanel() }
            await(scenario) { it.fallbackCount == 1 }
            scenario.onActivity { assertTrue(it.external()); assertFalse(it.showAgain()) }
        }
    }

    @Test fun backgroundDoesNotSpendVisibilityBudget() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            await(scenario) { it.panelIsAttached() }
            scenario.onActivity { it.hidePanel() }
            scenario.moveToState(Lifecycle.State.CREATED)
            SystemClock.sleep(2_300L)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { assertEquals(0, it.fallbackCount) }
            await(scenario) { it.fallbackCount == 1 }
        }
    }

    @Test fun verificationHandoffDoesNotTriggerCompatibilityFallback() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            await(scenario) { it.panelIsAttached() }
            scenario.onActivity { it.hidePanel(); it.verification(true) }
            SystemClock.sleep(2_300L)
            scenario.onActivity { assertEquals(0, it.fallbackCount); it.verification(false) }
            await(scenario) { it.fallbackCount == 1 }
        }
    }

    @Test fun restrictionResumesInSameContainerAndCleansUpWhilePaused() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            await(scenario) { it.visibilityConfirmedCount() == 1 }
            var container: android.view.View? = null
            scenario.onActivity {
                container = it.retainedContainer()
                assertNotNull(container)
                it.useRetainedResume()
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            await(scenario) { it.visibilityConfirmedCount() == 2 }
            scenario.onActivity {
                assertSame(container, it.retainedContainer())
                it.detachWhilePaused()
                assertNull(container?.parent)
                assertFalse(it.panelIsAttached())
            }
        }
    }

    @Test fun targetConsumptionDoesNotHideInsetsAndFittedMountDoesNotDoublePad() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            var panel: WindowRestrictionPanel? = null
            var safe = Insets.NONE
            var host: View? = null
            var fullPadding: List<Int>? = null
            fun padding() = checkNotNull(panel).content.let {
                listOf(it.paddingLeft, it.paddingTop, it.paddingRight, it.paddingBottom)
            }
            scenario.onActivity { panel = it.mountRestrictionForInsets() }
            await(scenario) {
                val current = panel ?: return@await false
                val insets = ViewCompat.getRootWindowInsets(it.window.decorView) ?: return@await false
                safe = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.systemGestures() or WindowInsetsCompat.Type.ime(),
                )
                val decorPosition = IntArray(2)
                val panelPosition = IntArray(2)
                val exitPosition = IntArray(2)
                val titlePosition = IntArray(2)
                it.window.decorView.getLocationOnScreen(decorPosition)
                current.getLocationOnScreen(panelPosition)
                current.exitButton.getLocationOnScreen(exitPosition)
                current.content.statusView.getLocationOnScreen(titlePosition)
                val exitBottom = exitPosition[1] + current.exitButton.height
                safe.top > 0 && safe.bottom > 0 &&
                    panelPosition[1] == decorPosition[1] &&
                    current.content.paddingTop > safe.top && current.content.paddingBottom > safe.bottom &&
                    current.exitButton.height > 0 &&
                    titlePosition[1] >= decorPosition[1] + safe.top &&
                    exitBottom <= decorPosition[1] + it.window.decorView.height - safe.bottom
            }
            scenario.onActivity {
                val current = checkNotNull(panel)
                host = current.parent as View
                fullPadding = padding()
                val fitted = FrameLayout.LayoutParams(-1, -1).apply {
                    setMargins(safe.left, safe.top, safe.right, safe.bottom)
                }
                current.layoutParams = fitted
            }
            val rawEdges = listOf(safe.left, safe.top, safe.right, safe.bottom)
            val basePadding = checkNotNull(fullPadding).zip(rawEdges) { p, edge -> p - edge }
            await(scenario) { padding() == basePadding }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            await(scenario) { padding() == basePadding }
            scenario.onActivity {
                val current = checkNotNull(panel)
                assertSame(host, current.parent)
                assertEquals(0, it.fallbackCount)
                current.layoutParams = FrameLayout.LayoutParams(-1, -1)
            }
            await(scenario) { padding() == fullPadding }
        }
    }

    @Test fun nextSessionCanTryEmbeddedAgain() {
        ActivityScenario.launch(EmbeddedControlTestActivity::class.java).use { scenario ->
            await(scenario) { it.panelIsAttached() }
            scenario.onActivity { it.removePanel() }
            await(scenario) { it.reattachments() == 1 }
            scenario.onActivity { it.removePanel() }
            await(scenario) { it.fallbackCount == 1 }
            scenario.onActivity { it.newSession() }
            await(scenario) { it.panelIsAttached() && !it.external() }
            scenario.onActivity { assertEquals(1, it.fallbackCount) }
        }
    }
}
