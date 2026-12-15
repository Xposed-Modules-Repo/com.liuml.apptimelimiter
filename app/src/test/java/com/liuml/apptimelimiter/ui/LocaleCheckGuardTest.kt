package com.liuml.apptimelimiter.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * REV-C3 / A-28 drift guard. The old ad-hoc check
 * `configuration.locales[0].language == "en"` ignores the appearance setting and disagrees with
 * `!= "zh"` for every third language, so no new one may appear in the manager UI. Reading the
 * system locale directly is still allowed outside these files (Hook and overlay code has no
 * repository access), which is why the scan is scoped instead of repository-wide.
 */
class LocaleCheckGuardTest {
    private val scopedRoots = listOf("src/main/java", "app/src/main/java")

    private val scopedFiles = listOf(
        "com/liuml/apptimelimiter/MainActivity.kt",
        "com/liuml/apptimelimiter/ui",
        "com/liuml/apptimelimiter/HookReloadControls.kt",
        "com/liuml/apptimelimiter/SettingsPageShell.kt",
        "com/liuml/apptimelimiter/PomodoroScreen.kt",
        "com/liuml/apptimelimiter/OnboardingScreen.kt",
        "com/liuml/apptimelimiter/LocalPlanActivity.kt",
        "com/liuml/apptimelimiter/PreOpenDecisionActivity.kt",
        "com/liuml/apptimelimiter/FocusBlockActivity.kt",
        "com/liuml/apptimelimiter/security/BiometricRecoveryManager.kt",
    )

    private fun sourceRoot(): File = scopedRoots.map { File(it) }.firstOrNull { it.isDirectory }
        ?: error("cannot locate src/main/java from ${File(".").absolutePath}")

    private fun ktFiles(relative: String): List<File> {
        val target = File(sourceRoot(), relative)
        return when {
            target.isDirectory -> target.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            target.isFile -> listOf(target)
            else -> emptyList()
        }
    }

    @Test
    fun managerUiNeverDerivesTheLanguageFromTheRawLocaleList() {
        val suspicious = Regex("""configuration\.locales\[0]""")
        val offenders = scopedFiles.flatMap(::ktFiles).flatMap { file ->
            file.readLines().withIndex()
                .filter { (_, line) -> suspicious.containsMatchIn(line) }
                .map { (index, line) -> "${file.path}:${index + 1}: ${line.trim()}" }
        }
        assertTrue(
            "locale checks must go through UiLanguage/AppLocaleController: $offenders",
            offenders.isEmpty(),
        )
    }
}
