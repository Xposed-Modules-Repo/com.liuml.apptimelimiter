package com.liuml.apptimelimiter.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class SharedExtensionWriteGateTest {
    private val identity = SharedExtensionIdentity("a.target", "234-20-7", "quota", "round", "4|9|1", 2115, "handoff")

    @Test fun pauseBetweenSuccessfulCheckAndCommitAdmissionPreventsAnyWrite() {
        val proof = SharedExtensionPageProof(identity, "page", { true })
        val checked = CountDownLatch(1)
        val continueToCommit = CountDownLatch(1)
        val writes = AtomicInteger()
        val work = FutureTask {
            assertTrue(proof.authorizes(identity.packageName, identity.processSession, identity.incident,
                identity.round, identity.authorityIdentity))
            checked.countDown()
            assertTrue(continueToCommit.await(5, SECONDS))
            assertThrows(SharedExtensionRejected::class.java) { proof.commitIfPresented { writes.incrementAndGet(); true } }
        }
        Thread(work, "extension-writer-before-admission").start()
        try {
            assertTrue(checked.await(5, SECONDS))
            proof.revoke()
        } finally {
            continueToCommit.countDown()
        }
        assertEquals("manager_presentation_changed", work.get(5, SECONDS).reason)
        assertEquals(0, writes.get())
    }

    @Test fun admittedCommitMayFinishAfterPauseAndRevocationDoesNotWaitForTheWrite() {
        val proof = SharedExtensionPageProof(identity, "page", { true })
        val enteredStore = CountDownLatch(1)
        val allowDisk = CountDownLatch(1)
        val writes = AtomicInteger()
        val work = FutureTask {
            proof.commitIfPresented {
                enteredStore.countDown()
                assertTrue(allowDisk.await(5, SECONDS))
                writes.incrementAndGet()
                true
            }
        }
        Thread(work, "extension-writer-during-commit").start()
        try {
            assertTrue(enteredStore.await(5, SECONDS))
            val pause = FutureTask { proof.revoke() }
            Thread(pause, "extension-page-pause").start()
            pause.get(2, SECONDS)
            assertFalse(work.isDone)
            assertFalse(proof.isLive())
            assertThrows(SharedExtensionRejected::class.java) { proof.commitIfPresented { writes.incrementAndGet(); true } }
            assertEquals(0, writes.get())
        } finally {
            allowDisk.countDown()
        }
        assertTrue(work.get(5, SECONDS))
        assertEquals(1, writes.get())
        assertFalse(proof.isLive())
    }

    @Test fun completingACommitWithoutRevocationKeepsThePageUsable() {
        val proof = SharedExtensionPageProof(identity, "page", { true })
        assertFalse(proof.commitIfPresented { false })
        assertTrue(proof.commitIfPresented { true })
        assertTrue(proof.isLive())
    }
}
