package com.liuml.apptimelimiter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.ipc.PomodoroSnapshotCodec
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.security.ManagerControlDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PomodoroRuleProviderInstrumentedTest {
    @Test
    fun corruptPomodoroStateKeepsOrdinaryResponseAndOmitsUnknownSnapshot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(AuthorityStartup.awaitReady(context))
        val prefs = ManagerControlDatabase.get(context).preferences("pomodoro_runtime_v1")
        val previous = prefs.getString("state", null)
        fun getRule() = requireNotNull(context.contentResolver.call(
            RuleContract.CONTENT_URI, RuleContract.METHOD_GET_RULE, context.packageName, null,
        ))
        try {
            check(prefs.edit().remove("state").commit())
            val inactive = getRule()
            assertTrue(inactive.getBoolean(RuleContract.KEY_OK))
            val snapshot = PomodoroSnapshotCodec.decode(
                inactive.getString(RuleContract.KEY_POMODORO_SNAPSHOT), context.packageName,
            )
            assertFalse(requireNotNull(snapshot).active)

            check(prefs.edit().putString("state", "{corrupt").commit())
            val unknown = getRule()
            assertTrue(unknown.getBoolean(RuleContract.KEY_OK))
            assertTrue(unknown.containsKey(RuleContract.KEY_DAILY_LIMIT_SECONDS))
            assertEquals(
                inactive.getLong(RuleContract.KEY_DAILY_LIMIT_SECONDS),
                unknown.getLong(RuleContract.KEY_DAILY_LIMIT_SECONDS),
            )
            assertFalse(unknown.containsKey(RuleContract.KEY_POMODORO_SNAPSHOT))
            assertFalse(unknown.getBoolean(RuleContract.KEY_POMODORO_BLOCKED))
        } finally {
            check(prefs.edit().putString("state", previous).commit())
        }
    }
}
