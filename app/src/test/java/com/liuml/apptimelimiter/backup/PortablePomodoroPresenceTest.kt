package com.liuml.apptimelimiter.backup

import com.liuml.apptimelimiter.core.PomodoroConfig
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-36: importing an older backup must not reset the pomodoro configuration.
 *
 * The writer used to put `global.pomodoro_config` unconditionally, and the codec filled missing
 * keys with `optInt(..., 25)`-style defaults, so importing a backup from before the timer existed
 * silently replaced a configured timer with 25/5/15/4. Presence is now remembered on the model and
 * the writer only writes the key when the document actually carried it.
 */
class PortablePomodoroPresenceTest {
    private val pomodoroKeys = listOf(
        "pomodoroFocusMinutes",
        "pomodoroShortBreakMinutes",
        "pomodoroLongBreakMinutes",
        "pomodoroLongBreakInterval",
        "pomodoroExcludedPackages",
    )

    private fun backup(settings: PortableGlobalSettings = PortableGlobalSettings()) =
        PortableBackupV1(1L, "test", 64, emptyList(), emptyList(), settings)

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    /**
     * A document written before the timer existed: encode, delete the five keys, re-seal the body
     * (decode accepts the hash of the body as written, see `PortableBackupCodec.decode`).
     */
    private fun legacyDocument(): String {
        val root = JSONObject(PortableBackupCodec.encode(backup()))
        val body = root.getJSONObject("body")
        val settings = body.getJSONObject("settings")
        pomodoroKeys.forEach { settings.remove(it) }
        root.put("body", body)
        root.put("sha256", sha256(body.toString()))
        val text = root.toString()
        // The document must still decode; otherwise the test would prove nothing about imports.
        PortableBackupCodec.decode(text)
        return text
    }

    @Test fun exportedDocumentCarriesEveryPomodoroField() {
        val text = PortableBackupCodec.encode(backup())
        val settings = JSONObject(text).getJSONObject("body").getJSONObject("settings")

        pomodoroKeys.forEach { key -> assertTrue("export must keep writing $key", settings.has(key)) }
        assertTrue(PortableBackupCodec.decode(text).settings.pomodoroFieldsPresent)
    }

    @Test fun legacyDocumentWithoutPomodoroFieldsIsMarkedAbsent() {
        val decoded = PortableBackupCodec.decode(legacyDocument())

        assertFalse(decoded.settings.pomodoroFieldsPresent)
        assertNull(
            "absent fields must not become a config the writer would apply",
            decoded.settings.pomodoroConfigOrNull(),
        )
    }

    @Test fun documentWithPomodoroFieldsKeepsItsConfiguredValues() {
        val configured = PortableGlobalSettings(
            pomodoroFocusMinutes = 45,
            pomodoroShortBreakMinutes = 8,
            pomodoroLongBreakMinutes = 20,
            pomodoroLongBreakInterval = 3,
            pomodoroExcludedPackages = setOf("com.example.game"),
        )

        val decoded = PortableBackupCodec.decode(PortableBackupCodec.encode(backup(configured)))

        assertTrue(decoded.settings.pomodoroFieldsPresent)
        assertEquals(
            PomodoroConfig(45, 8, 20, 3, setOf("com.example.game")),
            decoded.settings.pomodoroConfigOrNull(),
        )
    }

    @Test fun normalizeKeepsThePresenceFlagSoTheWriterStillSkips() {
        val normalized = PortableBackupPolicy.normalize(PortableBackupCodec.decode(legacyDocument()))

        assertFalse(normalized.settings.pomodoroFieldsPresent)
        assertNull(normalized.settings.pomodoroConfigOrNull())
    }

    @Test fun inMemoryDraftsAndExportsKeepTheDefaultPresent() {
        // Export paths and the settings dialog build models in memory; they always mean "carried".
        assertTrue(PortableGlobalSettings().pomodoroFieldsPresent)
        assertEquals(PomodoroConfig(), PortableGlobalSettings().pomodoroConfigOrNull())
    }

    @Test fun presenceIsNotSerializedSoItCannotLookLikeConfiguration() {
        val text = PortableBackupCodec.encode(backup())

        assertFalse(text.contains("pomodoroFieldsPresent"))
    }
}
