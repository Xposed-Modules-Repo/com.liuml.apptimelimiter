package com.liuml.apptimelimiter.data

import android.content.Context
import com.liuml.apptimelimiter.core.OnboardingStatus

/** Private wizard state. The store is shared-lock protected across repository instances. */
class OnboardingRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("first_run_onboarding", Context.MODE_PRIVATE)
    private val store = OnboardingStateStore(
        readRaw = { prefs.getString("state", null) },
        writeRaw = { prefs.edit().putString("state", it).commit() },
        hadPriorRules = { RuleRepository.hadPriorRuleStorage(appContext) },
        storageIdentity = prefs,
    )
    fun loadOrStart(): OnboardingState = store.loadOrStart()
    fun load(): OnboardingState? = store.load()
    fun save(state: OnboardingState): Boolean = store.save(state)
    fun markCompleted(state: OnboardingState): Boolean = store.markCompleted(state)
    fun resumeOrRestart(): OnboardingState? {
        val current = store.loadOrStart()
        return when {
            current.sessionGeneration < 0L -> null
            current.status == OnboardingStatus.COMPLETED -> store.reopen()
            else -> current
        }
    }

    fun isDeferred(): Boolean = prefs.getBoolean(KEY_DEFERRED, false)

    fun defer(state: OnboardingState): Boolean {
        // A corrupt or newer record is preserved. The independent flag can still dismiss setup.
        if (state.sessionGeneration >= 0L && !store.save(state)) return false
        return prefs.edit().putBoolean(KEY_DEFERRED, true).commit()
    }

    fun reopen(): OnboardingState? = store.reopen()
    companion object {
        const val SCHEMA_VERSION = 2
        private const val KEY_DEFERRED = "deferred"
    }
}

