package com.liuml.apptimelimiter

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.core.OnboardingStatus
import com.liuml.apptimelimiter.core.OnboardingStep
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.OnboardingRepository
import com.liuml.apptimelimiter.data.OnboardingState
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.OnboardingSaveResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OnboardingRepositoryInstrumentedTest {
    @Test fun deferredWizardResumesItsDraftAfterRepositoryRecreation() {
        val draft = OnboardingState(step = OnboardingStep.FEATURES, targetPackageName = "example.app")
        assertFalse(repository.isDeferred())
        assertTrue(repository.defer(draft))

        val restored = OnboardingRepository(context)
        assertTrue(restored.isDeferred())
        assertEquals(draft, restored.resumeOrRestart())
    }

    @Test fun invalidRecordCanBeDeferredWithoutRewritingTheOriginal() {
        val raw = """{"schemaVersion":999,"status":"IN_PROGRESS","step":"TARGET"}"""
        val prefs = context.getSharedPreferences("first_run_onboarding", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().putString("state", raw).commit())
        val invalidState = repository.loadOrStart()
        assertEquals(OnboardingStatus.NEEDS_REPAIR, invalidState.status)
        assertTrue(repository.defer(invalidState))

        val restored = OnboardingRepository(context)
        assertTrue(restored.isDeferred())
        assertNull(restored.resumeOrRestart())
        assertEquals(raw, prefs.getString("state", null))
    }

    @Test fun reopenDiscardsOldDraftsAndVerificationWithoutChangingRules() {
        val completed = OnboardingState(
            status = OnboardingStatus.COMPLETED,
            targetPackageName = "example.app",
            ruleDraft = AppRule(packageName = "example.app", dailyEnabled = true),
            globalDraftConfirmed = true,
        )
        assertTrue(repository.markCompleted(completed))
        val reopened = repository.reopen()!!
        assertEquals(OnboardingStatus.IN_PROGRESS, reopened.status)
        assertEquals(OnboardingStep.WELCOME, reopened.step)
        assertEquals(null, reopened.targetPackageName)
        assertEquals(null, reopened.ruleDraft)
        assertFalse(reopened.globalDraftConfirmed)
        assertTrue(reopened.completedPhases.isEmpty())
        assertEquals(reopened, OnboardingRepository(context).load())
    }

    @Test fun officialSaveIsIdempotentAndRecoversWithoutReapplyingSettings() {
        val rules = RuleRepository(authorityContext)
        val draft = AppRule("dev.timestop.test.fixture", enabled = true, dailyEnabled = true)
        val settings = rules.getGlobalSettings()
        val operation = UUID.randomUUID().toString()
        val baseline = rules.getRule(draft.packageName).version
        assertEquals(OnboardingSaveResult.SAVED, rules.saveOnboardingRule(draft, baseline,
            settings.protectionModeGeneration, settings.protectionMode, null, operation))
        val version = rules.getRule(draft.packageName).version
        assertTrue(version > baseline)
        val reopened = RuleRepository(authorityContext)
        assertTrue(reopened.recoverOnboardingSave(draft, settings.protectionMode, null, operation))
        assertEquals(OnboardingSaveResult.SAVED, reopened.saveOnboardingRule(draft, baseline,
            settings.protectionModeGeneration, settings.protectionMode, null, operation))
        assertEquals(OnboardingSaveResult.SAVED, reopened.saveOnboardingRule(draft, version,
            settings.protectionModeGeneration, settings.protectionMode, null, UUID.randomUUID().toString()))
        assertEquals(version, reopened.getRule(draft.packageName).version)
        assertTrue(reopened.save(draft))
        assertEquals(version, reopened.getRule(draft.packageName).version)
    }

    @Test fun homeEditsAndGroupMembershipWinOverStaleWizardDraft() {
        val rules = RuleRepository(authorityContext)
        val pkg = "dev.timestop.test.conflict"
        val settings = rules.getGlobalSettings()
        val draft = AppRule(pkg, enabled = true, dailyEnabled = true, dailyLimitSeconds = 90)
        val baseline = rules.getRule(pkg).version
        assertTrue(rules.save(draft.copy(dailyLimitSeconds = 120)))
        assertEquals(OnboardingSaveResult.RULE_CONFLICT, rules.saveOnboardingRule(draft, baseline,
            settings.protectionModeGeneration, settings.protectionMode, null, UUID.randomUUID().toString()))
        assertEquals(120L, rules.getRule(pkg).dailyLimitSeconds)
        val peer = "dev.timestop.test.grouped"
        val peerBaseline = rules.getRule(peer).version
        assertTrue(rules.saveGroup(AppGroup("qa-onboarding", "QA", perLaunchEnabled = true, packageNames = setOf(peer))))
        assertEquals(OnboardingSaveResult.GROUP_CONFLICT, rules.saveOnboardingRule(draft.copy(packageName = peer),
            peerBaseline, settings.protectionModeGeneration, settings.protectionMode, null, UUID.randomUUID().toString()))
        assertFalse(rules.getRule(peer).enabled)
    }

    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferenceName = "onboarding_test_${UUID.randomUUID()}"
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            base.getSharedPreferences(preferenceName, mode)
    }
    private val repository = OnboardingRepository(context)
    private val authorityNames = linkedSetOf<String>()
    private val authorityContext = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            base.getSharedPreferences(preferenceName + "_" + name, Context.MODE_PRIVATE)
                .also { authorityNames += preferenceName + "_" + name }
    }

    @After
    fun cleanup() {
        base.deleteSharedPreferences(preferenceName)
        authorityNames.forEach(base::deleteSharedPreferences)
    }

    @Test
    fun draftSurvivesRepositoryRecreationWithoutSensitiveFields() {
        val draft = OnboardingState(
            status = OnboardingStatus.IN_PROGRESS,
            step = OnboardingStep.FEATURES,
            selectedMode = ProtectionMode.ACCESSIBILITY,
            targetPackageName = "example.app",
            ruleDraft = AppRule(packageName = "example.app", dailyEnabled = true),
            recentErrorSummary = "safe_stage_error",
        )
        assertTrue(repository.save(draft))
        val restored = OnboardingRepository(context).load()
        assertEquals(draft.copy(schemaVersion = OnboardingRepository.SCHEMA_VERSION), restored)

        val raw = base.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
            .getString("state", "").orEmpty()
        listOf("pin", "salt", "hash", "biometric", "token", "ticket").forEach {
            assertFalse("Sensitive field unexpectedly persisted: $it", raw.contains(it, ignoreCase = true))
        }
    }

    @Test
    fun completionCannotBeOverwrittenByLateDraftSave() {
        val completed = OnboardingState(status = OnboardingStatus.COMPLETED)
        assertTrue(repository.markCompleted(completed))
        assertTrue(repository.save(OnboardingState(status = OnboardingStatus.IN_PROGRESS)))
        assertEquals(OnboardingStatus.COMPLETED, repository.load()?.status)
    }

    @Test
    fun schemaOneDefaultsRemainReadableAndCompletionIsExplicit() {
        base.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit()
            .putString("state", """{"schemaVersion":1,"status":"IN_PROGRESS","step":"TARGET","completedPhases":[]}""")
            .commit()
        val restored = repository.load()
        assertNotNull(restored)
        assertEquals(OnboardingStep.TARGET, restored?.step)
        assertEquals(OnboardingStatus.IN_PROGRESS, restored?.status)
        assertFalse(restored!!.globalDraftConfirmed)
    }
}
