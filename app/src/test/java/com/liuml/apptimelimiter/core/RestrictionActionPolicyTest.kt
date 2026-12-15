package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class RestrictionActionPolicyTest {
    private fun action(
        enabled: Boolean = true,
        offers: Boolean = true,
        scheduleBlocked: Boolean = false,
        cooldown: Long = 0L,
        today: Int? = 3,
        session: Int? = 2,
    ) = RestrictionActionPolicy.extensionAction(enabled, offers, scheduleBlocked, cooldown, today, session)

    @Test fun availableExtensionIsVisibleEnabledAndPrimary() {
        val state = action()
        assertTrue(state.visible)
        assertTrue(state.enabled)
        assertTrue(state.primary)
        assertEquals(ExtensionBlock.NONE, state.block)
    }

    @Test fun dailyOpenLimitHidesExtensionEvenWhenTimeQuotaOffersIt() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0L, dailyLaunchLimitReached = true)
        val state = RestrictionActionPolicy.extensionAction(
            extensionEnabled = true,
            stateOffersExtension = true,
            scheduleBlocked = false,
            cooldownRemainingMillis = 0L,
            remainingToday = 3,
            remainingSession = 2,
            dailyLaunchBlocked = QuotaKind.APP_DAILY_LAUNCH in snapshot.reachedKinds,
        )
        assertFalse(state.visible)
        assertFalse(state.enabled)
    }

    @Test fun blockedExtensionStaysVisibleButDisabledWithItsReason() {
        assertFalse(action(scheduleBlocked = true).enabled)
        assertEquals(ExtensionBlock.SCHEDULE, action(scheduleBlocked = true).block)
        assertEquals(ExtensionBlock.COOLDOWN, action(cooldown = 1L).block)
        assertEquals(ExtensionBlock.DAILY_QUOTA, action(today = 0).block)
        assertEquals(ExtensionBlock.SESSION_QUOTA, action(session = 0).block)
        assertEquals(ExtensionBlock.QUOTA_UNAVAILABLE, action(today = null).block)
        // Unknown counts must not turn the primary action into a dead button.
        assertTrue(action(today = null).enabled)
        assertTrue(action(session = null).enabled)
        assertTrue(action(scheduleBlocked = true).visible)
        assertFalse(action(cooldown = 1L).primary)
    }

    @Test fun blockedStatesHideTheActionInsteadOfExplainingIt() {
        assertFalse(action(enabled = false).visible)
        assertEquals(ExtensionBlock.DISABLED, action(enabled = false).block)
        assertFalse(action(offers = false).visible)
        // A rule-level disable wins over a schedule that would otherwise be reported.
        assertEquals(ExtensionBlock.DISABLED, action(enabled = false, scheduleBlocked = true).block)
    }

    @Test fun knownExhaustionTakesPrecedenceOverAnUnreadableOtherCounter() {
        assertEquals(ExtensionBlock.SESSION_QUOTA, action(today = null, session = 0).block)
        assertFalse(action(today = null, session = 0).enabled)
        assertEquals(ExtensionBlock.DAILY_QUOTA, action(today = 0, session = null).block)
        assertFalse(action(today = 0, session = null).enabled)
    }

    @Test fun labelUsesConfiguredDurationAndNeverInventsTime() {
        assertEquals("延时 15 分钟", RestrictionActionPolicy.extensionLabel(900L, english = false))
        assertEquals("Extend 15 min", RestrictionActionPolicy.extensionLabel(900L, english = true))
        assertEquals("延时 1 分钟", RestrictionActionPolicy.extensionLabel(31L, english = false))
        assertEquals("延时使用", RestrictionActionPolicy.extensionLabel(0L, english = false))
    }

    @Test fun detailPrefersTheActionableReasonOverCounters() {
        assertEquals(
            "今日延时剩余 3 次 / 本轮延时剩余 2 次",
            RestrictionActionPolicy.extensionDetail(action(), 3, 2, english = false),
        )
        assertEquals(
            "禁止时段不可延时",
            RestrictionActionPolicy.extensionDetail(action(scheduleBlocked = true), 3, 2, english = false),
        )
        assertEquals(
            "Today's extensions are used up",
            RestrictionActionPolicy.extensionDetail(action(today = 0), 0, 2, english = true),
        )
        assertNull(RestrictionActionPolicy.extensionDetail(action(enabled = false), 3, 2, english = false))
    }

    @Test fun anUnknownCounterHidesTheBalanceInsteadOfReportingZero() {
        val usable = action()
        assertEquals(ExtensionBlock.NONE, usable.block)
        // Unknown today: no line at all, never "0 left today".
        assertNull(RestrictionActionPolicy.extensionDetail(usable, null, 2, english = false))
        assertNull(RestrictionActionPolicy.extensionDetail(usable, null, 2, english = true))
        // Unknown session: same contract, in both languages.
        assertNull(RestrictionActionPolicy.extensionDetail(usable, 3, null, english = false))
        assertNull(RestrictionActionPolicy.extensionDetail(usable, 3, null, english = true))
        // Both unknown still hides the row; a real zero stays visible as zero.
        assertNull(RestrictionActionPolicy.extensionDetail(usable, null, null, english = true))
        assertEquals(
            "今日延时剩余 0 次 / 本轮延时剩余 0 次",
            RestrictionActionPolicy.extensionDetail(usable, 0, 0, english = false),
        )
    }

    @Test fun englishBalanceNamesBothExtensionCounters() {
        assertEquals(
            "3 extension(s) left today · 2 left this session",
            RestrictionActionPolicy.extensionDetail(action(), 3, 2, english = true),
        )
    }
}
