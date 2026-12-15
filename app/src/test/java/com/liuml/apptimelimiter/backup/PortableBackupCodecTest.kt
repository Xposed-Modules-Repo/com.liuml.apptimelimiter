package com.liuml.apptimelimiter.backup

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortableBackupCodecTest {
    @Test fun reductionAndPauseProgressRoundTripWithoutUsageOrReminderRecords() {
        val today = java.time.LocalDate.now()
        val p = com.liuml.apptimelimiter.core.DailyReductionPolicy.create(7200, 1800, 300, 3, today, 9000, today)
            .copy(pauses = setOf(com.liuml.apptimelimiter.core.ReductionPause.MANUAL))
        val backup = sampleBackup().copy(rules = listOf(AppRule("com.example.reader", dailyEnabled = true,
            dailyReductionPlan = p, allowOrdinaryExtension = false)))
        val text = PortableBackupCodec.encode(backup)
        val decoded = PortableBackupCodec.decode(text)
        assertEquals(p, decoded.rules.single().dailyReductionPlan)
        assertFalse(decoded.rules.single().allowOrdinaryExtension)
        assertFalse(text.contains("runtime.reduction.reminder"))
        val old = PortableBackupCodec.encode(sampleBackup())
        assertFalse(old.contains("dailyReductionPlan"))
        assertFalse(old.contains("allowOrdinaryExtension"))
        assertTrue(PortableBackupCodec.decode(old).rules.all { it.dailyReductionPlan == null && it.allowOrdinaryExtension })
    }
    @Test
    fun roundTripPreservesPortableConfiguration() {
        val source = sampleBackup()

        val encoded = PortableBackupCodec.encode(source)
        val decoded = PortableBackupCodec.decode(encoded)

        assertEquals(PortableBackupPolicy.normalize(source), decoded)
        assertFalse(encoded.contains("verifier", ignoreCase = true))
        assertFalse(encoded.contains("salt", ignoreCase = true))
        assertFalse(encoded.contains("heartbeat", ignoreCase = true))
        assertFalse(encoded.contains("protectionMode", ignoreCase = true))
        assertFalse(encoded.contains("phaseEndElapsed", ignoreCase = true))
        assertFalse(encoded.contains("runId", ignoreCase = true))
        assertFalse(encoded.contains("pomodoro_runtime", ignoreCase = true))
    }

    @Test
    fun legacyExtensionLimitsAreMigratedAfterChecksumVerification() {
        val root = org.json.JSONObject(PortableBackupCodec.encode(sampleBackup()))
        val body = root.getJSONObject("body")
        body.getJSONObject("settings")
            .put("extensionSeconds", 721L)
            .put("extensionDailyLimit", 50)
            .put("extensionSessionLimit", 10)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(body.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        root.put("sha256", digest)

        val decoded = PortableBackupCodec.decode(root.toString())

        assertEquals(721L, decoded.settings.extensionSeconds)
        assertEquals(10, decoded.settings.extensionDailyLimit)
        assertEquals(1, decoded.settings.extensionSessionLimit)
        val newBackup = decoded.copy(settings = decoded.settings.copy(
            extensionSeconds = 1800L,
            extensionDailyLimit = 3,
        ))
        assertEquals(newBackup, PortableBackupCodec.decode(PortableBackupCodec.encode(newBackup)))
    }

    @Test
    fun missingPomodoroFieldsInLegacyBackupUseProductDefaults() {
        val root = org.json.JSONObject(PortableBackupCodec.encode(sampleBackup()))
        val body = root.getJSONObject("body")
        val settings = body.getJSONObject("settings")
        listOf("pomodoroFocusMinutes", "pomodoroShortBreakMinutes", "pomodoroLongBreakMinutes",
            "pomodoroLongBreakInterval", "pomodoroExcludedPackages").forEach(settings::remove)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(body.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        root.put("sha256", digest)
        val decoded = PortableBackupCodec.decode(root.toString())
        assertEquals(25, decoded.settings.pomodoroFocusMinutes)
        assertEquals(5, decoded.settings.pomodoroShortBreakMinutes)
        assertEquals(15, decoded.settings.pomodoroLongBreakMinutes)
        assertEquals(4, decoded.settings.pomodoroLongBreakInterval)
        assertTrue(decoded.settings.pomodoroExcludedPackages.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun modifiedBodyFailsIntegrityCheck() {
        val encoded = PortableBackupCodec.encode(sampleBackup())
            .replace("0.11.13", "0.11.99")

        PortableBackupCodec.decode(encoded)
    }

    @Test
    fun preservesPersonalRuleInsideGroupForSuspension() {
        val backup = sampleBackup().copy(
            rules = listOf(AppRule("com.example.reader", sessionPlanningEnabled = true)),
            groups = listOf(
                AppGroup(
                    id = "reading",
                    name = "Reading",
                    packageNames = setOf("com.example.reader"),
                ),
            ),
        )

        assertTrue(
            PortableBackupPolicy.validate(backup, "com.liuml.apptimelimiter") is
                PortableBackupValidationResult.Valid,
        )
    }

    private fun sampleBackup() = PortableBackupV1(
        createdAtMillis = 1_700_000_000_000L,
        sourceVersionName = "0.11.13",
        sourceVersionCode = 52,
        rules = listOf(
            AppRule(
                packageName = "com.example.video",
                enabled = true,
                dailyEnabled = true,
                dailyLimitSeconds = 3_600L,
            ),
        ),
        groups = listOf(
            AppGroup(
                id = "social",
                name = "Social",
                packageNames = setOf("com.example.chat"),
            ),
        ),
        settings = PortableGlobalSettings(customTimeQuotes = listOf("Use time well")),
    )
}
