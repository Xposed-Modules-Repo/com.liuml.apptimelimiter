package com.liuml.apptimelimiter.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A panel with neither provider rows nor legacy sentences must still render something, and that
 * something must be a module constant: the panel runs in the target process, where resolving a
 * module string id against the host's resources crashes the app (Resources$NotFoundException).
 */
class SessionPlanUsageFallbackTest {
    @Test
    fun bothLanguagesHaveAVisibleLine() {
        assertTrue(SessionPlanUsageFallback.text(english = false).isNotBlank())
        assertTrue(SessionPlanUsageFallback.text(english = true).isNotBlank())
        assertNotEquals(SessionPlanUsageFallback.text(false), SessionPlanUsageFallback.text(true))
    }

    @Test
    fun panelAndItsHostsNeverResolveModuleStringIds() {
        // Gradle runs unit tests with the module directory as the working directory, while a plain
        // IDE run may use the repository root; accept either, never a missing file.
        val sources = listOf(
            "src/main/java/com/liuml/apptimelimiter/ui/SessionPlanPanel.kt",
            "src/main/java/com/liuml/apptimelimiter/ui/LocalPlanPanelFactory.kt",
            "src/main/java/com/liuml/apptimelimiter/xposed/SessionPlanDialog.kt",
        ).map { relative ->
            listOf("", "app/").map { prefix -> File(prefix + relative) }.firstOrNull(File::exists)
                ?: throw AssertionError("source not found: $relative")
        }
        val forbidden = listOf("getString(R.string.", "R.string.", "resources.getString(", "context.getString(")
        sources.forEach { source ->
            val text = source.readText()
            forbidden.forEach { token ->
                assertFalse("${source.path} must not resolve module string ids ($token)", text.contains(token))
            }
        }
    }
}
