package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsThemeWriteBoundaryTest {
    private val original = SettingsTheme(AppThemeMode.LIGHT, AppThemeColor.GREEN)
    private val rejected = SettingsTheme(AppThemeMode.DARK, AppThemeColor.BLUE)
    private val newer = SettingsTheme(AppThemeMode.DARK, AppThemeColor.PURPLE)

    @Test fun cacheChangedAndWriteFailedUsesConfirmedPairOnEachActivityRecreation() {
        val boundary = SettingsThemeWriteBoundary()
        boundary.rejectedSave(original, rejected, original, rejected)
        assertEquals(original, boundary.visibleAuthority(rejected))
        assertEquals(original, boundary.visibleAuthority(rejected))
        // A new process has no retained rejection record.
        assertEquals(rejected, SettingsThemeWriteBoundary().visibleAuthority(rejected))
    }

    @Test fun rejectionBeforeTouchingCacheDoesNotHideALaterObservation() {
        val boundary = SettingsThemeWriteBoundary()
        boundary.rejectedSave(original, rejected, original, original)
        assertEquals(rejected, boundary.visibleAuthority(rejected))
    }

    @Test fun explicitSaveOrImportOfTheIdenticalPairSupersedesTheRejectedAttempt() {
        val boundary = SettingsThemeWriteBoundary()
        boundary.rejectedSave(original, rejected, original, rejected)
        assertEquals(original, boundary.visibleAuthority(rejected))
        boundary.confirmedChange()
        assertEquals(rejected, boundary.visibleAuthority(rejected))
    }

    @Test fun committedReceiptRemainsAfterCancellationDiscardsTheIoResult() {
        runBlocking {
            val order = SettingsThemeImportOrder()
            assertNull(order.state.value.lastCommit)
            val token = checkNotNull(order.tryBegin())
            assertFalse(order.canSaveSettings(0, 0))
            val committed = CompletableDeferred<Unit>()
            val releaseOldScreen = CompletableDeferred<Unit>()
            var oldScreenContinued = false
            val oldScreen = launch {
                withContext(Dispatchers.IO) {
                    order.publishCommit(token)
                    committed.complete(Unit)
                    releaseOldScreen.await()
                }
                oldScreenContinued = true
            }
            oldScreen.invokeOnCompletion { order.completeJob(token) }
            withTimeout(5_000) {
                committed.await()
                oldScreen.cancel()
                releaseOldScreen.complete(Unit)
                oldScreen.join()
            }
            assertFalse(oldScreenContinued)
            assertNotNull(order.state.value.lastCommit)
            assertFalse(order.canSaveSettings(0, 0))
            assertTrue(order.isPendingCommit(token))
            order.acknowledgeCommit(token)
            assertTrue(order.canSaveSettings(0, 0))
            // Acknowledgment keeps the effect key stable while its optional list refresh is in flight.
            assertEquals(token, order.state.value.lastCommit)
        }
    }

    @Test fun rejectedOrUndispatchedImportReleasesTheSettingsSaveWithoutConfirmingAnything() {
        val order = SettingsThemeImportOrder()
        assertTrue(order.canSaveSettings(0, 0))
        val failed = checkNotNull(order.tryBegin())
        assertFalse(order.canSaveSettings(0, 0))
        assertNull(order.tryBegin())
        order.completeJob(failed)
        assertTrue(order.canSaveSettings(0, 0))
        assertNull(order.state.value.lastCommit)
    }

    @Test fun dispatchedOldSaveCannotOverwriteTheImportAfterAcknowledgmentButNewDraftCanSave() {
        val order = SettingsThemeImportOrder()
        var revision = 0
        var cache = original
        fun dispatchedSave(renderedRevision: Int, request: SettingsTheme): () -> Unit = {
            if (order.canSaveSettings(renderedRevision, revision)) cache = request
        }
        val oldCallback = dispatchedSave(revision, original)
        val token = checkNotNull(order.tryBegin())
        cache = rejected
        order.publishCommit(token)
        revision++
        order.acknowledgeCommit(token)

        // Deliver the old click before the existing editor has recomposed.
        oldCallback()
        assertEquals("Import must survive the already-dispatched old callback", rejected, cache)
        dispatchedSave(revision, newer)()
        assertEquals("The newly rendered draft can save after import confirmation", newer, cache)
    }

    @Test fun twoSuccessfulImportsAndSettingsSavesCanOnlySettleInOrder() {
        val order = SettingsThemeImportOrder()
        var cache = original
        fun save(request: SettingsTheme, reportedSuccess: Boolean): Boolean {
            if (!order.canSaveSettings(0, 0)) return false
            cache = request
            return reportedSuccess
        }
        val first = checkNotNull(order.tryBegin())
        cache = rejected
        order.publishCommit(first)
        assertFalse(save(newer, reportedSuccess = false))
        assertEquals("A rejected save must never reach the cache during a committed import", rejected, cache)
        assertNull(order.tryBegin())
        val confirmedImport = cache
        order.acknowledgeCommit(first)
        assertTrue(save(newer, reportedSuccess = true))
        assertEquals(rejected, confirmedImport)
        assertEquals(newer, cache)
        assertFalse(order.isPendingCommit(first))
        val second = checkNotNull(order.tryBegin())
        order.completeJob(first)
        order.acknowledgeCommit(first)
        order.publishCommit(first)
        assertFalse(order.canSaveSettings(0, 0))
        assertEquals(first, order.state.value.lastCommit)
        order.publishCommit(second)
        assertFalse(order.canSaveSettings(0, 0))
        order.acknowledgeCommit(second)
        assertTrue(order.canSaveSettings(0, 0))
        assertEquals(second, order.state.value.lastCommit)
    }

    @Test fun observingADifferentPairDropsTheOldRejection() {
        val boundary = SettingsThemeWriteBoundary()
        boundary.rejectedSave(original, rejected, original, rejected)
        assertEquals(newer, boundary.visibleAuthority(newer))
        assertEquals(rejected, boundary.visibleAuthority(rejected))
    }

    @Test fun repeatedRejectionKeepsTheGuardOnlyForTheActualFailedCachedPair() {
        val boundary = SettingsThemeWriteBoundary()
        boundary.rejectedSave(original, rejected, original, rejected)
        boundary.rejectedSave(original, newer, rejected, rejected)
        assertEquals(original, boundary.visibleAuthority(rejected))
        boundary.rejectedSave(original, newer, rejected, newer)
        assertEquals(original, boundary.visibleAuthority(newer))
        assertEquals(rejected, boundary.visibleAuthority(rejected))
    }
}
