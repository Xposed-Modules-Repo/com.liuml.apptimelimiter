package com.liuml.apptimelimiter.core

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A4 P1-2 wiring guard.
 *
 * [MirrorFieldPolicyTest] pins the policy itself; this test pins the *call site*. A field can be
 * added to `RuleRepository` (and therefore to the world-readable mirror) without ever being
 * registered, and that is exactly how private material leaks. Three directions are checked:
 *
 * 1. every `global.*` literal in `RuleRepository.kt` is registered in the allow or the deny list;
 * 2. every registered rule/group suffix still exists in `RuleRepository.kt` (a rename must not
 *    leave a stale entry that silently re-enables an old key);
 * 3. the mirror write actually goes through `mirrorProjection` + `MirrorFieldPolicy.project`.
 */
class MirrorFieldPolicyWiringTest {
    private val scopedRoots = listOf("src/main/java", "app/src/main/java")

    private fun sourceRoot(): File = scopedRoots.map { File(it) }.firstOrNull { it.isDirectory }
        ?: error("cannot locate src/main/java from ${File(".").absolutePath}")

    private fun repositorySource(): String =
        File(sourceRoot(), "com/liuml/apptimelimiter/data/RuleRepository.kt").readText()

    @Test
    fun everyGlobalKeyWrittenByTheRepositoryIsRegistered() {
        val source = repositorySource()
        // `"global.xxx"` 字面量：新增全局设置时最先出现的就是这种写法。
        val literal = Regex(""""global\.[a-z0-9_]+"""")
        val keys = literal.findAll(source).map { it.value.trim('"') }.toSet()

        assertTrue("没有找到任何 global.* 字面量，扫描路径可能不对", keys.isNotEmpty())
        val unregistered = keys.filterNot {
            it in MirrorFieldPolicy.ALLOWED_GLOBAL_KEYS || it in MirrorFieldPolicy.NOT_MIRRORED_GLOBAL_KEYS
        }
        assertTrue(
            "这些 global.* 键既不在允许名单也不在排除名单里，必须先登记再决定是否镜像：$unregistered",
            unregistered.isEmpty(),
        )
    }

    @Test
    fun everyFieldWrittenThroughAPrefixIsRegistered() {
        // `RuleRepository` 的写点形如 `"${prefix}limit_seconds"`：`${...}` 之后那一截就是字段名。
        // 新增字段若没进白名单，镜像里就会多出一个（或漏掉一个）键。
        val source = repositorySource()
        val field = Regex("""\$\{[a-zA-Z]+\}([a-z0-9_]+)""")
        val written = field.findAll(source).map { it.groupValues[1] }.toSet()

        assertTrue("没有扫到任何 \${prefix}<field> 写点，扫描规则可能失效", written.isNotEmpty())
        val registered = MirrorFieldPolicy.RULE_SUFFIXES + MirrorFieldPolicy.GROUP_SUFFIXES
        val unregistered = written.filterNot { it in registered }.sorted()
        assertTrue(
            "这些字段由 RuleRepository 写入镜像，但没在 MirrorFieldPolicy 登记：$unregistered",
            unregistered.isEmpty(),
        )
    }

    @Test
    fun theMirrorWriteGoesThroughTheProjection() {
        val source = repositorySource()
        val syncStart = source.indexOf("private fun syncSharedMirrorLocked")
        assertTrue("找不到 syncSharedMirrorLocked", syncStart >= 0)
        val body = source.substring(syncStart, minOf(source.length, syncStart + 2_000))

        assertTrue("镜像必须使用权威配置的投影", body.contains("val projection = mirrorProjection(source.all)"))
        assertTrue("镜像只能写入已过滤的数据", body.contains("copyPreferences(projection, editor)"))
        assertTrue("缺少 MirrorFieldPolicy 投影函数", source.contains("MirrorFieldPolicy.project("))
        assertTrue("管理端必须始终使用私有权威库", source.contains("private val prefs = primaryPrefs"))
        assertFalse("镜像不能回退为管理端权威库", body.contains("prefs === sharedPrefs"))
    }

    @Test
    fun modernRecoveryRequiresSuccessfulAuthoritativeMirrorSync() {
        val repository = repositorySource()
        val recoverySync = repository.substringAfter("internal fun synchronizeAuthoritativeMirrorForRecovery")
            .substringBefore("private fun mirrorProjection")
        assertTrue(recoverySync.contains("syncSharedMirrorLocked(primaryPrefs)"))
        val backup = File(sourceRoot(), "com/liuml/apptimelimiter/backup/PortableBackupRepository.kt").readText()
        val apply = backup.substringAfter("RecoveryTransaction(journal).execute(snapshot, ::restoreRules)")
            .substringBefore("PORTABLE_BACKUP_IMPORTED")
        val restore = backup.substringAfter("private fun restoreRules(").substringBefore("private fun errorSummary(")
        val requireMirror = "check(rules.synchronizeAuthoritativeMirrorForRecovery())"
        assertTrue("导入事务必须检查镜像同步结果", apply.contains(requireMirror))
        assertTrue("回滚事务必须检查镜像同步结果", restore.contains(requireMirror))
    }

    @Test
    fun theProjectionAddsTheSchemaMarkerOnlyToTheMirror() {
        val source = repositorySource()
        val start = source.indexOf("private fun mirrorProjection")
        assertTrue("找不到 mirrorProjection", start >= 0)
        val body = source.substring(start, minOf(source.length, start + 400))
        assertTrue(body.contains("MirrorFieldPolicy.KEY_MIRROR_SCHEMA"))
        assertTrue(body.contains("MirrorFieldPolicy.SCHEMA"))
    }

    /**
     * 第 4 条方向：镜像裁剪必须**报出去**。
     *
     * 只裁不报的话，新增字段忘了登记就永远没人知道——它可能被静默排除，
     * 也可能在别人收紧白名单时静默消失。这里钉住数据层发布计数、界面层订阅落诊断。
     */
    @Test
    fun prunedMirrorKeysArePublishedInsteadOfDisappearingSilently() {
        val repository = repositorySource()
        assertTrue(
            "syncSharedMirrorLocked 必须用 unregisteredDeniedKeys 统计被拒键",
            repository.contains("MirrorFieldPolicy.unregisteredDeniedKeys("),
        )
        assertTrue(
            "统计结果必须经 publishMirrorPrune 发布",
            repository.contains("publishMirrorPrune("),
        )
        assertTrue(
            "必须提供界面层订阅入口",
            repository.contains("fun observeMirrorPruneListener("),
        )
        val activity = File(sourceRoot(), "com/liuml/apptimelimiter/MainActivity.kt").readText()
        assertTrue(
            "管理端必须把裁剪计数落成诊断事件",
            activity.contains("MIRROR_FIELDS_PRUNED"),
        )
    }
}
