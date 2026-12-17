package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskControlWindowPolicyTest {
    @Test fun freeformAndOemZoomCanHostThePageInTheTargetTask() {
        listOf(5 to "", 0 to "{mWindowingMode=freeform}", 0 to "{mWindowingMode=zoom}").forEach { (mode, config) ->
            val window = TaskControlWindowPolicy.classify(mode, true, false, config)
            assertEquals(TaskControlWindow.FREEFORM, window)
            assertTrue(TaskControlWindowPolicy.canUseSameTask(window))
            assertFalse(TaskControlWindowPolicy.canUseSeparateTask(window, window))
            assertFalse(TaskControlWindowPolicy.canUseSeparateTask(TaskControlWindow.FULLSCREEN, window))
            assertFalse(TaskControlWindowPolicy.canUseSeparateTask(window, TaskControlWindow.FULLSCREEN))
        }
    }

    @Test fun splitUnknownAndPipUseTheOriginalWindowFallback() {
        val split = TaskControlWindowPolicy.classify(6, true, false, "")
        val unknown = TaskControlWindowPolicy.classify(0, true, false, "{mWindowingMode=undefined}")
        val pip = TaskControlWindowPolicy.classify(5, true, true, "{mWindowingMode=freeform}")
        assertEquals(TaskControlWindow.SPLIT_SCREEN, split)
        assertEquals(TaskControlWindow.UNKNOWN, unknown)
        assertEquals(TaskControlWindow.PICTURE_IN_PICTURE, pip)
        listOf(split, unknown, pip).forEach { assertFalse(TaskControlWindowPolicy.canUseSameTask(it)) }
    }

    @Test fun verifiedFullscreenRetainsTheCompatibilityActivity() {
        val fullscreen = TaskControlWindowPolicy.classify(0, false, false, "{mWindowingMode=fullscreen}")
        assertEquals(TaskControlWindow.FULLSCREEN, fullscreen)
        assertTrue(TaskControlWindowPolicy.canUseSameTask(fullscreen))
        assertTrue(TaskControlWindowPolicy.canUseSeparateTask(fullscreen, fullscreen))
    }
}
