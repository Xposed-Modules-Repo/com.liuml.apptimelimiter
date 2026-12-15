package com.liuml.apptimelimiter.update

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure subscription/selection contracts; no Context, network, Handler or download is used. */
class UpdateServiceBoundaryTest {
    @Test
    fun completionCallbackCanSubscribeToANewFlight() {
        val requests = SingleFlightCallbacks<String>()
        val results = mutableListOf<String>()
        assertTrue(requests.join { first ->
            results += first
            assertTrue(requests.join { results += it })
        })

        requests.drain().forEach { it("network_error") }
        assertTrue(requests.isRunning())
        assertEquals(listOf("network_error"), results)
        requests.drain().forEach { it("retry_success") }
        assertEquals(listOf("network_error", "retry_success"), results)
        assertFalse(requests.isRunning())
    }

    @Test
    fun delayedOldDeliveryCannotConsumeNewSubscribers() {
        val requests = SingleFlightCallbacks<String>()
        val oldResults = mutableListOf<String>()
        val newResults = mutableListOf<String>()
        assertTrue(requests.join { oldResults += it })
        val completed = requests.drain()
        assertTrue(requests.join { newResults += it })
        assertFalse(requests.join { newResults += it })

        completed.forEach { it("old") }
        assertEquals(listOf("old"), oldResults)
        assertTrue(newResults.isEmpty())
        assertTrue(requests.isRunning())
        requests.drain().forEach { it("new") }
        assertEquals(listOf("new", "new"), newResults)
        assertTrue(requests.drain().isEmpty())
    }

    @Test
    fun concurrentJoiningAndDrainingNeitherLosesNorDuplicatesSubscribers() {
        val requests = SingleFlightCallbacks<Unit>()
        val delivered = AtomicIntegerArray(200)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(5)
        try {
            val producers = (0 until 4).map { worker ->
                pool.submit {
                    check(start.await(5, TimeUnit.SECONDS))
                    repeat(50) { index ->
                        val id = worker * 50 + index
                        requests.join { delivered.incrementAndGet(id) }
                    }
                }
            }
            val consumer = pool.submit {
                check(start.await(5, TimeUnit.SECONDS))
                repeat(200) { requests.drain().forEach { it(Unit) } }
            }
            start.countDown()
            producers.forEach { it.get(5, TimeUnit.SECONDS) }
            consumer.get(5, TimeUnit.SECONDS)
            requests.drain().forEach { it(Unit) }
            repeat(delivered.length()) { assertEquals("subscriber $it", 1, delivered.get(it)) }
            assertFalse(requests.isRunning())
        } finally {
            start.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun officialAssetRejectsAuthorityAndRepositoryPrefixConfusion() {
        val path = "/Xposed-Modules-Repo/com.liuml.apptimelimiter/releases/download/64-0.11.25/app.apk"
        assertTrue(isTrustedReleaseAssetUrl("https://github.com:443$path"))
        listOf(
            "https://user@github.com$path",
            "https://github.com:444$path",
            "https://github.com.evil.example$path",
            "https://github.com@evil.example$path",
            "https://evil.example@github.com$path",
            "//github.com$path",
            "https://github.com${path.replace("apptimelimiter/", "apptimelimiter-copy/")}",
            "https://github.com${path.replace("/download/", "/downloads/")}",
        ).forEach { assertFalse(it, isTrustedReleaseAssetUrl(it)) }
    }

    @Test
    fun releaseCodeControlsMigrationUpgradeAndRejectsSemanticNameDowngrade() {
        assertTrue(isVersionNewer("64-0.11.25", "0.11.13", 52))
        assertFalse(isVersionNewer("52-0.11.13", "0.11.25", 64))
        assertFalse(isVersionNewer("63-99.0.0", "0.11.25", 64))
        assertFalse(isVersionNewer("64-0.11.26", "0.11.25", 64))
        assertTrue(isVersionNewer("65-0.11.25", "0.11.25", 64))
    }

    @Test
    fun concurrentClaimsAllowOneCheckPerEntryAndAnotherForTheNextEntry() {
        val entry = MainEntryUpdatePolicy.nextEntry()
        val winners = AtomicInteger()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = (0 until 40).map {
                pool.submit { if (MainEntryUpdatePolicy.claim(entry)) winners.incrementAndGet() }
            }
            jobs.forEach { it.get(5, TimeUnit.SECONDS) }
            assertTrue(MainEntryUpdatePolicy.isKnown(entry))
            assertEquals(1, winners.get())
            val next = MainEntryUpdatePolicy.nextEntry()
            assertTrue(MainEntryUpdatePolicy.claim(next))
            assertFalse(MainEntryUpdatePolicy.claim(entry))
            assertFalse(MainEntryUpdatePolicy.claim(next))
        } finally {
            pool.shutdownNow()
        }
    }
}
