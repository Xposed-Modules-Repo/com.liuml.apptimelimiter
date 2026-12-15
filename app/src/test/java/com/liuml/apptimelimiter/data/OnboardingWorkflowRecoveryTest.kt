package com.liuml.apptimelimiter.data

import com.liuml.apptimelimiter.core.OnboardingEntryMode
import com.liuml.apptimelimiter.core.OnboardingStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OnboardingWorkflowRecoveryTest {
    @Test fun firstSetupModeChoiceStaysInDraftUntilFinalConfirmation() { runBlocking {
        val input = OnboardingState(
            entryMode = OnboardingEntryMode.NEW_APPLICATION,
            selectedMode = ProtectionMode.ACCESSIBILITY,
        )
        var savedDraft: OnboardingState? = null
        val next = OnboardingModeSave().persist(input,
            { error("Selecting a new configuration mode needs only the draft") },
            { savedDraft = it; true }, {})!!
        assertEquals(ProtectionMode.ACCESSIBILITY, next.selectedMode)
        assertEquals(OnboardingStep.PERMISSION, next.step)
        assertEquals(next, savedDraft)
    } }

    @Test fun inspectingExistingConfigurationNeverWritesSelectedMode() { runBlocking {
        val input = OnboardingState(entryMode = OnboardingEntryMode.EXISTING_CONFIGURATION, selectedMode = ProtectionMode.ACCESSIBILITY)
        val next = OnboardingModeSave().persist(input, { GlobalSettings(protectionMode = ProtectionMode.XPOSED) },
            { true }, {})!!
        assertEquals(ProtectionMode.XPOSED, next.selectedMode)
        assertEquals(OnboardingStep.PERMISSION, next.step)
    } }

    @Test fun failedDraftSaveKeepsStepAndReleasesBusyForRetry() { runBlocking {
        val saver = OnboardingModeSave()
        val input = OnboardingState(step = OnboardingStep.MODE, selectedMode = ProtectionMode.XPOSED)
        var busy = false
        var published = input
        try {
            published = saver.persist(input, { GlobalSettings() }, { false }, { busy = it })!!
            fail("Failure must not return a next step")
        } catch (expected: IllegalStateException) { assertEquals("onboarding_draft_save_failed", expected.message) }
        assertEquals(input, published)
        assertFalse(busy)
        val next = saver.persist(input, { GlobalSettings() }, { true }, { busy = it })!!
        assertEquals(OnboardingStep.PERMISSION, next.step)
        assertFalse(busy)
    } }

    @Test fun cancellationReleasesModeBusyAndDuplicateClickCannotStartAnotherSave() { runBlocking {
        val saver = OnboardingModeSave()
        val blocked = CompletableDeferred<GlobalSettings>()
        val input = OnboardingState(entryMode = OnboardingEntryMode.EXISTING_CONFIGURATION)
        var busy = false
        var commits = 0
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            saver.persist(input, { blocked.await() }, { commits++; true }, { busy = it })
        }
        assertTrue(busy)
        assertNull(saver.persist(input, { GlobalSettings() }, { commits++; true }, {}))
        first.cancelAndJoin()
        assertFalse(busy)
        assertEquals(0, commits)
        assertNotNull(saver.persist(input, { GlobalSettings() }, { commits++; true }, { busy = it }))
        assertEquals(1, commits)
    } }

    @Test fun cancelledTargetLoadClearsLoadingAndNeverPublishesOldRule() { runBlocking {
        val loader = OnboardingTargetLoad()
        val blocked = CompletableDeferred<Pair<AppRule, AppGroup?>>()
        var loading = false
        val published = mutableListOf<String?>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            loader.load("example.old", { blocked.await() }, { published += it?.first?.packageName }, { loading = it })
        }
        assertTrue(loading)
        job.cancelAndJoin()
        assertFalse(loading)
        assertTrue(published.isEmpty())
        loader.load("example.new", { AppRule(it) to null }, { published += it?.first?.packageName }, { loading = it })
        assertEquals(listOf("example.new"), published)
        assertFalse(loading)
    } }

    @Test fun failedAndNullTargetLoadsBothReleaseLoading() { runBlocking {
        val loader = OnboardingTargetLoad()
        var loading = false
        try {
            loader.load("example.app", { error("read_failed") }, { fail("Failed read must not publish") }, { loading = it })
            fail("Expected read error")
        } catch (expected: IllegalStateException) { assertEquals("read_failed", expected.message) }
        assertFalse(loading)
        var cleared = false
        loader.load(null, { error("No package must not read") }, { cleared = it == null }, { loading = it })
        assertTrue(cleared)
        assertFalse(loading)
    } }
}
