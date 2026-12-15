package com.liuml.apptimelimiter

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.liuml.apptimelimiter.xposed.EmbeddedControlTestActivity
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
