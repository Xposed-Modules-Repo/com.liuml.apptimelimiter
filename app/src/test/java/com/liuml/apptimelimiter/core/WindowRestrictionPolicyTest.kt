package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class WindowRestrictionPolicyTest {
    @Test fun windowedTargetForcesEmbeddedPanelRegardlessOfPresentation() {
        assertTrue(WindowRestrictionPolicy.useEmbeddedPanel(ControlPresentation.EMBEDDED_FIRST))
        assertFalse(WindowRestrictionPolicy.useEmbeddedPanel(ControlPresentation.EXTERNAL_COMPAT))
        assertTrue(WindowRestrictionPolicy.useEmbeddedPanel(ControlPresentation.EMBEDDED_FIRST, windowed = true))
        assertTrue(WindowRestrictionPolicy.useEmbeddedPanel(ControlPresentation.EXTERNAL_COMPAT, windowed = true))
        assertTrue(WindowRestrictionPolicy.configurationIsWindowed("winConfig={mWindowingMode=freeform mActivityType=standard}"))
        assertTrue(WindowRestrictionPolicy.configurationIsWindowed("mWindowingMode=zoom}"))
        assertFalse(WindowRestrictionPolicy.configurationIsWindowed("mWindowingMode=fullscreen}"))
        assertFalse(WindowRestrictionPolicy.configurationIsWindowed("mWindowingMode=freeformExtra}"))
    }
    @Test fun delayNeverOverridesScheduleCooldownOrQuota() {
        assertTrue(WindowRestrictionPolicy.canExtend(true, false, 0, 1))
        assertFalse(WindowRestrictionPolicy.canExtend(true, true, 0, 1))
        assertFalse(WindowRestrictionPolicy.canExtend(true, false, 1, 1))
        assertFalse(WindowRestrictionPolicy.canExtend(true, false, 0, 0))
        assertFalse(WindowRestrictionPolicy.canExtend(false, false, 0, 1))
    }
    @Test fun ordinaryOverlayRejectsUnknownOrOffscreenWindowBounds() {
        assertNull(TargetWindowBounds.parse(listOf("0", "0", "0", "100")))
        assertNull(TargetWindowBounds.parse(listOf("-1", "0", "100", "100")))
        assertNull(TargetWindowBounds.parse(listOf("0", "0", "bad", "100")))
        val bounds = checkNotNull(TargetWindowBounds.parse(listOf("20", "30", "320", "500")))
        assertTrue(bounds.fits(1080, 2376))
        assertFalse(bounds.fits(300, 2376))
        val legacy = com.liuml.apptimelimiter.nonroot.TargetTaskSnapshot.parse("123|5")
        assertNull(legacy?.bounds)
        assertEquals(bounds, com.liuml.apptimelimiter.nonroot.TargetTaskSnapshot.parse("123|5|20|30|320|500")?.bounds)
    }
    @Test fun visibilityRequiresAttachmentLayoutAndNonZeroAlpha() {
        val visible = WindowVisibilitySnapshot(true, true, 320, 500, 1f)
        assertTrue(visible.isActuallyVisible())
        assertFalse(visible.copy(attachedToWindow = false).isActuallyVisible())
        assertFalse(visible.copy(shown = false).isActuallyVisible())
        assertFalse(visible.copy(width = 0).isActuallyVisible())
        assertFalse(visible.copy(height = 0).isActuallyVisible())
        assertFalse(visible.copy(alpha = 0f).isActuallyVisible())
        assertTrue(visible.copy(hasWindowFocus = false).isActuallyVisible())
    }
}
