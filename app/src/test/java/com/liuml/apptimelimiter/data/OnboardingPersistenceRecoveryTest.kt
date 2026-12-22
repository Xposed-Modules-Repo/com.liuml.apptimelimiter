package com.liuml.apptimelimiter.data

import com.liuml.apptimelimiter.core.OnboardingStatus
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.Assert.*
import org.junit.Test
import com.liuml.apptimelimiter.core.OnboardingStep

class OnboardingPersistenceRecoveryTest {
    @Test fun lateDraftAutosaveCannotErasePreparedOperation() {
        var raw: String? = null
        val prefs = OnboardingStateStore({ raw }, { raw = it; true }, { false }, Any())
        val previous = OnboardingState(step = OnboardingStep.REVIEW, targetPackageName = "dev.timestop.fixture",
            baselineRuleVersion = 10L, baselineModeGeneration = 20L)
        val prepared = previous.copy(step = OnboardingStep.VERIFY,
            saveOperation = "c0822070-e890-4688-a6e0-488667bcc46a")
        assertTrue(prefs.save(previous))
        assertTrue(prefs.save(prepared))
        assertFalse(prefs.save(previous))
        assertEquals(prepared, prefs.load())
    }


    private class Storage {
        @Volatile var raw: String? = null
        var write: (String) -> Boolean = { raw = it; true }
        fun repository() = OnboardingStateStore({ raw }, { write(it) }, { false }, this)
    }

    @Test fun twoRepositoriesCannotCommitOldDraftAfterCompletion() {
        val storage = Storage()
        val a = storage.repository(); val b = storage.repository()
        val initial = a.loadOrStart()
        val draftWriting = CountDownLatch(1)
        val releaseDraft = CountDownLatch(1)
        val completing = CountDownLatch(1)
        storage.write = { raw ->
            if (JSONObject(raw).getString("status") == "IN_PROGRESS") {
                draftWriting.countDown()
                check(releaseDraft.await(5, TimeUnit.SECONDS))
            }
            storage.raw = raw
            true
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val draft = executor.submit<Boolean> { a.save(initial) }
            assertTrue(draftWriting.await(5, TimeUnit.SECONDS))
            val completion = executor.submit<Boolean> { completing.countDown(); b.markCompleted(initial) }
            assertTrue(completing.await(5, TimeUnit.SECONDS))
            try { completion.get(100, TimeUnit.MILLISECONDS); fail("Completion must serialize with the draft transaction") }
            catch (_: TimeoutException) { /* The other instance shares the storage lock. */ }
            releaseDraft.countDown()
            assertTrue(draft.get(5, TimeUnit.SECONDS))
            assertTrue(completion.get(5, TimeUnit.SECONDS))
            assertEquals(OnboardingStatus.COMPLETED, a.load()!!.status)
        } finally {
            releaseDraft.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun reopenRejectsBothLateDraftAndLateCompletionFromOldSession() {
        val storage = Storage()
        val oldRepository = storage.repository()
        val old = oldRepository.loadOrStart()
        assertTrue(oldRepository.markCompleted(old))
        val currentRepository = storage.repository()
        val reopened = currentRepository.reopen()!!
        assertFalse(oldRepository.save(old))
        assertFalse(oldRepository.markCompleted(old))
        assertEquals(reopened, currentRepository.load())
        assertTrue(currentRepository.save(reopened.copy(targetPackageName = "example.current")))
    }

    @Test fun futureSchemaIsPreservedByLoadSaveAndReopen() {
        assertUnreadablePreserved("""{"schemaVersion":3,"status":"COMPLETED","future":"keep"}""", "unsupported_onboarding_schema")
    }

    @Test fun corruptJsonIsPreservedInsteadOfReinitialized() {
        assertUnreadablePreserved("""{"schemaVersion":2,"status":"COMPLE""", "onboarding_state_corrupt")
    }

    @Test fun failedCommitCannotBecomeCompletedThroughSharedPreferencesMemoryCache() {
        val storage = Storage()
        val first = storage.repository()
        val draft = first.loadOrStart()
        storage.write = { storage.raw = it; false } // Android commit can update memory before reporting disk failure.
        assertFalse(first.markCompleted(draft))
        val second = storage.repository()
        assertEquals(OnboardingStatus.IN_PROGRESS, second.load()!!.status)
        storage.write = { storage.raw = it; true }
        assertTrue(second.markCompleted(draft))
        assertEquals(OnboardingStatus.COMPLETED, first.load()!!.status)
    }

    @Test fun schemaOneRemainsReadableAndGetsSessionIdentityOnlyOnReopen() {
        val storage = Storage()
        storage.raw = """{"schemaVersion":1,"status":"IN_PROGRESS","step":"TARGET"}"""
        val repository = storage.repository()
        assertEquals(0L, repository.load()!!.sessionGeneration)
        assertTrue(repository.save(repository.load()!!))
        assertEquals(1L, repository.reopen()!!.sessionGeneration)
    }

    private fun assertUnreadablePreserved(raw: String, reason: String) {
        val storage = Storage().also { it.raw = raw }
        val repository = storage.repository()
        val state = repository.loadOrStart()
        assertEquals(OnboardingStatus.NEEDS_REPAIR, state.status)
        assertEquals(reason, state.recentErrorSummary)
        assertFalse(repository.save(OnboardingState()))
        assertFalse(repository.markCompleted(OnboardingState()))
        assertNull(repository.reopen())
        assertEquals(raw, storage.raw)
    }
}
