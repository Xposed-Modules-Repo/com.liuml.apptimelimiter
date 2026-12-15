package com.liuml.apptimelimiter.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Crash guard for the decision panel, which is inflated **inside the target application**.
 *
 * `UsageLineText.format` resolves the module APK's own string ids. In a target process the
 * `Resources` object belongs to the target app, so that lookup throws
 * `Resources$NotFoundException` and takes the host process down (Douyin died exactly this way
 * while the manager was alive). The fix is structural — the manager finishes the sentences and the
 * panel only renders text — but nothing stops a future edit from reintroducing a resource lookup
 * unless the source is scanned. That is what this guard is for.
 */
class TargetProcessResourceGuardTest {
    private val scopedRoots = listOf("src/main/java", "app/src/main/java")

    private val targetProcessFiles = listOf(
        "com/liuml/apptimelimiter/ui/SessionPlanPanel.kt",
        "com/liuml/apptimelimiter/ui/PreOpenPanelFactory.kt",
        "com/liuml/apptimelimiter/xposed/TargetPreOpenController.kt",
    )

    /** A resolution of module string ids; `Bundle.getString` is binder data and stays legal. */
    private val forbidden = listOf(
        Regex("""UsageLineText\.format\("""),
        Regex("""\busageResources\b"""),
        Regex("""\bresources\.getString\("""),
        Regex("""getString\(R\.string\."""),
    )

    private fun sourceRoot(): File = scopedRoots.map { File(it) }.firstOrNull { it.isDirectory }
        ?: error("cannot locate src/main/java from ${File(".").absolutePath}")

    @Test
    fun targetProcessPanelNeverResolvesModuleResources() {
        val root = sourceRoot()
        val offenders = targetProcessFiles.flatMap { relative ->
            val file = File(root, relative)
            if (!file.isFile) return@flatMap emptyList()
            file.readLines().withIndex().flatMap { (index, line) ->
                forbidden.filter { it.containsMatchIn(line) }
                    .map { "${file.path}:${index + 1}: ${line.trim()}" }
            }
        }
        assertTrue(
            "the target-process panel must render finished text, never resolve module strings: $offenders",
            offenders.isEmpty(),
        )
    }
}
