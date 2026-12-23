package com.liuml.apptimelimiter.ui

import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.UsageEmphasis
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.core.UsageRowWirePolicy
import com.liuml.apptimelimiter.ipc.PreOpenGateSnapshot
import com.liuml.apptimelimiter.ipc.RuleContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The panel is inflated inside the target application, so it may only receive finished sentences.
 * These tests pin that contract: no resource key reaches [SessionPlanPanelCopy], and a provider that
 * predates the text channel still renders its own plain sentences instead of a blank block.
 */
class PreOpenPanelFactoryTest {
    private fun snapshot(
        rows: List<UsageLine> = emptyList(),
        texts: List<UsageRowWirePolicy.TextRow> = emptyList(),
    ) = PreOpenGateSnapshot(
        appLabel = "Demo",
        packageName = "com.demo",
        groupName = null,
        usedMillis = 1_200_000L,
        remainingMillis = 600_000L,
        dailyLaunchUsed = 2,
        dailyLaunchLimit = 5,
        dailySuccessCount = 3L,
        waitSeconds = 15L,
        usageRows = rows,
        usageTexts = texts,
    )

    @Test
    fun finishedTextReachesThePanelWithoutAnyResourceKey() {
        val texts = listOf(
            UsageRowWirePolicy.TextRow("今日可用 20:00，已用 30:00", UsageEmphasis.NORMAL, depleted = false, missing = false),
            UsageRowWirePolicy.TextRow("冷却中，5:00 后可用", UsageEmphasis.WARNING, depleted = true, missing = false),
            UsageRowWirePolicy.TextRow("今日启动次数暂不可读", UsageEmphasis.NORMAL, depleted = false, missing = true),
        )

        val copy = PreOpenPanelFactory.panelCopy(
            snapshot = snapshot(
                rows = listOf(UsageLine(SessionPlanUsagePolicy.KEY_DAILY, listOf("20:00", "30:00"))),
                texts = texts,
            ),
            english = false,
            planning = true,
            targetPackageName = "com.demo",
        )

        assertEquals("the manager's sentences must arrive untouched", texts, copy.usageTexts)
        assertTrue("texts and legacy sentences must never coexist", copy.usageLines.isEmpty())
        assertEquals("Demo", copy.appLabel)
    }

    @Test
    fun pendingDropsPreviouslyVerifiedRemainingAndKeepsOtherFacts() {
        val available = UsageRowWirePolicy.TextRow("分组剩余 55:00", UsageEmphasis.NORMAL, false, false)
        val successes = UsageRowWirePolicy.TextRow("今日成功进入：3", UsageEmphasis.NORMAL, false, false)
        val snapshot = snapshot(
            rows = listOf(UsageLine(SessionPlanUsagePolicy.KEY_GROUP_DAILY), UsageLine(RuleContract.USAGE_LINE_GATE_SUCCESS)),
            texts = listOf(available, successes),
        )
        val pending = PreOpenPanelFactory.panelCopy(snapshot, false, true, "com.demo", usagePending = true)
        assertEquals(listOf("分组今日用量暂不可用", successes.text), pending.usageTexts.map { it.text })
        assertTrue(pending.usageTexts.first().missing)
        assertTrue(pending.usageLines.isEmpty())
        val verified = PreOpenPanelFactory.panelCopy(snapshot, false, true, "com.demo")
        assertEquals(listOf(available, successes), verified.usageTexts)
    }

    @Test
    fun pendingNeverReusesUnkeyedLegacyRemainingSentences() {
        val available = UsageRowWirePolicy.TextRow("55 minutes remain", UsageEmphasis.NORMAL, false, false)
        val pending = PreOpenPanelFactory.panelCopy(snapshot(texts = listOf(available)),
            true, true, "com.demo", legacySentencesAllowed = true, usagePending = true)
        assertEquals(listOf("Today's group usage is unavailable"), pending.usageTexts.map { it.text })
        assertTrue(pending.usageLines.isEmpty())
    }

    @Test
    fun providerWithoutRowsOrTextsStillSaysSomething() {
        val copy = PreOpenPanelFactory.panelCopy(
            snapshot = snapshot(),
            english = false,
            planning = false,
            targetPackageName = "com.demo",
        )

        assertEquals(listOf("用量暂不可读"), copy.usageLines)
        assertTrue(copy.usageTexts.isEmpty())
    }

    @Test
    fun legacySentencesNeedAnExplicitProviderMarker() {
        val copy = PreOpenPanelFactory.panelCopy(
            snapshot = snapshot(rows = listOf(UsageLine(SessionPlanUsagePolicy.KEY_DAILY, listOf("1:00")))),
            english = true,
            planning = false,
            targetPackageName = "com.demo",
            legacySentencesAllowed = true,
        )

        assertTrue("a marked legacy provider still gets its sentences", copy.usageLines.isNotEmpty())
        assertTrue(copy.usageTexts.isEmpty())
    }

    @Test
    fun structuredProviderWithoutTextsNeverBlanksTheBlock() {
        val copy = PreOpenPanelFactory.panelCopy(
            snapshot = snapshot(rows = listOf(UsageLine(SessionPlanUsagePolicy.KEY_DAILY, listOf("1:00")))),
            english = true,
            planning = true,
            targetPackageName = "com.demo",
        )

        assertTrue("structured rows must never be rendered from this process", copy.usageTexts.isEmpty())
        assertTrue("the block stays visible through a plain sentence", copy.usageLines.isNotEmpty())
        assertTrue(
            "plain sentences carry no resource key the panel could resolve",
            copy.usageLines.none { it.startsWith("usage_line_") },
        )
    }

    @Test
    fun bothHostsAskForTheSameCopy() {
        // create() is the single entry point used by PreOpenDecisionActivity and TargetPreOpenController;
        // the pure builder above is what it hands to both, so an equal input means an equal page.
        val texts = listOf(UsageRowWirePolicy.TextRow("每天 1:00", UsageEmphasis.NORMAL, false, false))
        val first = PreOpenPanelFactory.panelCopy(snapshot(texts = texts), english = false, planning = true, targetPackageName = "com.demo")
        val second = PreOpenPanelFactory.panelCopy(snapshot(texts = texts), english = false, planning = true, targetPackageName = "com.demo")
        assertEquals(first, second)
    }

    @Test
    fun providerRowKeysResolveToWordingForManagerSideHosts() {
        // Manager-side pages still format rows locally; a key without a resource would print bare.
        listOf(
            SessionPlanUsagePolicy.KEY_DAILY,
            RuleContract.USAGE_LINE_GATE_SUCCESS,
            RuleContract.USAGE_LINE_GATE_WAIT,
            UsageLine.KEY_UNAVAILABLE,
        ).forEach { key ->
            assertNotEquals("no resource for $key", 0, UsageLineText.stringId(key))
        }
    }
}
