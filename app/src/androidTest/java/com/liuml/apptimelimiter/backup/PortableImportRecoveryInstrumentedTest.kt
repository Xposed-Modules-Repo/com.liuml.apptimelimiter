package com.liuml.apptimelimiter.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.core.PersonalRuleDisableRequest
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.InstalledAppsRepository
import com.liuml.apptimelimiter.ipc.RuleContract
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
 * AuthorityStartup's process state or the private recovery app-UID Keystore alias.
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
    private var failNextAuthorityCommit = false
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
        override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int): Int =
            if (uri == RuleContract.VISIBILITY_URI) android.content.pm.PackageManager.PERMISSION_DENIED
            else super.checkUriPermission(uri, pid, uid, modeFlags)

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
                        if (method.name == "commit" && name == "rules_manager" && failNextAuthorityCommit) {
                            failNextAuthorityCommit = false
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
        // RuleRepository.makeHookMirrorReadable resolves this path, not the prefixed SP name.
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

    @Test fun appListDisableRequiresFreshPinAndWritesOnlyItsCurrentTarget() {
        val repository = RuleRepository(context)
        val first = "test.first"
        val second = "test.second"
        val fixture = AppRule(packageName = first, enabled = true, dailyEnabled = true, dailyLimitSeconds = 300)
        assertTrue(repository.save(fixture))
        assertTrue(repository.save(fixture.copy(packageName = second)))
        val original = repository.getRule(first)
        val untouched = repository.getRule(second)
        fun request() = PersonalRuleDisableRequest(repository.personalDisableTarget(first, original.version), true)

        val unverified = request()
        assertEquals(RuleRepository.PersonalDisableResult.CANCELLED, repository.disablePersonalRule(unverified) { true })
        val cancelled = request()
        assertTrue(cancelled.acceptVerifiedPin())
        cancelled.cancel()
        assertEquals(RuleRepository.PersonalDisableResult.CANCELLED, repository.disablePersonalRule(cancelled) { true })
        assertEquals(original, repository.getRule(first))

        val verified = request()
        assertTrue(verified.acceptVerifiedPin())
        assertEquals(RuleRepository.PersonalDisableResult.APPLIED, repository.disablePersonalRule(verified) { true })
        assertEquals(RuleRepository.PersonalDisableResult.STALE, repository.disablePersonalRule(verified) { true })
        val reopened = RuleRepository(context)
        val disabled = reopened.getRule(first)
        assertFalse(disabled.enabled)
        assertTrue(disabled.version > original.version)
        assertEquals(untouched, reopened.getRule(second))
    }

    @Test fun appListDisableRejectsMembershipRoundTripWhileWaitingForPin() {
        val repository = RuleRepository(context)
        val target = "test.groupmember"
        assertTrue(repository.save(AppRule(packageName = target, enabled = true, dailyEnabled = true, dailyLimitSeconds = 300)))
        val original = repository.getRule(target)
        val request = PersonalRuleDisableRequest(repository.personalDisableTarget(target, original.version), true)
        val group = AppGroup(id = "pin-fixture", name = "PIN fixture", packageNames = setOf(target))
        assertTrue(repository.saveGroup(group))
        assertTrue(repository.saveGroup(group.copy(packageNames = emptySet())))
        assertNull(repository.groupForPackage(target))
        assertTrue(request.acceptVerifiedPin())
        assertEquals(RuleRepository.PersonalDisableResult.STALE, repository.disablePersonalRule(request) { true })
        assertEquals(original, RuleRepository(context).getRule(target))
    }

    @Test fun dailyLaunchLimitSurvivesPortableImportAndReopen() {
        val installed = installedFixturePackage()
        val missing = "test.reader"
        val rules = repository(installed)
        check(rules.save(AppRule(missing, enabled = true, dailyEnabled = true, dailyLimitSeconds = 1800)))
        val backup = rules.exportPortableBackup("test", 64, includeInactiveRules = true)
        val target = backup.copy(rules = backup.rules.map {
            it.copy(dailyLaunchLimitEnabled = true, dailyLaunchLimit = 7)
        })
        val decoded = PortableBackupCodec.decode(PortableBackupCodec.encode(target))
        val portable = PortableBackupRepository(context)
        requestedGrants.clear()
        val result = portable.import(portable.preview(decoded).getOrThrow())
        assertTrue("Expected a successful import, got $result", result is PortableBackupOperationResult.Success)

        val reopened = RuleRepository(context)
        for (pkg in listOf(installed, missing)) {
            val restored = reopened.getRule(pkg)
            assertTrue(restored.dailyLaunchLimitEnabled)
            assertEquals(7, restored.dailyLaunchLimit)
            val raw = reopened.rawAuthoritativeSnapshot()
            assertEquals(true, raw["rule.$pkg.daily_launch_limit_enabled"])
            assertEquals(7, raw["rule.$pkg.daily_launch_limit"])
        }
        assertEquals(setOf(installed), reopened.configuredPackages())
        assertTrue(installed in requestedGrants)
        assertFalse(missing in requestedGrants)
        val exported = reopened.exportPortableBackup("test", 64, includeInactiveRules = true)
        assertEquals(setOf(installed, missing), exported.rules.map(AppRule::packageName).toSet())
        val mirrored = context.getSharedPreferences(RuleRepository.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(mirrored.getBoolean("rule.$installed.daily_launch_limit_enabled", false))
        assertEquals(7, mirrored.getInt("rule.$installed.daily_launch_limit", -1))
        assertFalse(mirrored.contains("storage.portable_retained_packages"))
        assertTrue(reopened.deletePortableConfiguration(missing))
        assertEquals(listOf(installed), reopened.exportPortableBackup("test", 64, includeInactiveRules = true)
            .rules.map(AppRule::packageName))
        assertFalse(PrivateRecoveryJournal(context, PrivateRecoveryJournal.PORTABLE).exists())
    }

    private fun installedFixturePackage(): String {
        val visible = InstalledAppsRepository(context).loadLaunchableApps()
        check(visible.none { it.packageName == "test.reader" }) { "Missing-package fixture is installed" }
        return checkNotNull(visible.firstOrNull()).packageName
    }

    private fun repository(pkg: String = "test.reader"): RuleRepository = RuleRepository(context).also {
        it.initializeModernStorage()
        check(it.save(AppRule(pkg, enabled = true, dailyEnabled = true, dailyLimitSeconds = 1800)))
    }

    @Test fun failedAuthorityCommitRestoresOriginalConfigurationBeforeReportingFailure() {
        val pkg = installedFixturePackage()
        val rules = repository(pkg)
        check(rules.saveGroup(AppGroup("readers", "Readers", packageNames = setOf(pkg))))
        // Future identities simulate wall-clock rollback as well as versions ahead of rulesetGeneration.
        val future = 9_000_000_000_000L
        val ruleVersion = "rule.$pkg.version"
        val membershipVersion = RuleRepository.KEY_PACKAGE_GROUP_VERSION_PREFIX + pkg
        check(rules.replaceRawAuthoritativeSnapshot(rules.rawAuthoritativeSnapshot() + mapOf(
            ruleVersion to future, "group.readers.version" to future + 1L,
            membershipVersion to future + 2L,
            RuleRepository.KEY_PROTECTION_MODE_GENERATION to future + 3L)))
        val rawBefore = rules.rawAuthoritativeSnapshot()
        val portable = PortableBackupRepository(context)
        val before = rules.exportPortableBackup("test", 64, includeInactiveRules = true)
        val target = before.copy(rules = before.rules.map { it.copy(dailyLimitSeconds = 300) })
        val preview = portable.preview(target).getOrThrow()
        val generation = rules.rulesetGeneration()
        failNextAuthorityCommit = true
        val result = portable.import(preview)
        assertEquals(PortableBackupOperationResult.Failure("replace_configuration_failed"), result)
        assertFalse("Modern authority commit injection must have fired", failNextAuthorityCommit)
        assertEquals(300L, failedWriteSnapshot["rule.$pkg.daily_limit_seconds"])
        assertEquals(1800L, rules.getRule(pkg).dailyLimitSeconds)
        assertTrue(rules.rulesetGeneration() > generation)
        val rawAfter = rules.rawAuthoritativeSnapshot()
        listOf(RuleRepository.KEY_RULESET_GENERATION, RuleRepository.KEY_PROTECTION_MODE_GENERATION,
            ruleVersion, "group.readers.version", membershipVersion).forEach { key ->
            val restored = checkNotNull(rawAfter[key] as? Long) { "Missing restored identity: $key" }
            val original = checkNotNull(rawBefore[key] as? Long) { "Missing original identity: $key" }
            val attempted = checkNotNull(failedWriteSnapshot[key] as? Long) { "Missing attempted identity: $key" }
            assertTrue("$key must advance beyond the original", restored > original)
            assertTrue("$key must advance beyond the attempted import", restored > attempted)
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
        val landed = rules.exportPortableBackup("test", 64, includeInactiveRules = true)
        assertEquals("New write must match the recorded target before simulating reopen",
            PortableImportPolicy.recoveryFingerprint(PortableImportPolicy.appliedConfiguration(target)),
            PortableImportPolicy.recoveryFingerprint(landed))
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
                "Only run on a disposable device: AuthorityStartup and the app Keystore remain shared; " +
                    "set portableRecoveryEnvironment=disposable-device explicitly.",
                InstrumentationRegistry.getArguments().getString("portableRecoveryEnvironment") == "disposable-device",
            )
        }
    }
}
