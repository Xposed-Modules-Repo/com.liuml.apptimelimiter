package com.liuml.apptimelimiter.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.migration.PreferenceMapCodec
import com.liuml.apptimelimiter.migration.PrivateRecoveryJournal
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Only run on a disposable emulator/device with no user data. Context wrapping cannot isolate
 * MigrationCoordinator's process singleton or MigrationCrypto's app-UID Keystore alias.
 * The class-level opt-in runs before any test instance creates files or preferences.
 */
class PortableImportRecoveryInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "test_portable_recovery_${UUID.randomUUID()}"
    private val names = Collections.synchronizedSet(mutableSetOf<String>())
    private val root = File(base.noBackupFilesDir, prefix).apply { check(mkdirs()) }
    private val originalDataDir = base.applicationInfo.dataDir
    private val isolatedApplicationInfo = ApplicationInfo(base.applicationInfo).apply {
        dataDir = root.absolutePath
        deviceProtectedDataDir = File(root, "device").absolutePath
    }
    private val requestedGrants = Collections.synchronizedList(mutableListOf<String>())
    private var failLifecycleCommit = false
    private var failedWriteSnapshot: Map<String, *> = emptyMap<String, Any>()
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getApplicationInfo(): ApplicationInfo = ApplicationInfo(isolatedApplicationInfo)
        override fun getDataDir(): File = root
        override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
        override fun getCodeCacheDir(): File = File(root, "code_cache").apply { mkdirs() }
        override fun grantUriPermission(toPackage: String, uri: Uri, modeFlags: Int) {
            // Exercise reconciliation without changing the installed app's actual URI grants.
            requestedGrants += toPackage
        }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = "${prefix}_$name"
            names += isolated
            val delegate = base.getSharedPreferences(isolated, Context.MODE_PRIVATE)
            return object : SharedPreferences by delegate {
                override fun edit(): SharedPreferences.Editor {
                    val editor = delegate.edit()
                    return Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                        arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
                        val result = method.invoke(editor, *(args ?: emptyArray()))
                        if (method.name == "commit" && name == "storage_lifecycle" && failLifecycleCommit) {
                            failLifecycleCommit = false
                            failedWriteSnapshot = base.getSharedPreferences("${prefix}_rules_manager", 0).all.toMap()
                            false
                        } else if (result is SharedPreferences.Editor) proxy else result
                    } as SharedPreferences.Editor
                }
            }
        }
    }

    @Before fun verifyFileIsolation() {
        assertSame(context, context.applicationContext)
        assertNotSame(base.applicationInfo, context.applicationInfo)
        assertEquals(originalDataDir, base.applicationInfo.dataDir)
        assertNotEquals(File(originalDataDir).canonicalFile, File(context.applicationInfo.dataDir).canonicalFile)
        assertEquals(root.canonicalFile, context.dataDir.canonicalFile)
        assertEquals(root.canonicalFile, File(context.applicationInfo.dataDir).canonicalFile)
        listOf(context.filesDir, context.noBackupFilesDir, context.cacheDir, context.codeCacheDir).forEach {
            assertEquals(root.canonicalFile, it.canonicalFile.parentFile)
        }
        // RuleRepository.makeLegacyPreferencesReadable resolves this path, not the prefixed SP name.
        val mirrorDirectory = File(context.applicationInfo.dataDir, "shared_prefs").apply { check(mkdirs()) }
        assertEquals(root.canonicalFile, mirrorDirectory.canonicalFile.parentFile)
    }

    @After fun cleanup() {
        // append() queues a settings read that can recreate this fixture's SP/root after cleanup.
        // Drain without clearing/replacing the production singleton or shutting its executor down.
        val writer = DiagnosticsRepository::class.java.getDeclaredField("WRITER").apply {
            isAccessible = true
        }.get(null) as ExecutorService
        writer.submit {}.get(5, TimeUnit.SECONDS)
        synchronized(names) { names.toList() }.forEach { name ->
            check(name.startsWith("${prefix}_"))
            check(base.deleteSharedPreferences(name))
        }
        check(root.canonicalFile.parentFile == base.noBackupFilesDir.canonicalFile)
        check(root.deleteRecursively())
        assertEquals(originalDataDir, base.applicationInfo.dataDir)
    }

    @Test fun dailyLaunchLimitSurvivesPortableImportAndReopen() {
        val rules = repository()
        assertFalse(rules.getRule("test.reader").dailyLaunchLimitEnabled)
        assertEquals(5, rules.getRule("test.reader").dailyLaunchLimit)
        val target = rules.exportPortableBackup("test", 64, includeInactiveRules = true).let { backup ->
            backup.copy(rules = backup.rules.map {
                it.copy(dailyLaunchLimitEnabled = true, dailyLaunchLimit = 7)
            })
        }
        val decoded = PortableBackupCodec.decode(PortableBackupCodec.encode(target))
        val portable = PortableBackupRepository(context)
        val result = portable.import(portable.preview(decoded).getOrThrow())
        assertTrue("Expected a successful import, got $result", result is PortableBackupOperationResult.Success)

        val reopened = RuleRepository(context)
        val restored = reopened.getRule("test.reader")
        assertTrue(restored.dailyLaunchLimitEnabled)
        assertEquals(7, restored.dailyLaunchLimit)
        val raw = reopened.rawAuthoritativeSnapshot()
        assertEquals(true, raw["rule.test.reader.daily_launch_limit_enabled"])
        assertEquals(7, raw["rule.test.reader.daily_launch_limit"])
        val mirrored = context.getSharedPreferences(RuleRepository.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(mirrored.getBoolean("rule.test.reader.daily_launch_limit_enabled", false))
        assertEquals(7, mirrored.getInt("rule.test.reader.daily_launch_limit", -1))
        assertFalse(PrivateRecoveryJournal(context, PrivateRecoveryJournal.PORTABLE).exists())
    }

    private fun repository(): RuleRepository {
        check(context.getSharedPreferences("legacy_modern_migration", 0).edit().putBoolean("fresh_install", true).commit())
        return RuleRepository(context).also {
            check(it.save(AppRule("test.reader", enabled = true, dailyEnabled = true, dailyLimitSeconds = 1800)))
        }
    }

    @Test fun failedLifecycleCommitRestoresOriginalConfigurationBeforeReportingFailure() {
        val rules = repository()
        check(rules.saveGroup(AppGroup("readers", "Readers", packageNames = setOf("test.reader"))))
        // Future identities simulate wall-clock rollback as well as versions ahead of rulesetGeneration.
        val future = 9_000_000_000_000L
        check(rules.replaceRawAuthoritativeSnapshot(rules.rawAuthoritativeSnapshot() + mapOf(
            "rule.test.reader.version" to future, "group.readers.version" to future + 1L,
            "package_group_version.test.reader" to future + 2L,
            RuleRepository.KEY_PROTECTION_MODE_GENERATION to future + 3L)))
        val rawBefore = rules.rawAuthoritativeSnapshot()
        val portable = PortableBackupRepository(context)
        val before = rules.exportPortableBackup("test", 64, includeInactiveRules = true)
        val target = before.copy(rules = before.rules.map { it.copy(dailyLimitSeconds = 300) })
        val preview = portable.preview(target).getOrThrow()
        val generation = rules.rulesetGeneration()
        failLifecycleCommit = true
        assertTrue(portable.import(preview) is PortableBackupOperationResult.Failure)
        assertEquals(1800L, rules.getRule("test.reader").dailyLimitSeconds)
        assertTrue(rules.rulesetGeneration() > generation)
        val rawAfter = rules.rawAuthoritativeSnapshot()
        listOf(RuleRepository.KEY_RULESET_GENERATION, RuleRepository.KEY_PROTECTION_MODE_GENERATION,
            "rule.test.reader.version", "group.readers.version", "package_group_version.test.reader").forEach { key ->
            assertTrue("$key must advance beyond the original", (rawAfter[key] as Long) > (rawBefore[key] as Long))
            assertTrue("$key must advance beyond the attempted import", (rawAfter[key] as Long) > (failedWriteSnapshot[key] as Long))
        }
        assertFalse(PrivateRecoveryJournal(context, PrivateRecoveryJournal.PORTABLE).exists())
        assertEquals(PortableBackupDiffPolicy.fingerprint(before), PortableBackupDiffPolicy.fingerprint(
            rules.exportPortableBackup("test", 64, includeInactiveRules = true)))
    }

    @Test fun pendingImportRecoversOnReopenAndKeepsRawPrivateFields() {
        val rules = repository()
        val before = rules.exportPortableBackup("test", 64, includeInactiveRules = true)
        val raw = rules.rawAuthoritativeSnapshot() + ("runtime.private.test_receipt" to "local-only")
        check(rules.replaceRawAuthoritativeSnapshot(raw))
        val target = before.copy(rules = before.rules.map { it.copy(dailyLimitSeconds = 300) },
            groups = listOf(AppGroup("added", "Added", packageNames = setOf("test.added"))))
        val journal = PrivateRecoveryJournal(context, PrivateRecoveryJournal.PORTABLE)
        journal.write(JSONObject().put("schema", 1).put("rules", PreferenceMapCodec.encode(raw))
            .put("before", PortableBackupDiffPolicy.fingerprint(before))
            .put("target", PortableBackupDiffPolicy.fingerprint(target))
            .put("beforeConfiguration", PortableImportPolicy.recoveryFingerprint(before))
            .put("targetConfiguration", PortableImportPolicy.recoveryFingerprint(PortableImportPolicy.appliedConfiguration(target)))
            .toString())
        check(rules.replacePortableConfiguration(target))
        val attempted = rules.rawAuthoritativeSnapshot()
        PortableBackupRepository.recoverPendingImport(context)
        val reopened = RuleRepository(context)
        assertEquals(1800L, reopened.getRule("test.reader").dailyLimitSeconds)
        assertEquals("local-only", reopened.rawAuthoritativeSnapshot()["runtime.private.test_receipt"])
        assertFalse(reopened.getRule("test.added").enabled)
        assertTrue(reopened.getRule("test.added").version > (attempted["rule.test.added.version"] as? Long ?: 0L))
        assertNull(reopened.getGroup("added"))
        assertNull(reopened.groupForPackage("test.added"))
        assertTrue((reopened.rawAuthoritativeSnapshot()["package_group_version.test.added"] as Long) >
            (attempted["package_group_version.test.added"] as Long))
        assertEquals(PortableBackupDiffPolicy.fingerprint(before), PortableBackupDiffPolicy.fingerprint(
            reopened.exportPortableBackup("test", 64, includeInactiveRules = true)))
        assertFalse(journal.exists())
    }

    @Test fun pendingRecoveryRefusesToOverwriteALaterUserEdit() {
        val rules = repository()
        val before = rules.exportPortableBackup("test", 64, includeInactiveRules = true)
        val target = before.copy(rules = before.rules.map { it.copy(dailyLimitSeconds = 300) })
        val journal = PrivateRecoveryJournal(context, PrivateRecoveryJournal.PORTABLE)
        journal.write(JSONObject().put("schema", 1).put("rules", PreferenceMapCodec.encode(rules.rawAuthoritativeSnapshot()))
            .put("before", PortableBackupDiffPolicy.fingerprint(before))
            .put("target", PortableBackupDiffPolicy.fingerprint(target)).toString())
        check(rules.save(rules.getRule("test.reader").copy(dailyLimitSeconds = 900)))
        assertThrows(IllegalStateException::class.java) { PortableBackupRepository.recoverPendingImport(context) }
        assertEquals(900L, rules.getRule("test.reader").dailyLimitSeconds)
        assertTrue(journal.exists())
    }

    @Test fun explicitLockReturnsValuesAndExceptionsWithoutWritingConfiguration() {
        val rules = repository()
        val before = rules.rawAuthoritativeSnapshot()
        assertEquals("result", rules.withAuthoritativeWriteLock { "result" })
        assertThrows(IllegalArgumentException::class.java) {
            rules.withAuthoritativeWriteLock { throw IllegalArgumentException("injected") }
        }
        assertEquals(before, rules.rawAuthoritativeSnapshot())
    }

    @Test fun explicitLockExcludesOrdinaryWritersAcrossRepositoryInstances() {
        val rules = repository()
        val other = RuleRepository(context)
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val transaction = executor.submit<Boolean> {
                rules.withAuthoritativeWriteLock {
                    held.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    true
                }
            }
            assertTrue(held.await(5, TimeUnit.SECONDS))
            val writer = executor.submit<Boolean> {
                writerStarted.countDown()
                other.save(AppRule("test.reader", enabled = true, dailyEnabled = true, dailyLimitSeconds = 600))
            }
            assertTrue(writerStarted.await(5, TimeUnit.SECONDS))
            assertThrows(TimeoutException::class.java) { writer.get(200, TimeUnit.MILLISECONDS) }
            release.countDown()
            assertTrue(transaction.get(5, TimeUnit.SECONDS))
            assertTrue(writer.get(5, TimeUnit.SECONDS))
            assertEquals(600L, rules.getRule("test.reader").dailyLimitSeconds)
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    companion object {
        @JvmStatic @BeforeClass fun requireDisposableDevice() {
            assumeTrue(
                "Only run on a disposable device: MigrationCoordinator and the app Keystore remain shared; " +
                    "set portableRecoveryEnvironment=disposable-device explicitly.",
                InstrumentationRegistry.getArguments().getString("portableRecoveryEnvironment") == "disposable-device",
            )
        }
    }
}
