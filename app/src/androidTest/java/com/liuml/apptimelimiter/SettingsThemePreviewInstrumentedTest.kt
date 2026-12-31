package com.liuml.apptimelimiter

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.liuml.apptimelimiter.core.SettingsTheme
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.ui.theme.resolveColorScheme
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run on the dedicated API 34 UI bench, with onboarding dismissed and no PIN challenge. */
@RunWith(AndroidJUnit4::class)
class SettingsThemePreviewInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val repository = RuleRepository(instrumentation.targetContext)

    @Test fun restoredDraftStillRendersItsModeAndColorAndDiscardRestoresTheSavedTheme() {
        val saved = repository.getGlobalSettings()
        val dark = saved.themeMode != AppThemeMode.DARK
        val modeLabel = if (dark) "Dark|深色" else "Light|浅色"
        val draftColor = if (saved.themeColor == AppThemeColor.BLUE) AppThemeColor.PURPLE else AppThemeColor.BLUE
        val colorLabel = if (draftColor == AppThemeColor.BLUE) "Calm blue|宁静蓝" else "Focus purple|专注紫"
        val previewColors = resolveColorScheme(draftColor, dark)
        val previewBackground = previewColors.background.toArgb()
        val previewAccent = previewColors.primary.toArgb()

        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            node("Settings|设置")
            val initialBackground = readBackground(activity)
            click("Settings|设置")
            click("Appearance|外观")
            click(colorLabel)
            click(modeLabel)
            assertBackground(activity, previewBackground)
            assertSaveButtonAccent(previewAccent)

            activity.recreate()
            assertSelected(modeLabel)
            assertSelected(colorLabel)
            assertBackground(activity, previewBackground)
            assertSaveButtonAccent(previewAccent)

            // From the appearance category back to the list, then discard the settings draft.
            device.pressBack()
            node("Appearance|外观")
            device.pressBack()
            click("Discard changes|放弃修改")
            assertBackground(activity, initialBackground)
            assertEquals(saved.themeMode, repository.getGlobalSettings().themeMode)
            assertEquals(saved.themeColor, repository.getGlobalSettings().themeColor)

            activity.recreate()
            node("Settings|设置")
            assertBackground(activity, initialBackground)
        }
    }

    @Test fun rejectedSaveKeepsTheLiveDraftEditableAndDiscardKeepsTheAuthority() {
        val saved = repository.getGlobalSettings()
        val dark = saved.themeMode != AppThemeMode.DARK
        val draftMode = if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT
        val modeLabel = if (dark) "Dark|深色" else "Light|浅色"
        val attempts = ConcurrentLinkedQueue<Pair<AppThemeMode, AppThemeColor>>()
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            node("Settings|设置")
            val originalBackground = readBackground(activity)
            activity.onActivity {
                it.settingsWriteOverrideForTest = { requested: GlobalSettings ->
                    // The real repository must never see either deliberately rejected request.
                    attempts.add(requested.themeMode to requested.themeColor)
                    false
                }
            }
            try {
                click("Settings|设置")
                click("Appearance|外观")
                click(modeLabel)
                click("Calm blue|宁静蓝")
                click("Save|保存")
                assertSelected(modeLabel)
                assertSelected("Calm blue|宁静蓝")
                val blue = resolveColorScheme(AppThemeColor.BLUE, dark)
                assertBackground(activity, blue.background.toArgb())
                assertSaveButtonAccent(blue.primary.toArgb())

                click("Focus purple|专注紫")
                click("Save|保存")
                assertSelected("Focus purple|专注紫")
                val purple = resolveColorScheme(AppThemeColor.PURPLE, dark)
                assertBackground(activity, purple.background.toArgb())
                assertSaveButtonAccent(purple.primary.toArgb())
                assertEquals(listOf(draftMode to AppThemeColor.BLUE, draftMode to AppThemeColor.PURPLE), attempts.toList())

                device.pressBack()
                node("Appearance|外观")
                device.pressBack()
                click("Discard changes|放弃修改")
                assertBackground(activity, originalBackground)
                assertEquals(saved, repository.getGlobalSettings())
            } finally {
                activity.onActivity { it.settingsWriteOverrideForTest = null }
            }
        }
    }

    @Test fun rejectedSaveThatChangedTheReadCacheStillDiscardsToConfirmedThemeAfterRecreation() {
        val saved = repository.getGlobalSettings()
        val persisted = SettingsTheme(saved.themeMode, saved.themeColor)
        val dark = saved.themeMode != AppThemeMode.DARK
        val mode = if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT
        val modeLabel = if (dark) "Dark|深色" else "Light|浅色"
        val color = if (saved.themeColor == AppThemeColor.BLUE) AppThemeColor.PURPLE else AppThemeColor.BLUE
        val colorLabel = if (color == AppThemeColor.BLUE) "Calm blue|宁静蓝" else "Focus purple|专注紫"
        val draft = SettingsTheme(mode, color)
        val cache = AtomicReference(persisted)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            node("Settings|设置")
            val originalBackground = readBackground(activity)
            activity.onActivity {
                it.settingsThemeReadOverrideForTest = cache::get
                it.settingsWriteOverrideForTest = { requested ->
                    cache.set(SettingsTheme(requested.themeMode, requested.themeColor))
                    false
                }
            }
            try {
                click("Settings|设置")
                click("Appearance|外观")
                click(modeLabel)
                click(colorLabel)
                click("Save|保存")
                assertEquals("The read cache changed before save reported failure", draft, cache.get())

                activity.recreate()
                assertSelected(modeLabel)
                assertSelected(colorLabel)
                val previewColors = resolveColorScheme(color, dark)
                assertBackground(activity, previewColors.background.toArgb())
                assertSaveButtonAccent(previewColors.primary.toArgb())
                device.pressBack()
                node("Appearance|外观")
                device.pressBack()
                click("Discard changes|放弃修改")
                assertBackground(activity, originalBackground)
                assertEquals("The test must not fix the stale cache by writing through it", draft, cache.get())
                assertEquals(saved, repository.getGlobalSettings())
            } finally {
                activity.onActivity {
                    it.settingsWriteOverrideForTest = null
                    it.settingsThemeReadOverrideForTest = null
                }
            }
        }
    }

    @Test fun committedImportOfPreviouslyRejectedThemeWinsOverTheDraftAcrossImmediateRecreation() {
        val saved = repository.getGlobalSettings()
        val dark = saved.themeMode != AppThemeMode.DARK
        val imported = SettingsTheme(if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT, AppThemeColor.BLUE)
        val modeLabel = if (dark) "Dark|深色" else "Light|浅色"
        val blueLabel = "Calm blue|宁静蓝"
        val purpleLabel = "Focus purple|专注紫"
        val cache = AtomicReference(SettingsTheme(saved.themeMode, saved.themeColor))
        val oldActivity = AtomicReference<MainActivity>()
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            node("Settings|设置")
            activity.onActivity {
                oldActivity.set(it)
                it.settingsThemeReadOverrideForTest = cache::get
                it.settingsWriteOverrideForTest = { request ->
                    cache.set(SettingsTheme(request.themeMode, request.themeColor))
                    false
                }
            }
            try {
                click("Settings|设置")
                click("Appearance|外观")
                click(modeLabel)
                click(blueLabel)
                click("Save|保存")
                assertEquals("The rejected write must leave exactly the imported pair in the read cache", imported, cache.get())
                click(purpleLabel)
                assertSelected(purpleLabel)

                // Simulate the repository's definite commit receipt without changing real preferences.
                // Request recreation in the same main-thread event, before there is an idle UI frame.
                activity.onActivity {
                    it.publishCommittedBackupImportForTest()
                    it.recreate()
                }
                val deadline = SystemClock.elapsedRealtime() + 8_000L
                var recreated = false
                while (!recreated && SystemClock.elapsedRealtime() < deadline) {
                    runCatching { activity.onActivity { recreated = it !== oldActivity.get() } }
                    if (!recreated) SystemClock.sleep(50L)
                }
                assertTrue("A new Activity must have restored the appearance screen", recreated)
                assertSelected(modeLabel)
                assertSelected(blueLabel)
                assertBackground(activity, resolveColorScheme(imported.color, dark).background.toArgb())
                assertSaveButtonAccent(resolveColorScheme(imported.color, dark).primary.toArgb())
                device.pressBack()
                node("Appearance|外观")
                device.pressBack()
                node("Settings|设置")
                assertBackground(activity, resolveColorScheme(imported.color, dark).background.toArgb())
                assertEquals("This test did not write the real configuration", saved, repository.getGlobalSettings())
            } finally {
                activity.onActivity {
                    it.settingsWriteOverrideForTest = null
                    it.settingsThemeReadOverrideForTest = null
                }
            }
        }
    }

    @Test fun anInFlightImportPreventsWritingAcrossRecreationAndFailureReopensTheSavePath() {
        val saved = repository.getGlobalSettings()
        val modeLabel = if (saved.themeMode == AppThemeMode.DARK) "Light|浅色" else "Dark|深色"
        val writes = AtomicInteger()
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            node("Settings|设置")
            var importToken = 0L
            activity.onActivity {
                importToken = it.beginBackupImportForTest()
                it.settingsWriteOverrideForTest = {
                    writes.incrementAndGet()
                    false
                }
            }
            try {
                click("Settings|设置")
                click("Appearance|外观")
                click(modeLabel)
                click("Save|保存")
                instrumentation.waitForIdleSync()
                assertEquals("The active import blocks the actual preference writer", 0, writes.get())
                device.pressBack()
                node("Appearance|外观")
                device.pressBack()
                click("Discard changes|放弃修改")
                click("Settings|设置")
                click("Appearance|外观")
                click(modeLabel)
                click("Save|保存")
                instrumentation.waitForIdleSync()
                assertEquals("Leaving and reopening Settings cannot clear import ownership", 0, writes.get())
                activity.recreate()
                assertSelected(modeLabel)
                click("Save|保存")
                instrumentation.waitForIdleSync()
                assertEquals("Recreation cannot clear import ownership", 0, writes.get())
                activity.onActivity { it.failBackupImportForTest(importToken) }
                click("Save|保存")
                instrumentation.waitForIdleSync()
                assertEquals("A failed import allows the existing edited draft to reach the writer", 1, writes.get())
                assertSelected(modeLabel)
                assertEquals(saved, repository.getGlobalSettings())
            } finally {
                activity.onActivity {
                    it.failBackupImportForTest(importToken)
                    it.settingsWriteOverrideForTest = null
                }
            }
        }
    }

    private fun node(text: String) =
        requireNotNull(device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile(text))), 8_000L)) {
            "Expected UI control matching $text"
        }

    private fun click(text: String) = node(text).click()

    private fun assertSelected(text: String) {
        val candidate = node(text)
        assertTrue("Expected selected chip $text", candidate.isChecked || candidate.parent?.isChecked == true)
    }

    @Suppress("DEPRECATION")
    private fun readBackground(activity: ActivityScenario<MainActivity>): Int {
        var background = 0
        activity.onActivity { background = it.window.statusBarColor }
        return background
    }

    private fun assertBackground(activity: ActivityScenario<MainActivity>, expected: Int) {
        val end = SystemClock.elapsedRealtime() + 5_000L
        var actual = readBackground(activity)
        while (actual != expected && SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(50L)
            actual = readBackground(activity)
        }
        assertEquals("Rendered theme window background", expected, actual)
    }

    private fun assertSaveButtonAccent(expected: Int) {
        val label = node("Save|保存")
        val bounds = label.parent?.visibleBounds ?: label.visibleBounds
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        do {
            val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            val bitmap = if (screenshot.config == Bitmap.Config.HARDWARE) {
                screenshot.copy(Bitmap.Config.ARGB_8888, false)
            } else screenshot
            try {
                var matchingSamples = 0
                for (y in bounds.top.coerceAtLeast(0) until bounds.bottom.coerceAtMost(bitmap.height) step 4) {
                    for (x in bounds.left.coerceAtLeast(0) until bounds.right.coerceAtMost(bitmap.width) step 4) {
                        if (bitmap.getPixel(x, y) == expected && ++matchingSamples >= 12) return
                    }
                }
            } finally {
                if (bitmap !== screenshot) bitmap.recycle()
                screenshot.recycle()
            }
            SystemClock.sleep(100L)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Save button did not render the draft accent color")
    }
}
