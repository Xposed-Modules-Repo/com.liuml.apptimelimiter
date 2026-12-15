package com.liuml.apptimelimiter.migration

import org.junit.Assert.*
import org.junit.Test

class MigrationWriteBoundaryTest {
    private fun payload(rules: Map<String, *>) = MigrationPayload(1L, "migration", 52, 1L, rules, emptyMap<String, Any>(), emptyMap<String, Any>())
    @Test fun oversizedValueIsRejectedBeforeCapsuleReplacement() {
        assertEquals("migration_value_too_long", assertThrows(IllegalArgumentException::class.java) {
            MigrationPayloadCodec.encode(payload(mapOf("value" to "x".repeat(65537))))
        }.message)
    }
    @Test fun oversizedSetAndUnknownTypeAreNotSilentlyTruncated() {
        assertThrows(IllegalArgumentException::class.java) { PreferenceMapCodec.encode(mapOf("set" to (0..2000).map(Int::toString).toSet())) }
        assertThrows(IllegalArgumentException::class.java) { PreferenceMapCodec.encode(mapOf("set" to setOf("string", 1))) }
        assertThrows(IllegalStateException::class.java) { PreferenceMapCodec.encode(mapOf("unsupported" to listOf(1))) }
    }
    @Test fun largePayloadFailsBeforeReplacingTheLastUsableCapsule() {
        val values = (0..69).associate { "key$it" to "x".repeat(65536) }
        assertEquals("migration_payload_too_large", assertThrows(IllegalArgumentException::class.java) {
            MigrationPayloadCodec.encode(payload(values))
        }.message)
    }
}
