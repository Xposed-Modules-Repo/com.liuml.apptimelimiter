package com.liuml.apptimelimiter.xposed

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictionRefreshLayoutGuardTest {
    private fun source(path: String) = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .map { File(it, "app/src/main/java/com/liuml/apptimelimiter/$path") }
        .first { it.isFile }.readText()

    @Test fun restrictionSliderHasItsOwnLayoutAwayFromVariableUsageRows() {
        assertTrue("Usage changes must not move the slider's origin",
            "content.setCompactExtensionControls(controls.entry, controls.selection)" in source("ui/WindowRestrictionPanel.kt") &&
                "pickerScroll.addView(selection" in source("ui/ControlPanelView.kt"))
    }

    @Test fun compatibilityPageUsesTheSameReservedUsageRegion() {
        assertTrue("Compatibility page must keep slot height when readings are missing",
            "restrictionPanel.setRestrictionUsageText(usageText)" in source("LimitBlockActivity.kt"))
    }

    @Test fun focusGapPrefersMountedSurfaceAndDelayedFallbackBelongsToItsPanel() {
        val hook = source("xposed/AppTimeLimitHook.kt")
        assertTrue("Focus gaps retain a visible, resumed restriction host",
            "return focused ?: attached ?: newest ?: requested" in hook)
        assertTrue("An old fallback callback cannot remove a new panel for the same token",
            "blockingState?.token != state.token || windowRestrictionPanel !== panel" in hook)
    }

    @Test fun bothHostsUseTheChoiceHeadingDuringRefresh() {
        val panel = source("ui/WindowRestrictionPanel.kt")
        assertTrue("The restriction heading remains stable while choosing and submitting",
            "val title = if (selectionOwnsHeading)" in panel &&
                "state is ExtensionChoiceControls.State.Submitting" in panel)
        assertTrue("The independent page leaves the heading under the shared panel's control",
            "restrictionPanel.setRestrictionHeading(title)" in source("LimitBlockActivity.kt"))
    }
}
