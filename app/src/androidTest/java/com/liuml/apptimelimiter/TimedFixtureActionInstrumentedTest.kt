package com.liuml.apptimelimiter

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.fail
import org.junit.Test

/** Finds an LSPosed test action without waiting for the countdown's UI to idle. */
class TimedFixtureActionInstrumentedTest {
    @Test fun clickFixtureAction() {
        val args = InstrumentationRegistry.getArguments()
        val label = checkNotNull(args.getString("fixtureLabel")).split('|').toSet()
        val target = args.getString("fixturePackage") ?: "dev.timestop.scheduleqa"
        check(target in setOf(
            "dev.timestop.scheduleqa", "com.chaibookmarks.mobile", "com.ss.android.ugc.aweme", "com.example.piliplus",
        ))
        val timeout = args.getString("fixtureTimeoutMillis")?.toLongOrNull()?.coerceIn(1L, 68_000L) ?: 8_000L
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun clickWithin(labels: Set<String>, timeoutMillis: Long) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMillis
            while (SystemClock.elapsedRealtime() < deadline) {
                val root = automation.rootInActiveWindow
                if (root?.packageName?.toString() == target && click(root, labels)) return
                SystemClock.sleep(80L)
            }
            fail("No clickable fixture action matched $labels")
        }

        clickWithin(label, timeout)
        args.getString("fixtureThenLabel")?.let { nextLabel ->
            val delay = args.getString("fixtureThenDelayMillis")?.toLongOrNull()?.coerceIn(0L, 30_000L) ?: 0L
            SystemClock.sleep(delay)
            clickWithin(nextLabel.split('|').toSet(), 8_000L)
        }
        val finishDelay = args.getString("fixtureFinishDelayMillis")?.toLongOrNull()?.coerceIn(0L, 10_000L) ?: 0L
        SystemClock.sleep(finishDelay)
    }

    private fun click(node: AccessibilityNodeInfo, labels: Set<String>): Boolean {
        if (node.isVisibleToUser && node.isClickable && node.isEnabled &&
            (node.text?.toString() in labels || node.contentDescription?.toString() in labels) &&
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        ) return true
        return (0 until node.childCount).any { index -> node.getChild(index)?.let { click(it, labels) } == true }
    }
}
