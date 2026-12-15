package com.liuml.apptimelimiter.security

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ParentQuotaRestorePolicyTest {
    @Test fun validHistoricalQuotasRemainUnchanged() {
        val expected = mapOf("2026-11-16" to 2, "2026-11-17" to 3)
        assertEquals(expected, ParentQuotaRestorePolicy.decode(JSONObject(expected).toString()))
    }
    @Test fun malformedQuotaDataNeverProducesPartialOrZeroQuotaSuccess() {
        listOf("{", "[]", "{\"2026-11-17\":-1}", "{\"2026-11-17\":2.5}",
            "{\"2026-11-17\":2147483648}", "{\"2026-11-17\":\"3\"}",
            "{\"2026-11-17\":3,\"invalid-date\":1}").forEach { raw ->
            assertThrows(Exception::class.java) { ParentQuotaRestorePolicy.decode(raw) }
        }
    }
    @Test fun restoreHonorsTheSame400DayCapacityAsWriters() {
        val start = java.time.LocalDate.of(2025, 1, 1)
        val values = (0..399).associate { start.plusDays(it.toLong()).toString() to 1 }
        assertEquals(values, ParentQuotaRestorePolicy.decode(JSONObject(values).toString()))
        assertThrows(IllegalArgumentException::class.java) {
            ParentQuotaRestorePolicy.decode(JSONObject(values + (start.plusDays(400).toString() to 1)).toString())
        }
    }
}
