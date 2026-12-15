package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CooldownIdentityShapeTest {
    @Test
    fun `app identity accepts its versioned legacy spelling`() {
        assertTrue(CooldownIdentityShape.isVersionedPair("app:300000", "app:1794984562805:300000"))
    }

    @Test
    fun `grouped identity has three segments and accepts its versioned legacy spelling`() {
        assertTrue(
            CooldownIdentityShape.isVersionedPair(
                "group-fallback:group-1:300000",
                "group-fallback:group-1:1794984562805:300000",
            ),
        )
    }

    @Test
    fun `grouped identity is not mistaken for the app shape`() {
        assertFalse(CooldownIdentityShape.isVersionedPair("group-fallback:group-1:300000", "app:9:300000"))
    }

    @Test
    fun `pair with a different duration is not a migration pair`() {
        assertFalse(CooldownIdentityShape.isVersionedPair("app:300000", "app:1794984562805:600000"))
    }

    @Test
    fun `identical ids and unknown prefixes are ignored`() {
        assertFalse(CooldownIdentityShape.isVersionedPair("app:300000", "app:300000"))
        assertFalse(CooldownIdentityShape.isVersionedPair("device:300000", "device:9:300000"))
    }
}
