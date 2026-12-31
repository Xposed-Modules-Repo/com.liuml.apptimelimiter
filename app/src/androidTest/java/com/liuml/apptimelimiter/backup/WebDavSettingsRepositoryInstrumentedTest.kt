package com.liuml.apptimelimiter.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WebDavSettingsRepositoryInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test_webdav_settings_${UUID.randomUUID()}"
    private val prefs = base.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
    }

    @After
    fun removeFixture() {
        base.deleteSharedPreferences(name)
    }

    @Test
    fun unreadableExistingCredentialsFailWithoutReplacingTheStoredSettings() {
        val repository = WebDavSettingsRepository(context)
        assertEquals(SavedWebDavConfig(), repository.load())
        check(prefs.edit().putString("encrypted_credentials", "YQ==").putBoolean("auto_sync", true).commit())
        val before = prefs.all

        repeat(2) {
            val failure = runCatching { repository.load() }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals("webdav_credentials_unavailable", failure?.message)
            assertEquals(before, prefs.all)
        }
    }
}
