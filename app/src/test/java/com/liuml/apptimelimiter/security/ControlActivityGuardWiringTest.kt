package com.liuml.apptimelimiter.security

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-SEC-1 的静态守卫。
 *
 * 这些页面绝不能改成 `exported=false` 或加 signature 级权限（Hook 在目标应用进程里拉起，
 * 那样会直接打死限制页），所以“任何应用都能拉起”这个洞只能靠每页 `onCreate` 里的闸门堵住。
 * 一旦有人新增页面、或把闸门挪到渲染之后，这个测试就红。
 */
class ControlActivityGuardWiringTest {

    private val scopedRoots = listOf("src/main/java", "app/src/main/java")

    private val guardedActivities = listOf(
        "LimitBlockActivity",
        "PreOpenDecisionActivity",
        "FocusBlockActivity",
        "LocalPlanActivity",
        "ParentUnlockActivity",
        "ParentAuthBootstrapActivity",
    )

    /** 闸门之后才能出现的“开始干活”调用；闸门若排在其后就没有保护作用。 */
    private val workMarkers = listOf(
        "setContentView(",
        "initializePage(",
        "buildContent(",
        "readIntent(",
        "bootstrap.start(",
        "session.start(",
        "parseTarget(",
    )

    private fun sourceRoot(): File = scopedRoots.map { File(it) }.firstOrNull { it.isDirectory }
        ?: scopedRoots.map { File(repoRoot(), it) }.firstOrNull { it.isDirectory }
        ?: error("cannot locate src/main/java from ${File(".").absolutePath}")

    /**
     * 仓库根：从 JVM 工作目录和本文件路径各自向上找同时含 `settings.gradle.kts` 与 `app/src/main` 的目录。
     * 只按 `File(".")` 猜会在「CWD 是模块目录 / 子目录」时失效（Gradle 的 user.dir 不稳定）。
     */
    private fun repoRoot(): File {
        val starts = listOf(File(".").absoluteFile, File(javaClass.protectionDomain.codeSource.location.toURI()))
        return starts.asSequence()
            .flatMap { start -> generateSequence(start) { it.parentFile } }
            .distinct()
            .firstOrNull { dir ->
                File(dir, "settings.gradle.kts").isFile && File(dir, "app/src/main").isDirectory
            }
            ?: error("cannot locate repository root from ${File(".").absolutePath}")
    }

    private fun activityFile(name: String): File =
        File(sourceRoot(), "com/liuml/apptimelimiter/$name.kt")

    @Test
    fun everyControlActivityAsksTheGuardBeforeItDoesAnything() {
        val offenders = guardedActivities.mapNotNull { name ->
            val file = activityFile(name)
            if (!file.isFile) return@mapNotNull "$name: missing source file"
            val lines = file.readLines()
            val onCreateAt = lines.indexOfFirst { it.contains("override fun onCreate(savedInstanceState: Bundle?)") }
            if (onCreateAt < 0) return@mapNotNull "$name: no onCreate"
            val guardAt = (onCreateAt until lines.size).firstOrNull {
                lines[it].contains("ControlActivityGuard.admit(")
            } ?: return@mapNotNull "$name: onCreate never calls ControlActivityGuard.admit"
            val workAt = (onCreateAt until lines.size).firstOrNull { index ->
                workMarkers.any { marker -> lines[index].contains(marker) }
            } ?: return@mapNotNull null
            if (guardAt > workAt) {
                "$name: guard at line ${guardAt + 1} runs after work at line ${workAt + 1}"
            } else {
                null
            }
        }
        assertTrue("control pages must gate callers first: $offenders", offenders.isEmpty())
    }

    @Test
    fun theControlActivitiesStayExportedBecauseTheHookLaunchesThemFromTheTargetProcess() {
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).firstOrNull { it.isFile } ?: error("cannot locate AndroidManifest.xml")

        val text = manifest.readText()
        val missing = guardedActivities.filter { name ->
            !text.contains("android:name=\".$name\"")
        }
        assertTrue("manifest entries moved or renamed: $missing", missing.isEmpty())

        val notExported = guardedActivities.filter { name ->
            val index = text.indexOf("android:name=\".$name\"")
            if (index < 0) return@filter true
            val window = text.substring(index, minOf(text.length, index + 400))
            !window.contains("android:exported=\"true\"")
        }
        assertTrue(
            "these pages must stay exported=true; add the guard instead of closing them: $notExported",
            notExported.isEmpty(),
        )
    }

    @Test
    fun theDeviceAdminSurfaceIsGone() {
        val repoRoot = repoRoot()

        val leftovers = listOf(
            "app/src/main/java/com/liuml/apptimelimiter/security/DeviceAdminRepository.kt",
            "app/src/main/java/com/liuml/apptimelimiter/security/DeviceAdminReceiver.kt",
            "app/src/main/res/xml/device_admin_policies.xml",
        ).map { File(repoRoot, it) }
            .filter { it.exists() }
            .map { it.path }
        assertTrue("device admin files must stay deleted: $leftovers", leftovers.isEmpty())

        val manifest = listOf(
            File(repoRoot, "app/src/main/AndroidManifest.xml"),
        ).firstOrNull { it.isFile } ?: error("cannot locate AndroidManifest.xml")
        assertTrue(
            "manifest must not declare a device admin receiver again",
            !manifest.readText().contains("BIND_DEVICE_ADMIN"),
        )
    }
}
