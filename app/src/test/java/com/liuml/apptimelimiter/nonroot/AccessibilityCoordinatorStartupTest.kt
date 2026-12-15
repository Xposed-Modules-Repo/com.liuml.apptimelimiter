package com.liuml.apptimelimiter.nonroot

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityCoordinatorStartupTest {
    @Test fun boundServiceStartsWhenAuthorityEventuallyBecomesReady() = runBlocking {
        val authority = MutableStateFlow(false)
        var starts = 0
        val startup = AccessibilityCoordinatorStartup(this, authority) { starts++ }
        startup.start()
        yield()
        assertEquals(0, starts)
        authority.value = true
        yield()
        assertEquals(1, starts)
        authority.value = false
        yield()
        authority.value = true
        yield()
        assertEquals(1, starts)
    }

    @Test fun disconnectedServiceCannotStartFromLateAuthoritySignal() = runBlocking {
        val authority = MutableStateFlow(false)
        var starts = 0
        val startup = AccessibilityCoordinatorStartup(this, authority) { starts++ }
        startup.start()
        yield()
        startup.stop()
        authority.value = true
        yield()
        assertEquals(0, starts)
        startup.start()
        yield()
        assertEquals(1, starts)
    }
}
