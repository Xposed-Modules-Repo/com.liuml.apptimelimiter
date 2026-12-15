package com.liuml.apptimelimiter.diagnostics

import java.io.File
import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticFailureRecoveryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val tasks = mutableListOf<() -> Unit>()
    private val state = DiagnosticStorageState()
    private var enabled = true
    private var settingsReads = 0
    private var fileLookups = 0
    private val log get() = File(temporary.root, "diagnostics.log")
    private val exports get() = File(temporary.root, "feedback")
    private fun store(executor: ((() -> Unit) -> Unit) = { tasks += it }) = DiagnosticFileStore(
        { fileLookups++; log }, { exports }, { settingsReads++; enabled }, executor, state,
    )
    private fun drain() { while (tasks.isNotEmpty()) tasks.removeAt(0)() }

    @Test fun appendDefersBothSettingsAndFileAccessAndHonorsDisabledSwitch() {
        val storage = store()
        storage.append { "private_package\n" }
        assertEquals(0, settingsReads)
        assertEquals(0, fileLookups)
        enabled = false
        drain()
        assertFalse(log.exists())
        enabled = true
        storage.append { "allowed\n" }; drain()
        assertEquals("allowed\n", log.readText())
    }

    @Test fun disabledSwitchAlsoPreventsStructuredWork() {
        var records = 0
        val storage = store()
        storage.enqueueAuthorized { records++ }
        enabled = false
        drain()
        assertEquals(0, records)
    }

    @Test fun clearDeletesFeedbackAndRevokesQueuedTextAndTimelineWritesAcrossInstances() {
        val a = store(); val b = store()
        a.append { "old_secret_marker\n" }; drain()
        val exported = a.export { "header\n" to "events\n" }
        var timelineWrites = 0
        var clears = 0
        a.append { "late_old_marker\n" }
        a.enqueueAuthorized { timelineWrites++ }
        b.clear { clears++ }
        drain()
        assertFalse(exported.exists())
        assertEquals("", log.readText())
        assertEquals(0, timelineWrites)
        assertEquals(1, clears)
        b.append { "after_clear\n" }; drain()
        assertEquals("after_clear\n", log.readText())
    }

    @Test fun clearDuringExportCannotRecreateOldExport() {
        val storage = store()
        try {
            storage.export {
                storage.clear {}
                "old header" to "old events"
            }
            fail("An export prepared before clear must be rejected")
        } catch (expected: IllegalStateException) {
            assertEquals("diagnostics_cleared_during_export", expected.message)
        }
        assertTrue(exports.listFiles().isNullOrEmpty())
    }

    @Test fun feedbackFilesAreImmutableAndCountBounded() {
        val storage = store()
        val first = storage.export { "first" to "" }
        val second = storage.export { "second" to "" }
        assertNotEquals(first, second)
        assertEquals("first", first.readText())
        repeat(8) { storage.export { "export-$it" to "" } }
        assertEquals(4, exports.listFiles()!!.size)
    }

    @Test fun queueRejectionAndWorkerFailureDoNotEscapeOrPreventNextWrite() {
        store { throw RejectedExecutionException() }.append { "rejected" }
        val storage = store()
        storage.enqueueAuthorized { error("database_full") }
        storage.append { "recovered\n" }
        drain()
        assertEquals("recovered\n", log.readText())
    }

    @Test fun longMultibyteLinesStayWithinActualByteCap() {
        val storage = store { it() }
        repeat(200) { storage.append { "测".repeat(2048) + "\n" } }
        assertTrue(log.length() <= 256L * 1024L)
        assertTrue(log.readText().endsWith("\n"))
    }
}
