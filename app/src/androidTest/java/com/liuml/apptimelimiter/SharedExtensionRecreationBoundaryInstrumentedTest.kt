package com.liuml.apptimelimiter

import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.liuml.apptimelimiter.core.ExtensionOpportunity
import com.liuml.apptimelimiter.core.SharedExtensionIdentity
import com.liuml.apptimelimiter.core.SharedExtensionPageProof
import com.liuml.apptimelimiter.core.SharedExtensionRejected
import com.liuml.apptimelimiter.core.SharedGroupSessionAction
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.LimitEnforcementMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge
import com.liuml.apptimelimiter.data.SharedExtensionDepartures
import com.liuml.apptimelimiter.ui.ExtensionConfirmation
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedExtensionRecreationBoundaryInstrumentedTest {
    @Test fun staleManagerPageCannotMutateSharedRoundWhileTheSameHookProcessOwnsIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(AuthorityStartup.awaitReady(context))
        val repo = RuleRepository(context)
        val settings = repo.getGlobalSettings()
        val groupId = repo.newGroupId()
        val pkg = "dev.timestop.test.recreation${UUID.randomUUID().toString().replace("-", "")}"
        val process = "${android.os.Process.myPid()}-20-7"
        val incident = "quota:current"
        val owner = RuleRepository.OpportunityOwner(pkg, process, incident)
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        check(boot >= 0)
        val day = LocalDate.now().toString()
        fun call(method: String, extras: Bundle): Bundle = checkNotNull(
            context.contentResolver.call(RuleContract.CONTENT_URI, method, pkg, extras),
        )
        fun identity(): Bundle = Bundle().apply {
            putString(RuleContract.KEY_PROCESS_SESSION_ID, process)
            putString(RuleContract.KEY_INCIDENT_ID, incident)
            putLong(RuleContract.KEY_VERSION, repo.getRule(pkg).version)
            putLong(RuleContract.KEY_GROUP_VERSION, checkNotNull(repo.getGroup(groupId)).version)
            putLong(RuleContract.KEY_PROTECTION_MODE_GENERATION, repo.getGlobalSettings().protectionModeGeneration)
        }
        try {
            assertTrue(repo.saveGlobalSettings(settings.copy(protectionMode = ProtectionMode.XPOSED,
                extensionEnabled = true, extensionSeconds = 180, extensionDailyLimit = 99, extensionSessionLimit = 5)))
            assertTrue(repo.saveGroup(AppGroup(groupId, "case23-recreation", dailyEnabled = false,
                perLaunchEnabled = true, packageNames = setOf(pkg))))
            val group = checkNotNull(repo.getGroup(groupId))
            val now = SystemClock.elapsedRealtime()
            val active = repo.updateGroupPerLaunchSession(groupId, SharedGroupSessionAction.ENTER, group.version,
                boot, "$pkg|$process:1", "", "", 0, now, 30_000).record
            val round = active.sessionId
            assertEquals("$pkg|$process:1", active.activeOwnerId)
            val authority = repo.extensionAuthorityIdentity(pkg)
            assertTrue(call(RuleContract.METHOD_CLAIM_RESTRICTION_UI, identity()).getBoolean(RuleContract.KEY_OK))

            // Seed a real, claimable ledger row. A correct active-owner control must reach choosing.
            fun advance(action: String, at: Long, presented: Long = 0) = repo.extensionOpportunity(
                pkg, round, action, 1, at, 3, boot, authority, owner,
                presentedAt = presented, sharedHandoff = true,
            )
            assertEquals(ExtensionOpportunity.Phase.RESERVED, advance("reserve", now + 1).phase)
            assertEquals(ExtensionOpportunity.Phase.ENTRY, advance("start_entry", now + 2, now + 1).phase)
            assertEquals(ExtensionOpportunity.Phase.CHOOSING, advance("open", now + 3).phase)
            val before = repo.previewExtension(pkg, round)
            assertTrue("fresh test fixture must have quota remaining", before.allowed)
            val request = Bundle(identity()).apply {
                putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_UNTIMED)
                putBoolean(RuleContract.KEY_EXTENSION_SHARED_HANDOFF, true)
                putInt(RuleContract.KEY_EXTENSION_MINUTES, 2)
                putString(RuleContract.KEY_DAY_TOKEN, day)
                putString(RuleContract.KEY_EXTENSION_REQUEST_ID, UUID.randomUUID().toString())
                putLong(RuleContract.KEY_EXTENSION_CONFIRMED_ELAPSED, SystemClock.elapsedRealtime())
                putString(RuleContract.KEY_EXTENSION_MANAGER_PRESENTATION, "stale-page")
            }
            for (wrongIncident in listOf(true, false)) {
                val stale = Bundle(request).apply {
                    if (wrongIncident) putString(RuleContract.KEY_INCIDENT_ID, "quota:old")
                }
                for (action in listOf("read", "select", "close")) {
                    stale.putString(RuleContract.KEY_EXTENSION_ACTION, action)
                    val result = call(RuleContract.METHOD_EXTENSION_OPPORTUNITY, stale)
                    assertFalse("$action wrongIncident=$wrongIncident", result.getBoolean(RuleContract.KEY_OK))
                    assertEquals("stale_session", result.getString(RuleContract.KEY_MESSAGE))
                }
                val claim = call("request_free_extension", stale)
                assertFalse(claim.getBoolean(RuleContract.KEY_OK))
                assertEquals("stale_session", claim.getString(RuleContract.KEY_MESSAGE))
            }

            val legacyClaim = Bundle(request).apply { remove(RuleContract.KEY_EXTENSION_MINUTES) }
            assertEquals("invalid_extension_request",
                call("request_free_extension", legacyClaim).getString(RuleContract.KEY_MESSAGE))
            assertEquals("invalid_extension_request",
                call(RuleContract.METHOD_CLAIM_EXTENSION, request).getString(RuleContract.KEY_MESSAGE))
            val mismatchedFlow = Bundle(request).apply {
                remove(RuleContract.KEY_EXTENSION_FLOW_VERSION)
                putString(RuleContract.KEY_EXTENSION_ACTION, "reserve")
            }
            assertEquals("invalid_extension_request",
                call(RuleContract.METHOD_EXTENSION_OPPORTUNITY, mismatchedFlow).getString(RuleContract.KEY_MESSAGE))

            val proof = SharedExtensionPageProof(SharedExtensionIdentity(pkg, process, incident, round, authority,
                2115, "same-opening"), "old-window", { true })
            proof.revoke()
            val rejected = assertThrows(SharedExtensionRejected::class.java) {
                repo.claimExtension(pkg, day, round, "fresh-request",
                    RuleRepository.OpportunityClaim(2, now + 4, 3, boot, authority, owner = owner,
                        managerPageRequired = true, managerPageProof = proof))
            }
            assertEquals("manager_presentation_changed", rejected.reason)

            // The first Binder check is the early repository validation. The second is inside
            // commitIfPresented, after edits were staged and immediately before write admission.
            fun pauseBetweenValidationAndWrite(write: (SharedExtensionPageProof) -> Unit) {
                val ready = CountDownLatch(1)
                val proceed = CountDownLatch(1)
                val checks = AtomicInteger()
                val pending = SharedExtensionPageProof(proof.identity, "current-window") {
                    if (checks.incrementAndGet() == 2) {
                        ready.countDown()
                        check(proceed.await(10, SECONDS))
                    }
                    true
                }
                val writer = FutureTask {
                    assertThrows(SharedExtensionRejected::class.java) { write(pending) }
                }
                Thread(writer, "case23-staged-write").start()
                try {
                    assertTrue("writer reached admission after the successful initial check", ready.await(5, SECONDS))
                    InstrumentationRegistry.getInstrumentation().runOnMainSync { pending.revoke() }
                    assertFalse(writer.isDone)
                } finally {
                    proceed.countDown()
                }
                assertEquals("manager_presentation_changed", writer.get(5, SECONDS).reason)
                assertEquals(2, checks.get())
            }

            val racedRequest = UUID.randomUUID().toString()
            pauseBetweenValidationAndWrite { pending ->
                repo.claimExtension(pkg, day, round, racedRequest, RuleRepository.OpportunityClaim(
                    2, SystemClock.elapsedRealtime(), 3, boot, authority, owner = owner,
                    managerPageRequired = true, managerPageProof = pending,
                ))
            }
            assertNull(repo.opportunityReceipt(pkg, round, day, racedRequest, boot))
            pauseBetweenValidationAndWrite { pending ->
                repo.extensionOpportunity(pkg, round, "select", 2, SystemClock.elapsedRealtime(),
                    3, boot, authority, owner, sharedHandoff = true, managerPageRequired = true, managerPageProof = pending)
            }
            assertEquals(1, advance("read", SystemClock.elapsedRealtime()).minutes)
            assertEquals(before, repo.previewExtension(pkg, round))
            assertEquals(ExtensionOpportunity.Phase.CHOOSING, advance("read", now + 4).phase)
            assertEquals("$pkg|$process:1", repo.getGroupPerLaunchSession(groupId).activeOwnerId)
        } finally {
            runCatching { call(RuleContract.METHOD_RELEASE_RESTRICTION_UI, identity()) }
            check(repo.deleteGroup(groupId))
            check(repo.saveGlobalSettings(settings))
        }
    }

    private class ChoosingRound(
        val context: Context,
        val repo: RuleRepository,
        val groupId: String,
        val boot: Int,
        val mode: Long,
        val page: SharedExtensionIdentity,
    ) {
        val day = LocalDate.now().toString()
        val owner = RuleRepository.OpportunityOwner(page.packageName, page.processSession, page.incident)
        fun advance(action: String, db: RuleRepository = repo, presented: Long = 0L) = db.extensionOpportunity(
            page.packageName, page.round, action, 1, SystemClock.elapsedRealtime(), 3, boot,
            page.authorityIdentity, owner, presentedAt = presented, sharedHandoff = true,
        )
        fun claim(db: RuleRepository, choice: ExtensionConfirmation, proof: SharedExtensionPageProof) =
            db.claimExtension(page.packageName, day, page.round, choice.requestId,
                RuleRepository.OpportunityClaim(choice.minutes, choice.elapsed, 3, boot, page.authorityIdentity,
                    owner = owner, managerPageRequired = true, managerPageProof = proof))
        fun withCommit(commit: (SharedPreferences.Editor) -> Boolean): RuleRepository {
            val prefs = context.getSharedPreferences("rules_manager", Context.MODE_PRIVATE)
            val wrapped = object : SharedPreferences by prefs {
                override fun edit(): SharedPreferences.Editor {
                    val editor = prefs.edit()
                    return object : SharedPreferences.Editor by editor {
                        private var opportunityWrite = false
                        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                            if (key?.startsWith("private.extension.opportunity.") == true) opportunityWrite = true
                            editor.putString(key, value)
                            return this
                        }
                        override fun commit(): Boolean = if (opportunityWrite) commit(editor) else editor.commit()
                    }
                }
            }
            return RuleRepository(object : ContextWrapper(context) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                    if (name == "rules_manager") wrapped else super.getSharedPreferences(name, mode)
            })
        }
    }

    private fun choosing(block: (ChoosingRound) -> Unit) {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        check(AuthorityStartup.awaitReady(c))
        val repo = RuleRepository(c)
        val settings = repo.getGlobalSettings()
        val groupId = repo.newGroupId()
        val pkg = "dev.timestop.test.receipt${UUID.randomUUID().toString().replace("-", "")}"
        val process = "${android.os.Process.myPid()}-20-7"
        val boot = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
        try {
            check(repo.saveGlobalSettings(settings.copy(protectionMode = ProtectionMode.XPOSED,
                limitEnforcementMode = LimitEnforcementMode.EXTERNAL_BREAK_PAGE, extensionEnabled = true, extensionSeconds = 180, extensionDailyLimit = 99,
                extensionFreeDailyLimit = 99, extensionSessionLimit = 5)))
            check(repo.saveGroup(AppGroup(groupId, "case23-completion", dailyEnabled = false,
                perLaunchEnabled = true, packageNames = setOf(pkg))))
            val group = checkNotNull(repo.getGroup(groupId))
            val active = repo.updateGroupPerLaunchSession(groupId, SharedGroupSessionAction.ENTER, group.version,
                boot, "$pkg|$process:1", "", "", 0, SystemClock.elapsedRealtime(), 30_000).record
            val page = SharedExtensionIdentity(pkg, process, "quota:current", active.sessionId,
                repo.extensionAuthorityIdentity(pkg), 2115, "same-opening")
            val fixture = ChoosingRound(c, repo, groupId, boot, repo.getGlobalSettings().protectionModeGeneration, page)
            assertEquals(ExtensionOpportunity.Phase.RESERVED, fixture.advance("reserve").phase)
            assertEquals(ExtensionOpportunity.Phase.ENTRY,
                fixture.advance("start_entry", presented = SystemClock.elapsedRealtime()).phase)
            assertEquals(ExtensionOpportunity.Phase.CHOOSING, fixture.advance("open").phase)
            block(fixture)
        } finally {
            check(repo.deleteGroup(groupId))
            check(repo.deletePortableConfiguration(pkg))
            check(repo.saveGlobalSettings(settings))
        }
    }

    private fun receiver(reply: (Int, Bundle?) -> Unit): ResultReceiver {
        val local = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) = reply(resultCode, resultData)
        }
        return Parcel.obtain().let { parcel ->
            try {
                local.writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                ResultReceiver.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }
    }

    private fun waitFor(message: String, test: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (!test()) {
            assertTrue(message, SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(50)
        }
    }

    private fun withRealPage(
        f: ChoosingRound, test: (ActivityScenario<LimitBlockActivity>, Int, LinkedBlockingQueue<Int>) -> Unit,
    ) {
        val fixtureReply = LinkedBlockingQueue<Bundle>()
        val visibility = LinkedBlockingQueue<Int>()
        val context = f.context
        context.startActivity(Intent(context, TaskExitTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            .putExtra("reply", receiver { _, result -> result?.let(fixtureReply::offer) }))
        val fixture = checkNotNull(fixtureReply.poll(10, SECONDS)) { "Original task was not created" }
        val task = fixture.getInt("task", -1)
        val boundBridge = checkNotNull(fixture.getBinder("bridge"))
        val binderCalls = LinkedBlockingQueue<Int>()
        val observingBridge = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code in IBinder.FIRST_CALL_TRANSACTION..IBinder.LAST_CALL_TRANSACTION) binderCalls.offer(code)
                return boundBridge.transact(code, data, reply, flags)
            }
        }
        try {
            val token = checkNotNull(context.contentResolver.call(RuleContract.CONTENT_URI,
                RuleContract.METHOD_CREATE_BREAK_SESSION, f.page.packageName, null))
                .getString(RuleContract.KEY_BREAK_SESSION_TOKEN)
            assertFalse(token.isNullOrBlank())
            val rule = f.repo.getRule(f.page.packageName)
            val group = checkNotNull(f.repo.getGroup(f.groupId))
            val intent = Intent(context, LimitBlockActivity::class.java)
                .putExtra(LimitBlockActivity.EXTRA_TARGET_PACKAGE, f.page.packageName)
                .putExtra(LimitBlockActivity.EXTRA_BREAK_SESSION_TOKEN, token)
                .putExtra(LimitBlockActivity.EXTRA_CONTROL_SESSION_ID, f.page.processSession)
                .putExtra(LimitBlockActivity.EXTRA_INCIDENT_ID, f.page.incident)
                .putExtra(LimitBlockActivity.EXTRA_EXTENSION_ROUND_ID, f.page.round)
                .putExtra(LimitBlockActivity.EXTRA_RULE_VERSION, rule.version)
                .putExtra(LimitBlockActivity.EXTRA_GROUP_VERSION, group.version)
                .putExtra(LimitBlockActivity.EXTRA_DAY_TOKEN, f.day)
                .putExtra(LimitBlockActivity.EXTRA_REACHED_KINDS, "GROUP_PER_LAUNCH")
                .putExtra(LimitBlockActivity.EXTRA_LAUNCH_ATTEMPT_ID, "case23-recreate-${UUID.randomUUID()}")
                .putExtra(LimitBlockActivity.EXTRA_VISIBILITY_DEADLINE, SystemClock.elapsedRealtime() + 15_000)
                .putExtra(LimitBlockActivity.EXTRA_VISIBILITY_RECEIVER, receiver { code, _ -> visibility.offer(code) })
                .putExtra(LimitBlockActivity.EXTRA_SHARED_EXTENSION_LAUNCH, f.page.handoffId)
                .putExtras(Bundle().apply {
                    putBinder(TargetTaskExitBridge.EXTRA, observingBridge)
                    putInt(TargetTaskExitBridge.TASK_ID, task)
                    putString(TargetTaskExitBridge.MODE, "FULLSCREEN")
                })
            ActivityScenario.launch<LimitBlockActivity>(intent).use { scenario ->
                assertEquals(LimitBlockActivity.RESULT_VISIBILITY_SHOWN, visibility.poll(10, SECONDS))
                waitFor("No current proof from the real LimitBlockActivity") {
                    LimitBlockActivity.verifiedSharedPage(f.page.packageName)?.identity?.originalTaskId == task
                }
                test(scenario, task, binderCalls)
            }
        } finally {
            val manager = checkNotNull(context.getSystemService(ActivityManager::class.java))
            manager.appTasks.filter { it.taskInfo?.taskId == task }.forEach { it.finishAndRemoveTask() }
        }
    }

    @Test fun realRestrictionActivityRestoresAdmittedCommitAndReturnsThroughOriginalTaskBridge() = choosing { f ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val before = f.repo.previewExtension(f.page.packageName, f.page.round)
        val heldRepo = f.withCommit { actual ->
            entered.countDown()
            check(release.await(15, SECONDS))
            actual.commit()
        }
        withRealPage(f) { scenario, task, binderCalls ->
            lateinit var old: LimitBlockActivity
            lateinit var replacement: LimitBlockActivity
            lateinit var pending: LimitBlockActivity.SharedSubmission
            val choice = ExtensionConfirmation(f.page.round, 2, SystemClock.elapsedRealtime(), f.day)
            val pendingField = LimitBlockActivity::class.java.getDeclaredField("sharedSubmission").apply { isAccessible = true }
            val checkpointField = LimitBlockActivity::class.java.getDeclaredField("sharedPageCheckpoint").apply { isAccessible = true }
            val proof = checkNotNull(LimitBlockActivity.verifiedSharedPage(f.page.packageName))
            scenario.onActivity {
                old = it
                assertNotEquals("The standalone restriction must use the return bridge", task, it.taskId)
                val checkpoint = checkpointField.get(it) as LimitBlockActivity.SharedPageCheckpoint
                assertEquals(proof.identity, checkpoint.identity)
                // Arrange only the in-flight request. The actual LimitBlockActivity saves,
                // restores, revalidates, projects the receipt and invokes the real Binder.
                pending = LimitBlockActivity.SharedSubmission(checkpoint, choice)
                pendingField.set(it, pending)
            }
            val callback = ActivityLifecycleCallback { activity, stage ->
                if (activity === old && stage == Stage.DESTROYED) release.countDown()
            }
            val writer = FutureTask { f.claim(heldRepo, choice, proof).allowed }
            val thread = Thread(writer, "case23-held-commit")
            instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(callback) }
            try {
                thread.start()
                assertTrue(entered.await(5, SECONDS))
                scenario.recreate()
                scenario.onActivity {
                    replacement = it
                    assertNotSame(old, replacement)
                    assertTrue(old.isDestroyed)
                    assertSame(pending, pendingField.get(replacement))
                    assertFalse(replacement.isFinishing)
                }
                assertTrue(writer.get(5, SECONDS))
                val after = f.repo.previewExtension(f.page.packageName, f.page.round)
                assertEquals(before.remainingCount - 1, after.remainingCount)
                assertNull(f.repo.currentSharedSubmissionReceipt(proof.identity, f.day, "wrong-request", 2))
                assertNull(f.repo.currentSharedSubmissionReceipt(proof.identity.copy(originalTaskId = -1), f.day, choice.requestId, 2))
                assertTrue("The bridge must not be used before the replacement can reconcile", binderCalls.isEmpty())
                pending.outcome = Result.success(Bundle().apply { putBoolean(RuleContract.KEY_OK, true) })
                assertEquals("Expected a return, not a close, on the original task's real bridge",
                    IBinder.FIRST_CALL_TRANSACTION + 1, binderCalls.poll(8, SECONDS))
                waitFor("Real restriction did not complete the bound return") {
                    var finished = false
                    instrumentation.runOnMainSync { finished = replacement.isFinishing }
                    finished
                }
                assertEquals(after, f.repo.previewExtension(f.page.packageName, f.page.round))
            } finally {
                release.countDown()
                thread.join(15_000)
                instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(callback) }
            }
        }
    }

    @Test fun oldActivePageCannotDenyNewAppAuthorityInTheSameGroupRound() = choosing { f ->
        withRealPage(f) { _, _, _ ->
            val old = checkNotNull(LimitBlockActivity.verifiedSharedPage(f.page.packageName)).identity
            val pkg = old.packageName
            val current = f.repo.getRule(pkg)
            val sameRound = f.repo.getGroupPerLaunchSession(f.groupId)
            SharedExtensionDepartures.begin(old, f.mode)
            try {
                assertTrue("Original in-process marker must be visible", f.repo.preOpenExtensionDenied(pkg, old.round))
                assertTrue("Persist the valid old authority before the rule change", f.repo.persistSharedExtensionDeparture(old, f.mode))
                SharedExtensionDepartures.persisted(old, f.mode)
                assertTrue("Durable marker must work without the in-process marker",
                    RuleRepository(f.context).preOpenExtensionDenied(pkg, old.round))
                SharedExtensionDepartures.begin(old, f.mode)
                assertTrue(f.repo.save(current.copy(allowOrdinaryExtension = !current.allowOrdinaryExtension)))
                assertNotEquals(current.version, f.repo.getRule(pkg).version)
                assertEquals(sameRound, f.repo.getGroupPerLaunchSession(f.groupId))
                assertFalse("The old volatile and durable markers must both stop applying",
                    RuleRepository(f.context).preOpenExtensionDenied(pkg, old.round))
                assertFalse("The old page must not write a denial against the new version",
                    f.repo.persistSharedExtensionDeparture(old, f.mode))
                assertFalse(RuleRepository(f.context).preOpenExtensionDenied(pkg, old.round))
                val currentAuthority = f.repo.extensionAuthorityIdentity(pkg)
                assertNotEquals(old.authorityIdentity, currentAuthority)
                assertEquals(ExtensionOpportunity.Phase.CHOOSING, f.repo.extensionOpportunity(pkg, old.round,
                    "read", 1, SystemClock.elapsedRealtime(), 3, f.boot, currentAuthority, f.owner,
                    sharedHandoff = true).phase)
            } finally {
                SharedExtensionDepartures.persisted(old, f.mode)
            }
        }
    }

    @Test fun deniedAndFailedForfeitCannotReopenAfterVerifiedDeparture() = choosing { f ->
        val pkg = f.page.packageName
        val round = f.page.round
        val response = checkNotNull(f.context.contentResolver.call(RuleContract.CONTENT_URI,
            RuleContract.METHOD_EXTENSION_OPPORTUNITY, pkg, Bundle().apply {
                putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
                putString(RuleContract.KEY_PROCESS_SESSION_ID, f.page.processSession)
                putString(RuleContract.KEY_INCIDENT_ID, f.page.incident)
                putString(RuleContract.KEY_EXTENSION_ACTION, "forfeit")
                putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, RuleContract.EXTENSION_FLOW_VERSION_UNTIMED)
                putString(RuleContract.KEY_EXTENSION_MANAGER_PRESENTATION, "stale")
            }))
        assertFalse(response.getBoolean(RuleContract.KEY_OK))
        val failed = f.withCommit { false }
        assertThrows(IllegalStateException::class.java) { f.advance("forfeit", failed) }
        assertEquals(ExtensionOpportunity.Phase.CHOOSING, f.advance("read").phase)
        SharedExtensionDepartures.begin(f.page, f.mode)
        try {
            assertEquals(ExtensionOpportunity.Phase.CLOSED, f.advance("read").phase)
            assertEquals(ExtensionOpportunity.Phase.CLOSED, f.advance("open").phase)
            assertTrue(f.repo.persistSharedExtensionDeparture(f.page, f.mode))
        } finally {
            SharedExtensionDepartures.persisted(f.page, f.mode)
        }
        // A fresh repository still denies the same round after the volatile guard is gone.
        val reopened = RuleRepository(f.context)
        assertTrue(reopened.preOpenExtensionDenied(pkg, round))
        assertEquals(ExtensionOpportunity.Phase.CLOSED, f.advance("read", reopened).phase)
        assertFalse(reopened.preOpenExtensionDenied(pkg, UUID.randomUUID().toString()))
        val choice = ExtensionConfirmation(round, 2, SystemClock.elapsedRealtime(), f.day)
        assertFalse(f.claim(reopened, choice, SharedExtensionPageProof(f.page, "new") { true }).allowed)
        assertNull(reopened.currentSharedSubmissionReceipt(f.page, f.day, choice.requestId, 2))
    }

    @Test fun aChooserFromThePreviousManagerProcessCannotBeReopened() = choosing { f ->
        val prefs = f.context.getSharedPreferences("rules_manager", Context.MODE_PRIVATE)
        val key = "private.extension.opportunity.group:${f.groupId}"
        val ledger = org.json.JSONObject(checkNotNull(prefs.getString(key, null)))
        ledger.getJSONObject("sessions").getJSONObject(f.page.round).put("authority_lifetime", "previous-manager")
        check(prefs.edit().putString(key, ledger.toString()).commit())
        // No durable or in-process departure record survived, and the old row is still CHOOSING.
        assertFalse(f.repo.preOpenExtensionDenied(f.page.packageName, f.page.round))
        assertEquals(ExtensionOpportunity.Phase.CLOSED, f.advance("read").phase)
        assertEquals(ExtensionOpportunity.Phase.CLOSED, f.advance("reserve").phase)
        val choice = ExtensionConfirmation(f.page.round, 2, SystemClock.elapsedRealtime(), f.day)
        assertFalse(f.claim(f.repo, choice, SharedExtensionPageProof(f.page, "new") { true }).allowed)
        assertNull(f.repo.currentSharedSubmissionReceipt(f.page, f.day, choice.requestId, 2))
    }

}
