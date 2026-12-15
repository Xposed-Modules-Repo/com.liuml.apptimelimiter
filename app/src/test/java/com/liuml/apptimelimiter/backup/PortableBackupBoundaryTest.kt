package com.liuml.apptimelimiter.backup

import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.ScheduleWindow
import com.liuml.apptimelimiter.data.ScheduleCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PortableBackupBoundaryTest {
    private fun windows(count: Int) = List(count) { ScheduleWindow(setOf(1, 2, 3, 4, 5, 6, 7), it * 2, it * 2 + 1) }
    private fun backup() = PortableBackupV1(1, "test", 64,
        listOf(AppRule("test.reader", scheduleEnabled = true, scheduleWindows = windows(ScheduleCodec.MAX_WINDOWS))),
        emptyList(), PortableGlobalSettings())

    @Test fun maximumSupportedWindowsRoundTripWithoutTruncation() {
        val source = backup()
        assertEquals(source, PortableBackupCodec.decode(PortableBackupCodec.encode(source)))
        assertEquals(ScheduleCodec.MAX_WINDOWS, ScheduleCodec.decode(ScheduleCodec.encode(source.rules.single().scheduleWindows)).size)
    }
    @Test fun excessRuleAndGroupWindowsAreRejectedBeforeEncoding() {
        val excess = windows(ScheduleCodec.MAX_WINDOWS + 1)
        val variants = listOf(backup().copy(rules = listOf(backup().rules.single().copy(scheduleWindows = excess))),
            backup().copy(groups = listOf(AppGroup("group", "Group", scheduleWindows = excess))))
        variants.forEach {
            assertTrue(PortableBackupPolicy.validate(it, "manager.app") is PortableBackupValidationResult.Invalid)
            assertThrows(IllegalArgumentException::class.java) { PortableBackupCodec.encode(it) }
        }
    }
    @Test fun legacyChecksumDoesNotPermitAnExcessWindow() {
        val root = JSONObject(PortableBackupCodec.encode(backup()))
        val body = root.getJSONObject("body")
        val windows = body.getJSONArray("rules").getJSONObject(0).getJSONArray("scheduleWindows")
        windows.put(JSONObject().put("days", JSONArray(listOf(1))).put("startMinute", 800).put("endMinute", 801))
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(body.toString().toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        root.put("sha256", hash)
        assertThrows(IllegalArgumentException::class.java) { PortableBackupCodec.decode(root.toString()) }
    }
    @Test fun largeOtherwiseValidConfigurationCannotProduceUnreadableBackup() {
        val source = backup().copy(rules = List(1000) { backup().rules.single().copy(packageName = "test.reader$it") })
        assertTrue(PortableBackupPolicy.validate(source, "manager.app") is PortableBackupValidationResult.Valid)
        assertEquals("backup_too_large", assertThrows(IllegalArgumentException::class.java) { PortableBackupCodec.encode(source) }.message)
    }
    @Test fun byteBudgetCountsUtf8RatherThanCharacters() {
        assertEquals("backup_too_large", assertThrows(IllegalArgumentException::class.java) {
            PortableBackupCodec.decode("中".repeat(PortableBackupPolicy.MAX_BACKUP_BYTES / 3 + 1))
        }.message)
    }
}
