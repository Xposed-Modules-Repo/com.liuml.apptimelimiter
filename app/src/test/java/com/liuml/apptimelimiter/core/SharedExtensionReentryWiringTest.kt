package com.liuml.apptimelimiter.core

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedExtensionReentryWiringTest {
    private fun readProduction(relativePath: String): String {
        val packagePath = "src/main/java/com/liuml/apptimelimiter/$relativePath"
        return sequenceOf(File("app/$packagePath"), File(packagePath)).first(File::isFile).readText()
    }

    @Test fun sameTaskResumeDuringTheRestrictionHandoffDoesNotUnconditionallyDiscardItsDeparture() {
        val hook = readProduction("xposed/AppTimeLimitHook.kt")
        val sync = hook.substringAfter("private fun syncGroupPerLaunchSession(")
            .substringBefore("private fun staleGroupResponse(")
        // The captured sequence goes through a second ENTER between standalone launch and final LEAVE.
        assertFalse("ENTER cleared the accepted restriction before seeing authority's receipt",
            Regex("""if \(action == SharedGroupSessionAction\.ENTER\) \{\s*sharedExtensionDeparture = null""")
                .containsMatchIn(sync))
        assertTrue(hook.contains("sameTaskHandoffResume = resumedDuringHandoff && previousActivity === activity"))
        assertTrue(sync.indexOf("getBoolean(RuleContract.KEY_OK, false)") < sync.indexOf(".survivesSameOwnerEnter("))
        assertTrue(sync.contains("RuleContract.KEY_GROUP_SESSION_SAME_OWNER_ENTER"))
    }
}